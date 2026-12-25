package main

import (
	"bytes"
	"encoding/base64"
	"encoding/json"
	"html"
	"net/url"
	"regexp"
	"strconv"
	"strings"
)

// ProxySpec is the canonical, engine-independent description of a proxy node.
type ProxySpec struct {
	Type          string `json:"type"`
	Host          string `json:"host"`
	Port          int    `json:"port"`
	UUID          string `json:"uuid,omitempty"`
	Password      string `json:"password,omitempty"`
	Method        string `json:"method,omitempty"`
	AlterID       int    `json:"alterId,omitempty"`
	Cipher        string `json:"cipher,omitempty"`
	Network       string `json:"network"`
	Security      string `json:"security"`
	Flow          string `json:"flow,omitempty"`
	Encryption    string `json:"encryption,omitempty"`
	HeaderType    string `json:"headerType,omitempty"`
	SNI           string `json:"sni,omitempty"`
	HostHeader    string `json:"hostHeader,omitempty"`
	Path          string `json:"path,omitempty"`
	ServiceName   string `json:"serviceName,omitempty"`
	Mode          string `json:"mode,omitempty"`
	Extra         string `json:"extra,omitempty"`
	ALPN          string `json:"alpn,omitempty"`
	Fingerprint   string `json:"fingerprint,omitempty"`
	AllowInsecure bool   `json:"allowInsecure,omitempty"`
	PublicKey     string `json:"publicKey,omitempty"`
	ShortID       string `json:"shortId,omitempty"`
	SpiderX       string `json:"spiderX,omitempty"`
	Obfs          string `json:"obfs,omitempty"`
	ObfsPassword  string `json:"obfsPassword,omitempty"`
	Up            string `json:"up,omitempty"`
	Down          string `json:"down,omitempty"`
	AuthStr       string `json:"authStr,omitempty"`
	Protocol      string `json:"protocol,omitempty"`
	Token         string `json:"token,omitempty"`
	KCPSeed       string `json:"kcpSeed,omitempty"`
	Remark        string `json:"remark,omitempty"`
}

var uuidRe = regexp.MustCompile(`^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[1-5][0-9a-fA-F]{3}-[89abAB][0-9a-fA-F]{3}-[0-9a-fA-F]{12}$`)

func unescapeHTML(s string) string { return html.UnescapeString(s) }

func encodeBase64(s string) string { return base64.StdEncoding.EncodeToString([]byte(s)) }

func encodeBase64URL(s string) string {
	return base64.RawURLEncoding.EncodeToString([]byte(s))
}

func decodeBase64(s string) (string, bool) {
	clean := strings.NewReplacer("\r", "", "\n", "", " ", "", "\t", "").Replace(strings.TrimSpace(s))
	if clean == "" {
		return "", false
	}
	clean = strings.NewReplacer("-", "+", "_", "/").Replace(clean)
	if m := len(clean) % 4; m != 0 {
		clean += strings.Repeat("=", 4-m)
	}
	b, err := base64.StdEncoding.DecodeString(clean)
	if err != nil {
		return "", false
	}
	return string(b), true
}

func urlDecode(s string) string {
	v, err := url.QueryUnescape(s)
	if err != nil {
		return s
	}
	return v
}

func urlEncode(s string) string {
	return strings.ReplaceAll(url.QueryEscape(s), "+", "%20")
}

func parseQuery(q string) map[string]string {
	out := map[string]string{}
	q = strings.TrimPrefix(strings.TrimSpace(q), "?")
	for _, part := range strings.Split(q, "&") {
		if part == "" {
			continue
		}
		k, v, ok := strings.Cut(part, "=")
		if !ok {
			v = ""
		}
		key := strings.ToLower(strings.TrimSpace(urlDecode(k)))
		if key != "" {
			out[key] = urlDecode(v)
		}
	}
	return out
}

func buildQuery(pairs [][2]string) string {
	var out []string
	for _, p := range pairs {
		if strings.TrimSpace(p[1]) == "" {
			continue
		}
		out = append(out, urlEncode(p[0])+"="+urlEncode(p[1]))
	}
	return strings.Join(out, "&")
}

func splitBaseAndFrag(raw string) (string, string) {
	if i := strings.Index(raw, "#"); i >= 0 {
		return raw[:i], raw[i+1:]
	}
	return raw, ""
}

