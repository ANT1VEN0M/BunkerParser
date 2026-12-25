package main

import (
	"context"
	"crypto/rand"
	"embed"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/url"
	"strings"
	"sync"
	"time"
)

//go:embed web/index.html
var webFS embed.FS

const appVersion = "1.4.0"

var feedList = []Feed{
	{ID: "RU_MOBILE_WL", Title: "РФ Mobile", Icon: "📱", Subtitle: "Белые списки · Igareck",
		URL:    "https://raw.githubusercontent.com/igareck/vpn-configs-for-russia/main/Vless-Reality-White-Lists-Rus-Mobile.txt",
		Mirror: "https://cdn.jsdelivr.net/gh/igareck/vpn-configs-for-russia@main/Vless-Reality-White-Lists-Rus-Mobile.txt"},
	{ID: "RU_MOBILE_BLACK", Title: "Mobile VLESS", Icon: "📶", Subtitle: "Мобильные сети · Igareck",
		URL:    "https://raw.githubusercontent.com/igareck/vpn-configs-for-russia/main/BLACK_VLESS_RUS_mobile.txt",
		Mirror: "https://cdn.jsdelivr.net/gh/igareck/vpn-configs-for-russia@main/BLACK_VLESS_RUS_mobile.txt"},
	{ID: "RU_BLACK_VLESS", Title: "РФ VLESS", Icon: "🇷🇺", Subtitle: "Чёрный список · Igareck",
		URL:    "https://raw.githubusercontent.com/igareck/vpn-configs-for-russia/main/BLACK_VLESS_RUS.txt",
		Mirror: "https://cdn.jsdelivr.net/gh/igareck/vpn-configs-for-russia@main/BLACK_VLESS_RUS.txt"},
	{ID: "RU_CIDR_CHECKED", Title: "РФ CIDR", Icon: "🛡️", Subtitle: "Проверенные сети · Igareck",
		URL:    "https://raw.githubusercontent.com/igareck/vpn-configs-for-russia/main/WHITE-CIDR-RU-checked.txt",
		Mirror: "https://cdn.jsdelivr.net/gh/igareck/vpn-configs-for-russia@main/WHITE-CIDR-RU-checked.txt"},
	{ID: "CLEAN_VLESS", Title: "VLESS", Icon: "⚡", Subtitle: "Чистая база · kort0881",
		URL:    "https://raw.githubusercontent.com/kort0881/vpn-vless-configs-russia/main/data/githubmirror/clean/vless.txt",
		Mirror: "https://cdn.jsdelivr.net/gh/kort0881/vpn-vless-configs-russia@main/data/githubmirror/clean/vless.txt"},
	{ID: "CLEAN_TROJAN", Title: "Trojan", Icon: "🐎", Subtitle: "Чистая база · kort0881",
		URL:    "https://raw.githubusercontent.com/kort0881/vpn-vless-configs-russia/main/data/githubmirror/clean/trojan.txt",
		Mirror: "https://cdn.jsdelivr.net/gh/kort0881/vpn-vless-configs-russia@main/data/githubmirror/clean/trojan.txt"},
	{ID: "CLEAN_HY2", Title: "Hysteria 2", Icon: "🚀", Subtitle: "Чистая база · kort0881",
		URL:    "https://raw.githubusercontent.com/kort0881/vpn-vless-configs-russia/main/data/githubmirror/clean/hysteria2.txt",
		Mirror: "https://cdn.jsdelivr.net/gh/kort0881/vpn-vless-configs-russia@main/data/githubmirror/clean/hysteria2.txt"},
	{ID: "RU_CIDR_ALL", Title: "РФ CIDR ALL", Icon: "🧱", Subtitle: "Все белые сети · Igareck",
		URL:    "https://raw.githubusercontent.com/igareck/vpn-configs-for-russia/main/WHITE-CIDR-RU-all.txt",
		Mirror: "https://cdn.jsdelivr.net/gh/igareck/vpn-configs-for-russia@main/WHITE-CIDR-RU-all.txt"},
	{ID: "CLEAN_VMESS", Title: "VMess", Icon: "📨", Subtitle: "Чистая база · kort0881",
		URL:    "https://raw.githubusercontent.com/kort0881/vpn-vless-configs-russia/main/data/githubmirror/clean/vmess.txt",
		Mirror: "https://cdn.jsdelivr.net/gh/kort0881/vpn-vless-configs-russia@main/data/githubmirror/clean/vmess.txt"},
	{ID: "CLEAN_TUIC", Title: "TUIC", Icon: "🌀", Subtitle: "Чистая база · kort0881",
		URL:    "https://raw.githubusercontent.com/kort0881/vpn-vless-configs-russia/main/data/githubmirror/clean/tuic.txt",
		Mirror: "https://cdn.jsdelivr.net/gh/kort0881/vpn-vless-configs-russia@main/data/githubmirror/clean/tuic.txt"},
	{ID: "CLEAN_HYSTERIA", Title: "Hysteria", Icon: "🌊", Subtitle: "Чистая база · kort0881",
		URL:    "https://raw.githubusercontent.com/kort0881/vpn-vless-configs-russia/main/data/githubmirror/clean/hysteria.txt",
		Mirror: "https://cdn.jsdelivr.net/gh/kort0881/vpn-vless-configs-russia@main/data/githubmirror/clean/hysteria.txt"},
	{ID: "ALIILAPRO_SERVER", Title: "ALIILAPRO", Icon: "🗂️", Subtitle: "Большая база · ALIILAPRO",
		URL:    "https://raw.githubusercontent.com/ALIILAPRO/v2rayNG-Config/main/server.txt",
		Mirror: "https://cdn.jsdelivr.net/gh/ALIILAPRO/v2rayNG-Config@main/server.txt"},
}

