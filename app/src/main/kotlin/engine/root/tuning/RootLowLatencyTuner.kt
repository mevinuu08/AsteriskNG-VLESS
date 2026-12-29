// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

package engine.root.tuning

import android.content.Context
import com.topjohnwu.superuser.Shell
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import system.AndroidRootShell

internal data class RootLowLatencyStatus(
    val applied: Boolean = false,
    val congestionControl: String = "",
    val bbrSupported: Boolean = false,
    val appliedCount: Int = 0,
    val error: String? = null,
)

internal data class RootSysctlEntry(
    val key: String,
    val value: String,
    val requiresBbr: Boolean = false,
)

internal object RootLowLatencyProfile {
    val Entries: List<RootSysctlEntry> = listOf(
        // BBR + fq pacing dramatically lowers bufferbloat/RTT spikes on mobile LTE/5G when kernel supports it.
        RootSysctlEntry(key = "net.core.default_qdisc", value = "fq", requiresBbr = true),
        RootSysctlEntry(key = "net.ipv4.tcp_congestion_control", value = "bbr", requiresBbr = true),
        // Prevent congestion-window collapse after short idle gaps (browsing, gaming, keep-alive).
        RootSysctlEntry(key = "net.ipv4.tcp_slow_start_after_idle", value = "0"),
        // Save 1 RTT on compatible reconnects (client + server bits).
        RootSysctlEntry(key = "net.ipv4.tcp_fastopen", value = "3"),
        // Discover effective PMTU automatically to avoid 464XLAT / double-VPN stalls.
        RootSysctlEntry(key = "net.ipv4.tcp_mtu_probing", value = "1"),
        // Limit unsent bytes in local TCP send queue to cut ping spikes under heavy downloads.
        RootSysctlEntry(key = "net.ipv4.tcp_notsent_lowat", value = "131072"),
        // Auto-tuned socket buffers sized for high-throughput mobile LTE/5G without excessive RAM use.
        RootSysctlEntry(key = "net.core.rmem_max", value = "16777216"),
        RootSysctlEntry(key = "net.core.wmem_max", value = "16777216"),
        RootSysctlEntry(key = "net.ipv4.tcp_rmem", value = "4096 131072 16777216"),
        RootSysctlEntry(key = "net.ipv4.tcp_wmem", value = "4096 65536 16777216"),
        RootSysctlEntry(key = "net.ipv4.tcp_window_scaling", value = "1"),
        RootSysctlEntry(key = "net.ipv4.tcp_sack", value = "1"),
        RootSysctlEntry(key = "net.ipv4.tcp_timestamps", value = "1"),
        // Ignored cleanly on newer kernels where tcp_low_latency was removed.
        RootSysctlEntry(key = "net.ipv4.tcp_low_latency", value = "1"),
    )

    private val SafeValueRegex = Regex("^[A-Za-z0-9_ \t-]+$")
    private val AllowedKeys: Set<String> = Entries.mapTo(HashSet(), RootSysctlEntry::key)

    fun sysctlKeyToProcPath(key: String): String? {
        if (key !in AllowedKeys) return null
        return "/proc/sys/" + key.replace('.', '/')
    }

    fun isSafeSysctlValue(value: String): Boolean {
        val trimmed = value.trim()
        return trimmed.isNotEmpty() && trimmed.length <= 64 && SafeValueRegex.matches(trimmed)
    }

    /** Every kernel supports these keys, and their tuned values differ from the Android defaults. */
    fun isLive(readProc: (String) -> String): Boolean {
        return Entries
            .filter { it.key == "net.ipv4.tcp_slow_start_after_idle" || it.key == "net.ipv4.tcp_notsent_lowat" }
            .all { entry -> readProc(checkNotNull(sysctlKeyToProcPath(entry.key))).trim() == entry.value }
    }

    fun hasBbrInAvailableList(availableOutput: String): Boolean {
        return availableOutput
            .trim()
            .split(Regex("\\s+"))
            .any { it.equals("bbr", ignoreCase = true) }
    }

    fun formatBackupKv(saved: Map<String, String>): String {
        return saved.entries
            .filter { it.key in AllowedKeys && isSafeSysctlValue(it.value) }
            .joinToString("\n") { (k, v) -> "$k=${v.trim()}" }
    }

    fun parseBackupKv(raw: String): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        raw.lineSequence().forEach { line ->
            val idx = line.indexOf('=')
            if (idx <= 0) return@forEach
            val key = line.substring(0, idx).trim()
            val value = line.substring(idx + 1).trim()
            if (key in AllowedKeys && isSafeSysctlValue(value)) {
                result[key] = value
            }
        }
        return result
    }
}

/**
 * Strictly ROOT-only reversible kernel TCP latency/throughput tuner.
 * Never invoked by the VpnService path.
 */
