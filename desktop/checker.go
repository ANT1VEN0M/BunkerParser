package main

import (
	"bytes"
	"context"
	"crypto/tls"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"strconv"
	"strings"
	"sync"
	"time"
)

type CheckOptions struct {
	Mode        string   `json:"mode"`
	Workers     int      `json:"workers"`
	TimeoutSec  float64  `json:"timeoutSec"`
	XrayPath    string   `json:"xrayPath,omitempty"`
	Services    []string `json:"services,omitempty"`
	MinServices int      `json:"minServices,omitempty"`
}

type CheckResult struct {
	Seq           int    `json:"seq"`
	URI           string `json:"uri"`
	Scheme        string `json:"scheme"`
	Host          string `json:"host"`
	Port          int    `json:"port"`
	Remark        string `json:"remark"`
	Status        string `json:"status"` // alive | dead | skipped
	Stage         string `json:"stage"`  // tcp | tls | xray | skipped | stopped
	LatencyMs     int64  `json:"latencyMs"`
	Quality       int    `json:"quality"`
	ServicesOK    int    `json:"servicesOk"`
	ServicesTotal int    `json:"servicesTotal"`
	XraySupported bool   `json:"xraySupported"`
	Error         string `json:"error,omitempty"`
	Note          string `json:"note,omitempty"`
}

var defaultServices = []string{
	"https://www.gstatic.com/generate_204",
	"https://cp.cloudflare.com/generate_204",
}

func (o CheckOptions) normalized() CheckOptions {
	if o.Mode != "xray" {
		o.Mode = "tcp"
	}
	if o.Workers == 0 {
		o.Workers = 8
	}
	if o.Workers < 2 {
		o.Workers = 2
	}
	if o.Workers > 12 {
		o.Workers = 12
	}
	if o.TimeoutSec <= 0 {
		o.TimeoutSec = 2.5
	}
	if o.TimeoutSec < 0.5 {
		o.TimeoutSec = 0.5
	}
	if o.TimeoutSec > 30 {
		o.TimeoutSec = 30
	}
	if len(o.Services) == 0 {
		o.Services = append([]string(nil), defaultServices...)
	}
	if o.MinServices <= 0 {
		o.MinServices = 1
	}
	return o
}

func qualityScore(latencyMs int64, servicesOK, servicesTotal int) int {
	if servicesTotal > 0 {
		ratio := float64(servicesOK) / float64(servicesTotal)
		if ratio > 1 {
			ratio = 1
		}
		base := 100.0 - float64(latencyMs)/25.0
		if base < 30 {
			base = 30
		}
		q := int(base * ratio)
		if q > 100 {
			q = 100
		}
		return q
	}
	q := 100 - int(latencyMs/20)
	if q < 20 {
		q = 20
	}
	return q
}

// RunCheck checks items with either the built-in TCP/TLS fallback or external Xray.
// Items are returned in the same order as the input. onResult runs concurrently on worker
// goroutines; callbacks that mutate shared state must synchronize their own access.
func RunCheck(ctx context.Context, items []NodeItem, opts CheckOptions, onResult func(CheckResult)) ([]CheckResult, error) {
	opts = opts.normalized()
	xrayPath := ""
	if opts.Mode == "xray" {
		xrayPath = findXray(opts.XrayPath)
		if xrayPath == "" {
			return nil, errors.New("Xray не найден. Установите xray-core в PATH или укажите путь к бинарнику")
		}
	}

	results := make([]CheckResult, len(items))
	done := make([]bool, len(items))
	var mu sync.Mutex
	report := func(idx int, res CheckResult) {
		mu.Lock()
		results[idx] = res
		done[idx] = true
		mu.Unlock()
		if onResult != nil {
			onResult(res)
		}
	}

	var work []int
	for i, item := range items {
		if strings.EqualFold(item.Scheme, "ss") || strings.EqualFold(item.Scheme, "shadowsocks") {
			report(i, baseResult(item, "skipped", "skipped", "Shadowsocks исключён из проверки"))
			continue
		}
		if opts.Mode == "xray" && !item.XrayOK {
			report(i, baseResult(item, "skipped", "skipped", "Xray не поддерживает этот узел"))
			continue
		}
		work = append(work, i)
	}

	ctx, cancel := context.WithCancel(ctx)
	defer cancel()

	jobs := make(chan int)
	var wg sync.WaitGroup
	workers := opts.Workers
	if workers > len(work) && len(work) > 0 {
		workers = len(work)
	}
	for w := 0; w < workers; w++ {
		wg.Add(1)
		go func() {
			defer wg.Done()
			for idx := range jobs {
				if ctx.Err() != nil {
					report(idx, baseResult(items[idx], "dead", "stopped", "Проверка остановлена"))
					continue
				}
				item := items[idx]
				var res CheckResult
				if opts.Mode == "xray" {
					res = checkWithXray(ctx, item, opts, xrayPath)
				} else {
					res = checkDirect(ctx, item, opts)
				}
				report(idx, res)
			}
		}()
	}
	for _, idx := range work {
		select {
		case jobs <- idx:
		case <-ctx.Done():
			break
		}
		if ctx.Err() != nil {
			break
		}
	}
	close(jobs)
	wg.Wait()

	for i, item := range items {
		if !done[i] {
			results[i] = baseResult(item, "dead", "stopped", "Проверка остановлена")
		}
	}
	return results, nil
}

