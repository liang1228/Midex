package com.midex.daemon;

import static org.junit.Assert.*;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import org.junit.Test;

public final class DaemonSecurityAndLogBufferTest {
    private static final String VALID_CERT =
            "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    private static final String OTHER_CERT =
            "fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210";
    private static final String ZERO_CERT =
            "0000000000000000000000000000000000000000000000000000000000000000";

    @Test
    public void certPinningMatchesAndFailsClosed() {
        assertTrue(DaemonSecurity.isValidSha256Hex(VALID_CERT));
        assertFalse(DaemonSecurity.isValidSha256Hex("short"));
        assertFalse(DaemonSecurity.isValidSha256Hex(VALID_CERT.substring(0, 63) + "g"));
        assertFalse(DaemonSecurity.isPinnedCertConfigured(ZERO_CERT));
        assertTrue(DaemonSecurity.isPinnedCertConfigured(VALID_CERT));

        assertTrue(DaemonSecurity.matchesPinnedCertSha256(VALID_CERT, VALID_CERT.toUpperCase()));
        assertFalse(DaemonSecurity.matchesPinnedCertSha256(VALID_CERT, OTHER_CERT));
        assertFalse(DaemonSecurity.matchesPinnedCertSha256(ZERO_CERT, ZERO_CERT));
        assertFalse(DaemonSecurity.matchesPinnedCertSha256(null, VALID_CERT));
        assertFalse(DaemonSecurity.matchesPinnedCertSha256(VALID_CERT, null));
    }

    @Test
    public void sha256HexMatchesKnownVectors() {
        assertEquals(
                "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
                DaemonSecurity.sha256Hex(new byte[0]));
        assertEquals("", DaemonSecurity.sha256Hex(null));
    }

    @Test
    public void callerAuthorizationEnforcesVerifiedHelperAndPrivilegedMode() {
        int myUid = 2000;
        int helperUid = 10248;
        int attackerUid = 10399;

        // Standard transactions
        assertTrue(DaemonSecurity.isAuthorizedCaller(0, myUid, helperUid, false));
        assertTrue(DaemonSecurity.isAuthorizedCaller(1000, myUid, helperUid, false));
        assertTrue(DaemonSecurity.isAuthorizedCaller(2000, myUid, helperUid, false));
        assertTrue(DaemonSecurity.isAuthorizedCaller(helperUid, myUid, helperUid, false));
        assertFalse(DaemonSecurity.isAuthorizedCaller(attackerUid, myUid, helperUid, false));
        assertFalse(DaemonSecurity.isAuthorizedCaller(helperUid, myUid, -1, false));
        assertFalse(DaemonSecurity.isAuthorizedCaller(-1, myUid, helperUid, false));

        // Root-or-helper-only transaction (e.g. code 50 display override)
        assertTrue(DaemonSecurity.isAuthorizedCaller(0, myUid, helperUid, true));
        assertTrue(DaemonSecurity.isAuthorizedCaller(helperUid, myUid, helperUid, true));
        assertFalse(DaemonSecurity.isAuthorizedCaller(2000, myUid, helperUid, true));
        assertFalse(DaemonSecurity.isAuthorizedCaller(1000, myUid, helperUid, true));
        assertFalse(DaemonSecurity.isAuthorizedCaller(attackerUid, myUid, helperUid, true));
        assertFalse(DaemonSecurity.isAuthorizedCaller(helperUid, myUid, -1, true));
    }

    @Test
    public void generatedBuildConfigPinsNonZeroCertAndDescriptor() {
        assertEquals("com.midex.app", MidexBuildConfig.HELPER_PACKAGE);
        assertEquals("com.midex.daemon.IMidexBridge", MidexBuildConfig.BINDER_DESC);
        assertTrue(DaemonSecurity.isPinnedCertConfigured(MidexBuildConfig.EXPECTED_HELPER_CERT_SHA256));
    }

    @Test
    public void daemonLogBufferBoundsLinesAndReadsFileTail() throws Exception {
        DaemonLogBuffer buf = new DaemonLogBuffer(16, 4096);
        for (int i = 0; i < 30; i++) {
            buf.appendLine("I", "line-" + i);
        }
        assertEquals(16, buf.size());
        String snap = buf.snapshotText(5);
        assertTrue(snap.contains("line-29"));
        assertTrue(snap.contains("line-25"));
        assertFalse(snap.contains("line-24"));

        File tmp = File.createTempFile("midex-log-tail", ".log");
        try {
            try (FileOutputStream fos = new FileOutputStream(tmp)) {
                for (int i = 0; i < 100; i++) {
                    fos.write(("daemon-entry-" + i + "\n").getBytes(StandardCharsets.UTF_8));
                }
            }
            String tail = DaemonLogBuffer.readTailFromFiles(128, "/nonexistent/midex.log", tmp.getAbsolutePath());
            assertTrue(tail.contains("daemon-entry-99"));
            assertFalse(tail.contains("daemon-entry-0\n"));
        } finally {
            tmp.delete();
        }
    }
}
