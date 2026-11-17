package tunnelcore

import (
	"bytes"
	"crypto/hmac"
	"crypto/rand"
	"crypto/sha256"
	"crypto/subtle"
	"crypto/tls"
	"crypto/x509"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/url"
	"regexp"
	"strings"
	"time"

	"golang.org/x/crypto/argon2"
	"golang.org/x/crypto/curve25519"
	"golang.org/x/crypto/hkdf"
)

const (
	clientSaltPrefix   = "agy-remote-v3-client-salt:"
	hkdfAuthInfo       = "agy-remote-v3-coord-auth-key"
	hkdfE2EInfo        = "agy-remote-v3-e2e-sso-key"
	defaultCoordPort   = "51821"
	defaultTargetHTTPS = "https://10.8.0.1"
	ssoTTLSeconds      = 90
)

var usernamePattern = regexp.MustCompile(`^[a-z0-9_.-]{2,64}$`)

type enrollAccountRequest struct {
	ServerAddr       string `json:"serverAddr"`
	Username         string `json:"username"`
	Password         string `json:"password"`
	DeviceType       string `json:"deviceType"`
	DeviceName       string `json:"deviceName"`
	ExistingDeviceID string `json:"existingDeviceId,omitempty"`
	RootCAPEM        string `json:"rootCAPEM,omitempty"`
	PinnedSPKI       string `json:"pinnedSPKI,omitempty"`
}

type coordEnrollResponse struct {
	DeviceID        string          `json:"deviceId"`
	DeviceToken     string          `json:"deviceToken"`
	Username        string          `json:"username"`
	AssignedIP      string          `json:"assignedIP"`
	WGEndpoint      string          `json:"wgEndpoint"`
	ServerPublicKey string          `json:"serverPublicKey"`
	AllowedIP       string          `json:"allowedIP"`
	TargetURL       string          `json:"targetURL"`
	MTU             int             `json:"mtu"`
	RootCAPEM       string          `json:"rootCAPEM"`
	PCs             json.RawMessage `json:"pcs"`
	SelectedPCID    string          `json:"selectedPcId"`
}

type coordErrorResponse struct {
	Error string `json:"error"`
}

func normalizeUsername(raw string) (string, error) {
	u := strings.ToLower(strings.TrimSpace(raw))
	if !usernamePattern.MatchString(u) {
		return "", errors.New("username must be 2-64 characters of [a-z0-9_.-]")
	}
	return u, nil
}

func deriveClientKeys(username, password string) (normUser, authKeyB64, e2eKeyHex string, err error) {
	normUser, err = normalizeUsername(username)
	if err != nil {
		return "", "", "", err
	}
	if len(password) < 8 {
		return "", "", "", errors.New("password must be at least 8 characters")
	}

	salt := sha256.Sum256([]byte(clientSaltPrefix + normUser))
	master := argon2.IDKey([]byte(password), salt[:], 3, 64*1024, 4, 32)

	authReader := hkdf.New(sha256.New, master, nil, []byte(hkdfAuthInfo))
	authKey := make([]byte, 32)
	if _, err := authReader.Read(authKey); err != nil {
		return "", "", "", err
	}

	e2eReader := hkdf.New(sha256.New, master, nil, []byte(hkdfE2EInfo))
	e2eKey := make([]byte, 32)
	if _, err := e2eReader.Read(e2eKey); err != nil {
		return "", "", "", err
	}

	return normUser, base64.RawURLEncoding.EncodeToString(authKey), hex.EncodeToString(e2eKey), nil
}

func generateWGKeyPair() (privB64, pubB64 string, err error) {
	var priv [32]byte
	if _, err := rand.Read(priv[:]); err != nil {
		return "", "", err
	}
	priv[0] &= 248
	priv[31] &= 127
	priv[31] |= 64

	var pub [32]byte
	curve25519.ScalarBaseMult(&pub, &priv)
	return base64.StdEncoding.EncodeToString(priv[:]), base64.StdEncoding.EncodeToString(pub[:]), nil
}

