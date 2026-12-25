package main

import (
	"encoding/json"
	"errors"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
)

// buildXrayConfig creates a minimal Xray client config with a local SOCKS5 inbound.
// Only protocols/transports supported by the pinned Xray core are accepted.
func buildXrayConfig(spec *ProxySpec, socksPort int) ([]byte, error) {
	if !IsXraySupported(spec) {
		return nil, errors.New("узел не поддерживается Xray")
	}
	var outbound map[string]any
	switch spec.Type {
	case "vless":
		user := map[string]any{
			"id":         spec.UUID,
			"encryption": firstNonEmpty(spec.Encryption, "none"),
		}
		if spec.Network == "" || spec.Network == "tcp" {
			if spec.Flow != "" {
				user["flow"] = spec.Flow
			}
		}
		outbound = map[string]any{
			"tag": "proxy", "protocol": "vless",
			"settings": map[string]any{"vnext": []any{map[string]any{
				"address": spec.Host, "port": spec.Port, "users": []any{user},
			}}},
		}
	case "vmess":
		user := map[string]any{
			"id": spec.UUID, "alterId": spec.AlterID,
			"security": firstNonEmpty(spec.Cipher, "auto"),
		}
		outbound = map[string]any{
			"tag": "proxy", "protocol": "vmess",
			"settings": map[string]any{"vnext": []any{map[string]any{
				"address": spec.Host, "port": spec.Port, "users": []any{user},
			}}},
		}
	case "trojan":
		outbound = map[string]any{
			"tag": "proxy", "protocol": "trojan",
			"settings": map[string]any{"servers": []any{map[string]any{
				"address": spec.Host, "port": spec.Port, "password": spec.Password,
			}}},
		}
	case "hysteria2":
		if strings.TrimSpace(spec.Obfs) != "" {
			return nil, errors.New("Xray не поддерживает Hysteria2 obfs")
		}
		outbound = map[string]any{
			"tag": "proxy", "protocol": "hysteria",
			"settings": map[string]any{
				"address": spec.Host, "port": spec.Port, "version": 2,
			},
		}
		stream := map[string]any{
			"network": "hysteria", "security": "tls",
			"hysteriaSettings": map[string]any{"version": 2, "auth": spec.Password},
			"tlsSettings":      map[string]any{"serverName": firstNonEmpty(spec.SNI, spec.Host)},
		}
		tls := stream["tlsSettings"].(map[string]any)
		if spec.AllowInsecure {
			tls["allowInsecure"] = true
		}
		if alpn := splitALPN(spec.ALPN); len(alpn) > 0 {
			tls["alpn"] = alpn
		}
		if spec.Fingerprint != "" {
			tls["fingerprint"] = spec.Fingerprint
		}
		outbound["streamSettings"] = stream
		return marshalXrayConfig(outbound, socksPort)
	default:
		return nil, errors.New("протокол не поддерживается Xray")
	}

	stream, err := buildXrayStream(spec)
	if err != nil {
		return nil, err
	}
	outbound["streamSettings"] = stream
	return marshalXrayConfig(outbound, socksPort)
}

func marshalXrayConfig(outbound map[string]any, socksPort int) ([]byte, error) {
	root := map[string]any{
		"log": map[string]any{"loglevel": "none"},
		"inbounds": []any{map[string]any{
			"tag": "socks-in", "listen": "127.0.0.1", "port": socksPort, "protocol": "socks",
			"settings": map[string]any{"auth": "noauth", "udp": false},
		}},
		"outbounds": []any{outbound},
	}
	b, err := json.MarshalIndent(root, "", "  ")
	if err != nil {
		return nil, err
	}
	return b, nil
}

func splitALPN(v string) []string {
	var out []string
	for _, p := range strings.Split(v, ",") {
		if p = strings.TrimSpace(p); p != "" {
			out = append(out, p)
		}
	}
	return out
}

