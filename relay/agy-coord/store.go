package main

import (
	"bytes"
	"encoding/json"
	"errors"
	"fmt"
	"net/netip"
	"os"
	"os/exec"
	"path/filepath"
	"sort"
	"strings"
	"sync"
	"time"
)

const (
	poolStartHost = 10
	poolEndHost   = 250
	pcOnlineTTL   = 75 * time.Second
)

var (
	ErrUserExists     = errors.New("user already exists")
	ErrUserNotFound   = errors.New("user not found")
	ErrDeviceNotFound = errors.New("device not found")
	ErrForbidden      = errors.New("forbidden")
	ErrNoFreeIPs      = errors.New("no free WireGuard IPs in 10.8.0.10-250")
)

type UserRecord struct {
	Username  string    `json:"username"`
	SaltB64   string    `json:"saltB64"`
	AuthHash  string    `json:"authHash"`
	CreatedAt time.Time `json:"createdAt"`
}

type DeviceRecord struct {
	ID              string    `json:"id"`
	Username        string    `json:"username"`
	DeviceType      string    `json:"deviceType"`
	DeviceName      string    `json:"deviceName"`
	WGPublicKey     string    `json:"wgPublicKey"`
	AssignedIP      string    `json:"assignedIP"`
	TokenHash       string    `json:"tokenHash"`
	SelectedPCID    string    `json:"selectedPcId,omitempty"`
	CreatedAt       time.Time `json:"createdAt"`
	LastSeenAt      time.Time `json:"lastSeenAt"`
	LastHeartbeatAt time.Time `json:"lastHeartbeatAt,omitempty"`
	LSReady         bool      `json:"lsReady,omitempty"`
}

type StateData struct {
	Version int                      `json:"version"`
	Users   map[string]*UserRecord   `json:"users"`
	Devices map[string]*DeviceRecord `json:"devices"`
}

type PCSummary struct {
	ID          string `json:"id"`
	Name        string `json:"name"`
	IP          string `json:"ip"`
	Online      bool   `json:"online"`
	LSReady     bool   `json:"lsReady"`
	LastSeenSec int64  `json:"lastSeenSec"`
}

type DeviceSummary struct {
	ID          string    `json:"id"`
	Username    string    `json:"username"`
	DeviceType  string    `json:"deviceType"`
	DeviceName  string    `json:"deviceName"`
	AssignedIP  string    `json:"assignedIP"`
	Online      bool      `json:"online"`
	LSReady     bool      `json:"lsReady,omitempty"`
	LastSeenAt  time.Time `json:"lastSeenAt"`
	CreatedAt   time.Time `json:"createdAt"`
	SelectedPC  string    `json:"selectedPcId,omitempty"`
	WGPublicKey string    `json:"wgPublicKey"`
}

type WGPeer struct {
	PublicKey string
	AllowedIP string
}

type WGController interface {
	SetPeer(pubKey, allowedIP string) error
	RemovePeer(pubKey string) error
	SyncAll(peers []WGPeer) error
}

// ExecWGController drives the real kernel WireGuard interface via `wg set`.
type ExecWGController struct {
	Iface string
}

func (e *ExecWGController) SetPeer(pubKey, allowedIP string) error {
	if e == nil || strings.TrimSpace(e.Iface) == "" {
		return nil
	}
	cidr := allowedIP
	if !strings.Contains(cidr, "/") {
		cidr += "/32"
	}
	out, err := exec.Command("wg", "set", e.Iface, "peer", pubKey, "allowed-ips", cidr).CombinedOutput()
	if err != nil {
		return fmt.Errorf("wg set peer failed: %w (%s)", err, strings.TrimSpace(string(out)))
	}
	return nil
}

func (e *ExecWGController) RemovePeer(pubKey string) error {
	if e == nil || strings.TrimSpace(e.Iface) == "" || strings.TrimSpace(pubKey) == "" {
		return nil
	}
	out, err := exec.Command("wg", "set", e.Iface, "peer", pubKey, "remove").CombinedOutput()
	if err != nil {
		return fmt.Errorf("wg remove peer failed: %w (%s)", err, strings.TrimSpace(string(out)))
	}
	return nil
}

