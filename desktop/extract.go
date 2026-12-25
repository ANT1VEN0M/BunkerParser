package main

import (
	"encoding/json"
	"io"
	"strconv"
	"strings"
)

type NodeItem struct {
	Seq     int    `json:"seq"`
	LineNo  int    `json:"lineNo"`
	URI     string `json:"uri"`
	Scheme  string `json:"scheme"`
	Host    string `json:"host"`
	Port    int    `json:"port"`
	Remark  string `json:"remark"`
	BaseURI string `json:"baseUri,omitempty"`
	XrayOK  bool   `json:"xraySupported"`
}

type ExtractionResult struct {
	Items             []NodeItem `json:"items"`
	TotalFound        int        `json:"totalFound"`
	DuplicatesRemoved int        `json:"duplicatesRemoved"`
}

var standardSchemes = []string{
	"vless://", "vmess://", "trojan://", "ss://", "shadowsocks://",
	"hysteria2://", "hy2://", "hysteria://", "tuic://", "anytls://", "wireguard://",
}

func decodeSubscriptionIfBase64(input string) string {
	trimmed := strings.TrimSpace(input)
	if trimmed == "" {
		return ""
	}
	lower := strings.ToLower(trimmed)
	for _, s := range standardSchemes {
		if strings.HasPrefix(lower, s) {
			return trimmed
		}
	}
	if strings.HasPrefix(trimmed, "{") || strings.HasPrefix(trimmed, "[") || strings.HasPrefix(lower, "proxies:") {
		return trimmed
	}
	lines := strings.Split(trimmed, "\n")
	if len(lines) > 8 {
		lines = lines[:8]
	}
	sample := strings.Join(lines, "\n")
	lowerSample := strings.ToLower(sample)
	if strings.Contains(sample, "://") || strings.Contains(lowerSample, "proxies:") ||
		strings.Contains(sample, `"outbounds"`) || strings.Contains(sample, `"protocol"`) {
		return trimmed
	}
	decoded, ok := decodeBase64(trimmed)
	if ok {
		lowerDec := strings.ToLower(decoded)
		if strings.Contains(decoded, "://") || strings.Contains(lowerDec, "proxies:") ||
			strings.Contains(decoded, `"outbounds"`) || strings.Contains(decoded, `"protocol"`) {
			return decoded
		}
	}
	return trimmed
}

func parseLine(lineNo int, rawLine string) (*NodeItem, bool) {
	trimmed := strings.TrimSpace(rawLine)
	if trimmed == "" || (strings.HasPrefix(trimmed, "#") && !strings.Contains(trimmed, "://")) || !strings.Contains(trimmed, "://") {
		return nil, false
	}
	spec, ok := ParseProxySpec(trimmed)
	if !ok {
		return nil, false
	}
	base, _ := splitBaseAndFrag(trimmed)
	return &NodeItem{
		Seq: lineNo, LineNo: lineNo, URI: trimmed, Scheme: spec.Type,
		Host: spec.Host, Port: spec.Port, Remark: spec.Remark, BaseURI: base,
		XrayOK: IsXraySupported(spec),
	}, true
}

type rawEntry struct {
	line int
	uri  string
}

// ExtractWithStats parses URIs, Base64 subscriptions, Mihomo YAML and Xray JSON outbounds.
func ExtractWithStats(text string, deduplicate bool) ExtractionResult {
	decoded := unescapeHTML(decodeSubscriptionIfBase64(unescapeHTML(text)))

	var raw []rawEntry
	addFromLine := func(lineNo int, line string) {
		if item, ok := parseLine(lineNo, line); ok {
			raw = append(raw, rawEntry{line: lineNo, uri: item.URI})
		}
	}
	for i, line := range strings.Split(decoded, "\n") {
		addFromLine(i+1, line)
	}
	for _, uri := range extractYAMLProxies(decoded) {
		if item, ok := parseLine(1, uri); ok {
			raw = append(raw, rawEntry{line: 1, uri: item.URI})
		}
	}
	for _, uri := range extractJSONOutbounds(decoded) {
		if item, ok := parseLine(1, uri); ok {
			raw = append(raw, rawEntry{line: 1, uri: item.URI})
		}
	}

	if !deduplicate {
		items := make([]NodeItem, 0, len(raw))
		for i, r := range raw {
			item, _ := parseLine(r.line, r.uri)
			if item != nil {
				item.Seq = i + 1
				items = append(items, *item)
			}
		}
		return ExtractionResult{Items: items, TotalFound: len(raw), DuplicatesRemoved: 0}
	}

	seen := map[string]bool{}
	var items []NodeItem
	dups := 0
	for _, r := range raw {
		key := DedupKey(r.uri)
		if seen[key] {
			dups++
			continue
		}
		seen[key] = true
		if item, ok := parseLine(r.line, r.uri); ok {
			items = append(items, *item)
		}
	}
	for i := range items {
		items[i].Seq = i + 1
	}
	return ExtractionResult{Items: items, TotalFound: len(raw), DuplicatesRemoved: dups}
}