func buildXrayStream(spec *ProxySpec) (map[string]any, error) {
	network := strings.ToLower(strings.TrimSpace(spec.Network))
	switch network {
	case "", "tcp", "raw":
		network = "tcp"
	case "ws", "websocket":
		network = "ws"
	case "grpc", "gun":
		network = "grpc"
	case "xhttp", "splithttp":
		network = "xhttp"
	case "httpupgrade":
		network = "httpupgrade"
	case "kcp", "mkcp":
		network = "kcp"
	case "h2", "http", "quic":
		return nil, errors.New("транспорт не поддерживается закреплённым Xray")
	default:
		return nil, errors.New("неизвестный транспорт")
	}
	stream := map[string]any{"network": network}
	sni := firstNonEmpty(spec.SNI, spec.HostHeader, spec.Host)
	hostValue := firstNonEmpty(spec.HostHeader, spec.SNI, spec.Host)
	path := firstNonEmpty(spec.Path, "/")

	switch network {
	case "ws":
		ws := map[string]any{"path": path}
		if hostValue != "" {
			ws["headers"] = map[string]any{"Host": hostValue}
		}
		stream["wsSettings"] = ws
	case "httpupgrade":
		hu := map[string]any{"path": path}
		if hostValue != "" {
			hu["host"] = hostValue
		}
		stream["httpupgradeSettings"] = hu
	case "grpc":
		grpc := map[string]any{}
		serviceName := firstNonEmpty(spec.ServiceName, strings.Trim(spec.Path, "/"))
		if serviceName != "" {
			grpc["serviceName"] = serviceName
		}
		if spec.HostHeader != "" {
			grpc["authority"] = spec.HostHeader
		}
		if strings.EqualFold(spec.Mode, "multi") {
			grpc["multiMode"] = true
		}
		stream["grpcSettings"] = grpc
	case "xhttp":
		mode := firstNonEmpty(spec.Mode, "auto")
		xhttp := map[string]any{"path": path, "mode": mode}
		if hostValue != "" {
			xhttp["host"] = hostValue
		}
		if extra := sanitizeExtraJSON(spec.Extra); extra != nil {
			xhttp["extra"] = extra
		}
		stream["xhttpSettings"] = xhttp
	case "kcp":
		kcp := map[string]any{}
		if spec.KCPSeed != "" {
			kcp["seed"] = spec.KCPSeed
		}
		if spec.HeaderType != "" && spec.HeaderType != "none" {
			kcp["header"] = map[string]any{"type": spec.HeaderType}
		}
		stream["kcpSettings"] = kcp
	case "tcp":
		if strings.EqualFold(spec.HeaderType, "http") {
			req := map[string]any{"path": []any{firstNonEmpty(spec.Path, "/")}}
			if hostValue != "" {
				req["headers"] = map[string]any{"Host": []any{hostValue}}
			}
			stream["tcpSettings"] = map[string]any{
				"header": map[string]any{"type": "http", "request": req},
			}
		}
	}

	switch strings.ToLower(strings.TrimSpace(spec.Security)) {
	case "reality":
		pbk := strings.TrimSpace(spec.PublicKey)
		if len(pbk) < 40 || len(pbk) > 50 {
			return nil, errors.New("некорректный publicKey Reality")
		}
		stream["security"] = "reality"
		stream["realitySettings"] = map[string]any{
			"serverName":  sni,
			"fingerprint": firstNonEmpty(spec.Fingerprint, "chrome"),
			"show":        false,
			"publicKey":   pbk,
			"shortId":     strings.TrimSpace(spec.ShortID),
			"spiderX":     firstNonEmpty(spec.SpiderX, "/"),
		}
	case "tls", "xtls":
		stream["security"] = "tls"
		tls := map[string]any{"serverName": sni}
		if spec.AllowInsecure {
			tls["allowInsecure"] = true
		}
		if fp := firstNonEmpty(spec.Fingerprint, "chrome"); fp != "" {
			tls["fingerprint"] = fp
		}
		if alpn := splitALPN(spec.ALPN); len(alpn) > 0 {
			tls["alpn"] = alpn
		}
		stream["tlsSettings"] = tls
	default:
		stream["security"] = "none"
	}
	return stream, nil
}

// sanitizeExtraJSON mirrors XrayConfigBuilder.sanitizeExtraJson: objects only,
// numeric strings converted to numbers.
func sanitizeExtraJSON(raw string) map[string]any {
	raw = strings.TrimSpace(raw)
	if raw == "" {
		return nil
	}
	var obj map[string]any
	if err := json.Unmarshal([]byte(raw), &obj); err != nil || obj == nil {
		return nil
	}
	sanitizeExtraElement(obj)
	return obj
}

func sanitizeExtraElement(obj map[string]any) {
	for k, v := range obj {
		switch t := v.(type) {
		case string:
			if n, ok := parseInt64(t); ok {
				obj[k] = n
			}
		case map[string]any:
			sanitizeExtraElement(t)
		}
	}
}

func parseInt64(s string) (int64, bool) {
	s = strings.TrimSpace(s)
	if s == "" {
		return 0, false
	}
	neg := false
	if s[0] == '-' || s[0] == '+' {
		neg = s[0] == '-'
		s = s[1:]
	}
	if s == "" {
		return 0, false
	}
	var n int64
	for _, r := range s {
		if r < '0' || r > '9' {
			return 0, false
		}
		n = n*10 + int64(r-'0')
	}
	if neg {
		n = -n
	}
	return n, true
}

func findXray(pathHint string) string {
	if hint := strings.TrimSpace(pathHint); hint != "" {
		if strings.ContainsAny(hint, `/\`) {
			if info, err := os.Stat(hint); err == nil && !info.IsDir() {
				return hint
			}
			return ""
		}
		if p, err := exec.LookPath(hint); err == nil {
			return p
		}
		return ""
	}
	if p, err := exec.LookPath("xray"); err == nil {
		return p
	}
	if p, err := exec.LookPath("xray-core"); err == nil {
		return p
	}
	if exe, err := os.Executable(); err == nil {
		// Windows users often place xray.exe next to BunkerParser.
		candidate := filepath.Join(filepath.Dir(exe), "xray.exe")
		if info, err := os.Stat(candidate); err == nil && !info.IsDir() {
			return candidate
		}
	}
	return ""
}

func xrayConfigPathInfo(path string) string {
	if path == "" {
		return "xray не найден в PATH"
	}
	return path
}