func normalizeServerAddr(raw string) (string, string, error) {
	s := strings.TrimSpace(raw)
	s = strings.TrimPrefix(s, "https://")
	s = strings.TrimPrefix(s, "http://")
	if idx := strings.IndexByte(s, '/'); idx >= 0 {
		s = s[:idx]
	}
	if s == "" {
		return "", "", errors.New("serverAddr is required")
	}
	if host, port, err := net.SplitHostPort(s); err == nil {
		if strings.TrimSpace(host) == "" || strings.TrimSpace(port) == "" {
			return "", "", errors.New("invalid serverAddr host:port")
		}
		return net.JoinHostPort(strings.TrimSpace(host), strings.TrimSpace(port)), strings.TrimSpace(host), nil
	}
	host := strings.Trim(s, "[]")
	return net.JoinHostPort(host, defaultCoordPort), host, nil
}

func buildPinnedTLSConfig(serverHost, rootCAPEM, pinnedSPKI string, capturedSPKI *string, capturedLeaf **x509.Certificate) (*tls.Config, error) {
	var pool *x509.CertPool
	if strings.TrimSpace(rootCAPEM) != "" {
		pool = x509.NewCertPool()
		if !pool.AppendCertsFromPEM([]byte(rootCAPEM)) {
			return nil, errors.New("invalid rootCAPEM")
		}
	}

	return &tls.Config{
		MinVersion:         tls.VersionTLS13,
		InsecureSkipVerify: true, // Verified explicitly in VerifyPeerCertificate against RootCAPEM or SPKI pin
		VerifyPeerCertificate: func(rawCerts [][]byte, _ [][]*x509.Certificate) error {
			if len(rawCerts) == 0 {
				return errors.New("server presented no TLS certificates")
			}
			certs := make([]*x509.Certificate, 0, len(rawCerts))
			inter := x509.NewCertPool()
			for i, raw := range rawCerts {
				c, err := x509.ParseCertificate(raw)
				if err != nil {
					return fmt.Errorf("parse peer certificate: %w", err)
				}
				certs = append(certs, c)
				if i > 0 {
					inter.AddCert(c)
				}
			}
			leaf := certs[0]
			now := time.Now()
			if now.Before(leaf.NotBefore) || now.After(leaf.NotAfter) {
				return errors.New("server certificate expired or not yet valid")
			}

			sum := sha256.Sum256(leaf.RawSubjectPublicKeyInfo)
			spki := base64.StdEncoding.EncodeToString(sum[:])

			if pool != nil {
				opts := x509.VerifyOptions{
					Roots:         pool,
					Intermediates: inter,
					CurrentTime:   now,
				}
				if serverHost != "" {
					opts.DNSName = serverHost
				}
				if _, err := leaf.Verify(opts); err != nil {
					return fmt.Errorf("TLS root CA verification failed: %w", err)
				}
			} else if strings.TrimSpace(pinnedSPKI) != "" {
				if subtle.ConstantTimeCompare([]byte(spki), []byte(strings.TrimSpace(pinnedSPKI))) != 1 {
					return errors.New("TLS server public key pin mismatch")
				}
			}

			if capturedSPKI != nil {
				*capturedSPKI = spki
			}
			if capturedLeaf != nil {
				*capturedLeaf = leaf
			}
			return nil
		},
	}, nil
}

func buildSSOTicket(e2eKeyHex, username, phoneDeviceID, targetPCID string) (string, error) {
	keyBytes, err := hex.DecodeString(strings.TrimSpace(e2eKeyHex))
	if err != nil || len(keyBytes) != 32 {
		return "", errors.New("invalid e2eKey")
	}
	var nonce [16]byte
	if _, err := rand.Read(nonce[:]); err != nil {
		return "", err
	}
	now := time.Now().Unix()
	claims := struct {
		V   int    `json:"v"`
		U   string `json:"u"`
		D   string `json:"d"`
		T   string `json:"t,omitempty"`
		Iat int64  `json:"iat"`
		Exp int64  `json:"exp"`
		N   string `json:"n"`
	}{
		V:   3,
		U:   username,
		D:   phoneDeviceID,
		T:   strings.TrimSpace(targetPCID),
		Iat: now,
		Exp: now + ssoTTLSeconds,
		N:   hex.EncodeToString(nonce[:]),
	}
	raw, err := json.Marshal(claims)
	if err != nil {
		return "", err
	}
	payloadB64 := base64.RawURLEncoding.EncodeToString(raw)
	mac := hmac.New(sha256.New, keyBytes)
	_, _ = mac.Write([]byte("agy-sso-v3:" + payloadB64))
	sigB64 := base64.RawURLEncoding.EncodeToString(mac.Sum(nil))
	return payloadB64 + "." + sigB64, nil
}

