package main

import (
	"strconv"
	"strings"
)

type yamlLine struct {
	indent int
	text   string
}

func stripYAMLComment(line string) string {
	var single, double bool
	for i := 0; i < len(line); i++ {
		ch := line[i]
		if ch == '\'' && !double {
			single = !single
		} else if ch == '"' && !single && (i == 0 || line[i-1] != '\\') {
			double = !double
		} else if ch == '#' && !single && !double {
			if i == 0 || line[i-1] == ' ' || line[i-1] == '\t' {
				return line[:i]
			}
		}
	}
	return line
}

func yamlLeading(s string) int {
	for i := 0; i < len(s); i++ {
		if s[i] != ' ' && s[i] != '\t' {
			return i
		}
	}
	return len(s)
}

// extractYAMLProxies converts the proxies list of a Mihomo/Clash YAML file to share URIs.
func extractYAMLProxies(text string) []string {
	rawLines := strings.Split(text, "\n")
	var section []yamlLine
	inProxies := false
	sectionIndent := -1
	var out []string
	flush := func() {
		if len(section) == 0 {
			return
		}
		p := &yamlParser{lines: section, pos: 0}
		// Find the first sequence item (indentless sequences are allowed).
		i := 0
		for i < len(p.lines) && !strings.HasPrefix(strings.TrimSpace(p.lines[i].text), "-") {
			i++
		}
		if i < len(p.lines) {
			p.pos = i
			baseIndent := p.lines[i].indent
			for p.pos < len(p.lines) {
				ln := p.lines[p.pos]
				if ln.indent != baseIndent || !strings.HasPrefix(strings.TrimSpace(ln.text), "-") {
					p.pos++
					continue
				}
				content := strings.TrimSpace(strings.TrimPrefix(strings.TrimSpace(ln.text), "-"))
				if content == "" {
					p.pos++
					if p.pos < len(p.lines) && p.lines[p.pos].indent > baseIndent {
						v := p.parseBlock(p.lines[p.pos].indent)
						if m, ok := v.(map[string]any); ok {
							if uri := yamlMapToURI(m); uri != "" {
								out = append(out, uri)
							}
						}
					}
					continue
				}
				if strings.HasPrefix(content, "{") {
					if v, ok := parseFlow(content).(map[string]any); ok {
						if uri := yamlMapToURI(v); uri != "" {
							out = append(out, uri)
						}
					}
					p.pos++
					continue
				}
				// Build a virtual map from the first key and subsequent indented lines.
				item := map[string]any{}
				if k, v, ok := splitYAMLKeyValue(content); ok {
					item[k] = parseYAMLScalarOrFlow(v)
				}
				p.pos++
				for p.pos < len(p.lines) && p.lines[p.pos].indent > baseIndent {
					ln2 := p.lines[p.pos]
					if k, v, ok := splitYAMLKeyValue(strings.TrimSpace(ln2.text)); ok {
						if v == "" {
							p.pos++
							if p.pos < len(p.lines) && p.lines[p.pos].indent > ln2.indent {
								item[k] = p.parseBlock(p.lines[p.pos].indent)
							} else {
								item[k] = nil
							}
						} else {
							item[k] = parseYAMLScalarOrFlow(v)
							p.pos++
						}
					} else {
						p.pos++
					}
				}
				if uri := yamlMapToURI(item); uri != "" {
					out = append(out, uri)
				}
			}
		}
		section = nil
	}
	for _, raw := range rawLines {
		clean := strings.TrimRight(stripYAMLComment(raw), " \t\r")
		trimmed := strings.TrimSpace(clean)
		leading := yamlLeading(clean)
		if !inProxies {
			if trimmed == "proxies:" || strings.HasPrefix(trimmed, "proxies: #") {
				inProxies = true
				sectionIndent = leading
			}
			continue
		}
		if trimmed == "" {
			continue
		}
		if leading <= sectionIndent && !strings.HasPrefix(trimmed, "-") {
			flush()
			inProxies = false
			continue
		}
		section = append(section, yamlLine{indent: leading, text: trimmed})
	}
	flush()
	return out
}

type yamlParser struct {
	lines []yamlLine
	pos   int
}

func (p *yamlParser) parseBlock(indent int) any {
	if p.pos >= len(p.lines) {
		return nil
	}
	if strings.HasPrefix(strings.TrimSpace(p.lines[p.pos].text), "-") {
		return p.parseList(indent)
	}
	return p.parseMap(indent)
}

