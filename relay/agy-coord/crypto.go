package main

import (
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/sha256"
	"crypto/subtle"
	"crypto/x509"
	"crypto/x509/pkix"
	"encoding/base64"
	"encoding/hex"
	"encoding/pem"
	"errors"
	"fmt"
	"math/big"
	"net"
	"os"
	"path/filepath"
	"regexp"
	"strings"
	"time"

	"golang.org/x/crypto/argon2"
	"golang.org/x/crypto/hkdf"
)

const (
	clientSaltPrefix = "agy-remote-v3-client-salt:"
	hkdfAuthInfo     = "agy-remote-v3-coord-auth-key"
	hkdfE2EInfo      = "agy-remote-v3-e2e-sso-key"

	minPasswordLen = 8
)

var usernameRe = regexp.MustCompile(`^[a-z0-9_.-]{2,64}$`)

// NormalizeUsername trims, lowercases, and validates an account username.
func NormalizeUsername(raw string) (string, error) {
	u := strings.ToLower(strings.TrimSpace(raw))
	if !usernameRe.MatchString(u) {
		return "", errors.New("username must be 2-64 chars of [a-z0-9_.-]")
	}
	return u, nil
}

// DeriveClientKeys computes the deterministic client-side authKey (sent to
// agy-coord) and e2eKey (kept strictly on user devices for SSO signing).
func DeriveClientKeys(username, password string) (normUser, authKeyB64, e2eKeyHex string, err error) {
	normUser, err = NormalizeUsername(username)
	if err != nil {
		return "", "", "", err
	}
	if len(password) < minPasswordLen {
		return "", "", "", fmt.Errorf("password must be at least %d characters", minPasswordLen)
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

// HashAuthKey salts and hashes an incoming client authKey for server storage.
func HashAuthKey(authKeyB64 string) (saltB64, hashB64 string, err error) {
	if strings.TrimSpace(authKeyB64) == "" {
		return "", "", errors.New("authKey is required")
	}
	salt := make([]byte, 16)
	if _, err := rand.Read(salt); err != nil {
		return "", "", err
	}
	derived := argon2.IDKey([]byte(authKeyB64), salt, 2, 32*1024, 2, 32)
	return base64.RawURLEncoding.EncodeToString(salt), base64.RawURLEncoding.EncodeToString(derived), nil
}

// VerifyAuthKey verifies a client authKey against stored Argon2id salt+hash.
func VerifyAuthKey(authKeyB64, saltB64, hashB64 string) bool {
	if authKeyB64 == "" || saltB64 == "" || hashB64 == "" {
		return false
	}
	salt, err := base64.RawURLEncoding.DecodeString(saltB64)
	if err != nil || len(salt) == 0 {
		return false
	}
	expected, err := base64.RawURLEncoding.DecodeString(hashB64)
	if err != nil || len(expected) == 0 {
		return false
	}
	got := argon2.IDKey([]byte(authKeyB64), salt, 2, 32*1024, 2, uint32(len(expected)))
	return subtle.ConstantTimeCompare(got, expected) == 1
}

// RandomToken returns a URL-safe random token of nBytes entropy.
func RandomToken(nBytes int) (string, error) {
	buf := make([]byte, nBytes)
	if _, err := rand.Read(buf); err != nil {
		return "", err
	}
	return base64.RawURLEncoding.EncodeToString(buf), nil
}

// RandomHex returns a lowercase hex string of nBytes entropy.
func RandomHex(nBytes int) (string, error) {
	buf := make([]byte, nBytes)
	if _, err := rand.Read(buf); err != nil {
		return "", err
	}
	return hex.EncodeToString(buf), nil
}

// HashTokenHex computes SHA-256 hex digest of a bearer token.
func HashTokenHex(token string) string {
	sum := sha256.Sum256([]byte(token))
	return hex.EncodeToString(sum[:])
}

// ValidateWGPublicKey validates and canonicalizes a base64 32-byte Curve25519 key.
func ValidateWGPublicKey(raw string) (string, error) {
	trimmed := strings.TrimSpace(raw)
	b, err := base64.StdEncoding.DecodeString(trimmed)
	if err != nil || len(b) != 32 {
		return "", errors.New("invalid WireGuard public key")
	}
	return base64.StdEncoding.EncodeToString(b), nil
}

// CertInit idempotently creates root.crt/root.key and server.crt/server.key covering ips.
func CertInit(ips []net.IP, outDir string) error {
	if len(ips) == 0 {
		return errors.New("at least one IP is required for server certificate SANs")
	}
	if err := os.MkdirAll(outDir, 0o755); err != nil {
		return err
	}

	rootCertPath := filepath.Join(outDir, "root.crt")
	rootKeyPath := filepath.Join(outDir, "root.key")
	srvCertPath := filepath.Join(outDir, "server.crt")
	srvKeyPath := filepath.Join(outDir, "server.key")

	rootCert, rootKey, err := loadOrCreateRootCA(rootCertPath, rootKeyPath)
	if err != nil {
		return err
	}

	if serverCertCoversIPs(srvCertPath, srvKeyPath, ips) {
		return nil
	}

	srvKey, err := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	if err != nil {
		return err
	}
	serial, err := randSerial()
	if err != nil {
		return err
	}
	now := time.Now().Add(-1 * time.Hour)
	tmpl := &x509.Certificate{
		SerialNumber: serial,
		Subject: pkix.Name{
			CommonName:   "Antigravity Relay Server",
			Organization: []string{"Antigravity Remote"},
		},
		NotBefore:   now,
		NotAfter:    now.AddDate(10, 0, 0),
		KeyUsage:    x509.KeyUsageDigitalSignature | x509.KeyUsageKeyEncipherment,
		ExtKeyUsage: []x509.ExtKeyUsage{x509.ExtKeyUsageServerAuth},
		IPAddresses: ips,
	}
	der, err := x509.CreateCertificate(rand.Reader, tmpl, rootCert, &srvKey.PublicKey, rootKey)
	if err != nil {
		return err
	}
	keyDER, err := x509.MarshalECPrivateKey(srvKey)
	if err != nil {
		return err
	}
	if err := writeAtomicPEM(srvCertPath, "CERTIFICATE", der, 0o644); err != nil {
		return err
	}
	return writeAtomicPEM(srvKeyPath, "EC PRIVATE KEY", keyDER, 0o640)
}

func loadOrCreateRootCA(certPath, keyPath string) (*x509.Certificate, *ecdsa.PrivateKey, error) {
	if certPEM, err := os.ReadFile(certPath); err == nil {
		if keyPEM, kerr := os.ReadFile(keyPath); kerr == nil {
			cb, _ := pem.Decode(certPEM)
			kb, _ := pem.Decode(keyPEM)
			if cb != nil && kb != nil {
				cert, cerr := x509.ParseCertificate(cb.Bytes)
				key, kperr := x509.ParseECPrivateKey(kb.Bytes)
				if cerr == nil && kperr == nil && cert.IsCA {
					return cert, key, nil
				}
			}
		}
	}

	key, err := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	if err != nil {
		return nil, nil, err
	}
	serial, err := randSerial()
	if err != nil {
		return nil, nil, err
	}
	now := time.Now().Add(-1 * time.Hour)
	tmpl := &x509.Certificate{
		SerialNumber: serial,
		Subject: pkix.Name{
			CommonName:   "Antigravity Relay Root CA",
			Organization: []string{"Antigravity Remote"},
		},
		NotBefore:             now,
		NotAfter:              now.AddDate(10, 0, 0),
		KeyUsage:              x509.KeyUsageCertSign | x509.KeyUsageCRLSign,
		BasicConstraintsValid: true,
		IsCA:                  true,
		MaxPathLenZero:        true,
	}
	der, err := x509.CreateCertificate(rand.Reader, tmpl, tmpl, &key.PublicKey, key)
	if err != nil {
		return nil, nil, err
	}
	cert, err := x509.ParseCertificate(der)
	if err != nil {
		return nil, nil, err
	}
	keyDER, err := x509.MarshalECPrivateKey(key)
	if err != nil {
		return nil, nil, err
	}
	if err := writeAtomicPEM(certPath, "CERTIFICATE", der, 0o644); err != nil {
		return nil, nil, err
	}
	if err := writeAtomicPEM(keyPath, "EC PRIVATE KEY", keyDER, 0o600); err != nil {
		return nil, nil, err
	}
	return cert, key, nil
}

func serverCertCoversIPs(certPath, keyPath string, ips []net.IP) bool {
	certPEM, err := os.ReadFile(certPath)
	if err != nil {
		return false
	}
	if _, err := os.ReadFile(keyPath); err != nil {
		return false
	}
	block, _ := pem.Decode(certPEM)
	if block == nil {
		return false
	}
	cert, err := x509.ParseCertificate(block.Bytes)
	if err != nil {
		return false
	}
	if time.Now().Add(30 * 24 * time.Hour).After(cert.NotAfter) {
		return false
	}
	for _, want := range ips {
		found := false
		for _, got := range cert.IPAddresses {
			if got.Equal(want) {
				found = true
				break
			}
		}
		if !found {
			return false
		}
	}
	return true
}

func randSerial() (*big.Int, error) {
	limit := new(big.Int).Lsh(big.NewInt(1), 128)
	return rand.Int(rand.Reader, limit)
}

func writeAtomicPEM(path, blockType string, der []byte, mode os.FileMode) error {
	dir := filepath.Dir(path)
	tmp, err := os.CreateTemp(dir, ".pem-*.tmp")
	if err != nil {
		return err
	}
	tmpName := tmp.Name()
	defer func() { _ = os.Remove(tmpName) }()

	if err := pem.Encode(tmp, &pem.Block{Type: blockType, Bytes: der}); err != nil {
		_ = tmp.Close()
		return err
	}
	if err := tmp.Chmod(mode); err != nil {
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
	return os.Rename(tmpName, path)
}
