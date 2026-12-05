#!/usr/bin/env bash
set -euo pipefail

# Builds app/libs/tsnetbridge.aar from go/tsnetbridge using gomobile.
# Requires: Go, gomobile, JDK 17, Android SDK + NDK.
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
export ANDROID_NDK_HOME="${ANDROID_NDK_HOME:-$(ls -d "$ANDROID_HOME"/ndk/* 2>/dev/null | sort -V | tail -1)}"
export JAVA_HOME="${JAVA_HOME:-$HOME/.jdks/jdk-17}"
export PATH="$JAVA_HOME/bin:$HOME/go/bin:$HOME/.local/go/bin:/usr/local/go/bin:$PATH"

command -v go >/dev/null || { echo "go not found in PATH" >&2; exit 1; }
command -v gomobile >/dev/null || { echo "gomobile not found; run: go install golang.org/x/mobile/cmd/gomobile@latest" >&2; exit 1; }
[ -n "$ANDROID_NDK_HOME" ] || { echo "Android NDK not found under $ANDROID_HOME/ndk" >&2; exit 1; }

mkdir -p "$ROOT/app/libs"
cd "$ROOT/go/tsnetbridge"
go get -tool golang.org/x/mobile/cmd/gobind
go mod tidy
gomobile bind \
  -target=android/arm64,android/arm \
  -androidapi 26 \
  -o "$ROOT/app/libs/tsnetbridge.aar" \
  .
ls -lh "$ROOT/app/libs/tsnetbridge.aar"
