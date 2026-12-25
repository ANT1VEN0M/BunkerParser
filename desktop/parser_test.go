package main

import (
	"strings"
	"testing"
)

func TestParsesVlessRealityAndRoundTrips(t *testing.T) {
	uri := "vless://11111111-2222-3333-4444-555555555555@example.com:443?type=ws&security=reality&sni=cdn.example.com&host=cdn.example.com&path=%2Fws%3Fed%3D2048&pbk=abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQ&sid=ab12&fp=chrome&spx=%2F&flow=xtls-rprx-vision&encryption=none#Node%201"
	spec, ok := ParseProxySpec(uri)
	if !ok {
		t.Fatal("failed to parse vless")
	}
	if spec.Type != "vless" || spec.Host != "example.com" || spec.Port != 443 {
		t.Fatalf("unexpected base fields: %+v", spec)
	}
	if spec.Network != "ws" || spec.Security != "reality" || spec.SNI != "cdn.example.com" {
		t.Fatalf("unexpected transport fields: %+v", spec)
	}
	if spec.Path != "/ws?ed=2048" || spec.PublicKey != "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQ" {
		t.Fatalf("unexpected reality fields: %+v", spec)
	}
	if spec.Remark != "Node 1" {
		t.Fatalf("remark = %q", spec.Remark)
	}
	encoded := EncodeProxySpec(spec, spec.Remark)
	reparsed, ok := ParseProxySpec(encoded)
	if !ok {
		t.Fatalf("failed to reparse %q", encoded)
	}
	if reparsed.Path != spec.Path || reparsed.PublicKey != spec.PublicKey || reparsed.ShortID != spec.ShortID ||
		reparsed.Fingerprint != spec.Fingerprint || reparsed.Flow != spec.Flow || reparsed.HostHeader != spec.HostHeader {
		t.Fatalf("round trip mismatch:\norig=%+v\nnew=%+v", spec, reparsed)
	}
}

func TestParsesLegacyVmessBase64AndEncodesBack(t *testing.T) {
	payload := `{"v":"2","ps":"Legacy","add":"1.2.3.4","port":"8443","id":"11111111-2222-3333-4444-555555555555","aid":"0","scy":"auto","net":"grpc","type":"none","host":"","path":"svc","tls":"tls","sni":"grpc.example.com"}`
	spec, ok := ParseProxySpec("vmess://" + encodeBase64(payload))
	if !ok {
		t.Fatal("failed to parse vmess")
	}
	if spec.Host != "1.2.3.4" || spec.Port != 8443 || spec.Security != "tls" || spec.Network != "grpc" {
		t.Fatalf("unexpected vmess fields: %+v", spec)
	}
	if spec.ServiceName != "svc" || spec.Remark != "Legacy" {
		t.Fatalf("unexpected service/remark: %+v", spec)
	}
	encoded := EncodeProxySpec(spec, "Renamed")
	if strings.Contains(encoded, `"security":"none"`) {
		t.Fatalf("vmess must not include security:none: %s", encoded)
	}
	reparsed, ok := ParseProxySpec(encoded)
	if !ok || reparsed.Remark != "Renamed" || reparsed.ServiceName != "svc" || reparsed.Security != "tls" {
		t.Fatalf("bad reparse: %+v", reparsed)
	}
}

func TestParsesVmessUriFormatAndFlagTLS(t *testing.T) {
	spec, ok := ParseProxySpec("vmess://11111111-2222-3333-4444-555555555555@host.example:443?type=ws&path=%2Fvm&host=cdn.example&tls=1&sni=cdn.example#VM")
	if !ok {
		t.Fatal("failed to parse vmess uri")
	}
	if spec.Security != "tls" || spec.Network != "ws" || spec.Path != "/vm" || spec.HostHeader != "cdn.example" {
		t.Fatalf("unexpected vmess uri fields: %+v", spec)
	}
}

