package main

import (
	"context"
	"encoding/binary"
	"encoding/json"
	"io"
	"net"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"testing"
	"time"
)

func TestBuildXrayConfigVLESSRealityXHTTP(t *testing.T) {
	uri := "vless://11111111-2222-3333-4444-555555555555@v.example:443?type=xhttp&security=reality&sni=cdn.example&host=cdn.example&path=%2Fx&mode=packet-up&pbk=abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQ&sid=ab12&fp=chrome&spx=%2F&encryption=none&extra=%7B%22downloadSettings%22%3A%7B%22address%22%3A%22d.example%22%2C%22port%22%3A%22443%22%7D%7D#X"
	spec, ok := ParseProxySpec(uri)
	if !ok {
		t.Fatal("parse failed")
	}
	raw, err := buildXrayConfig(spec, 10809)
	if err != nil {
		t.Fatal(err)
	}
	var cfg map[string]any
	if err := json.Unmarshal(raw, &cfg); err != nil {
		t.Fatal(err)
	}
	inbounds := cfg["inbounds"].([]any)
	in := inbounds[0].(map[string]any)
	if in["protocol"] != "socks" || int(in["port"].(float64)) != 10809 || in["listen"] != "127.0.0.1" {
		t.Fatalf("bad inbound: %+v", in)
	}
	out := cfg["outbounds"].([]any)[0].(map[string]any)
	if out["protocol"] != "vless" || out["tag"] != "proxy" {
		t.Fatalf("bad outbound: %+v", out)
	}
	stream := out["streamSettings"].(map[string]any)
	if stream["network"] != "xhttp" || stream["security"] != "reality" {
		t.Fatalf("bad stream: %+v", stream)
	}
	reality := stream["realitySettings"].(map[string]any)
	if reality["serverName"] != "cdn.example" || reality["publicKey"] != "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQ" ||
		reality["shortId"] != "ab12" || reality["fingerprint"] != "chrome" || reality["spiderX"] != "/" {
		t.Fatalf("bad reality settings: %+v", reality)
	}
	xhttp := stream["xhttpSettings"].(map[string]any)
	if xhttp["path"] != "/x" || xhttp["mode"] != "packet-up" || xhttp["host"] != "cdn.example" {
		t.Fatalf("bad xhttp settings: %+v", xhttp)
	}
	extra, ok := xhttp["extra"].(map[string]any)
	if !ok {
		t.Fatalf("missing extra: %+v", xhttp)
	}
	ds := extra["downloadSettings"].(map[string]any)
	if ds["address"] != "d.example" || ds["port"].(float64) != 443 {
		t.Fatalf("extra not sanitized/numeric: %+v", ds)
	}
}

func TestBuildXrayConfigStreamVariants(t *testing.T) {
	cases := []struct {
		uri         string
		network     string
		wsPath      string
		grpcService string
		hostHeader  string
	}{
		{"trojan://secret@t.example:443?type=ws&path=%2Fws&host=cdn.example#W", "ws", "/ws", "", "cdn.example"},
		{"trojan://secret@t.example:443?type=grpc&serviceName=svc&mode=multi#G", "grpc", "", "svc", ""},
		{"trojan://secret@t.example:443?type=httpupgrade&path=%2Fhu&host=cdn.example#H", "httpupgrade", "/hu", "", "cdn.example"},
		{"vless://11111111-2222-3333-4444-555555555555@t.example:443?type=tcp&headerType=http&path=%2Fh&host=cdn.example#T", "tcp", "/h", "", "cdn.example"},
	}
	for _, c := range cases {
		spec, ok := ParseProxySpec(c.uri)
		if !ok {
			t.Fatalf("parse %s", c.uri)
		}
		raw, err := buildXrayConfig(spec, 10808)
		if err != nil {
			t.Fatalf("config %s: %v", c.uri, err)
		}
		var cfg map[string]any
		_ = json.Unmarshal(raw, &cfg)
		out := cfg["outbounds"].([]any)[0].(map[string]any)
		stream := out["streamSettings"].(map[string]any)
		if stream["network"] != c.network {
			t.Fatalf("%s network=%v want %s", c.uri, stream["network"], c.network)
		}
		switch c.network {
		case "ws":
			ws := stream["wsSettings"].(map[string]any)
			if ws["path"] != c.wsPath || ws["headers"].(map[string]any)["Host"] != c.hostHeader {
				t.Fatalf("bad ws: %+v", ws)
			}
		case "grpc":
			grpc := stream["grpcSettings"].(map[string]any)
			if grpc["serviceName"] != c.grpcService || grpc["multiMode"] != true {
				t.Fatalf("bad grpc: %+v", grpc)
			}
		case "httpupgrade":
			hu := stream["httpupgradeSettings"].(map[string]any)
			if hu["path"] != c.wsPath || hu["host"] != c.hostHeader {
				t.Fatalf("bad httpupgrade: %+v", hu)
			}
		case "tcp":
			header := stream["tcpSettings"].(map[string]any)["header"].(map[string]any)
			req := header["request"].(map[string]any)
			if header["type"] != "http" || req["headers"].(map[string]any)["Host"].([]any)[0] != c.hostHeader {
				t.Fatalf("bad tcp header: %+v", header)
			}
		}
	}
}