func baseResult(item NodeItem, status, stage, errMsg string) CheckResult {
	return CheckResult{
		Seq: item.Seq, URI: item.URI, Scheme: item.Scheme, Host: item.Host, Port: item.Port,
		Remark: item.Remark, Status: status, Stage: stage, Error: errMsg, XraySupported: item.XrayOK,
	}
}

func checkDirect(ctx context.Context, item NodeItem, opts CheckOptions) CheckResult {
	spec, ok := ParseProxySpec(item.URI)
	if !ok {
		return baseResult(item, "dead", "tcp", "Не удалось разобрать URI")
	}
	timeout := time.Duration(opts.TimeoutSec * float64(time.Second))
	dialer := net.Dialer{Timeout: timeout}
	start := time.Now()
	addr := net.JoinHostPort(spec.Host, strconv.Itoa(spec.Port))
	conn, err := dialer.DialContext(ctx, "tcp", addr)
	if err != nil {
		res := baseResult(item, "dead", "tcp", compactNetError(err))
		res.LatencyMs = time.Since(start).Milliseconds()
		return res
	}
	tcpLatency := time.Since(start).Milliseconds()
	security := strings.ToLower(spec.Security)
	if security != "tls" && security != "reality" && security != "xtls" {
		conn.Close()
		res := baseResult(item, "alive", "tcp", "")
		res.LatencyMs = tcpLatency
		res.Quality = qualityScore(tcpLatency, 0, 0)
		return res
	}
	// TLS is attempted when the node declares TLS/Reality, but a successful TCP
	// connection is still accepted as a fallback prefilter result.
	tlsConn := tls.Client(conn, &tls.Config{
		ServerName:         firstNonEmpty(spec.SNI, spec.HostHeader, spec.Host),
		InsecureSkipVerify: true,
		NextProtos:         splitALPN(spec.ALPN),
	})
	hsCtx, cancel := context.WithTimeout(ctx, timeout)
	defer cancel()
	hsStart := time.Now()
	hsErr := tlsConn.HandshakeContext(hsCtx)
	tlsConn.Close()
	if hsErr == nil {
		lat := tcpLatency + time.Since(hsStart).Milliseconds()
		res := baseResult(item, "alive", "tls", "")
		res.LatencyMs = lat
		res.Quality = qualityScore(lat, 0, 0)
		return res
	}
	res := baseResult(item, "alive", "tcp", "")
	res.LatencyMs = tcpLatency
	res.Quality = qualityScore(tcpLatency, 0, 0)
	res.Note = "TLS handshake не прошёл, зачтено TCP-соединение"
	return res
}

func compactNetError(err error) string {
	if err == nil {
		return ""
	}
	var ne net.Error
	if errors.As(err, &ne) && ne.Timeout() {
		return "timeout"
	}
	msg := err.Error()
	if len(msg) > 160 {
		msg = msg[:160]
	}
	return msg
}