func (p *yamlParser) parseMap(indent int) map[string]any {
	res := map[string]any{}
	for p.pos < len(p.lines) {
		ln := p.lines[p.pos]
		if ln.indent < indent {
			break
		}
		if ln.indent > indent {
			p.pos++
			continue
		}
		text := strings.TrimSpace(ln.text)
		if strings.HasPrefix(text, "-") {
			break
		}
		k, v, ok := splitYAMLKeyValue(text)
		if !ok {
			p.pos++
			continue
		}
		p.pos++
		if v == "" {
			if p.pos < len(p.lines) && (p.lines[p.pos].indent > indent ||
				(p.lines[p.pos].indent == indent && strings.HasPrefix(strings.TrimSpace(p.lines[p.pos].text), "-"))) {
				res[k] = p.parseBlock(p.lines[p.pos].indent)
			} else {
				res[k] = nil
			}
		} else if strings.HasPrefix(v, "{") || strings.HasPrefix(v, "[") {
			combined := v
			for !flowBalanced(combined) && p.pos < len(p.lines) {
				combined += " " + strings.TrimSpace(p.lines[p.pos].text)
				p.pos++
			}
			res[k] = parseFlow(combined)
		} else {
			res[k] = parseYAMLScalar(v)
		}
	}
	return res
}

func (p *yamlParser) parseList(indent int) []any {
	var res []any
	for p.pos < len(p.lines) {
		ln := p.lines[p.pos]
		if ln.indent < indent {
			break
		}
		if ln.indent > indent {
			p.pos++
			continue
		}
		text := strings.TrimSpace(ln.text)
		if !strings.HasPrefix(text, "-") {
			break
		}
		content := strings.TrimSpace(strings.TrimPrefix(text, "-"))
		p.pos++
		if content == "" {
			if p.pos < len(p.lines) && p.lines[p.pos].indent > indent {
				res = append(res, p.parseBlock(p.lines[p.pos].indent))
			} else {
				res = append(res, nil)
			}
		} else if strings.HasPrefix(content, "{") || strings.HasPrefix(content, "[") {
			res = append(res, parseFlow(content))
		} else if _, _, ok := splitYAMLKeyValue(content); ok {
			item := map[string]any{}
			k, v, _ := splitYAMLKeyValue(content)
			if v == "" {
				if p.pos < len(p.lines) && p.lines[p.pos].indent > indent {
					item[k] = p.parseBlock(p.lines[p.pos].indent)
				} else {
					item[k] = nil
				}
			} else {
				item[k] = parseYAMLScalarOrFlow(v)
			}
			for p.pos < len(p.lines) && p.lines[p.pos].indent > indent {
				ln2 := p.lines[p.pos]
				k2, v2, ok := splitYAMLKeyValue(strings.TrimSpace(ln2.text))
				if !ok {
					p.pos++
					continue
				}
				p.pos++
				if v2 == "" {
					if p.pos < len(p.lines) && p.lines[p.pos].indent > ln2.indent {
						item[k2] = p.parseBlock(p.lines[p.pos].indent)
					} else {
						item[k2] = nil
					}
				} else {
					item[k2] = parseYAMLScalarOrFlow(v2)
				}
			}
			res = append(res, item)
		} else {
			res = append(res, parseYAMLScalar(content))
		}
	}
	return res
}

func splitYAMLKeyValue(s string) (string, string, bool) {
	idx := findTopLevelColon(s)
	if idx <= 0 {
		return "", "", false
	}
	return unquoteYAML(strings.TrimSpace(s[:idx])), strings.TrimSpace(s[idx+1:]), true
}

func findTopLevelColon(s string) int {
	var single, double bool
	depth := 0
	for i := 0; i < len(s); i++ {
		ch := s[i]
		if ch == '\'' && !double {
			single = !single
		} else if ch == '"' && !single && (i == 0 || s[i-1] != '\\') {
			double = !double
		} else if !single && !double {
			switch ch {
			case '{', '[':
				depth++
			case '}', ']':
				depth--
			case ':':
				if depth == 0 {
					return i
				}
			}
		}
	}
	return -1
}