type Feed struct {
	ID       string `json:"id"`
	Title    string `json:"title"`
	Icon     string `json:"icon"`
	Subtitle string `json:"subtitle"`
	URL      string `json:"url"`
	Mirror   string `json:"mirror"`
}

type Job struct {
	ID        string        `json:"id"`
	CreatedAt time.Time     `json:"createdAt"`
	State     string        `json:"state"` // running | done | stopped | error
	Total     int           `json:"total"`
	Processed int           `json:"processed"`
	Alive     int           `json:"alive"`
	Dead      int           `json:"dead"`
	Skipped   int           `json:"skipped"`
	Error     string        `json:"error,omitempty"`
	Results   []CheckResult `json:"results"`

	mu     sync.Mutex
	cancel context.CancelFunc
}

type JobSnapshot struct {
	ID        string        `json:"id"`
	CreatedAt time.Time     `json:"createdAt"`
	State     string        `json:"state"`
	Total     int           `json:"total"`
	Processed int           `json:"processed"`
	Alive     int           `json:"alive"`
	Dead      int           `json:"dead"`
	Skipped   int           `json:"skipped"`
	Error     string        `json:"error,omitempty"`
	Results   []CheckResult `json:"results"`
}

func (j *Job) snapshot() JobSnapshot {
	j.mu.Lock()
	defer j.mu.Unlock()
	var results []CheckResult
	if j.Results != nil {
		results = append([]CheckResult(nil), j.Results...)
	}
	return JobSnapshot{
		ID: j.ID, CreatedAt: j.CreatedAt, State: j.State, Total: j.Total,
		Processed: j.Processed, Alive: j.Alive, Dead: j.Dead, Skipped: j.Skipped,
		Error: j.Error, Results: results,
	}
}

type Server struct {
	mu       sync.Mutex
	jobs     map[string]*Job
	jobOrder []string
	mux      *http.ServeMux
	client   *http.Client
}

func NewServer() *Server {
	s := &Server{
		jobs: map[string]*Job{},
		mux:  http.NewServeMux(),
		client: &http.Client{
			Timeout: 25 * time.Second,
		},
	}
	s.routes()
	return s
}

