package inuwarp

import (
	"bytes"
	"context"
	"crypto/tls"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"strings"
	"time"

	"golang.org/x/net/proxy"
)

// Fetch makes one https api call for the warp account. via picks the route: "" dials normally, "ip:a,b" connects
// to those addresses while keeping the real host name for tls (beats dns poisoning), "socks:host:port:user:pass"
// goes through a socks5 proxy. A non-2xx answer is returned as the error "HTTP <code>".
func Fetch(method, url, body, token, clientVersion, via string, timeoutMs int) (string, error) {
	timeout := time.Duration(timeoutMs) * time.Millisecond
	base := &net.Dialer{Timeout: timeout}
	dial := base.DialContext
	switch {
	case strings.HasPrefix(via, "ip:"):
		ips := strings.Split(strings.TrimPrefix(via, "ip:"), ",")
		dial = func(ctx context.Context, network, addr string) (net.Conn, error) {
			_, port, err := net.SplitHostPort(addr)
			if err != nil {
				return nil, err
			}
			var last error = errors.New("no address")
			for _, ip := range ips {
				ip = strings.TrimSpace(ip)
				if ip == "" {
					continue
				}
				c, err := base.DialContext(ctx, network, net.JoinHostPort(ip, port))
				if err == nil {
					return c, nil
				}
				last = err
			}
			return nil, last
		}
	case strings.HasPrefix(via, "socks:"):
		parts := strings.SplitN(strings.TrimPrefix(via, "socks:"), ":", 4)
		if len(parts) < 2 {
			return "", errors.New("bad socks route")
		}
		var auth *proxy.Auth
		if len(parts) == 4 && parts[2] != "" {
			auth = &proxy.Auth{User: parts[2], Password: parts[3]}
		}
		d, err := proxy.SOCKS5("tcp", net.JoinHostPort(parts[0], parts[1]), auth, base)
		if err != nil {
			return "", err
		}
		cd, ok := d.(proxy.ContextDialer)
		if !ok {
			return "", errors.New("socks dialer has no context")
		}
		dial = cd.DialContext
	}
	client := &http.Client{
		Timeout: timeout,
		Transport: &http.Transport{
			DialContext:         dial,
			TLSClientConfig:     &tls.Config{MinVersion: tls.VersionTLS12},
			TLSHandshakeTimeout: timeout,
			DisableKeepAlives:   true,
		},
	}
	var reader io.Reader
	if body != "" {
		reader = bytes.NewBufferString(body)
	}
	req, err := http.NewRequest(method, url, reader)
	if err != nil {
		return "", err
	}
	req.Header.Set("Content-Type", "application/json; charset=UTF-8")
	req.Header.Set("User-Agent", "okhttp/3.12.1")
	if clientVersion != "" {
		req.Header.Set("CF-Client-Version", clientVersion)
	}
	if token != "" {
		req.Header.Set("Authorization", "Bearer "+token)
	}
	resp, err := client.Do(req)
	if err != nil {
		return "", err
	}
	defer resp.Body.Close()
	out, err := io.ReadAll(io.LimitReader(resp.Body, 1<<20))
	if err != nil {
		return "", err
	}
	if resp.StatusCode < 200 || resp.StatusCode > 299 {
		return "", fmt.Errorf("HTTP %d", resp.StatusCode)
	}
	return string(out), nil
}
