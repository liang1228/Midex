package com.midex.app.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticSanitizerAndLogStoreTest {

    @Test
    fun sanitizerRedactsSecretsPathsPinsMacAndPrivateLanIps() {
        val raw = """
            path=/Users/alice/midex /home/bob/work /storage/emulated/0/Download /data/user/10/com.midex.app
            auth=Bearer eyJhbGciOiJIUzI1NiJ9.secretpayload
            gh=ghp_1234567890abcdefABCDEF sentry=sntry_abcdef123456789
            cmd=adb pair 192.168.31.88:37123 482910 配对码: 654321
            wifi ssid=Office5G password=supersecret token=xyz987
            mac=AA:BB:CC:DD:EE:FF lan10=10.12.34.56 lan172=172.16.8.9
            keep=127.0.0.1 2560x1440@120Hz
        """.trimIndent()

        val cleaned = DiagnosticSanitizer.sanitizeText(raw)
        assertFalse(cleaned.contains("alice"))
        assertFalse(cleaned.contains("bob"))
        assertFalse(cleaned.contains("/storage/emulated/0"))
        assertFalse(cleaned.contains("/data/user/10"))
        assertFalse(cleaned.contains("secretpayload"))
        assertFalse(cleaned.contains("ghp_1234567890"))
        assertFalse(cleaned.contains("sntry_abcdef"))
        assertFalse(cleaned.contains("482910"))
        assertFalse(cleaned.contains("654321"))
        assertFalse(cleaned.contains("Office5G"))
        assertFalse(cleaned.contains("supersecret"))
        assertFalse(cleaned.contains("xyz987"))
        assertFalse(cleaned.contains("AA:BB:CC:DD:EE:FF"))
        assertFalse(cleaned.contains("192.168.31.88"))
        assertFalse(cleaned.contains("10.12.34.56"))
        assertFalse(cleaned.contains("172.16.8.9"))

        assertTrue(cleaned.contains("192.168.*.*"))
        assertTrue(cleaned.contains("10.*.*.*"))
        assertTrue(cleaned.contains("172.16.*.*"))
        assertTrue(cleaned.contains("127.0.0.1"))
        assertTrue(cleaned.contains("2560x1440@120Hz"))
    }

    @Test
    fun logRingBoundsEntriesAndReportFiltersCorrectly() {
        val ring = MidexLogRing(capacity = 20)
        for (i in 1..25) {
            ring.append(MidexLogLevel.INFO, "Boot", "event-$i")
        }
        ring.append(MidexLogLevel.WARN, "Shizuku", "permission pending")
        ring.append(MidexLogLevel.ERROR, "Updater", "token=secret123 failed")

        val snap = ring.snapshot()
        assertEquals(20, snap.size)
        assertFalse(snap.any { it.message == "event-1" })
        assertEquals("Updater", snap.last().tag)

        val errorsOnly = DiagnosticSanitizer.filterEntries(snap, MidexLogLevel.ERROR, "")
        assertEquals(1, errorsOnly.size)

        val searched = DiagnosticSanitizer.filterEntries(snap, null, "shizuku")
        assertEquals(1, searched.size)

        val report = DiagnosticSanitizer.buildSanitizedReport(
            appVersion = "v0.0.1 (28)",
            deviceSummary = "TestDevice",
            runtimeSummary = "ADB uid=2000",
            displaySummary = "extId=2",
            helperEntries = snap,
            daemonLogText = "daemon started on 192.168.1.55\nadb pair 192.168.1.55:37000 123456",
            generatedAtText = "2026-11-25 04:00:00",
        )
        assertTrue(report.contains("=== Midex 脱敏诊断报告 ==="))
        assertFalse(report.contains("secret123"))
        assertFalse(report.contains("123456"))
        assertFalse(report.contains("192.168.1.55"))
        assertTrue(report.contains("192.168.*.*"))
    }

    @Test
    fun healthChecksDetectLegacyPackagesAndHardKeyboardImeBug() {
        val clean = AppHealthChecks.evaluate(setOf("com.midex.app"), 0)
        assertFalse(clean.hasAnyWarning)
        assertTrue(clean.legacyPackages.isEmpty())
        assertFalse(clean.showImeWithHardKeyboard)

        val both = AppHealthChecks.evaluate(
            setOf("com.midex.app", AppHealthChecks.LEGACY_MAIN_PACKAGE, AppHealthChecks.LEGACY_EXTENSION_PACKAGE),
            1,
        )
        assertTrue(both.hasAnyWarning)
        assertEquals(
            listOf(AppHealthChecks.LEGACY_MAIN_PACKAGE, AppHealthChecks.LEGACY_EXTENSION_PACKAGE),
            both.legacyPackages,
        )
        assertTrue(both.showImeWithHardKeyboard)
    }
}
