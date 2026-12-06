package com.midex.app.update

import java.net.URI
import java.util.Locale

/**
 * Pure-JVM GitHub Releases update parser, semver comparator, SHA-256 parser,
 * and HTTPS host allowlist validator for `liang1228/Midex`.
 */
object AppUpdateLogic {
    const val REPO_OWNER = "liang1228"
    const val REPO_NAME = "Midex"
    const val EXPECTED_PACKAGE_NAME = "com.midex.app"
    const val MIN_VALID_APK_BYTES = 100L * 1024L

    const val GITHUB_LATEST_API = "https://api.github.com/repos/$REPO_OWNER/$REPO_NAME/releases/latest"
    const val GITHUB_LATEST_HTML = "https://github.com/$REPO_OWNER/$REPO_NAME/releases/latest"
    const val GITHUB_RELEASES_PAGE = "https://github.com/$REPO_OWNER/$REPO_NAME/releases"

    private val ALLOWED_EXACT_HOSTS = setOf(
        "api.github.com",
        "github.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com",
        "github-releases.githubusercontent.com",
        "raw.githubusercontent.com",
        "gh-proxy.com",
        "ghfast.top",
    )

    private val SHA256_HEX_REGEX = Regex("""\b([0-9a-fA-F]{64})\b""")
    private val SAFE_TAG_REGEX = Regex("""^[A-Za-z0-9._-]{1,64}$""")

    enum class DownloadRoute(
        val key: String,
        val label: String,
        val summary: String,
        val proxyPrefix: String,
    ) {
        DIRECT("direct", "GitHub 直连", "直接从 GitHub 官方地址下载", ""),
        GH_PROXY("gh_proxy", "gh-proxy 镜像", "通过 gh-proxy.com 加速下载", "https://gh-proxy.com/"),
        GHFAST("ghfast", "ghfast 镜像", "通过 ghfast.top 加速下载", "https://ghfast.top/"),
        ;

        fun wrapUrl(originalUrl: String): String {
            val trimmed = originalUrl.trim()
            if (proxyPrefix.isEmpty()) return trimmed
            if (!trimmed.startsWith("https://")) return trimmed
            if (trimmed.startsWith(proxyPrefix)) return trimmed
            return proxyPrefix + trimmed
        }

        companion object {
            fun fromKey(key: String?): DownloadRoute =
                entries.firstOrNull { it.key == key } ?: DIRECT
        }
    }

    data class ReleaseInfo(
        val tagName: String,
        val versionName: String,
        val title: String,
        val releaseNotes: String,
        val htmlUrl: String,
        val publishedAt: String,
        val apkAssetName: String,
        val apkDownloadUrl: String,
        val apkSizeBytes: Long,
        val expectedSha256: String?,
        val sha256AssetUrl: String?,
    )

