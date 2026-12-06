package com.midex.app.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.FileProvider
import com.midex.app.BuildConfig
import com.midex.app.CONSOLE_PREFS_NAME
import com.midex.app.diagnostics.MidexLogStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

sealed interface UpdateUiState {
    data object Idle : UpdateUiState
    data class Checking(val silent: Boolean) : UpdateUiState
    data class UpToDate(val currentVersion: String, val latestVersion: String, val note: String = "") : UpdateUiState
    data class UpdateAvailable(val release: AppUpdateLogic.ReleaseInfo, val silent: Boolean) : UpdateUiState
    data class Downloading(
        val release: AppUpdateLogic.ReleaseInfo,
        val downloadedBytes: Long,
        val totalBytes: Long,
        val route: AppUpdateLogic.DownloadRoute,
    ) : UpdateUiState
    data class Verifying(val release: AppUpdateLogic.ReleaseInfo) : UpdateUiState
    data class ReadyToInstall(
        val release: AppUpdateLogic.ReleaseInfo,
        val apkFile: File,
        val sha256: String,
    ) : UpdateUiState
    data class Error(
        val message: String,
        val release: AppUpdateLogic.ReleaseInfo? = null,
        val openReleasesFallback: Boolean = false,
    ) : UpdateUiState
}

/**
 * In-app GitHub Releases updater with 6-hour startup throttling, HTTPS host allowlist
 * enforced on every redirect hop, API rate-limit redirect fallback, fail-closed SHA-256
 * + packageName verification, and FileProvider installation.
 */
object AppUpdateManager {
    private const val TAG = "Updater"
    private const val PREF_AUTO_CHECK = "updateAutoCheck"
    private const val PREF_ROUTE = "updateDownloadRoute"
    private const val PREF_LAST_CHECK_AT = "updateLastCheckAt"
    private const val PREF_IGNORED_TAG = "updateIgnoredTag"

    private const val SILENT_CHECK_INTERVAL_MS = 6L * 60L * 60L * 1000L
    private const val MAX_REDIRECTS = 5
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 25_000

    private val exec = Executors.newSingleThreadExecutor { r ->
        Thread(r, "Midex-Updater").apply { isDaemon = true }
    }
    private val startupCheckedOnce = AtomicBoolean(false)
    private val cancelRequested = AtomicBoolean(false)

    private val _state = MutableStateFlow<UpdateUiState>(UpdateUiState.Idle)
    val state: StateFlow<UpdateUiState> = _state.asStateFlow()