func extractHostPort(hp string, def int) (string, int) {
	s := strings.TrimSpace(hp)
	if strings.HasPrefix(s, "[") {
		if end := strings.Index(s, "]"); end > 1 {
			host := s[1:end]
			rest := s[end+1:]
			if strings.HasPrefix(rest, ":") {
				if p, err := strconv.Atoi(strings.TrimPrefix(rest, ":")); err == nil {
					return host, p
				}
			}
			return host, def
		}
		return strings.TrimPrefix(s, "["), def
	}
	if strings.Count(s, ":") == 1 {
		host, ps, _ := strings.Cut(s, ":")
		if p, err := strconv.Atoi(ps); err == nil {
			return host, p
		}
		return host, def
	}
	return s, def
}

func truthy(v string) bool {
	switch strings.ToLower(strings.TrimSpace(v)) {
	case "1", "true", "yes", "on":
		return true
	}
	return false
}

func normalizeNetwork(v string) string {
	switch strings.ToLower(strings.TrimSpace(v)) {
	case "", "tcp", "raw":
		return "tcp"
	case "ws", "websocket":
		return "ws"
	case "grpc", "gun":
		return "grpc"
	case "xhttp", "splithttp":
		return "xhttp"
	case "httpupgrade":
		return "httpupgrade"
	case "kcp", "mkcp":
		return "kcp"
	case "http":
		return "http"
	case "h2":
		return "h2"
	default:
		return strings.ToLower(strings.TrimSpace(v))
	}
}

func normalizeSecurity(v string) string {
	switch strings.ToLower(strings.TrimSpace(v)) {
	case "", "none", "false", "0":
		return "none"
	case "tls", "xtls", "1", "true", "yes", "on":
		return "tls"
	case "reality":
		return "reality"
	default:
		return strings.ToLower(strings.TrimSpace(v))
	}
}

func normalizeType(v string) string {
	switch t := strings.ToLower(strings.TrimSpace(v)); t {
	case "hy2":
		return "hysteria2"
	case "shadowsocks":
		return "ss"
	default:
		return t
	}
}

func splitUserHost(raw string) (string, string, string) {
	base, _ := splitBaseAndFrag(raw)
	withoutScheme := raw
	if _, after, ok := strings.Cut(base, "://"); ok {
		withoutScheme = after
	}
	at := strings.LastIndex(withoutScheme, "@")
	user, hostRest := "", withoutScheme
	if at >= 0 {
		user = withoutScheme[:at]
		hostRest = withoutScheme[at+1:]
	}
	hostPath := hostRest
	query := ""
	if i := strings.Index(hostRest, "?"); i >= 0 {
		hostPath = hostRest[:i]
		query = hostRest[i+1:]
		if j := strings.Index(query, "/"); j >= 0 {
			query = query[:j]
		}
	}
	if i := strings.Index(hostPath, "/"); i >= 0 {
		hostPath = hostPath[:i]
	}
	return user, hostPath, query
}

func remarkOf(raw string) string {
	_, frag := splitBaseAndFrag(raw)
	if frag == "" {
		return ""
	}
	return urlDecode(frag)
}

func validPort(p int) bool { return p >= 1 && p <= 65535 }

// ParseProxySpec parses one share URI into a canonical proxy description.
func ParseProxySpec(rawURI string) (*ProxySpec, bool) {
	raw := strings.TrimSpace(rawURI)
	scheme := normalizeType(strings.SplitN(raw, "://", 2)[0])
	if !strings.Contains(raw, "://") {
		return nil, false
	}
	switch scheme {
	case "vless":
		return parseVless(raw)
	case "vmess":
		return parseVmess(raw)
	case "trojan":
		return parseTrojan(raw)
	case "ss":
		return parseShadowsocks(raw)
	case "hysteria2":
		return parseHysteria2(raw)
	case "hysteria":
		return parseHysteria1(raw)
	case "tuic":
		return parseTuic(raw)
	case "anytls":
		return parseAnyTLS(raw)
	}
	return nil, false
}

func parseVless(raw string) (*ProxySpec, bool) {
	user, hp, query := splitUserHost(raw)
	host, port := extractHostPort(hp, 443)
	uuid := strings.TrimSpace(urlDecode(user))
	if host == "" || uuid == "" || !validPort(port) {
		return nil, false
	}
	q := parseQuery(query)
	pbk := firstNonEmpty(q["pbk"], q["publickey"], q["public-key"])
	sid := firstNonEmpty(q["sid"], q["shortid"], q["short-id"])
	return &ProxySpec{
		Type: "vless", Host: host, Port: port, UUID: uuid,
		Network:    normalizeNetwork(firstNonEmpty(q["type"], q["net"])),
		Security:   normalizeSecurity(q["security"]),
		Flow:       q["flow"],
		Encryption: firstNonEmpty(q["encryption"], "none"),
		HeaderType: firstNonEmpty(q["headertype"], q["header-type"], "none"),
		SNI:        firstNonEmpty(q["sni"], q["peer"], q["servername"]),
		HostHeader: q["host"], Path: q["path"],
		ServiceName: firstNonEmpty(q["servicename"], q["service-name"]),
		Mode:        q["mode"], Extra: q["extra"], ALPN: q["alpn"],
		Fingerprint:   firstNonEmpty(q["fp"], q["fingerprint"]),
		AllowInsecure: truthy(firstNonEmpty(q["allowinsecure"], q["insecure"], q["allow_insecure"])),
		PublicKey:     pbk, ShortID: sid,
		SpiderX: firstNonEmpty(q["spx"], q["spiderx"]), KCPSeed: q["seed"],
		Remark: remarkOf(raw),
	}, true
}

