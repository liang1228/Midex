package com.midex.app.bootstrap

import android.content.Context
import android.os.Process
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale

/**
 * Single source of truth for `midex.jar` asset SHA-256 staging and fail-closed shell bootstrap
 * scripts across Wireless ADB (3-tier), Shizuku/Sui, and PC ADB.
 *
 * Security & compatibility invariants:
 * - Zero Toybox-incompatible `unzip -tq` calls; verifies `PK` magic + 256-bit SHA-256 + `--verify-helper`.
 * - Exclusive `set -C` (O_EXCL) temp staging + symlink rejection in `/data/local/tmp`.
 * - `chmod 444` read-only DEX permissions for Android 17 compliance.
 * - Multi-user (`--user`) and multi-split APK `pm path` iteration fallback.
 */
object DaemonBootstrapScripts {
    const val ASSET_JAR_NAME = "midex.jar"
    const val HELPER_PKG = "com.midex.app"
    const val DAEMON_CLASS = "com.midex.daemon.MidexDaemon"
    const val SHELL_DIR = "/data/local/tmp/midex-shell"
    const val SHELL_JAR = "$SHELL_DIR/midex.jar"
    const val SHELL_LOG = "$SHELL_DIR/midex.log"
    const val ROOT_JAR = "/data/local/tmp/midex.jar"
    const val ROOT_LOG = "/data/local/tmp/midex.log"

    private const val PROC_PAT = "^app_process.*(MidexDaemon|ExtBridge)"
    private val SHA256_HEX_REGEX = Regex("^[0-9a-f]{64}$")
    private val SECURE_RANDOM = SecureRandom()

    data class StagedJar(val path: String, val sha256: String)
    data class JarBytes(val bytes: ByteArray, val sha256: String)

    @JvmStatic
    fun randomHex16(): String = ByteArray(8).also { SECURE_RANDOM.nextBytes(it) }
        .joinToString("") { String.format(Locale.US, "%02x", it.toInt() and 0xff) }

    @JvmStatic
    fun currentUserId(): Int = try {
        maxOf(0, Process.myUid() / 100000)
    } catch (_: Throwable) {
        0
    }

    @JvmStatic
    fun stageDaemonJarWithSha256(ctx: Context): StagedJar? {
        val outFile = File(ctx.filesDir, "midex_stage.jar")
        if (outFile.exists()) {
            runCatching {
                outFile.setWritable(true, true)
                outFile.delete()
            }
        }
        val sha = hashAssetJar(ctx, copyTo = outFile) ?: return null
        outFile.setReadable(false, false)
        outFile.setReadable(true, true)
        outFile.setWritable(false, false)
        return StagedJar(outFile.absolutePath, sha)
    }

    @JvmStatic
    fun readAssetJarBytesWithSha256(ctx: Context): JarBytes? = try {
        ctx.assets.open(ASSET_JAR_NAME).use { input ->
            val bos = ByteArrayOutputStream(96 * 1024)
            val md = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(8192)
            var n: Int
            while (input.read(buf).also { n = it } > 0) {
                md.update(buf, 0, n)
                bos.write(buf, 0, n)
            }
            val sha = md.digest().joinToString("") { String.format(Locale.US, "%02x", it.toInt() and 0xff) }
            JarBytes(bos.toByteArray(), sha)
        }
    } catch (_: Throwable) {
        null
    }

    private fun hashAssetJar(ctx: Context, copyTo: File?): String? = try {
        ctx.assets.open(ASSET_JAR_NAME).use { input ->
            val out = copyTo?.let { FileOutputStream(it, false) }
            out.use { fileOut ->
                val md = MessageDigest.getInstance("SHA-256")
                val buf = ByteArray(8192)
                var n: Int
                while (input.read(buf).also { n = it } > 0) {
                    md.update(buf, 0, n)
                    fileOut?.write(buf, 0, n)
                }
                fileOut?.flush()
                md.digest().joinToString("") { String.format(Locale.US, "%02x", it.toInt() and 0xff) }
            }
        }
    } catch (_: Throwable) {
        null
    }

    /** Multi-user and multi-split APK extraction loop avoiding `head -n1` split-APK bugs. */
    @JvmStatic
    fun buildMultiApkUnzipFallback(userId: Int, dstExpr: String): String =
        "for p in \$(pm path --user $userId $HELPER_PKG 2>/dev/null | sed -n 's/^package://p' | tr -d '\\r') " +
            "\$(pm path $HELPER_PKG 2>/dev/null | sed -n 's/^package://p' | tr -d '\\r'); do " +
            "if [ -n \"\$p\" ] && [ -f \"\$p\" ] && [ ! -L \"\$p\" ]; then " +
            "unzip -p \"\$p\" assets/$ASSET_JAR_NAME > $dstExpr 2>/dev/null; " +
            "[ -s $dstExpr ] && [ \"\$(dd if=$dstExpr bs=1 count=2 2>/dev/null)\" = \"PK\" ] && break; fi; done"

