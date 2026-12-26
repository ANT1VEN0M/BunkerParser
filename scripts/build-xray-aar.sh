#!/usr/bin/env bash
set -euo pipefail

XRAY_REPO="https://github.com/2dust/AndroidLibXrayLite.git"
XRAY_COMMIT="b5a377087e74eaa34e86718710b04c50f4b767f5"
XRAY_DIR="${RUNNER_TEMP:-/tmp}/bunker-android-libxraylite"

rm -rf "$XRAY_DIR"
git clone --filter=blob:none "$XRAY_REPO" "$XRAY_DIR"
cd "$XRAY_DIR"
git checkout --detach "$XRAY_COMMIT"

python3 - <<'PY'
from pathlib import Path
p = Path("libv2ray_utils.go")
s = p.read_text()
replacements = [
    ("context.WithTimeout(context.Background(), 12*time.Second)", "context.WithTimeout(context.Background(), 2*time.Second)"),
    ("return measureInstDelay(context.Background(), inst, url)", "ctx, cancel := context.WithTimeout(context.Background(), 2*time.Second)\n\tdefer cancel()\n\treturn measureInstDelay(ctx, inst, url)"),
    ("TLSHandshakeTimeout: 6 * time.Second", "TLSHandshakeTimeout: 1200 * time.Millisecond"),
    ("Timeout:   12 * time.Second", "Timeout:   2 * time.Second"),
    ("const attempts = 2", "const attempts = 1"),
]
for old, new in replacements:
    if old not in s:
        raise SystemExit(f"Expected Xray timeout source not found: {old}")
    s = s.replace(old, new, 1)

# One core per node; probe all selected services concurrently under one shared deadline.
if "func MeasureOutboundDelayMulti(" in s:
    raise SystemExit("MeasureOutboundDelayMulti already exists; refusing duplicate patch")
s += r'''

// MeasureOutboundDelayMulti reuses one Xray instance for all service URLs of a node.
// All service probes share one deadline, so failed endpoints do not add their timeouts.
func MeasureOutboundDelayMulti(configContent string, urls string, requiredSuccesses int32) string {
    targets := strings.Split(urls, "\n")
    if len(targets) == 0 {
        return ""
    }

    config, err := coreserial.LoadJSONConfig(strings.NewReader(configContent))
    if err != nil {
        return ""
    }

    config.Inbound = nil
    var essentialApp []*serial.TypedMessage
    for _, app := range config.App {
        if app.Type == "xray.app.proxyman.OutboundConfig" ||
            app.Type == "xray.app.dispatcher.Config" ||
            app.Type == "xray.app.log.Config" {
            essentialApp = append(essentialApp, app)
        }
    }
    config.App = essentialApp

    inst, err := core.New(config)
    if err != nil {
        return ""
    }
    defer inst.Close()

    if err := inst.Start(); err != nil {
        return ""
    }

    type probeResult struct {
        index int
        ping  int64
    }

    valid := make([]int, 0, len(targets))
    for i, url := range targets {
        if strings.TrimSpace(url) != "" {
            valid = append(valid, i)
        }
    }
    if len(valid) == 0 {
        return ""
    }

    required := int(requiredSuccesses)
    if required < 1 {
        required = 1
    }
    if required > len(valid) {
        required = len(valid)
    }

    // One 2.2s budget for the complete service set, not 2.2s per URL.
    probeCtx, cancel := context.WithTimeout(context.Background(), 2200*time.Millisecond)
    defer cancel()

    resultCh := make(chan probeResult, len(valid))
    for _, index := range valid {
        index := index
        url := strings.TrimSpace(targets[index])
        go func() {
            ping, probeErr := measureInstDelay(probeCtx, inst, url)
            if probeErr != nil || ping <= 0 {
                ping = 0
            }
            resultCh <- probeResult{index: index, ping: ping}
        }()
    }

    results := make([]string, len(targets))
    for i := range results {
        results[i] = "0"
    }

    completed := 0
    successes := 0
    for completed < len(valid) && successes < required {
        select {
        case result := <-resultCh:
            completed++
            if result.ping > 0 {
                results[result.index] = strconv.FormatInt(result.ping, 10)
                successes++
            }
        case <-probeCtx.Done():
            completed = len(valid)
        }
    }

    return strings.Join(results, ",")
}
'''
p.write_text(s)
PY

grep -nE 'WithTimeout|TLSHandshakeTimeout|Timeout:|attempts =|MeasureOutboundDelayMulti|resultCh' libv2ray_utils.go
grep -q 'MeasureOutboundDelayMulti' libv2ray_utils.go
grep -q '2200\*time.Millisecond' libv2ray_utils.go
grep -q 'go func()' libv2ray_utils.go
grep -Fq 'context.WithTimeout(context.Background(), 2200*time.Millisecond)' libv2ray_utils.go
gofmt -w libv2ray_utils.go

go install golang.org/x/mobile/cmd/gomobile@v0.0.0-20261210021432-8278c22f72ca
export PATH="$(go env GOPATH)/bin:$PATH"
gomobile init
mkdir -p assets data
bash gen_assets.sh download
cp -v data/*.dat assets/
go mod tidy
gomobile bind -v -androidapi 24 -trimpath -ldflags='-s -w -buildid= -checklinkname=0' ./
test -s libv2ray.aar
mkdir -p "$GITHUB_WORKSPACE/app/libs"
cp -v libv2ray.aar "$GITHUB_WORKSPACE/app/libs/libv2ray.aar"
