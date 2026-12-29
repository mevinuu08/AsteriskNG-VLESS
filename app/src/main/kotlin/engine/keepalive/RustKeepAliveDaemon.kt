// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

package engine.keepalive

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.topjohnwu.superuser.Shell
import java.io.File
import java.net.Inet4Address
import java.net.InetAddress
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import system.AndroidRootShell

/**
 * Manages the standalone `arm64-v8a` Rust Keep-Alive root daemon (`libasterisk_keepalive.so`).
 * Runs with root privileges so sockets bind directly to cellular (`rmnet*` / `ccmni*`) via
 * `SO_BINDTODEVICE` even under another VPN, using ~1-2 MB RAM and zero Android Foreground Service
 * restrictions (immune to FGS start/timeout crashes on One UI & Secure Folder).
 */
internal class RustKeepAliveDaemon(
    context: Context,
) {
    private val appContext = context.applicationContext
    private val workDir = File(appContext.filesDir, "keepalive")
    private val configFile = File(workDir, "config.kv")
    private val statusFile = File(workDir, "status.json")
    private val pidFile = File(workDir, "daemon.pid")
    private val binaryFile = File(appContext.applicationInfo.nativeLibraryDir, BinaryFileName)

    fun isBinaryAvailable(): Boolean {
        return binaryFile.isFile && binaryFile.canExecute()
    }

    suspend fun hasRoot(): Boolean = withContext(Dispatchers.IO) {
        try {
            AndroidRootShell.configure()
            Shell.getShell().isRoot
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            false
        }
    }

    @Synchronized
    fun writeConfig(
        config: KeepAliveConfig,
        screenInteractive: Boolean,
        pulseNonce: Long,
    ): Boolean {
        return try {
            if (!workDir.exists()) {
                workDir.mkdirs()
            }
            val dnsServers = readCellularDnsServers(appContext)
            val content = formatKeepAliveConfigKv(config, screenInteractive, pulseNonce, dnsServers)
            val tmp = File(workDir, "config.kv.tmp")
            tmp.writeText(content)
            tmp.setReadable(true, false)
            if (!tmp.renameTo(configFile)) {
                configFile.writeText(content)
                configFile.setReadable(true, false)
                tmp.delete()
            }
            // Ensure status directory stays accessible to daemon and app
            workDir.setReadable(true, false)
            workDir.setExecutable(true, false)
            true
        } catch (_: Throwable) {
            false
        }
    }

    suspend fun ensureStarted(
        config: KeepAliveConfig,
        screenInteractive: Boolean,
        pulseNonce: Long,
    ): Boolean = withContext(Dispatchers.IO) {
        if (!config.enabled || !isBinaryAvailable()) return@withContext false
        if (!hasRoot()) return@withContext false
        if (!writeConfig(config, screenInteractive, pulseNonce)) return@withContext false

        // Check if existing PID is already alive and running our binary
        if (isDaemonAlive()) {
            return@withContext true
        }

        try {
            val bin = shellQuote(binaryFile.absolutePath)
            val cfg = shellQuote(configFile.absolutePath)
            val sts = shellQuote(statusFile.absolutePath)
            val pid = shellQuote(pidFile.absolutePath)
            // An app update moves the binary, so a daemon from the previous version may still run.
            stopRunningDaemon(matchByName = false)
            val cmd = "rm -f $pid && nohup $bin --config $cfg --status $sts --pid $pid >/dev/null 2>&1 &"
            val result = Shell.cmd(cmd).exec()
            if (!result.isSuccess) return@withContext false
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            false
        }
    }

    suspend fun stop() = withContext(Dispatchers.IO) {
        try {
            if (configFile.exists()) {
                val stopped = configFile.readText()
                    .lineSequence()
                    .map { if (it.startsWith("enabled=")) "enabled=0" else it }
                    .joinToString("\n")
                configFile.writeText("$stopped\n")
            }
        } catch (_: Throwable) {
        }
        try {
            stopRunningDaemon(matchByName = true)
        } catch (_: Throwable) {
        }
    }

    /** Signals only a process that is still our daemon: a stale pid file may name a recycled pid. */
    private fun stopRunningDaemon(matchByName: Boolean) {
        val pid = readDaemonPid()
        if (pid != null) {
            Shell.cmd(
                "if grep -qF $BinaryFileName /proc/$pid/cmdline 2>/dev/null; then kill -TERM $pid; i=0; " +
                    "while [ -d /proc/$pid ] && [ \$i -lt 20 ]; do sleep 0.1; i=\$((i+1)); done; " +
                    "if [ -d /proc/$pid ]; then kill -KILL $pid; fi; fi 2>/dev/null",
            ).exec()
        } else if (matchByName) {
            Shell.cmd("pkill -f ${shellQuote(BinaryFileName)} 2>/dev/null || true").exec()
        }
    }

    private fun readDaemonPid(): Long? {
        return try {
            pidFile.takeIf { it.isFile }?.readText()?.trim()?.toLongOrNull()?.takeIf { it > 1L }
        } catch (_: Throwable) {
            null
        }
    }

    suspend fun isDaemonAlive(): Boolean = withContext(Dispatchers.IO) {
        val pid = readDaemonPid() ?: return@withContext false
        try {
            val res = Shell.cmd("kill -0 $pid 2>/dev/null && grep -qF ${shellQuote(binaryFile.absolutePath)} /proc/$pid/cmdline 2>/dev/null")
                .exec()
            res.isSuccess
        } catch (_: Throwable) {
            false
        }
    }

    fun readStatusSnapshot(): KeepAliveStatusSnapshot? {
        return try {
            if (!statusFile.isFile) return null
            parseRustKeepAliveStatusJson(statusFile.readText())
        } catch (_: Throwable) {
            null
        }
    }

    private companion object {
        const val BinaryFileName = "libasterisk_keepalive.so"

        fun shellQuote(value: String): String {
            return "'" + value.replace("'", "'\"'\"'") + "'"
        }
    }
}

