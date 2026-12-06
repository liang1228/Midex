package com.midex.app.bootstrap

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import com.midex.app.BridgeClient
import com.midex.app.BuildConfig
import com.midex.app.CONSOLE_PREFS_NAME
import com.midex.app.diagnostics.MidexLogStore
import moe.shizuku.server.IRemoteProcess
import moe.shizuku.server.IShizukuService
import rikka.shizuku.Shizuku
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Privileged shell bootstrap via Shizuku / Sui (`dev.rikka.shizuku:api:13.1.5`).
 * Stages `midex.jar` over stdin with SHA-256 + cert-pinned `--verify-helper` checks.
 */
object ShizukuBootstrap {
    private const val TAG = "Shizuku"
    const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
    const val SHIZUKU_WEBSITE = "https://shizuku.rikka.app/"
    const val REQUEST_CODE_PERMISSION = 3908
    const val PREF_AUTO_ACTIVATE_SHIZUKU = "autoActivateShizuku"

    private val mainHandler = Handler(Looper.getMainLooper())
    private val exec = Executors.newSingleThreadExecutor { r ->
        Thread(r, "Midex-Shizuku").apply { isDaemon = true }
    }
    private val activating = AtomicBoolean(false)
    private val autoTriggeredOnce = AtomicBoolean(false)

    @Volatile
    private var listenersAttached = false

    @Volatile
    private var stateObserver: (() -> Unit)? = null

    @Volatile
    private var permCallback: ((Boolean) -> Unit)? = null

    data class ShellResult(val code: Int, val output: String)