func (e *ExecWGController) SyncAll(peers []WGPeer) error {
	if e == nil || strings.TrimSpace(e.Iface) == "" {
		return nil
	}
	wantByPub := make(map[string]string, len(peers))
	for _, p := range peers {
		cidr := p.AllowedIP
		if !strings.Contains(cidr, "/") {
			cidr += "/32"
		}
		wantByPub[p.PublicKey] = cidr
	}

	// Remove stale dynamic pool peers (.10-.250) without touching v2 static peers (.2-.9).
	if out, err := exec.Command("wg", "show", e.Iface, "allowed-ips").Output(); err == nil {
		for _, line := range bytes.Split(out, []byte("\n")) {
			fields := strings.Fields(string(line))
			if len(fields) < 2 {
				continue
			}
			pub := fields[0]
			allowed := fields[1]
			if _, keep := wantByPub[pub]; keep {
				continue
			}
			if isDynamicPoolCIDR(allowed) {
				_ = e.RemovePeer(pub)
			}
		}
	}

	for _, p := range peers {
		if err := e.SetPeer(p.PublicKey, p.AllowedIP); err != nil {
			return err
		}
	}
	return nil
}

type NoopWGController struct{}

func (NoopWGController) SetPeer(string, string) error { return nil }
func (NoopWGController) RemovePeer(string) error      { return nil }
func (NoopWGController) SyncAll([]WGPeer) error       { return nil }

func isDynamicPoolCIDR(cidr string) bool {
	pfx, err := netip.ParsePrefix(strings.TrimSpace(cidr))
	if err != nil || !pfx.Addr().Is4() {
		return false
	}
	b := pfx.Addr().As4()
	return b[0] == 10 && b[1] == 8 && b[2] == 0 && b[3] >= poolStartHost && b[3] <= poolEndHost
}

type Store struct {
	mu   sync.RWMutex
	path string
	wg   WGController
	data StateData
}

func OpenStore(path string, wg WGController) (*Store, error) {
	if wg == nil {
		wg = NoopWGController{}
	}
	s := &Store{
		path: path,
		wg:   wg,
		data: StateData{
			Version: 1,
			Users:   make(map[string]*UserRecord),
			Devices: make(map[string]*DeviceRecord),
		},
	}
	if err := s.load(); err != nil {
		return nil, err
	}
	return s, nil
}

func (s *Store) load() error {
	raw, err := os.ReadFile(s.path)
	if err != nil {
		if os.IsNotExist(err) {
			return nil
		}
		return err
	}
	if len(bytes.TrimSpace(raw)) == 0 {
		return nil
	}
	var parsed StateData
	if err := json.Unmarshal(raw, &parsed); err != nil {
		return fmt.Errorf("parse state %s: %w", s.path, err)
	}
	if parsed.Users == nil {
		parsed.Users = make(map[string]*UserRecord)
	}
	if parsed.Devices == nil {
		parsed.Devices = make(map[string]*DeviceRecord)
	}
	if parsed.Version == 0 {
		parsed.Version = 1
	}
	s.data = parsed
	return nil
}

func (s *Store) saveLocked() error {
	dir := filepath.Dir(s.path)
	if err := os.MkdirAll(dir, 0o700); err != nil {
		return err
	}
	raw, err := json.MarshalIndent(s.data, "", "  ")
	if err != nil {
		return err
	}
	raw = append(raw, '\n')

	tmp, err := os.CreateTemp(dir, ".state-*.tmp")
	if err != nil {
		return err
	}
	tmpName := tmp.Name()
	defer func() { _ = os.Remove(tmpName) }()

	if err := tmp.Chmod(0o600); err != nil {
		_ = tmp.Close()
		return err
	}
	if _, err := tmp.Write(raw); err != nil {
		_ = tmp.Close()
		return err
	}
	if err := tmp.Sync(); err != nil {
		_ = tmp.Close()
		return err
	}
	if err := tmp.Close(); err != nil {
		return err
	}
	return os.Rename(tmpName, s.path)
}