func parseVmess(raw string) (*ProxySpec, bool) {
	body := raw[strings.Index(raw, "://")+3:]
	main, frag := splitBaseAndFrag(body)
	if strings.Contains(main, "@") {
		user, hp, query := splitUserHost(raw)
		host, port := extractHostPort(hp, 443)
		uuid := strings.TrimSpace(urlDecode(user))
		if host == "" || uuid == "" || !validPort(port) {
			return nil, false
		}
		q := parseQuery(query)
		aid, _ := strconv.Atoi(firstNonEmpty(q["alterid"], q["aid"], "0"))
		secRaw := q["security"]
		if strings.EqualFold(secRaw, "none") || secRaw == "" {
			secRaw = q["tls"]
		}
		return &ProxySpec{
			Type: "vmess", Host: host, Port: port, UUID: uuid,
			AlterID: aid, Cipher: firstNonEmpty(q["encryption"], q["scy"], q["security"], "auto"),
			Network:    normalizeNetwork(firstNonEmpty(q["type"], q["net"])),
			Security:   normalizeSecurity(secRaw),
			HeaderType: firstNonEmpty(q["headertype"], "none"),
			SNI:        firstNonEmpty(q["sni"], q["peer"], q["servername"]),
			HostHeader: q["host"], Path: q["path"],
			ServiceName: firstNonEmpty(q["servicename"], q["service-name"]),
			Mode:        q["mode"], ALPN: q["alpn"],
			Fingerprint:   firstNonEmpty(q["fp"], q["fingerprint"]),
			AllowInsecure: truthy(firstNonEmpty(q["allowinsecure"], q["insecure"])),
			PublicKey:     firstNonEmpty(q["pbk"], q["publickey"]),
			ShortID:       firstNonEmpty(q["sid"], q["shortid"]),
			SpiderX:       firstNonEmpty(q["spx"], q["spiderx"]), KCPSeed: q["seed"],
			Remark: urlDecode(frag),
		}, true
	}
	decoded, ok := decodeBase64(main)
	if !ok {
		return nil, false
	}
	obj := map[string]any{}
	if err := json.Unmarshal([]byte(decoded), &obj); err != nil {
		return nil, false
	}
	host := strings.TrimSpace(jstr(obj, "add"))
	port, _ := strconv.Atoi(jstr(obj, "port"))
	if port == 0 {
		port = 443
	}
	id := strings.TrimSpace(jstr(obj, "id"))
	if host == "" || id == "" || !validPort(port) {
		return nil, false
	}
	net := normalizeNetwork(firstNonEmpty(jstr(obj, "net"), "tcp"))
	tlsField := strings.ToLower(jstr(obj, "tls"))
	security := "none"
	if strings.EqualFold(jstr(obj, "security"), "reality") || jstr(obj, "pbk") != "" {
		security = "reality"
	} else if tlsField == "tls" || tlsField == "1" || tlsField == "true" {
		security = "tls"
	}
	path := jstr(obj, "path")
	service := jstr(obj, "serviceName")
	if service == "" && net == "grpc" {
		service = path
	}
	aid, _ := strconv.Atoi(jstr(obj, "aid"))
	remark := jstr(obj, "ps")
	if remark == "" {
		remark = urlDecode(frag)
	}
	return &ProxySpec{
		Type: "vmess", Host: host, Port: port, UUID: id, AlterID: aid,
		Cipher: firstNonEmpty(jstr(obj, "scy"), "auto"), Network: net, Security: security,
		HeaderType: firstNonEmpty(jstr(obj, "type"), "none"),
		SNI:        jstr(obj, "sni"), HostHeader: jstr(obj, "host"), Path: path,
		ServiceName: service, Mode: jstr(obj, "mode"), ALPN: jstr(obj, "alpn"),
		Fingerprint:   jstr(obj, "fp"),
		AllowInsecure: truthy(firstNonEmpty(jstr(obj, "allowInsecure"), jstr(obj, "skip-cert-verify"))),
		PublicKey:     jstr(obj, "pbk"), ShortID: jstr(obj, "sid"), SpiderX: jstr(obj, "spx"),
		KCPSeed: jstr(obj, "seed"), Remark: remark,
	}, true
}