internal fun readCellularDnsServers(context: Context): List<String> {
    return try {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return emptyList()
        val found = LinkedHashSet<InetAddress>()
        @Suppress("DEPRECATION")
        cm.allNetworks.forEach { net ->
            val caps = cm.getNetworkCapabilities(net) ?: return@forEach
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
            ) {
                cm.getLinkProperties(net)?.dnsServers?.forEach { addr ->
                    if (!addr.isAnyLocalAddress && !addr.isLoopbackAddress && !addr.isLinkLocalAddress) {
                        found.add(addr)
                    }
                }
            }
        }
        // Prefer IPv4 DNS first for compatibility with 464XLAT & carrier resolvers
        val ordered = found.sortedBy { if (it is Inet4Address) 0 else 1 }
        ordered.mapNotNull { it.hostAddress?.substringBefore('%') }.take(4)
    } catch (_: Throwable) {
        emptyList()
    }
}

internal fun formatKeepAliveConfigKv(
    config: KeepAliveConfig,
    screenInteractive: Boolean,
    pulseNonce: Long,
    dnsServers: List<String> = emptyList(),
): String {
    val sanitizedTarget = config.customHost
        .replace('\n', ' ')
        .replace('\r', ' ')
        .trim()
    val sanitizedDns = dnsServers
        .map { it.trim() }
        .filter { it.isNotEmpty() && !it.contains(',') && !it.contains('\n') && !it.contains('\r') }
        .distinct()
        .take(4)
        .joinToString(",")
    return buildString {
        appendLine("enabled=${if (config.enabled) 1 else 0}")
        appendLine("mode=${config.mode.id}")
        appendLine("pulse_bytes=${config.pulseMode.targetBytes}")
        appendLine("custom_target=$sanitizedTarget")
        appendLine("interval_sec=${config.sanitizedIntervalSeconds}")
        appendLine("cellular_only=${if (config.cellularOnly) 1 else 0}")
        appendLine("screen_off_backoff=${if (config.screenOffBackoff) 1 else 0}")
        appendLine("screen_interactive=${if (screenInteractive) 1 else 0}")
        appendLine("pulse_nonce=$pulseNonce")
        if (sanitizedDns.isNotEmpty()) {
            appendLine("dns_servers=$sanitizedDns")
        }
    }
}

internal fun parseRustKeepAliveStatusJson(rawJson: String): KeepAliveStatusSnapshot? {
    if (rawJson.isBlank()) return null
    return try {
        val obj = JSONObject(rawJson)
        val latencyRaw = obj.optLong("latency_ms", -1L)
        val speedRaw = obj.optDouble("speed_mbps", -1.0)
        val errorRaw = obj.optString("error", "").takeIf { it.isNotBlank() }
        KeepAliveStatusSnapshot(
            isRunning = obj.optBoolean("running", false),
            activeHost = obj.optString("host", ""),
            activeUrl = obj.optString("url", ""),
            lastLatencyMs = latencyRaw.takeIf { it >= 0L },
            lastSpeedMbps = speedRaw.takeIf { it > 0.0 },
            lastBytes = obj.optLong("bytes", 0L),
            lastHttpCode = obj.optInt("http_code", 0),
            probeMethod = obj.optString("method", "Rust Daemon"),
            networkLabel = obj.optString("network", "Idle"),
            boundIface = obj.optString("iface", ""),
            usingRustDaemon = true,
            waitingForCellular = obj.optBoolean("waiting_cellular", false),
            pingCount = obj.optLong("ping_count", 0L),
            lastSuccessEpochMs = obj.optLong("last_success_ms", 0L),
            lastError = errorRaw,
            recentLog = obj.optString("recent_log", ""),
        )
    } catch (_: Throwable) {
        null
    }
}
