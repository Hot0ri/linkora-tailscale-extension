#!/usr/bin/env bash
set -euo pipefail

# Release smoke test: signed extension APK + host-signer harness bind/request.
# Requires the release signing env used by :app:assembleRelease, plus a phone
# reachable through adb. The harness is signed with the Linkora host keystore
# (default ~/.android/debug.keystore) so the release host-signer pin accepts it.
cd "$(dirname "$0")/.."
export JAVA_HOME="${JAVA_HOME:-$HOME/.jdks/jdk-17}"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
ADB="$ANDROID_HOME/platform-tools/adb"

./gradlew :contract:testDebugUnitTest :app:testDebugUnitTest :app:lintDebug \
  :app:assembleRelease :smoke:assembleDebug

"$ADB" install -r app/build/outputs/apk/release/app-release.apk
"$ADB" install -r smoke/build/outputs/apk/debug/smoke-debug.apk
"$ADB" logcat -c
# Some OEMs (Transsion AutoStart Limit) refuse to launch a background
# extension process for bindService. Warm it through its exported activity,
# the same screen Linkora opens from Publish/Extensions, then bind.
"$ADB" shell am start -n dev.hot0ri.linkora.extension.tailscale/.TailscaleActivity
sleep 3
"$ADB" logcat -c
"$ADB" shell am force-stop dev.hot0ri.linkora.smoke || true
"$ADB" shell am start -n dev.hot0ri.linkora.smoke/.SmokeActivity

for _ in $(seq 1 30); do
  if "$ADB" logcat -d -s LinkoraSmoke:I | grep -q "LINKORA_SMOKE_PASS"; then
    "$ADB" logcat -d -s LinkoraSmoke:I | grep "LINKORA_SMOKE_PASS" | tail -1
    exit 0
  fi
  if "$ADB" logcat -d -s LinkoraSmoke:E | grep -q "LINKORA_SMOKE_FAIL"; then
    "$ADB" logcat -d -s LinkoraSmoke:E | grep "LINKORA_SMOKE_FAIL" | tail -1
    exit 1
  fi
  sleep 1
done

echo "LINKORA_SMOKE_FAIL timeout waiting for harness result" >&2
"$ADB" logcat -d -s LinkoraSmoke:I LinkoraSmoke:E | tail -20 >&2 || true
exit 1
