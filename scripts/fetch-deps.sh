#!/usr/bin/env bash
# 下载不在 Maven 上的依赖，并校验 SHA-256
set -euo pipefail
cd "$(dirname "$0")/.."

version=2.0.4
sha=0a8a733aeec4da28f0a22375606ee1c7d8b9c7125babd707a9a0d4e3a3975087
target=app/libs/sherpa-onnx.aar

mkdir -p app/libs
if ! echo "$sha  $target" | sha256sum -c --status 2>/dev/null; then
  curl -fL --retry 5 -o "$target" \
    "https://github.com/k2-fsa/sherpa-onnx/releases/download/v$version/sherpa-onnx-static-link-onnxruntime-$version.aar"
fi
echo "$sha  $target" | sha256sum -c
