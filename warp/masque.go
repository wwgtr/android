package inuwarp

// entiny: the l4 connect path is adapted from github.com/Diniboy1123/usque (MIT); cloudflare's masque endpoint speaks http/3 on udp 443, which looks like ordinary quic traffic

import (
	"context"
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/tls"
	"crypto/x509"
	"encoding/base64"
	"encoding/pem"
	"errors"
	"fmt"
	"io"
	"math/big"
	"net"
	"net/http"
	"sort"
	"strconv"
	"strings"
	"sync"
	"sync/atomic"
	"time"

	quic "github.com/quic-go/quic-go"
	"github.com/quic-go/quic-go/http3"
)

const masqueSNI = "consumer-masque-proxy.cloudflareclient.com"

// NewEcKeyPair returns "private|public" for a masque device key: SEC1 private and PKIX public, both base64 DER.
func NewEcKeyPair() (string, error) {
	key, err := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	if err != nil {
		return "", err
	}
	priv, err := x509.MarshalECPrivateKey(key)
	if err != nil {
		return "", err
	}
	pub, err := x509.MarshalPKIXPublicKey(&key.PublicKey)
	if err != nil {
		return "", err
	}
	return base64.StdEncoding.EncodeToString(priv) + "|" + base64.StdEncoding.EncodeToString(pub), nil
}

type masqueProxy struct {
	tlsConfig *tls.Config
	endpoint  *net.UDPAddr
	mu        sync.Mutex
	client    *masqueClient
	closed    bool
	rx, tx    atomic.Int64
	lastOk    atomic.Int64
}

type masqueClient struct {
	udp  *net.UDPConn
	quic *quic.Conn
	h3   *http3.ClientConn
}

func newMasqueProxy(privateKey, endpointPub, endpoint string) (*masqueProxy, error) {
	raw, err := base64.StdEncoding.DecodeString(strings.TrimSpace(privateKey))
	if err != nil {
		return nil, fmt.Errorf("private key: %w", err)
	}
	key, err := x509.ParseECPrivateKey(raw)
	if err != nil {
		return nil, fmt.Errorf("private key: %w", err)
	}
	var peer *ecdsa.PublicKey
	if block, _ := pem.Decode([]byte(endpointPub)); block != nil {
		if parsed, err := x509.ParsePKIXPublicKey(block.Bytes); err == nil {
			peer, _ = parsed.(*ecdsa.PublicKey)
		}
	}
	der, err := x509.CreateCertificate(rand.Reader, &x509.Certificate{
		SerialNumber: big.NewInt(0),
		NotBefore:    time.Now().Add(-time.Hour),
		NotAfter:     time.Now().Add(24 * time.Hour),
	}, &x509.Certificate{}, &key.PublicKey, key)
	if err != nil {
		return nil, err
	}
	cfg := &tls.Config{
		Certificates:       []tls.Certificate{{Certificate: [][]byte{der}, PrivateKey: key}},
		ServerName:         masqueSNI,
		NextProtos:         []string{http3.NextProtoH3},
		InsecureSkipVerify: true,
	}
	if peer != nil {
		cfg.VerifyPeerCertificate = func(rawCerts [][]byte, _ [][]*x509.Certificate) error {
			if len(rawCerts) == 0 {
				return nil
			}
			cert, err := x509.ParseCertificate(rawCerts[0])
			if err != nil {
				return err
			}
			got, ok := cert.PublicKey.(*ecdsa.PublicKey)
			if !ok || !got.Equal(peer) {
				return errors.New("masque endpoint key mismatch")
			}
			return nil
		}
	}
	addr, err := net.ResolveUDPAddr("udp", endpoint)
	if err != nil {
		return nil, err
	}
	return &masqueProxy{tlsConfig: cfg, endpoint: addr}, nil
}