// isLoopbackHost reports whether a Host/Origin authority is loopback-only.
// Ported from BunkerPing desktop: the local UI must never be reachable or
// drivable from a non-loopback origin (DNS rebinding / CSRF guard).
func isLoopbackHost(hostHeader string) bool {
	host := hostHeader
	if h, _, err := net.SplitHostPort(hostHeader); err == nil {
		host = h
	}
	host = strings.Trim(host, "[]")
	return host == "127.0.0.1" || host == "::1" || strings.EqualFold(host, "localhost")
}

func (s *Server) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	if !isLoopbackHost(r.Host) {
		http.Error(w, "forbidden", http.StatusForbidden)
		return
	}
	if origin := r.Header.Get("Origin"); origin != "" {
		u, err := url.Parse(origin)
		if err != nil || !isLoopbackHost(u.Host) {
			http.Error(w, "forbidden", http.StatusForbidden)
			return
		}
	}
	w.Header().Set("X-Content-Type-Options", "nosniff")
	w.Header().Set("X-Frame-Options", "DENY")
	w.Header().Set("Referrer-Policy", "no-referrer")
	if r.URL.Path == "/" || r.URL.Path == "/index.html" {
		w.Header().Set("Content-Security-Policy", "default-src 'self'; script-src 'self' 'unsafe-inline'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; connect-src 'self'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'")
	}
	if strings.HasPrefix(r.URL.Path, "/api/") {
		w.Header().Set("Cache-Control", "no-store")
	}
	s.mux.ServeHTTP(w, r)
}

func (s *Server) routes() {
	s.mux.HandleFunc("/", s.handleIndex)
	s.mux.HandleFunc("/api/health", s.handleHealth)
	s.mux.HandleFunc("/api/feeds", s.handleFeeds)
	s.mux.HandleFunc("/api/feed", s.handleFeed)
	s.mux.HandleFunc("/api/parse", s.handleParse)
	s.mux.HandleFunc("/api/check", s.handleCheck)
	s.mux.HandleFunc("/api/job/", s.handleJob)
	s.mux.HandleFunc("/api/export", s.handleExport)
}

func writeJSON(w http.ResponseWriter, code int, v any) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.Header().Set("Cache-Control", "no-store")
	w.WriteHeader(code)
	_ = json.NewEncoder(w).Encode(v)
}

func writeErr(w http.ResponseWriter, code int, msg string) {
	writeJSON(w, code, map[string]string{"error": msg})
}

func (s *Server) handleIndex(w http.ResponseWriter, r *http.Request) {
	if r.URL.Path != "/" && r.URL.Path != "/index.html" {
		if r.URL.Path == "/favicon.ico" {
			w.WriteHeader(http.StatusNoContent)
			return
		}
		http.NotFound(w, r)
		return
	}
	if r.Method != http.MethodGet && r.Method != http.MethodHead {
		w.WriteHeader(http.StatusMethodNotAllowed)
		return
	}
	data, err := webFS.ReadFile("web/index.html")
	if err != nil {
		http.Error(w, "web UI не найдена", http.StatusInternalServerError)
		return
	}
	w.Header().Set("Content-Type", "text/html; charset=utf-8")
	w.Header().Set("Cache-Control", "no-store")
	w.WriteHeader(http.StatusOK)
	if r.Method == http.MethodGet {
		_, _ = w.Write(data)
	}
}

func (s *Server) handleHealth(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodGet {
		w.WriteHeader(http.StatusMethodNotAllowed)
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"version": appVersion,
		"xray":    findXray(""),
		"xrayOk":  findXray("") != "",
		"feeds":   len(feedList),
	})
}

func (s *Server) handleFeeds(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodGet {
		w.WriteHeader(http.StatusMethodNotAllowed)
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"feeds": feedList})
}

type feedResponse struct {
	ID    string `json:"id"`
	Title string `json:"title"`
	ExtractionResult
}

