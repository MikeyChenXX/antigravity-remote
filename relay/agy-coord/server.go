package main

import (
	"encoding/base64"
	"encoding/json"
	"errors"
	"fmt"
	"html"
	"io"
	"net"
	"net/http"
	"net/http/httputil"
	"net/netip"
	"net/url"
	"strings"
	"time"
)

const (
	maxJSONBodyBytes = 8192
	defaultTargetURL = "https://10.8.0.1"
	defaultMTU       = 1280
	defaultWGPort    = 8765
)

type ServerConfig struct {
	Store             *Store
	WGEndpoint        string
	WGServerPub       string
	RootCAPEM         string
	TargetURL         string
	BackendPort       int
	LegacyBackendHost string
	Transport         http.RoundTripper
}

type CoordServer struct {
	cfg       ServerConfig
	enrollLim *Limiter
	gate      *GlobalGate
	proxyTr   http.RoundTripper
}

func NewCoordServer(cfg ServerConfig) *CoordServer {
	if cfg.TargetURL == "" {
		cfg.TargetURL = defaultTargetURL
	}
	if cfg.BackendPort <= 0 {
		cfg.BackendPort = defaultWGPort
	}
	if cfg.LegacyBackendHost == "" {
		cfg.LegacyBackendHost = "10.8.0.2"
	}
	tr := cfg.Transport
	if tr == nil {
		tr = &http.Transport{
			DialContext: (&net.Dialer{
				Timeout:   5 * time.Second,
				KeepAlive: 30 * time.Second,
			}).DialContext,
			MaxIdleConns:        64,
			MaxIdleConnsPerHost: 16,
			IdleConnTimeout:     90 * time.Second,
			DisableCompression:  true,
		}
	}
	return &CoordServer{
		cfg:       cfg,
		enrollLim: NewLimiter(5, 5*time.Minute),
		gate:      NewGlobalGate(10, 30),
		proxyTr:   tr,
	}
}

func (s *CoordServer) PublicHandler() http.Handler {
	mux := http.NewServeMux()
	mux.HandleFunc("/api/v1/devices/enroll", s.handleEnroll)
	mux.HandleFunc("/api/v1/devices/refresh", s.handleRefresh)
	mux.HandleFunc("/api/v1/devices/logout", s.handlePublicLogout)
	mux.HandleFunc("/api/v1/ca.crt", s.handleCACert)
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("X-Content-Type-Options", "nosniff")
		w.Header().Set("Cache-Control", "no-store")
		mux.ServeHTTP(w, r)
	})
}

func (s *CoordServer) InternalHandler() http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch {
		case r.URL.Path == "/__coord/api/v1/heartbeat":
			s.handleHeartbeat(w, r)
			return
		case r.URL.Path == "/__coord/api/v1/pcs":
			s.handleListPCs(w, r)
			return
		case r.URL.Path == "/__coord/api/v1/select-pc":
			s.handleSelectPC(w, r)
			return
		case r.URL.Path == "/__coord/api/v1/devices":
			s.handleListDevices(w, r)
			return
		case r.URL.Path == "/__coord/api/v1/devices/revoke":
			s.handleRevokeDevice(w, r)
			return
		default:
			s.handleProxy(w, r)
			return
		}
	})
}

type enrollRequest struct {
	Username         string `json:"username"`
	AuthKey          string `json:"authKey"`
	DeviceType       string `json:"deviceType"`
	DeviceName       string `json:"deviceName"`
	WGPublicKey      string `json:"wgPublicKey"`
	ExistingDeviceID string `json:"existingDeviceId,omitempty"`
}

type enrollResponse struct {
	DeviceID        string      `json:"deviceId"`
	DeviceToken     string      `json:"deviceToken,omitempty"`
	Username        string      `json:"username"`
	AssignedIP      string      `json:"assignedIP"`
	WGEndpoint      string      `json:"wgEndpoint"`
	ServerPublicKey string      `json:"serverPublicKey"`
	AllowedIP       string      `json:"allowedIP"`
	TargetURL       string      `json:"targetURL"`
	MTU             int         `json:"mtu"`
	RootCAPEM       string      `json:"rootCAPEM"`
	PCs             []PCSummary `json:"pcs"`
	SelectedPCID    string      `json:"selectedPcId,omitempty"`
}