func ExtractItems(text string, deduplicate bool) []NodeItem {
	return ExtractWithStats(text, deduplicate).Items
}

func RenameItem(item NodeItem, newRemark string) string {
	spec, ok := ParseProxySpec(item.URI)
	if !ok {
		return item.URI
	}
	if spec.Type == "vmess" {
		return EncodeProxySpec(spec, newRemark)
	}
	base, _ := splitBaseAndFrag(item.URI)
	return base + "#" + urlEncode(newRemark)
}

func extractJSONOutbounds(text string) []string {
	trimmed := strings.TrimSpace(text)
	if trimmed == "" {
		return nil
	}
	if !strings.Contains(trimmed, `"outbounds"`) && !strings.Contains(trimmed, `"protocol"`) &&
		!strings.HasPrefix(trimmed, "{") && !strings.HasPrefix(trimmed, "[") {
		return nil
	}
	dec := json.NewDecoder(strings.NewReader(trimmed))
	dec.UseNumber()
	var roots []any
	for {
		var v any
		err := dec.Decode(&v)
		if err == io.EOF {
			break
		}
		if err != nil {
			return nil
		}
		if v != nil {
			roots = append(roots, v)
		}
	}
	if len(roots) == 0 {
		return nil
	}
	var out []string
	var walk func(v any)
	walk = func(v any) {
		switch t := v.(type) {
		case []any:
			for _, el := range t {
				walk(el)
			}
		case map[string]any:
			if outs, ok := t["outbounds"].([]any); ok {
				for _, el := range outs {
					if m, ok := el.(map[string]any); ok {
						if uri := jsonOutboundToURI(m); uri != "" {
							out = append(out, uri)
						}
					}
					walk(el)
				}
			}
			if uri := jsonOutboundToURI(t); uri != "" {
				out = append(out, uri)
			} else {
				// Clash-like JSON proxies: {"proxies":[{...}]}
				if proxies, ok := t["proxies"].([]any); ok {
					for _, el := range proxies {
						if m, ok := el.(map[string]any); ok {
							if uri := yamlMapToURI(m); uri != "" {
								out = append(out, uri)
							}
						}
					}
				}
				for _, val := range t {
					switch val.(type) {
					case map[string]any, []any:
						walk(val)
					}
				}
			}
		}
	}
	for _, r := range roots {
		walk(r)
	}
	return out
}

func jsonOutboundToURI(m map[string]any) string {
	protocol := strings.ToLower(strings.TrimSpace(jstr(m, "protocol")))
	if protocol == "" {
		return ""
	}
	spec := jsonOutboundToSpec(m, protocol)
	if spec == nil {
		return ""
	}
	tag := jstr(m, "tag")
	if tag == "" {
		tag = spec.Remark
	}
	return EncodeProxySpec(spec, tag)
}

func atoiAny(v any) (int, bool) {
	switch t := v.(type) {
	case json.Number:
		n, err := strconv.Atoi(t.String())
		return n, err == nil
	case float64:
		return int(t), true
	case string:
		n, err := strconv.Atoi(strings.TrimSpace(t))
		return n, err == nil
	case int:
		return t, true
	}
	return 0, false
}