func TestBuildXrayConfigHysteria2AndRejections(t *testing.T) {
	hy2, ok := ParseProxySpec("hysteria2://pass@h.example:443?sni=h.example&insecure=1&alpn=h3&fp=chrome#H")
	if !ok {
		t.Fatal("parse hy2")
	}
	raw, err := buildXrayConfig(hy2, 10810)
	if err != nil {
		t.Fatal(err)
	}
	var cfg map[string]any
	_ = json.Unmarshal(raw, &cfg)
	out := cfg["outbounds"].([]any)[0].(map[string]any)
	if out["protocol"] != "hysteria" {
		t.Fatalf("protocol=%v", out["protocol"])
	}
	settings := out["settings"].(map[string]any)
	if settings["version"].(float64) != 2 || settings["address"] != "h.example" || int(settings["port"].(float64)) != 443 {
		t.Fatalf("bad hy2 settings: %+v", settings)
	}
	stream := out["streamSettings"].(map[string]any)
	hs := stream["hysteriaSettings"].(map[string]any)
	if hs["version"].(float64) != 2 || hs["auth"] != "pass" {
		t.Fatalf("bad hysteriaSettings: %+v", hs)
	}
	tls := stream["tlsSettings"].(map[string]any)
	if tls["serverName"] != "h.example" || tls["allowInsecure"] != true || tls["fingerprint"] != "chrome" {
		t.Fatalf("bad tls: %+v", tls)
	}
	if alpn := tls["alpn"].([]any); len(alpn) != 1 || alpn[0] != "h3" {
		t.Fatalf("bad alpn: %+v", alpn)
	}

	rejectURIs := []string{
		"hysteria2://pass@h.example:443?obfs=salamander#H",
		"vless://u@e.com:443?type=h2&security=tls#H2",
		"vless://u@e.com:443?type=quic&security=tls#Q",
		"vless://u@e.com:443?type=tcp&security=reality&pbk=short#R",
		"tuic://11111111-2222-3333-4444-555555555555:pw@t.example:443#T",
		"hysteria://h.example:443?auth=a#H1",
		"anytls://pw@a.example:443#A",
		"ss://" + encodeBase64URL("aes-256-gcm:pw") + "@s.example:8388#S",
	}
	for _, uri := range rejectURIs {
		spec, ok := ParseProxySpec(uri)
		if !ok {
			t.Fatalf("parse %s", uri)
		}
		if _, err := buildXrayConfig(spec, 10811); err == nil {
			t.Fatalf("expected rejection for %s", uri)
		}
	}
}

