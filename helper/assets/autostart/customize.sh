# KernelSU manager installer. Install the companion APK first.
[ "$API" -ge 33 ] || abort "Android 13 or newer is required"
APK=$(pm path com.midex.app 2>/dev/null)
[ -n "$APK" ] || abort "Install the Midex APK first"
set_perm "$MODPATH/service.sh" 0 0 0755
set_perm "$MODPATH/midex.jar" 0 0 0644
touch "$MODPATH/skip_mount"
rm -f /data/adb/service.d/99-midex.sh /data/adb/service.d/99-extbridge.sh
if [ -d /data/adb/modules/extbridge_autostart ]; then touch /data/adb/modules/extbridge_autostart/disable; fi
ui_print "Midex plug-and-play module installed. Takes effect after reboot."
