#!/system/bin/sh
if [ -f /data/local/tmp/midex.jar ]; then
    chmod 444 /data/local/tmp/midex.jar 2>/dev/null
    CLASSPATH=/data/local/tmp/midex.jar app_process /data/local/tmp com.midex.daemon.MidexDaemon --stop >/dev/null 2>&1 || true
fi
am broadcast -a com.midex.daemon.SHUTDOWN >/dev/null 2>&1
sleep 1
for p in $(pgrep -f "com\.midex\.daemon\.MidexDaemon|com\.extbridge\.daemon\.ExtBridge|ExtBridge"); do
    kill "$p" 2>/dev/null
done
sleep 1

appops set com.midex.app SYSTEM_ALERT_WINDOW allow 2>/dev/null
appops set com.midex.app POST_NOTIFICATION allow 2>/dev/null
appops set com.midex.app RUN_ANY_IN_BACKGROUND allow 2>/dev/null
pm grant com.midex.app android.permission.POST_NOTIFICATIONS 2>/dev/null
dumpsys deviceidle whitelist +com.midex.app >/dev/null 2>&1

export CLASSPATH=/data/local/tmp/midex.jar
chmod 444 "$CLASSPATH" 2>/dev/null
nohup app_process /data/local/tmp com.midex.daemon.MidexDaemon >/data/local/tmp/midex.log 2>&1 </dev/null &
sleep 2
cat /data/local/tmp/midex.log
