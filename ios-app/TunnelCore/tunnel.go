package tunnelcore

import (
	"context"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"net"
	"net/netip"
	"strings"
	"sync"

	"golang.zx2c4.com/wireguard/conn"
	"golang.zx2c4.com/wireguard/device"
	"golang.zx2c4.com/wireguard/tun"
	"golang.zx2c4.com/wireguard/tun/netstack"
)

const (
	defaultClientAddress = "10.8.0.3"
	defaultAllowedIP     = "10.8.0.1/32"
	defaultPreferredPort = 10808
	defaultMTU           = 1280
	defaultKeepaliveSec  = 25
)

// Config defines the JSON configuration loaded by the mobile apps.
type Config struct {
	Endpoint         string `json:"endpoint"`
	ClientPrivateKey string `json:"clientPrivateKey"`
	ServerPublicKey  string `json:"serverPublicKey"`
	ClientAddress    string `json:"clientAddress"`
	AllowedIP        string `json:"allowedIP,omitempty"`
	TargetURL        string `json:"targetURL,omitempty"`
	PreferredPort    int    `json:"preferredPort,omitempty"`
	MTU              int    `json:"mtu,omitempty"`

	// v3 Account Mode fields (omitted in legacy manual configs)
	Mode         string `json:"mode,omitempty"`
	ServerAddr   string `json:"serverAddr,omitempty"`
	Username     string `json:"username,omitempty"`
	DeviceID     string `json:"deviceId,omitempty"`
	DeviceToken  string `json:"deviceToken,omitempty"`
	E2EKeyHex    string `json:"e2eKey,omitempty"`
	SelectedPCID string `json:"selectedPcId,omitempty"`
	RootCAPEM    string `json:"rootCAPEM,omitempty"`
	PinnedSPKI   string `json:"pinnedSPKI,omitempty"`
}

// Manager owns the local loopback SOCKS5 proxy and userspace WireGuard tunnel.
// All exported methods use gomobile-compatible types.
type Manager struct {
	mu         sync.Mutex
	cfg        Config
	configured bool
	socks      *socks5Server
	dev        *device.Device
	tunDev     tun.Device
	tnet       *netstack.Net
	state      string
	lastErr    string
}

// NewEmptyManager returns an unconfigured Manager for Swift/gomobile callers.
func NewEmptyManager() *Manager {
	return &Manager{state: "idle"}
}

// NewManager parses configJSON and returns a ready Manager.
func NewManager(configJSON string) (*Manager, error) {
	m := NewEmptyManager()
	if err := m.Configure(configJSON); err != nil {
		return nil, err
	}
	return m, nil
}

// Configure validates and stores the JSON tunnel config.
func (m *Manager) Configure(configJSON string) error {
	var raw Config
	if err := json.Unmarshal([]byte(configJSON), &raw); err != nil {
		return fmt.Errorf("invalid tunnel config json: %w", err)
	}
	if strings.TrimSpace(raw.Endpoint) == "" {
		return errors.New("endpoint is required")
	}
	if _, _, err := net.SplitHostPort(strings.TrimSpace(raw.Endpoint)); err != nil {
		return fmt.Errorf("endpoint must be host:port: %w", err)
	}
	if _, err := keyToHex(raw.ClientPrivateKey); err != nil {
		return fmt.Errorf("invalid clientPrivateKey: %w", err)
	}
	if _, err := keyToHex(raw.ServerPublicKey); err != nil {
		return fmt.Errorf("invalid serverPublicKey: %w", err)
	}
	if strings.TrimSpace(raw.ClientAddress) == "" {
		raw.ClientAddress = defaultClientAddress
	}
	if _, err := parseAddr(raw.ClientAddress); err != nil {
		return fmt.Errorf("invalid clientAddress: %w", err)
	}
	if strings.TrimSpace(raw.AllowedIP) == "" {
		raw.AllowedIP = defaultAllowedIP
	}
	if _, err := netip.ParsePrefix(strings.TrimSpace(raw.AllowedIP)); err != nil {
		return fmt.Errorf("invalid allowedIP: %w", err)
	}
	if raw.PreferredPort < 0 {
		raw.PreferredPort = 0
	} else if raw.PreferredPort == 0 || raw.PreferredPort > 65535 {
		raw.PreferredPort = defaultPreferredPort
	}
	if raw.MTU < 576 || raw.MTU > 1500 {
		raw.MTU = defaultMTU
	}

	m.mu.Lock()
	m.cfg = raw
	m.configured = true
	m.lastErr = ""
	m.mu.Unlock()
	return nil
}

// Start ensures the loopback SOCKS5 listener is up and brings up the WireGuard
// userspace tunnel. Repeated calls reuse the same SOCKS5 port.
func (m *Manager) Start() (int, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	return m.startLocked()
}

// RefreshOnForeground rebuilds the userspace WireGuard UDP socket while keeping
// the local SOCKS5 port unchanged so WKWebsiteDataStore proxyConfigurations remain valid.
func (m *Manager) RefreshOnForeground() (int, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	m.closeDeviceLocked()
	return m.startLocked()
}

// PauseForBackground closes only the WireGuard UDP socket while keeping the
// local SOCKS5 port reserved for instant foreground resumption.
func (m *Manager) PauseForBackground() {
	m.mu.Lock()
	defer m.mu.Unlock()
	m.closeDeviceLocked()
	if m.socks != nil {
		m.state = "paused"
	} else {
		m.state = "stopped"
	}
}

// Stop closes both the WireGuard device and the local SOCKS5 listener.
func (m *Manager) Stop() {
	m.mu.Lock()
	defer m.mu.Unlock()
	m.closeDeviceLocked()
	if m.socks != nil {
		m.socks.close()
		m.socks = nil
	}
	m.state = "stopped"
}