func (s *CoordServer) handleEnroll(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		writeJSONError(w, http.StatusMethodNotAllowed, "method not allowed")
		return
	}
	ip := remoteIPString(r)
	if ok, retry := s.enrollLim.Allow(ip); !ok {
		w.Header().Set("Retry-After", fmt.Sprintf("%d", int(retry.Seconds())+1))
		writeJSONError(w, http.StatusTooManyRequests, "too many attempts")
		return
	}
	if ok, retry := s.gate.Allow(); !ok {
		w.Header().Set("Retry-After", fmt.Sprintf("%d", int(retry.Seconds())))
		writeJSONError(w, http.StatusTooManyRequests, "rate limit exceeded")
		return
	}

	var req enrollRequest
	if err := readJSONBody(w, r, &req); err != nil {
		writeJSONError(w, http.StatusBadRequest, err.Error())
		return
	}

	dev, rawToken, err := s.cfg.Store.EnrollDevice(EnrollInput{
		Username:         req.Username,
		AuthKey:          req.AuthKey,
		DeviceType:       req.DeviceType,
		DeviceName:       req.DeviceName,
		WGPublicKey:      req.WGPublicKey,
		ExistingDeviceID: req.ExistingDeviceID,
	})
	if err != nil {
		if errors.Is(err, ErrForbidden) {
			s.enrollLim.Fail(ip)
			writeJSONError(w, http.StatusUnauthorized, "invalid username or password")
			return
		}
		writeJSONError(w, http.StatusBadRequest, err.Error())
		return
	}
	s.enrollLim.Reset(ip)

	pcs, selected := s.cfg.Store.ListPCsForUser(dev.Username, dev.SelectedPCID)
	writeJSON(w, http.StatusOK, s.buildEnrollResponse(dev, rawToken, pcs, selected))
}

func (s *CoordServer) handleRefresh(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		writeJSONError(w, http.StatusMethodNotAllowed, "method not allowed")
		return
	}
	if ok, retry := s.gate.Allow(); !ok {
		w.Header().Set("Retry-After", fmt.Sprintf("%d", int(retry.Seconds())))
		writeJSONError(w, http.StatusTooManyRequests, "rate limit exceeded")
		return
	}

	tok := bearerToken(r)
	if tok == "" {
		writeJSONError(w, http.StatusUnauthorized, "missing bearer token")
		return
	}

	var req struct {
		WGPublicKey string `json:"wgPublicKey,omitempty"`
		DeviceName  string `json:"deviceName,omitempty"`
	}
	if r.ContentLength != 0 {
		if err := readJSONBody(w, r, &req); err != nil && !errors.Is(err, io.EOF) {
			writeJSONError(w, http.StatusBadRequest, err.Error())
			return
		}
	}

	dev, err := s.cfg.Store.RefreshDevice(tok, req.WGPublicKey, req.DeviceName)
	if err != nil {
		if errors.Is(err, ErrDeviceNotFound) {
			writeJSONError(w, http.StatusUnauthorized, "invalid or revoked device token")
			return
		}
		writeJSONError(w, http.StatusBadRequest, err.Error())
		return
	}

	pcs, selected := s.cfg.Store.ListPCsForUser(dev.Username, dev.SelectedPCID)
	writeJSON(w, http.StatusOK, s.buildEnrollResponse(dev, "", pcs, selected))
}

func (s *CoordServer) handlePublicLogout(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		writeJSONError(w, http.StatusMethodNotAllowed, "method not allowed")
		return
	}
	tok := bearerToken(r)
	if tok == "" {
		writeJSONError(w, http.StatusUnauthorized, "missing bearer token")
		return
	}
	if err := s.cfg.Store.LogoutByToken(tok); err != nil {
		if errors.Is(err, ErrDeviceNotFound) {
			writeJSON(w, http.StatusOK, map[string]any{"ok": true})
			return
		}
		writeJSONError(w, http.StatusInternalServerError, err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"ok": true})
}

func (s *CoordServer) handleCACert(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodGet && r.Method != http.MethodHead {
		http.Error(w, "method not allowed", http.StatusMethodNotAllowed)
		return
	}
	if strings.TrimSpace(s.cfg.RootCAPEM) == "" {
		http.NotFound(w, r)
		return
	}
	w.Header().Set("Content-Type", "application/x-x509-ca-cert")
	w.Header().Set("Content-Disposition", `inline; filename="antigravity-root.crt"`)
	w.WriteHeader(http.StatusOK)
	if r.Method != http.MethodHead {
		_, _ = io.WriteString(w, s.cfg.RootCAPEM)
	}
}