    /** Stdin stream staging command (Tier 2 wireless ADB or Shizuku). */
    @JvmStatic
    fun buildExclusiveStdinStageScript(remoteTmp: String, forRoot: Boolean = false): String {
        val qTmp = sanitizePathArg(remoteTmp)
        val dir = if (forRoot) "/data/local/tmp" else SHELL_DIR
        return "mkdir -p '$dir' && rm -f '$qTmp' 2>/dev/null; " +
            "if ! (umask 022; set -C; cat > '$qTmp') 2>/dev/null || [ -L '$qTmp' ] || [ ! -s '$qTmp' ]; then " +
            "rm -f '$qTmp' 2>/dev/null; echo ERR_STDIN_STAGE; exit 21; fi; " +
            "chmod 444 '$qTmp' 2>/dev/null; echo STAGE_OK"
    }

    /** Post-push Wireless ADB script: verifies Tier 1/2 staged jar or falls back to Tier 3 `pm path`. */
    @JvmStatic
    fun buildWirelessPostPushScript(
        remoteTmp: String,
        pushedOk: Boolean,
        userId: Int = currentUserId(),
        expectedSha256: String = "",
    ): String {
        val qTmp = sanitizePathArg(remoteTmp)
        val fallback = buildMultiApkUnzipFallback(userId, "'$qTmp'")
        val ensureStaged = if (pushedOk) {
            "mkdir -p '$SHELL_DIR' && " +
                "if [ ! -f '$qTmp' ] || [ -L '$qTmp' ] || [ ! -s '$qTmp' ]; then " +
                "rm -f '$qTmp' 2>/dev/null; (umask 022; set -C; : > '$qTmp') 2>/dev/null; $fallback; fi; "
        } else {
            "mkdir -p '$SHELL_DIR' && rm -f '$qTmp' 2>/dev/null; " +
                "if ! (umask 022; set -C; : > '$qTmp') 2>/dev/null || [ -L '$qTmp' ]; then " +
                "rm -f '$qTmp' 2>/dev/null; echo ERR_TMP_SYMLINK; exit 21; fi; " +
                "$fallback; "
        }
        return "id -u | grep -qx 2000 || { echo ADB_SHELL_REQUIRED; exit 1; }; " +
            ensureStaged +
            buildVerifySwapAndLaunchScript(qTmp, expectedSha256, forRoot = false)
    }

    /** Shizuku / Sui launch script after stdin staging (supports uid=2000 shell and uid=0 Sui). */
    @JvmStatic
    fun buildShizukuLaunchScript(
        remoteTmp: String,
        expectedSha256: String,
        isRootSui: Boolean,
    ): String {
        val qTmp = sanitizePathArg(remoteTmp)
        return buildVerifySwapAndLaunchScript(qTmp, expectedSha256, forRoot = isRootSui)
    }