func (s *Server) handleFeed(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodGet {
		w.WriteHeader(http.StatusMethodNotAllowed)
		return
	}
	id := r.URL.Query().Get("id")
	var feed *Feed
	for i := range feedList {
		if feedList[i].ID == id {
			feed = &feedList[i]
			break
		}
	}
	if feed == nil {
		writeErr(w, http.StatusNotFound, "лента не найдена")
		return
	}
	body, err := s.fetchFeed(r.Context(), *feed)
	if err != nil {
		writeErr(w, http.StatusBadGateway, "Не удалось загрузить ленту: "+err.Error())
		return
	}
	extraction := ExtractWithStats(body, true)
	writeJSON(w, http.StatusOK, feedResponse{ID: feed.ID, Title: feed.Title, ExtractionResult: extraction})
}

func (s *Server) fetchFeed(ctx context.Context, feed Feed) (string, error) {
	var urls []string
	if feed.URL != "" {
		urls = append(urls, feed.URL)
	}
	if feed.Mirror != "" && feed.Mirror != feed.URL {
		urls = append(urls, feed.Mirror)
	}
	var lastErr error
	for _, u := range urls {
		req, err := http.NewRequestWithContext(ctx, http.MethodGet, u, nil)
		if err != nil {
			lastErr = err
			continue
		}
		req.Header.Set("User-Agent", "BunkerParser-Desktop/"+appVersion)
		resp, err := s.client.Do(req)
		if err != nil {
			lastErr = err
			continue
		}
		if resp.StatusCode != http.StatusOK {
			resp.Body.Close()
			lastErr = fmt.Errorf("HTTP %d", resp.StatusCode)
			continue
		}
		data, err := io.ReadAll(io.LimitReader(resp.Body, 8<<20))
		resp.Body.Close()
		if err != nil {
			lastErr = err
			continue
		}
		return string(data), nil
	}
	if lastErr == nil {
		lastErr = fmt.Errorf("нет доступных URL")
	}
	return "", lastErr
}

type parseRequest struct {
	Text        string `json:"text"`
	Deduplicate *bool  `json:"deduplicate"`
}

func (s *Server) handleParse(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		w.WriteHeader(http.StatusMethodNotAllowed)
		return
	}
	r.Body = http.MaxBytesReader(w, r.Body, 16<<20)
	var req parseRequest
	if err := json.NewDecoder(r.Body).Decode(&req); err != nil {
		writeErr(w, http.StatusBadRequest, "Некорректный JSON запроса")
		return
	}
	dedup := true
	if req.Deduplicate != nil {
		dedup = *req.Deduplicate
	}
	writeJSON(w, http.StatusOK, ExtractWithStats(req.Text, dedup))
}

type checkRequest struct {
	Text        string     `json:"text"`
	Items       []NodeItem `json:"items"`
	URIs        []string   `json:"uris"`
	Deduplicate *bool      `json:"deduplicate"`
	Mode        string     `json:"mode"`
	Workers     int        `json:"workers"`
	TimeoutSec  float64    `json:"timeoutSec"`
	XrayPath    string     `json:"xrayPath"`
	Services    []string   `json:"services"`
	MinServices int        `json:"minServices"`
}