func (s *Store) SyncWireGuard() error {
	s.mu.RLock()
	peers := make([]WGPeer, 0, len(s.data.Devices))
	for _, d := range s.data.Devices {
		if d.WGPublicKey != "" && d.AssignedIP != "" {
			peers = append(peers, WGPeer{PublicKey: d.WGPublicKey, AllowedIP: d.AssignedIP})
		}
	}
	s.mu.RUnlock()
	return s.wg.SyncAll(peers)
}

func (s *Store) AddUser(username, password string) error {
	normUser, authKeyB64, _, err := DeriveClientKeys(username, password)
	if err != nil {
		return err
	}
	saltB64, hashB64, err := HashAuthKey(authKeyB64)
	if err != nil {
		return err
	}

	s.mu.Lock()
	defer s.mu.Unlock()
	if _, exists := s.data.Users[normUser]; exists {
		return ErrUserExists
	}
	s.data.Users[normUser] = &UserRecord{
		Username:  normUser,
		SaltB64:   saltB64,
		AuthHash:  hashB64,
		CreatedAt: time.Now().UTC(),
	}
	return s.saveLocked()
}

func (s *Store) SetUserPassword(username, password string, revokeDevices bool) error {
	normUser, authKeyB64, _, err := DeriveClientKeys(username, password)
	if err != nil {
		return err
	}
	saltB64, hashB64, err := HashAuthKey(authKeyB64)
	if err != nil {
		return err
	}

	s.mu.Lock()
	u, exists := s.data.Users[normUser]
	if !exists {
		s.mu.Unlock()
		return ErrUserNotFound
	}
	u.SaltB64 = saltB64
	u.AuthHash = hashB64

	var removedPubs []string
	if revokeDevices {
		for id, dev := range s.data.Devices {
			if dev.Username == normUser {
				if dev.WGPublicKey != "" {
					removedPubs = append(removedPubs, dev.WGPublicKey)
				}
				delete(s.data.Devices, id)
			}
		}
	}
	err = s.saveLocked()
	s.mu.Unlock()
	if err != nil {
		return err
	}
	for _, pub := range removedPubs {
		_ = s.wg.RemovePeer(pub)
	}
	return nil
}

func (s *Store) DeleteUser(username string) error {
	normUser, err := NormalizeUsername(username)
	if err != nil {
		return err
	}
	s.mu.Lock()
	if _, exists := s.data.Users[normUser]; !exists {
		s.mu.Unlock()
		return ErrUserNotFound
	}
	delete(s.data.Users, normUser)
	var removedPubs []string
	for id, dev := range s.data.Devices {
		if dev.Username == normUser {
			if dev.WGPublicKey != "" {
				removedPubs = append(removedPubs, dev.WGPublicKey)
			}
			delete(s.data.Devices, id)
		}
	}
	err = s.saveLocked()
	s.mu.Unlock()
	if err != nil {
		return err
	}
	for _, pub := range removedPubs {
		_ = s.wg.RemovePeer(pub)
	}
	return nil
}

func (s *Store) ListUsers() []UserRecord {
	s.mu.RLock()
	defer s.mu.RUnlock()
	out := make([]UserRecord, 0, len(s.data.Users))
	for _, u := range s.data.Users {
		out = append(out, *u)
	}
	sort.Slice(out, func(i, j int) bool { return out[i].Username < out[j].Username })
	return out
}

func (s *Store) VerifyUserAuthKey(username, authKeyB64 string) (string, bool) {
	normUser, err := NormalizeUsername(username)
	if err != nil {
		return "", false
	}
	s.mu.RLock()
	u, ok := s.data.Users[normUser]
	s.mu.RUnlock()
	if !ok {
		return "", false
	}
	return normUser, VerifyAuthKey(authKeyB64, u.SaltB64, u.AuthHash)
}

