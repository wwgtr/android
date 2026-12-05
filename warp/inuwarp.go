// Package inuwarp runs a Cloudflare WARP tunnel inside the app and exposes it as a local SOCKS5 proxy,
// so Telegram reaches its servers without a system VPN.
package inuwarp

import (
	"context"
	"crypto/rand"
	"encoding/base64"
	"encoding/binary"
	"encoding/hex"
	"errors"
	"fmt"
	"io"
	"net"
	"net/netip"
	"strconv"
	"strings"
	"sync"
	"time"

	"golang.org/x/crypto/curve25519"
)

type dialFunc func(ctx context.Context, network, address string) (net.Conn, error)

type tunnel struct {
	listener net.Listener
	close    func()
	ipcGet   func() (string, error)
}

var (
	mu      sync.Mutex
	current *tunnel
)

// NewKeyPair returns "private|public", both base64, for a fresh WireGuard key.
func NewKeyPair() (string, error) {
	var priv [32]byte
	if _, err := rand.Read(priv[:]); err != nil {
		return "", err
	}
	priv[0] &= 248
	priv[31] = (priv[31] & 127) | 64
	pub, err := curve25519.X25519(priv[:], curve25519.Basepoint)
	if err != nil {
		return "", err
	}
	return base64.StdEncoding.EncodeToString(priv[:]) + "|" + base64.StdEncoding.EncodeToString(pub), nil
}

func b64hex(value string) (string, error) {
	raw, err := base64.StdEncoding.DecodeString(strings.TrimSpace(value))
	if err != nil {
		return "", err
	}
	if len(raw) != 32 {
		return "", errors.New("bad key length")
	}
	return hex.EncodeToString(raw), nil
}

// Start brings the tunnel up and serves SOCKS5 on 127.0.0.1:port (0 picks a free port).
// jc above zero sends that many junk packets before each handshake, which hides the handshake from simple filters.
// Returns the port the proxy listens on.
func Start(privateKey, peerKey, addressV4, addressV6, endpoint string, port int, user, pass string, jc int) (int, error) {
	Stop()
	priv, err := b64hex(privateKey)
	if err != nil {
		return 0, fmt.Errorf("private key: %w", err)
	}
	peer, err := b64hex(peerKey)
	if err != nil {
		return 0, fmt.Errorf("peer key: %w", err)
	}
	var addrs []netip.Addr
	for _, a := range []string{addressV4, addressV6} {
		a = strings.TrimSpace(a)
		if i := strings.IndexByte(a, '/'); i >= 0 {
			a = a[:i]
		}
		if a == "" {
			continue
		}
		parsed, err := netip.ParseAddr(a)
		if err != nil {
			return 0, fmt.Errorf("address %q: %w", a, err)
		}
		addrs = append(addrs, parsed)
	}
	if len(addrs) == 0 {
		return 0, errors.New("no interface address")
	}
	var b strings.Builder
	fmt.Fprintf(&b, "private_key=%s\n", priv)
	if jc > 0 && obfuscationSupported {
		fmt.Fprintf(&b, "jc=%d\njmin=40\njmax=70\n", jc)
	}
	fmt.Fprintf(&b, "public_key=%s\nendpoint=%s\npersistent_keepalive_interval=20\nallowed_ip=0.0.0.0/0\nallowed_ip=::/0\n", peer, endpoint)

	dial, closeDevice, ipcGet, err := startDevice(addrs, 1280, b.String())
	if err != nil {
		return 0, err
	}
	ln, err := net.Listen("tcp", net.JoinHostPort("127.0.0.1", strconv.Itoa(port)))
	if err != nil {
		ln, err = net.Listen("tcp", "127.0.0.1:0")
		if err != nil {
			closeDevice()
			return 0, err
		}
	}
	t := &tunnel{listener: ln, close: closeDevice, ipcGet: ipcGet}
	mu.Lock()
	current = t
	mu.Unlock()
	go serveSocks(ln, user, pass, dial)
	return ln.Addr().(*net.TCPAddr).Port, nil
}

// Stop tears the tunnel down; it is safe to call when nothing runs.
func Stop() {
	mu.Lock()
	t := current
	current = nil
	mu.Unlock()
	if t == nil {
		return
	}
	_ = t.listener.Close()
	t.close()
}

// Running reports whether a tunnel is up.
func Running() bool {
	mu.Lock()
	defer mu.Unlock()
	return current != nil
}

