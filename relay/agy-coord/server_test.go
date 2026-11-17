package main

import (
	"bufio"
	"bytes"
	"crypto/rand"
	"crypto/tls"
	"crypto/x509"
	"encoding/base64"
	"encoding/json"
	"encoding/pem"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/http/httptest"
	"net/url"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"testing"
	"time"
)

type mockWG struct {
	mu      sync.Mutex
	peers   map[string]string
	removed []string
}

func newMockWG() *mockWG {
	return &mockWG{peers: make(map[string]string)}
}

func (m *mockWG) SetPeer(pub, ip string) error {
	m.mu.Lock()
	defer m.mu.Unlock()
	m.peers[pub] = ip
	return nil
}

func (m *mockWG) RemovePeer(pub string) error {
	m.mu.Lock()
	defer m.mu.Unlock()
	delete(m.peers, pub)
	m.removed = append(m.removed, pub)
	return nil
}

func (m *mockWG) SyncAll(peers []WGPeer) error {
	m.mu.Lock()
	defer m.mu.Unlock()
	for _, p := range peers {
		m.peers[p.PublicKey] = p.AllowedIP
	}
	return nil
}

func genFakeWGPub(t *testing.T) string {
	t.Helper()
	b := make([]byte, 32)
	if _, err := rand.Read(b); err != nil {
		t.Fatal(err)
	}
	return base64.StdEncoding.EncodeToString(b)
}

func TestDeriveClientKeysAndCertInit(t *testing.T) {
	u1, a1, e1, err := DeriveClientKeys(" Alice ", "correct-horse-1")
	if err != nil {
		t.Fatalf("DeriveClientKeys: %v", err)
	}
	u2, a2, e2, err := DeriveClientKeys("alice", "correct-horse-1")
	if err != nil {
		t.Fatalf("DeriveClientKeys second: %v", err)
	}
	if u1 != "alice" || u1 != u2 || a1 != a2 || e1 != e2 {
		t.Fatalf("expected deterministic normalized derivation, got (%q,%q,%q) vs (%q,%q,%q)", u1, a1, e1, u2, a2, e2)
	}
	if a1 == e1 {
		t.Fatal("authKey and e2eKey must be independent")
	}

	dir := t.TempDir()
	ips := []net.IP{net.ParseIP("127.0.0.1"), net.ParseIP("10.8.0.1")}
	if err := CertInit(ips, dir); err != nil {
		t.Fatalf("CertInit: %v", err)
	}

	rootPEM, err := os.ReadFile(filepath.Join(dir, "root.crt"))
	if err != nil {
		t.Fatal(err)
	}
	srvPEM, err := os.ReadFile(filepath.Join(dir, "server.crt"))
	if err != nil {
		t.Fatal(err)
	}
	pool := x509.NewCertPool()
	if !pool.AppendCertsFromPEM(rootPEM) {
		t.Fatal("failed to parse root CA")
	}
	block, _ := pem.Decode(srvPEM)
	leaf, err := x509.ParseCertificate(block.Bytes)
	if err != nil {
		t.Fatal(err)
	}
	if _, err := leaf.Verify(x509.VerifyOptions{Roots: pool, DNSName: "10.8.0.1"}); err != nil {
		t.Fatalf("leaf verify failed for 10.8.0.1: %v", err)
	}
}

