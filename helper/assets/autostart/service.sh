#!/system/bin/sh
# KernelSU/Magisk late_start service; the daemon's DisplayListener handles hotplug.
MODDIR=${0%/*}
if [ -f "$MODDIR/disable" ] || [ -f "$MODDIR/remove" ]; then exit 0; fi
attempt=0
until [ "$(getprop sys.boot_completed)" = 1 ]; do
    attempt=$((attempt + 1))
    [ "$attempt" -lt 90 ] || exit 1
    sleep 2
done
if [ -f "$MODDIR/disable" ] || [ -f "$MODDIR/remove" ]; then exit 0; fi
[ "$(getprop midex.lsposed)" = 1 ] && exit 0
# Refresh from the installed APK (supporting split APKs) on boot so updates never keep old daemon code.
EXTRACTED=0
rm -f "$MODDIR/midex.jar.tmp"
for line in $(pm path com.midex.app 2>/dev/null); do
    apk=${line#package:}
    [ -f "$apk" ] || continue
    if unzip -p "$apk" assets/midex.jar > "$MODDIR/midex.jar.tmp" 2>/dev/null && [ -s "$MODDIR/midex.jar.tmp" ]; then
        EXTRACTED=1
        break
    fi
    rm -f "$MODDIR/midex.jar.tmp"
done
[ "$EXTRACTED" = 1 ] || exit 1
chmod 444 "$MODDIR/midex.jar.tmp"
if ! CLASSPATH="$MODDIR/midex.jar.tmp" app_process /data/local/tmp com.midex.daemon.MidexDaemon --verify-helper >/dev/null 2>&1; then
    rm -f "$MODDIR/midex.jar.tmp"
    exit 1
fi
mv -f "$MODDIR/midex.jar.tmp" "$MODDIR/midex.jar" || exit 1
chmod 444 "$MODDIR/midex.jar"
PID=$(cat /data/local/tmp/midex.pid 2>/dev/null)
case "$PID" in
    ''|*[!0-9]*) ;;
    *) if [ -r "/proc/$PID/cmdline" ] && tr '\000' '\n' < "/proc/$PID/cmdline" |
            grep -qx 'com.midex.daemon.MidexDaemon'; then exit 0; fi ;;
esac
# No shell watcher survives this launch. The socket singleton also covers concurrent starts.
cd /data/local/tmp || exit 1
CLASSPATH="$MODDIR/midex.jar" nohup app_process /data/local/tmp com.midex.daemon.MidexDaemon \
    </dev/null >>/data/local/tmp/midex.log 2>&1 &