func checkWithXray(ctx context.Context, item NodeItem, opts CheckOptions, xrayPath string) CheckResult {
	spec, ok := ParseProxySpec(item.URI)
	if !ok {
		return baseResult(item, "dead", "xray", "Не удалось разобрать URI")
	}
	timeout := time.Duration(opts.TimeoutSec * float64(time.Second))
	socksPort, err := freeLocalPort()
	if err != nil {
		return baseResult(item, "dead", "xray", "Нет свободного локального порта")
	}
	cfg, err := buildXrayConfig(spec, socksPort)
	if err != nil {
		return baseResult(item, "dead", "xray", err.Error())
	}
	tmpDir, err := os.MkdirTemp("", "bunker-xray-*")
	if err != nil {
		return baseResult(item, "dead", "xray", "Не удалось создать временный каталог")
	}
	defer os.RemoveAll(tmpDir)
	cfgPath := filepath.Join(tmpDir, "config.json")
	if err := os.WriteFile(cfgPath, cfg, 0o600); err != nil {
		return baseResult(item, "dead", "xray", "Не удалось записать конфиг Xray")
	}

	procCtx, procCancel := context.WithCancel(ctx)
	defer procCancel()
	cmd := exec.CommandContext(procCtx, xrayPath, "run", "-c", cfgPath)
	var stderr limitedBuffer
	stderr.limit = 2048
	cmd.Stderr = &stderr
	cmd.Stdout = io.Discard
	if err := cmd.Start(); err != nil {
		res := baseResult(item, "dead", "xray", "Не удалось запустить Xray")
		return res
	}
	waitCh := make(chan error, 1)
	go func() { waitCh <- cmd.Wait() }()
	var killOnce sync.Once
	killProc := func() {
		killOnce.Do(func() {
			if cmd.Process != nil {
				_ = cmd.Process.Kill()
			}
			<-waitCh
		})
	}
	defer killProc()

	socksAddr := net.JoinHostPort("127.0.0.1", strconv.Itoa(socksPort))
	ready := false
	startupDeadline := time.Now().Add(timeout)
	if t := time.Now().Add(3 * time.Second); t.After(startupDeadline) {
		startupDeadline = t
	}
	for {
		select {
		case <-ctx.Done():
			res := baseResult(item, "dead", "xray", "Проверка остановлена")
			return res
		case werr := <-waitCh:
			// Process exited early; put the result back for deferred cleanup.
			waitCh <- werr
			msg := "Xray завершился до подключения"
			if s := strings.TrimSpace(stderr.String()); s != "" {
				if i := strings.LastIndex(s, "\n"); i >= 0 {
					s = s[i+1:]
				}
				if len(s) > 120 {
					s = s[:120]
				}
				msg += ": " + s
			}
			return baseResult(item, "dead", "xray", msg)
		default:
		}
		if c, e := net.DialTimeout("tcp", socksAddr, 120*time.Millisecond); e == nil {
			c.Close()
			ready = true
			break
		}
		if time.Now().After(startupDeadline) {
			break
		}
		select {
		case <-ctx.Done():
		case <-time.After(80 * time.Millisecond):
		}
	}
	if !ready {
		killProc()
		return baseResult(item, "dead", "xray", "Xray не открыл локальный SOCKS5 порт")
	}

	totalServices := len(opts.Services)
	okCount := 0
	var lastErr string
	var bestLatency int64
	for _, svc := range opts.Services {
		lat, perr := probeThroughSOCKS5(ctx, socksAddr, svc, timeout)
		if perr != nil {
			lastErr = compactNetError(perr)
			continue
		}
		okCount++
		if bestLatency == 0 || lat < bestLatency {
			bestLatency = lat
		}
		if okCount >= opts.MinServices {
			break
		}
	}
	if okCount >= opts.MinServices {
		res := baseResult(item, "alive", "xray", "")
		res.LatencyMs = bestLatency
		res.ServicesOK = okCount
		res.ServicesTotal = totalServices
		res.Quality = qualityScore(bestLatency, okCount, totalServices)
		return res
	}
	res := baseResult(item, "dead", "xray", "HTTP через Xray не прошёл")
	if lastErr != "" {
		res.Error += ": " + lastErr
	}
	res.ServicesTotal = totalServices
	return res
}

type limitedBuffer struct {
	buf   bytes.Buffer
	limit int
}

func (b *limitedBuffer) Write(p []byte) (int, error) {
	if b.buf.Len() < b.limit {
		remain := b.limit - b.buf.Len()
		if len(p) > remain {
			b.buf.Write(p[:remain])
		} else {
			b.buf.Write(p)
		}
	}
	return len(p), nil
}

func (b *limitedBuffer) String() string { return b.buf.String() }

func freeLocalPort() (int, error) {
	l, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		return 0, err
	}
	defer l.Close()
	return l.Addr().(*net.TCPAddr).Port, nil
}