func parseTrojan(raw string) (*ProxySpec, bool) {
	user, hp, query := splitUserHost(raw)
	host, port := extractHostPort(hp, 443)
	password := strings.TrimSpace(urlDecode(user))
	if host == "" || password == "" || !validPort(port) {
		return nil, false
	}
	q := parseQuery(query)
	sec := q["security"]
	if sec == "" {
		sec = "tls"
	}
	return &ProxySpec{
		Type: "trojan", Host: host, Port: port, Password: password,
		Network:    normalizeNetwork(firstNonEmpty(q["type"], q["net"])),
		Security:   normalizeSecurity(sec),
		HeaderType: firstNonEmpty(q["headertype"], q["header-type"], "none"),
		SNI:        firstNonEmpty(q["sni"], q["peer"], q["servername"]),
		HostHeader: q["host"], Path: q["path"],
		ServiceName: firstNonEmpty(q["servicename"], q["service-name"]),
		Mode:        q["mode"], ALPN: q["alpn"],
		Fingerprint:   firstNonEmpty(q["fp"], q["fingerprint"]),
		AllowInsecure: truthy(firstNonEmpty(q["allowinsecure"], q["insecure"])),
		PublicKey:     firstNonEmpty(q["pbk"], q["publickey"]),
		ShortID:       firstNonEmpty(q["sid"], q["shortid"]),
		SpiderX:       firstNonEmpty(q["spx"], q["spiderx"]), Remark: remarkOf(raw),
	}, true
}

func parseShadowsocks(raw string) (*ProxySpec, bool) {
	base, _ := splitBaseAndFrag(raw)
	body := base[strings.Index(base, "://")+3:]
	queryPart := ""
	if i := strings.Index(body, "?"); i >= 0 {
		queryPart = body[i+1:]
		if j := strings.Index(queryPart, "/"); j >= 0 {
			queryPart = queryPart[:j]
		}
	}
	if parseQuery(queryPart)["plugin"] != "" {
		return nil, false
	}
	var host, method, password string
	var port int
	if strings.Contains(body, "@") {
		at := strings.LastIndex(body, "@")
		userInfo := body[:at]
		if i := strings.Index(userInfo, "?"); i >= 0 {
			userInfo = userInfo[:i]
		}
		hp := body[at+1:]
		if i := strings.Index(hp, "?"); i >= 0 {
			hp = hp[:i]
		}
		if i := strings.Index(hp, "/"); i >= 0 {
			hp = hp[:i]
		}
		host, port = extractHostPort(hp, 8388)
		creds, ok := decodeBase64(userInfo)
		if !ok {
			creds = urlDecode(userInfo)
		}
		m, p, ok := strings.Cut(creds, ":")
		if !ok {
			return nil, false
		}
		method, password = m, p
	} else {
		rawBody := body
		if i := strings.Index(rawBody, "?"); i >= 0 {
			rawBody = rawBody[:i]
		}
		decoded, ok := decodeBase64(rawBody)
		if !ok || !strings.Contains(decoded, "@") {
			return nil, false
		}
		at := strings.LastIndex(decoded, "@")
		userInfo := decoded[:at]
		hp := decoded[at+1:]
		if i := strings.Index(hp, "/"); i >= 0 {
			hp = hp[:i]
		}
		host, port = extractHostPort(hp, 8388)
		m, p, ok := strings.Cut(userInfo, ":")
		if !ok {
			return nil, false
		}
		method, password = m, p
	}
	if host == "" || strings.TrimSpace(method) == "" || !validPort(port) {
		return nil, false
	}
	return &ProxySpec{Type: "ss", Host: host, Port: port, Method: strings.TrimSpace(method), Password: password, Remark: remarkOf(raw)}, true
}

