package com.midex.app.bootstrap

import java.net.InetAddress
import java.net.NetworkInterface
import java.util.Locale

/**
 * Pure-JVM host validation and pairing input parsing for on-device Wireless Debugging bootstrap.
 * Rejects arbitrary remote hosts or shell metacharacters so bundled ADB can only target this device.
 */
object AdbHostGuard {
    private val ALLOWED_HOST_REGEX = Regex("^[0-9a-fA-F.:]+$")

    data class ParsedPairingInput(
        val host: String,
        val port: Int,
        val code: String,
    )

    /**
     * Validates that [rawHost] is strictly loopback or one of [localDeviceIps].
     * Overload accepts explicit local IP set for deterministic JVM unit testing.
     */
    @JvmStatic
    fun isAllowedLocalHost(rawHost: String?, localDeviceIps: Set<String>): Boolean {
        val host = normalizeHost(rawHost) ?: return false
        if (host == "127.0.0.1" || host.equals("localhost", ignoreCase = true) || host == "::1") {
            return true
        }
        if (!ALLOWED_HOST_REGEX.matches(host)) return false
        val normalizedSet = localDeviceIps.mapNotNull(::normalizeHost).map { it.lowercase(Locale.US) }.toSet()
        return normalizedSet.contains(host.lowercase(Locale.US))
    }

    /** Runtime check against the current device's local network interfaces. */
    @JvmStatic
    fun isAllowedLocalHost(rawHost: String?): Boolean {
        val host = normalizeHost(rawHost) ?: return false
        if (host == "127.0.0.1" || host.equals("localhost", ignoreCase = true) || host == "::1") {
            return true
        }
        if (!ALLOWED_HOST_REGEX.matches(host)) return false
        val localIps = collectLocalInterfaceAddresses()
        if (localIps.contains(host.lowercase(Locale.US))) return true
        return try {
            val addr = InetAddress.getByName(host)
            addr.isLoopbackAddress || NetworkInterface.getByInetAddress(addr) != null
        } catch (_: Throwable) {
            false
        }
    }

    @JvmStatic
    fun isValidPort(port: Int): Boolean = port in 1..65535

    @JvmStatic
    fun isValidPairingCode(rawCode: String?): Boolean {
        val code = rawCode?.trim().orEmpty()
        return code.length == 6 && code.all { it in '0'..'9' }
    }

    @JvmStatic
    fun parsePairingInput(rawInput: String?, defaultHost: String, defaultPort: Int): ParsedPairingInput {
        val cleaned = (rawInput ?: "").trim().replace('：', ':')
        var host = defaultHost
        var port = defaultPort
        var code = ""
        val parts = cleaned.split(Regex("[\\s:]+")).filter { it.isNotEmpty() }
        when {
            parts.size == 1 -> code = parts[0]
            parts.size == 2 -> {
                if (parts[0].length == 6 && parts[1].length != 6) {
                    code = parts[0]
                    port = parts[1].toIntOrNull() ?: port
                } else {
                    port = parts[0].toIntOrNull() ?: port
                    code = parts[1]
                }
            }
            parts.size >= 3 -> {
                host = parts[0]
                port = parts[1].toIntOrNull() ?: port
                code = parts[2]
            }
        }
        return ParsedPairingInput(host = host, port = port, code = code)
    }

    private fun normalizeHost(rawHost: String?): String? {
        var host = rawHost?.trim() ?: return null
        if (host.startsWith("[") && host.endsWith("]") && host.length > 2) {
            host = host.substring(1, host.length - 1)
        }
        host = host.substringBefore('%')
        return host.takeIf { it.isNotEmpty() }
    }

    private fun collectLocalInterfaceAddresses(): Set<String> {
        val out = LinkedHashSet<String>()
        try {
            val ifaces = NetworkInterface.getNetworkInterfaces()
            while (ifaces != null && ifaces.hasMoreElements()) {
                val nif = ifaces.nextElement()
                if (!nif.isUp) continue
                val addrs = nif.inetAddresses
                while (addrs.hasMoreElements()) {
                    val ip = addrs.nextElement().hostAddress?.substringBefore('%')?.lowercase(Locale.US)
                    if (!ip.isNullOrEmpty()) out.add(ip)
                }
            }
        } catch (_: Throwable) {
        }
        return out
    }
}