// EnrollAccount logs into agy-coord using username + password, registers an
// ephemeral WireGuard keypair, and returns a complete Config JSON string ready
// for Manager.Configure(...) and secure local persistence.
func EnrollAccount(requestJSON string) (string, error) {
	var req enrollAccountRequest
	if err := json.Unmarshal([]byte(requestJSON), &req); err != nil {
		return "", fmt.Errorf("invalid enroll request json: %w", err)
	}

	serverAddr, serverHost, err := normalizeServerAddr(req.ServerAddr)
	if err != nil {
		return "", err
	}
	normUser, authKeyB64, e2eKeyHex, err := deriveClientKeys(req.Username, req.Password)
	if err != nil {
		return "", err
	}
	devType := strings.ToLower(strings.TrimSpace(req.DeviceType))
	if devType != "android" && devType != "ios" && devType != "pc" {
		devType = "android"
	}
	devName := strings.TrimSpace(req.DeviceName)
	if devName == "" {
		devName = devType
	}

	privB64, pubB64, err := generateWGKeyPair()
	if err != nil {
		return "", err
	}

	var capturedSPKI string
	var capturedLeaf *x509.Certificate
	tlsCfg, err := buildPinnedTLSConfig(serverHost, req.RootCAPEM, req.PinnedSPKI, &capturedSPKI, &capturedLeaf)
	if err != nil {
		return "", err
	}

	httpClient := &http.Client{
		Timeout: 15 * time.Second,
		Transport: &http.Transport{
			TLSClientConfig: tlsCfg,
		},
	}

	payload, err := json.Marshal(map[string]any{
		"username":         normUser,
		"authKey":          authKeyB64,
		"deviceType":       devType,
		"deviceName":       devName,
		"wgPublicKey":      pubB64,
		"existingDeviceId": strings.TrimSpace(req.ExistingDeviceID),
	})
	if err != nil {
		return "", err
	}

	endpointURL := "https://" + serverAddr + "/api/v1/devices/enroll"
	resp, err := httpClient.Post(endpointURL, "application/json", bytes.NewReader(payload))
	if err != nil {
		return "", fmt.Errorf("connect coord server: %w", err)
	}
	defer resp.Body.Close()

	body, err := io.ReadAll(io.LimitReader(resp.Body, 1<<20))
	if err != nil {
		return "", err
	}
	if resp.StatusCode != http.StatusOK {
		var errDoc coordErrorResponse
		if json.Unmarshal(body, &errDoc) == nil && errDoc.Error != "" {
			return "", errors.New(errDoc.Error)
		}
		return "", fmt.Errorf("enroll failed (HTTP %d)", resp.StatusCode)
	}

	var out coordEnrollResponse
	if err := json.Unmarshal(body, &out); err != nil {
		return "", fmt.Errorf("invalid enroll response: %w", err)
	}
	if out.DeviceID == "" || out.DeviceToken == "" || out.WGEndpoint == "" || out.ServerPublicKey == "" || out.AssignedIP == "" {
		return "", errors.New("incomplete enroll response from coord server")
	}

	effectiveRoot := strings.TrimSpace(req.RootCAPEM)
	if effectiveRoot == "" && strings.TrimSpace(out.RootCAPEM) != "" {
		// Verify that the leaf cert we actually talked to chains to the returned RootCAPEM.
		if capturedLeaf != nil {
			pool := x509.NewCertPool()
			if pool.AppendCertsFromPEM([]byte(out.RootCAPEM)) {
				if _, verr := capturedLeaf.Verify(x509.VerifyOptions{Roots: pool, DNSName: serverHost}); verr != nil {
					return "", fmt.Errorf("returned root CA does not verify server leaf certificate: %w", verr)
				}
			}
		}
		effectiveRoot = out.RootCAPEM
	}

	allowed := strings.TrimSpace(out.AllowedIP)
	if allowed == "" {
		allowed = defaultAllowedIP
	}
	targetURL := strings.TrimSpace(out.TargetURL)
	if targetURL == "" {
		targetURL = defaultTargetHTTPS
	}
	mtu := out.MTU
	if mtu < 576 || mtu > 1500 {
		mtu = defaultMTU
	}

	cfg := Config{
		Endpoint:         out.WGEndpoint,
		ClientPrivateKey: privB64,
		ServerPublicKey:  out.ServerPublicKey,
		ClientAddress:    out.AssignedIP,
		AllowedIP:        allowed,
		TargetURL:        targetURL,
		PreferredPort:    defaultPreferredPort,
		MTU:              mtu,
		Mode:             "account",
		ServerAddr:       serverAddr,
		Username:         out.Username,
		DeviceID:         out.DeviceID,
		DeviceToken:      out.DeviceToken,
		E2EKeyHex:        e2eKeyHex,
		SelectedPCID:     out.SelectedPCID,
		RootCAPEM:        effectiveRoot,
		PinnedSPKI:       capturedSPKI,
	}

	cfgBytes, err := json.Marshal(cfg)
	if err != nil {
		return "", err
	}
	return string(cfgBytes), nil
}