func parseHysteria2(raw string) (*ProxySpec, bool) {
	user, hp, query := splitUserHost(raw)
	host, port := extractHostPort(hp, 443)
	password := strings.TrimSpace(urlDecode(user))
	if host == "" || !validPort(port) {
		return nil, false
	}
	q := parseQuery(query)
	obfs := strings.TrimSpace(q["obfs"])
	if obfs != "" && obfs != "salamander" {
		return nil, false
	}
	return &ProxySpec{
		Type: "hysteria2", Host: host, Port: port, Password: password, Security: "tls",
		SNI: firstNonEmpty(q["sni"], q["peer"]), Obfs: obfs,
		ObfsPassword: firstNonEmpty(q["obfs-password"], q["obfspassword"], q["obfs_password"]),
		ALPN:         q["alpn"], Fingerprint: firstNonEmpty(q["fp"], q["pinsha256"]),
		AllowInsecure: truthy(firstNonEmpty(q["insecure"], q["allowinsecure"])),
		Up:            firstNonEmpty(q["up"], q["upmbps"]), Down: firstNonEmpty(q["down"], q["downmbps"]),
		Remark: remarkOf(raw),
	}, true
}

func parseHysteria1(raw string) (*ProxySpec, bool) {
	user, hp, query := splitUserHost(raw)
	host, port := extractHostPort(hp, 443)
	if host == "" || !validPort(port) {
		return nil, false
	}
	q := parseQuery(query)
	auth := firstNonEmpty(q["auth"], q["auth-str"], strings.TrimSpace(urlDecode(user)))
	rawObfs := strings.TrimSpace(q["obfs"])
	rawObfsParam := firstNonEmpty(q["obfsparam"], q["obfs-password"], q["obfs_param"])
	obfsType, obfsPass := "", ""
	if rawObfsParam != "" {
		obfsType = rawObfs
		if obfsType == "" {
			obfsType = "xplus"
		}
		obfsPass = rawObfsParam
	} else if rawObfs != "" && !strings.EqualFold(rawObfs, "none") {
		if strings.EqualFold(rawObfs, "xplus") {
			obfsType = "xplus"
		} else {
			obfsType, obfsPass = "xplus", rawObfs
		}
	}
	return &ProxySpec{
		Type: "hysteria", Host: host, Port: port, AuthStr: auth,
		Protocol: firstNonEmpty(q["protocol"], "udp"), SNI: firstNonEmpty(q["peer"], q["sni"]),
		Up: firstNonEmpty(q["upmbps"], q["up"]), Down: firstNonEmpty(q["downmbps"], q["down"]),
		Obfs: obfsType, ObfsPassword: obfsPass, ALPN: q["alpn"],
		AllowInsecure: truthy(firstNonEmpty(q["insecure"], q["allowinsecure"])),
		Remark:        remarkOf(raw),
	}, true
}

func parseTuic(raw string) (*ProxySpec, bool) {
	user, hp, query := splitUserHost(raw)
	host, port := extractHostPort(hp, 443)
	if host == "" || !validPort(port) {
		return nil, false
	}
	decodedUser := urlDecode(user)
	uuid, password, token := "", "", ""
	if strings.Contains(decodedUser, ":") {
		uuid, password, _ = strings.Cut(decodedUser, ":")
	} else if uuidRe.MatchString(strings.TrimSpace(decodedUser)) {
		uuid = strings.TrimSpace(decodedUser)
	} else {
		token = strings.TrimSpace(decodedUser)
	}
	if uuid == "" && token == "" {
		return nil, false
	}
	q := parseQuery(query)
	return &ProxySpec{
		Type: "tuic", Host: host, Port: port, UUID: uuid, Password: password, Token: token,
		Security: "tls", SNI: firstNonEmpty(q["sni"], q["peer"]), ALPN: q["alpn"],
		AllowInsecure: truthy(firstNonEmpty(q["allow_insecure"], q["allowinsecure"], q["insecure"])),
		Fingerprint:   firstNonEmpty(q["fp"], q["fingerprint"]),
		Mode:          firstNonEmpty(q["udp_relay_mode"], q["udp-relay-mode"]),
		Protocol:      firstNonEmpty(q["congestion_control"], q["congestion-controller"]),
		HeaderType:    firstNonEmpty(q["disable_sni"], q["disable-sni"]),
		Remark:        remarkOf(raw),
	}, true
}

func parseAnyTLS(raw string) (*ProxySpec, bool) {
	user, hp, query := splitUserHost(raw)
	host, port := extractHostPort(hp, 443)
	password := strings.TrimSpace(urlDecode(user))
	if host == "" || password == "" || !validPort(port) {
		return nil, false
	}
	q := parseQuery(query)
	return &ProxySpec{
		Type: "anytls", Host: host, Port: port, Password: password, Security: "tls",
		SNI: firstNonEmpty(q["sni"], q["peer"]), ALPN: q["alpn"],
		Fingerprint:   firstNonEmpty(q["fp"], q["fingerprint"]),
		AllowInsecure: truthy(firstNonEmpty(q["insecure"], q["allowinsecure"])),
		Remark:        remarkOf(raw),
	}, true
}

