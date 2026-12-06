package com.midex.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppCatalogRepositoryTest {
    @Test
    fun pinyinSearchBlobAndFilteringMatchChinesePinyinInitialsAndPackage() {
        val fakeTransliterator: (String) -> String = { text ->
            when (text) {
                "微信" -> "wei xin"
                "设置" -> "she zhi"
                "哔哩哔哩" -> "bi li bi li"
                else -> text
            }
        }
        val entries = listOf(
            AppCatalogEntry(
                label = "微信",
                pkg = "com.tencent.mm",
                cls = "com.tencent.mm.ui.LauncherUI",
                portrait = true,
                searchBlob = AppCatalogRepository.buildSearchBlob("微信", "com.tencent.mm", fakeTransliterator),
                labelLower = "微信",
            ),
            AppCatalogEntry(
                label = "设置",
                pkg = "com.android.settings",
                cls = "com.android.settings.Settings",
                portrait = false,
                searchBlob = AppCatalogRepository.buildSearchBlob("设置", "com.android.settings", fakeTransliterator),
                labelLower = "设置",
            ),
            AppCatalogEntry(
                label = "Chrome",
                pkg = "com.android.chrome",
                cls = "com.google.android.apps.chrome.Main",
                portrait = false,
                searchBlob = AppCatalogRepository.buildSearchBlob("Chrome", "com.android.chrome", fakeTransliterator),
                labelLower = "chrome",
            ),
        )

        assertEquals(3, AppCatalogRepository.filterEntries(entries, "").size)
        assertEquals(listOf("com.tencent.mm"), AppCatalogRepository.filterEntries(entries, "wx").map { it.pkg })
        assertEquals(listOf("com.tencent.mm"), AppCatalogRepository.filterEntries(entries, "weixin").map { it.pkg })
        assertEquals(listOf("com.tencent.mm"), AppCatalogRepository.filterEntries(entries, "微信").map { it.pkg })
        assertEquals(listOf("com.android.settings"), AppCatalogRepository.filterEntries(entries, "sz").map { it.pkg })
        assertEquals(listOf("com.android.chrome"), AppCatalogRepository.filterEntries(entries, "CHROME").map { it.pkg })
        assertEquals(listOf("com.android.chrome"), AppCatalogRepository.filterEntries(entries, "android.chrome").map { it.pkg })
    }

    @Test
    fun asciiDetectionSkipsTransliteratorForLatinNames() {
        assertFalse(AppCatalogRepository.containsNonAscii("Chrome 123"))
        assertTrue(AppCatalogRepository.containsNonAscii("微信"))
        assertTrue(AppCatalogRepository.containsNonAscii("B站 App"))

        var calls = 0
        val blob = AppCatalogRepository.buildSearchBlob("Termux", "com.termux") {
            calls++
            it
        }
        assertEquals(0, calls)
        assertTrue(blob.contains("termux"))
    }

    @Test
    fun resolveFavoritesPicksPreferredInstalledAppsInOrder() {
        val byPkg = mapOf(
            "com.android.chrome" to AppCatalogEntry("Chrome", "com.android.chrome", "Main", false, "chrome", "chrome"),
            "com.miui.gallery" to AppCatalogEntry("相册", "com.miui.gallery", "Main", false, "xiangce", "相册"),
            "com.android.settings" to AppCatalogEntry("设置", "com.android.settings", "Main", false, "shezhi", "设置"),
        )
        val favs = AppCatalogRepository.resolveFavorites(byPkg)
        assertEquals(listOf("com.android.chrome", "com.miui.gallery", "com.android.settings"), favs.map { it.pkg })
    }
}
