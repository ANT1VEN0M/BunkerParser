package main

import (
	"bytes"
	"context"
	"encoding/base64"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"
)

func doJSONRequest(t *testing.T, client *http.Client, method, url string, body any) (*http.Response, []byte) {
	t.Helper()
	var reader io.Reader
	if body != nil {
		b, err := json.Marshal(body)
		if err != nil {
			t.Fatal(err)
		}
		reader = bytes.NewReader(b)
	}
	req, err := http.NewRequest(method, url, reader)
	if err != nil {
		t.Fatal(err)
	}
	if body != nil {
		req.Header.Set("Content-Type", "application/json")
	}
	resp, err := client.Do(req)
	if err != nil {
		t.Fatal(err)
	}
	defer resp.Body.Close()
	data, _ := io.ReadAll(resp.Body)
	return resp, data
}

func TestServerIndexHealthAndFeeds(t *testing.T) {
	srv := httptest.NewServer(NewServer())
	defer srv.Close()
	client := srv.Client()

	resp, err := client.Get(srv.URL + "/")
	if err != nil {
		t.Fatal(err)
	}
	body, _ := io.ReadAll(resp.Body)
	resp.Body.Close()
	if resp.StatusCode != 200 || !strings.Contains(string(body), "BUNKER PARSER") {
		t.Fatalf("bad index: status=%d", resp.StatusCode)
	}
	if resp.Header.Get("X-Content-Type-Options") != "nosniff" {
		t.Fatal("missing security header")
	}

	resp, data := doJSONRequest(t, client, "GET", srv.URL+"/api/health", nil)
	if resp.StatusCode != 200 {
		t.Fatalf("health status %d %s", resp.StatusCode, data)
	}
	var health map[string]any
	if err := json.Unmarshal(data, &health); err != nil || health["version"] != appVersion {
		t.Fatalf("bad health: %s", data)
	}

	resp, data = doJSONRequest(t, client, "GET", srv.URL+"/api/feeds", nil)
	if resp.StatusCode != 200 {
		t.Fatalf("feeds status %d", resp.StatusCode)
	}
	var feeds struct {
		Feeds []Feed `json:"feeds"`
	}
	if err := json.Unmarshal(data, &feeds); err != nil || len(feeds.Feeds) != 12 {
		t.Fatalf("expected 12 feeds, got %d err=%v", len(feeds.Feeds), err)
	}

	resp, _ = doJSONRequest(t, client, "GET", srv.URL+"/api/feed?id=UNKNOWN", nil)
	if resp.StatusCode != http.StatusNotFound {
		t.Fatalf("unknown feed status %d", resp.StatusCode)
	}
}

func TestServerParseAndExport(t *testing.T) {
	srv := httptest.NewServer(NewServer())
	defer srv.Close()
	client := srv.Client()

	u1 := "vless://11111111-2222-3333-4444-555555555555@v.example:443?type=ws&security=tls&sni=v.example#One"
	u2 := "trojan://secret@t.example:443?type=ws#Two"
	resp, data := doJSONRequest(t, client, "POST", srv.URL+"/api/parse", map[string]any{
		"text":        u1 + "\n" + u1 + "\n" + u2,
		"deduplicate": true,
	})
	if resp.StatusCode != 200 {
		t.Fatalf("parse failed: %d %s", resp.StatusCode, data)
	}
	var parsed ExtractionResult
	if err := json.Unmarshal(data, &parsed); err != nil {
		t.Fatal(err)
	}
	if len(parsed.Items) != 2 || parsed.DuplicatesRemoved != 1 {
		t.Fatalf("bad parse: %+v", parsed)
	}
	if parsed.Items[0].XrayOK != true || parsed.Items[1].XrayOK != true {
		t.Fatalf("expected xray support flags: %+v", parsed.Items)
	}

	results := []CheckResult{
		{Seq: 1, URI: u1, Scheme: "vless", Host: "v.example", Port: 443, Status: "alive", LatencyMs: 120, ServicesOK: 1, ServicesTotal: 2},
		{Seq: 2, URI: u2, Scheme: "trojan", Host: "t.example", Port: 443, Status: "alive", LatencyMs: 80},
		{Seq: 3, URI: u2, Scheme: "trojan", Host: "t.example", Port: 443, Status: "dead"},
	}
	resp, data = doJSONRequest(t, client, "POST", srv.URL+"/api/export", map[string]any{
		"results": results, "kind": "mix", "rename": true,
	})
	if resp.StatusCode != 200 {
		t.Fatalf("export failed: %d %s", resp.StatusCode, data)
	}
	var exp exportResponse
	if err := json.Unmarshal(data, &exp); err != nil {
		t.Fatal(err)
	}
	if exp.Count != 2 || exp.FileName != "BLWL_MIX.txt" || !strings.Contains(exp.Text, "#profile-title: Бункер МИКС") {
		t.Fatalf("bad export: %+v", exp)
	}
	var exportedURIs []string
	for _, line := range strings.Split(exp.Text, "\n") {
		if line = strings.TrimSpace(line); line != "" && !strings.HasPrefix(line, "#") {
			exportedURIs = append(exportedURIs, line)
		}
	}
	if len(exportedURIs) != 2 {
		t.Fatalf("expected 2 exported uris, got %d", len(exportedURIs))
	}
	firstSpec, ok := ParseProxySpec(exportedURIs[0])
	if !ok || firstSpec.Remark != "BUNKER ⚡ | Планета 🌐 #01 | 1×2 | 443 | 120ms" {
		t.Fatalf("remark missing in export: %+v ok=%v", firstSpec, ok)
	}
	if strings.Contains(exp.Text, "dead") || strings.Count(exp.Text, "trojan://") != 1 {
		t.Fatalf("dead result leaked into export:\n%s", exp.Text)
	}

	resp, data = doJSONRequest(t, client, "POST", srv.URL+"/api/export", map[string]any{
		"uris": []string{u1, u2}, "kind": "base64", "rename": false,
	})
	if resp.StatusCode != 200 {
		t.Fatalf("base64 export failed: %d %s", resp.StatusCode, data)
	}
	exp = exportResponse{}
	_ = json.Unmarshal(data, &exp)
	decoded, err := base64.StdEncoding.DecodeString(strings.TrimSpace(exp.Text))
	if err != nil || !strings.Contains(string(decoded), "vless://") || !strings.Contains(string(decoded), "trojan://") {
		t.Fatalf("bad base64 export: %s err=%v", exp.Text, err)
	}

	resp, data = doJSONRequest(t, client, "POST", srv.URL+"/api/export", map[string]any{
		"uris": []string{u1}, "kind": "unknown",
	})
	if resp.StatusCode != http.StatusBadRequest {
		t.Fatalf("expected bad request, got %d %s", resp.StatusCode, data)
	}
}

