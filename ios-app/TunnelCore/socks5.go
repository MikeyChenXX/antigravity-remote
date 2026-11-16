package tunnelcore

import (
	"context"
	"encoding/binary"
	"errors"
	"fmt"
	"io"
	"net"
	"strconv"
	"sync"
	"time"
)

type dialFunc func(ctx context.Context, network, address string) (net.Conn, error)

type socks5Server struct {
	ln     net.Listener
	port   int
	mu     sync.RWMutex
	dial   dialFunc
	closed chan struct{}
	once   sync.Once
}

func newSOCKS5Server(preferredPort int) (*socks5Server, error) {
	var ln net.Listener
	var err error
	if preferredPort > 0 && preferredPort <= 65535 {
		ln, err = net.Listen("tcp", net.JoinHostPort("127.0.0.1", strconv.Itoa(preferredPort)))
	}
	if ln == nil {
		ln, err = net.Listen("tcp", "127.0.0.1:0")
		if err != nil {
			return nil, fmt.Errorf("listen loopback socks5: %w", err)
		}
	}
	addr := ln.Addr().(*net.TCPAddr)
	s := &socks5Server{
		ln:     ln,
		port:   addr.Port,
		closed: make(chan struct{}),
	}
	go s.serve()
	return s, nil
}

func (s *socks5Server) setDialer(fn dialFunc) {
	s.mu.Lock()
	s.dial = fn
	s.mu.Unlock()
}

func (s *socks5Server) getDialer() dialFunc {
	s.mu.RLock()
	fn := s.dial
	s.mu.RUnlock()
	return fn
}

func (s *socks5Server) close() {
	s.once.Do(func() {
		close(s.closed)
		_ = s.ln.Close()
	})
}

func (s *socks5Server) serve() {
	for {
		conn, err := s.ln.Accept()
		if err != nil {
			select {
			case <-s.closed:
				return
			default:
				if ne, ok := err.(net.Error); ok && ne.Temporary() {
					time.Sleep(50 * time.Millisecond)
					continue
				}
				return
			}
		}
		go s.handleConn(conn)
	}
}

func (s *socks5Server) handleConn(client net.Conn) {
	defer client.Close()

	_ = client.SetDeadline(time.Now().Add(15 * time.Second))
	if err := negotiateSOCKS5Auth(client); err != nil {
		return
	}

	target, err := readSOCKS5Request(client)
	if err != nil {
		var repErr socks5ReplyError
		if errors.As(err, &repErr) {
			_, _ = client.Write([]byte{0x05, byte(repErr), 0x00, 0x01, 0, 0, 0, 0, 0, 0})
		}
		return
	}

	dial := s.getDialer()
	if dial == nil {
		_, _ = client.Write([]byte{0x05, 0x01, 0x00, 0x01, 0, 0, 0, 0, 0, 0})
		return
	}

	dialCtx, cancel := context.WithTimeout(context.Background(), 15*time.Second)
	defer cancel()
	upstream, err := dial(dialCtx, "tcp", target)
	if err != nil {
		_, _ = client.Write([]byte{0x05, 0x05, 0x00, 0x01, 0, 0, 0, 0, 0, 0})
		return
	}
	defer upstream.Close()

	_ = client.SetDeadline(time.Time{})
	if _, err := client.Write([]byte{0x05, 0x00, 0x00, 0x01, 0, 0, 0, 0, 0, 0}); err != nil {
		return
	}

	proxyBidirectional(client, upstream)
}

type socks5ReplyError byte

func (e socks5ReplyError) Error() string {
	return fmt.Sprintf("socks5 reply code 0x%02x", byte(e))
}

func negotiateSOCKS5Auth(r io.ReadWriter) error {
	var hdr [2]byte
	if _, err := io.ReadFull(r, hdr[:]); err != nil {
		return err
	}
	if hdr[0] != 0x05 {
		return errors.New("unsupported socks version")
	}
	nMethods := int(hdr[1])
	if nMethods <= 0 {
		_, _ = r.Write([]byte{0x05, 0xFF})
		return errors.New("no auth methods")
	}
	methods := make([]byte, nMethods)
	if _, err := io.ReadFull(r, methods); err != nil {
		return err
	}
	for _, m := range methods {
		if m == 0x00 {
			_, err := r.Write([]byte{0x05, 0x00})
			return err
		}
	}
	_, _ = r.Write([]byte{0x05, 0xFF})
	return errors.New("no acceptable auth method")
}

func readSOCKS5Request(r io.Reader) (string, error) {
	var hdr [4]byte
	if _, err := io.ReadFull(r, hdr[:]); err != nil {
		return "", err
	}
	if hdr[0] != 0x05 {
		return "", socks5ReplyError(0x01)
	}
	if hdr[1] != 0x01 {
		return "", socks5ReplyError(0x07) // Command not supported
	}

	var host string
	switch hdr[3] {
	case 0x01: // IPv4
		var ip [4]byte
		if _, err := io.ReadFull(r, ip[:]); err != nil {
			return "", err
		}
		host = net.IP(ip[:]).String()
	case 0x03: // Domain name
		var ln [1]byte
		if _, err := io.ReadFull(r, ln[:]); err != nil {
			return "", err
		}
		buf := make([]byte, int(ln[0]))
		if _, err := io.ReadFull(r, buf); err != nil {
			return "", err
		}
		host = string(buf)
	case 0x04: // IPv6
		var ip [16]byte
		if _, err := io.ReadFull(r, ip[:]); err != nil {
			return "", err
		}
		host = net.IP(ip[:]).String()
	default:
		return "", socks5ReplyError(0x08) // Address type not supported
	}

	var portBuf [2]byte
	if _, err := io.ReadFull(r, portBuf[:]); err != nil {
		return "", err
	}
	port := binary.BigEndian.Uint16(portBuf[:])
	if port == 0 {
		return "", socks5ReplyError(0x01)
	}
	return net.JoinHostPort(host, strconv.Itoa(int(port))), nil
}

type halfCloser interface {
	CloseWrite() error
}

func proxyBidirectional(a, b net.Conn) {
	var wg sync.WaitGroup
	wg.Add(2)

	copySide := func(dst, src net.Conn) {
		defer wg.Done()
		_, _ = io.Copy(dst, src)
		if hc, ok := dst.(halfCloser); ok {
			_ = hc.CloseWrite()
		}
	}

	go copySide(b, a)
	go copySide(a, b)
	wg.Wait()
}
