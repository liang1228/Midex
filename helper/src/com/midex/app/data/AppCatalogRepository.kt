package com.midex.app.data

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.icu.text.Transliterator
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.midex.app.LauncherActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

@Immutable
data class AppCatalogEntry(
    val label: String,
    val pkg: String,
    val cls: String,
    val portrait: Boolean,
    val searchBlob: String,
    val labelLower: String,
)

/**
 * Process-wide launcher app catalog shared by Console AppsTab, LauncherActivity,
 * DesktopTaskbar, BridgeService, and DesktopWindowChrome.
 *
 * Eliminates repeated PackageManager.queryIntentActivities() calls on UI threads,
 * avoids O(N log N) Binder loadLabel() comparisons, caches pinyin transliteration,
 * and bounds decoded app icons in an LruCache.
 */
object AppCatalogRepository {
    fun interface CatalogListener {
        fun onCatalogUpdated(entries: List<AppCatalogEntry>)
    }

    fun interface IconCallback {
        fun onIconLoaded(pkg: String, icon: Drawable?)
    }

    private const val ICON_PX = 96

    private val bgExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "MidexAppCatalog").apply { isDaemon = true }
    }
    private val iconExecutor = Executors.newFixedThreadPool(2) { r ->
        Thread(r, "MidexIconLoader").apply { isDaemon = true }
    }
    private val mainHandler = Handler(Looper.getMainLooper())

    private val _entries = MutableStateFlow<List<AppCatalogEntry>>(emptyList())
    @JvmStatic
    val entriesFlow: StateFlow<List<AppCatalogEntry>> = _entries.asStateFlow()

    @Volatile
    private var cachedList: List<AppCatalogEntry> = emptyList()
    @Volatile
    private var cachedByPkg: Map<String, AppCatalogEntry> = emptyMap()
    @Volatile
    private var loadedOnce = false

    private val loading = AtomicBoolean(false)
    private val receiverRegistered = AtomicBoolean(false)
    private val listeners = CopyOnWriteArrayList<CatalogListener>()

    private val pinyinCache = ConcurrentHashMap<String, String>()
    private val labelFallbackCache = ConcurrentHashMap<String, String>()

    private val drawableCache = object : LruCache<String, Drawable>(112) {}
    private val bitmapCache = object : LruCache<String, ImageBitmap>(112) {}

    @Volatile
    private var transliteratorInit = false
    @Volatile
    private var cachedTransliterator: Transliterator? = null

    private val preferredFavoriteGroups = arrayOf(
        arrayOf("com.android.chrome", "com.sec.android.app.sbrowser", "com.android.browser"),
        arrayOf("com.google.android.documentsui", "com.android.documentsui", "com.sec.android.app.myfiles"),
        arrayOf("com.google.android.apps.photos", "com.miui.gallery", "com.sec.android.gallery3d"),
        arrayOf("com.android.settings"),
    )

    @JvmStatic
    fun getCachedEntries(): List<AppCatalogEntry> = cachedList

    @JvmStatic
    fun isLoaded(): Boolean = loadedOnce

    @JvmStatic
    fun findByPackage(pkg: String?): AppCatalogEntry? = if (pkg == null) null else cachedByPkg[pkg]

    @JvmStatic
    fun addListener(listener: CatalogListener) {
        listeners.addIfAbsent(listener)
        if (loadedOnce) {
            listener.onCatalogUpdated(cachedList)
        }
    }

    @JvmStatic
    fun removeListener(listener: CatalogListener) {
        listeners.remove(listener)
    }

    @JvmStatic
    fun ensureLoaded(context: Context) {
        registerPackageReceiver(context)
        if (!loadedOnce) {
            refreshAsync(context, force = false)
        }
    }

    @JvmStatic
    fun refreshAsync(context: Context, force: Boolean) {
        registerPackageReceiver(context)
        if (!force && loadedOnce) return
        if (!loading.compareAndSet(false, true)) return
        val appCtx = context.applicationContext
        bgExecutor.execute {
            try {
                val scanned = scanLauncherApps(appCtx)
                publish(scanned)
            } catch (_: Throwable) {
            } finally {
                loading.set(false)
            }
        }
    }

    @JvmStatic
    fun getLabel(context: Context, pkg: String?): String {
        if (pkg.isNullOrEmpty()) return ""
        cachedByPkg[pkg]?.let { return it.label }
        labelFallbackCache[pkg]?.let { return it }
        return try {
            val pm = context.packageManager
            val ai = pm.getApplicationInfo(pkg, 0)
            val lbl = pm.getApplicationLabel(ai).toString()
            labelFallbackCache[pkg] = lbl
            lbl
        } catch (_: Throwable) {
            pkg
        }
    }

    @JvmStatic
    fun getFavoriteEntries(context: Context): List<AppCatalogEntry> {
        val current = cachedByPkg
        if (current.isEmpty()) {
            ensureLoaded(context)
            return emptyList()
        }
        return resolveFavorites(current)
    }

    @JvmStatic
    fun getFavoritePackages(context: Context): List<String> {
        val entries = getFavoriteEntries(context)
        if (entries.isNotEmpty()) {
            return entries.map { it.pkg }
        }
        // Fallback when called before catalog finishes first scan: check preferred packages directly via PM (O(10) vs full scan)
        val pm = context.packageManager
        val result = ArrayList<String>(preferredFavoriteGroups.size)
        for (group in preferredFavoriteGroups) {
            for (pkg in group) {
                try {
                    if (pm.getLaunchIntentForPackage(pkg) != null) {
                        result.add(pkg)
                        break
                    }
                } catch (_: Throwable) {
                }
            }
        }
        return result
    }

    @JvmStatic
    fun getIconDrawableIfCached(pkg: String?): Drawable? {
        if (pkg.isNullOrEmpty()) return null
        synchronized(drawableCache) {
            return drawableCache.get(pkg)
        }
    }

    @JvmStatic
    fun loadIconDrawableAsync(context: Context, pkg: String, callback: IconCallback) {
        val cached = getIconDrawableIfCached(pkg)
        if (cached != null) {
            callback.onIconLoaded(pkg, cached)
            return
        }
        val appCtx = context.applicationContext
        iconExecutor.execute {
            val loaded = loadIconDrawableSync(appCtx, pkg)
            mainHandler.post { callback.onIconLoaded(pkg, loaded) }
        }
    }

    @JvmStatic
    fun loadIconDrawableSync(context: Context, pkg: String): Drawable? {
        getIconDrawableIfCached(pkg)?.let { return it }
        return try {
            val drawable = context.packageManager.getApplicationIcon(pkg)
            synchronized(drawableCache) {
                drawableCache.put(pkg, drawable)
            }
            drawable
        } catch (_: Throwable) {
            null
        }
    }

    fun getIconBitmapIfCached(pkg: String): ImageBitmap? {
        synchronized(bitmapCache) {
            return bitmapCache.get(pkg)
        }
    }

    suspend fun loadIconBitmap(context: Context, pkg: String): ImageBitmap? {
        getIconBitmapIfCached(pkg)?.let { return it }
        val appCtx = context.applicationContext
        return withContext(Dispatchers.IO) {
            getIconBitmapIfCached(pkg)?.let { return@withContext it }
            val drawable = loadIconDrawableSync(appCtx, pkg) ?: return@withContext null
            val bmp = drawableToBitmap(drawable, ICON_PX) ?: return@withContext null
            val image = bmp.asImageBitmap()
            synchronized(bitmapCache) {
                bitmapCache.put(pkg, image)
            }
            image
        }
    }

    @JvmStatic
    fun filterEntries(entries: List<AppCatalogEntry>, rawQuery: String?): List<AppCatalogEntry> {
        val query = rawQuery?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (query.isEmpty()) return entries
        val out = ArrayList<AppCatalogEntry>(minOf(entries.size, 32))
        for (entry in entries) {
            if (entry.searchBlob.contains(query)) {
                out.add(entry)
            }
        }
        return out
    }

    internal fun buildSearchBlob(
        label: String?,
        pkg: String?,
        transliterate: ((String) -> String)? = null,
    ): String {
        val lbl = label?.lowercase(Locale.ROOT).orEmpty()
        val pkgLower = pkg?.lowercase(Locale.ROOT).orEmpty()
        val sb = StringBuilder(lbl.length + pkgLower.length + 32)
        sb.append(lbl).append(' ').append(pkgLower)
        if (lbl.isNotEmpty() && containsNonAscii(lbl)) {
            val cachedPy = pinyinCache[lbl]
            if (cachedPy != null) {
                if (cachedPy.isNotEmpty()) sb.append(' ').append(cachedPy)
            } else if (transliterate != null) {
                val pyPart = try {
                    val py = transliterate(lbl).lowercase(Locale.ROOT).trim()
                    if (py.isEmpty()) "" else buildPinyinIndex(py)
                } catch (_: Throwable) {
                    ""
                }
                pinyinCache[lbl] = pyPart
                if (pyPart.isNotEmpty()) sb.append(' ').append(pyPart)
            }
        }
        return sb.toString()
    }

    internal fun buildPinyinIndex(transliteratedLower: String): String {
        val noSpace = StringBuilder(transliteratedLower.length)
        val initials = StringBuilder(16)
        var atTokenStart = true
        for (i in transliteratedLower.indices) {
            val c = transliteratedLower[i]
            val isSep = c.isWhitespace() || (!c.isLetterOrDigit())
            if (!isSep) {
                noSpace.append(c)
                if (atTokenStart) {
                    initials.append(c)
                    atTokenStart = false
                }
            } else {
                atTokenStart = true
            }
        }
        return "$transliteratedLower $noSpace $initials"
    }

    internal fun containsNonAscii(text: String): Boolean {
        for (i in text.indices) {
            if (text[i].code > 0x7F) return true
        }
        return false
    }

    internal fun resolveFavorites(byPkg: Map<String, AppCatalogEntry>): List<AppCatalogEntry> {
        val out = ArrayList<AppCatalogEntry>(preferredFavoriteGroups.size)
        for (group in preferredFavoriteGroups) {
            for (pkg in group) {
                val found = byPkg[pkg]
                if (found != null) {
                    out.add(found)
                    break
                }
            }
        }
        return out
    }

    private fun getTransliterator(): Transliterator? {
        if (!transliteratorInit) {
            synchronized(this) {
                if (!transliteratorInit) {
                    cachedTransliterator = try {
                        Transliterator.getInstance("Han-Latin; NFD; [:Nonspacing Mark:] Remove; NFC")
                    } catch (_: Throwable) {
                        null
                    }
                    transliteratorInit = true
                }
            }
        }
        return cachedTransliterator
    }

    private fun scanLauncherApps(context: Context): List<AppCatalogEntry> {
        val pm = context.packageManager
        val selfPkg = context.packageName
        val launcherCls = LauncherActivity::class.java.name
        val query = Intent(Intent.ACTION_MAIN, null).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = pm.queryIntentActivities(query, 0)
        val transliterator = getTransliterator()
        val transliterateFn: ((String) -> String)? = if (transliterator != null) {
            { s -> transliterator.transliterate(s) }
        } else {
            null
        }

        val items = ArrayList<AppCatalogEntry>(resolved.size)
        for (ri in resolved) {
            val ai = ri.activityInfo ?: continue
            val pkg = ai.packageName ?: continue
            val cls = ai.name ?: continue
            if (selfPkg == pkg && launcherCls == cls) continue
            val label = try {
                ri.loadLabel(pm).toString()
            } catch (_: Throwable) {
                pkg
            }
            val orientation = ai.screenOrientation
            val portrait = orientation == ActivityInfo.SCREEN_ORIENTATION_PORTRAIT ||
                orientation == ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT ||
                orientation == ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT ||
                orientation == ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT
            val labelLower = label.lowercase(Locale.ROOT)
            val blob = buildSearchBlob(label, pkg, transliterateFn)
            items.add(AppCatalogEntry(label, pkg, cls, portrait, blob, labelLower))
        }
        items.sortWith(compareBy<AppCatalogEntry> { it.labelLower }.thenBy { it.pkg })
        return items
    }

    private fun publish(items: List<AppCatalogEntry>) {
        val map = LinkedHashMap<String, AppCatalogEntry>(items.size)
        for (item in items) {
            map.putIfAbsent(item.pkg, item)
            labelFallbackCache[item.pkg] = item.label
        }
        cachedList = items
        cachedByPkg = map
        loadedOnce = true
        _entries.value = items
        if (listeners.isNotEmpty()) {
            mainHandler.post {
                for (listener in listeners) {
                    try {
                        listener.onCatalogUpdated(items)
                    } catch (_: Throwable) {
                    }
                }
            }
        }
    }

    private fun evictPackage(pkg: String?) {
        if (pkg.isNullOrEmpty()) return
        labelFallbackCache.remove(pkg)
        synchronized(drawableCache) { drawableCache.remove(pkg) }
        synchronized(bitmapCache) { bitmapCache.remove(pkg) }
    }

    private fun registerPackageReceiver(context: Context) {
        if (!receiverRegistered.compareAndSet(false, true)) return
        val appCtx = context.applicationContext
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        }
        val rx = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                val pkg = intent?.data?.schemeSpecificPart
                evictPackage(pkg)
                refreshAsync(appCtx, force = true)
            }
        }
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                appCtx.registerReceiver(rx, filter, Context.RECEIVER_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                appCtx.registerReceiver(rx, filter)
            }
        } catch (_: Throwable) {
            receiverRegistered.set(false)
        }
    }

    private fun drawableToBitmap(drawable: Drawable, targetPx: Int): Bitmap? {
        if (drawable is BitmapDrawable && drawable.bitmap != null && !drawable.bitmap.isRecycled) {
            val src = drawable.bitmap
            if (src.width <= targetPx && src.height <= targetPx) {
                return src
            }
            return Bitmap.createScaledBitmap(src, targetPx, targetPx, true)
        }
        val bmp = Bitmap.createBitmap(targetPx, targetPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        drawable.setBounds(0, 0, targetPx, targetPx)
        drawable.draw(canvas)
        return bmp
    }
}
