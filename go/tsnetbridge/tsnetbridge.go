// Package tsnetbridge is bound with gomobile into tsnetbridge.aar.
// It joins the tailnet as a userspace tsnet node (no Android VPN service)
// and reverse-proxies tailnet HTTP requests to a localhost Linkora project.
package tsnetbridge

import (
	"context"
	"encoding/json"
	"fmt"
	"log"
	"net"
	"net/http"
	"net/http/httputil"
	"net/url"
	"os"
	"path/filepath"
	"regexp"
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

var authKeyPattern = regexp.MustCompile(`tskey-[A-Za-z0-9._-]+`)

// redact removes anything that looks like a Tailscale auth key from logs.
func redact(s string) string {
	return authKeyPattern.ReplaceAllString(s, "tskey-[redacted]")
}

func tsnetLogf(format string, args ...any) {
	// Android logcat captures Go stderr from the app process.
	log.Printf("tsnet: %s", redact(fmt.Sprintf(format, args...)))
}

// prepareAndroidEnv gives tsnet/logtail the writable directories Android
// apps do not get by default (no HOME, no /tmp). Without this, startup can
// die with "no safe place found to store log state".
func prepareAndroidEnv(stateDir string) error {
	logsDir := filepath.Join(stateDir, "logs")
	tmpDir := filepath.Join(stateDir, "tmp")
	for _, dir := range []string{stateDir, logsDir, tmpDir} {
		if err := os.MkdirAll(dir, 0o700); err != nil {
			return fmt.Errorf("create %s: %w", dir, err)
		}
	}
	home := filepath.Dir(stateDir)
	for key, value := range map[string]string{
		"HOME":            home,
		"TMPDIR":          tmpDir,
		"XDG_CACHE_HOME":  filepath.Join(home, "cache"),
		"TS_LOGS_DIR":     logsDir,
		"TS_NO_LOGS_NO_SUPPORT": "1",
	} {
		if os.Getenv(key) == "" {
			_ = os.Setenv(key, value)
		}
	}
	_ = os.MkdirAll(filepath.Join(home, "cache"), 0o700)
	return nil
}

// Start joins the tailnet. localPort=0 means connect only; a positive port
// also listens on tailnet TCP :80 and forwards to 127.0.0.1:localPort.
// The auth key is used only to start tsnet; persistent node state lives in
// stateDir inside the Android app's private files directory.
// Start only reports connected/exposed after tsnet reaches BackendState
// Running; NeedsLogin/AuthURL and other states are returned as errors
// instead of a false-positive hostname.
func (b *Bridge) Start(authKey string, hostname string, stateDir string, localPort int64) (string, error) {
	b.mu.Lock()
	defer b.mu.Unlock()
	b.stopLocked()

	if strings.TrimSpace(hostname) == "" {
		hostname = "linkora-phone"
	}
	if strings.TrimSpace(stateDir) == "" {
		b.status = "error"
		return "", fmt.Errorf("tsnet state directory is empty")
	}
	if err := prepareAndroidEnv(stateDir); err != nil {
		b.status = "error"
		return "", err
	}
	srv := &tsnet.Server{
		Hostname:  hostname,
		AuthKey:   strings.TrimSpace(authKey),
		Dir:       stateDir,
		Ephemeral: false,
		Logf:      tsnetLogf,
		UserLogf:  tsnetLogf,
	}
	b.server = srv
	b.status = "connecting"

	ctx, cancel := context.WithTimeout(context.Background(), 120*time.Second)
	defer cancel()
	status, err := srv.Up(ctx)
	if err != nil {
		b.status = "error"
		state := ""
		if status != nil {
			state = status.BackendState
		}
		return "", fmt.Errorf("tsnet up (state=%q): %s", state, redact(err.Error()))
	}
	if status == nil || status.BackendState != "Running" {
		b.status = "error"
		state := "unknown"
		auth := false
		if status != nil {
			state = status.BackendState
			auth = status.AuthURL != ""
		}
		return "", fmt.Errorf("tsnet not running: backend state %q, auth URL present: %v (check auth key / machine approval)", state, auth)
	}
	dnsName := ""
	if status.Self != nil {
		dnsName = strings.TrimSuffix(status.Self.DNSName, ".")
	}
	if dnsName == "" {
		// Running without a DNS name: fall back to the tailnet IP so the
		// reported URL is still real, never the unverified requested name.
		if len(status.TailscaleIPs) > 0 {
			dnsName = status.TailscaleIPs[0].String()
		} else {
			b.status = "error"
			return "", fmt.Errorf("tsnet running but no DNS name or tailnet IP reported")
		}
	}
	b.hostname = dnsName
	b.status = "connected"
	b.url = ""
	message := fmt.Sprintf("Tailnet IP: %v", status.TailscaleIPs)
	tsnetLogf("up: hostname=%s %s", dnsName, message)

	if localPort > 0 {
		if localPort > 65535 {
			b.status = "error"
			return "", fmt.Errorf("invalid local port %d", localPort)
		}
		ln, err := srv.Listen("tcp", ":80")
		if err != nil {
			b.status = "error"
			return "", fmt.Errorf("tsnet listen :80: %s", redact(err.Error()))
		}
		target, _ := url.Parse(fmt.Sprintf("http://127.0.0.1:%d", localPort))
		proxy := httputil.NewSingleHostReverseProxy(target)
		originalDirector := proxy.Director
		proxy.Director = func(r *http.Request) {
			originalDirector(r)
			r.Host = target.Host
		}
		proxy.ErrorLog = log.New(log.Writer(), "tsnet-proxy: ", log.LstdFlags)
		b.listener = ln
		b.httpSrv = &http.Server{Handler: proxy}
		b.url = "http://" + dnsName + "/"
		b.status = "exposed"
		go func() {
			if err := b.httpSrv.Serve(ln); err != nil && err != http.ErrServerClosed {
				tsnetLogf("serve tailnet :80: %v", err)
			}
		}()
	}

	return encode(result{Status: b.status, Hostname: b.hostname, URL: b.url, Message: message}), nil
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
