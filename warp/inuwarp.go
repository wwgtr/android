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
	"net/http"
	"net/netip"
	"sort"
	"strconv"
	"strings"
	"sync"
	"time"

	"golang.org/x/crypto/curve25519"
	"golang.org/x/crypto/nacl/box"
)

type dialFunc func(ctx context.Context, network, address string) (net.Conn, error)

type tunnel struct {
	listener net.Listener
	close    func()
	ipcGet   func() (string, error)
	rebind   func()
	dial     dialFunc
	started  time.Time
	endpoint string
}

var copyBuffers = sync.Pool{New: func() any { b := make([]byte, 128*1024); return &b }}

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
	return StartEx(privateKey, peerKey, addressV4, addressV6, endpoint, port, user, pass, junkSpec(jc), 1280)
}

func junkSpec(jc int) string {
	if jc <= 0 {
		return ""
	}
	return fmt.Sprintf("jc=%d\njmin=40\njmax=70\n", jc)
}

// obfLines keeps only the amneziawg keys that a stock wireguard server tolerates: junk before the handshake and the
// i1..i5 signature packets. Anything else would change the handshake itself and cloudflare would drop it.
func obfLines(spec string) string {
	if !obfuscationSupported {
		return ""
	}
	var b strings.Builder
	for _, line := range strings.Split(spec, "\n") {
		line = strings.TrimSpace(line)
		k, _, ok := strings.Cut(line, "=")
		if !ok {
			continue
		}
		switch k {
		case "jc", "jmin", "jmax", "i1", "i2", "i3", "i4", "i5":
			b.WriteString(line)
			b.WriteByte('\n')
		}
	}
	return b.String()
}

func clampMtu(mtu int) int {
	if mtu < 1000 || mtu > 1420 {
		return 1280
	}
	return mtu
}

