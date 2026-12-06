package com.midex.daemon;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;

/**
 * Pure-JVM security helpers for Midex daemon IPC authentication and signing certificate pinning.
 */
public final class DaemonSecurity {
    private static final String PLACEHOLDER_CERT =
            "0000000000000000000000000000000000000000000000000000000000000000";

    private DaemonSecurity() {}

    public static boolean isTrustedServerUid(int uid) {
        return uid == 0 || uid == 1000 || uid == 2000;
    }

    public static boolean isValidSha256Hex(String hex) {
        if (hex == null || hex.length() != 64) return false;
        for (int i = 0; i < 64; i++) {
            char c = hex.charAt(i);
            boolean ok = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
            if (!ok) return false;
        }
        return true;
    }

    public static boolean isPinnedCertConfigured(String expectedHex) {
        return isValidSha256Hex(expectedHex) && !PLACEHOLDER_CERT.equalsIgnoreCase(expectedHex);
    }

    public static String sha256Hex(byte[] data) {
        if (data == null) return "";
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(data);
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(String.format(Locale.US, "%02x", b & 0xff));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    /**
     * Constant-time comparison of two SHA-256 hex strings.
     * Fails closed when either string is invalid or matches the zero placeholder.
     */
    public static boolean matchesPinnedCertSha256(String expectedHex, String actualHex) {
        if (!isPinnedCertConfigured(expectedHex) || !isValidSha256Hex(actualHex)) {
            return false;
        }
        String a = expectedHex.toLowerCase(Locale.US);
        String b = actualHex.toLowerCase(Locale.US);
        int diff = 0;
        for (int i = 0; i < 64; i++) {
            diff |= (a.charAt(i) ^ b.charAt(i));
        }
        return diff == 0;
    }

    /**
     * Evaluates whether {@code callingUid} is authorized to invoke daemon Binder transactions.
     *
     * @param callingUid       the incoming Binder or peer credential UID
     * @param myUid            the daemon's own process UID
     * @param verifiedHelperUid cert-pinned UID of {@code com.midex.app}, or {@code -1} if unverified
     * @param rootOrHelperOnly true for privileged display overrides (e.g. code 50)
     */
    public static boolean isAuthorizedCaller(
            int callingUid, int myUid, int verifiedHelperUid, boolean rootOrHelperOnly) {
        if (callingUid < 0) return false;
        if (callingUid == 0) return true;
        if (!rootOrHelperOnly && (callingUid == myUid || isTrustedServerUid(callingUid))) {
            return true;
        }
        return verifiedHelperUid > 0 && callingUid == verifiedHelperUid;
    }
}
