package main

import (
	"context"
	"crypto/tls"
	"errors"
	"flag"
	"fmt"
	"io"
	"log"
	"net"
	"net/http"
	"os"
	"os/signal"
	"strings"
	"syscall"
	"time"
)

const coordUsage = `agy-coord — Account & WireGuard coordinator for Antigravity Remote v3

Usage:
  agy-coord serve [flags]
  agy-coord cert-init --ips <ip1,ip2> --out-dir <dir>
  agy-coord user add <username> [--password <pw> | --stdin] [--state <path>]
  agy-coord user passwd <username> [--password <pw> | --stdin] [--revoke-devices] [--state <path>]
  agy-coord user list [--state <path>]
  agy-coord user delete <username> [--wg-iface <iface>] [--state <path>]
  agy-coord device list [--user <username>] [--state <path>]
  agy-coord device revoke <device-id> [--wg-iface <iface>] [--state <path>]
`

const defaultStatePath = "/var/lib/agy-coord/state.json"

func main() {
	if len(os.Args) < 2 {
		fmt.Fprint(os.Stderr, coordUsage)
		os.Exit(2)
	}
	sub := os.Args[1]
	args := os.Args[2:]
	var err error
	switch sub {
	case "serve":
		err = cmdServe(args)
	case "cert-init":
		err = cmdCertInit(args)
	case "user":
		err = cmdUser(args)
	case "device":
		err = cmdDevice(args)
	case "-h", "--help", "help":
		fmt.Print(coordUsage)
		return
	default:
		fmt.Fprintf(os.Stderr, "unknown command %q\n\n%s", sub, coordUsage)
		os.Exit(2)
	}
	if err != nil {
		fmt.Fprintf(os.Stderr, "error: %v\n", err)
		os.Exit(1)
	}
}

func cmdServe(args []string) error {
	fs := flag.NewFlagSet("serve", flag.ContinueOnError)
	statePath := fs.String("state", defaultStatePath, "state json path")
	wgIface := fs.String("wg-iface", "wg0", "WireGuard interface name")
	wgEndpoint := fs.String("wg-endpoint", "", "public WireGuard endpoint host:port")
	wgServerPub := fs.String("wg-server-pub", "", "WireGuard server public key base64")
	wgServerPubFile := fs.String("wg-server-pub-file", "/etc/wireguard/keys/server.pub", "file containing WireGuard server public key")
	tlsCert := fs.String("tls-cert", "/etc/agy-coord/pki/server.crt", "TLS leaf certificate path")
	tlsKey := fs.String("tls-key", "/etc/agy-coord/pki/server.key", "TLS leaf key path")
	caCert := fs.String("ca-cert", "/etc/agy-coord/pki/root.crt", "Root CA certificate path")
	listenPublic := fs.String("listen-public", ":51821", "public bootstrap HTTPS listen address")
	listenInternal := fs.String("listen-internal", "127.0.0.1:9080", "internal Caddy backend HTTP listen address")
	backendPort := fs.Int("backend-port", defaultWGPort, "PC agy-server port inside WireGuard")
	if err := fs.Parse(args); err != nil {
		return err
	}
	if strings.TrimSpace(*wgEndpoint) == "" {
		return errors.New("--wg-endpoint is required")
	}

	pubKey := strings.TrimSpace(*wgServerPub)
	if pubKey == "" && strings.TrimSpace(*wgServerPubFile) != "" {
		raw, err := os.ReadFile(*wgServerPubFile)
		if err != nil {
			return fmt.Errorf("read --wg-server-pub-file: %w", err)
		}
		pubKey = strings.TrimSpace(string(raw))
	}
	var err error
	pubKey, err = ValidateWGPublicKey(pubKey)
	if err != nil {
		return fmt.Errorf("invalid WireGuard server public key: %w", err)
	}

	rootCAPEMBytes, err := os.ReadFile(*caCert)
	if err != nil {
		return fmt.Errorf("read --ca-cert: %w", err)
	}

	certPair, err := tls.LoadX509KeyPair(*tlsCert, *tlsKey)
	if err != nil {
		return fmt.Errorf("load TLS keypair: %w", err)
	}

	var wg WGController = NoopWGController{}
	if strings.TrimSpace(*wgIface) != "" && *wgIface != "none" {
		wg = &ExecWGController{Iface: *wgIface}
	}

	store, err := OpenStore(*statePath, wg)
	if err != nil {
		return err
	}
	if err := store.SyncWireGuard(); err != nil {
		log.Printf("warning: initial WireGuard peer sync failed: %v", err)
	}

	coord := NewCoordServer(ServerConfig{
		Store:       store,
		WGEndpoint:  strings.TrimSpace(*wgEndpoint),
		WGServerPub: pubKey,
		RootCAPEM:   string(rootCAPEMBytes),
		BackendPort: *backendPort,
	})

	pubSrv := &http.Server{
		Addr:              *listenPublic,
		Handler:           coord.PublicHandler(),
		ReadHeaderTimeout: 10 * time.Second,
		TLSConfig: &tls.Config{
			MinVersion:   tls.VersionTLS13,
			Certificates: []tls.Certificate{certPair},
		},
	}
	intSrv := &http.Server{
		Addr:              *listenInternal,
		Handler:           coord.InternalHandler(),
		ReadHeaderTimeout: 15 * time.Second,
	}

	pubLn, err := net.Listen("tcp", *listenPublic)
	if err != nil {
		return err
	}
	intLn, err := net.Listen("tcp", *listenInternal)
	if err != nil {
		_ = pubLn.Close()
		return err
	}

	errCh := make(chan error, 2)
	go func() {
		log.Printf("agy-coord public bootstrap listening TLS 1.3 on %s", *listenPublic)
		if err := pubSrv.Serve(tls.NewListener(pubLn, pubSrv.TLSConfig)); err != nil && !errors.Is(err, http.ErrServerClosed) {
			errCh <- err
		}
	}()
	go func() {
		log.Printf("agy-coord internal gateway listening on %s", *listenInternal)
		if err := intSrv.Serve(intLn); err != nil && !errors.Is(err, http.ErrServerClosed) {
			errCh <- err
		}
	}()

	sigCtx, stop := signal.NotifyContext(context.Background(), syscall.SIGINT, syscall.SIGTERM)
	defer stop()

	select {
	case <-sigCtx.Done():
	case err := <-errCh:
		return err
	}

	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	_ = pubSrv.Shutdown(ctx)
	_ = intSrv.Shutdown(ctx)
	return nil
}

