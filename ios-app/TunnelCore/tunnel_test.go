package tunnelcore

import (
	"crypto/rand"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/netip"
	"net/url"
	"testing"
	"time"

	"golang.org/x/crypto/curve25519"
	"golang.zx2c4.com/wireguard/conn"
	"golang.zx2c4.com/wireguard/device"
	"golang.zx2c4.com/wireguard/tun/netstack"
)

func genWGKeyPair(t *testing.T) (privB64, pubB64, privHex, pubHex string) {
	t.Helper()
	var priv [32]byte
	if _, err := rand.Read(priv[:]); err != nil {
		t.Fatal(err)
	}
	priv[0] &= 248
	priv[31] &= 127
	priv[31] |= 64

	var pub [32]byte
	curve25519.ScalarBaseMult(&pub, &priv)

	return base64.StdEncoding.EncodeToString(priv[:]),
		base64.StdEncoding.EncodeToString(pub[:]),
		hex.EncodeToString(priv[:]),
		hex.EncodeToString(pub[:])
}

func freeUDPPort(t *testing.T) int {
	t.Helper()
	pc, err := net.ListenPacket("udp4", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	port := pc.LocalAddr().(*net.UDPAddr).Port
	_ = pc.Close()
	return port
}

func TestSOCKS5OverWireGuardNetstackAndLifecycle(t *testing.T) {
	srvPrivB64, srvPubB64, srvPrivHex, _ := genWGKeyPair(t)
	cliPrivB64, _, _, cliPubHex := genWGKeyPair(t)
	_ = srvPrivB64

	srvUDPPort := freeUDPPort(t)

	// In-memory WireGuard server at 10.8.0.1
	srvTun, srvNet, err := netstack.CreateNetTUN([]netip.Addr{netip.MustParseAddr("10.8.0.1")}, nil, defaultMTU)
	if err != nil {
		t.Fatalf("CreateNetTUN server: %v", err)
	}
	srvDev := device.NewDevice(srvTun, conn.NewDefaultBind(), device.NewLogger(device.LogLevelError, "[srv] "))
	t.Cleanup(func() { srvDev.Close() })

	srvIPC := fmt.Sprintf(
		"private_key=%s\nlisten_port=%d\npublic_key=%s\nallowed_ip=10.8.0.3/32\n",
		srvPrivHex, srvUDPPort, cliPubHex,
	)
	if err := srvDev.IpcSet(srvIPC); err != nil {
		t.Fatalf("server IpcSet: %v", err)
	}
	if err := srvDev.Up(); err != nil {
		t.Fatalf("server Up: %v", err)
	}

	ln, err := srvNet.ListenTCP(&net.TCPAddr{IP: net.ParseIP("10.8.0.1"), Port: 8443})
	if err != nil {
		t.Fatalf("server ListenTCP: %v", err)
	}
	t.Cleanup(func() { _ = ln.Close() })

	httpSrv := &http.Server{
		Handler: http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
			w.Header().Set("Content-Type", "text/plain")
			_, _ = io.WriteString(w, "ok:"+r.URL.Path)
		}),
	}
	go func() { _ = httpSrv.Serve(ln) }()
	t.Cleanup(func() { _ = httpSrv.Close() })

	cfgBytes, err := json.Marshal(Config{
		Endpoint:         fmt.Sprintf("127.0.0.1:%d", srvUDPPort),
		ClientPrivateKey: cliPrivB64,
		ServerPublicKey:  srvPubB64,
		ClientAddress:    "10.8.0.3",
		AllowedIP:        "10.8.0.1/32",
		PreferredPort:    -1, // dynamic free port for deterministic test isolation
		MTU:              1280,
	})
	if err != nil {
		t.Fatal(err)
	}

	mgr := NewEmptyManager()
	if err := mgr.Configure(string(cfgBytes)); err != nil {
		t.Fatalf("Configure: %v", err)
	}
	t.Cleanup(func() { mgr.Stop() })

	socksPort, err := mgr.Start()
	if err != nil {
		t.Fatalf("Start: %v", err)
	}
	if socksPort <= 0 {
		t.Fatalf("expected positive SOCKS5 port, got %d", socksPort)
	}

	httpClientForPort := func(port int) *http.Client {
		proxyURL, _ := url.Parse(fmt.Sprintf("socks5h://127.0.0.1:%d", port))
		return &http.Client{
			Timeout: 5 * time.Second,
			Transport: &http.Transport{
				Proxy:             http.ProxyURL(proxyURL),
				DisableKeepAlives: true,
			},
		}
	}

	assertRoundTrip := func(port int, path string) {
		t.Helper()
		resp, err := httpClientForPort(port).Get("http://10.8.0.1:8443" + path)
		if err != nil {
			t.Fatalf("GET %s via SOCKS5:%d failed: %v", path, port, err)
		}
		defer resp.Body.Close()
		body, _ := io.ReadAll(resp.Body)
		if resp.StatusCode != http.StatusOK || string(body) != "ok:"+path {
			t.Fatalf("unexpected response %d %q", resp.StatusCode, string(body))
		}
	}

	assertRoundTrip(socksPort, "/initial")

	// Simulate iOS background -> foreground transition (>1 timer tick so TAI64N advances):
	// SOCKS5 port must remain identical and recover cleanly.
	mgr.PauseForBackground()
	if mgr.Port() != socksPort {
		t.Fatalf("port changed during PauseForBackground: got %d want %d", mgr.Port(), socksPort)
	}
	time.Sleep(50 * time.Millisecond)

	resumedPort, err := mgr.RefreshOnForeground()
	if err != nil {
		t.Fatalf("RefreshOnForeground: %v", err)
	}
	if resumedPort != socksPort {
		t.Fatalf("port changed after RefreshOnForeground: got %d want %d", resumedPort, socksPort)
	}

	assertRoundTrip(resumedPort, "/resumed")
}
