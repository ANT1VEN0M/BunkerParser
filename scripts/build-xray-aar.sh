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

# Add a batch API so one proxy node starts Xray only once for all service URLs.
if "func MeasureOutboundDelayMulti(" in s:
    raise SystemExit("MeasureOutboundDelayMulti already exists; refusing duplicate patch")
s += r'''

// MeasureOutboundDelayMulti reuses one Xray instance for all service URLs of a node.
// URLs are newline-separated to keep the gomobile API limited to primitive types.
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

    required := int(requiredSuccesses)
    if required < 1 {
        required = 1
    }
    if required > len(targets) {
        required = len(targets)
    }

    results := make([]string, len(targets))
    successes := 0
    for i, url := range targets {
        url = strings.TrimSpace(url)
        if url == "" {
            results[i] = "0"
            continue
        }

        ctx, cancel := context.WithTimeout(context.Background(), 2*time.Second)
        ping, probeErr := measureInstDelay(ctx, inst, url)
        cancel()

        if probeErr == nil && ping > 0 {
            results[i] = strconv.FormatInt(ping, 10)
            successes++
        } else {
            results[i] = "0"
        }
        if successes >= required {
            break
        }
    }
    return strings.Join(results, ",")
}
'''
p.write_text(s)

p.write_text(s)
PY

grep -nE 'WithTimeout|TLSHandshakeTimeout|Timeout:|attempts =|MeasureOutboundDelayMulti' libv2ray_utils.go
! grep -q '4\*time.Second' libv2ray_utils.go
! grep -q '4 \* time.Second' libv2ray_utils.go
! grep -q '4\*time.Second' libv2ray_utils.go
! grep -q '4 \* time.Second' libv2ray_utils.go

go install golang.org/x/mobile/cmd/gomobile@latest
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