func (s *Server) handleCheck(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		w.WriteHeader(http.StatusMethodNotAllowed)
		return
	}
	r.Body = http.MaxBytesReader(w, r.Body, 16<<20)
	var req checkRequest
	if err := json.NewDecoder(r.Body).Decode(&req); err != nil {
		writeErr(w, http.StatusBadRequest, "Некорректный JSON запроса")
		return
	}
	items := req.Items
	if len(items) == 0 && len(req.URIs) > 0 {
		for _, uri := range req.URIs {
			if item, ok := parseLine(1, uri); ok {
				items = append(items, *item)
			}
		}
	}
	if len(items) == 0 && strings.TrimSpace(req.Text) != "" {
		dedup := true
		if req.Deduplicate != nil {
			dedup = *req.Deduplicate
		}
		items = ExtractItems(req.Text, dedup)
	}
	if len(items) == 0 {
		writeErr(w, http.StatusBadRequest, "Нет узлов для проверки")
		return
	}
	if len(items) > 5000 {
		writeErr(w, http.StatusRequestEntityTooLarge, "Слишком много узлов (максимум 5000)")
		return
	}
	for i := range items {
		// Re-parse canonical fields so a client cannot spoof scheme/host/port.
		item, ok := parseLine(items[i].LineNo, items[i].URI)
		if !ok {
			writeErr(w, http.StatusBadRequest, fmt.Sprintf("Некорректный URI в позиции %d", i+1))
			return
		}
		if item.LineNo == 0 {
			item.LineNo = i + 1
		}
		item.Seq = i + 1
		items[i] = *item
	}

	opts := CheckOptions{
		Mode: req.Mode, Workers: req.Workers, TimeoutSec: req.TimeoutSec,
		XrayPath: req.XrayPath, Services: req.Services, MinServices: req.MinServices,
	}.normalized()
	if opts.Mode == "xray" && findXray(opts.XrayPath) == "" {
		writeErr(w, http.StatusBadRequest, "Xray не найден. Установите xray-core в PATH или укажите путь к бинарнику")
		return
	}
	jobID, err := randomID()
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "Не удалось создать задачу")
		return
	}
	ctx, cancel := context.WithCancel(context.Background())
	job := &Job{ID: jobID, CreatedAt: time.Now(), State: "running", Total: len(items), cancel: cancel}
	s.mu.Lock()
	s.jobs[jobID] = job
	s.jobOrder = append(s.jobOrder, jobID)
	s.pruneJobsLocked()
	s.mu.Unlock()

	go func() {
		results, runErr := RunCheck(ctx, items, opts, func(res CheckResult) {
			job.mu.Lock()
			job.Processed++
			switch res.Status {
			case "alive":
				job.Alive++
			case "dead":
				job.Dead++
			case "skipped":
				job.Skipped++
			}
			job.mu.Unlock()
		})
		job.mu.Lock()
		defer job.mu.Unlock()
		if runErr != nil {
			job.State = "error"
			job.Error = runErr.Error()
			return
		}
		job.Results = results
		if ctx.Err() != nil {
			job.State = "stopped"
		} else {
			job.State = "done"
		}
	}()
	writeJSON(w, http.StatusAccepted, map[string]any{"jobId": jobID, "total": len(items), "mode": opts.Mode})
}

func (s *Server) pruneJobsLocked() {
	const maxJobs = 20
	for len(s.jobOrder) > maxJobs {
		old := s.jobOrder[0]
		s.jobOrder = s.jobOrder[1:]
		delete(s.jobs, old)
	}
}

func (s *Server) handleJob(w http.ResponseWriter, r *http.Request) {
	path := strings.TrimPrefix(r.URL.Path, "/api/job/")
	parts := strings.Split(path, "/")
	id := parts[0]
	if id == "" {
		writeErr(w, http.StatusNotFound, "задача не найдена")
		return
	}
	s.mu.Lock()
	job := s.jobs[id]
	s.mu.Unlock()
	if job == nil {
		writeErr(w, http.StatusNotFound, "задача не найдена")
		return
	}
	if len(parts) == 2 && parts[1] == "stop" {
		if r.Method != http.MethodPost {
			w.WriteHeader(http.StatusMethodNotAllowed)
			return
		}
		job.mu.Lock()
		if job.cancel != nil {
			job.cancel()
		}
		job.mu.Unlock()
		writeJSON(w, http.StatusOK, map[string]any{"stopping": true})
		return
	}
	if len(parts) != 1 || r.Method != http.MethodGet {
		w.WriteHeader(http.StatusMethodNotAllowed)
		return
	}
	writeJSON(w, http.StatusOK, job.snapshot())
}

type exportRequest struct {
	Results []CheckResult `json:"results"`
	URIs    []string      `json:"uris"`
	Kind    string        `json:"kind"` // mix | cs | bs | base64 | plain
	Rename  *bool         `json:"rename"`
}

type exportResponse struct {
	Text     string `json:"text"`
	FileName string `json:"fileName"`
	Count    int    `json:"count"`
}