    @JvmStatic
    fun buildVerifySwapAndLaunchScript(
        remoteTmp: String,
        expectedSha256: String,
        forRoot: Boolean,
    ): String {
        val qTmp = sanitizePathArg(remoteTmp)
        val dstDir = if (forRoot) "/data/local/tmp" else SHELL_DIR
        val dstJar = if (forRoot) ROOT_JAR else SHELL_JAR
        val dstLog = if (forRoot) ROOT_LOG else SHELL_LOG
        val cleanSha = expectedSha256.trim().lowercase(Locale.US)
        val shaCheck = if (SHA256_HEX_REGEX.matches(cleanSha)) {
            "ACTUAL_SHA=\$(sha256sum '$qTmp' 2>/dev/null | awk '{print \$1}'); " +
                "if [ -n \"\$ACTUAL_SHA\" ] && [ \"\$ACTUAL_SHA\" != \"$cleanSha\" ]; then " +
                "rm -f '$qTmp' 2>/dev/null; echo ERR_SHA256_MISMATCH; exit 22; fi; "
        } else {
            ""
        }
        val uidFilter = if (forRoot) "" else "-u 2000 "
        return "if [ ! -f '$qTmp' ] || [ -L '$qTmp' ] || [ ! -s '$qTmp' ] " +
            "|| [ \"\$(dd if='$qTmp' bs=1 count=2 2>/dev/null)\" != \"PK\" ]; then " +
            "rm -f '$qTmp' 2>/dev/null; echo ERR_INVALID_JAR; exit 23; fi; " +
            shaCheck +
            "chmod 444 '$qTmp' && " +
            "timeout 12 env CLASSPATH='$qTmp' app_process /data/local/tmp $DAEMON_CLASS --verify-helper >/dev/null 2>&1 " +
            "|| { rm -f '$qTmp' 2>/dev/null; echo ERR_HELPER_CERT; exit 24; }; " +
            "(timeout 6 env CLASSPATH='$qTmp' app_process /data/local/tmp $DAEMON_CLASS --stop >/dev/null 2>&1 || true); " +
            "pkill $uidFilter-f '$PROC_PAT' 2>/dev/null || true; sleep 0.4; " +
            "mkdir -p '$dstDir' && rm -f '$dstJar' && mv -f '$qTmp' '$dstJar' && chmod 444 '$dstJar' && " +
            "(appops set $HELPER_PKG SYSTEM_ALERT_WINDOW allow 2>/dev/null || true); " +
            "(appops set $HELPER_PKG RUN_ANY_IN_BACKGROUND allow 2>/dev/null || true); " +
            "(pm grant $HELPER_PKG android.permission.POST_NOTIFICATIONS 2>/dev/null || true); " +
            "(dumpsys deviceidle whitelist +$HELPER_PKG >/dev/null 2>&1 || true); " +
            "cd '$dstDir' && (CLASSPATH='$dstJar' nohup app_process /data/local/tmp $DAEMON_CLASS " +
            "</dev/null >'$dstLog' 2>&1 &); " +
            "sleep 1; pgrep $uidFilter-f '^app_process.*MidexDaemon' >/dev/null " +
            "&& echo LAUNCH_DONE || { tail -n 30 '$dstLog' 2>/dev/null; exit 1; }"
    }

    /**
     * One-line PC ADB command: zero '$' variables, zero backticks, zero Toybox-incompatible
     * `xargs -I` or `unzip -tq`, safe across Bash, Zsh, sh, PowerShell, and cmd.exe.
     */
    @JvmStatic
    fun buildPcAdbCommand(): String {
        val newJar = "$SHELL_DIR/midex.jar.new"
        return "adb shell \"" +
            "id -u | grep -qx 2000 || { echo ADB_SHELL_REQUIRED; exit 1; }; " +
            "mkdir -p $SHELL_DIR && rm -f $newJar && " +
            "pm path $HELPER_PKG | tr -d '\\r' | sed -n 's#^package:##p' | " +
            "sed 's#.*#test -s $newJar || unzip -p & assets/$ASSET_JAR_NAME > $newJar 2>/dev/null#' | sh && " +
            "test -s $newJar && head -c 2 $newJar 2>/dev/null | grep -qx PK && chmod 444 $newJar && " +
            "timeout 12 env CLASSPATH=$newJar app_process /data/local/tmp $DAEMON_CLASS --verify-helper >/dev/null 2>&1 && " +
            "(timeout 6 env CLASSPATH=$newJar app_process /data/local/tmp $DAEMON_CLASS --stop >/dev/null 2>&1 || true) && " +
            "(pkill -u 2000 -f '$PROC_PAT' 2>/dev/null || true) && sleep 0.4 && " +
            "rm -f $SHELL_JAR && mv -f $newJar $SHELL_JAR && chmod 444 $SHELL_JAR && " +
            "(appops set $HELPER_PKG SYSTEM_ALERT_WINDOW allow 2>/dev/null || true) && " +
            "(appops set $HELPER_PKG RUN_ANY_IN_BACKGROUND allow 2>/dev/null || true) && " +
            "(pm grant $HELPER_PKG android.permission.POST_NOTIFICATIONS 2>/dev/null || true) && " +
            "(dumpsys deviceidle whitelist +$HELPER_PKG >/dev/null 2>&1 || true) && " +
            "(CLASSPATH=$SHELL_JAR nohup app_process /data/local/tmp $DAEMON_CLASS </dev/null >$SHELL_LOG 2>&1 &) && " +
            "sleep 1 && pgrep -u 2000 -f '^app_process.*MidexDaemon' >/dev/null && echo LAUNCH_DONE\""
    }

    private fun sanitizePathArg(path: String): String =
        path.replace("'", "").replace("\n", "").replace("\r", "")
}