internal class RootLowLatencyTuner(
    context: Context,
) {
    private val backupFile = File(context.applicationContext.filesDir, "root_tcp_orig.kv")

    suspend fun apply(): RootLowLatencyStatus = withContext(Dispatchers.IO) {
        try {
            AndroidRootShell.configure()
            if (!Shell.getShell().isRoot) {
                return@withContext RootLowLatencyStatus(error = "Root (su) unavailable")
            }

            val availCc = readProc("/proc/sys/net/ipv4/tcp_available_congestion_control")
            val bbrSupported = RootLowLatencyProfile.hasBbrInAvailableList(availCc)

            val existingBackup = if (backupFile.isFile) {
                RootLowLatencyProfile.parseBackupKv(runCatching { backupFile.readText() }.getOrDefault(""))
            } else {
                emptyMap()
            }
            val savedOriginal = LinkedHashMap<String, String>(existingBackup)
            val writable = ArrayList<Pair<String, String>>()

            for (entry in RootLowLatencyProfile.Entries) {
                if (entry.requiresBbr && !bbrSupported) continue
                val procPath = RootLowLatencyProfile.sysctlKeyToProcPath(entry.key) ?: continue
                if (!procExists(procPath)) continue
                if (entry.key !in savedOriginal) {
                    val orig = readProc(procPath)
                    if (RootLowLatencyProfile.isSafeSysctlValue(orig)) {
                        savedOriginal[entry.key] = orig
                    }
                }
                writable += procPath to entry.value
            }

            // The originals must be on disk before anything changes, or a crash makes them unrecoverable.
            if (savedOriginal != existingBackup) {
                backupFile.parentFile?.mkdirs()
                backupFile.writeText(RootLowLatencyProfile.formatBackupKv(savedOriginal))
            }
            val appliedCount = writable.count { [procPath, value] -> writeProc(procPath, value) }

            val activeCc = readProc("/proc/sys/net/ipv4/tcp_congestion_control")
            RootLowLatencyStatus(
                applied = appliedCount > 0,
                congestionControl = activeCc,
                bbrSupported = bbrSupported,
                appliedCount = appliedCount,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            RootLowLatencyStatus(error = t.message?.take(80) ?: t.javaClass.simpleName)
        }
    }

    suspend fun restore(): RootLowLatencyStatus = withContext(Dispatchers.IO) {
        try {
            AndroidRootShell.configure()
            if (!Shell.getShell().isRoot) {
                return@withContext RootLowLatencyStatus(error = "Root (su) unavailable")
            }
            if (backupFile.isFile) {
                val saved = RootLowLatencyProfile.parseBackupKv(
                    runCatching { backupFile.readText() }.getOrDefault(""),
                )
                for ((key, value) in saved) {
                    val procPath = RootLowLatencyProfile.sysctlKeyToProcPath(key) ?: continue
                    if (procExists(procPath)) {
                        writeProc(procPath, value)
                    }
                }
                try {
                    backupFile.delete()
                } catch (_: Throwable) {
                }
            }
            val activeCc = readProc("/proc/sys/net/ipv4/tcp_congestion_control")
            val availCc = readProc("/proc/sys/net/ipv4/tcp_available_congestion_control")
            RootLowLatencyStatus(
                applied = false,
                congestionControl = activeCc,
                bbrSupported = RootLowLatencyProfile.hasBbrInAvailableList(availCc),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            RootLowLatencyStatus(error = t.message?.take(80) ?: t.javaClass.simpleName)
        }
    }

    suspend fun probeCurrent(): RootLowLatencyStatus = withContext(Dispatchers.IO) {
        try {
            AndroidRootShell.configure()
            if (!Shell.getShell().isRoot) {
                return@withContext RootLowLatencyStatus()
            }
            val availCc = readProc("/proc/sys/net/ipv4/tcp_available_congestion_control")
            val activeCc = readProc("/proc/sys/net/ipv4/tcp_congestion_control")
            RootLowLatencyStatus(
                // A reboot resets the kernel but keeps the backup, so check a live value as well.
                applied = backupFile.isFile && RootLowLatencyProfile.isLive(::readProc),
                congestionControl = activeCc,
                bbrSupported = RootLowLatencyProfile.hasBbrInAvailableList(availCc),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            RootLowLatencyStatus()
        }
    }

    private fun procExists(path: String): Boolean {
        return Shell.cmd("test -w '$path'").exec().isSuccess
    }

    private fun readProc(path: String): String {
        val res = Shell.cmd("cat '$path' 2>/dev/null").exec()
        return if (res.isSuccess) res.out.joinToString(" ").trim() else ""
    }

    private fun writeProc(path: String, value: String): Boolean {
        if (!RootLowLatencyProfile.isSafeSysctlValue(value)) return false
        val safeValue = value.trim().replace("'", "")
        return Shell.cmd("printf '%s' '$safeValue' > '$path'").exec().isSuccess
    }
}