// LastHandshake returns the unix time of the last completed handshake, or 0.
func LastHandshake() int64 {
	mu.Lock()
	t := current
	mu.Unlock()
	if t == nil {
		return 0
	}
	state, err := t.ipcGet()
	if err != nil {
		return 0
	}
	var latest int64
	for _, line := range strings.Split(state, "\n") {
		if v, ok := strings.CutPrefix(line, "last_handshake_time_sec="); ok {
			if n, err := strconv.ParseInt(strings.TrimSpace(v), 10, 64); err == nil && n > latest {
				latest = n
			}
		}
	}
	return latest
}

func serveSocks(ln net.Listener, user, pass string, dial dialFunc) {
	for {
		c, err := ln.Accept()
		if err != nil {
			return
		}
		go handleSocks(c, user, pass, dial)
	}
}

func handleSocks(c net.Conn, user, pass string, dial dialFunc) {
	defer c.Close()
	_ = c.SetDeadline(time.Now().Add(30 * time.Second))
	head := make([]byte, 2)
	if _, err := io.ReadFull(c, head); err != nil || head[0] != 5 {
		return
	}
	methods := make([]byte, int(head[1]))
	if _, err := io.ReadFull(c, methods); err != nil {
		return
	}
	want := byte(0)
	if user != "" {
		want = 2
	}
	found := false
	for _, m := range methods {
		if m == want {
			found = true
		}
	}
	if !found {
		_, _ = c.Write([]byte{5, 0xff})
		return
	}
	if _, err := c.Write([]byte{5, want}); err != nil {
		return
	}
	if want == 2 {
		ver := make([]byte, 2)
		if _, err := io.ReadFull(c, ver); err != nil {
			return
		}
		u := make([]byte, int(ver[1]))
		if _, err := io.ReadFull(c, u); err != nil {
			return
		}
		pl := make([]byte, 1)
		if _, err := io.ReadFull(c, pl); err != nil {
			return
		}
		p := make([]byte, int(pl[0]))
		if _, err := io.ReadFull(c, p); err != nil {
			return
		}
		if string(u) != user || string(p) != pass {
			_, _ = c.Write([]byte{1, 1})
			return
		}
		if _, err := c.Write([]byte{1, 0}); err != nil {
			return
		}
	}
	req := make([]byte, 4)
	if _, err := io.ReadFull(c, req); err != nil || req[0] != 5 {
		return
	}
	if req[1] != 1 {
		_, _ = c.Write([]byte{5, 7, 0, 1, 0, 0, 0, 0, 0, 0})
		return
	}
	var host string
	switch req[3] {
	case 1:
		ip := make([]byte, 4)
		if _, err := io.ReadFull(c, ip); err != nil {
			return
		}
		host = net.IP(ip).String()
	case 4:
		ip := make([]byte, 16)
		if _, err := io.ReadFull(c, ip); err != nil {
			return
		}
		host = net.IP(ip).String()
	case 3:
		l := make([]byte, 1)
		if _, err := io.ReadFull(c, l); err != nil {
			return
		}
		name := make([]byte, int(l[0]))
		if _, err := io.ReadFull(c, name); err != nil {
			return
		}
		host = string(name)
	default:
		_, _ = c.Write([]byte{5, 8, 0, 1, 0, 0, 0, 0, 0, 0})
		return
	}
	pb := make([]byte, 2)
	if _, err := io.ReadFull(c, pb); err != nil {
		return
	}
	target := net.JoinHostPort(host, strconv.Itoa(int(binary.BigEndian.Uint16(pb))))
	ctx, cancel := context.WithTimeout(context.Background(), 15*time.Second)
	remote, err := dial(ctx, "tcp", target)
	cancel()
	if err != nil {
		_, _ = c.Write([]byte{5, 5, 0, 1, 0, 0, 0, 0, 0, 0})
		return
	}
	defer remote.Close()
	if _, err := c.Write([]byte{5, 0, 0, 1, 0, 0, 0, 0, 0, 0}); err != nil {
		return
	}
	_ = c.SetDeadline(time.Time{})
	done := make(chan struct{}, 2)
	go func() { _, _ = io.Copy(remote, c); done <- struct{}{} }()
	go func() { _, _ = io.Copy(c, remote); done <- struct{}{} }()
	<-done
}