type EnrollInput struct {
	Username         string
	AuthKey          string
	DeviceType       string
	DeviceName       string
	WGPublicKey      string
	ExistingDeviceID string
}

func sanitizeDeviceType(raw string) (string, error) {
	switch strings.ToLower(strings.TrimSpace(raw)) {
	case "pc", "desktop", "windows":
		return "pc", nil
	case "android":
		return "android", nil
	case "ios", "iphone", "ipad":
		return "ios", nil
	default:
		return "", errors.New("deviceType must be pc, android, or ios")
	}
}

func sanitizeDeviceName(raw, fallback string) string {
	s := strings.TrimSpace(raw)
	var b strings.Builder
	for _, r := range s {
		if r >= 0x20 && r != 0x7f {
			b.WriteRune(r)
		}
		if b.Len() >= 64 {
			break
		}
	}
	cleaned := strings.TrimSpace(b.String())
	if cleaned == "" {
		return fallback
	}
	return cleaned
}

func (s *Store) EnrollDevice(in EnrollInput) (DeviceRecord, string, error) {
	devType, err := sanitizeDeviceType(in.DeviceType)
	if err != nil {
		return DeviceRecord{}, "", err
	}
	devName := sanitizeDeviceName(in.DeviceName, devType)
	pubKey, err := ValidateWGPublicKey(in.WGPublicKey)
	if err != nil {
		return DeviceRecord{}, "", err
	}

	normUser, ok := s.VerifyUserAuthKey(in.Username, in.AuthKey)
	if !ok {
		return DeviceRecord{}, "", ErrForbidden
	}

	rawToken, err := RandomToken(32)
	if err != nil {
		return DeviceRecord{}, "", err
	}
	tokenHash := HashTokenHex(rawToken)
	now := time.Now().UTC()

	s.mu.Lock()
	// Check if another device owns this WGPublicKey.
	var conflictPubs []string
	var target *DeviceRecord
	if id := strings.TrimSpace(in.ExistingDeviceID); id != "" {
		if existing, exists := s.data.Devices[id]; exists && existing.Username == normUser && existing.DeviceType == devType {
			target = existing
		}
	}
	if target == nil {
		for _, existing := range s.data.Devices {
			if existing.Username == normUser && existing.DeviceType == devType && strings.EqualFold(existing.DeviceName, devName) {
				target = existing
				break
			}
		}
	}

	// Ensure no other device holds the same WGPublicKey (WireGuard requires unique peer pubkeys).
	for id, existing := range s.data.Devices {
		if target != nil && id == target.ID {
			continue
		}
		if existing.WGPublicKey == pubKey {
			if existing.Username != normUser {
				s.mu.Unlock()
				return DeviceRecord{}, "", errors.New("wireguard public key already registered to another user")
			}
			conflictPubs = append(conflictPubs, id)
		}
	}
	for _, cid := range conflictPubs {
		delete(s.data.Devices, cid)
	}

	var prevCopy *DeviceRecord
	oldPub := ""
	if target != nil {
		c := *target
		prevCopy = &c
		oldPub = target.WGPublicKey
		target.DeviceName = devName
		target.WGPublicKey = pubKey
		target.TokenHash = tokenHash
		target.LastSeenAt = now
		if devType == "pc" {
			target.LastHeartbeatAt = now
		}
	} else {
		ip, err := s.allocateIPLocked()
		if err != nil {
			s.mu.Unlock()
			return DeviceRecord{}, "", err
		}
		randHex, err := RandomHex(6)
		if err != nil {
			s.mu.Unlock()
			return DeviceRecord{}, "", err
		}
		id := "dev_" + randHex
		target = &DeviceRecord{
			ID:          id,
			Username:    normUser,
			DeviceType:  devType,
			DeviceName:  devName,
			WGPublicKey: pubKey,
			AssignedIP:  ip,
			TokenHash:   tokenHash,
			CreatedAt:   now,
			LastSeenAt:  now,
		}
		if devType == "pc" {
			target.LastHeartbeatAt = now
		}
		s.data.Devices[id] = target
	}

	snap := *target
	if err := s.saveLocked(); err != nil {
		if prevCopy != nil {
			*target = *prevCopy
		} else {
			delete(s.data.Devices, snap.ID)
		}
		s.mu.Unlock()
		return DeviceRecord{}, "", err
	}
	s.mu.Unlock()

	if oldPub != "" && oldPub != pubKey {
		_ = s.wg.RemovePeer(oldPub)
	}
	if err := s.wg.SetPeer(snap.WGPublicKey, snap.AssignedIP); err != nil {
		// Roll back state on WG failure so disk and kernel stay consistent.
		s.mu.Lock()
		if prevCopy != nil {
			if cur, ok := s.data.Devices[snap.ID]; ok {
				*cur = *prevCopy
			}
		} else {
			delete(s.data.Devices, snap.ID)
		}
		_ = s.saveLocked()
		s.mu.Unlock()
		return DeviceRecord{}, "", err
	}

	return snap, rawToken, nil
}