// BuildLaunchURL returns the initial WebView URL, attaching a fresh signed
// single-use SSO ticket when operating in account mode.
func (m *Manager) BuildLaunchURL(pcID string) (string, error) {
	m.mu.Lock()
	cfg := m.cfg
	configured := m.configured
	m.mu.Unlock()

	if !configured {
		return "", errors.New("tunnel manager not configured")
	}

	base := strings.TrimRight(strings.TrimSpace(cfg.TargetURL), "/")
	if base == "" {
		base = defaultTargetHTTPS
	}
	if cfg.Mode != "account" || strings.TrimSpace(cfg.E2EKeyHex) == "" {
		return base + "/", nil
	}

	targetPC := strings.TrimSpace(pcID)
	if targetPC == "" {
		targetPC = strings.TrimSpace(cfg.SelectedPCID)
	}
	ticket, err := buildSSOTicket(cfg.E2EKeyHex, cfg.Username, cfg.DeviceID, targetPC)
	if err != nil {
		return "", err
	}
	return base + "/__agy/sso?ticket=" + url.QueryEscape(ticket), nil
}

// ExportConfigJSON serializes the current Config (including updated SelectedPCID).
func (m *Manager) ExportConfigJSON() string {
	m.mu.Lock()
	defer m.mu.Unlock()
	if !m.configured {
		return ""
	}
	b, _ := json.Marshal(m.cfg)
	return string(b)
}

// QueryPCs fetches the account's PC list over the active WireGuard tunnel.
func (m *Manager) QueryPCs() (string, error) {
	client, baseURL, token, err := m.internalTunnelHTTPClient()
	if err != nil {
		return "", err
	}
	req, err := http.NewRequest(http.MethodGet, baseURL+"/__coord/api/v1/pcs", nil)
	if err != nil {
		return "", err
	}
	if token != "" {
		req.Header.Set("Authorization", "Bearer "+token)
	}
	resp, err := client.Do(req)
	if err != nil {
		return "", fmt.Errorf("query pcs: %w", err)
	}
	defer resp.Body.Close()

	body, err := io.ReadAll(io.LimitReader(resp.Body, 1<<20))
	if err != nil {
		return "", err
	}
	if resp.StatusCode != http.StatusOK {
		return "", fmt.Errorf("query pcs failed (HTTP %d)", resp.StatusCode)
	}

	var parsed struct {
		SelectedPCID string `json:"selectedPcId"`
	}
	if json.Unmarshal(body, &parsed) == nil && parsed.SelectedPCID != "" {
		m.mu.Lock()
		m.cfg.SelectedPCID = parsed.SelectedPCID
		m.mu.Unlock()
	}
	return string(body), nil
}

