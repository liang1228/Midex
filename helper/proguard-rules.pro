# Midex Release R8 / ProGuard Rules

# Keep LSPosed / Xposed module entry points and hook targets
-keep class com.midex.lsposed.MidexModule { *; }
-keep class com.midex.refreshunlock.** { *; }
-keep class com.midex.daemon.** { *; }
-dontwarn de.robv.android.xposed.**

# Keep Android components & custom views referenced from XML/reflection
-keep class com.midex.app.BridgeProvider { *; }
-keep class com.midex.app.BridgeService { *; }
-keep class com.midex.app.NavAssistService { *; }
-keep class com.midex.app.ControlReceiver { *; }
-keep class com.midex.app.AdbPairingReceiver { *; }
-keep class com.midex.app.MainActivity { *; }
-keep class com.midex.app.LauncherActivity { *; }
-keep class com.midex.app.TouchpadActivity { *; }
-keep class com.midex.app.BridgeClient$* { *; }

# Keep native JNI declarations (libmidex_drm.so)
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}

# Keep Shizuku / Sui AIDL & reflection internals
-keep class rikka.shizuku.** { *; }
-keep class moe.shizuku.** { *; }
-dontwarn rikka.shizuku.**
-dontwarn moe.shizuku.**

# Keep AndroidX FileProvider and Quick Settings TileServices
-keep class androidx.core.content.FileProvider { *; }
-keep class com.midex.app.tiles.** { *; }

# Suppress warnings for Android hidden APIs invoked via reflection
-dontwarn android.os.ServiceManager
-dontwarn android.app.ActivityThread
-dontwarn android.app.IActivityManager
-dontwarn android.app.IActivityTaskManager
-dontwarn android.view.IWindowManager
-dontwarn android.hardware.input.IInputManager
-dontwarn com.android.server.display.DisplayControl