    interface Listener {
        fun onStep(message: String)
        fun onResult(success: Boolean, message: String)
    }

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        stateObserver?.let { mainHandler.post(it) }
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        stateObserver?.let { mainHandler.post(it) }
    }

    private val permResultListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode != REQUEST_CODE_PERMISSION) return@OnRequestPermissionResultListener
        val granted = grantResult == PackageManager.PERMISSION_GRANTED
        mainHandler.post {
            stateObserver?.invoke()
            permCallback?.invoke(granted)
        }
    }

    @Synchronized
    fun bindUiCallbacks(onStateChanged: () -> Unit, onPermissionResult: (Boolean) -> Unit) {
        stateObserver = onStateChanged
        permCallback = onPermissionResult
        if (!listenersAttached) {
            try {
                Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
                Shizuku.addBinderDeadListener(binderDeadListener)
                Shizuku.addRequestPermissionResultListener(permResultListener)
                listenersAttached = true
            } catch (t: Throwable) {
                MidexLogStore.w(TAG, "注册 Shizuku 监听失败: ${t.message}")
            }
        } else {
            mainHandler.post(onStateChanged)
        }
    }

    @Synchronized
    fun unbindUiCallbacks() {
        stateObserver = null
        permCallback = null
    }

    fun isAutoActivateEnabled(ctx: Context): Boolean =
        ctx.getSharedPreferences(CONSOLE_PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(PREF_AUTO_ACTIVATE_SHIZUKU, false)

    fun setAutoActivateEnabled(ctx: Context, enabled: Boolean) {
        ctx.getSharedPreferences(CONSOLE_PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(PREF_AUTO_ACTIVATE_SHIZUKU, enabled).apply()
    }

    fun isShizukuInstalled(ctx: Context?): Boolean {
        if (ctx == null) return false
        return try {
            ctx.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0)
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun isBinderAlive(): Boolean = try {
        Shizuku.pingBinder()
    } catch (_: Throwable) {
        false
    }

    fun isPreV11(): Boolean = try {
        Shizuku.pingBinder() && Shizuku.isPreV11()
    } catch (_: Throwable) {
        false
    }

    fun isPermissionGranted(): Boolean = try {
        if (!Shizuku.pingBinder() || Shizuku.isPreV11()) false
        else Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (_: Throwable) {
        false
    }

    fun isReadyAndGranted(): Boolean = isBinderAlive() && isPermissionGranted()

    fun shouldShowRationale(): Boolean = try {
        Shizuku.pingBinder() && !Shizuku.isPreV11() && Shizuku.shouldShowRequestPermissionRationale()
    } catch (_: Throwable) {
        false
    }

    fun getRemoteUid(): Int = try {
        if (Shizuku.pingBinder()) Shizuku.getUid() else -1
    } catch (_: Throwable) {
        -1
    }

    fun buildStateSummary(ctx: Context): String {
        if (isBinderAlive()) {
            if (isPreV11()) return "当前 Shizuku 版本过低（低于 v11），请升级后重试。"
            val uid = getRemoteUid()
            val mode = if (uid == 0) "Root / Sui 模式" else "ADB Shell 模式 · uid=${if (uid > 0) uid else 2000}"
            if (isPermissionGranted()) return "Shizuku 运行中（$mode）· 已授权，可免配对码一键激活"
            if (shouldShowRationale()) return "Shizuku 运行中（$mode）· 请打开 Shizuku 手动勾选授权 Midex"
            return "Shizuku 运行中（$mode）· 点击下方按钮授权并激活"
        }
        if (isShizukuInstalled(ctx)) {
            return "已安装 Shizuku，但服务未运行。请先打开 Shizuku 启动服务后再返回。"
        }
        return "未检测到 Shizuku / Sui。已常驻 Shizuku 可免输配对码一键激活；未安装可使用无线调试。"
    }

    fun requestPermissionIfPossible(): Boolean = try {
        when {
            !Shizuku.pingBinder() || Shizuku.isPreV11() -> false
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED -> true
            Shizuku.shouldShowRequestPermissionRationale() -> false
            else -> {
                Shizuku.requestPermission(REQUEST_CODE_PERMISSION)
                true
            }
        }
    } catch (t: Throwable) {
        MidexLogStore.w(TAG, "请求 Shizuku 权限失败: ${t.message}")
        false
    }

    fun openShizukuAppOrWebsite(ctx: Context?): Boolean {
        if (ctx == null) return false
        try {
            val launch = ctx.packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE)
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                launchOnDisplay0(ctx, launch)
                return true
            }
        } catch (_: Throwable) {
        }
        try {
            val web = Intent(Intent.ACTION_VIEW, Uri.parse(SHIZUKU_WEBSITE)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            launchOnDisplay0(ctx, web)
        } catch (_: Throwable) {
        }
        return false
    }

    private fun launchOnDisplay0(ctx: Context, intent: Intent) {
        try {
            val opts = ActivityOptions.makeBasic().setLaunchDisplayId(0)
            ctx.startActivity(intent, opts.toBundle())
        } catch (_: Throwable) {
            ctx.startActivity(intent)
        }
    }

    fun maybeAutoActivateOnLaunch(ctx: Context) {
        val appCtx = ctx.applicationContext
        if (!isAutoActivateEnabled(appCtx)) return
        if (!autoTriggeredOnce.compareAndSet(false, true)) return
        exec.execute {
            if (BridgeClient.getStatus().connected) return@execute
            if (!isReadyAndGranted()) return@execute
            MidexLogStore.i(TAG, "启动时自动触发 Shizuku 激活")
            activateSync(appCtx, null)
        }
    }

    fun activateAsync(ctx: Context, listener: Listener) {
        val appCtx = ctx.applicationContext
        exec.execute { activateSync(appCtx, listener) }
    }

    private fun activateSync(appCtx: Context, listener: Listener?) {
        if (!activating.compareAndSet(false, true)) {
            postResult(listener, false, "正在激活中，请稍候…")
            return
        }
        try {
            if (!isBinderAlive()) {
                postResult(listener, false, "Shizuku 服务未运行，请先启动 Shizuku。")
                return
            }
            if (isPreV11()) {
                postResult(listener, false, "Shizuku 版本过低（需 v11 及以上）。")
                return
            }
            if (!isPermissionGranted()) {
                postResult(listener, false, "尚未获得 Shizuku 授权。")
                return
            }

            val remoteUid = getRemoteUid()
            val isRootSui = remoteUid == 0
            val expectedUid = if (isRootSui) 0 else 2000

            val running = BridgeClient.getRuntimeInfo()
            if (running.valid && running.uid == expectedUid &&
                BuildConfig.VERSION_NAME == running.daemonVersion &&
                BridgeClient.getStatus().connected
            ) {
                postResult(listener, true, "Midex 后台服务已在线（uid=${running.uid}）。")
                return
            }

            postStep(listener, "正在读取并校验 midex.jar…")
            val jarBytes = DaemonBootstrapScripts.readAssetJarBytesWithSha256(appCtx)
            if (jarBytes == null || jarBytes.bytes.isEmpty()) {
                postResult(listener, false, "读取内置 midex.jar 失败。")
                return
            }

            val tmpDir = if (isRootSui) "/data/local/tmp" else DaemonBootstrapScripts.SHELL_DIR
            val remoteTmp = "$tmpDir/mdx_${DaemonBootstrapScripts.randomHex16()}.jar"

            postStep(listener, "正在通过 Shizuku 传输守护进程…")
            val stageRes = execShell(
                timeoutMs = 15_000L,
                stdinBytes = jarBytes.bytes,
                shellCmd = DaemonBootstrapScripts.buildExclusiveStdinStageScript(remoteTmp, forRoot = isRootSui),
            )
            if (stageRes.code != 0 || !stageRes.output.contains("STAGE_OK")) {
                MidexLogStore.w(TAG, "Shizuku 写入 jar 失败: code=${stageRes.code} out=${stageRes.output}")
                postResult(listener, false, "传输 midex.jar 失败：\n${stageRes.output}")
                return
            }

            postStep(listener, "正在校验签名并启动 Midex 守护进程…")
            val launchRes = execShell(
                timeoutMs = 20_000L,
                stdinBytes = null,
                shellCmd = DaemonBootstrapScripts.buildShizukuLaunchScript(remoteTmp, jarBytes.sha256, isRootSui),
            )
            if (launchRes.code != 0 || !launchRes.output.contains("LAUNCH_DONE")) {
                MidexLogStore.w(TAG, "Shizuku 启动失败: code=${launchRes.code} out=${launchRes.output}")
                postResult(listener, false, "启动守护进程失败：\n${launchRes.output}")
                return
            }

            postStep(listener, "守护进程已拉起，正在验证 Binder 握手…")
            val deadline = System.currentTimeMillis() + 8000L
            while (System.currentTimeMillis() < deadline) {
                BridgeClient.requestBinder(appCtx)
                val status = BridgeClient.getStatus()
                val runtime = BridgeClient.getRuntimeInfo()
                if (status.connected && runtime.valid && runtime.uid == expectedUid) {
                    MidexLogStore.i(TAG, "Shizuku 激活成功 uid=${runtime.uid} pid=${runtime.pid}")
                    postResult(
                        listener,
                        true,
                        "Shizuku 激活成功（${BridgeClient.hostModeLabel(runtime.hostModeName)}，uid=${runtime.uid}）。",
                    )
                    return
                }
                try {
                    Thread.sleep(350L)
                } catch (_: InterruptedException) {
                    break
                }
            }
            MidexLogStore.w(TAG, "Shizuku 拉起后未在超时内收到 Binder 握手")
            postResult(listener, false, "进程已启动，但暂未收到 Binder 握手。可在「运行日志」查看输出。")
        } finally {
            activating.set(false)
        }
    }

    fun execShell(timeoutMs: Long, stdinBytes: ByteArray?, shellCmd: String): ShellResult {
        var proc: IRemoteProcess? = null
        var pfdIn: ParcelFileDescriptor? = null
        var pfdOut: ParcelFileDescriptor? = null
        var pfdErr: ParcelFileDescriptor? = null
        try {
            val binder = Shizuku.getBinder()
            if (binder == null || !binder.pingBinder()) {
                return ShellResult(-1, "Shizuku Binder 不可用，请确认 Shizuku 服务正在运行")
            }
            val service = IShizukuService.Stub.asInterface(binder)
            proc = service.newProcess(arrayOf("sh", "-c", shellCmd), null, "/data/local/tmp")
                ?: return ShellResult(-1, "Shizuku 创建远端进程失败")
            pfdIn = proc.outputStream
            pfdOut = proc.inputStream
            pfdErr = proc.errorStream

            val writerThread = if (stdinBytes != null && pfdIn != null) {
                val fd = pfdIn
                pfdIn = null
                Thread({
                    try {
                        ParcelFileDescriptor.AutoCloseOutputStream(fd).use { os ->
                            os.write(stdinBytes)
                            os.flush()
                        }
                    } catch (_: Throwable) {
                    }
                }, "Midex-Shizuku-In").apply { isDaemon = true; start() }
            } else {
                runCatching { pfdIn?.close() }
                pfdIn = null
                null
            }

            val outBuf = StringBuilder()
            val errBuf = StringBuilder()
            val outReader = pfdOut?.let { fd ->
                pfdOut = null
                Thread({ readAllBounded(fd, outBuf) }, "Midex-Shizuku-Out").apply { isDaemon = true; start() }
            }
            val errReader = pfdErr?.let { fd ->
                pfdErr = null
                Thread({ readAllBounded(fd, errBuf) }, "Midex-Shizuku-Err").apply { isDaemon = true; start() }
            }

            val exitCode = AtomicInteger(-1)
            val waitLatch = CountDownLatch(1)
            val procRef = proc
            Thread({
                try {
                    exitCode.set(procRef.waitFor())
                } catch (_: Throwable) {
                } finally {
                    waitLatch.countDown()
                }
            }, "Midex-Shizuku-Wait").apply { isDaemon = true; start() }

            val finished = waitLatch.await(timeoutMs, TimeUnit.MILLISECONDS)
            if (!finished) {
                runCatching { proc.destroy() }
                writerThread?.join(300)
                outReader?.join(500)
                errReader?.join(500)
                return ShellResult(-1, "Shizuku 命令超时 (${timeoutMs}ms)\n${mergeStreams(outBuf, errBuf)}")
            }
            writerThread?.join(500)
            outReader?.join(1000)
            errReader?.join(1000)
            return ShellResult(exitCode.get(), mergeStreams(outBuf, errBuf))
        } catch (t: Throwable) {
            runCatching { proc?.destroy() }
            return ShellResult(-1, "Shizuku 执行异常: ${t.message}")
        } finally {
            runCatching { pfdIn?.close() }
            runCatching { pfdOut?.close() }
            runCatching { pfdErr?.close() }
        }
    }

    private fun readAllBounded(fd: ParcelFileDescriptor, target: StringBuilder) {
        try {
            ParcelFileDescriptor.AutoCloseInputStream(fd).use { input ->
                BufferedReader(InputStreamReader(input)).use { br ->
                    var line: String?
                    while (br.readLine().also { line = it } != null) {
                        if (target.length < 8192) {
                            if (target.isNotEmpty()) target.append('\n')
                            target.append(line)
                        }
                    }
                }
            }
        } catch (_: Throwable) {
        }
    }

    private fun mergeStreams(out: StringBuilder, err: StringBuilder): String {
        val o = out.toString().trim()
        val e = err.toString().trim()
        return when {
            o.isEmpty() -> e
            e.isEmpty() -> o
            else -> "$o\n$e"
        }
    }

    private fun postStep(listener: Listener?, message: String) {
        if (listener != null) mainHandler.post { listener.onStep(message) }
    }

    private fun postResult(listener: Listener?, success: Boolean, message: String) {
        if (listener != null) mainHandler.post { listener.onResult(success, message) }
    }
}