func (s *CoordServer) buildEnrollResponse(dev DeviceRecord, rawToken string, pcs []PCSummary, selected string) enrollResponse {
	return enrollResponse{
		DeviceID:        dev.ID,
		DeviceToken:     rawToken,
		Username:        dev.Username,
		AssignedIP:      dev.AssignedIP,
		WGEndpoint:      s.cfg.WGEndpoint,
		ServerPublicKey: s.cfg.WGServerPub,
		AllowedIP:       "10.8.0.1/32",
		TargetURL:       s.cfg.TargetURL,
		MTU:             defaultMTU,
		RootCAPEM:       s.cfg.RootCAPEM,
		PCs:             pcs,
		SelectedPCID:    selected,
	}
}

func (s *CoordServer) authenticateInternal(r *http.Request) (DeviceRecord, string, bool) {
	peerIP := s.trustedPeerIP(r)

	var tokDev *DeviceRecord
	if tok := bearerToken(r); tok != "" {
		if d, ok := s.cfg.Store.FindDeviceByToken(tok); ok {
			tokDev = &d
		} else {
			return DeviceRecord{}, peerIP, false
		}
	}

	var ipDev *DeviceRecord
	if peerIP != "" {
		if d, ok := s.cfg.Store.FindDeviceByIP(peerIP); ok {
			ipDev = &d
		}
	}

	if tokDev != nil {
		if ipDev != nil && ipDev.Username != tokDev.Username {
			return DeviceRecord{}, peerIP, false
		}
		return *tokDev, peerIP, true
	}
	if ipDev != nil {
		return *ipDev, peerIP, true
	}
	return DeviceRecord{}, peerIP, false
}

func (s *CoordServer) trustedPeerIP(r *http.Request) string {
	remote := net.ParseIP(remoteIPString(r))
	if remote != nil && remote.IsLoopback() {
		if xrip := strings.TrimSpace(r.Header.Get("X-Real-Peer-IP")); xrip != "" {
			if ip := net.ParseIP(xrip); ip != nil {
				return ip.String()
			}
		}
	}
	if remote != nil {
		return remote.String()
	}
	return ""
}

func (s *CoordServer) handleHeartbeat(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		writeJSONError(w, http.StatusMethodNotAllowed, "method not allowed")
		return
	}
	dev, _, ok := s.authenticateInternal(r)
	if !ok {
		writeJSONError(w, http.StatusUnauthorized, "unauthorized device")
		return
	}
	var req struct {
		LSReady    bool   `json:"lsReady"`
		DeviceName string `json:"deviceName,omitempty"`
	}
	if r.ContentLength != 0 {
		if err := readJSONBody(w, r, &req); err != nil && !errors.Is(err, io.EOF) {
			writeJSONError(w, http.StatusBadRequest, err.Error())
			return
		}
	}
	onlineCount, err := s.cfg.Store.RecordHeartbeat(dev.ID, req.LSReady, req.DeviceName)
	if err != nil {
		if errors.Is(err, ErrForbidden) {
			writeJSONError(w, http.StatusForbidden, "only pc devices send heartbeats")
			return
		}
		writeJSONError(w, http.StatusInternalServerError, err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"ok":            true,
		"onlineDevices": onlineCount,
	})
}

func (s *CoordServer) handleListPCs(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodGet {
		writeJSONError(w, http.StatusMethodNotAllowed, "method not allowed")
		return
	}
	dev, _, ok := s.authenticateInternal(r)
	if !ok {
		writeJSONError(w, http.StatusUnauthorized, "unauthorized device")
		return
	}
	pcs, selected := s.cfg.Store.ListPCsForUser(dev.Username, dev.SelectedPCID)
	writeJSON(w, http.StatusOK, map[string]any{
		"username":     dev.Username,
		"selectedPcId": selected,
		"pcs":          pcs,
	})
}

func (s *CoordServer) handleSelectPC(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		writeJSONError(w, http.StatusMethodNotAllowed, "method not allowed")
		return
	}
	dev, _, ok := s.authenticateInternal(r)
	if !ok {
		writeJSONError(w, http.StatusUnauthorized, "unauthorized device")
		return
	}
	var req struct {
		PCID string `json:"pcId"`
	}
	if err := readJSONBody(w, r, &req); err != nil {
		writeJSONError(w, http.StatusBadRequest, err.Error())
		return
	}
	req.PCID = strings.TrimSpace(req.PCID)
	if err := s.cfg.Store.SelectPC(dev.ID, req.PCID); err != nil {
		writeJSONError(w, http.StatusNotFound, "pc not found for this account")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"ok":           true,
		"selectedPcId": req.PCID,
	})
}