// StartEx is Start with a raw obfuscation spec ("jc=4\njmin=..\ni1=<b 0x..>") and an mtu.
func StartEx(privateKey, peerKey, addressV4, addressV6, endpoint string, port int, user, pass, obf string, mtu int) (int, error) {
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
	b.WriteString(obfLines(obf))
	fmt.Fprintf(&b, "public_key=%s\nendpoint=%s\npersistent_keepalive_interval=15\nallowed_ip=0.0.0.0/0\nallowed_ip=::/0\n", peer, endpoint)

	dial, closeDevice, ipcGet, rebind, err := startDevice(addrs, clampMtu(mtu), b.String())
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
	t := &tunnel{listener: ln, close: closeDevice, ipcGet: ipcGet, rebind: rebind, dial: dial, started: time.Now(), endpoint: endpoint}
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

// Rebind moves the running tunnel onto the current network: wireguard reopens its udp socket, masque drops its quic connection and dials again on next use.
func Rebind() {
	mu.Lock()
	t := current
	mu.Unlock()
	if t != nil && t.rebind != nil {
		t.rebind()
	}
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
	ctx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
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
	go func() { pipe(remote, c); done <- struct{}{} }()
	go func() { pipe(c, remote); done <- struct{}{} }()
	<-done
}

func pipe(dst io.Writer, src io.Reader) {
	bp := copyBuffers.Get().(*[]byte)
	_, _ = io.CopyBuffer(dst, src, *bp)
	copyBuffers.Put(bp)
}

// Engine names the wireguard implementation compiled in.
func Engine() string {
	if obfuscationSupported {
		return "amneziawg"
	}
	return "wireguard"
}

// PublicKey derives the base64 public key from a base64 private key.
func PublicKey(privateKey string) (string, error) {
	raw, err := base64.StdEncoding.DecodeString(strings.TrimSpace(privateKey))
	if err != nil {
		return "", err
	}
	if len(raw) != 32 {
		return "", errors.New("bad key length")
	}
	pub, err := curve25519.X25519(raw, curve25519.Basepoint)
	if err != nil {
		return "", err
	}
	return base64.StdEncoding.EncodeToString(pub), nil
}

func active() *tunnel {
	mu.Lock()
	defer mu.Unlock()
	return current
}

// Stats returns "rx|tx|handshakeSec|handshakeNsec|uptimeSec|endpoint|keepalive" for the running tunnel, or "" when none runs.
func Stats() string {
	t := active()
	if t == nil {
		return ""
	}
	state, err := t.ipcGet()
	if err != nil {
		return ""
	}
	values := map[string]string{}
	for _, line := range strings.Split(state, "\n") {
		if i := strings.IndexByte(line, '='); i > 0 {
			values[line[:i]] = line[i+1:]
		}
	}
	endpoint := values["endpoint"]
	if endpoint == "" {
		endpoint = t.endpoint
	}
	return strings.Join([]string{
		values["rx_bytes"], values["tx_bytes"], values["last_handshake_time_sec"], values["last_handshake_time_nsec"],
		strconv.FormatInt(int64(time.Since(t.started).Seconds()), 10), endpoint, values["persistent_keepalive_interval"],
	}, "|")
}

// Ping opens a tcp connection to target through the tunnel and returns how long it took in milliseconds.
func Ping(target string, timeoutMs int) (int, error) {
	t := active()
	if t == nil {
		return 0, errors.New("not running")
	}
	ctx, cancel := context.WithTimeout(context.Background(), time.Duration(timeoutMs)*time.Millisecond)
	defer cancel()
	begin := time.Now()
	c, err := t.dial(ctx, "tcp", target)
	if err != nil {
		return 0, err
	}
	elapsed := time.Since(begin)
	_ = c.Close()
	return int(elapsed.Milliseconds()), nil
}

func client(t *tunnel, timeout time.Duration) *http.Client {
	return &http.Client{
		Timeout: timeout,
		Transport: &http.Transport{
			DialContext:         func(ctx context.Context, network, addr string) (net.Conn, error) { return t.dial(ctx, network, addr) },
			TLSHandshakeTimeout: timeout,
			DisableKeepAlives:   true,
		},
	}
}

// Trace returns cloudflare's trace page fetched through the tunnel: exit ip, colo, location, warp state.
func Trace(timeoutMs int) (string, error) {
	t := active()
	if t == nil {
		return "", errors.New("not running")
	}
	resp, err := client(t, time.Duration(timeoutMs)*time.Millisecond).Get("https://1.1.1.1/cdn-cgi/trace")
	if err != nil {
		return "", err
	}
	defer resp.Body.Close()
	body, err := io.ReadAll(io.LimitReader(resp.Body, 8192))
	if err != nil {
		return "", err
	}
	return string(body), nil
}

// SpeedTest downloads size bytes through the tunnel and returns "bytes|milliseconds".
func SpeedTest(size int, timeoutMs int) (string, error) {
	t := active()
	if t == nil {
		return "", errors.New("not running")
	}
	begin := time.Now()
	resp, err := client(t, time.Duration(timeoutMs)*time.Millisecond).Get("https://speed.cloudflare.com/__down?bytes=" + strconv.Itoa(size))
	if err != nil {
		return "", err
	}
	defer resp.Body.Close()
	bp := copyBuffers.Get().(*[]byte)
	n, err := io.CopyBuffer(io.Discard, resp.Body, *bp)
	copyBuffers.Put(bp)
	if err != nil && n == 0 {
		return "", err
	}
	return strconv.FormatInt(n, 10) + "|" + strconv.FormatInt(time.Since(begin).Milliseconds(), 10), nil
}

// Probe brings up a short-lived device per endpoint at the same time and returns "endpoint|ms" for those that
// complete a handshake, fastest first, separated by ";". The running tunnel is not touched.
func Probe(privateKey, peerKey, addressV4, addressV6, endpoints string, timeoutMs int, jc int) string {
	return ProbeEx(privateKey, peerKey, addressV4, addressV6, endpoints, timeoutMs, junkSpec(jc), 1280)
}

// ProbeEx is Probe with a raw obfuscation spec and an mtu.
func ProbeEx(privateKey, peerKey, addressV4, addressV6, endpoints string, timeoutMs int, obf string, mtu int) string {
	priv, err := b64hex(privateKey)
	if err != nil {
		return ""
	}
	peer, err := b64hex(peerKey)
	if err != nil {
		return ""
	}
	var addrs []netip.Addr
	for _, a := range []string{addressV4, addressV6} {
		a = strings.TrimSpace(a)
		if i := strings.IndexByte(a, '/'); i >= 0 {
			a = a[:i]
		}
		if parsed, err := netip.ParseAddr(a); err == nil {
			addrs = append(addrs, parsed)
		}
	}
	if len(addrs) == 0 {
		return ""
	}
	type result struct {
		endpoint string
		ms       int64
	}
	var (
		wg      sync.WaitGroup
		lock    sync.Mutex
		results []result
	)
	limit := make(chan struct{}, 12)
	for _, ep := range strings.Split(endpoints, ",") {
		ep = strings.TrimSpace(ep)
		if ep == "" {
			continue
		}
		wg.Add(1)
		go func(ep string) {
			defer wg.Done()
			limit <- struct{}{}
			defer func() { <-limit }()
			var b strings.Builder
			fmt.Fprintf(&b, "private_key=%s\n", priv)
			b.WriteString(obfLines(obf))
			fmt.Fprintf(&b, "public_key=%s\nendpoint=%s\npersistent_keepalive_interval=1\nallowed_ip=0.0.0.0/0\nallowed_ip=::/0\n", peer, ep)
			begin := time.Now()
			_, closeDevice, ipcGet, _, err := startDevice(addrs, clampMtu(mtu), b.String())
			if err != nil {
				return
			}
			defer closeDevice()
			deadline := begin.Add(time.Duration(timeoutMs) * time.Millisecond)
			for time.Now().Before(deadline) {
				state, err := ipcGet()
				if err == nil && handshakeDone(state) {
					lock.Lock()
					results = append(results, result{ep, time.Since(begin).Milliseconds()})
					lock.Unlock()
					return
				}
				time.Sleep(15 * time.Millisecond)
			}
		}(ep)
	}
	wg.Wait()
	sort.Slice(results, func(i, j int) bool { return results[i].ms < results[j].ms })
	parts := make([]string, 0, len(results))
	for _, r := range results {
		parts = append(parts, r.endpoint+"|"+strconv.FormatInt(r.ms, 10))
	}
	return strings.Join(parts, ";")
}

func handshakeDone(state string) bool {
	for _, line := range strings.Split(state, "\n") {
		if v, ok := strings.CutPrefix(line, "last_handshake_time_sec="); ok {
			if n, err := strconv.ParseInt(strings.TrimSpace(v), 10, 64); err == nil && n > 0 {
				return true
			}
		}
	}
	return false
}

// SealAnonymous encrypts message for the base64 X25519 public key as a libsodium sealed box, the format GitHub
// expects for repository secrets, and returns it base64 encoded.
func SealAnonymous(publicKey, message string) (string, error) {
	raw, err := base64.StdEncoding.DecodeString(strings.TrimSpace(publicKey))
	if err != nil {
		return "", err
	}
	if len(raw) != 32 {
		return "", errors.New("bad key length")
	}
	var pk [32]byte
	copy(pk[:], raw)
	sealed, err := box.SealAnonymous(nil, []byte(message), &pk, rand.Reader)
	if err != nil {
		return "", err
	}
	return base64.StdEncoding.EncodeToString(sealed), nil
}
