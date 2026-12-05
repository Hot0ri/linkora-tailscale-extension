// Package tsnetbridge is bound with gomobile into tsnetbridge.aar.
// It joins the tailnet as a userspace tsnet node (no Android VPN service)
// and reverse-proxies tailnet HTTP requests to a localhost Linkora project.
package tsnetbridge

import (
	"context"
	"encoding/json"
	"fmt"
	"net"
	"net/http"
	"net/http/httputil"
	"net/url"
	"strings"
	"sync"
	"time"

	"tailscale.com/tsnet"
)

type Bridge struct {
	mu       sync.Mutex
	server   *tsnet.Server
	listener net.Listener
	httpSrv  *http.Server
	hostname string
	url      string
	status   string
}

func NewBridge() *Bridge {
	return &Bridge{status: "disconnected"}
}

type result struct {
	Status   string `json:"status"`
	Hostname string `json:"hostname,omitempty"`
	URL      string `json:"url,omitempty"`
	Message  string `json:"message,omitempty"`
}

func encode(r result) string {
	b, _ := json.Marshal(r)
	return string(b)
}

// Start joins the tailnet. localPort=0 means connect only; a positive port
// also listens on tailnet TCP :80 and forwards to 127.0.0.1:localPort.
// The auth key is used only to start tsnet; persistent node state lives in
// stateDir inside the Android app's private files directory.
func (b *Bridge) Start(authKey string, hostname string, stateDir string, localPort int64) (string, error) {
	b.mu.Lock()
	defer b.mu.Unlock()
	b.stopLocked()

	if strings.TrimSpace(hostname) == "" {
		hostname = "linkora-phone"
	}
	srv := &tsnet.Server{
		Hostname:  hostname,
		AuthKey:   strings.TrimSpace(authKey),
		Dir:       stateDir,
		Ephemeral: false,
	}
	b.server = srv
	b.status = "connecting"
	if err := srv.Start(); err != nil {
		b.status = "error"
		return "", fmt.Errorf("tsnet start: %w", err)
	}

	ctx, cancel := context.WithTimeout(context.Background(), 90*time.Second)
	defer cancel()
	lc, err := srv.LocalClient()
	if err != nil {
		b.status = "error"
		return "", fmt.Errorf("tsnet local client: %w", err)
	}
	status, err := lc.Status(ctx)
	if err != nil {
		b.status = "error"
		return "", fmt.Errorf("tsnet status: %w", err)
	}
	dnsName := ""
	if status.Self != nil {
		dnsName = strings.TrimSuffix(status.Self.DNSName, ".")
	}
	if dnsName == "" {
		dnsName = hostname
	}
	b.hostname = dnsName
	b.status = "connected"
	b.url = ""

	if localPort > 0 {
		if localPort > 65535 {
			b.status = "error"
			return "", fmt.Errorf("invalid local port %d", localPort)
		}
		ln, err := srv.Listen("tcp", ":80")
		if err != nil {
			b.status = "error"
			return "", fmt.Errorf("tsnet listen :80: %w", err)
		}
		target, _ := url.Parse(fmt.Sprintf("http://127.0.0.1:%d", localPort))
		proxy := httputil.NewSingleHostReverseProxy(target)
		originalDirector := proxy.Director
		proxy.Director = func(r *http.Request) {
			originalDirector(r)
			r.Host = target.Host
		}
		b.listener = ln
		b.httpSrv = &http.Server{Handler: proxy}
		b.url = "http://" + dnsName + "/"
		b.status = "exposed"
		go func() { _ = b.httpSrv.Serve(ln) }()
	}

	return encode(result{Status: b.status, Hostname: b.hostname, URL: b.url}), nil
}

func (b *Bridge) Stop() (string, error) {
	b.mu.Lock()
	defer b.mu.Unlock()
	b.stopLocked()
	return encode(result{Status: "disconnected"}), nil
}

func (b *Bridge) Status() string {
	b.mu.Lock()
	defer b.mu.Unlock()
	return encode(result{Status: b.status, Hostname: b.hostname, URL: b.url})
}

func (b *Bridge) stopLocked() {
	if b.httpSrv != nil {
		ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
		_ = b.httpSrv.Shutdown(ctx)
		cancel()
		b.httpSrv = nil
	}
	if b.listener != nil {
		_ = b.listener.Close()
		b.listener = nil
	}
	if b.server != nil {
		_ = b.server.Close()
		b.server = nil
	}
	b.hostname = ""
	b.url = ""
	b.status = "disconnected"
}
