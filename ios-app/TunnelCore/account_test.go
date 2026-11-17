package tunnelcore

import (
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/hmac"
	"crypto/rand"
	"crypto/sha256"
	"crypto/tls"
	"crypto/x509"
	"crypto/x509/pkix"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"encoding/pem"
	"fmt"
	"io"
	"math/big"
	"net"
	"net/http"
	"net/netip"
	"net/url"
	"strings"
	"sync"
	"testing"
	"time"

	"golang.zx2c4.com/wireguard/conn"
	"golang.zx2c4.com/wireguard/device"
	"golang.zx2c4.com/wireguard/tun/netstack"
)

func generateTestPKI(t *testing.T, ips []net.IP) (rootPEM string, tlsCert tls.Certificate) {
	t.Helper()

	caKey, err := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	if err != nil {
		t.Fatal(err)
	}
	caTmpl := &x509.Certificate{
		SerialNumber:          big.NewInt(1),
		Subject:               pkix.Name{CommonName: "Test Root CA"},
		NotBefore:             time.Now().Add(-time.Hour),
		NotAfter:              time.Now().Add(24 * time.Hour),
		KeyUsage:              x509.KeyUsageCertSign | x509.KeyUsageCRLSign,
		BasicConstraintsValid: true,
		IsCA:                  true,
	}
	caDER, err := x509.CreateCertificate(rand.Reader, caTmpl, caTmpl, &caKey.PublicKey, caKey)
	if err != nil {
		t.Fatal(err)
	}
	caCert, _ := x509.ParseCertificate(caDER)

	leafKey, err := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	if err != nil {
		t.Fatal(err)
	}
	leafTmpl := &x509.Certificate{
		SerialNumber: big.NewInt(2),
		Subject:      pkix.Name{CommonName: "Test Relay"},
		NotBefore:    time.Now().Add(-time.Hour),
		NotAfter:     time.Now().Add(24 * time.Hour),
		KeyUsage:     x509.KeyUsageDigitalSignature | x509.KeyUsageKeyEncipherment,
		ExtKeyUsage:  []x509.ExtKeyUsage{x509.ExtKeyUsageServerAuth},
		IPAddresses:  ips,
	}
	leafDER, err := x509.CreateCertificate(rand.Reader, leafTmpl, caCert, &leafKey.PublicKey, caKey)
	if err != nil {
		t.Fatal(err)
	}

	rootBytes := pem.EncodeToMemory(&pem.Block{Type: "CERTIFICATE", Bytes: caDER})
	leafBytes := pem.EncodeToMemory(&pem.Block{Type: "CERTIFICATE", Bytes: leafDER})
	leafKeyDER, _ := x509.MarshalECPrivateKey(leafKey)
	leafKeyBytes := pem.EncodeToMemory(&pem.Block{Type: "EC PRIVATE KEY", Bytes: leafKeyDER})

	pair, err := tls.X509KeyPair(leafBytes, leafKeyBytes)
	if err != nil {
		t.Fatal(err)
	}
	return string(rootBytes), pair
}