func jsonOutboundToSpec(obj map[string]any, protocol string) *ProxySpec {
	settings := jmap(obj, "settings")
	if settings == nil {
		settings = map[string]any{}
	}
	switch protocol {
	case "vless":
		vnext := firstObj(jarr(settings, "vnext"))
		if vnext == nil {
			return nil
		}
		host := strings.TrimSpace(jstr(vnext, "address"))
		port, ok := atoiAny(vnext["port"])
		if !ok {
			port = 443
		}
		user := firstObj(jarr(vnext, "users"))
		if user == nil {
			return nil
		}
		id := strings.TrimSpace(jstr(user, "id"))
		if host == "" || id == "" || !validPort(port) {
			return nil
		}
		base := streamToSpecBase(jmap(obj, "streamSettings"), host, "none")
		return &ProxySpec{
			Type: "vless", Host: host, Port: port, UUID: id,
			Encryption: firstNonEmpty(jstr(user, "encryption"), "none"), Flow: jstr(user, "flow"),
			Network: base.Network, Security: base.Security, HeaderType: base.HeaderType,
			SNI: base.SNI, HostHeader: base.HostHeader, Path: base.Path,
			ServiceName: base.ServiceName, Mode: base.Mode, Extra: base.Extra, ALPN: base.ALPN,
			Fingerprint: base.Fingerprint, AllowInsecure: base.AllowInsecure,
			PublicKey: base.PublicKey, ShortID: base.ShortID, SpiderX: base.SpiderX,
			KCPSeed: base.KCPSeed, Remark: jstr(obj, "tag"),
		}
	case "vmess":
		vnext := firstObj(jarr(settings, "vnext"))
		if vnext == nil {
			return nil
		}
		host := strings.TrimSpace(jstr(vnext, "address"))
		port, ok := atoiAny(vnext["port"])
		if !ok {
			port = 443
		}
		user := firstObj(jarr(vnext, "users"))
		if user == nil {
			return nil
		}
		id := strings.TrimSpace(jstr(user, "id"))
		if host == "" || id == "" || !validPort(port) {
			return nil
		}
		base := streamToSpecBase(jmap(obj, "streamSettings"), host, "none")
		aid, _ := atoiAny(user["alterId"])
		return &ProxySpec{
			Type: "vmess", Host: host, Port: port, UUID: id, AlterID: aid,
			Cipher:  firstNonEmpty(jstr(user, "security"), "auto"),
			Network: base.Network, Security: base.Security, HeaderType: base.HeaderType,
			SNI: base.SNI, HostHeader: base.HostHeader, Path: base.Path,
			ServiceName: base.ServiceName, Mode: base.Mode, Extra: base.Extra, ALPN: base.ALPN,
			Fingerprint: base.Fingerprint, AllowInsecure: base.AllowInsecure,
			PublicKey: base.PublicKey, ShortID: base.ShortID, SpiderX: base.SpiderX,
			KCPSeed: base.KCPSeed, Remark: jstr(obj, "tag"),
		}
	case "trojan":
		server := firstObj(jarr(settings, "servers"))
		if server == nil {
			return nil
		}
		host := strings.TrimSpace(jstr(server, "address"))
		port, ok := atoiAny(server["port"])
		if !ok {
			port = 443
		}
		password := jstr(server, "password")
		if host == "" || password == "" || !validPort(port) {
			return nil
		}
		base := streamToSpecBase(jmap(obj, "streamSettings"), host, "tls")
		return &ProxySpec{
			Type: "trojan", Host: host, Port: port, Password: password,
			Network: base.Network, Security: base.Security, HeaderType: base.HeaderType,
			SNI: base.SNI, HostHeader: base.HostHeader, Path: base.Path,
			ServiceName: base.ServiceName, Mode: base.Mode, Extra: base.Extra, ALPN: base.ALPN,
			Fingerprint: base.Fingerprint, AllowInsecure: base.AllowInsecure,
			PublicKey: base.PublicKey, ShortID: base.ShortID, SpiderX: base.SpiderX,
			Remark: jstr(obj, "tag"),
		}
	case "shadowsocks":
		server := firstObj(jarr(settings, "servers"))
		if server == nil {
			return nil
		}
		host := strings.TrimSpace(jstr(server, "address"))
		port, ok := atoiAny(server["port"])
		if !ok {
			port = 8388
		}
		method := jstr(server, "method")
		if host == "" || method == "" || !validPort(port) {
			return nil
		}
		return &ProxySpec{Type: "ss", Host: host, Port: port, Method: method, Password: jstr(server, "password"), Remark: jstr(obj, "tag")}
	case "hysteria":
		addr := strings.TrimSpace(jstr(settings, "address"))
		port, ok := atoiAny(settings["port"])
		if !ok {
			port = 443
		}
		version, _ := atoiAny(settings["version"])
		if version == 0 {
			version = 2
		}
		stream := jmap(obj, "streamSettings")
		hy := jmap(stream, "hysteriaSettings")
		hyVersion, ok := atoiAny(hy["version"])
		if !ok {
			hyVersion = version
		}
		if addr == "" || !validPort(port) || hyVersion != 2 || version != 2 {
			return nil
		}
		auth := firstNonEmpty(jstr(hy, "auth"), jstr(settings, "auth"))
		tls := jmap(stream, "tlsSettings")
		return &ProxySpec{
			Type: "hysteria2", Host: addr, Port: port, Password: auth, Security: "tls",
			SNI: jstr(tls, "serverName"), ALPN: joinJSONStrings(tls["alpn"]),
			Fingerprint: jstr(tls, "fingerprint"), AllowInsecure: jbool(tls, "allowInsecure"),
			Remark: jstr(obj, "tag"),
		}
	}
	return nil
}

