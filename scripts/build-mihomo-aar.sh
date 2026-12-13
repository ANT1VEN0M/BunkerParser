#!/usr/bin/env bash
set -euo pipefail

# Rebuild the pinned libmihomo-android wrapper with one deliberate probe change:
# Mihomo URLTest uses HEAD upstream, while Bunker Parser's Xray checker uses GET.
# The same Mihomo core, bridge ABI and proxy adapters are retained; only the
# HTTP method used by URLTest is changed to GET.

WRAPPER_REPO="https://github.com/oviron/libmihomo-android.git"
WRAPPER_COMMIT="a1271ad28824fc52d5d22c29cb8f28278d06153d" # v0.3.18
WRAPPER_DIR="${RUNNER_TEMP:-/tmp}/bunker-libmihomo-android"
CORE_DIR="$WRAPPER_DIR/src/main/jni/core"
APP_LIBS="${GITHUB_WORKSPACE:-$PWD}/app/libs"
ANDROID_NDK_PATH="${ANDROID_HOME:?ANDROID_HOME is required}/ndk/28.0.13004108"

rm -rf "$WRAPPER_DIR"
git clone --filter=blob:none "$WRAPPER_REPO" "$WRAPPER_DIR"
git -C "$WRAPPER_DIR" checkout --detach "$WRAPPER_COMMIT"

cd "$CORE_DIR"
MIHOMO_VERSION="$(go list -m -f '{{.Version}}' github.com/metacubex/mihomo)"
test "$MIHOMO_VERSION" = "v1.19.34"
go mod download "github.com/metacubex/mihomo@$MIHOMO_VERSION"
MIHOMO_DIR="$(go env GOPATH)/pkg/mod/github.com/metacubex/mihomo@$MIHOMO_VERSION"
ADAPTER_FILE="$MIHOMO_DIR/adapter/adapter.go"
test -f "$ADAPTER_FILE"
chmod -R u+w "$MIHOMO_DIR"

python3 - "$ADAPTER_FILE" <<'PY'
from pathlib import Path
import sys

path = Path(sys.argv[1])
source = path.read_text()
old = "http.NewRequest(http.MethodHead, url, nil)"
new = "http.NewRequest(http.MethodGet, url, nil)"
count = source.count(old)
if count != 1:
    raise SystemExit(f"Expected exactly one Mihomo HEAD URLTest call, found {count}")
path.write_text(source.replace(old, new, 1))
PY

grep -Fq 'http.NewRequest(http.MethodGet, url, nil)' "$ADAPTER_FILE"
if grep -Fq 'http.NewRequest(http.MethodHead, url, nil)' "$ADAPTER_FILE"; then
  echo "::error::Mihomo URLTest still contains the original HEAD request"
  exit 1
fi

echo "Patched Mihomo URLTest: HEAD -> GET"
echo "Wrapper commit: $WRAPPER_COMMIT"
echo "Mihomo core: $MIHOMO_VERSION"

cd "$WRAPPER_DIR"
chmod +x build-native.sh gradlew
export ANDROID_NDK="$ANDROID_NDK_PATH"
ABIS="arm64-v8a armeabi-v7a x86_64" ./build-native.sh

./gradlew assembleRelease --no-daemon -Dorg.gradle.jvmargs="-Xmx4096m"
AAR="$(find build/outputs/aar -maxdepth 1 -type f -name '*.aar' -print -quit)"
test -n "$AAR" && test -s "$AAR"

mkdir -p "$APP_LIBS"
cp "$AAR" "$APP_LIBS/libmihomo-android-v0.3.18-bunker-get.aar"
sha256sum "$APP_LIBS/libmihomo-android-v0.3.18-bunker-get.aar"
ls -lh "$APP_LIBS/libmihomo-android-v0.3.18-bunker-get.aar"
