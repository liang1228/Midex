package com.midex.app.diagnostics

import java.util.Locale

/**
 * Pure-JVM diagnostic log sanitizer: redacts local filesystem user directories, auth tokens,
 * ADB pairing codes, Wi-Fi credentials, MAC addresses, and private LAN IP octets before export.
 */
object DiagnosticSanitizer {
    const val DEFAULT_MAX_HELPER_ENTRIES = 250
    const val DEFAULT_MAX_DAEMON_LINES = 250

    private val USER_HOME_PATH_REGEX = Regex("""(/(?:Users|home)/)([^/\s"'`]+)""")
    private val ANDROID_STORAGE_PATH_REGEX = Regex("""(/storage/emulated/)\d+""")
    private val ANDROID_DATA_USER_REGEX = Regex("""(/data/user/)\d+""")
    private val BEARER_TOKEN_REGEX = Regex("""(?i)\b(Bearer\s+)[A-Za-z0-9._~+/=-]{6,}""")
    private val SENTRY_TOKEN_REGEX = Regex("""\bsntry[a-zA-Z0-9_-]{8,}\b""")
    private val GITHUB_TOKEN_REGEX = Regex("""\b(?:gh[pousr]_[A-Za-z0-9_]{10,}|github_pat_[A-Za-z0-9_]{10,})\b""")
    private val KEY_VALUE_SECRET_REGEX = Regex(
        """(?i)\b(token|auth_?token|access_?token|secret|password|passwd|psk|api_?key|authorization|pairing_?code|ssid)\b(\s*[:=]\s*)([^\s,;"'&}\]]+)""",
    )
    private val ADB_PAIR_COMMAND_REGEX = Regex("""(?i)\b(adb\s+pair\s+\S+\s+)(\d{6})\b""")
    private val PAIR_CODE_CN_REGEX = Regex("""(配对码\s*[:：]?\s*)(\d{6})""")
    private val MAC_ADDR_REGEX = Regex("""(?i)\b[0-9a-f]{2}(?::[0-9a-f]{2}){5}\b""")
    private val LAN_IP_192_REGEX = Regex("""\b(192\.168)\.\d{1,3}\.\d{1,3}\b""")
    private val LAN_IP_10_REGEX = Regex("""\b(10)\.\d{1,3}\.\d{1,3}\.\d{1,3}\b""")
    private val LAN_IP_172_REGEX = Regex("""\b(172\.(?:1[6-9]|2\d|3[01]))\.\d{1,3}\.\d{1,3}\b""")

    @JvmStatic
    fun sanitizeText(raw: String): String {
        if (raw.isEmpty()) return raw
        var out = raw
        out = USER_HOME_PATH_REGEX.replace(out, "$1<redacted>")
        out = ANDROID_STORAGE_PATH_REGEX.replace(out, "$1<user>")
        out = ANDROID_DATA_USER_REGEX.replace(out, "$1<uid>")
        out = BEARER_TOKEN_REGEX.replace(out, "$1<redacted>")
        out = SENTRY_TOKEN_REGEX.replace(out, "<redacted_sentry_token>")
        out = GITHUB_TOKEN_REGEX.replace(out, "<redacted_gh_token>")
        out = ADB_PAIR_COMMAND_REGEX.replace(out, "$1<redacted_pin>")
        out = PAIR_CODE_CN_REGEX.replace(out, "$1<redacted_pin>")
        out = KEY_VALUE_SECRET_REGEX.replace(out) { m ->
            "${m.groupValues[1]}${m.groupValues[2]}<redacted>"
        }
        out = MAC_ADDR_REGEX.replace(out, "<redacted_mac>")
        out = LAN_IP_192_REGEX.replace(out, "$1.*.*")
        out = LAN_IP_10_REGEX.replace(out, "$1.*.*.*")
        out = LAN_IP_172_REGEX.replace(out, "$1.*.*")
        return out
    }

    fun buildSanitizedReport(
        appVersion: String,
        deviceSummary: String,
        runtimeSummary: String,
        displaySummary: String,
        helperEntries: List<MidexLogEntry>,
        daemonLogText: String,
        generatedAtText: String,
        maxHelperEntries: Int = DEFAULT_MAX_HELPER_ENTRIES,
        maxDaemonLines: Int = DEFAULT_MAX_DAEMON_LINES,
    ): String {
        val recentHelper = if (helperEntries.size > maxHelperEntries) {
            helperEntries.takeLast(maxHelperEntries)
        } else {
            helperEntries
        }
        val daemonLines = daemonLogText.lineSequence()
            .map { it.trimEnd() }
            .filter { it.isNotBlank() }
            .toList()
        val recentDaemon = if (daemonLines.size > maxDaemonLines) {
            daemonLines.takeLast(maxDaemonLines)
        } else {
            daemonLines
        }

        val raw = buildString {
            appendLine("=== Midex 脱敏诊断报告 ===")
            appendLine("生成时间: $generatedAtText")
            appendLine("应用版本: $appVersion")
            appendLine("设备信息: $deviceSummary")
            appendLine("后台状态: $runtimeSummary")
            appendLine("显示状态: $displaySummary")
            appendLine()
            appendLine("--- 应用日志 (${recentHelper.size} 条) ---")
            if (recentHelper.isEmpty()) {
                appendLine("(暂无记录)")
            } else {
                for (entry in recentHelper) {
                    appendLine(entry.formatLine())
                }
            }
            appendLine()
            appendLine("--- 守护进程日志 (${recentDaemon.size} 行) ---")
            if (recentDaemon.isEmpty()) {
                appendLine("(守护进程未连接或暂无输出)")
            } else {
                for (line in recentDaemon) {
                    appendLine(line)
                }
            }
        }
        return sanitizeText(raw)
    }

    fun filterEntries(
        entries: List<MidexLogEntry>,
        minLevel: MidexLogLevel?,
        query: String,
    ): List<MidexLogEntry> {
        val q = query.trim().lowercase(Locale.ROOT)
        return entries.filter { entry ->
            val levelOk = minLevel == null || entry.level.severity >= minLevel.severity
            if (!levelOk) return@filter false
            if (q.isEmpty()) return@filter true
            entry.tag.lowercase(Locale.ROOT).contains(q) ||
                entry.message.lowercase(Locale.ROOT).contains(q)
        }
    }
}