func (s *Store) allocateIPLocked() (string, error) {
	used := make(map[string]bool, len(s.data.Devices))
	for _, d := range s.data.Devices {
		used[d.AssignedIP] = true
	}
	for host := poolStartHost; host <= poolEndHost; host++ {
		ip := fmt.Sprintf("10.8.0.%d", host)
		if !used[ip] {
			return ip, nil
		}
	}
	return "", ErrNoFreeIPs
}

func (s *Store) RefreshDevice(rawToken, optionalPubKey, optionalName string) (DeviceRecord, error) {
	if strings.TrimSpace(rawToken) == "" {
		return DeviceRecord{}, ErrDeviceNotFound
	}
	hash := HashTokenHex(rawToken)

	var newPub string
	if strings.TrimSpace(optionalPubKey) != "" {
		var err error
		newPub, err = ValidateWGPublicKey(optionalPubKey)
		if err != nil {
			return DeviceRecord{}, err
		}
	}

	s.mu.Lock()
	var target *DeviceRecord
	for _, d := range s.data.Devices {
		if d.TokenHash == hash {
			target = d
			break
		}
	}
	if target == nil {
		s.mu.Unlock()
		return DeviceRecord{}, ErrDeviceNotFound
	}
	oldPub := target.WGPublicKey
	if newPub != "" && newPub != oldPub {
		for _, other := range s.data.Devices {
			if other.ID != target.ID && other.WGPublicKey == newPub {
				s.mu.Unlock()
				return DeviceRecord{}, errors.New("wireguard public key conflict")
			}
		}
		target.WGPublicKey = newPub
	}
	if strings.TrimSpace(optionalName) != "" {
		target.DeviceName = sanitizeDeviceName(optionalName, target.DeviceName)
	}
	target.LastSeenAt = time.Now().UTC()
	snap := *target
	if err := s.saveLocked(); err != nil {
		s.mu.Unlock()
		return DeviceRecord{}, err
	}
	s.mu.Unlock()

	if oldPub != "" && oldPub != snap.WGPublicKey {
		_ = s.wg.RemovePeer(oldPub)
	}
	if err := s.wg.SetPeer(snap.WGPublicKey, snap.AssignedIP); err != nil {
		return DeviceRecord{}, err
	}
	return snap, nil
}

func (s *Store) FindDeviceByToken(rawToken string) (DeviceRecord, bool) {
	if strings.TrimSpace(rawToken) == "" {
		return DeviceRecord{}, false
	}
	hash := HashTokenHex(rawToken)
	s.mu.RLock()
	defer s.mu.RUnlock()
	for _, d := range s.data.Devices {
		if d.TokenHash == hash {
			return *d, true
		}
	}
	return DeviceRecord{}, false
}

func (s *Store) FindDeviceByIP(ip string) (DeviceRecord, bool) {
	ip = strings.TrimSpace(ip)
	if ip == "" {
		return DeviceRecord{}, false
	}
	s.mu.RLock()
	defer s.mu.RUnlock()
	for _, d := range s.data.Devices {
		if d.AssignedIP == ip {
			return *d, true
		}
	}
	return DeviceRecord{}, false
}