func TestEnrollRateLimitMultiPCAndProxy(t *testing.T) {
	dir := t.TempDir()
	if err := CertInit([]net.IP{net.ParseIP("127.0.0.1"), net.ParseIP("10.8.0.1")}, dir); err != nil {
		t.Fatal(err)
	}
	rootPEM, err := os.ReadFile(filepath.Join(dir, "root.crt"))
	if err != nil {
		t.Fatal(err)
	}

	wg := newMockWG()
	store, err := OpenStore(filepath.Join(dir, "state.json"), wg)
	if err != nil {
		t.Fatal(err)
	}
	if err := store.AddUser("alice", "alice-secret-123"); err != nil {
		t.Fatal(err)
	}
	if err := store.AddUser("bob", "bob-secret-456"); err != nil {
		t.Fatal(err)
	}

	// Start two mock PC backends on 127.0.0.1 with a shared BackendPort?
	// We use a single dynamic listener port and inspect target IP via custom Transport that routes 10.8.0.10 -> pc1, 10.8.0.11 -> pc2.
	pc1 := httptest.NewServer(newMockPCBackend(t, "PC-ONE"))
	defer pc1.Close()
	pc2 := httptest.NewServer(newMockPCBackend(t, "PC-TWO"))
	defer pc2.Close()

	pc1URL, _ := url.Parse(pc1.URL)
	pc2URL, _ := url.Parse(pc2.URL)

	routeTransport := &testIPRouterTransport{
		routes: map[string]string{
			"10.8.0.10:8765": pc1URL.Host,
			"10.8.0.11:8765": pc2URL.Host,
		},
	}

	coord := NewCoordServer(ServerConfig{
		Store:       store,
		WGEndpoint:  "203.0.113.10:51820",
		WGServerPub: genFakeWGPub(t),
		RootCAPEM:   string(rootPEM),
		BackendPort: 8765,
		Transport:   routeTransport,
	})
	pubHandler := coord.PublicHandler()
	intHandler := coord.InternalHandler()

	_, aliceAuth, _, _ := DeriveClientKeys("alice", "alice-secret-123")
	_, bobAuth, _, _ := DeriveClientKeys("bob", "bob-secret-456")

	// 1. Test rate limiting on wrong password
	for i := 0; i < 5; i++ {
		rec := doJSON(t, pubHandler, "POST", "/api/v1/devices/enroll", "198.51.100.9:1234", "", map[string]any{
			"username":    "alice",
			"authKey":     "wrong-key",
			"deviceType":  "android",
			"deviceName":  "Pixel",
			"wgPublicKey": genFakeWGPub(t),
		})
		if rec.Code != http.StatusUnauthorized {
			t.Fatalf("attempt %d status = %d, want 401", i, rec.Code)
		}
	}
	rec := doJSON(t, pubHandler, "POST", "/api/v1/devices/enroll", "198.51.100.9:1234", "", map[string]any{
		"username":    "alice",
		"authKey":     aliceAuth,
		"deviceType":  "android",
		"deviceName":  "Pixel",
		"wgPublicKey": genFakeWGPub(t),
	})
	if rec.Code != http.StatusTooManyRequests {
		t.Fatalf("6th attempt status = %d, want 429", rec.Code)
	}

	// 2. Enroll PC-1, PC-2, Phone for alice
	pc1Pub := genFakeWGPub(t)
	pc1Resp := enrollViaHandler(t, pubHandler, "198.51.100.20:1111", enrollRequest{
		Username:    "alice",
		AuthKey:     aliceAuth,
		DeviceType:  "pc",
		DeviceName:  "Home-PC",
		WGPublicKey: pc1Pub,
	})
	if pc1Resp.AssignedIP != "10.8.0.10" {
		t.Fatalf("pc1 IP = %s, want 10.8.0.10", pc1Resp.AssignedIP)
	}

	pc2Resp := enrollViaHandler(t, pubHandler, "198.51.100.21:1111", enrollRequest{
		Username:    "alice",
		AuthKey:     aliceAuth,
		DeviceType:  "pc",
		DeviceName:  "Office-PC",
		WGPublicKey: genFakeWGPub(t),
	})
	if pc2Resp.AssignedIP != "10.8.0.11" {
		t.Fatalf("pc2 IP = %s, want 10.8.0.11", pc2Resp.AssignedIP)
	}

	phoneResp := enrollViaHandler(t, pubHandler, "198.51.100.22:1111", enrollRequest{
		Username:    "alice",
		AuthKey:     aliceAuth,
		DeviceType:  "android",
		DeviceName:  "Phone-A",
		WGPublicKey: genFakeWGPub(t),
	})
	if phoneResp.AssignedIP != "10.8.0.12" {
		t.Fatalf("phone IP = %s, want 10.8.0.12", phoneResp.AssignedIP)
	}

	// Re-enroll PC-1 with new WG key -> keeps 10.8.0.10 & removes old key
	pc1NewPub := genFakeWGPub(t)
	pc1Re := enrollViaHandler(t, pubHandler, "198.51.100.20:2222", enrollRequest{
		Username:         "alice",
		AuthKey:          aliceAuth,
		DeviceType:       "pc",
		DeviceName:       "Home-PC",
		WGPublicKey:      pc1NewPub,
		ExistingDeviceID: pc1Resp.DeviceID,
	})
	if pc1Re.DeviceID != pc1Resp.DeviceID || pc1Re.AssignedIP != "10.8.0.10" {
		t.Fatalf("re-enroll did not preserve ID/IP: %+v", pc1Re)
	}
	if _, stillPresent := wg.peers[pc1Pub]; stillPresent {
		t.Fatal("old pc1 WG public key should have been removed")
	}

	// 3. Enroll Bob's PC to verify cross-user isolation
	bobPC := enrollViaHandler(t, pubHandler, "198.51.100.30:1111", enrollRequest{
		Username:    "bob",
		AuthKey:     bobAuth,
		DeviceType:  "pc",
		DeviceName:  "Bob-PC",
		WGPublicKey: genFakeWGPub(t),
	})

	// Cross-user select-pc must fail
	selErr := doInternalJSON(t, intHandler, "POST", "/__coord/api/v1/select-pc", phoneResp.AssignedIP, phoneResp.DeviceToken, map[string]any{
		"pcId": bobPC.DeviceID,
	})
	if selErr.Code == http.StatusOK {
		t.Fatal("expected cross-user select-pc to fail")
	}

	// 4. Heartbeat from PC-2 makes PC-2 preferred; select-pc switches back to PC-1
	hb := doInternalJSON(t, intHandler, "POST", "/__coord/api/v1/heartbeat", pc2Resp.AssignedIP, pc2Resp.DeviceToken, map[string]any{
		"lsReady": true,
	})
	if hb.Code != http.StatusOK {
		t.Fatalf("heartbeat failed: %d %s", hb.Code, hb.Body.String())
	}

	// Verify proxy headers & routing to PC-1 after select-pc
	selOK := doInternalJSON(t, intHandler, "POST", "/__coord/api/v1/select-pc", phoneResp.AssignedIP, phoneResp.DeviceToken, map[string]any{
		"pcId": pc1Resp.DeviceID,
	})
	if selOK.Code != http.StatusOK {
		t.Fatalf("select-pc failed: %d %s", selOK.Code, selOK.Body.String())
	}

	proxied := doInternalReq(t, intHandler, "GET", "/hello?x=1", phoneResp.AssignedIP, "")
	if proxied.Code != http.StatusOK {
		t.Fatalf("proxied GET = %d %s", proxied.Code, proxied.Body.String())
	}
	var gotEcho map[string]string
	_ = json.Unmarshal(proxied.Body.Bytes(), &gotEcho)
	if gotEcho["backend"] != "PC-ONE" || gotEcho["xff"] != "10.8.0.12" || gotEcho["xfp"] != "https" || gotEcho["xfh"] != "10.8.0.1" {
		t.Fatalf("unexpected proxied echo: %+v", gotEcho)
	}

	// Verify SSO ticket `t` claim atomically switches target PC to PC-2
	claimsJSON, _ := json.Marshal(map[string]any{"v": 3, "u": "alice", "d": phoneResp.DeviceID, "t": pc2Resp.DeviceID, "iat": time.Now().Unix(), "exp": time.Now().Add(60 * time.Second).Unix(), "n": "0123456789abcdef"})
	fakeTicket := base64.RawURLEncoding.EncodeToString(claimsJSON) + ".fakesig"
	ssoRec := doInternalReq(t, intHandler, "GET", "/__agy/sso?ticket="+url.QueryEscape(fakeTicket), phoneResp.AssignedIP, "")
	if ssoRec.Code != http.StatusOK {
		t.Fatalf("sso proxy = %d", ssoRec.Code)
	}
	_ = json.Unmarshal(ssoRec.Body.Bytes(), &gotEcho)
	if gotEcho["backend"] != "PC-TWO" {
		t.Fatalf("expected SSO ticket t claim to switch to PC-TWO, got %+v", gotEcho)
	}

	// 5. Real WebSocket 101 Switching Protocols over InternalHandler (via loopback TCP server)
	gwSrv := httptest.NewServer(intHandler)
	defer gwSrv.Close()
	gwURL, _ := url.Parse(gwSrv.URL)
	conn, err := net.DialTimeout("tcp", gwURL.Host, 3*time.Second)
	if err != nil {
		t.Fatal(err)
	}
	defer conn.Close()

	reqStr := fmt.Sprintf("GET /connect-websocket HTTP/1.1\r\nHost: 10.8.0.1\r\nConnection: Upgrade\r\nUpgrade: websocket\r\nSec-WebSocket-Version: 13\r\nSec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\nX-Real-Peer-IP: %s\r\n\r\n", phoneResp.AssignedIP)
	if _, err := io.WriteString(conn, reqStr); err != nil {
		t.Fatal(err)
	}
	br := bufio.NewReader(conn)
	resp, err := http.ReadResponse(br, &http.Request{Method: "GET"})
	if err != nil {
		t.Fatalf("ws ReadResponse: %v", err)
	}
	if resp.StatusCode != http.StatusSwitchingProtocols {
		t.Fatalf("ws status = %d, want 101", resp.StatusCode)
	}
	if _, err := io.WriteString(conn, "PING-FRAME\n"); err != nil {
		t.Fatal(err)
	}
	line, err := br.ReadString('\n')
	if err != nil || line != "ECHO:PC-TWO:PING-FRAME\n" {
		t.Fatalf("ws tunnel echo = %q err=%v", line, err)
	}
}