func cmdCertInit(args []string) error {
	fs := flag.NewFlagSet("cert-init", flag.ContinueOnError)
	ipsRaw := fs.String("ips", "10.8.0.1,127.0.0.1", "comma-separated IP SANs")
	outDir := fs.String("out-dir", "/etc/agy-coord/pki", "output directory for root.crt/server.crt")
	if err := fs.Parse(args); err != nil {
		return err
	}
	var ips []net.IP
	for _, part := range strings.Split(*ipsRaw, ",") {
		part = strings.TrimSpace(part)
		if part == "" {
			continue
		}
		ip := net.ParseIP(part)
		if ip == nil {
			return fmt.Errorf("invalid IP %q", part)
		}
		ips = append(ips, ip)
	}
	if err := CertInit(ips, *outDir); err != nil {
		return err
	}
	fmt.Printf("PKI ready in %s\n", *outDir)
	return nil
}

func cmdUser(args []string) error {
	if len(args) == 0 {
		return errors.New("user subcommand required: add|passwd|list|delete")
	}
	action, rest := args[0], args[1:]
	switch action {
	case "add":
		fs := flag.NewFlagSet("user add", flag.ContinueOnError)
		statePath := fs.String("state", defaultStatePath, "state path")
		password := fs.String("password", "", "user password")
		fromStdin := fs.Bool("stdin", false, "read password from stdin")
		if err := fs.Parse(reorderFlagsFirst(rest)); err != nil {
			return err
		}
		if fs.NArg() != 1 {
			return errors.New("usage: agy-coord user add <username> [--password <pw> | --stdin]")
		}
		pw, generated, err := resolveCLIPassword(*password, *fromStdin, true)
		if err != nil {
			return err
		}
		store, err := OpenStore(*statePath, NoopWGController{})
		if err != nil {
			return err
		}
		if err := store.AddUser(fs.Arg(0), pw); err != nil {
			return err
		}
		norm, _ := NormalizeUsername(fs.Arg(0))
		fmt.Printf("Created user: %s\n", norm)
		if generated {
			fmt.Printf("Password: %s\n", pw)
		}
		return nil

	case "passwd":
		fs := flag.NewFlagSet("user passwd", flag.ContinueOnError)
		statePath := fs.String("state", defaultStatePath, "state path")
		wgIface := fs.String("wg-iface", "wg0", "WireGuard interface")
		password := fs.String("password", "", "new password")
		fromStdin := fs.Bool("stdin", false, "read password from stdin")
		revokeDevs := fs.Bool("revoke-devices", false, "revoke all existing devices for this user")
		if err := fs.Parse(reorderFlagsFirst(rest)); err != nil {
			return err
		}
		if fs.NArg() != 1 {
			return errors.New("usage: agy-coord user passwd <username> [--password <pw> | --stdin]")
		}
		pw, generated, err := resolveCLIPassword(*password, *fromStdin, true)
		if err != nil {
			return err
		}
		store, err := OpenStore(*statePath, cliWGController(*wgIface))
		if err != nil {
			return err
		}
		if err := store.SetUserPassword(fs.Arg(0), pw, *revokeDevs); err != nil {
			return err
		}
		norm, _ := NormalizeUsername(fs.Arg(0))
		fmt.Printf("Updated password for %s\n", norm)
		if generated {
			fmt.Printf("New password: %s\n", pw)
		}
		return nil

	case "list":
		fs := flag.NewFlagSet("user list", flag.ContinueOnError)
		statePath := fs.String("state", defaultStatePath, "state path")
		if err := fs.Parse(rest); err != nil {
			return err
		}
		store, err := OpenStore(*statePath, NoopWGController{})
		if err != nil {
			return err
		}
		users := store.ListUsers()
		if len(users) == 0 {
			fmt.Println("No users.")
			return nil
		}
		for _, u := range users {
			fmt.Printf("%-20s created=%s\n", u.Username, u.CreatedAt.Local().Format("2006-01-02 15:04"))
		}
		return nil

	case "delete":
		fs := flag.NewFlagSet("user delete", flag.ContinueOnError)
		statePath := fs.String("state", defaultStatePath, "state path")
		wgIface := fs.String("wg-iface", "wg0", "WireGuard interface")
		if err := fs.Parse(reorderFlagsFirst(rest)); err != nil {
			return err
		}
		if fs.NArg() != 1 {
			return errors.New("usage: agy-coord user delete <username>")
		}
		store, err := OpenStore(*statePath, cliWGController(*wgIface))
		if err != nil {
			return err
		}
		if err := store.DeleteUser(fs.Arg(0)); err != nil {
			return err
		}
		fmt.Printf("Deleted user %s\n", fs.Arg(0))
		return nil

	default:
		return fmt.Errorf("unknown user subcommand %q", action)
	}
}