// EncodeProxySpec returns the canonical share URI for a proxy spec.
func EncodeProxySpec(s *ProxySpec, remark string) string {
	if s == nil {
		return ""
	}
	frag := ""
	if remark != "" {
		frag = "#" + urlEncode(remark)
	}
	hostPart := s.Host
	if strings.Contains(hostPart, ":") && !strings.HasPrefix(hostPart, "[") {
		hostPart = "[" + hostPart + "]"
	}
	switch s.Type {
	case "vless":
		var q [][2]string
		q = append(q, [2]string{"type", s.Network})
		if s.Security != "none" && s.Security != "" {
			q = append(q, [2]string{"security", s.Security})
		}
		enc := s.Encryption
		if enc == "" {
			enc = "none"
		}
		q = append(q, [2]string{"encryption", enc})
		if s.Flow != "" {
			q = append(q, [2]string{"flow", s.Flow})
		}
		if s.SNI != "" {
			q = append(q, [2]string{"sni", s.SNI})
		}
		if s.HostHeader != "" {
			q = append(q, [2]string{"host", s.HostHeader})
		}
		if s.Path != "" {
			q = append(q, [2]string{"path", s.Path})
		}
		if s.ServiceName != "" {
			q = append(q, [2]string{"serviceName", s.ServiceName})
		}
		if s.Mode != "" {
			q = append(q, [2]string{"mode", s.Mode})
		}
		if s.Extra != "" {
			q = append(q, [2]string{"extra", s.Extra})
		}
		if s.HeaderType != "" && s.HeaderType != "none" {
			q = append(q, [2]string{"headerType", s.HeaderType})
		}
		if s.ALPN != "" {
			q = append(q, [2]string{"alpn", s.ALPN})
		}
		if s.Fingerprint != "" {
			q = append(q, [2]string{"fp", s.Fingerprint})
		}
		if s.AllowInsecure {
			q = append(q, [2]string{"allowInsecure", "1"})
		}
		if s.PublicKey != "" {
			q = append(q, [2]string{"pbk", s.PublicKey})
		}
		if s.ShortID != "" {
			q = append(q, [2]string{"sid", s.ShortID})
		}
		if s.SpiderX != "" {
			q = append(q, [2]string{"spx", s.SpiderX})
		}
		if s.KCPSeed != "" {
			q = append(q, [2]string{"seed", s.KCPSeed})
		}
		query := buildQuery(q)
		if query != "" {
			query = "?" + query
		}
		return "vless://" + urlEncode(s.UUID) + "@" + hostPart + ":" + strconv.Itoa(s.Port) + query + frag
	case "vmess":
		net := s.Network
		if net == "" {
			net = "tcp"
		}
		ht := s.HeaderType
		if ht == "" {
			ht = "none"
		}
		path := s.Path
		if net == "grpc" && s.ServiceName != "" {
			path = s.ServiceName
		}
		cipher := s.Cipher
		if cipher == "" {
			cipher = "auto"
		}
		tlsVal := ""
		if s.Security == "tls" || s.Security == "reality" {
			tlsVal = "tls"
		}
		secVal := ""
		if s.Security == "reality" {
			secVal = "reality"
		}
		obj := vmessJSON{
			V: "2", PS: remark, Add: s.Host, Port: strconv.Itoa(s.Port), ID: s.UUID,
			Aid: strconv.Itoa(s.AlterID), Scy: cipher, Net: net, Type: ht,
			Host: s.HostHeader, Path: path, TLS: tlsVal, Sni: s.SNI,
			Alpn: s.ALPN, Fp: s.Fingerprint, Security: secVal,
			Pbk: s.PublicKey, Sid: s.ShortID, Spx: s.SpiderX, Mode: s.Mode,
			AllowInsecure: boolStr(s.AllowInsecure), Seed: s.KCPSeed,
		}
		b, _ := json.Marshal(obj)
		return "vmess://" + encodeBase64(string(b))
	case "trojan":
		var q [][2]string
		if s.Network != "" && s.Network != "tcp" {
			q = append(q, [2]string{"type", s.Network})
		}
		if s.Security != "none" && s.Security != "" {
			q = append(q, [2]string{"security", s.Security})
		}
		if s.SNI != "" {
			q = append(q, [2]string{"sni", s.SNI})
		}
		if s.HostHeader != "" {
			q = append(q, [2]string{"host", s.HostHeader})
		}
		if s.Path != "" {
			q = append(q, [2]string{"path", s.Path})
		}
		if s.ServiceName != "" {
			q = append(q, [2]string{"serviceName", s.ServiceName})
		}
		if s.Mode != "" {
			q = append(q, [2]string{"mode", s.Mode})
		}
		if s.HeaderType != "" && s.HeaderType != "none" {
			q = append(q, [2]string{"headerType", s.HeaderType})
		}
		if s.ALPN != "" {
			q = append(q, [2]string{"alpn", s.ALPN})
		}
		if s.Fingerprint != "" {
			q = append(q, [2]string{"fp", s.Fingerprint})
		}
		if s.AllowInsecure {
			q = append(q, [2]string{"allowInsecure", "1"})
		}
		if s.PublicKey != "" {
			q = append(q, [2]string{"pbk", s.PublicKey})
		}
		if s.ShortID != "" {
			q = append(q, [2]string{"sid", s.ShortID})
		}
		if s.SpiderX != "" {
			q = append(q, [2]string{"spx", s.SpiderX})
		}
		query := buildQuery(q)
		if query != "" {
			query = "?" + query
		}
		return "trojan://" + urlEncode(s.Password) + "@" + hostPart + ":" + strconv.Itoa(s.Port) + query + frag
	case "ss":
		return "ss://" + encodeBase64URL(s.Method+":"+s.Password) + "@" + hostPart + ":" + strconv.Itoa(s.Port) + frag
	case "hysteria2":
		var q [][2]string
		if s.SNI != "" {
			q = append(q, [2]string{"sni", s.SNI})
		}
		if s.AllowInsecure {
			q = append(q, [2]string{"insecure", "1"})
		}
		if s.Obfs != "" {
			q = append(q, [2]string{"obfs", s.Obfs})
		}
		if s.ObfsPassword != "" {
			q = append(q, [2]string{"obfs-password", s.ObfsPassword})
		}
		if s.ALPN != "" {
			q = append(q, [2]string{"alpn", s.ALPN})
		}
		if s.Fingerprint != "" {
			q = append(q, [2]string{"fp", s.Fingerprint})
		}
		if s.Up != "" {
			q = append(q, [2]string{"up", s.Up})
		}
		if s.Down != "" {
			q = append(q, [2]string{"down", s.Down})
		}
		query := buildQuery(q)
		if query != "" {
			query = "?" + query
		}
		return "hysteria2://" + urlEncode(s.Password) + "@" + hostPart + ":" + strconv.Itoa(s.Port) + query + frag
	case "hysteria":
		proto := s.Protocol
		if proto == "" {
			proto = "udp"
		}
		var q [][2]string
		q = append(q, [2]string{"protocol", proto})
		if s.AuthStr != "" {
			q = append(q, [2]string{"auth", s.AuthStr})
		}
		if s.SNI != "" {
			q = append(q, [2]string{"peer", s.SNI})
		}
		if s.Up != "" {
			q = append(q, [2]string{"upmbps", s.Up})
		}
		if s.Down != "" {
			q = append(q, [2]string{"downmbps", s.Down})
		}
		if s.Obfs != "" {
			q = append(q, [2]string{"obfs", s.Obfs})
		}
		if s.ObfsPassword != "" {
			q = append(q, [2]string{"obfsParam", s.ObfsPassword})
		}
		if s.ALPN != "" {
			q = append(q, [2]string{"alpn", s.ALPN})
		}
		if s.AllowInsecure {
			q = append(q, [2]string{"insecure", "1"})
		}
		query := buildQuery(q)
		if query != "" {
			query = "?" + query
		}
		return "hysteria://" + hostPart + ":" + strconv.Itoa(s.Port) + query + frag
	case "tuic":
		user := urlEncode(s.Token)
		if s.UUID != "" {
			user = urlEncode(s.UUID) + ":" + urlEncode(s.Password)
		}
		var q [][2]string
		if s.SNI != "" {
			q = append(q, [2]string{"sni", s.SNI})
		}
		if s.AllowInsecure {
			q = append(q, [2]string{"allow_insecure", "1"})
		}
		if s.ALPN != "" {
			q = append(q, [2]string{"alpn", s.ALPN})
		}
		if s.Mode != "" {
			q = append(q, [2]string{"udp_relay_mode", s.Mode})
		}
		if s.Protocol != "" {
			q = append(q, [2]string{"congestion_control", s.Protocol})
		}
		if s.Fingerprint != "" {
			q = append(q, [2]string{"fp", s.Fingerprint})
		}
		if s.HeaderType != "" {
			q = append(q, [2]string{"disable_sni", s.HeaderType})
		}
		query := buildQuery(q)
		if query != "" {
			query = "?" + query
		}
		return "tuic://" + user + "@" + hostPart + ":" + strconv.Itoa(s.Port) + query + frag
	case "anytls":
		var q [][2]string
		if s.SNI != "" {
			q = append(q, [2]string{"sni", s.SNI})
		}
		if s.AllowInsecure {
			q = append(q, [2]string{"insecure", "1"})
		}
		if s.ALPN != "" {
			q = append(q, [2]string{"alpn", s.ALPN})
		}
		if s.Fingerprint != "" {
			q = append(q, [2]string{"fp", s.Fingerprint})
		}
		query := buildQuery(q)
		if query != "" {
			query = "?" + query
		}
		return "anytls://" + urlEncode(s.Password) + "@" + hostPart + ":" + strconv.Itoa(s.Port) + query + frag
	}
	return ""
}