    fun isAutoCheckEnabled(ctx: Context): Boolean =
        ctx.getSharedPreferences(CONSOLE_PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(PREF_AUTO_CHECK, true)

    fun setAutoCheckEnabled(ctx: Context, enabled: Boolean) {
        ctx.getSharedPreferences(CONSOLE_PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(PREF_AUTO_CHECK, enabled).apply()
    }

    fun getDownloadRoute(ctx: Context): AppUpdateLogic.DownloadRoute {
        val key = ctx.getSharedPreferences(CONSOLE_PREFS_NAME, Context.MODE_PRIVATE)
            .getString(PREF_ROUTE, AppUpdateLogic.DownloadRoute.DIRECT.key)
        return AppUpdateLogic.DownloadRoute.fromKey(key)
    }

    fun setDownloadRoute(ctx: Context, route: AppUpdateLogic.DownloadRoute) {
        ctx.getSharedPreferences(CONSOLE_PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(PREF_ROUTE, route.key).apply()
    }

    fun getIgnoredTag(ctx: Context): String =
        ctx.getSharedPreferences(CONSOLE_PREFS_NAME, Context.MODE_PRIVATE)
            .getString(PREF_IGNORED_TAG, "") ?: ""

    fun ignoreRelease(ctx: Context, tagName: String) {
        ctx.getSharedPreferences(CONSOLE_PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(PREF_IGNORED_TAG, tagName).apply()
        if (_state.value is UpdateUiState.UpdateAvailable) {
            _state.value = UpdateUiState.Idle
        }
    }

    fun maybeSilentCheckOnStartup(ctx: Context) {
        val appCtx = ctx.applicationContext
        if (!isAutoCheckEnabled(appCtx)) return
        if (!startupCheckedOnce.compareAndSet(false, true)) return
        val prefs = appCtx.getSharedPreferences(CONSOLE_PREFS_NAME, Context.MODE_PRIVATE)
        val lastCheck = prefs.getLong(PREF_LAST_CHECK_AT, 0L)
        if (System.currentTimeMillis() - lastCheck < SILENT_CHECK_INTERVAL_MS) return
        checkForUpdates(appCtx, manual = false)
    }

    fun checkForUpdates(ctx: Context, manual: Boolean) {
        val appCtx = ctx.applicationContext
        val current = _state.value
        if (current is UpdateUiState.Downloading || current is UpdateUiState.Verifying) return
        _state.value = UpdateUiState.Checking(silent = !manual)
        exec.execute {
            try {
                val prefs = appCtx.getSharedPreferences(CONSOLE_PREFS_NAME, Context.MODE_PRIVATE)
                prefs.edit().putLong(PREF_LAST_CHECK_AT, System.currentTimeMillis()).apply()

                val fetch = fetchLatestRelease()
                when (fetch) {
                    is FetchResult.Found -> {
                        val rel = fetch.release
                        if (AppUpdateLogic.isNewerVersion(rel.versionName, BuildConfig.VERSION_NAME)) {
                            if (!manual && rel.tagName == getIgnoredTag(appCtx)) {
                                _state.value = UpdateUiState.Idle
                            } else {
                                MidexLogStore.i(TAG, "发现新版本 ${rel.tagName} (${rel.apkAssetName})")
                                _state.value = UpdateUiState.UpdateAvailable(rel, silent = !manual)
                            }
                        } else {
                            if (manual) {
                                _state.value = UpdateUiState.UpToDate(BuildConfig.VERSION_NAME, rel.versionName)
                            } else {
                                _state.value = UpdateUiState.Idle
                            }
                        }
                    }
                    FetchResult.NoReleaseYet -> {
                        if (manual) {
                            _state.value = UpdateUiState.UpToDate(
                                currentVersion = BuildConfig.VERSION_NAME,
                                latestVersion = BuildConfig.VERSION_NAME,
                                note = "仓库尚未发布正式 Release",
                            )
                        } else {
                            _state.value = UpdateUiState.Idle
                        }
                    }
                    is FetchResult.Failed -> {
                        MidexLogStore.w(TAG, "检查更新失败: ${fetch.message}")
                        if (manual) {
                            _state.value = UpdateUiState.Error(fetch.message, openReleasesFallback = true)
                        } else {
                            _state.value = UpdateUiState.Idle
                        }
                    }
                }
            } catch (t: Throwable) {
                MidexLogStore.e(TAG, "检查更新异常", t)
                if (manual) {
                    _state.value = UpdateUiState.Error(
                        "检查更新失败：${t.message ?: t.javaClass.simpleName}",
                        openReleasesFallback = true,
                    )
                } else {
                    _state.value = UpdateUiState.Idle
                }
            }
        }
    }

    fun cancelDownload() {
        cancelRequested.set(true)
    }

    fun startDownload(ctx: Context, release: AppUpdateLogic.ReleaseInfo) {
        val appCtx = ctx.applicationContext
        val route = getDownloadRoute(appCtx)
        cancelRequested.set(false)
        _state.value = UpdateUiState.Downloading(release, 0L, release.apkSizeBytes, route)
        exec.execute {
            val updatesDir = File(appCtx.cacheDir, "updates").apply { mkdirs() }
            updatesDir.listFiles()?.forEach { runCatching { it.delete() } }

            val safeTag = release.tagName.replace(Regex("[^A-Za-z0-9._-]"), "_")
            val partFile = File(updatesDir, "midex-$safeTag.apk.part")
            val finalFile = File(updatesDir, "midex-$safeTag.apk")

            try {
                val expectedSha = resolveExpectedSha256(release, route)
                if (expectedSha == null) {
                    MidexLogStore.w(TAG, "版本 ${release.tagName} 缺少可验证的 SHA-256 摘要，拒绝自动安装")
                    _state.value = UpdateUiState.Error(
                        message = "该版本未提供 SHA-256 校验摘要，为确保安全请前往 GitHub Releases 页面手动验证下载。",
                        release = release,
                        openReleasesFallback = true,
                    )
                    return@execute
                }

                val targetUrl = route.wrapUrl(release.apkDownloadUrl)
                MidexLogStore.i(TAG, "开始下载 ${release.apkAssetName} 线路=${route.key}")
                val conn = openAllowedConnection(targetUrl, accept = "application/octet-stream")
                try {
                    val code = conn.responseCode
                    if (code !in 200..299) {
                        throw IllegalStateException("下载服务器返回 HTTP $code")
                    }
                    val contentLength = conn.contentLengthLong.takeIf { it > 0 } ?: release.apkSizeBytes
                    val digest = MessageDigest.getInstance("SHA-256")
                    var totalRead = 0L
                    var lastEmitMs = 0L

                    BufferedInputStream(conn.inputStream, 32 * 1024).use { input ->
                        FileOutputStream(partFile).use { output ->
                            val buf = ByteArray(32 * 1024)
                            while (true) {
                                if (cancelRequested.get()) {
                                    throw InterruptedException("cancelled")
                                }
                                val n = input.read(buf)
                                if (n <= 0) break
                                output.write(buf, 0, n)
                                digest.update(buf, 0, n)
                                totalRead += n
                                val now = System.currentTimeMillis()
                                if (now - lastEmitMs >= 120L) {
                                    lastEmitMs = now
                                    _state.value = UpdateUiState.Downloading(release, totalRead, contentLength, route)
                                }
                            }
                            output.flush()
                        }
                    }

                    _state.value = UpdateUiState.Verifying(release)
                    if (totalRead < AppUpdateLogic.MIN_VALID_APK_BYTES) {
                        throw IllegalStateException("下载文件过小（$totalRead 字节），可能不是有效安装包")
                    }
                    if (release.apkSizeBytes > 0 && totalRead != release.apkSizeBytes) {
                        throw IllegalStateException("文件大小不匹配（预期 ${release.apkSizeBytes}，实际 $totalRead）")
                    }
                    val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
                    if (!actualSha.equals(expectedSha, ignoreCase = true)) {
                        throw SecurityException("SHA-256 校验失败，已丢弃安装包")
                    }

                    val pkgInfo = appCtx.packageManager.getPackageArchiveInfo(partFile.absolutePath, 0)
                    if (pkgInfo == null || pkgInfo.packageName != AppUpdateLogic.EXPECTED_PACKAGE_NAME) {
                        throw SecurityException("安装包校验失败：包名与 Midex 不匹配")
                    }

                    if (finalFile.exists()) finalFile.delete()
                    if (!partFile.renameTo(finalFile)) {
                        throw IllegalStateException("无法保存已校验的安装包")
                    }

                    MidexLogStore.i(TAG, "更新包校验通过 ${release.tagName} sha256=${actualSha.take(12)}")
                    _state.value = UpdateUiState.ReadyToInstall(release, finalFile, actualSha)
                } finally {
                    conn.disconnect()
                }
            } catch (_: InterruptedException) {
                runCatching { partFile.delete() }
                MidexLogStore.i(TAG, "已取消下载 ${release.tagName}")
                _state.value = UpdateUiState.UpdateAvailable(release, silent = false)
            } catch (t: Throwable) {
                runCatching { partFile.delete() }
                MidexLogStore.e(TAG, "下载或校验失败", t)
                _state.value = UpdateUiState.Error(
                    message = t.message ?: "下载失败，请尝试切换下载线路或重试",
                    release = release,
                    openReleasesFallback = true,
                )
            }
        }
    }

    fun installApk(ctx: Context, apkFile: File): Boolean {
        if (!apkFile.isFile) {
            Toast.makeText(ctx, "安装包文件不存在，请重新下载", Toast.LENGTH_SHORT).show()
            return false
        }
        if (Build.VERSION.SDK_INT >= 26 && !ctx.packageManager.canRequestPackageInstalls()) {
            Toast.makeText(ctx, "请先允许 Midex 安装未知来源应用，授权后返回点击安装", Toast.LENGTH_LONG).show()
            try {
                val intent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${ctx.packageName}"),
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                ctx.startActivity(intent)
            } catch (_: Throwable) {
            }
            return false
        }
        return try {
            val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", apkFile)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(intent)
            MidexLogStore.i(TAG, "已调起系统安装器 ${apkFile.name}")
            true
        } catch (t: Throwable) {
            MidexLogStore.e(TAG, "调起安装器失败", t)
            Toast.makeText(ctx, "无法调起系统安装器：${t.message}", Toast.LENGTH_LONG).show()
            false
        }
    }

    fun openReleasesPage(ctx: Context, url: String = AppUpdateLogic.GITHUB_RELEASES_PAGE) {
        val safeUrl = if (AppUpdateLogic.isAllowedReleaseUrl(url)) url else AppUpdateLogic.GITHUB_RELEASES_PAGE
        try {
            ctx.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(safeUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        } catch (_: Throwable) {
            Toast.makeText(ctx, "未找到可用浏览器", Toast.LENGTH_SHORT).show()
        }
    }

    private sealed interface FetchResult {
        data class Found(val release: AppUpdateLogic.ReleaseInfo) : FetchResult
        data object NoReleaseYet : FetchResult
        data class Failed(val message: String) : FetchResult
    }

    private fun fetchLatestRelease(): FetchResult {
        val conn = openAllowedConnection(
            AppUpdateLogic.GITHUB_LATEST_API,
            accept = "application/vnd.github+json",
        )
        try {
            val code = conn.responseCode
            if (code == 200) {
                val body = readTextBounded(conn, 512 * 1024)
                val parsed = AppUpdateLogic.parseLatestReleaseJson(body)
                    ?: return FetchResult.Failed("未在最新 Release 中找到已签名的 Midex 安装包")
                return FetchResult.Found(parsed)
            }
            if (code == 404) {
                return FetchResult.NoReleaseYet
            }
            if (code == 403 || code == 429) {
                MidexLogStore.w(TAG, "GitHub API 返回 HTTP $code，切换标签重定向降级检查")
                val fallback = fetchViaTagRedirect()
                if (fallback != null) return FetchResult.Found(fallback)
                return FetchResult.Failed("GitHub API 频率受限（HTTP $code），请稍后重试")
            }
            return FetchResult.Failed("GitHub 返回异常状态码 HTTP $code")
        } finally {
            conn.disconnect()
        }
    }

    private fun fetchViaTagRedirect(): AppUpdateLogic.ReleaseInfo? {
        val conn = openSingleHopConnection(AppUpdateLogic.GITHUB_LATEST_HTML, accept = "text/html")
        try {
            val code = conn.responseCode
            if (code in 300..399) {
                val loc = conn.getHeaderField("Location") ?: return null
                val resolved = resolveRedirect(AppUpdateLogic.GITHUB_LATEST_HTML, loc) ?: return null
                return AppUpdateLogic.buildFallbackReleaseFromTagRedirect(resolved)
            }
            return null
        } catch (_: Throwable) {
            return null
        } finally {
            conn.disconnect()
        }
    }

    private fun resolveExpectedSha256(
        release: AppUpdateLogic.ReleaseInfo,
        route: AppUpdateLogic.DownloadRoute,
    ): String? {
        release.expectedSha256?.let { return it }
        val shaUrl = release.sha256AssetUrl ?: return null
        val candidates = if (route == AppUpdateLogic.DownloadRoute.DIRECT) {
            listOf(shaUrl)
        } else {
            listOf(route.wrapUrl(shaUrl), shaUrl)
        }
        for (url in candidates) {
            try {
                val conn = openAllowedConnection(url, accept = "text/plain")
                try {
                    if (conn.responseCode in 200..299) {
                        val txt = readTextBounded(conn, 32 * 1024)
                        val parsed = AppUpdateLogic.parseSha256Text(txt, release.apkAssetName)
                        if (parsed != null) return parsed
                    }
                } finally {
                    conn.disconnect()
                }
            } catch (_: Throwable) {
            }
        }
        return null
    }

    private fun openAllowedConnection(initialUrl: String, accept: String): HttpURLConnection {
        var current = initialUrl
        for (hop in 0..MAX_REDIRECTS) {
            if (!AppUpdateLogic.isAllowedReleaseUrl(current)) {
                throw SecurityException("拦截到非白名单下载/跳转地址")
            }
            val conn = openSingleHopConnection(current, accept)
            val code = conn.responseCode
            if (code in 300..399) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                if (loc.isNullOrBlank()) throw IllegalStateException("重定向缺少 Location 头")
                current = resolveRedirect(current, loc)
                    ?: throw SecurityException("无法解析重定向地址")
                continue
            }
            return conn
        }
        throw IllegalStateException("重定向次数过多")
    }

    private fun openSingleHopConnection(url: String, accept: String): HttpURLConnection {
        if (!AppUpdateLogic.isAllowedReleaseUrl(url)) {
            throw SecurityException("地址不在允许的 HTTPS 白名单中")
        }
        return (URL(url).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = false
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            requestMethod = "GET"
            setRequestProperty("Accept", accept)
            setRequestProperty("User-Agent", "Midex/${BuildConfig.VERSION_NAME} (Android)")
        }
    }

    private fun resolveRedirect(baseUrl: String, location: String): String? = try {
        URI(baseUrl).resolve(location.trim()).toString()
    } catch (_: Throwable) {
        null
    }

    private fun readTextBounded(conn: HttpURLConnection, maxBytes: Int): String {
        val bos = ByteArrayOutputStream()
        conn.inputStream.use { input ->
            val buf = ByteArray(8192)
            while (bos.size() < maxBytes) {
                val n = input.read(buf, 0, minOf(buf.size, maxBytes - bos.size()))
                if (n <= 0) break
                bos.write(buf, 0, n)
            }
        }
        return bos.toString("UTF-8")
    }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "未知大小"
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1.0) String.format(Locale.US, "%.1f MB", mb)
        else String.format(Locale.US, "%.0f KB", bytes / 1024.0)
    }
}
