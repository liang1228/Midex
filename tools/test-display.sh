#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
classes=$(mktemp -d)
trap 'rm -rf "$classes"' EXIT
contracts=tools/xring-mode-unlock/lsposed/shared/com/midex/refreshunlock

"${JAVA_HOME:+$JAVA_HOME/bin/}javac" --release 11 -encoding UTF-8 -d "$classes" \
    bridge/src/com/midex/daemon/ExternalModeVerification.java \
    bridge/tests/com/midex/daemon/ExternalModeVerificationTest.java \
    "$contracts"/{ModeOverrideGuard,RefreshUnlockContract,WindowDecorationContract,LockscreenCastContract}.java \
    tools/xring-mode-unlock/lsposed/test/com/midex/refreshunlock/ModeOverrideGuardTest.java \
    tools/xring-mode-unlock/lsposed/test/com/midex/refreshunlock/LockscreenCastContractTest.java \
    helper/src/com/midex/app/RefreshCapabilities.java \
    tools/refresh-extension-tests/RefreshCapabilitiesTest.java

java_bin="${JAVA_HOME:+$JAVA_HOME/bin/}java"
"$java_bin" -cp "$classes" com.midex.daemon.ExternalModeVerificationTest
"$java_bin" -cp "$classes" com.midex.refreshunlock.ModeOverrideGuardTest
"$java_bin" -cp "$classes" com.midex.refreshunlock.LockscreenCastContractTest
"$java_bin" -cp "$classes" RefreshCapabilitiesTest
