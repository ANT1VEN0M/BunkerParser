#!/usr/bin/env bash
set -euo pipefail

XRAY_VERSION="v26.11.9"
XRAY_DIR="$GITHUB_WORKSPACE/.xray-src"

if [ ! -d "$XRAY_DIR/.git" ]; then
  git clone --depth 1 --branch "$XRAY_VERSION" https://github.com/2dust/AndroidLibXrayLite.git "$XRAY_DIR"
fi
git -C "$XRAY_DIR" checkout --detach "$XRAY_VERSION"

python3 - "$XRAY_DIR/libv2ray_utils.go" <<'PY'
from pathlib import Path
import sys

path = Path(sys.argv[1])
source = path.read_text()
old_signature = 'func MeasureOutboundDelay(ConfigureFileContent string, url string) (int64, error) {'
new_signature = 'func MeasureOutboundDelay(ConfigureFileContent string, url string, timeoutMs int64) (int64, error) {'
if source.count(old_signature) != 1:
    raise SystemExit("Unexpected Xray MeasureOutboundDelay signature")
source = source.replace(old_signature, new_signature)
old_return = 'return measureInstDelay(context.Background(), inst, url)'
new_return = 'return measureInstDelayWithOptions(context.Background(), inst, url, time.Duration(timeoutMs)*time.Millisecond, 1)'
if source.count(old_return) != 1:
    raise SystemExit("Unexpected Xray outbound delay call")
source = source.replace(old_return, new_return)
old_function = '''func measureInstDelay(ctx context.Context, inst *core.Instance, url string) (int64, error) {
	if inst == nil {'''
new_function = '''func measureInstDelay(ctx context.Context, inst *core.Instance, url string) (int64, error) {
	return measureInstDelayWithOptions(ctx, inst, url, 12*time.Second, 2)
}

// measureInstDelayWithOptions allows the scanner to use a short timeout and one attempt.
func measureInstDelayWithOptions(ctx context.Context, inst *core.Instance, url string, timeout time.Duration, attempts int) (int64, error) {
	if inst == nil {'''
if source.count(old_function) != 1:
    raise SystemExit("Unexpected Xray measureInstDelay function")
source = source.replace(old_function, new_function)
if source.count('TLSHandshakeTimeout: 6 * time.Second,') != 1:
    raise SystemExit("Unexpected Xray TLS timeout")
source = source.replace('TLSHandshakeTimeout: 6 * time.Second,', 'TLSHandshakeTimeout: timeout,')
if source.count('Timeout:   12 * time.Second,') != 1:
    raise SystemExit("Unexpected Xray HTTP timeout")
source = source.replace('Timeout:   12 * time.Second,', 'Timeout:   timeout,')
if source.count('const attempts = 2') != 1:
    raise SystemExit("Unexpected Xray attempts declaration")
source = source.replace('const attempts = 2', '')
path.write_text(source)
PY

cd "$XRAY_DIR"
mkdir -p assets data
bash gen_assets.sh download
cp -v data/*.dat assets/
gomobile init
go mod tidy
gomobile bind -v -androidapi 24 -trimpath -ldflags='-s -w -buildid= -checklinkname=0' ./

mkdir -p "$GITHUB_WORKSPACE/app/libs"
cp libv2ray.aar "$GITHUB_WORKSPACE/app/libs/libv2ray.aar"
echo "Built patched libv2ray.aar from ${XRAY_VERSION} with configurable one-attempt timeout."
