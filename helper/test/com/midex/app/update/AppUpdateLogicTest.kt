package com.midex.app.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateLogicTest {

    @Test
    fun urlAllowlistRejectsNonHttpsAndUntrustedHosts() {
        assertTrue(AppUpdateLogic.isAllowedReleaseUrl("https://api.github.com/repos/liang1228/Midex/releases/latest"))
        assertTrue(AppUpdateLogic.isAllowedReleaseUrl("https://github.com/liang1228/Midex/releases/download/v1.0.0/midex-v1.0.0.apk"))
        assertTrue(AppUpdateLogic.isAllowedReleaseUrl("https://objects.githubusercontent.com/github-production-release-asset/123"))
        assertTrue(AppUpdateLogic.isAllowedReleaseUrl("https://release-assets.githubusercontent.com/test.apk"))
        assertTrue(AppUpdateLogic.isAllowedReleaseUrl("https://gh-proxy.com/https://github.com/liang1228/Midex/releases/download/v1.0.0/midex.apk"))
        assertTrue(AppUpdateLogic.isAllowedReleaseUrl("https://ghfast.top/https://github.com/liang1228/Midex/releases/download/v1.0.0/midex.apk"))

        assertFalse(AppUpdateLogic.isAllowedReleaseUrl("http://github.com/liang1228/Midex/releases/latest"))
        assertFalse(AppUpdateLogic.isAllowedReleaseUrl("https://evil.example.com/midex.apk"))
        assertFalse(AppUpdateLogic.isAllowedReleaseUrl("https://github.com.evil.com/midex.apk"))
        assertFalse(AppUpdateLogic.isAllowedReleaseUrl("https://user:pass@github.com/liang1228/Midex"))
        assertFalse(AppUpdateLogic.isAllowedReleaseUrl("https://github.com:8443/liang1228/Midex"))
        assertFalse(AppUpdateLogic.isAllowedReleaseUrl("file:///data/local/tmp/evil.apk"))
        assertFalse(AppUpdateLogic.isAllowedReleaseUrl(""))
        assertFalse(AppUpdateLogic.isAllowedReleaseUrl(null))
    }

    @Test
    fun downloadRouteWrappingIsIdempotent() {
        val raw = "https://github.com/liang1228/Midex/releases/download/v1.0.0/midex-v1.0.0.apk"
        assertEquals(raw, AppUpdateLogic.DownloadRoute.DIRECT.wrapUrl(raw))
        val proxied = AppUpdateLogic.DownloadRoute.GH_PROXY.wrapUrl(raw)
        assertEquals("https://gh-proxy.com/$raw", proxied)
        assertEquals(proxied, AppUpdateLogic.DownloadRoute.GH_PROXY.wrapUrl(proxied))
        assertEquals("https://ghfast.top/$raw", AppUpdateLogic.DownloadRoute.GHFAST.wrapUrl(raw))
    }

    @Test
    fun semverComparisonHandlesPrereleasesAndVPrefix() {
        assertTrue(AppUpdateLogic.isNewerVersion("v1.0.1", "1.0.0"))
        assertTrue(AppUpdateLogic.isNewerVersion("0.10.0", "0.2.9"))
        assertTrue(AppUpdateLogic.isNewerVersion("1.0.0", "1.0.0-rc.1"))
        assertTrue(AppUpdateLogic.isNewerVersion("1.0.0-rc.2", "1.0.0-rc.1"))
        assertTrue(AppUpdateLogic.isNewerVersion("1.0.0-rc.1", "1.0.0-beta.9"))
        assertFalse(AppUpdateLogic.isNewerVersion("v0.0.1", "0.0.1"))
        assertFalse(AppUpdateLogic.isNewerVersion("0.0.1", "0.0.2"))
        assertEquals(0, AppUpdateLogic.compareVersions("v1.2.3+build9", "1.2.3"))
    }

    @Test
    fun parsesReleaseJsonSelectsSignedApkAndExtractsDigests() {
        val sha = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
        val json = """
            {
              "tag_name": "v1.2.0",
              "name": "Midex v1.2.0",
              "draft": false,
              "html_url": "https://github.com/liang1228/Midex/releases/tag/v1.2.0",
              "published_at": "2026-11-25T00:00:00Z",
              "body": "- Added Shizuku activation\n- Hardened IPC",
              "assets": [
                {
                  "name": "midex-v1.2.0-unsigned.apk",
                  "size": 12000000,
                  "browser_download_url": "https://github.com/liang1228/Midex/releases/download/v1.2.0/midex-v1.2.0-unsigned.apk"
                },
                {
                  "name": "refresh-unlock-v1.2.0.apk",
                  "size": 500000,
                  "browser_download_url": "https://github.com/liang1228/Midex/releases/download/v1.2.0/refresh-unlock-v1.2.0.apk"
                },
                {
                  "name": "midex-v1.2.0.apk",
                  "size": 14500000,
                  "digest": "sha256:$sha",
                  "browser_download_url": "https://github.com/liang1228/Midex/releases/download/v1.2.0/midex-v1.2.0.apk"
                },
                {
                  "name": "midex-v1.2.0.apk.sha256",
                  "size": 88,
                  "browser_download_url": "https://github.com/liang1228/Midex/releases/download/v1.2.0/midex-v1.2.0.apk.sha256"
                }
              ]
            }
        """.trimIndent()

        val rel = AppUpdateLogic.parseLatestReleaseJson(json)
        assertNotNull(rel)
        rel!!
        assertEquals("v1.2.0", rel.tagName)
        assertEquals("1.2.0", rel.versionName)
        assertEquals("midex-v1.2.0.apk", rel.apkAssetName)
        assertEquals(14500000L, rel.apkSizeBytes)
        assertEquals(sha, rel.expectedSha256)
        assertEquals(
            "https://github.com/liang1228/Midex/releases/download/v1.2.0/midex-v1.2.0.apk.sha256",
            rel.sha256AssetUrl,
        )
    }

    @Test
    fun rejectsUnsignedOnlyOrDraftOrUntrustedUrlReleaseJson() {
        val unsignedOnly = """
            {
              "tag_name": "v1.2.0",
              "draft": false,
              "assets": [
                {
                  "name": "midex-v1.2.0-unsigned.apk",
                  "size": 12000000,
                  "browser_download_url": "https://github.com/liang1228/Midex/releases/download/v1.2.0/midex-v1.2.0-unsigned.apk"
                }
              ]
            }
        """.trimIndent()
        assertNull(AppUpdateLogic.parseLatestReleaseJson(unsignedOnly))

        val untrusted = """
            {
              "tag_name": "v1.2.0",
              "draft": false,
              "assets": [
                {
                  "name": "midex-v1.2.0.apk",
                  "size": 12000000,
                  "browser_download_url": "https://evil.example.com/midex-v1.2.0.apk"
                }
              ]
            }
        """.trimIndent()
        assertNull(AppUpdateLogic.parseLatestReleaseJson(untrusted))
    }

    @Test
    fun sha256TextParserAndRedirectFallback() {
        val h1 = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        val h2 = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
        assertEquals(h1, AppUpdateLogic.parseSha256Text("$h1  midex-v1.2.0.apk", "midex-v1.2.0.apk"))
        assertEquals(
            h2,
            AppUpdateLogic.parseSha256Text("$h1  other.apk\n$h2 *midex-v1.2.0.apk", "midex-v1.2.0.apk"),
        )
        assertNull(AppUpdateLogic.parseSha256Text("not-a-hash", "midex-v1.2.0.apk"))

        val fallback = AppUpdateLogic.buildFallbackReleaseFromTagRedirect(
            "https://github.com/liang1228/Midex/releases/tag/v1.3.0",
        )
        assertNotNull(fallback)
        assertEquals("v1.3.0", fallback!!.tagName)
        assertEquals("midex-v1.3.0.apk", fallback.apkAssetName)
        assertEquals(
            "https://github.com/liang1228/Midex/releases/download/v1.3.0/midex-v1.3.0.apk.sha256",
            fallback.sha256AssetUrl,
        )
        assertNull(AppUpdateLogic.buildFallbackReleaseFromTagRedirect("https://evil.com/liang1228/Midex/releases/tag/v1.3.0"))
    }
}