type testIPRouterTransport struct {
	routes map[string]string
}

func (tr *testIPRouterTransport) RoundTrip(r *http.Request) (*http.Response, error) {
	clone := r.Clone(r.Context())
	if mapped, ok := tr.routes[r.URL.Host]; ok {
		clone.URL.Host = mapped
	}
	return http.DefaultTransport.RoundTrip(clone)
}

func newMockPCBackend(t *testing.T, name string) http.Handler {
	t.Helper()
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if strings.EqualFold(r.Header.Get("Upgrade"), "websocket") {
			hj, ok := w.(http.Hijacker)
			if !ok {
				http.Error(w, "no hijack", http.StatusInternalServerError)
				return
			}
			conn, rw, err := hj.Hijack()
			if err != nil {
				return
			}
			defer conn.Close()
			_, _ = io.WriteString(rw, "HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: s3pPLMBiTxaQ9kYGzzhZRbK+xOo=\r\n\r\n")
			_ = rw.Flush()
			line, err := rw.ReadString('\n')
			if err == nil {
				_, _ = io.WriteString(rw, "ECHO:"+name+":"+line)
				_ = rw.Flush()
			}
			return
		}
		writeJSON(w, http.StatusOK, map[string]string{
			"backend": name,
			"path":    r.URL.Path,
			"xff":     r.Header.Get("X-Forwarded-For"),
			"xfh":     r.Header.Get("X-Forwarded-Host"),
			"xfp":     r.Header.Get("X-Forwarded-Proto"),
		})
	})
}