func TestAccountEnrollQuerySwitchAndLogout(t *testing.T) {
	srvPrivB64, srvPubB64, srvPrivHex, _ := genWGKeyPair(t)
	_ = srvPrivB64
	srvUDPPort := freeUDPPort(t)

	rootPEM, srvTLSCert := generateTestPKI(t, []net.IP{net.ParseIP("127.0.0.1"), net.ParseIP("10.8.0.1")})

	// Set up in-memory WireGuard hub at 10.8.0.1
	srvTun, srvNet, err := netstack.CreateNetTUN([]netip.Addr{netip.MustParseAddr("10.8.0.1")}, nil, defaultMTU)
	if err != nil {
		t.Fatalf("CreateNetTUN: %v", err)
	}
	srvDev := device.NewDevice(srvTun, conn.NewDefaultBind(), device.NewLogger(device.LogLevelError, "[hub] "))
	t.Cleanup(func() { srvDev.Close() })

	if err := srvDev.IpcSet(fmt.Sprintf("private_key=%s\nlisten_port=%d\n", srvPrivHex, srvUDPPort)); err != nil {
		t.Fatalf("hub IpcSet: %v", err)
	}
	if err := srvDev.Up(); err != nil {
		t.Fatalf("hub Up: %v", err)
	}

	var mu sync.Mutex
	selectedPC := "pc_1"
	loggedOut := false

	// Internal HTTPS server on 10.8.0.1:443 inside netstack
	intLn, err := srvNet.ListenTCP(&net.TCPAddr{IP: net.ParseIP("10.8.0.1"), Port: 443})
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { _ = intLn.Close() })

	intMux := http.NewServeMux()
	intMux.HandleFunc("/__coord/api/v1/pcs", func(w http.ResponseWriter, r *http.Request) {
		if r.Header.Get("Authorization") != "Bearer tok_phone_1" {
			http.Error(w, "unauthorized", http.StatusUnauthorized)
			return
		}
		mu.Lock()
		sel := selectedPC
		mu.Unlock()
		_ = json.NewEncoder(w).Encode(map[string]any{
			"username":     "alice",
			"selectedPcId": sel,
			"pcs": []map[string]any{
				{"id": "pc_1", "name": "Home-PC", "ip": "10.8.0.10", "online": true, "lsReady": true, "lastSeenSec": 0},
				{"id": "pc_2", "name": "Office-PC", "ip": "10.8.0.11", "online": true, "lsReady": false, "lastSeenSec": 5},
			},
		})
	})
	intMux.HandleFunc("/__coord/api/v1/select-pc", func(w http.ResponseWriter, r *http.Request) {
		var body struct {
			PCID string `json:"pcId"`
		}
		_ = json.NewDecoder(r.Body).Decode(&body)
		mu.Lock()
		selectedPC = body.PCID
		mu.Unlock()
		_ = json.NewEncoder(w).Encode(map[string]any{"ok": true, "selectedPcId": body.PCID})
	})
	intSrv := &http.Server{Handler: intMux}
	go func() {
		_ = intSrv.Serve(tls.NewListener(intLn, &tls.Config{
			MinVersion:   tls.VersionTLS13,
			Certificates: []tls.Certificate{srvTLSCert},
		}))
	}()
	t.Cleanup(func() { _ = intSrv.Close() })

	// Public TLS 1.3 bootstrap server on 127.0.0.1:0
	_, expectedAuth, expectedE2E, err := deriveClientKeys("Alice", "secret-pass-123")
	if err != nil {
		t.Fatal(err)
	}

	pubLn, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { _ = pubLn.Close() })

	pubMux := http.NewServeMux()
	pubMux.HandleFunc("/api/v1/devices/enroll", func(w http.ResponseWriter, r *http.Request) {
		rawBody, _ := io.ReadAll(r.Body)
		if strings.Contains(string(rawBody), expectedE2E) || strings.Contains(string(rawBody), "secret-pass-123") {
			t.Fatalf("enroll request leaked e2eKey or raw password: %s", string(rawBody))
		}
		var req struct {
			Username    string `json:"username"`
			AuthKey     string `json:"authKey"`
			WGPublicKey string `json:"wgPublicKey"`
		}
		_ = json.Unmarshal(rawBody, &req)
		if req.Username != "alice" || req.AuthKey != expectedAuth {
			http.Error(w, `{"error":"bad auth"}`, http.StatusUnauthorized)
			return
		}
		pubBytes, _ := base64.StdEncoding.DecodeString(req.WGPublicKey)
		if err := srvDev.IpcSet(fmt.Sprintf("public_key=%s\nallowed_ip=10.8.0.12/32\n", hex.EncodeToString(pubBytes))); err != nil {
			t.Fatalf("add peer to hub: %v", err)
		}
		_ = json.NewEncoder(w).Encode(map[string]any{
			"deviceId":        "dev_phone_1",
			"deviceToken":     "tok_phone_1",
			"username":        "alice",
			"assignedIP":      "10.8.0.12",
			"wgEndpoint":      fmt.Sprintf("127.0.0.1:%d", srvUDPPort),
			"serverPublicKey": srvPubB64,
			"allowedIP":       "10.8.0.1/32",
			"targetURL":       "https://10.8.0.1",
			"mtu":             1280,
			"rootCAPEM":       rootPEM,
			"selectedPcId":    "pc_1",
			"pcs": []map[string]any{
				{"id": "pc_1", "name": "Home-PC", "ip": "10.8.0.10", "online": true},
			},
		})
	})
	pubMux.HandleFunc("/api/v1/devices/logout", func(w http.ResponseWriter, r *http.Request) {
		mu.Lock()
		loggedOut = true
		mu.Unlock()
		_ = json.NewEncoder(w).Encode(map[string]any{"ok": true})
	})

	pubSrv := &http.Server{Handler: pubMux}
	go func() {
		_ = pubSrv.Serve(tls.NewListener(pubLn, &tls.Config{
			MinVersion:   tls.VersionTLS13,
			Certificates: []tls.Certificate{srvTLSCert},
		}))
	}()
	t.Cleanup(func() { _ = pubSrv.Close() })

	// 1. Test SPKI mismatch rejection
	badReq, _ := json.Marshal(map[string]any{
		"serverAddr": pubLn.Addr().String(),
		"username":   "Alice",
		"password":   "secret-pass-123",
		"deviceType": "android",
		"deviceName": "Pixel-8",
		"pinnedSPKI": "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
	})
	if _, err := EnrollAccount(string(badReq)); err == nil {
		t.Fatal("expected SPKI mismatch to fail")
	}

	// 2. Test TOFU + RootCA enrollment
	enrollReq, _ := json.Marshal(map[string]any{
		"serverAddr": pubLn.Addr().String(),
		"username":   "Alice",
		"password":   "secret-pass-123",
		"deviceType": "android",
		"deviceName": "Pixel-8",
	})
	cfgJSON, err := EnrollAccount(string(enrollReq))
	if err != nil {
		t.Fatalf("EnrollAccount: %v", err)
	}

	var parsed Config
	if err := json.Unmarshal([]byte(cfgJSON), &parsed); err != nil {
		t.Fatal(err)
	}
	parsed.PreferredPort = -1 // isolated dynamic SOCKS5 port for test
	cfgBytes, _ := json.Marshal(parsed)

	mgr := NewEmptyManager()
	if err := mgr.Configure(string(cfgBytes)); err != nil {
		t.Fatalf("Configure: %v", err)
	}
	t.Cleanup(func() { mgr.Stop() })

	if _, err := mgr.Start(); err != nil {
		t.Fatalf("Start: %v", err)
	}

	// 3. QueryPCs over WireGuard + TLS
	pcsJSON, err := mgr.QueryPCs()
	if err != nil {
		t.Fatalf("QueryPCs: %v", err)
	}
	if !strings.Contains(pcsJSON, "Office-PC") {
		t.Fatalf("unexpected QueryPCs response: %s", pcsJSON)
	}

	// 4. SwitchPC to pc_2 and verify returned SSO ticket signature
	launchURL, err := mgr.SwitchPC("pc_2")
	if err != nil {
		t.Fatalf("SwitchPC: %v", err)
	}
	u, err := url.Parse(launchURL)
	if err != nil {
		t.Fatal(err)
	}
	ticket := u.Query().Get("ticket")
	parts := strings.Split(ticket, ".")
	if len(parts) != 2 {
		t.Fatalf("invalid ticket format: %q", ticket)
	}
	e2eBytes, _ := hex.DecodeString(expectedE2E)
	mac := hmac.New(sha256.New, e2eBytes)
	_, _ = mac.Write([]byte("agy-sso-v3:" + parts[0]))
	wantSig := base64.RawURLEncoding.EncodeToString(mac.Sum(nil))
	if parts[1] != wantSig {
		t.Fatalf("SSO ticket HMAC mismatch: got %s want %s", parts[1], wantSig)
	}

	claimsRaw, _ := base64.RawURLEncoding.DecodeString(parts[0])
	var claims struct {
		U string `json:"u"`
		D string `json:"d"`
		T string `json:"t"`
	}
	_ = json.Unmarshal(claimsRaw, &claims)
	if claims.U != "alice" || claims.D != "dev_phone_1" || claims.T != "pc_2" {
		t.Fatalf("unexpected SSO claims: %+v", claims)
	}

	if !strings.Contains(mgr.ExportConfigJSON(), `"selectedPcId":"pc_2"`) {
		t.Fatalf("ExportConfigJSON did not persist selectedPcId: %s", mgr.ExportConfigJSON())
	}

	// 5. LogoutAccount sends logout and stops tunnel
	if err := mgr.LogoutAccount(); err != nil {
		t.Fatalf("LogoutAccount: %v", err)
	}
	mu.Lock()
	wasLoggedOut := loggedOut
	mu.Unlock()
	if !wasLoggedOut {
		t.Fatal("expected logout endpoint to be called")
	}
	if mgr.Port() != 0 {
		t.Fatalf("expected SOCKS5 port 0 after logout, got %d", mgr.Port())
	}
}