// Port returns the active loopback SOCKS5 port, or 0 if not listening.
func (m *Manager) Port() int {
	m.mu.Lock()
	defer m.mu.Unlock()
	if m.socks == nil {
		return 0
	}
	return m.socks.port
}

// StatusJSON returns a JSON snapshot of the tunnel state for the Swift UI.
func (m *Manager) StatusJSON() string {
	m.mu.Lock()
	defer m.mu.Unlock()
	port := 0
	if m.socks != nil {
		port = m.socks.port
	}
	payload := struct {
		State        string `json:"state"`
		SocksPort    int    `json:"socksPort"`
		ClientIP     string `json:"clientAddress"`
		Endpoint     string `json:"endpoint"`
		Mode         string `json:"mode,omitempty"`
		Username     string `json:"username,omitempty"`
		DeviceID     string `json:"deviceId,omitempty"`
		SelectedPCID string `json:"selectedPcId,omitempty"`
		LastError    string `json:"lastError,omitempty"`
	}{
		State:        m.state,
		SocksPort:    port,
		ClientIP:     m.cfg.ClientAddress,
		Endpoint:     m.cfg.Endpoint,
		Mode:         m.cfg.Mode,
		Username:     m.cfg.Username,
		DeviceID:     m.cfg.DeviceID,
		SelectedPCID: m.cfg.SelectedPCID,
		LastError:    m.lastErr,
	}
	b, _ := json.Marshal(payload)
	return string(b)
}

func (m *Manager) startLocked() (int, error) {
	if !m.configured {
		err := errors.New("tunnel manager not configured")
		m.lastErr = err.Error()
		m.state = "error"
		return 0, err
	}

	if m.socks == nil {
		srv, err := newSOCKS5Server(m.cfg.PreferredPort)
		if err != nil {
			m.lastErr = err.Error()
			m.state = "error"
			return 0, err
		}
		m.socks = srv
	}

	if m.dev != nil && m.tnet != nil {
		m.state = "running"
		m.lastErr = ""
		return m.socks.port, nil
	}

	clientAddr, err := parseAddr(m.cfg.ClientAddress)
	if err != nil {
		m.lastErr = err.Error()
		m.state = "error"
		return m.socks.port, err
	}

	privHex, err := keyToHex(m.cfg.ClientPrivateKey)
	if err != nil {
		m.lastErr = err.Error()
		m.state = "error"
		return m.socks.port, err
	}
	peerHex, err := keyToHex(m.cfg.ServerPublicKey)
	if err != nil {
		m.lastErr = err.Error()
		m.state = "error"
		return m.socks.port, err
	}

	resolvedEP, err := net.ResolveUDPAddr("udp", strings.TrimSpace(m.cfg.Endpoint))
	if err != nil {
		err = fmt.Errorf("resolve endpoint %q: %w", m.cfg.Endpoint, err)
		m.lastErr = err.Error()
		m.state = "error"
		return m.socks.port, err
	}

	tunDev, tnet, err := netstack.CreateNetTUN([]netip.Addr{clientAddr}, nil, m.cfg.MTU)
	if err != nil {
		err = fmt.Errorf("create netstack tun: %w", err)
		m.lastErr = err.Error()
		m.state = "error"
		return m.socks.port, err
	}

	dev := device.NewDevice(tunDev, conn.NewDefaultBind(), device.NewLogger(device.LogLevelError, "[wg] "))
	ipcCfg := fmt.Sprintf(
		"private_key=%s\npublic_key=%s\nendpoint=%s\nallowed_ip=%s\npersistent_keepalive_interval=%d\n",
		privHex,
		peerHex,
		resolvedEP.String(),
		strings.TrimSpace(m.cfg.AllowedIP),
		defaultKeepaliveSec,
	)
	if err := dev.IpcSet(ipcCfg); err != nil {
		dev.Close()
		err = fmt.Errorf("wireguard IpcSet: %w", err)
		m.lastErr = err.Error()
		m.state = "error"
		return m.socks.port, err
	}
	if err := dev.Up(); err != nil {
		dev.Close()
		err = fmt.Errorf("wireguard Up: %w", err)
		m.lastErr = err.Error()
		m.state = "error"
		return m.socks.port, err
	}

	m.tunDev = tunDev
	m.dev = dev
	m.tnet = tnet
	m.socks.setDialer(func(ctx context.Context, network, address string) (net.Conn, error) {
		return tnet.DialContext(ctx, network, address)
	})
	m.state = "running"
	m.lastErr = ""
	return m.socks.port, nil
}

func (m *Manager) closeDeviceLocked() {
	if m.socks != nil {
		m.socks.setDialer(nil)
	}
	if m.dev != nil {
		m.dev.Close()
		m.dev = nil
	}
	m.tunDev = nil
	m.tnet = nil
}

func parseAddr(raw string) (netip.Addr, error) {
	trimmed := strings.TrimSpace(raw)
	if strings.Contains(trimmed, "/") {
		pfx, err := netip.ParsePrefix(trimmed)
		if err != nil {
			return netip.Addr{}, err
		}
		return pfx.Addr(), nil
	}
	return netip.ParseAddr(trimmed)
}

func keyToHex(key string) (string, error) {
	k := strings.TrimSpace(key)
	if len(k) == 64 {
		raw, err := hex.DecodeString(k)
		if err == nil && len(raw) == 32 {
			return strings.ToLower(k), nil
		}
	}
	raw, err := base64.StdEncoding.DecodeString(k)
	if err != nil {
		return "", err
	}
	if len(raw) != 32 {
		return "", fmt.Errorf("expected 32-byte wireguard key, got %d bytes", len(raw))
	}
	return hex.EncodeToString(raw), nil
}