func parseYAMLScalarOrFlow(v string) any {
	v = strings.TrimSpace(v)
	if strings.HasPrefix(v, "{") || strings.HasPrefix(v, "[") {
		return parseFlow(v)
	}
	return parseYAMLScalar(v)
}

func parseYAMLScalar(raw string) any {
	v := strings.TrimSpace(raw)
	if v == "" || v == "null" || v == "~" {
		return nil
	}
	return unquoteYAML(v)
}

func unquoteYAML(raw string) string {
	v := strings.TrimSpace(raw)
	if len(v) >= 2 {
		if v[0] == '"' && v[len(v)-1] == '"' {
			if u, err := strconv.Unquote(v); err == nil {
				return u
			}
			inner := v[1 : len(v)-1]
			return strings.NewReplacer(`\"`, `"`, `\n`, "\n", `\r`, "\r", `\t`, "\t", `\\`, `\`).Replace(inner)
		}
		if v[0] == '\'' && v[len(v)-1] == '\'' {
			return strings.ReplaceAll(v[1:len(v)-1], "''", "'")
		}
	}
	return v
}

func flowBalanced(s string) bool {
	var single, double bool
	depth := 0
	for i := 0; i < len(s); i++ {
		ch := s[i]
		if ch == '\'' && !double {
			single = !single
		} else if ch == '"' && !single && (i == 0 || s[i-1] != '\\') {
			double = !double
		} else if !single && !double {
			switch ch {
			case '{', '[':
				depth++
			case '}', ']':
				depth--
			}
		}
	}
	return depth <= 0 && !single && !double
}

type flowParser struct {
	s   string
	pos int
}

func parseFlow(s string) any {
	p := &flowParser{s: strings.TrimSpace(s)}
	return p.value()
}

func (p *flowParser) skipWS() {
	for p.pos < len(p.s) && (p.s[p.pos] == ' ' || p.s[p.pos] == '\t' || p.s[p.pos] == '\n' || p.s[p.pos] == '\r') {
		p.pos++
	}
}

func (p *flowParser) value() any {
	p.skipWS()
	if p.pos >= len(p.s) {
		return nil
	}
	switch p.s[p.pos] {
	case '{':
		return p.parseMap()
	case '[':
		return p.parseList()
	case '\'', '"':
		return p.parseQuoted()
	default:
		raw := strings.TrimSpace(p.readUntil(",}]"))
		if raw == "" || raw == "null" || raw == "~" {
			return nil
		}
		return raw
	}
}

func (p *flowParser) parseMap() map[string]any {
	res := map[string]any{}
	p.pos++
	for p.pos < len(p.s) {
		p.skipWS()
		if p.pos >= len(p.s) {
			break
		}
		if p.s[p.pos] == '}' {
			p.pos++
			break
		}
		var key string
		if p.s[p.pos] == '\'' || p.s[p.pos] == '"' {
			key = p.parseQuoted()
		} else {
			key = strings.TrimSpace(p.readUntil(":}]"))
		}
		p.skipWS()
		if p.pos < len(p.s) && p.s[p.pos] == ':' {
			p.pos++
		}
		p.skipWS()
		var val any
		if p.pos < len(p.s) && p.s[p.pos] != ',' && p.s[p.pos] != '}' {
			val = p.value()
		}
		res[key] = val
		p.skipWS()
		if p.pos < len(p.s) && p.s[p.pos] == ',' {
			p.pos++
		}
	}
	return res
}

func (p *flowParser) parseList() []any {
	var res []any
	p.pos++
	for p.pos < len(p.s) {
		p.skipWS()
		if p.pos >= len(p.s) {
			break
		}
		if p.s[p.pos] == ']' {
			p.pos++
			break
		}
		res = append(res, p.value())
		p.skipWS()
		if p.pos < len(p.s) && p.s[p.pos] == ',' {
			p.pos++
		}
	}
	return res
}

func (p *flowParser) parseQuoted() string {
	quote := p.s[p.pos]
	p.pos++
	var b strings.Builder
	for p.pos < len(p.s) {
		ch := p.s[p.pos]
		if ch == quote {
			p.pos++
			break
		}
		if quote == '"' && ch == '\\' && p.pos+1 < len(p.s) {
			p.pos++
			switch p.s[p.pos] {
			case 'n':
				b.WriteByte('\n')
			case 'r':
				b.WriteByte('\r')
			case 't':
				b.WriteByte('\t')
			default:
				b.WriteByte(p.s[p.pos])
			}
			p.pos++
			continue
		}
		b.WriteByte(ch)
		p.pos++
	}
	return b.String()
}

func (p *flowParser) readUntil(stops string) string {
	var b strings.Builder
	var single, double bool
	depth := 0
	for p.pos < len(p.s) {
		ch := p.s[p.pos]
		if ch == '\'' && !double {
			single = !single
		} else if ch == '"' && !single && (p.pos == 0 || p.s[p.pos-1] != '\\') {
			double = !double
		}
		if !single && !double {
			if ch == '{' || ch == '[' {
				depth++
			} else if ch == '}' || ch == ']' {
				if depth == 0 && strings.ContainsRune(stops, rune(ch)) {
					break
				}
				depth--
			}
			if depth == 0 && strings.ContainsRune(stops, rune(ch)) && ch != '}' && ch != ']' {
				break
			}
			if depth == 0 && (ch == '}' || ch == ']') && strings.ContainsRune(stops, rune(ch)) {
				break
			}
		}
		b.WriteByte(ch)
		p.pos++
	}
	return b.String()
}

// ---- YAML/Clash map -> ProxySpec -> canonical URI ----

func anyStr(v any) string {
	switch t := v.(type) {
	case nil:
		return ""
	case string:
		return t
	case []any:
		parts := make([]string, 0, len(t))
		for _, x := range t {
			parts = append(parts, anyStr(x))
		}
		return strings.Join(parts, ",")
	case map[string]any:
		return ""
	case float64:
		if t == float64(int64(t)) {
			return strconv.FormatInt(int64(t), 10)
		}
		return strconv.FormatFloat(t, 'f', -1, 64)
	case int:
		return strconv.Itoa(t)
	case bool:
		if t {
			return "true"
		}
		return "false"
	}
	return ""
}

func mstr(m map[string]any, key string) string {
	if m == nil {
		return ""
	}
	return anyStr(m[key])
}

func mfirst(m map[string]any, keys ...string) string {
	for _, k := range keys {
		if v := mstr(m, k); strings.TrimSpace(v) != "" {
			return v
		}
	}
	return ""
}

func mbool(m map[string]any, key string) bool {
	if m == nil {
		return false
	}
	switch t := m[key].(type) {
	case bool:
		return t
	case string:
		return truthy(t)
	}
	return truthy(mstr(m, key))
}

func mmap(m map[string]any, key string) map[string]any {
	if m == nil {
		return nil
	}
	if v, ok := m[key].(map[string]any); ok {
		return v
	}
	return nil
}

func firstScalar(v any) string {
	switch t := v.(type) {
	case []any:
		if len(t) > 0 {
			return anyStr(t[0])
		}
	case map[string]any:
		return ""
	default:
		return anyStr(v)
	}
	return ""
}

func yamlHeaderHost(headers map[string]any) string {
	if headers == nil {
		return ""
	}
	for _, k := range []string{"Host", "host", "HOST"} {
		if v := firstScalar(headers[k]); strings.TrimSpace(v) != "" {
			return v
		}
	}
	return ""
}

func yamlMapToURI(m map[string]any) string {
	return yamlMapToSpec(m).encoded()
}

func (s *ProxySpec) encoded() string {
	if s == nil {
		return ""
	}
	return EncodeProxySpec(s, s.Remark)
}

func yamlMapToSpec(m map[string]any) *ProxySpec {
	typ := strings.ToLower(strings.TrimSpace(mfirst(m, "type")))
	server := strings.TrimSpace(mfirst(m, "server"))
	port, err := strconv.Atoi(strings.TrimSpace(mfirst(m, "port")))
	if server == "" || err != nil || !validPort(port) {
		return nil
	}
	name := mfirst(m, "name")
	networkRaw := strings.ToLower(mfirst(m, "network"))
	if networkRaw == "" {
		networkRaw = "tcp"
	}
	wsOpts := mmap(m, "ws-opts")
	grpcOpts := mmap(m, "grpc-opts")
	h2Opts := mmap(m, "h2-opts")
	httpOpts := mmap(m, "http-opts")
	xhttpOpts := mmap(m, "xhttp-opts")
	realityOpts := mmap(m, "reality-opts")
	mkcpOpts := mmap(m, "mkcp-opts")

	tlsEnabled := mbool(m, "tls")
	hasReality := realityOpts != nil && (mstr(realityOpts, "public-key") != "" || mstr(realityOpts, "publicKey") != "")
	security := "none"
	switch {
	case hasReality:
		security = "reality"
	case tlsEnabled:
		security = "tls"
	case typ == "trojan", typ == "hysteria2", typ == "hy2", typ == "hysteria", typ == "tuic", typ == "anytls":
		security = "tls"
	}
	network := networkRaw
	if networkRaw == "ws" && mbool(wsOpts, "v2ray-http-upgrade") {
		network = "httpupgrade"
	} else if networkRaw == "raw" {
		network = "tcp"
	}
	wsPath := mstr(wsOpts, "path")
	if wsPath == "" && (network == "ws" || network == "httpupgrade") {
		wsPath = "/"
	}
	wsHost := yamlHeaderHost(mmap(wsOpts, "headers"))
	if wsHost == "" {
		wsHost = mstr(wsOpts, "host")
	}
	grpcService := mfirst(grpcOpts, "grpc-service-name", "service-name")
	grpcAuthority := mstr(grpcOpts, "authority")
	if grpcAuthority == "" {
		grpcAuthority = yamlHeaderHost(mmap(grpcOpts, "headers"))
	}
	sni := mfirst(m, "servername", "sni")
	if sni == "" {
		sni = mstr(realityOpts, "server-name")
	}
	fingerprint := mfirst(m, "client-fingerprint", "fingerprint")
	alpn := mfirst(m, "alpn")
	skipCert := mbool(m, "skip-cert-verify")
	xhttpPath := mstr(xhttpOpts, "path")
	if xhttpPath == "" {
		xhttpPath = "/"
	}
	xhttpHost := mstr(xhttpOpts, "host")
	if xhttpHost == "" {
		xhttpHost = yamlHeaderHost(mmap(xhttpOpts, "headers"))
	}
	xhttpMode := mstr(xhttpOpts, "mode")
	h2Host := ""
	if h2Opts != nil {
		h2Host = firstScalar(h2Opts["host"])
		if h2Host == "" {
			h2Host = yamlHeaderHost(mmap(h2Opts, "headers"))
		}
	}
	h2Path := ""
	if h2Opts != nil {
		h2Path = mstr(h2Opts, "path")
		if h2Path == "" {
			h2Path = "/"
		}
	}
	httpPath, httpHost := "", ""
	if httpOpts != nil {
		p := httpOpts["path"]
		switch t := p.(type) {
		case []any:
			httpPath = firstScalar(t)
		default:
			httpPath = anyStr(t)
		}
		if httpPath == "" {
			httpPath = "/"
		}
		headers := mmap(httpOpts, "headers")
		hostVal := headers["Host"]
		if hostVal == nil {
			hostVal = headers["host"]
		}
		httpHost = firstScalar(hostVal)
	}
	publicKey := mfirst(realityOpts, "public-key", "publicKey")
	shortID := mfirst(realityOpts, "short-id", "shortId")
	hostFor := func(net string) string {
		switch net {
		case "ws", "httpupgrade":
			return wsHost
		case "grpc":
			return grpcAuthority
		case "xhttp":
			return xhttpHost
		case "h2":
			return h2Host
		case "http":
			return httpHost
		}
		return ""
	}
	pathFor := func(net string) string {
		switch net {
		case "ws", "httpupgrade":
			return wsPath
		case "xhttp":
			return xhttpPath
		case "h2":
			return h2Path
		case "http":
			return httpPath
		}
		return ""
	}
	switch typ {
	case "vless":
		uuid := mfirst(m, "uuid")
		if uuid == "" {
			return nil
		}
		return &ProxySpec{
			Type: "vless", Host: server, Port: port, UUID: uuid, Network: network, Security: security,
			Flow: mstr(m, "flow"), Encryption: firstNonEmpty(mstr(m, "encryption"), "none"),
			SNI: sni, HostHeader: hostFor(network), Path: pathFor(network),
			ServiceName: func() string {
				if network == "grpc" {
					return grpcService
				}
				return ""
			}(),
			Mode: func() string {
				if network == "xhttp" {
					return xhttpMode
				}
				return ""
			}(),
			ALPN: alpn, Fingerprint: fingerprint, AllowInsecure: skipCert,
			PublicKey: publicKey, ShortID: shortID, Remark: name,
		}
	case "vmess":
		uuid := mfirst(m, "uuid")
		if uuid == "" {
			return nil
		}
		aid, _ := strconv.Atoi(mfirst(m, "alterId", "alter-id"))
		ht := mstr(mkcpOpts, "header")
		p := pathFor(network)
		if network == "grpc" {
			p = grpcService
		}
		return &ProxySpec{
			Type: "vmess", Host: server, Port: port, UUID: uuid, AlterID: aid,
			Cipher: firstNonEmpty(mstr(m, "cipher"), "auto"), Network: network, Security: security,
			HeaderType: ht, SNI: sni, HostHeader: hostFor(network), Path: p,
			ServiceName: func() string {
				if network == "grpc" {
					return grpcService
				}
				return ""
			}(),
			Mode: ht, ALPN: alpn, Fingerprint: fingerprint, AllowInsecure: skipCert,
			PublicKey: publicKey, ShortID: shortID, KCPSeed: mstr(mkcpOpts, "seed"), Remark: name,
		}
	case "trojan":
		password := mfirst(m, "password")
		if password == "" {
			return nil
		}
		p := pathFor(network)
		if network == "grpc" {
			p = grpcService
		}
		return &ProxySpec{
			Type: "trojan", Host: server, Port: port, Password: password, Network: network,
			Security: security, SNI: sni, HostHeader: hostFor(network), Path: p,
			ServiceName: func() string {
				if network == "grpc" {
					return grpcService
				}
				return ""
			}(),
			ALPN: alpn, Fingerprint: fingerprint, AllowInsecure: skipCert,
			PublicKey: publicKey, ShortID: shortID, Remark: name,
		}
	case "ss":
		cipher := mfirst(m, "cipher")
		if cipher == "" {
			return nil
		}
		return &ProxySpec{Type: "ss", Host: server, Port: port, Method: cipher, Password: mfirst(m, "password"), Remark: name}
	case "hysteria2", "hy2":
		return &ProxySpec{
			Type: "hysteria2", Host: server, Port: port, Password: mfirst(m, "password", "auth"),
			Security: "tls", SNI: sni, Obfs: mstr(m, "obfs"), ObfsPassword: mstr(m, "obfs-password"),
			ALPN: alpn, AllowInsecure: skipCert, Up: mstr(m, "up"), Down: mstr(m, "down"), Remark: name,
		}
	case "hysteria":
		auth := mstr(m, "auth-str")
		if auth == "" {
			authRaw := mstr(m, "auth")
			if authRaw != "" {
				if dec, ok := decodeBase64(authRaw); ok {
					auth = dec
				} else {
					auth = authRaw
				}
			}
		}
		obfsValue := mstr(m, "obfs")
		obfsType := ""
		if obfsValue != "" {
			obfsType = "xplus"
		}
		return &ProxySpec{
			Type: "hysteria", Host: server, Port: port, AuthStr: auth,
			Protocol: firstNonEmpty(mfirst(m, "protocol", "obfs-protocol"), "udp"),
			SNI:      sni, Up: mstr(m, "up"), Down: mstr(m, "down"),
			Obfs: obfsType, ObfsPassword: obfsValue, ALPN: alpn, AllowInsecure: skipCert, Remark: name,
		}
	case "tuic":
		uuid := mfirst(m, "uuid")
		token := mfirst(m, "token")
		if uuid == "" && token == "" {
			return nil
		}
		disableSNI := ""
		if mbool(m, "disable-sni") {
			disableSNI = "true"
		}
		return &ProxySpec{
			Type: "tuic", Host: server, Port: port, UUID: uuid, Password: mfirst(m, "password"), Token: token,
			Security: "tls", SNI: sni, ALPN: alpn, AllowInsecure: skipCert,
			Mode: mfirst(m, "udp-relay-mode"), Protocol: mfirst(m, "congestion-controller"),
			HeaderType: disableSNI, Remark: name,
		}
	case "anytls":
		password := mfirst(m, "password")
		if password == "" {
			return nil
		}
		return &ProxySpec{
			Type: "anytls", Host: server, Port: port, Password: password, Security: "tls",
			SNI: sni, ALPN: alpn, Fingerprint: fingerprint, AllowInsecure: skipCert, Remark: name,
		}
	}
	return nil
}
