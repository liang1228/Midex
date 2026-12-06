#!/usr/bin/env bash
# Compose/Miuix build; requires JDK 21 and the Android SDK.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")" && pwd)"
cd "$ROOT"
JAVA_BIN="${JAVA_HOME:+$JAVA_HOME/bin/}"
TASK=":helper:exportDebug"
ARGS=()
for arg in "$@"; do
    if [ "$arg" = "--release" ]; then
        TASK=":helper:exportRelease"
    else
        ARGS+=("$arg")
    fi
done
if [ "$TASK" = ":helper:exportDebug" ] && [ ! -f .extbridge-debug.keystore ]; then
    "${JAVA_BIN}keytool" -genkeypair -keystore .extbridge-debug.keystore -storetype PKCS12 \
        -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 \
        -storepass android -keypass android -dname "CN=ExtBridge Debug,O=ExtBridge,C=US"
fi
# On ARM64, supply an executable aapt2 wrapper via -Pandroid.aapt2FromMavenOverride=/path/to/aapt2.
bash ./gradlew "$TASK" "${ARGS[@]}"
if [ "$TASK" = ":helper:exportRelease" ]; then
    if [ -f "$ROOT/build/out/midex-release.apk" ]; then
        printf 'APK: %s/build/out/midex-release.apk\n' "$ROOT"
    else
        printf 'APK: %s/build/out/midex-release-unsigned.apk\n' "$ROOT"
    fi
else
    printf 'APK: %s/build/out/midex.apk\n' "$ROOT"
fi
printf 'Daemon: %s/build/out/midex.jar\n' "$ROOT"