func cmdDevice(args []string) error {
	if len(args) == 0 {
		return errors.New("device subcommand required: list|revoke")
	}
	action, rest := args[0], args[1:]
	switch action {
	case "list":
		fs := flag.NewFlagSet("device list", flag.ContinueOnError)
		statePath := fs.String("state", defaultStatePath, "state path")
		userFilter := fs.String("user", "", "filter by username")
		if err := fs.Parse(rest); err != nil {
			return err
		}
		store, err := OpenStore(*statePath, NoopWGController{})
		if err != nil {
			return err
		}
		filter := ""
		if strings.TrimSpace(*userFilter) != "" {
			filter, err = NormalizeUsername(*userFilter)
			if err != nil {
				return err
			}
		}
		devs := store.ListDevices(filter)
		if len(devs) == 0 {
			fmt.Println("No devices.")
			return nil
		}
		for _, d := range devs {
			fmt.Printf("%-18s user=%-12s type=%-7s ip=%-11s online=%-5v name=%q\n",
				d.ID, d.Username, d.DeviceType, d.AssignedIP, d.Online, d.DeviceName)
		}
		return nil

	case "revoke":
		fs := flag.NewFlagSet("device revoke", flag.ContinueOnError)
		statePath := fs.String("state", defaultStatePath, "state path")
		wgIface := fs.String("wg-iface", "wg0", "WireGuard interface")
		if err := fs.Parse(reorderFlagsFirst(rest)); err != nil {
			return err
		}
		if fs.NArg() != 1 {
			return errors.New("usage: agy-coord device revoke <device-id>")
		}
		store, err := OpenStore(*statePath, cliWGController(*wgIface))
		if err != nil {
			return err
		}
		if err := store.RevokeDevice(fs.Arg(0), ""); err != nil {
			return err
		}
		fmt.Printf("Revoked device %s\n", fs.Arg(0))
		return nil

	default:
		return fmt.Errorf("unknown device subcommand %q", action)
	}
}

func cliWGController(iface string) WGController {
	if strings.TrimSpace(iface) == "" || iface == "none" {
		return NoopWGController{}
	}
	return &ExecWGController{Iface: iface}
}

func resolveCLIPassword(flagPw string, fromStdin, allowGenerate bool) (string, bool, error) {
	if fromStdin {
		raw, err := io.ReadAll(io.LimitReader(os.Stdin, 1024))
		if err != nil {
			return "", false, err
		}
		pw := strings.TrimRight(string(raw), "\r\n")
		if len(pw) < minPasswordLen {
			return "", false, fmt.Errorf("password must be at least %d characters", minPasswordLen)
		}
		return pw, false, nil
	}
	if flagPw != "" {
		if len(flagPw) < minPasswordLen {
			return "", false, fmt.Errorf("password must be at least %d characters", minPasswordLen)
		}
		return flagPw, false, nil
	}
	if !allowGenerate {
		return "", false, errors.New("--password or --stdin is required")
	}
	tok, err := RandomToken(15)
	if err != nil {
		return "", false, err
	}
	return tok, true, nil
}

// reorderFlagsFirst lets CLI commands place positional args before flags (e.g. `user add alice --password ...`).
func reorderFlagsFirst(args []string) []string {
	var flags, pos []string
	takesVal := map[string]bool{
		"--state": true, "-state": true,
		"--password": true, "-password": true,
		"--wg-iface": true, "-wg-iface": true,
		"--user": true, "-user": true,
	}
	for i := 0; i < len(args); i++ {
		a := args[i]
		if strings.HasPrefix(a, "-") && a != "-" {
			flags = append(flags, a)
			if !strings.Contains(a, "=") && takesVal[a] && i+1 < len(args) {
				i++
				flags = append(flags, args[i])
			}
			continue
		}
		pos = append(pos, a)
	}
	return append(flags, pos...)
}