func (s *Store) LogoutByToken(rawToken string) error {
	if strings.TrimSpace(rawToken) == "" {
		return ErrDeviceNotFound
	}
	hash := HashTokenHex(rawToken)
	s.mu.Lock()
	var target *DeviceRecord
	for _, d := range s.data.Devices {
		if d.TokenHash == hash {
			target = d
			break
		}
	}
	if target == nil {
		s.mu.Unlock()
		return ErrDeviceNotFound
	}
	pub := target.WGPublicKey
	delete(s.data.Devices, target.ID)
	err := s.saveLocked()
	s.mu.Unlock()
	if err != nil {
		return err
	}
	if pub != "" {
		_ = s.wg.RemovePeer(pub)
	}
	return nil
}

func (s *Store) RevokeDevice(deviceID, ownerUsername string) error {
	s.mu.Lock()
	dev, ok := s.data.Devices[deviceID]
	if !ok {
		s.mu.Unlock()
		return ErrDeviceNotFound
	}
	if ownerUsername != "" && dev.Username != ownerUsername {
		s.mu.Unlock()
		return ErrForbidden
	}
	pub := dev.WGPublicKey
	delete(s.data.Devices, deviceID)
	// Clear dangling SelectedPCID references.
	for _, other := range s.data.Devices {
		if other.SelectedPCID == deviceID {
			other.SelectedPCID = ""
		}
	}
	err := s.saveLocked()
	s.mu.Unlock()
	if err != nil {
		return err
	}
	if pub != "" {
		_ = s.wg.RemovePeer(pub)
	}
	return nil
}

func (s *Store) RecordHeartbeat(deviceID string, lsReady bool, deviceName string) (int, error) {
	s.mu.Lock()
	dev, ok := s.data.Devices[deviceID]
	if !ok {
		s.mu.Unlock()
		return 0, ErrDeviceNotFound
	}
	if dev.DeviceType != "pc" {
		s.mu.Unlock()
		return 0, ErrForbidden
	}
	now := time.Now().UTC()
	dev.LastHeartbeatAt = now
	dev.LastSeenAt = now
	dev.LSReady = lsReady
	if strings.TrimSpace(deviceName) != "" {
		dev.DeviceName = sanitizeDeviceName(deviceName, dev.DeviceName)
	}
	onlineCount := 0
	for _, d := range s.data.Devices {
		if d.Username == dev.Username && isDeviceOnline(d, now) {
			onlineCount++
		}
	}
	// Persist only LSReady/DeviceName changes to avoid excessive disk I/O every 25s,
	// or persist periodically (we save if state file missing or simple atomic save since small JSON).
	err := s.saveLocked()
	s.mu.Unlock()
	return onlineCount, err
}

func (s *Store) SelectPC(callerDeviceID, pcID string) error {
	s.mu.Lock()
	caller, ok := s.data.Devices[callerDeviceID]
	if !ok {
		s.mu.Unlock()
		return ErrDeviceNotFound
	}
	pc, ok := s.data.Devices[pcID]
	if !ok || pc.Username != caller.Username || pc.DeviceType != "pc" {
		s.mu.Unlock()
		return ErrDeviceNotFound
	}
	if caller.SelectedPCID == pcID {
		s.mu.Unlock()
		return nil
	}
	caller.SelectedPCID = pcID
	err := s.saveLocked()
	s.mu.Unlock()
	return err
}