func (s *Server) handleExport(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		w.WriteHeader(http.StatusMethodNotAllowed)
		return
	}
	r.Body = http.MaxBytesReader(w, r.Body, 16<<20)
	var req exportRequest
	if err := json.NewDecoder(r.Body).Decode(&req); err != nil {
		writeErr(w, http.StatusBadRequest, "Некорректный JSON запроса")
		return
	}
	kind := strings.ToLower(strings.TrimSpace(req.Kind))
	if kind == "" {
		kind = "mix"
	}
	rename := true
	if req.Rename != nil {
		rename = *req.Rename
	}
	var lines []string
	if len(req.Results) > 0 {
		lines = exportResultLines(req.Results, kind, rename)
	} else {
		for i, uri := range req.URIs {
			item, ok := parseLine(i+1, uri)
			if !ok {
				continue
			}
			lines = append(lines, item.URI)
		}
	}
	header := ""
	fileName := "subscription.txt"
	switch kind {
	case "mix":
		header = "#profile-title: Бункер МИКС ⚡\n#profile-update-interval: 1\n# 🐈‍⬛ BUNKER PARSER\n\n"
		fileName = "BLWL_MIX.txt"
	case "cs":
		header = "#profile-title: Бункер ЧС 🖤\n#profile-update-interval: 1\n# 🐈‍⬛ BUNKER PARSER\n\n"
		fileName = "BLACK_LIST.txt"
	case "bs":
		header = "#profile-title: Бункер БС 🤍\n#profile-update-interval: 1\n# 🐈‍⬛ BUNKER PARSER\n\n"
		fileName = "WHITE_LIST.txt"
	case "base64":
		fileName = "subscription_b64.txt"
	case "plain":
		fileName = "nodes.txt"
	default:
		writeErr(w, http.StatusBadRequest, "Неизвестный формат экспорта")
		return
	}
	body := strings.Join(lines, "\n")
	if len(lines) > 0 {
		body += "\n"
	}
	if kind == "base64" {
		body = base64.StdEncoding.EncodeToString([]byte(body))
	} else {
		body = header + body
	}
	writeJSON(w, http.StatusOK, exportResponse{Text: body, FileName: fileName, Count: len(lines)})
}

func exportResultLines(results []CheckResult, kind string, rename bool) []string {
	heart := "⚡"
	if kind == "cs" {
		heart = "🖤"
	} else if kind == "bs" {
		heart = "🤍"
	}
	var lines []string
	idx := 0
	for _, cr := range results {
		if cr.Status != "" && cr.Status != "alive" {
			continue
		}
		idx++
		item, ok := parseLine(cr.Seq, cr.URI)
		if !ok {
			continue
		}
		uri := item.URI
		if rename && kind != "plain" && kind != "base64" {
			numStr := fmt.Sprintf("#%02d", idx)
			if len(results) >= 100 {
				numStr = fmt.Sprintf("#%03d", idx)
			}
			svcStr := "ONLINE"
			if cr.ServicesOK > 0 && cr.ServicesTotal > 0 {
				svcStr = fmt.Sprintf("%d×%d", cr.ServicesOK, cr.ServicesTotal)
			}
			portTag := fmt.Sprintf("%d", item.Port)
			if item.Port == 53 {
				portTag = "53/DNS"
			}
			pingStr := "—ms"
			if cr.LatencyMs > 0 {
				pingStr = fmt.Sprintf("%dms", cr.LatencyMs)
			}
			remark := fmt.Sprintf("BUNKER %s | Планета 🌐 %s | %s | %s | %s", heart, numStr, svcStr, portTag, pingStr)
			if kind == "bs" {
				remark = fmt.Sprintf("BUNKER 🤍 | Планета 🌐 %s | %s | %s | %s", numStr, svcStr, portTag, pingStr)
			}
			uri = RenameItem(*item, remark)
		}
		lines = append(lines, uri)
	}
	return lines
}

func randomID() (string, error) {
	b := make([]byte, 8)
	if _, err := rand.Read(b); err != nil {
		return "", err
	}
	return hex.EncodeToString(b), nil
}