func enrollViaHandler(t *testing.T, h http.Handler, remote string, req enrollRequest) enrollResponse {
	t.Helper()
	rec := doJSON(t, h, "POST", "/api/v1/devices/enroll", remote, "", req)
	if rec.Code != http.StatusOK {
		t.Fatalf("enroll status = %d: %s", rec.Code, rec.Body.String())
	}
	var out enrollResponse
	if err := json.Unmarshal(rec.Body.Bytes(), &out); err != nil {
		t.Fatal(err)
	}
	return out
}

func doJSON(t *testing.T, h http.Handler, method, path, remote, bearer string, body any) *httptest.ResponseRecorder {
	t.Helper()
	raw, _ := json.Marshal(body)
	req := httptest.NewRequest(method, path, bytes.NewReader(raw))
	req.RemoteAddr = remote
	req.Header.Set("Content-Type", "application/json")
	if bearer != "" {
		req.Header.Set("Authorization", "Bearer "+bearer)
	}
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	return rec
}

func doInternalJSON(t *testing.T, h http.Handler, method, path, peerIP, bearer string, body any) *httptest.ResponseRecorder {
	t.Helper()
	raw, _ := json.Marshal(body)
	req := httptest.NewRequest(method, path, bytes.NewReader(raw))
	req.RemoteAddr = "127.0.0.1:44321"
	req.Host = "10.8.0.1"
	req.Header.Set("X-Real-Peer-IP", peerIP)
	req.Header.Set("Content-Type", "application/json")
	if bearer != "" {
		req.Header.Set("Authorization", "Bearer "+bearer)
	}
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	return rec
}

func doInternalReq(t *testing.T, h http.Handler, method, path, peerIP, bearer string) *httptest.ResponseRecorder {
	t.Helper()
	req := httptest.NewRequest(method, path, nil)
	req.RemoteAddr = "127.0.0.1:44321"
	req.Host = "10.8.0.1"
	req.Header.Set("X-Real-Peer-IP", peerIP)
	if bearer != "" {
		req.Header.Set("Authorization", "Bearer "+bearer)
	}
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	return rec
}