func TestParsesOtherProtocols(t *testing.T) {
	trojan, ok := ParseProxySpec("trojan://p%40ss@t.example:443?type=ws&path=%2Ft&sni=t.example#T")
	if !ok || trojan.Password != "p@ss" || trojan.Security != "tls" || trojan.Network != "ws" {
		t.Fatalf("trojan: %+v ok=%v", trojan, ok)
	}
	ss, ok := ParseProxySpec("ss://" + encodeBase64URL("aes-256-gcm:secret") + "@s.example:8388#SS")
	if !ok || ss.Method != "aes-256-gcm" || ss.Password != "secret" {
		t.Fatalf("ss: %+v ok=%v", ss, ok)
	}
	if _, ok := ParseProxySpec("ss://" + encodeBase64URL("aes-256-gcm:secret") + "@s.example:8388?plugin=obfs-local#SS"); ok {
		t.Fatal("ss with plugin must be rejected")
	}
	hy2, ok := ParseProxySpec("hysteria2://pass@h.example:443?obfs=salamander&obfs-password=ob&sni=h.example&insecure=1#H2")
	if !ok || hy2.Obfs != "salamander" || hy2.ObfsPassword != "ob" || !hy2.AllowInsecure || IsXraySupported(hy2) {
		t.Fatalf("hy2: %+v ok=%v", hy2, ok)
	}
	hy1, ok := ParseProxySpec("hysteria://h1.example:443?auth=authstr&peer=h1.example&upmbps=20&downmbps=100#H1")
	if !ok || hy1.AuthStr != "authstr" || IsXraySupported(hy1) {
		t.Fatalf("hy1: %+v ok=%v", hy1, ok)
	}
	tuic, ok := ParseProxySpec("tuic://11111111-2222-3333-4444-555555555555:pass@tu.example:443?sni=tu.example&alpn=h3&congestion_control=bbr&udp_relay_mode=native#TU")
	if !ok || tuic.UUID != "11111111-2222-3333-4444-555555555555" || tuic.Protocol != "bbr" || IsXraySupported(tuic) {
		t.Fatalf("tuic: %+v ok=%v", tuic, ok)
	}
	anytls, ok := ParseProxySpec("anytls://secret@a.example:443?sni=a.example&fp=chrome#A")
	if !ok || anytls.Fingerprint != "chrome" || IsXraySupported(anytls) {
		t.Fatalf("anytls: %+v ok=%v", anytls, ok)
	}
}

func TestXraySupportMatrixMatchesEmbeddedCore(t *testing.T) {
	cases := []struct {
		uri  string
		want bool
	}{
		{"vless://u@e.com:443?type=ws&security=tls#a", true},
		{"vless://u@e.com:443?type=xhttp&security=tls#a", true},
		{"vless://u@e.com:443?type=httpupgrade&security=tls#a", true},
		{"vmess://u@e.com:443?type=tcp&tls=tls#a", true},
		{"vless://u@e.com:443?type=h2&security=tls#a", false},
		{"vless://u@e.com:443?type=quic&security=tls#a", false},
		{"vless://u@e.com:443?type=tcp&security=reality&pbk=short#a", false},
		{"hysteria2://p@e.com:443?sni=e.com#a", true},
		{"hysteria2://p@e.com:443?sni=e.com&obfs=salamander#a", false},
	}
	for _, c := range cases {
		spec, ok := ParseProxySpec(c.uri)
		if !ok {
			t.Fatalf("parse %s", c.uri)
		}
		if got := IsXraySupported(spec); got != c.want {
			t.Errorf("IsXraySupported(%s) = %v, want %v", c.uri, got, c.want)
		}
	}
}

func TestDedupKeyIgnoresRemarkAndNormalizesEquivalentUris(t *testing.T) {
	a := "vless://11111111-2222-3333-4444-555555555555@e.com:443?type=ws&security=tls&sni=e.com#One"
	b := "vless://11111111-2222-3333-4444-555555555555@e.com:443?security=tls&sni=e.com&type=ws#Two"
	if DedupKey(a) != DedupKey(b) {
		t.Fatalf("dedup keys differ:\n%s\n%s", DedupKey(a), DedupKey(b))
	}
	if !strings.Contains(unescapeHTML("a=1&amp;b=2"), "&") {
		t.Fatal("html unescape failed")
	}
}