func boolStr(b bool) string {
	if b {
		return "1"
	}
	return ""
}

type vmessJSON struct {
	V             string `json:"v"`
	PS            string `json:"ps"`
	Add           string `json:"add"`
	Port          string `json:"port"`
	ID            string `json:"id"`
	Aid           string `json:"aid"`
	Scy           string `json:"scy"`
	Net           string `json:"net"`
	Type          string `json:"type"`
	Host          string `json:"host"`
	Path          string `json:"path"`
	TLS           string `json:"tls"`
	Sni           string `json:"sni"`
	Alpn          string `json:"alpn,omitempty"`
	Fp            string `json:"fp,omitempty"`
	Security      string `json:"security,omitempty"`
	Pbk           string `json:"pbk,omitempty"`
	Sid           string `json:"sid,omitempty"`
	Spx           string `json:"spx,omitempty"`
	Mode          string `json:"mode,omitempty"`
	AllowInsecure string `json:"allowInsecure,omitempty"`
	Seed          string `json:"seed,omitempty"`
}

func DedupKey(raw string) string {
	if spec, ok := ParseProxySpec(raw); ok {
		if norm := EncodeProxySpec(spec, ""); norm != "" {
			return norm
		}
	}
	base, _ := splitBaseAndFrag(raw)
	return strings.TrimSpace(base)
}

