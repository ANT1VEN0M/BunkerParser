#!/usr/bin/env bash
set -euo pipefail

XRAY_VERSION="v26.11.9"
XRAY_DIR="$GITHUB_WORKSPACE/.xray-src"

if [ ! -d "$XRAY_DIR/.git" ]; then
  git clone --depth 1 --branch "$XRAY_VERSION" https://github.com/2dust/AndroidLibXrayLite.git "$XRAY_DIR"
fi
git -C "$XRAY_DIR" checkout --detach "$XRAY_VERSION"
git -C "$XRAY_DIR" apply "$GITHUB_WORKSPACE/patches/xray-configurable-timeout.patch"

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