func TestExtractSubscriptionBase64HTMLAndDeduplicates(t *testing.T) {
	u1 := "vless://11111111-2222-3333-4444-555555555555@e.com:443?type=ws&amp;security=tls&amp;sni=e.com#One"
	u2 := "vless://11111111-2222-3333-4444-555555555555@e.com:443?security=tls&sni=e.com&type=ws#Two"
	u3 := "trojan://p%40ss@t.example:443?type=ws#T"
	sub := encodeBase64(u1 + "\n" + u2 + "\n" + u3 + "\n")
	res := ExtractWithStats(sub, true)
	if len(res.Items) != 2 || res.DuplicatesRemoved != 1 || res.TotalFound != 3 {
		t.Fatalf("unexpected extraction: items=%d dups=%d total=%d", len(res.Items), res.DuplicatesRemoved, res.TotalFound)
	}
	if res.Items[0].Seq != 1 || res.Items[1].Seq != 2 || res.Items[0].Remark != "One" {
		t.Fatalf("bad seq/remark: %+v", res.Items)
	}
	noDedup := ExtractWithStats(sub, false)
	if len(noDedup.Items) != 3 {
		t.Fatalf("expected 3 without dedup, got %d", len(noDedup.Items))
	}
}

func TestMihomoYAMLProxiesAllProtocols(t *testing.T) {
	yaml := `proxies:
  - name: "VLESS Reality"
    type: vless
    server: v.example
    port: 443
    uuid: 11111111-2222-3333-4444-555555555555
    network: xhttp
    tls: true
    servername: v.example
    flow: ""
    client-fingerprint: chrome
    reality-opts:
      public-key: abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQ
      short-id: ab12
    xhttp-opts:
      path: /xh
      mode: packet-up
      host: cdn.example
    skip-cert-verify: false
  - {name: VMess WS, type: vmess, server: vm.example, port: 443, uuid: 11111111-2222-3333-4444-555555555555, alterId: 0, cipher: auto, network: ws, tls: true, servername: vm.example, ws-opts: {path: /ws, headers: {Host: cdn.example}}}
  - name: Trojan gRPC
    type: trojan
    server: t.example
    port: 443
    password: secret
    network: grpc
    sni: t.example
    grpc-opts:
      grpc-service-name: svc
  - name: SS
    type: ss
    server: s.example
    port: 8388
    cipher: aes-256-gcm
    password: pw
  - name: HY2
    type: hysteria2
    server: h.example
    port: 443
    password: auth
    sni: h.example
    obfs: salamander
    obfs-password: ob
    skip-cert-verify: true
  - name: HY1
    type: hysteria
    server: h1.example
    port: 443
    auth-str: a
    sni: h1.example
    up: "20"
    down: "100"
    obfs: obfspass
  - name: TUIC
    type: tuic
    server: tu.example
    port: 443
    uuid: 11111111-2222-3333-4444-555555555555
    password: pw
    sni: tu.example
    alpn: [h3]
    congestion-controller: bbr
    udp-relay-mode: native
  - name: AnyTLS
    type: anytls
    server: a.example
    port: 443
    password: pw
    sni: a.example
    client-fingerprint: chrome
proxy-groups:
  - name: PROXY
    type: select
    proxies: [VLESS Reality]
`
	res := ExtractWithStats(yaml, true)
	if len(res.Items) != 8 {
		t.Fatalf("expected 8 yaml nodes, got %d: %+v", len(res.Items), res.Items)
	}
	byRemark := map[string]NodeItem{}
	for _, it := range res.Items {
		byRemark[it.Remark] = it
	}
	v := byRemark["VLESS Reality"]
	spec, ok := ParseProxySpec(v.URI)
	if !ok || spec.Network != "xhttp" || spec.Security != "reality" || spec.Mode != "packet-up" ||
		spec.Path != "/xh" || spec.HostHeader != "cdn.example" || spec.PublicKey != "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQ" {
		t.Fatalf("bad vless yaml spec: %+v ok=%v", spec, ok)
	}
	vm := byRemark["VMess WS"]
	spec, ok = ParseProxySpec(vm.URI)
	if !ok || spec.HostHeader != "cdn.example" || spec.Path != "/ws" || spec.Security != "tls" {
		t.Fatalf("bad vmess yaml spec: %+v", spec)
	}
	tr := byRemark["Trojan gRPC"]
	spec, _ = ParseProxySpec(tr.URI)
	if spec == nil || spec.ServiceName != "svc" || spec.Network != "grpc" {
		t.Fatalf("bad trojan yaml spec: %+v", spec)
	}
	hy2 := byRemark["HY2"]
	spec, _ = ParseProxySpec(hy2.URI)
	if spec == nil || spec.Obfs != "salamander" || spec.ObfsPassword != "ob" || !spec.AllowInsecure {
		t.Fatalf("bad hy2 yaml spec: %+v", spec)
	}
	tu := byRemark["TUIC"]
	spec, _ = ParseProxySpec(tu.URI)
	if spec == nil || spec.Protocol != "bbr" || spec.ALPN != "h3" || spec.Mode != "native" {
		t.Fatalf("bad tuic yaml spec: %+v", spec)
	}
	if byRemark["SS"].Scheme != "ss" || byRemark["AnyTLS"].Scheme != "anytls" {
		t.Fatalf("missing protocols: %+v", byRemark)
	}
}