func TestPublicTLS13RefreshAndLogout(t *testing.T) {
	dir := t.TempDir()
	if err := CertInit([]net.IP{net.ParseIP("127.0.0.1"), net.ParseIP("10.8.0.1")}, dir); err != nil {
		t.Fatal(err)
	}
	rootPEM, err := os.ReadFile(filepath.Join(dir, "root.crt"))
	if err != nil {
		t.Fatal(err)
	}
	pair, err := tls.LoadX509KeyPair(filepath.Join(dir, "server.crt"), filepath.Join(dir, "server.key"))
	if err != nil {
		t.Fatal(err)
	}

	wg := newMockWG()
	store, err := OpenStore(filepath.Join(dir, "state.json"), wg)
	if err != nil {
		t.Fatal(err)
	}
	if err := store.AddUser("alice", "alice-secret-123"); err != nil {
		t.Fatal(err)
	}

	coord := NewCoordServer(ServerConfig{
		Store:       store,
		WGEndpoint:  "203.0.113.10:51820",
		WGServerPub: genFakeWGPub(t),
		RootCAPEM:   string(rootPEM),
	})

	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	srv := &http.Server{
		Handler: coord.PublicHandler(),
		TLSConfig: &tls.Config{
			MinVersion:   tls.VersionTLS13,
			Certificates: []tls.Certificate{pair},
		},
	}
	go func() { _ = srv.Serve(tls.NewListener(ln, srv.TLSConfig)) }()
	defer srv.Close()

	pool := x509.NewCertPool()
	pool.AppendCertsFromPEM(rootPEM)
	client := &http.Client{
		Timeout: 5 * time.Second,
		Transport: &http.Transport{
			TLSClientConfig: &tls.Config{RootCAs: pool, MinVersion: tls.VersionTLS13},
		},
	}
	baseURL := "https://" + ln.Addr().String()

	caResp, err := client.Get(baseURL + "/api/v1/ca.crt")
	if err != nil {
		t.Fatal(err)
	}
	caBody, _ := io.ReadAll(caResp.Body)
	caResp.Body.Close()
	if caResp.StatusCode != http.StatusOK || !bytes.Equal(caBody, rootPEM) {
		t.Fatalf("GET /api/v1/ca.crt failed: %d", caResp.StatusCode)
	}

	_, authKey, _, _ := DeriveClientKeys("alice", "alice-secret-123")
	enrollBody, _ := json.Marshal(enrollRequest{
		Username:    "alice",
		AuthKey:     authKey,
		DeviceType:  "ios",
		DeviceName:  "iPhone-15",
		WGPublicKey: genFakeWGPub(t),
	})
	resp, err := client.Post(baseURL+"/api/v1/devices/enroll", "application/json", bytes.NewReader(enrollBody))
	if err != nil {
		t.Fatal(err)
	}
	var enr enrollResponse
	_ = json.NewDecoder(resp.Body).Decode(&enr)
	resp.Body.Close()
	if resp.StatusCode != http.StatusOK || enr.DeviceToken == "" {
		t.Fatalf("enroll failed: %d %+v", resp.StatusCode, enr)
	}

	// Refresh with rotated WG key
	newPub := genFakeWGPub(t)
	refBody, _ := json.Marshal(map[string]string{"wgPublicKey": newPub})
	refReq, _ := http.NewRequest(http.MethodPost, baseURL+"/api/v1/devices/refresh", bytes.NewReader(refBody))
	refReq.Header.Set("Authorization", "Bearer "+enr.DeviceToken)
	refResp, err := client.Do(refReq)
	if err != nil {
		t.Fatal(err)
	}
	refResp.Body.Close()
	if refResp.StatusCode != http.StatusOK {
		t.Fatalf("refresh status = %d", refResp.StatusCode)
	}
	if _, ok := wg.peers[newPub]; !ok {
		t.Fatal("expected rotated WG key in mock WG")
	}

	// Logout removes peer
	outReq, _ := http.NewRequest(http.MethodPost, baseURL+"/api/v1/devices/logout", nil)
	outReq.Header.Set("Authorization", "Bearer "+enr.DeviceToken)
	outResp, err := client.Do(outReq)
	if err != nil {
		t.Fatal(err)
	}
	outResp.Body.Close()
	if outResp.StatusCode != http.StatusOK {
		t.Fatalf("logout status = %d", outResp.StatusCode)
	}
	if _, ok := wg.peers[newPub]; ok {
		t.Fatal("expected WG peer removed on logout")
	}
}