func firstObj(arr []any) map[string]any {
	for _, el := range arr {
		if m, ok := el.(map[string]any); ok {
			return m
		}
	}
	return nil
}

func joinJSONStrings(v any) string {
	arr, ok := v.([]any)
	if !ok {
		return ""
	}
	var parts []string
	for _, el := range arr {
		if s, ok := el.(string); ok {
			parts = append(parts, s)
		}
	}
	return strings.Join(parts, ",")
}

type streamBase struct {
	Network       string
	Security      string
	HeaderType    string
	SNI           string
	HostHeader    string
	Path          string
	ServiceName   string
	Mode          string
	Extra         string
	ALPN          string
	Fingerprint   string
	AllowInsecure bool
	PublicKey     string
	ShortID       string
	SpiderX       string
	KCPSeed       string
}

func streamToSpecBase(stream map[string]any, fallbackHost, defaultSecurity string) streamBase {
	b := streamBase{Network: "tcp", Security: "none", HeaderType: "none"}
	if stream == nil {
		if defaultSecurity != "" {
			b.Security = normalizeSecurity(defaultSecurity)
		}
		return b
	}
	b.Network = normalizeNetwork(jstr(stream, "network"))
	sec := jstr(stream, "security")
	if sec == "" {
		sec = defaultSecurity
	}
	b.Security = normalizeSecurity(sec)
	tls := jmap(stream, "tlsSettings")
	reality := jmap(stream, "realitySettings")
	b.SNI = firstNonEmpty(jstr(tls, "serverName"), jstr(reality, "serverName"))
	b.ALPN = firstNonEmpty(joinJSONStrings(tls["alpn"]), joinJSONStrings(stream["alpn"]))
	b.Fingerprint = firstNonEmpty(jstr(tls, "fingerprint"), jstr(reality, "fingerprint"))
	b.AllowInsecure = jbool(tls, "allowInsecure")
	b.PublicKey = jstr(reality, "publicKey")
	b.ShortID = jstr(reality, "shortId")
	b.SpiderX = jstr(reality, "spiderX")

	switch b.Network {
	case "ws":
		ws := jmap(stream, "wsSettings")
		b.Path = firstNonEmpty(jstr(ws, "path"), "/")
		b.HostHeader = firstNonEmpty(jstr(jmap(ws, "headers"), "Host"), jstr(ws, "host"))
	case "httpupgrade":
		hu := jmap(stream, "httpupgradeSettings")
		b.Path = firstNonEmpty(jstr(hu, "path"), "/")
		b.HostHeader = jstr(hu, "host")
	case "grpc":
		grpc := jmap(stream, "grpcSettings")
		b.ServiceName = jstr(grpc, "serviceName")
		b.HostHeader = jstr(grpc, "authority")
		if jbool(grpc, "multiMode") {
			b.Mode = "multi"
		}
	case "xhttp":
		xhttp := jmap(stream, "xhttpSettings")
		if xhttp == nil {
			xhttp = jmap(stream, "splithttpSettings")
		}
		b.Path = firstNonEmpty(jstr(xhttp, "path"), "/")
		b.HostHeader = jstr(xhttp, "host")
		b.Mode = jstr(xhttp, "mode")
		if extra, ok := xhttp["extra"]; ok && extra != nil {
			if raw, err := json.Marshal(extra); err == nil {
				b.Extra = string(raw)
			}
		}
	case "kcp":
		kcp := jmap(stream, "kcpSettings")
		b.KCPSeed = jstr(kcp, "seed")
		hdr := jmap(kcp, "header")
		b.HeaderType = firstNonEmpty(jstr(hdr, "type"), "none")
	case "tcp":
		tcp := jmap(stream, "rawSettings")
		if tcp == nil {
			tcp = jmap(stream, "tcpSettings")
		}
		hdr := jmap(tcp, "header")
		if jstr(hdr, "type") == "http" {
			b.HeaderType = "http"
			req := jmap(hdr, "request")
			if paths := jarr(req, "path"); len(paths) > 0 {
				b.Path = anyStr(paths[0])
			}
			hostVal := jmap(req, "headers")["Host"]
			b.HostHeader = firstScalar(hostVal)
		}
	}
	if b.SNI == "" && b.HostHeader != "" {
		b.SNI = b.HostHeader
	}
	return b
}
