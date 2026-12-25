package main

import (
	"context"
	"fmt"
	"net"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync/atomic"
	"testing"
	"time"
)

func startTCPListener(t *testing.T) (string, int, func()) {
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
			go func() {
				<-done
				c.Close()
			}()
		}
	}()
	addr := ln.Addr().(*net.TCPAddr)
	cleanup := func() {
		close(done)
		ln.Close()
	}
	return "127.0.0.1", addr.Port, cleanup
}

func TestRunCheckDirectTCPAliveDeadAndSkipped(t *testing.T) {
	host, port, cleanup := startTCPListener(t)
	defer cleanup()

	aliveURI := fmt.Sprintf("vless://11111111-2222-3333-4444-555555555555@%s:%d?type=tcp&security=none#Alive", host, port)
	itemAlive, ok := parseLine(1, aliveURI)
	if !ok {
		t.Fatal("parse alive")
	}
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	deadPort := ln.Addr().(*net.TCPAddr).Port
	ln.Close()
	deadURI := fmt.Sprintf("vless://11111111-2222-3333-4444-555555555555@%s:%d?type=tcp#Dead", host, deadPort)
	itemDead, _ := parseLine(2, deadURI)
	ssURI := "ss://" + encodeBase64URL("aes-256-gcm:secret") + "@127.0.0.1:8388#SS"
	itemSS, _ := parseLine(3, ssURI)

	results, err := RunCheck(context.Background(), []NodeItem{*itemAlive, *itemDead, *itemSS}, CheckOptions{
		Mode: "tcp", Workers: 2, TimeoutSec: 1,
	}, nil)
	if err != nil {
		t.Fatal(err)
	}
	if len(results) != 3 {
		t.Fatalf("results len = %d", len(results))
	}
	if results[0].Status != "alive" || results[0].Stage != "tcp" || results[0].Quality <= 0 {
		t.Fatalf("alive result: %+v", results[0])
	}
	if results[1].Status != "dead" || results[1].Error == "" {
		t.Fatalf("dead result: %+v", results[1])
	}
	if results[2].Status != "skipped" || !strings.Contains(results[2].Error, "Shadowsocks") {
		t.Fatalf("ss skip result: %+v", results[2])
	}
}

func TestRunCheckTLSAndFallback(t *testing.T) {
	ts := httptest.NewTLSServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.WriteHeader(http.StatusNoContent)
	}))
	defer ts.Close()
	tlsHost, tlsPort, err := net.SplitHostPort(ts.Listener.Addr().String())
	if err != nil {
		t.Fatal(err)
	}
	var port int
	fmt.Sscanf(tlsPort, "%d", &port)
	tlsURI := fmt.Sprintf("trojan://secret@%s:%d?security=tls&sni=example.com#TLS", tlsHost, port)
	itemTLS, ok := parseLine(1, tlsURI)
	if !ok {
		t.Fatal("parse tls")
	}
	results, err := RunCheck(context.Background(), []NodeItem{*itemTLS}, CheckOptions{
		Mode: "tcp", Workers: 2, TimeoutSec: 1,
	}, nil)
	if err != nil {
		t.Fatal(err)
	}
	if results[0].Status != "alive" || results[0].Stage != "tls" {
		t.Fatalf("expected TLS stage, got %+v", results[0])
	}

	host, portPlain, cleanup := startTCPListener(t)
	defer cleanup()
	fallbackURI := fmt.Sprintf("trojan://secret@%s:%d?security=tls&sni=example.com#Fallback", host, portPlain)
	itemFallback, _ := parseLine(2, fallbackURI)
	results, err = RunCheck(context.Background(), []NodeItem{*itemFallback}, CheckOptions{
		Mode: "tcp", Workers: 2, TimeoutSec: 1,
	}, nil)
	if err != nil {
		t.Fatal(err)
	}
	if results[0].Status != "alive" || results[0].Stage != "tcp" || results[0].Note == "" {
		t.Fatalf("expected TCP fallback, got %+v", results[0])
	}
}

func TestRunCheckProgressAndStop(t *testing.T) {
	host, port, cleanup := startTCPListener(t)
	defer cleanup()
	var items []NodeItem
	for i := 0; i < 6; i++ {
		item, _ := parseLine(i+1, fmt.Sprintf("vless://11111111-2222-3333-4444-555555555555@%s:%d?type=tcp#N%d", host, port, i))
		items = append(items, *item)
	}
	var progress atomic.Int32
	results, err := RunCheck(context.Background(), items, CheckOptions{Mode: "tcp", Workers: 2, TimeoutSec: 1}, func(r CheckResult) {
		progress.Add(1)
	})
	if err != nil {
		t.Fatal(err)
	}
	if got := progress.Load(); got != int32(len(items)) || len(results) != len(items) {
		t.Fatalf("progress=%d results=%d", got, len(results))
	}

	ctx, cancel := context.WithCancel(context.Background())
	cancel()
	results, err = RunCheck(ctx, items, CheckOptions{Mode: "tcp", Workers: 2, TimeoutSec: 1}, nil)
	if err != nil {
		t.Fatal(err)
	}
	for _, r := range results {
		if r.Status != "dead" || r.Stage != "stopped" {
			t.Fatalf("expected stopped result, got %+v", r)
		}
	}
}

func TestRunCheckOptionsNormalized(t *testing.T) {
	o := CheckOptions{}.normalized()
	if o.Mode != "tcp" || o.Workers != 8 || o.TimeoutSec != 2.5 || len(o.Services) != 2 || o.MinServices != 1 {
		t.Fatalf("unexpected defaults: %+v", o)
	}
	o = CheckOptions{Mode: "xray", Workers: 100, TimeoutSec: 0.1}.normalized()
	if o.Workers != 12 || o.TimeoutSec != 0.5 {
		t.Fatalf("unexpected clamp: %+v", o)
	}
}

func TestQualityScore(t *testing.T) {
	if q := qualityScore(100, 1, 1); q <= 0 || q > 100 {
		t.Fatalf("bad quality %d", q)
	}
	if q := qualityScore(5000, 0, 0); q < 20 {
		t.Fatalf("min quality violated: %d", q)
	}
	_ = time.Now
}
