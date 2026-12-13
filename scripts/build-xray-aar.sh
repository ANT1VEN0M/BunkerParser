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
p.write_text(s)
PY

grep -nE 'WithTimeout|TLSHandshakeTimeout|Timeout:|attempts =' libv2ray_utils.go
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