    fun isAllowedReleaseUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val uri = try {
            URI(url.trim())
        } catch (_: Throwable) {
            return false
        }
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return false
        if (scheme != "https") return false
        if (uri.userInfo != null) return false
        if (uri.port != -1 && uri.port != 443) return false
        val host = uri.host?.lowercase(Locale.ROOT)?.trimEnd('.') ?: return false
        if (host.isEmpty()) return false
        if (host in ALLOWED_EXACT_HOSTS) return true
        return host.endsWith(".githubusercontent.com")
    }

    fun normalizeVersion(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        return raw.trim().removePrefix("v").removePrefix("V")
    }

    fun isNewerVersion(remote: String?, current: String?): Boolean =
        compareVersions(remote, current) > 0

    /**
     * Compares two semantic version strings (`v1.2.3`, `1.2.3-rc.1`, `1.2.3+build`).
     * Returns > 0 if `a > b`, < 0 if `a < b`, 0 if equal.
     */
    fun compareVersions(a: String?, b: String?): Int {
        val pa = parseSemver(a)
        val pb = parseSemver(b)
        val maxLen = maxOf(pa.core.size, pb.core.size)
        for (i in 0 until maxLen) {
            val va = pa.core.getOrElse(i) { 0 }
            val vb = pb.core.getOrElse(i) { 0 }
            if (va != vb) return va.compareTo(vb)
        }
        val preA = pa.prerelease
        val preB = pb.prerelease
        if (preA == null && preB == null) return 0
        if (preA == null) return 1
        if (preB == null) return -1
        val maxPre = maxOf(preA.size, preB.size)
        for (i in 0 until maxPre) {
            if (i >= preA.size) return -1
            if (i >= preB.size) return 1
            val ta = preA[i]
            val tb = preB[i]
            val na = ta.toIntOrNull()
            val nb = tb.toIntOrNull()
            val cmp = when {
                na != null && nb != null -> na.compareTo(nb)
                na != null -> -1
                nb != null -> 1
                else -> ta.compareTo(tb)
            }
            if (cmp != 0) return cmp
        }
        return 0
    }

    private data class ParsedSemver(val core: List<Int>, val prerelease: List<String>?)

    private fun parseSemver(raw: String?): ParsedSemver {
        val clean = normalizeVersion(raw).substringBefore('+').trim()
        if (clean.isEmpty()) return ParsedSemver(listOf(0), null)
        val dashIdx = clean.indexOf('-')
        val corePart = if (dashIdx >= 0) clean.substring(0, dashIdx) else clean
        val prePart = if (dashIdx >= 0) clean.substring(dashIdx + 1) else null
        val coreNums = corePart.split('.').map { seg ->
            seg.takeWhile { it.isDigit() }.toIntOrNull() ?: 0
        }
        val preTokens = prePart?.takeIf { it.isNotBlank() }?.lowercase(Locale.ROOT)?.split('.', '-', '_')
            ?.filter { it.isNotEmpty() }
        return ParsedSemver(coreNums, preTokens)
    }

    fun parseSha256Digest(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val trimmed = raw.trim().removePrefix("sha256:").removePrefix("SHA256:").trim()
        return if (trimmed.length == 64 && trimmed.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
            trimmed.lowercase(Locale.ROOT)
        } else {
            null
        }
    }

    fun parseSha256Text(text: String?, expectedFileName: String? = null): String? {
        if (text.isNullOrBlank()) return null
        val lines = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        if (lines.isEmpty()) return null
        if (!expectedFileName.isNullOrBlank()) {
            val targetLower = expectedFileName.lowercase(Locale.ROOT)
            val matched = lines.firstOrNull { it.lowercase(Locale.ROOT).contains(targetLower) }
            if (matched != null) {
                SHA256_HEX_REGEX.find(matched)?.groupValues?.get(1)?.let { return it.lowercase(Locale.ROOT) }
            }
        }
        if (lines.size == 1) {
            parseSha256Digest(lines[0])?.let { return it }
            SHA256_HEX_REGEX.find(lines[0])?.groupValues?.get(1)?.let { return it.lowercase(Locale.ROOT) }
        }
        return null
    }

    fun parseLatestReleaseJson(json: String?): ReleaseInfo? {
        if (json.isNullOrBlank()) return null
        val root = try {
            MiniJsonParser(json).parseObject()
        } catch (_: Throwable) {
            return null
        } ?: return null

        if (root["draft"] as? Boolean == true) return null
        val tagName = (root["tag_name"] as? String)?.trim().orEmpty()
        if (tagName.isEmpty() || !SAFE_TAG_REGEX.matches(tagName)) return null
        val versionName = normalizeVersion(tagName)
        if (versionName.isEmpty()) return null

        val htmlUrl = (root["html_url"] as? String)?.trim()
            ?.takeIf { isAllowedReleaseUrl(it) }
            ?: "$GITHUB_RELEASES_PAGE/tag/$tagName"
        val title = (root["name"] as? String)?.trim().orEmpty().ifEmpty { tagName }
        val notes = (root["body"] as? String)?.trim().orEmpty()
        val publishedAt = (root["published_at"] as? String)?.trim().orEmpty()

        @Suppress("UNCHECKED_CAST")
        val rawAssets = root["assets"] as? List<Map<String, Any?>> ?: emptyList()

        data class AssetRow(
            val name: String,
            val url: String,
            val size: Long,
            val digest: String?,
        )

        val assets = rawAssets.mapNotNull { item ->
            val name = (item["name"] as? String)?.trim().orEmpty()
            val url = (item["browser_download_url"] as? String)?.trim().orEmpty()
            val size = (item["size"] as? Number)?.toLong() ?: 0L
            val digest = parseSha256Digest(item["digest"] as? String)
            if (name.isEmpty() || !isAllowedReleaseUrl(url)) null
            else AssetRow(name, url, size, digest)
        }

        val apkAsset = assets
            .filter { a ->
                val lower = a.name.lowercase(Locale.ROOT)
                lower.endsWith(".apk") && !lower.contains("unsigned")
            }
            .maxByOrNull { scoreApkAsset(it.name) }
            ?: return null

        val apkLower = apkAsset.name.lowercase(Locale.ROOT)
        val shaAsset = assets.firstOrNull { it.name.lowercase(Locale.ROOT) == "$apkLower.sha256" }
            ?: assets.firstOrNull { it.name.lowercase(Locale.ROOT).endsWith(".sha256") }
            ?: assets.firstOrNull { it.name.lowercase(Locale.ROOT).contains("sha256sum") }

        return ReleaseInfo(
            tagName = tagName,
            versionName = versionName,
            title = title,
            releaseNotes = notes,
            htmlUrl = htmlUrl,
            publishedAt = publishedAt,
            apkAssetName = apkAsset.name,
            apkDownloadUrl = apkAsset.url,
            apkSizeBytes = apkAsset.size,
            expectedSha256 = apkAsset.digest,
            sha256AssetUrl = shaAsset?.url,
        )
    }

    private fun scoreApkAsset(name: String): Int {
        val lower = name.lowercase(Locale.ROOT)
        var score = 0
        if (lower.startsWith("midex")) score += 50
        if (lower.contains("release")) score += 20
        if (!lower.contains("debug")) score += 15
        if (!lower.contains("refresh-unlock") && !lower.contains("lsposed")) score += 30
        if (lower.contains("arm64") || lower.contains("universal")) score += 5
        return score
    }

    /**
     * Fallback when GitHub API returns HTTP 403/429 rate-limit: extracts `tagName`
     * from the `https://github.com/<owner>/<repo>/releases/tag/<tag>` redirect location.
     */
    fun buildFallbackReleaseFromTagRedirect(redirectUrl: String?): ReleaseInfo? {
        if (!isAllowedReleaseUrl(redirectUrl)) return null
        val uri = try {
            URI(redirectUrl!!.trim())
        } catch (_: Throwable) {
            return null
        }
        val path = uri.path ?: return null
        val prefix = "/$REPO_OWNER/$REPO_NAME/releases/tag/"
        val idx = path.indexOf(prefix, ignoreCase = true)
        if (idx < 0) return null
        val tagName = path.substring(idx + prefix.length).substringBefore('/').trim()
        if (!SAFE_TAG_REGEX.matches(tagName)) return null
        val versionName = normalizeVersion(tagName)
        if (versionName.isEmpty()) return null

        val apkName = "midex-$tagName.apk"
        val baseDownload = "https://github.com/$REPO_OWNER/$REPO_NAME/releases/download/$tagName"
        return ReleaseInfo(
            tagName = tagName,
            versionName = versionName,
            title = "Midex $tagName",
            releaseNotes = "当前处于 GitHub API 限流降级模式，可点击「打开 Releases 页面」查看完整更新说明。",
            htmlUrl = "https://github.com/$REPO_OWNER/$REPO_NAME/releases/tag/$tagName",
            publishedAt = "",
            apkAssetName = apkName,
            apkDownloadUrl = "$baseDownload/$apkName",
            apkSizeBytes = 0L,
            expectedSha256 = null,
            sha256AssetUrl = "$baseDownload/$apkName.sha256",
        )
    }

    /**
     * Minimal pure-Kotlin RFC-8259 JSON parser (no Android `org.json` runtime dependency).
     */
    private class MiniJsonParser(private val src: String) {
        private var pos = 0

        fun parseObject(): Map<String, Any?>? {
            skipWs()
            if (pos >= src.length || src[pos] != '{') return null
            return readObject()
        }

        private fun readValue(): Any? {
            skipWs()
            if (pos >= src.length) throw IllegalArgumentException("Unexpected EOF")
            return when (src[pos]) {
                '{' -> readObject()
                '[' -> readArray()
                '"' -> readString()
                't' -> expectLiteral("true", true)
                'f' -> expectLiteral("false", false)
                'n' -> expectLiteral("null", null)
                '-', in '0'..'9' -> readNumber()
                else -> throw IllegalArgumentException("Unexpected char at $pos")
            }
        }

        private fun readObject(): Map<String, Any?> {
            pos++ // '{'
            val map = LinkedHashMap<String, Any?>()
            skipWs()
            if (pos < src.length && src[pos] == '}') {
                pos++
                return map
            }
            while (pos < src.length) {
                skipWs()
                val key = readString()
                skipWs()
                if (pos >= src.length || src[pos] != ':') throw IllegalArgumentException("Expected ':'")
                pos++
                val value = readValue()
                map[key] = value
                skipWs()
                if (pos < src.length && src[pos] == ',') {
                    pos++
                    continue
                }
                if (pos < src.length && src[pos] == '}') {
                    pos++
                    return map
                }
                throw IllegalArgumentException("Expected ',' or '}'")
            }
            throw IllegalArgumentException("Unterminated object")
        }

        private fun readArray(): List<Any?> {
            pos++ // '['
            val list = ArrayList<Any?>()
            skipWs()
            if (pos < src.length && src[pos] == ']') {
                pos++
                return list
            }
            while (pos < src.length) {
                list.add(readValue())
                skipWs()
                if (pos < src.length && src[pos] == ',') {
                    pos++
                    continue
                }
                if (pos < src.length && src[pos] == ']') {
                    pos++
                    return list
                }
                throw IllegalArgumentException("Expected ',' or ']'")
            }
            throw IllegalArgumentException("Unterminated array")
        }

        private fun readString(): String {
            if (src[pos] != '"') throw IllegalArgumentException("Expected '\"'")
            pos++
            val sb = StringBuilder()
            while (pos < src.length) {
                val c = src[pos++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (pos >= src.length) throw IllegalArgumentException("Bad escape")
                        when (val esc = src[pos++]) {
                            '"', '\\', '/' -> sb.append(esc)
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > src.length) throw IllegalArgumentException("Bad unicode")
                                val code = src.substring(pos, pos + 4).toInt(16)
                                sb.append(code.toChar())
                                pos += 4
                            }
                            else -> sb.append(esc)
                        }
                    }
                    else -> sb.append(c)
                }
            }
            throw IllegalArgumentException("Unterminated string")
        }

        private fun readNumber(): Number {
            val start = pos
            if (src[pos] == '-') pos++
            var isFloat = false
            while (pos < src.length) {
                val c = src[pos]
                if (c in '0'..'9') {
                    pos++
                } else if (c == '.' || c == 'e' || c == 'E' || c == '+' || c == '-') {
                    isFloat = true
                    pos++
                } else {
                    break
                }
            }
            val token = src.substring(start, pos)
            return if (isFloat) token.toDouble() else token.toLong()
        }

        private fun <T> expectLiteral(lit: String, value: T): T {
            if (!src.startsWith(lit, pos)) throw IllegalArgumentException("Expected $lit")
            pos += lit.length
            return value
        }

        private fun skipWs() {
            while (pos < src.length && src[pos] <= ' ') pos++
        }
    }
}