func probeThroughSOCKS5(parent context.Context, socksAddr, targetURL string, timeout time.Duration) (int64, error) {
	client := &http.Client{
		Timeout: timeout,
		Transport: &http.Transport{
			Proxy: nil,
			DialContext: func(ctx context.Context, network, addr string) (net.Conn, error) {
				return dialSOCKS5(ctx, socksAddr, addr, timeout)
			},
			TLSHandshakeTimeout:   timeout,
			ResponseHeaderTimeout: timeout,
			DisableKeepAlives:     true,
		},
		CheckRedirect: func(req *http.Request, via []*http.Request) error {
			return http.ErrUseLastResponse
		},
	}
	ctx, cancel := context.WithTimeout(parent, timeout)
	defer cancel()
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, targetURL, nil)
	if err != nil {
		return 0, err
	}
	req.Header.Set("User-Agent", "BunkerParser-Desktop/1.4.0")
	start := time.Now()
	resp, err := client.Do(req)
	if err != nil {
		return 0, err
	}
	_, _ = io.Copy(io.Discard, io.LimitReader(resp.Body, 4096))
	resp.Body.Close()
	lat := time.Since(start).Milliseconds()
	if resp.StatusCode < 200 || resp.StatusCode >= 400 {
		return lat, fmt.Errorf("HTTP %d", resp.StatusCode)
	}
	return lat, nil
}

func dialSOCKS5(ctx context.Context, proxyAddr, targetAddr string, timeout time.Duration) (net.Conn, error) {
	d := net.Dialer{Timeout: timeout}
	conn, err := d.DialContext(ctx, "tcp", proxyAddr)
	if err != nil {
		return nil, err
	}
	deadline := time.Now().Add(timeout)
	if dl, ok := ctx.Deadline(); ok && dl.Before(deadline) {
		deadline = dl
	}
	_ = conn.SetDeadline(deadline)
	fail := func(err error) (net.Conn, error) {
		conn.Close()
		return nil, err
	}
	if _, err := conn.Write([]byte{5, 1, 0}); err != nil {
		return fail(err)
	}
	resp := make([]byte, 2)
	if _, err := io.ReadFull(conn, resp); err != nil {
		return fail(err)
	}
	if resp[0] != 5 || resp[1] != 0 {
		return fail(errors.New("SOCKS5: метод аутентификации отклонён"))
	}
	host, portStr, err := net.SplitHostPort(targetAddr)
	if err != nil {
		return fail(err)
	}
	port, err := strconv.Atoi(portStr)
	if err != nil || port < 1 || port > 65535 {
		return fail(errors.New("SOCKS5: некорректный порт"))
	}
	req := []byte{5, 1, 0}
	if ip := net.ParseIP(host); ip != nil {
		if ip4 := ip.To4(); ip4 != nil {
			req = append(req, 1)
			req = append(req, ip4...)
		} else {
			req = append(req, 4)
			req = append(req, ip.To16()...)
		}
	} else {
		if len(host) > 255 {
			return fail(errors.New("SOCKS5: слишком длинное имя хоста"))
		}
		req = append(req, 3, byte(len(host)))
		req = append(req, []byte(host)...)
	}
	req = append(req, byte(port>>8), byte(port&0xff))
	if _, err := conn.Write(req); err != nil {
		return fail(err)
	}
	hdr := make([]byte, 4)
	if _, err := io.ReadFull(conn, hdr); err != nil {
		return fail(err)
	}
	if hdr[0] != 5 || hdr[1] != 0 {
		return fail(fmt.Errorf("SOCKS5: ошибка подключения (код %d)", hdr[1]))
	}
	switch hdr[3] {
	case 1:
		if _, err := io.ReadFull(conn, make([]byte, 4+2)); err != nil {
			return fail(err)
		}
	case 4:
		if _, err := io.ReadFull(conn, make([]byte, 16+2)); err != nil {
			return fail(err)
		}
	case 3:
		lb := make([]byte, 1)
		if _, err := io.ReadFull(conn, lb); err != nil {
			return fail(err)
		}
		if _, err := io.ReadFull(conn, make([]byte, int(lb[0])+2)); err != nil {
			return fail(err)
		}
	default:
		return fail(errors.New("SOCKS5: неизвестный тип адреса"))
	}
	_ = conn.SetDeadline(time.Time{})
	return conn, nil
}