var xrayNetworks = map[string]bool{"tcp": true, "ws": true, "grpc": true, "xhttp": true, "httpupgrade": true, "kcp": true}

// IsXraySupported reports whether the pinned Xray build can serve this node.
func IsXraySupported(s *ProxySpec) bool {
	if s == nil {
		return false
	}
	network := strings.ToLower(strings.TrimSpace(s.Network))
	if network == "" {
		network = "tcp"
	}
	realityOK := s.Security != "reality" || (len(strings.TrimSpace(s.PublicKey)) >= 40 && len(strings.TrimSpace(s.PublicKey)) <= 50)
	if !realityOK {
		return false
	}
	switch s.Type {
	case "vless", "vmess":
		return s.UUID != "" && xrayNetworks[network]
	case "trojan":
		return s.Password != "" && xrayNetworks[network]
	case "ss":
		return s.Method != ""
	case "hysteria2":
		return strings.TrimSpace(s.Obfs) == ""
	}
	return false
}

func firstNonEmpty(vals ...string) string {
	for _, v := range vals {
		if strings.TrimSpace(v) != "" {
			return v
		}
	}
	return ""
}

// jstr extracts a string value from a decoded JSON object.
func jstr(m map[string]any, key string) string {
	v, ok := m[key]
	if !ok || v == nil {
		return ""
	}
	switch t := v.(type) {
	case string:
		return t
	case float64:
		if t == float64(int64(t)) {
			return strconv.FormatInt(int64(t), 10)
		}
		return strconv.FormatFloat(t, 'f', -1, 64)
	case bool:
		if t {
			return "true"
		}
		return "false"
	case json.Number:
		return t.String()
	}
	return ""
}

// jmap returns a nested object as map[string]any.
func jmap(m map[string]any, key string) map[string]any {
	if m == nil {
		return nil
	}
	if v, ok := m[key].(map[string]any); ok {
		return v
	}
	return nil
}

// jarr returns a nested array as []any.
func jarr(m map[string]any, key string) []any {
	if m == nil {
		return nil
	}
	if v, ok := m[key].([]any); ok {
		return v
	}
	return nil
}

func jbool(m map[string]any, key string) bool {
	if m == nil {
		return false
	}
	switch t := m[key].(type) {
	case bool:
		return t
	case string:
		return truthy(t)
	case float64:
		return t != 0
	}
	return false
}

func jsonEqual(a, b []byte) bool { return bytes.Equal(a, b) }