func (s *CoordServer) handleListDevices(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodGet {
		writeJSONError(w, http.StatusMethodNotAllowed, "method not allowed")
		return
	}
	dev, _, ok := s.authenticateInternal(r)
	if !ok {
		writeJSONError(w, http.StatusUnauthorized, "unauthorized device")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"username": dev.Username,
		"selfId":   dev.ID,
		"devices":  s.cfg.Store.ListDevices(dev.Username),
	})
}

func (s *CoordServer) handleRevokeDevice(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		writeJSONError(w, http.StatusMethodNotAllowed, "method not allowed")
		return
	}
	dev, _, ok := s.authenticateInternal(r)
	if !ok {
		writeJSONError(w, http.StatusUnauthorized, "unauthorized device")
		return
	}
	var req struct {
		DeviceID string `json:"deviceId"`
	}
	if err := readJSONBody(w, r, &req); err != nil {
		writeJSONError(w, http.StatusBadRequest, err.Error())
		return
	}
	if err := s.cfg.Store.RevokeDevice(strings.TrimSpace(req.DeviceID), dev.Username); err != nil {
		if errors.Is(err, ErrForbidden) {
			writeJSONError(w, http.StatusForbidden, "cannot revoke device of another user")
			return
		}
		if errors.Is(err, ErrDeviceNotFound) {
			writeJSONError(w, http.StatusNotFound, "device not found")
			return
		}
		writeJSONError(w, http.StatusInternalServerError, err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"ok": true})
}

func (s *CoordServer) handleProxy(w http.ResponseWriter, r *http.Request) {
	dev, peerIP, ok := s.authenticateInternal(r)
	var targetHost string
	var pcName string

	if !ok {
		if isLegacyStaticIP(peerIP) {
			targetHost = fmt.Sprintf("%s:%d", s.cfg.LegacyBackendHost, s.cfg.BackendPort)
			pcName = "Legacy Desktop"
		} else {
			if wantsHTML(r) {
				renderStatusHTML(w, http.StatusUnauthorized, "设备未认证", "当前内网地址未关联任何已登录账号，请在客户端重新登录账号后重试。")
			} else {
				writeJSONError(w, http.StatusUnauthorized, "unregistered tunnel peer")
			}
			return
		}
	} else {
		if r.URL.Path == "/__agy/sso" {
			if targetID := extractTicketTargetPC(r.URL.Query().Get("ticket")); targetID != "" {
				if err := s.cfg.Store.SelectPC(dev.ID, targetID); err == nil {
					dev.SelectedPCID = targetID
				}
			}
		}

		pc, found := s.cfg.Store.ResolveTargetPC(dev)
		if !found {
			if wantsHTML(r) {
				renderStatusHTML(w, http.StatusServiceUnavailable,
					"暂无在线桌面端",
					fmt.Sprintf("账号 %s 尚未有已登录的 Windows 电脑。请在电脑端运行 AntigravityRemote 并登录同一账号，然后点击下方刷新。", html.EscapeString(dev.Username)),
				)
			} else {
				writeJSONError(w, http.StatusServiceUnavailable, "no desktop pc registered for account")
			}
			return
		}
		targetHost = fmt.Sprintf("%s:%d", pc.AssignedIP, s.cfg.BackendPort)
		pcName = pc.DeviceName
	}

	targetURL := &url.URL{
		Scheme: "http",
		Host:   targetHost,
	}

	proxy := &httputil.ReverseProxy{
		Rewrite: func(pr *httputil.ProxyRequest) {
			pr.SetURL(targetURL)
			pr.Out.Host = pr.In.Host
			if peerIP != "" {
				pr.Out.Header.Set("X-Forwarded-For", peerIP)
			}
			pr.Out.Header.Set("X-Forwarded-Host", pr.In.Host)
			pr.Out.Header.Set("X-Forwarded-Proto", "https")
		},
		FlushInterval: -1,
		Transport:     s.proxyTr,
		ErrorHandler: func(rw http.ResponseWriter, req *http.Request, err error) {
			if wantsHTML(req) {
				renderStatusHTML(rw, http.StatusBadGateway,
					fmt.Sprintf("桌面端「%s」当前离线", html.EscapeString(pcName)),
					"请确认目标电脑已开机且 AntigravityRemote 处于运行与连接状态，然后点击下方刷新重试。",
				)
				return
			}
			writeJSONError(rw, http.StatusBadGateway, fmt.Sprintf("desktop pc %q unreachable: %v", pcName, err))
		},
	}
	proxy.ServeHTTP(w, r)
}