func (s *Store) ListPCsForUser(username, selectedPCID string) ([]PCSummary, string) {
	s.mu.RLock()
	defer s.mu.RUnlock()

	now := time.Now().UTC()
	var pcs []*DeviceRecord
	for _, d := range s.data.Devices {
		if d.Username == username && d.DeviceType == "pc" {
			pcs = append(pcs, d)
		}
	}
	sort.Slice(pcs, func(i, j int) bool {
		oi := isDeviceOnline(pcs[i], now)
		oj := isDeviceOnline(pcs[j], now)
		if oi != oj {
			return oi
		}
		if !pcs[i].LastHeartbeatAt.Equal(pcs[j].LastHeartbeatAt) {
			return pcs[i].LastHeartbeatAt.After(pcs[j].LastHeartbeatAt)
		}
		return pcs[i].ID < pcs[j].ID
	})

	effectiveSelected := ""
	out := make([]PCSummary, 0, len(pcs))
	for _, pc := range pcs {
		if pc.ID == selectedPCID {
			effectiveSelected = pc.ID
		}
		lastRef := pc.LastHeartbeatAt
		if lastRef.IsZero() {
			lastRef = pc.LastSeenAt
		}
		lastSec := int64(now.Sub(lastRef).Seconds())
		if lastSec < 0 {
			lastSec = 0
		}
		out = append(out, PCSummary{
			ID:          pc.ID,
			Name:        pc.DeviceName,
			IP:          pc.AssignedIP,
			Online:      isDeviceOnline(pc, now),
			LSReady:     pc.LSReady,
			LastSeenSec: lastSec,
		})
	}
	if effectiveSelected == "" && len(out) > 0 {
		effectiveSelected = out[0].ID
	}
	return out, effectiveSelected
}

func (s *Store) ResolveTargetPC(caller DeviceRecord) (*DeviceRecord, bool) {
	s.mu.RLock()
	defer s.mu.RUnlock()

	now := time.Now().UTC()
	if caller.SelectedPCID != "" {
		if pc, ok := s.data.Devices[caller.SelectedPCID]; ok && pc.Username == caller.Username && pc.DeviceType == "pc" {
			c := *pc
			return &c, true
		}
	}

	var bestOnline *DeviceRecord
	var bestAny *DeviceRecord
	for _, d := range s.data.Devices {
		if d.Username != caller.Username || d.DeviceType != "pc" {
			continue
		}
		if isDeviceOnline(d, now) {
			if bestOnline == nil || d.LastHeartbeatAt.After(bestOnline.LastHeartbeatAt) {
				bestOnline = d
			}
		}
		if bestAny == nil || d.LastSeenAt.After(bestAny.LastSeenAt) {
			bestAny = d
		}
	}
	if bestOnline != nil {
		c := *bestOnline
		return &c, true
	}
	if bestAny != nil {
		c := *bestAny
		return &c, true
	}
	return nil, false
}

func (s *Store) ListDevices(filterUser string) []DeviceSummary {
	s.mu.RLock()
	defer s.mu.RUnlock()

	now := time.Now().UTC()
	out := make([]DeviceSummary, 0, len(s.data.Devices))
	for _, d := range s.data.Devices {
		if filterUser != "" && d.Username != filterUser {
			continue
		}
		out = append(out, DeviceSummary{
			ID:          d.ID,
			Username:    d.Username,
			DeviceType:  d.DeviceType,
			DeviceName:  d.DeviceName,
			AssignedIP:  d.AssignedIP,
			Online:      isDeviceOnline(d, now),
			LSReady:     d.LSReady,
			LastSeenAt:  d.LastSeenAt,
			CreatedAt:   d.CreatedAt,
			SelectedPC:  d.SelectedPCID,
			WGPublicKey: d.WGPublicKey,
		})
	}
	sort.Slice(out, func(i, j int) bool {
		if out[i].Username != out[j].Username {
			return out[i].Username < out[j].Username
		}
		return out[i].AssignedIP < out[j].AssignedIP
	})
	return out
}

func isDeviceOnline(d *DeviceRecord, now time.Time) bool {
	if d == nil {
		return false
	}
	if d.DeviceType == "pc" {
		if d.LastHeartbeatAt.IsZero() {
			return false
		}
		return now.Sub(d.LastHeartbeatAt) < pcOnlineTTL
	}
	return now.Sub(d.LastSeenAt) < 5*time.Minute
}