func (p *masqueProxy) conn(ctx context.Context) (*masqueClient, error) {
	p.mu.Lock()
	if p.closed {
		p.mu.Unlock()
		return nil, net.ErrClosed
	}
	if c := p.client; c != nil {
		p.mu.Unlock()
		return c, nil
	}
	p.mu.Unlock()
	local := &net.UDPAddr{IP: net.IPv4zero}
	if p.endpoint.IP.To4() == nil {
		local = &net.UDPAddr{IP: net.IPv6zero}
	}
	udp, err := net.ListenUDP("udp", local)
	if err != nil {
		return nil, err
	}
	tr := &quic.Transport{Conn: udp, ConnectionIDLength: 20}
	qc, err := tr.Dial(ctx, p.endpoint, p.tlsConfig, &quic.Config{
		KeepAlivePeriod:                20 * time.Second,
		InitialConnectionReceiveWindow: 10_000_000,
		MaxConnectionReceiveWindow:     10_000_000,
		InitialStreamReceiveWindow:     1_000_000,
		MaxStreamReceiveWindow:         1_000_000,
		MaxIncomingStreams:             100,
		MaxIncomingUniStreams:          100,
		InitialPacketSize:              1242,
		DisablePathMTUDiscovery:        true,
	})
	if err != nil {
		_ = udp.Close()
		return nil, err
	}
	c := &masqueClient{udp: udp, quic: qc, h3: (&http3.Transport{}).NewClientConn(qc)}
	p.mu.Lock()
	if p.closed || p.client != nil {
		existing := p.client
		p.mu.Unlock()
		c.close()
		if existing == nil {
			return nil, net.ErrClosed
		}
		return existing, nil
	}
	p.client = c
	p.mu.Unlock()
	return c, nil
}

func (c *masqueClient) close() {
	_ = c.quic.CloseWithError(0, "")
	_ = c.udp.Close()
}

func (p *masqueProxy) drop(c *masqueClient) {
	p.mu.Lock()
	if p.client != c {
		p.mu.Unlock()
		return
	}
	p.client = nil
	p.mu.Unlock()
	c.close()
}

func (p *masqueProxy) reset() {
	p.mu.Lock()
	c := p.client
	p.mu.Unlock()
	if c != nil {
		p.drop(c)
	}
}

func (p *masqueProxy) Close() {
	p.mu.Lock()
	p.closed = true
	c := p.client
	p.client = nil
	p.mu.Unlock()
	if c != nil {
		c.close()
	}
}

func (p *masqueProxy) open(ctx context.Context, target string) (net.Conn, error) {
	c, err := p.conn(ctx)
	if err != nil {
		return nil, err
	}
	stream, err := c.h3.OpenRequestStream(ctx)
	if err != nil {
		if ctx.Err() != nil {
			return nil, err
		}
		p.drop(c)
		if c, err = p.conn(ctx); err != nil {
			return nil, err
		}
		if stream, err = c.h3.OpenRequestStream(ctx); err != nil {
			p.drop(c)
			return nil, err
		}
	}
	req, err := http.NewRequestWithContext(ctx, http.MethodConnect, "https://"+target, nil)
	if err != nil {
		_ = stream.Close()
		return nil, err
	}
	req.Host = target
	if err := stream.SendRequestHeader(req); err != nil {
		_ = stream.Close()
		return nil, err
	}
	resp, err := stream.ReadResponse()
	if err != nil {
		_ = stream.Close()
		return nil, err
	}
	if resp.StatusCode < 200 || resp.StatusCode > 299 {
		_ = stream.Close()
		return nil, fmt.Errorf("connect rejected: %d", resp.StatusCode)
	}
	p.lastOk.Store(time.Now().Unix())
	return &masqueConn{stream: stream, local: c.udp.LocalAddr(), remote: masqueAddr(target), proxy: p}, nil
}

func (p *masqueProxy) DialContext(ctx context.Context, _ string, target string) (net.Conn, error) {
	var last error
	for i := 0; i < 2; i++ {
		dctx, cancel := context.WithTimeout(ctx, 12*time.Second)
		conn, err := p.open(dctx, target)
		cancel()
		if err == nil {
			return conn, nil
		}
		last = err
		if ctx.Err() != nil {
			return nil, ctx.Err()
		}
	}
	return nil, last
}

func (p *masqueProxy) state() (string, error) {
	return fmt.Sprintf("rx_bytes=%d\ntx_bytes=%d\nlast_handshake_time_sec=%d\nlast_handshake_time_nsec=0\nendpoint=%s\npersistent_keepalive_interval=20\n",
		p.rx.Load(), p.tx.Load(), p.lastOk.Load(), p.endpoint.String()), nil
}