// SwitchPC switches the coordinator's active target PC for this phone and
// returns a fresh SSO launch URL pointing to that PC.
func (m *Manager) SwitchPC(pcID string) (string, error) {
	pcID = strings.TrimSpace(pcID)
	if pcID == "" {
		return "", errors.New("pcId is required")
	}

	client, baseURL, token, err := m.internalTunnelHTTPClient()
	if err != nil {
		return "", err
	}
	payload, _ := json.Marshal(map[string]string{"pcId": pcID})
	req, err := http.NewRequest(http.MethodPost, baseURL+"/__coord/api/v1/select-pc", bytes.NewReader(payload))
	if err != nil {
		return "", err
	}
	req.Header.Set("Content-Type", "application/json")
	if token != "" {
		req.Header.Set("Authorization", "Bearer "+token)
	}
	resp, err := client.Do(req)
	if err != nil {
		return "", fmt.Errorf("switch pc: %w", err)
	}
	defer resp.Body.Close()

	body, _ := io.ReadAll(io.LimitReader(resp.Body, 64*1024))
	if resp.StatusCode != http.StatusOK {
		var errDoc coordErrorResponse
		if json.Unmarshal(body, &errDoc) == nil && errDoc.Error != "" {
			return "", errors.New(errDoc.Error)
		}
		return "", fmt.Errorf("switch pc failed (HTTP %d)", resp.StatusCode)
	}

	m.mu.Lock()
	m.cfg.SelectedPCID = pcID
	m.mu.Unlock()
	return m.BuildLaunchURL(pcID)
}

// LogoutAccount notifies agy-coord to revoke this device token/peer and stops the local tunnel.
func (m *Manager) LogoutAccount() error {
	m.mu.Lock()
	cfg := m.cfg
	m.mu.Unlock()

	var logoutErr error
	if cfg.Mode == "account" && strings.TrimSpace(cfg.ServerAddr) != "" && strings.TrimSpace(cfg.DeviceToken) != "" {
		if serverAddr, serverHost, err := normalizeServerAddr(cfg.ServerAddr); err == nil {
			if tlsCfg, terr := buildPinnedTLSConfig(serverHost, cfg.RootCAPEM, cfg.PinnedSPKI, nil, nil); terr == nil {
				client := &http.Client{
					Timeout: 3 * time.Second,
					Transport: &http.Transport{
						TLSClientConfig: tlsCfg,
					},
				}
				req, rerr := http.NewRequest(http.MethodPost, "https://"+serverAddr+"/api/v1/devices/logout", nil)
				if rerr == nil {
					req.Header.Set("Authorization", "Bearer "+cfg.DeviceToken)
					resp, derr := client.Do(req)
					if derr != nil {
						logoutErr = derr
					} else {
						_ = resp.Body.Close()
					}
				}
			}
		}
	}

	m.Stop()
	return logoutErr
}

func (m *Manager) internalTunnelHTTPClient() (*http.Client, string, string, error) {
	m.mu.Lock()
	cfg := m.cfg
	tnet := m.tnet
	configured := m.configured
	m.mu.Unlock()

	if !configured || tnet == nil {
		return nil, "", "", errors.New("tunnel is not running")
	}

	base := strings.TrimRight(strings.TrimSpace(cfg.TargetURL), "/")
	if base == "" {
		base = defaultTargetHTTPS
	}
	u, err := url.Parse(base)
	if err != nil {
		return nil, "", "", fmt.Errorf("invalid targetURL: %w", err)
	}

	tlsCfg, err := buildPinnedTLSConfig(u.Hostname(), cfg.RootCAPEM, cfg.PinnedSPKI, nil, nil)
	if err != nil {
		return nil, "", "", err
	}

	client := &http.Client{
		Timeout: 10 * time.Second,
		Transport: &http.Transport{
			DialContext:       tnet.DialContext,
			TLSClientConfig:   tlsCfg,
			DisableKeepAlives: true,
		},
	}
	return client, base, cfg.DeviceToken, nil
}