func TestJSONOutboundsExtraction(t *testing.T) {
	jsonCfg := `{
  "outbounds": [
    {"tag":"VLESS XHTTP","protocol":"vless","settings":{"vnext":[{"address":"v.example","port":443,"users":[{"id":"11111111-2222-3333-4444-555555555555","encryption":"none","flow":"xtls-rprx-vision"}]}]},"streamSettings":{"network":"xhttp","security":"reality","realitySettings":{"serverName":"v.example","fingerprint":"chrome","publicKey":"abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQ","shortId":"ab12","spiderX":"/"},"xhttpSettings":{"path":"/x","host":"cdn.example","mode":"packet-up","extra":{"downloadSettings":{"address":"d.example","port":"443"}}}}},
    {"tag":"Trojan WS","protocol":"trojan","settings":{"servers":[{"address":"t.example","port":443,"password":"secret"}]},"streamSettings":{"network":"ws","security":"tls","tlsSettings":{"serverName":"t.example","allowInsecure":true},"wsSettings":{"path":"/ws","headers":{"Host":"cdn.example"}}}},
    {"tag":"SS","protocol":"shadowsocks","settings":{"servers":[{"address":"s.example","port":8388,"method":"aes-256-gcm","password":"pw"}]}},
    {"tag":"HY2","protocol":"hysteria","settings":{"address":"h.example","port":443,"version":2},"streamSettings":{"network":"hysteria","security":"tls","hysteriaSettings":{"version":2,"auth":"auth"},"tlsSettings":{"serverName":"h.example","alpn":["h3"]}}}
  ]
}`
	res := ExtractWithStats(jsonCfg, true)
	if len(res.Items) != 4 {
		t.Fatalf("expected 4 json nodes, got %d: %+v", len(res.Items), res.Items)
	}
	spec, ok := ParseProxySpec(res.Items[0].URI)
	if !ok || spec.Type != "vless" || spec.Network != "xhttp" || spec.Security != "reality" ||
		spec.Mode != "packet-up" || spec.HostHeader != "cdn.example" || spec.Flow != "xtls-rprx-vision" {
		t.Fatalf("bad json vless: %+v", spec)
	}
	if !strings.Contains(spec.Extra, `"downloadSettings"`) {
		t.Fatalf("extra not preserved: %q", spec.Extra)
	}
	tr, _ := ParseProxySpec(res.Items[1].URI)
	if tr == nil || tr.HostHeader != "cdn.example" || !tr.AllowInsecure {
		t.Fatalf("bad json trojan: %+v", tr)
	}
	hy, _ := ParseProxySpec(res.Items[3].URI)
	if hy == nil || hy.Type != "hysteria2" || hy.Password != "auth" || hy.ALPN != "h3" {
		t.Fatalf("bad json hy2: %+v", hy)
	}
}

func TestRenameItemVmessReencodes(t *testing.T) {
	payload := `{"v":"2","ps":"Old","add":"1.2.3.4","port":"443","id":"11111111-2222-3333-4444-555555555555","aid":"0","scy":"auto","net":"ws","type":"none","host":"","path":"/ws","tls":"tls","sni":"e.com"}`
	uri := "vmess://" + encodeBase64(payload)
	item, _ := parseLine(1, uri)
	renamed := RenameItem(*item, `BUNKER ⚡ | Планета 🌐 #01`)
	spec, ok := ParseProxySpec(renamed)
	if !ok || spec.Remark != `BUNKER ⚡ | Планета 🌐 #01` || spec.Path != "/ws" {
		t.Fatalf("bad renamed vmess: %+v", spec)
	}
}
