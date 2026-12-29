// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

package features.vless

import android.net.TrafficStats
import android.os.Build
import com.topjohnwu.superuser.Shell
import java.io.File
import java.net.NetworkInterface

internal object PhysicalThroughputSampler {
    private val ExcludedPrefixes = listOf(
        "lo",
        "tun",
        "tap",
        "ppp",
        "wg",
        "v4-", // 464XLAT clat virtual interface layered on top of rmnet_data* (double-counts IPv4)
        "dummy",
        "veth",
        "docker",
        "ifb",
        "sit",
        "ip6tnl",
        "ip_vti",
        "ip6_vti",
        "gre",
        "rmnet_r_ims",
        "rmnet_ims",
        "p2p",
        "br-",
        "bond",
    )

    private val IncludedPrefixes = listOf(
        "rmnet",
        "ccmni",
        "wlan",
        "eth",
        "pdp",
        "seth",
        "wwan",
    )

    fun isPhysicalWanInterface(rawName: String): Boolean {
        val name = rawName.trim().lowercase()
        if (name.isEmpty()) return false
        if (ExcludedPrefixes.any { prefix -> name == prefix || name.startsWith(prefix) }) {
            return false
        }
        return IncludedPrefixes.any { prefix -> name.startsWith(prefix) }
    }

    /**
     * Sums RX bytes from `/proc/net/dev` strictly across physical WAN interfaces,
     * excluding `tun*`, `v4-rmnet*` (464XLAT), loopback, and IMS interfaces so active VPNs
     * never double- or triple-count throughput.
     */
    fun parseProcNetDevRxBytes(procNetDevText: String): Long? {
        var total = 0L
        var matched = false
        procNetDevText.lineSequence().forEach { line ->
            val colon = line.indexOf(':')
            if (colon <= 0) return@forEach
            val iface = line.substring(0, colon).trim()
            if (!isPhysicalWanInterface(iface)) return@forEach
            val fields = line.substring(colon + 1).trim().split(Regex("\\s+"))
            val rx = fields.firstOrNull()?.toLongOrNull() ?: return@forEach
            if (rx >= 0L) {
                total += rx
                matched = true
            }
        }
        return if (matched) total else null
    }

    internal fun selectPhysicalRxBytes(
        hasActiveVpn: Boolean,
        isWifiActive: Boolean,
        procNetDevRxBytes: () -> Long?,
        mobileRxBytes: () -> Long,
        totalRxBytes: () -> Long,
    ): Long {
        procNetDevRxBytes()?.let { return it }
        if (hasActiveVpn) {
            // AOSP TrafficStats.getMobileRxBytes() excludes tun* interfaces; safe when not on Wi-Fi.
            if (!isWifiActive) {
                val mobile = mobileRxBytes()
                if (mobile >= 0L) return mobile
            }
            // Refuse to fall back to TrafficStats.getTotalRxBytes() while a VPN tun* is active,
            // because it sums both physical WAN + tun0 (showing fake 2x-3x speed).
            return -1L
        }
        val total = totalRxBytes()
        return if (total >= 0L) total else -1L
    }

    fun readPhysicalRxBytes(
        hasActiveVpn: Boolean,
        isWifiActive: Boolean,
        isRootMode: Boolean,
    ): Long {
        return selectPhysicalRxBytes(
            hasActiveVpn = hasActiveVpn,
            isWifiActive = isWifiActive,
            procNetDevRxBytes = {
                (readProcNetDevDirect() ?: readTrafficStatsCounters())?.let(::parseProcNetDevRxBytes)
                    ?: if (hasActiveVpn && isWifiActive && isRootMode) {
                        readProcNetDevViaRoot()?.let(::parseProcNetDevRxBytes)
                    } else {
                        null
                    }
            },
            mobileRxBytes = { TrafficStats.getMobileRxBytes() },
            totalRxBytes = { TrafficStats.getTotalRxBytes() },
        )
    }

    /**
     * The same counters without root, in `/proc/net/dev` layout. Android hides that file from apps
     * but lets them ask for the totals of one interface from Android 12.
     */
    fun readTrafficStatsCounters(): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        return runCatching {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty().map(NetworkInterface::getName)
        }.getOrNull()?.let { names ->
            formatInterfaceCounters(names, TrafficStats::getRxBytes, TrafficStats::getTxBytes)
        }
    }

    fun formatInterfaceCounters(
        interfaceNames: List<String>,
        rxBytes: (String) -> Long,
        txBytes: (String) -> Long,
    ): String? {
        return interfaceNames.filter(::isPhysicalWanInterface).mapNotNull { name ->
            val rx = rxBytes(name)
            val tx = txBytes(name)
            if (rx < 0L || tx < 0L) null else "$name: $rx 0 0 0 0 0 0 0 $tx"
        }.takeIf(List<String>::isNotEmpty)?.joinToString("\n")
    }

    private fun readProcNetDevDirect(): String? {
        return try {
            val file = File("/proc/net/dev")
            if (file.canRead()) file.readText() else null
        } catch (_: Throwable) {
            null
        }
    }

    private fun readProcNetDevViaRoot(): String? {
        return try {
            val shell = Shell.getCachedShell() ?: return null
            if (!shell.isRoot) return null
            val res = shell.newJob().add("cat /proc/net/dev").exec()
            if (res.isSuccess) res.out.joinToString("\n") else null
        } catch (_: Throwable) {
            null
        }
    }
}
