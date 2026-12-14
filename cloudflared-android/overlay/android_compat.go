package main

import (
	"context"
	"net"
	"os"
	"strings"
	"sync/atomic"
	"time"
	_ "unsafe"
)

//go:linkname netDefaultNS net.defaultNS
var netDefaultNS []string

func init() {
	servers := parseCloudflaredDNSServers(os.Getenv("CLOUDFLARED_DNS_SERVERS"))
	if len(servers) == 0 {
		servers = []string{"1.1.1.1:53", "1.0.0.1:53", "8.8.8.8:53", "8.8.4.4:53"}
	}

	// Only override defaultNS when Android DNS servers are explicitly supplied or /etc/resolv.conf is absent.
	if os.Getenv("CLOUDFLARED_DNS_SERVERS") != "" || !hasSystemResolvConf() {
		netDefaultNS = servers
		var rrCounter atomic.Uint32
		net.DefaultResolver = &net.Resolver{
			PreferGo: true,
			Dial: func(ctx context.Context, network, _ string) (net.Conn, error) {
				idx := rrCounter.Add(1) - 1
				dialer := &net.Dialer{Timeout: 5 * time.Second}
				var lastErr error
				for i := range servers {
					target := servers[(int(idx)+i)%len(servers)]
					conn, err := dialer.DialContext(ctx, network, target)
					if err == nil {
						return conn, nil
					}
					lastErr = err
				}
				return nil, lastErr
			},
		}
	}

	if os.Getenv("SSL_CERT_FILE") == "" && os.Getenv("SSL_CERT_DIR") == "" && !hasSystemCertBundle() {
		_ = os.Setenv(
			"SSL_CERT_DIR",
			"/apex/com.android.conscrypt/cacerts:/system/etc/security/cacerts:/data/misc/keychain/certs-added",
		)
	}
}

func parseCloudflaredDNSServers(raw string) []string {
	if strings.TrimSpace(raw) == "" {
		return nil
	}
	parts := strings.Split(raw, ",")
	out := make([]string, 0, len(parts))
	for _, p := range parts {
		addr := strings.TrimSpace(p)
		if addr == "" {
			continue
		}
		if _, _, err := net.SplitHostPort(addr); err != nil {
			addr = net.JoinHostPort(strings.Trim(addr, "[]"), "53")
		}
		out = append(out, addr)
	}
	return out
}

func hasSystemResolvConf() bool {
	info, err := os.Stat("/etc/resolv.conf")
	return err == nil && info.Size() > 0
}

func hasSystemCertBundle() bool {
	for _, path := range []string{
		"/etc/ssl/certs/ca-certificates.crt",
		"/etc/pki/tls/certs/ca-bundle.crt",
		"/etc/ssl/cert.pem",
	} {
		if _, err := os.Stat(path); err == nil {
			return true
		}
	}
	return false
}