func extractTicketTargetPC(ticket string) string {
	parts := strings.Split(ticket, ".")
	if len(parts) != 2 || parts[0] == "" {
		return ""
	}
	raw, err := base64.RawURLEncoding.DecodeString(parts[0])
	if err != nil {
		return ""
	}
	var claims struct {
		TargetPC string `json:"t"`
	}
	if err := json.Unmarshal(raw, &claims); err != nil {
		return ""
	}
	return strings.TrimSpace(claims.TargetPC)
}

func isLegacyStaticIP(raw string) bool {
	addr, err := netip.ParseAddr(strings.TrimSpace(raw))
	if err != nil || !addr.Is4() {
		return false
	}
	b := addr.As4()
	return b[0] == 10 && b[1] == 8 && b[2] == 0 && b[3] >= 2 && b[3] < poolStartHost
}

func wantsHTML(r *http.Request) bool {
	if r == nil || r.Method != http.MethodGet {
		return false
	}
	if strings.EqualFold(r.Header.Get("Upgrade"), "websocket") {
		return false
	}
	accept := strings.ToLower(r.Header.Get("Accept"))
	return strings.Contains(accept, "text/html") || accept == "" || strings.Contains(accept, "*/*")
}

func renderStatusHTML(w http.ResponseWriter, status int, title, body string) {
	w.Header().Set("Content-Type", "text/html; charset=utf-8")
	w.Header().Set("Cache-Control", "no-store")
	w.WriteHeader(status)
	_, _ = fmt.Fprintf(w, `<!doctype html>
<html lang="zh-CN">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>%s — Antigravity Remote</title>
<style>
  body{margin:0;min-height:100vh;display:flex;align-items:center;justify-content:center;background:#111113;color:#f4f4f5;font-family:-apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,sans-serif;padding:20px;box-sizing:border-box}
  .card{max-width:380px;width:100%%;background:#18181b;border:1px solid #27272a;border-radius:16px;padding:28px 22px;text-align:center}
  h1{margin:0 0 10px;font-size:18px;font-weight:600}
  p{margin:0 0 22px;font-size:14px;color:#a1a1aa;line-height:1.6}
  .btn{display:inline-block;width:100%%;padding:12px 16px;border:0;border-radius:10px;background:#3b82f6;color:#fff;font-size:15px;font-weight:600;cursor:pointer}
</style>
</head>
<body>
  <div class="card">
    <h1>%s</h1>
    <p>%s</p>
    <button class="btn" onclick="location.reload()">刷新重连</button>
  </div>
</body>
</html>`, html.EscapeString(title), html.EscapeString(title), body)
}

func readJSONBody(w http.ResponseWriter, r *http.Request, dst any) error {
	defer r.Body.Close()
	body, err := io.ReadAll(http.MaxBytesReader(w, r.Body, maxJSONBodyBytes))
	if err != nil {
		return err
	}
	if len(strings.TrimSpace(string(body))) == 0 {
		return io.EOF
	}
	if err := json.Unmarshal(body, dst); err != nil {
		return errors.New("invalid JSON payload")
	}
	return nil
}

func bearerToken(r *http.Request) string {
	authz := strings.TrimSpace(r.Header.Get("Authorization"))
	if len(authz) > 7 && strings.EqualFold(authz[:7], "Bearer ") {
		return strings.TrimSpace(authz[7:])
	}
	return ""
}

func remoteIPString(r *http.Request) string {
	if r == nil {
		return ""
	}
	host, _, err := net.SplitHostPort(strings.TrimSpace(r.RemoteAddr))
	if err != nil {
		host = strings.TrimSpace(r.RemoteAddr)
	}
	ip := net.ParseIP(host)
	if ip == nil {
		return ""
	}
	return ip.String()
}

func writeJSON(w http.ResponseWriter, status int, payload any) {
	w.Header().Set("Content-Type", "application/json")
	w.Header().Set("Cache-Control", "no-store")
	w.WriteHeader(status)
	_ = json.NewEncoder(w).Encode(payload)
}

func writeJSONError(w http.ResponseWriter, status int, msg string) {
	writeJSON(w, status, map[string]any{"error": msg})
}