func TestFindXray(t *testing.T) {
	dir := t.TempDir()
	exe := filepath.Join(dir, "xray")
	if err := os.WriteFile(exe, []byte("#!/bin/sh\n"), 0o755); err != nil {
		t.Fatal(err)
	}
	if got := findXray(exe); got != exe {
		t.Fatalf("explicit path: got %q want %q", got, exe)
	}
	if got := findXray(dir); got != "" {
		t.Fatalf("directory must be rejected, got %q", got)
	}
	if got := findXray(filepath.Join(dir, "missing")); got != "" {
		t.Fatalf("missing path must be rejected, got %q", got)
	}
	if got := findXray("definitely-not-installed-xray-bunker"); got != "" {
		t.Fatalf("missing command must be rejected, got %q", got)
	}
}

// startFakeSOCKS5 runs a minimal no-auth SOCKS5 proxy that relays TCP.
func startFakeSOCKS5(t *testing.T, failCode byte) (string, func()) {
	t.Helper()
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	done := make(chan struct{})
	go func() {
		for {
			c, err := ln.Accept()
			if err != nil {
				return
			}
			go func(c net.Conn) {
				defer c.Close()
				buf := make([]byte, 2)
				if _, err := io.ReadFull(c, buf); err != nil || buf[0] != 5 {
					return
				}
				methods := make([]byte, int(buf[1]))
				if _, err := io.ReadFull(c, methods); err != nil {
					return
				}
				if _, err := c.Write([]byte{5, 0}); err != nil {
					return
				}
				hdr := make([]byte, 4)
				if _, err := io.ReadFull(c, hdr); err != nil || hdr[0] != 5 || hdr[1] != 1 {
					return
				}
				var host string
				switch hdr[3] {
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
					lb := make([]byte, 1)
					if _, err := io.ReadFull(c, lb); err != nil {
						return
					}
					name := make([]byte, int(lb[0]))
					if _, err := io.ReadFull(c, name); err != nil {
						return
					}
					host = string(name)
				default:
					return
				}
				pb := make([]byte, 2)
				if _, err := io.ReadFull(c, pb); err != nil {
					return
				}
				port := int(binary.BigEndian.Uint16(pb))
				if failCode != 0 {
					_, _ = c.Write([]byte{5, failCode, 0, 1, 0, 0, 0, 0, 0, 0})
					return
				}
				upstream, err := net.DialTimeout("tcp", net.JoinHostPort(host, strconv.Itoa(port)), time.Second)
				if err != nil {
					_, _ = c.Write([]byte{5, 5, 0, 1, 0, 0, 0, 0, 0, 0})
					return
				}
				defer upstream.Close()
				if _, err := c.Write([]byte{5, 0, 0, 1, 0, 0, 0, 0, 0, 0}); err != nil {
					return
				}
				errc := make(chan struct{}, 2)
				go func() { _, _ = io.Copy(upstream, c); errc <- struct{}{} }()
				go func() { _, _ = io.Copy(c, upstream); errc <- struct{}{} }()
				select {
				case <-errc:
				case <-done:
				}
			}(c)
		}
	}()
	return ln.Addr().String(), func() {
		close(done)
		ln.Close()
	}
}

func TestProbeThroughSOCKS5(t *testing.T) {
	target := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.WriteHeader(http.StatusNoContent)
	}))
	defer target.Close()
	proxyAddr, closeProxy := startFakeSOCKS5(t, 0)
	defer closeProxy()

	lat, err := probeThroughSOCKS5(context.Background(), proxyAddr, target.URL, 2*time.Second)
	if err != nil {
		t.Fatalf("probe failed: %v", err)
	}
	if lat < 0 {
		t.Fatalf("bad latency %d", lat)
	}

	// HTTP 500 must be reported as an error by the probe.
	bad := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.WriteHeader(http.StatusInternalServerError)
	}))
	defer bad.Close()
	if _, err := probeThroughSOCKS5(context.Background(), proxyAddr, bad.URL, 2*time.Second); err == nil || !strings.Contains(err.Error(), "HTTP 500") {
		t.Fatalf("expected HTTP 500 error, got %v", err)
	}

	// SOCKS5 error code must be surfaced.
	failProxy, closeFailProxy := startFakeSOCKS5(t, 5)
	defer closeFailProxy()
	if _, err := probeThroughSOCKS5(context.Background(), failProxy, target.URL, time.Second); err == nil {
		t.Fatal("expected SOCKS5 failure")
	}
}