type masqueStream interface {
	io.ReadWriteCloser
	CancelRead(quic.StreamErrorCode)
	SetDeadline(time.Time) error
	SetReadDeadline(time.Time) error
	SetWriteDeadline(time.Time) error
}

type masqueConn struct {
	stream masqueStream
	local  net.Addr
	remote net.Addr
	proxy  *masqueProxy
	once   sync.Once
}

func (c *masqueConn) Read(b []byte) (int, error) {
	n, err := c.stream.Read(b)
	if n > 0 {
		c.proxy.rx.Add(int64(n))
		c.proxy.lastOk.Store(time.Now().Unix())
	}
	return n, err
}

func (c *masqueConn) Write(b []byte) (int, error) {
	n, err := c.stream.Write(b)
	c.proxy.tx.Add(int64(n))
	return n, err
}

func (c *masqueConn) Close() error {
	var err error
	c.once.Do(func() {
		err = c.stream.Close()
		c.stream.CancelRead(quic.StreamErrorCode(http3.ErrCodeNoError))
	})
	return err
}

func (c *masqueConn) LocalAddr() net.Addr                { return c.local }
func (c *masqueConn) RemoteAddr() net.Addr               { return c.remote }
func (c *masqueConn) SetDeadline(t time.Time) error      { return c.stream.SetDeadline(t) }
func (c *masqueConn) SetReadDeadline(t time.Time) error  { return c.stream.SetReadDeadline(t) }
func (c *masqueConn) SetWriteDeadline(t time.Time) error { return c.stream.SetWriteDeadline(t) }

type masqueAddr string

func (a masqueAddr) Network() string { return "tcp" }
func (a masqueAddr) String() string  { return string(a) }

// StartMasque serves SOCKS5 on 127.0.0.1:port through cloudflare's masque endpoint (http/3 connect, tcp only).
// The first tcp connect to probeTarget must succeed, so a dead endpoint fails here instead of later.
func StartMasque(privateKey, endpointPub, endpoint string, port int, user, pass, probeTarget string, timeoutMs int) (int, error) {
	Stop()
	proxy, err := newMasqueProxy(privateKey, endpointPub, endpoint)
	if err != nil {
		return 0, err
	}
	if probeTarget != "" {
		ctx, cancel := context.WithTimeout(context.Background(), time.Duration(timeoutMs)*time.Millisecond)
		c, err := proxy.DialContext(ctx, "tcp", probeTarget)
		cancel()
		if err != nil {
			proxy.Close()
			return 0, err
		}
		_ = c.Close()
	}
	ln, err := net.Listen("tcp", net.JoinHostPort("127.0.0.1", strconv.Itoa(port)))
	if err != nil {
		if ln, err = net.Listen("tcp", "127.0.0.1:0"); err != nil {
			proxy.Close()
			return 0, err
		}
	}
	t := &tunnel{listener: ln, close: proxy.Close, ipcGet: proxy.state, rebind: proxy.reset, dial: proxy.DialContext, started: time.Now(), endpoint: endpoint}
	mu.Lock()
	current = t
	mu.Unlock()
	go serveSocks(ln, user, pass, proxy.DialContext)
	return ln.Addr().(*net.TCPAddr).Port, nil
}

// ProbeMasque tries a tcp connect to target through every endpoint at once and returns "endpoint|ms" for those
// that answer, fastest first, separated by ";".
func ProbeMasque(privateKey, endpointPub, endpoints, target string, timeoutMs int) string {
	type result struct {
		endpoint string
		ms       int64
	}
	var (
		wg      sync.WaitGroup
		lock    sync.Mutex
		results []result
	)
	limit := make(chan struct{}, 8)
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
			proxy, err := newMasqueProxy(privateKey, endpointPub, ep)
			if err != nil {
				return
			}
			defer proxy.Close()
			begin := time.Now()
			ctx, cancel := context.WithTimeout(context.Background(), time.Duration(timeoutMs)*time.Millisecond)
			defer cancel()
			c, err := proxy.open(ctx, target)
			if err != nil {
				return
			}
			_ = c.Close()
			lock.Lock()
			results = append(results, result{ep, time.Since(begin).Milliseconds()})
			lock.Unlock()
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
