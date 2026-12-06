package com.midex.app.bootstrap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AdbHostGuardAndScriptsTest {

    @Test
    fun hostGuardAllowsOnlyLoopbackOrLocalDeviceInterfaces() {
        val localIps = setOf("192.168.1.42", "fe80::1234:5678")

        assertTrue(AdbHostGuard.isAllowedLocalHost("127.0.0.1", localIps))
        assertTrue(AdbHostGuard.isAllowedLocalHost("localhost", localIps))
        assertTrue(AdbHostGuard.isAllowedLocalHost("::1", localIps))
        assertTrue(AdbHostGuard.isAllowedLocalHost("[::1]", localIps))
        assertTrue(AdbHostGuard.isAllowedLocalHost("192.168.1.42", localIps))
        assertTrue(AdbHostGuard.isAllowedLocalHost("[fe80::1234:5678%wlan0]", localIps))

        assertFalse(AdbHostGuard.isAllowedLocalHost("192.168.1.99", localIps))
        assertFalse(AdbHostGuard.isAllowedLocalHost("8.8.8.8", localIps))
        assertFalse(AdbHostGuard.isAllowedLocalHost("evil.example.com", localIps))
        assertFalse(AdbHostGuard.isAllowedLocalHost("127.0.0.1;id", localIps))
        assertFalse(AdbHostGuard.isAllowedLocalHost("192.168.1.42 && rm -rf /", localIps))
        assertFalse(AdbHostGuard.isAllowedLocalHost("", localIps))
        assertFalse(AdbHostGuard.isAllowedLocalHost(null, localIps))
    }

    @Test
    fun portAndPairingInputValidation() {
        assertTrue(AdbHostGuard.isValidPort(1))
        assertTrue(AdbHostGuard.isValidPort(37123))
        assertTrue(AdbHostGuard.isValidPort(65535))
        assertFalse(AdbHostGuard.isValidPort(0))
        assertFalse(AdbHostGuard.isValidPort(-5))
        assertFalse(AdbHostGuard.isValidPort(65536))

        assertTrue(AdbHostGuard.isValidPairingCode("123456"))
        assertTrue(AdbHostGuard.isValidPairingCode(" 009876 "))
        assertFalse(AdbHostGuard.isValidPairingCode("12345"))
        assertFalse(AdbHostGuard.isValidPairingCode("1234567"))
        assertFalse(AdbHostGuard.isValidPairingCode("12345a"))
        assertFalse(AdbHostGuard.isValidPairingCode(null))

        val p1 = AdbHostGuard.parsePairingInput("482910", "192.168.1.2", 37111)
        assertEquals("192.168.1.2", p1.host)
        assertEquals(37111, p1.port)
        assertEquals("482910", p1.code)

        val p2 = AdbHostGuard.parsePairingInput("482910：41234", "192.168.1.2", 37111)
        assertEquals(41234, p2.port)
        assertEquals("482910", p2.code)

        val p3 = AdbHostGuard.parsePairingInput("192.168.1.9:43210 654321", "127.0.0.1", 0)
        assertEquals("192.168.1.9", p3.host)
        assertEquals(43210, p3.port)
        assertEquals("654321", p3.code)
    }

    @Test
    fun randomHexAndExclusiveScriptsEnforceHardeningInvariants() {
        val r1 = DaemonBootstrapScripts.randomHex16()
        val r2 = DaemonBootstrapScripts.randomHex16()
        assertEquals(16, r1.length)
        assertTrue(r1.all { it in '0'..'9' || it in 'a'..'f' })
        assertNotEquals(r1, r2)

        val sha = "a".repeat(64)
        val stage = DaemonBootstrapScripts.buildExclusiveStdinStageScript("/data/local/tmp/midex-shell/tmp.jar", false)
        assertTrue(stage.contains("set -C"))
        assertTrue(stage.contains("chmod 444"))
        assertTrue(stage.contains("[ -L "))

        val postPush = DaemonBootstrapScripts.buildWirelessPostPushScript(
            remoteTmp = "/data/local/tmp/midex-shell/tmp.jar",
            pushedOk = true,
            userId = 0,
            expectedSha256 = sha,
        )
        assertTrue(postPush.contains("pm path --user 0 com.midex.app"))
        assertTrue(postPush.contains("dd if="))
        assertTrue(postPush.contains("sha256sum"))
        assertTrue(postPush.contains("--verify-helper"))
        assertTrue(postPush.contains("--stop"))
        assertTrue(postPush.contains("chmod 444"))
        assertFalse("must not invoke Toybox-incompatible unzip -tq", postPush.contains("unzip -tq"))

        val shizukuRoot = DaemonBootstrapScripts.buildShizukuLaunchScript(
            remoteTmp = "/data/local/tmp/mdx_test.jar",
            expectedSha256 = sha,
            isRootSui = true,
        )
        assertTrue(shizukuRoot.contains(DaemonBootstrapScripts.ROOT_JAR))
        assertTrue(shizukuRoot.contains("--verify-helper"))
        assertTrue(shizukuRoot.contains("--stop"))
    }

    @Test
    fun pcAdbCommandIsCrossShellSafeWithZeroDollarVariables() {
        val cmd = DaemonBootstrapScripts.buildPcAdbCommand()
        assertFalse("PC ADB command must not contain '$' variable expansion", cmd.contains('$'))
        assertFalse("PC ADB command must not contain backticks", cmd.contains('`'))
        assertFalse("PC ADB command must not use unzip -tq", cmd.contains("unzip -tq"))
        assertFalse("PC ADB command must not use Toybox-unsupported xargs -I", cmd.contains("xargs -I"))
        assertTrue(cmd.contains("pm path com.midex.app"))
        assertTrue(cmd.contains("sed 's#.*#"))
        assertTrue(cmd.contains("chmod 444"))
        assertTrue(cmd.contains("--verify-helper"))
        assertTrue(cmd.contains("--stop"))
        assertTrue(cmd.contains("com.midex.daemon.MidexDaemon"))
    }
}