func TestServerCheckJobFlow(t *testing.T) {
	host, port, cleanup := startTCPListener(t)
	defer cleanup()
	srv := httptest.NewServer(NewServer())
	defer srv.Close()
	client := srv.Client()

	good := fmt.Sprintf("vless://11111111-2222-3333-4444-555555555555@%s:%d?type=tcp#Good", host, port)
	ss := "ss://" + encodeBase64URL("aes-256-gcm:secret") + "@127.0.0.1:8388#SS"
	resp, data := doJSONRequest(t, client, "POST", srv.URL+"/api/check", map[string]any{
		"uris": []string{good, ss}, "mode": "tcp", "workers": 2, "timeoutSec": 1,
	})
	if resp.StatusCode != http.StatusAccepted {
		t.Fatalf("check start failed: %d %s", resp.StatusCode, data)
	}
	var started struct {
		JobID string `json:"jobId"`
		Total int    `json:"total"`
	}
	if err := json.Unmarshal(data, &started); err != nil || started.JobID == "" || started.Total != 2 {
		t.Fatalf("bad start response: %s", data)
	}
	var snap JobSnapshot
	deadline := time.Now().Add(4 * time.Second)
	for {
		resp, data = doJSONRequest(t, client, "GET", srv.URL+"/api/job/"+started.JobID, nil)
		if resp.StatusCode != 200 {
			t.Fatalf("job status %d %s", resp.StatusCode, data)
		}
		if err := json.Unmarshal(data, &snap); err != nil {
			t.Fatal(err)
		}
		if snap.State != "running" {
			break
		}
		if time.Now().After(deadline) {
			t.Fatalf("job timed out: %+v", snap)
		}
		time.Sleep(50 * time.Millisecond)
	}
	if snap.State != "done" || snap.Processed != 2 || snap.Alive != 1 || snap.Skipped != 1 || len(snap.Results) != 2 {
		t.Fatalf("bad final job: %+v", snap)
	}
	if snap.Results[0].Status != "alive" || snap.Results[1].Status != "skipped" {
		t.Fatalf("bad results: %+v", snap.Results)
	}

	// Invalid URI is rejected.
	resp, _ = doJSONRequest(t, client, "POST", srv.URL+"/api/check", map[string]any{"uris": []string{"not-a-uri"}})
	if resp.StatusCode != http.StatusBadRequest {
		t.Fatalf("expected bad request for invalid uri, got %d", resp.StatusCode)
	}
	// Xray mode without xray binary gives a clear 400 error (unless xray is installed in PATH).
	if findXray("") == "" {
		resp, data = doJSONRequest(t, client, "POST", srv.URL+"/api/check", map[string]any{
			"uris": []string{good}, "mode": "xray",
		})
		if resp.StatusCode != http.StatusBadRequest || !strings.Contains(string(data), "Xray не найден") {
			t.Fatalf("expected xray missing error, got %d %s", resp.StatusCode, data)
		}
	}
}

func TestFetchFeedMirrorFallback(t *testing.T) {
	var calls int
	upstream := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		calls++
		if r.URL.Path == "/primary" {
			w.WriteHeader(http.StatusBadGateway)
			return
		}
		io.WriteString(w, "vless://11111111-2222-3333-4444-555555555555@e.com:443?type=ws#Mirror")
	}))
	defer upstream.Close()
	s := NewServer()
	body, err := s.fetchFeed(context.Background(), Feed{URL: upstream.URL + "/primary", Mirror: upstream.URL + "/mirror"})
	if err != nil {
		t.Fatal(err)
	}
	if calls != 2 || !strings.Contains(body, "Mirror") {
		t.Fatalf("calls=%d body=%s", calls, body)
	}
}
