// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

package engine.keepalive

import java.net.URI
import kotlin.math.roundToLong

enum class KeepAliveTargetMode(
    val id: Int,
    val label: String,
    val shortLabel: String,
) {
    AutoBest(
        id = 0,
        label = "Auto Best (speedtest.net + fast.com)",
        shortLabel = "Automatic",
    ),
    SpeedtestBest(
        id = 1,
        label = "Best speedtest.net Server",
        shortLabel = "speedtest.net",
    ),
    FastCom(
        id = 2,
        label = "fast.com CDN",
        shortLabel = "fast.com",
    ),
    Custom(
        id = 3,
        label = "Custom Domain / URL",
        shortLabel = "Custom",
    );

    companion object {
        fun fromId(id: Int): KeepAliveTargetMode {
            return entries.firstOrNull { it.id == id } ?: AutoBest
        }
    }
}

enum class KeepAlivePulseMode(
    val id: Int,
    val shortLabel: String,
    val description: String,
    val targetBytes: Int,
) {
    PingOnly(
        id = 0,
        shortLabel = "1 KB",
        description = "Lowest battery and data use (recommended)",
        targetBytes = 1024,
    ),
    Light(
        id = 1,
        shortLabel = "16 KB",
        description = "Light keep-alive GET",
        targetBytes = 16 * 1024,
    ),
    Warm(
        id = 2,
        shortLabel = "64 KB",
        description = "Stronger bearer refresh, uses more battery",
        targetBytes = 64 * 1024,
    ),
    Boost(
        id = 3,
        shortLabel = "256 KB",
        description = "Speedtest Go-style burst",
        targetBytes = 256 * 1024,
    );

    companion object {
        fun fromId(id: Int): KeepAlivePulseMode {
            return entries.firstOrNull { it.id == id } ?: PingOnly
        }
    }
}

data class KeepAliveEndpoint(
    val url: String,
    val displayHost: String,
    val source: String,
)

data class KeepAliveConfig(
    val enabled: Boolean = false,
    val mode: KeepAliveTargetMode = KeepAliveTargetMode.AutoBest,
    val pulseMode: KeepAlivePulseMode = KeepAlivePulseMode.PingOnly,
    val customHost: String = "",
    val intervalSeconds: Int = DefaultKeepAliveIntervalSeconds,
    val cellularOnly: Boolean = true,
    val screenOffBackoff: Boolean = true,
) {
    val sanitizedIntervalSeconds: Int
        get() = intervalSeconds.coerceIn(MinKeepAliveIntervalSeconds, MaxKeepAliveIntervalSeconds)
}

data class KeepAliveProbeSample(
    val ok: Boolean,
    val latencyMs: Long? = null,
)

const val MaxKeepAliveStabilitySamples = 14

data class KeepAliveStatusSnapshot(
    val isRunning: Boolean = false,
    val activeHost: String = "",
    val activeUrl: String = "",
    val lastLatencyMs: Long? = null,
    val lastSpeedMbps: Double? = null,
    val lastBytes: Long = 0L,
    val lastHttpCode: Int = 0,
    val probeMethod: String = "",
    val networkLabel: String = "Idle",
    val boundIface: String = "",
    val usingRustDaemon: Boolean = false,
    val waitingForCellular: Boolean = false,
    val pingCount: Long = 0L,
    val lastSuccessEpochMs: Long = 0L,
    val lastError: String? = null,
    val recentLog: String = "",
    val recentSamples: List<KeepAliveProbeSample> = emptyList(),
)

fun appendKeepAliveSample(
    existing: List<KeepAliveProbeSample>,
    sample: KeepAliveProbeSample,
    maxCount: Int = MaxKeepAliveStabilitySamples,
): List<KeepAliveProbeSample> {
    if (maxCount <= 0) return emptyList()
    return (existing + sample).takeLast(maxCount)
}

fun calculateKeepAliveLossPercent(samples: List<KeepAliveProbeSample>): Int {
    if (samples.isEmpty()) return 0
    val failed = samples.count { !it.ok }
    return ((failed * 100.0) / samples.size).roundToLong().toInt().coerceIn(0, 100)
}

data class KeepAliveQuickPreset(
    val id: String,
    val label: String,
    val subtitle: String,
    val mode: KeepAliveTargetMode,
    val customHost: String,
    val intervalSeconds: Int,
    val pulseMode: KeepAlivePulseMode,
    val cellularOnly: Boolean = true,
) {
    fun matches(config: KeepAliveConfig): Boolean {
        return config.mode == mode &&
            config.customHost.trim().equals(customHost.trim(), ignoreCase = true) &&
            config.sanitizedIntervalSeconds == intervalSeconds &&
            config.pulseMode == pulseMode &&
            config.cellularOnly == cellularOnly
    }
}

const val MinKeepAliveIntervalSeconds = 3
const val MaxKeepAliveIntervalSeconds = 600
const val DefaultKeepAliveIntervalSeconds = 60
const val ScreenOffKeepAliveIntervalSeconds = 300

val KeepAliveIntervalPresetsSeconds = listOf(5, 10, 15, 30, 60, 120)

val KeepAliveQuickPresets = listOf(
    KeepAliveQuickPreset(
        id = "low_power",
        label = "Low power",
        subtitle = "Once a minute, or every 5 minutes with the screen off",
        mode = KeepAliveTargetMode.AutoBest,
        customHost = "",
        intervalSeconds = DefaultKeepAliveIntervalSeconds,
        pulseMode = KeepAlivePulseMode.PingOnly,
        cellularOnly = true,
    ),
    KeepAliveQuickPreset(
        id = "hutch_lk",
        label = "Hutch LK",
        subtitle = "oneapp.hutch.lk every 5 seconds, or every 5 minutes with the screen off",
        mode = KeepAliveTargetMode.Custom,
        customHost = "https://oneapp.hutch.lk/",
        intervalSeconds = 5,
        pulseMode = KeepAlivePulseMode.PingOnly,
        cellularOnly = true,
    ),
)

private val SafeHostnameRegex = Regex("^[A-Za-z0-9](?:[A-Za-z0-9.-]{0,251}[A-Za-z0-9])?$")
private val SafeIpv6Regex = Regex("^[0-9A-Fa-f:]{2,45}$")
private val PingTimeRegex = Regex("""time[=<]\s*([0-9]+(?:\.[0-9]+)?)\s*ms""", RegexOption.IGNORE_CASE)

// Matches Ookla JSON objects containing host / url / https_functional
private val JsonObjectRegex = Regex("""\{[^{}]*\}""")
private val JsonHostRegex = Regex(""""host"\s*:\s*"([^"]+)"""")
private val JsonUrlRegex = Regex(""""url"\s*:\s*"([^"]+)"""")
private val JsonHttpsRegex = Regex(""""https_functional"\s*:\s*"?([01])"?""")
private val XmlServerHostRegex = Regex("""host="([^"]+)"""")
private val FastTargetUrlRegex = Regex(""""url"\s*:\s*"(https?:\\/\\/[^"]+|https?://[^"]+)"""")

/**
 * Validates and normalizes either a bare host/domain (`speedtest.net`, `host:8080`)
 * or a full HTTP/HTTPS URL (`https://example.com:8443/path`).
 */
fun normalizeKeepAliveTargetInput(raw: String): String? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() || it == ';' || it == '|' || it == '&' || it == '$' || it == '`' }) {
        return null
    }
    if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        val host = uri.host ?: return null
        if (host.isBlank()) return null
        val scheme = uri.scheme.lowercase()
        if (scheme != "http" && scheme != "https") return null
        return trimmed
    }
    if (trimmed.contains("://")) {
        return null
    }
    // Check host[:port][/path]
    val synthetic = runCatching { URI("https://$trimmed") }.getOrNull() ?: return null
    val host = synthetic.host ?: return null
    if (sanitizeKeepAliveHost(host) == null) return null
    return trimmed
}

/**
 * Strips URL schemes, ports, paths, and whitespace, returning a clean hostname or IP,
 * or null if invalid or containing unsafe characters.
 */
fun sanitizeKeepAliveHost(raw: String): String? {
    var trimmed = raw.trim()
    if (trimmed.isEmpty()) return null

    val schemeIndex = trimmed.indexOf("://")
    if (schemeIndex >= 0) {
        trimmed = trimmed.substring(schemeIndex + 3)
    }

    val atIdx = trimmed.indexOf('@')
    if (atIdx >= 0) {
        trimmed = trimmed.substring(atIdx + 1)
    }

    trimmed = trimmed.substringBefore('/').substringBefore('?').substringBefore('#').trim()
    if (trimmed.isEmpty()) return null

    if (trimmed.startsWith("[")) {
        val closeIdx = trimmed.indexOf(']')
        if (closeIdx <= 1) return null
        val ipv6 = trimmed.substring(1, closeIdx)
        return if (SafeIpv6Regex.matches(ipv6)) ipv6 else null
    }

    if (trimmed.count { it == ':' } == 1) {
        trimmed = trimmed.substringBefore(':')
    }

    val normalized = trimmed.trimEnd('.').lowercase()
    if (normalized.isEmpty()) return null
    if (SafeHostnameRegex.matches(normalized) && !normalized.contains("..")) {
        return normalized
    }
    if (SafeIpv6Regex.matches(normalized) && normalized.contains(':')) {
        return normalized
    }
    return null
}

/**
 * Parses Ookla Speedtest JSON server list preserving host:port and building real /download and /latency.txt endpoints.
 */
fun extractSpeedtestEndpointsFromJson(
    json: String,
    pulseMode: KeepAlivePulseMode = KeepAlivePulseMode.Warm,
): List<KeepAliveEndpoint> {
    if (json.isBlank()) return emptyList()
    val endpoints = LinkedHashMap<String, KeepAliveEndpoint>()
    JsonObjectRegex.findAll(json).forEach { objMatch ->
        val obj = objMatch.value
        val hostPort = JsonHostRegex.find(obj)?.groupValues?.get(1)?.trim()
        val rawUrl = JsonUrlRegex.find(obj)?.groupValues?.get(1)?.replace("\\/", "/")?.trim()
        val httpsOk = JsonHttpsRegex.find(obj)?.groupValues?.get(1) == "1"

        val baseHostPort = when {
            !hostPort.isNullOrBlank() && normalizeKeepAliveTargetInput(hostPort) != null -> hostPort
            !rawUrl.isNullOrBlank() -> runCatching {
                val u = URI(rawUrl)
                if (u.port > 0) "${u.host}:${u.port}" else u.host
            }.getOrNull()
            else -> null
        } ?: return@forEach

        val scheme = if (httpsOk) "https" else "http"
        val url = when (pulseMode) {
            KeepAlivePulseMode.PingOnly -> "$scheme://$baseHostPort/speedtest/latency.txt"
            else -> "$scheme://$baseHostPort/download?size=${pulseMode.targetBytes}"
        }
        endpoints.putIfAbsent(
            baseHostPort.lowercase(),
            KeepAliveEndpoint(
                url = url,
                displayHost = baseHostPort,
                source = "Ookla",
            ),
        )
    }
    return endpoints.values.toList()
}

/**
 * Parses legacy XML Ookla server list (`speedtest-servers-static.php`).
 */
fun extractSpeedtestEndpointsFromXml(
    xml: String,
    pulseMode: KeepAlivePulseMode = KeepAlivePulseMode.Warm,
): List<KeepAliveEndpoint> {
    if (xml.isBlank()) return emptyList()
    val endpoints = LinkedHashMap<String, KeepAliveEndpoint>()
    XmlServerHostRegex.findAll(xml).forEach { match ->
        val hostPort = match.groupValues[1].trim()
        if (normalizeKeepAliveTargetInput(hostPort) == null) return@forEach
        val url = when (pulseMode) {
            KeepAlivePulseMode.PingOnly -> "http://$hostPort/speedtest/latency.txt"
            else -> "http://$hostPort/download?size=${pulseMode.targetBytes}"
        }
        endpoints.putIfAbsent(
            hostPort.lowercase(),
            KeepAliveEndpoint(url = url, displayHost = hostPort, source = "Ookla"),
        )
    }
    return endpoints.values.toList()
}

/**
 * Extracts live Netflix OCA CDN speedtest URLs from `api.fast.com/netflix/speedtest/v2`.
 */
fun extractFastComEndpointsFromJson(json: String): List<KeepAliveEndpoint> {
    if (json.isBlank()) return emptyList()
    val endpoints = LinkedHashMap<String, KeepAliveEndpoint>()
    FastTargetUrlRegex.findAll(json).forEach { match ->
        val url = match.groupValues[1].replace("\\/", "/").trim()
        val host = runCatching { URI(url).host }.getOrNull() ?: return@forEach
        if (host.contains("nflxvideo.net", ignoreCase = true) || host.contains("fast.com", ignoreCase = true)) {
            endpoints.putIfAbsent(
                url,
                KeepAliveEndpoint(url = url, displayHost = host, source = "Fast.com"),
            )
        }
    }
    return endpoints.values.toList()
}

/**
 * Parses unique Speedtest hostnames (kept for backwards compatibility with existing callers/tests).
 */
fun extractSpeedtestHostsFromJson(json: String): List<String> {
    return extractSpeedtestEndpointsFromJson(json)
        .mapNotNull { sanitizeKeepAliveHost(it.displayHost) }
        .distinct()
}

/**
 * Parses round-trip milliseconds from Linux/Android `ping` stdout (`time=24.3 ms`).
 */
fun parseRootPingLatencyMs(stdout: String): Long? {
    val match = PingTimeRegex.find(stdout) ?: return null
    val parsed = match.groupValues[1].toDoubleOrNull() ?: return null
    return parsed.roundToLong().coerceAtLeast(1L)
}

/**
 * Computes effective sleep duration between pulses: at least 5 minutes while the screen is off
 * and [screenOffBackoff] is enabled, to preserve cellular modem battery.
 */
fun effectiveKeepAliveIntervalSeconds(
    baseSeconds: Int,
    isScreenInteractive: Boolean,
    screenOffBackoff: Boolean,
): Int {
    val clamped = baseSeconds.coerceIn(MinKeepAliveIntervalSeconds, MaxKeepAliveIntervalSeconds)
    if (isScreenInteractive || !screenOffBackoff) {
        return clamped
    }
    return maxOf(clamped, ScreenOffKeepAliveIntervalSeconds)
}

/**
 * Time until the next pulse. Repeated failures back off exponentially so a dead network or server
 * does not keep the modem awake. Mirrors `next_pulse_delay` in the Rust daemon.
 */
fun nextKeepAliveDelaySeconds(
    config: KeepAliveConfig,
    isScreenInteractive: Boolean,
    consecutiveFailures: Int,
): Int {
    val interval = effectiveKeepAliveIntervalSeconds(
        baseSeconds = config.intervalSeconds,
        isScreenInteractive = isScreenInteractive,
        screenOffBackoff = config.screenOffBackoff,
    )
    if (consecutiveFailures <= 0) return interval
    val saving = !isScreenInteractive && config.screenOffBackoff
    val firstRetry = if (saving) 15 else 4
    val longestRetry = maxOf(interval, if (saving) MaxKeepAliveIntervalSeconds else 60)
    return (firstRetry shl (consecutiveFailures - 1).coerceAtMost(10)).coerceAtMost(longestRetry)
}

/** Real mobile traffic since the last pulse already kept the bearer warm. Counters are -1 when unsupported. */
fun hasRecentMobileTraffic(previousBytes: Long, currentBytes: Long): Boolean {
    return previousBytes >= 0L && currentBytes - previousBytes >= ActiveTrafficSkipBytes
}

private const val ActiveTrafficSkipBytes = 8L * 1024L

fun isHutchKeepAliveTarget(target: String): Boolean {
    val host = sanitizeKeepAliveHost(target) ?: return false
    return host == "oneapp.hutch.lk" || host.endsWith(".hutch.lk")
}

fun isSpecialSpeedtestDomain(target: String): Boolean {
    val host = sanitizeKeepAliveHost(target) ?: return false
    return host == "speedtest.net" || host.endsWith(".speedtest.net") || host.endsWith(".ooklaserver.net")
}

fun isSpecialFastComDomain(target: String): Boolean {
    val host = sanitizeKeepAliveHost(target) ?: return false
    return host == "fast.com" || host.endsWith(".fast.com") || host.endsWith(".nflxvideo.net")
}

fun formatKeepAliveSpeed(mbps: Double?): String {
    if (mbps == null || mbps <= 0.0) return "—"
    return if (mbps >= 1.0) {
        "%.1f Mbps".format(mbps)
    } else {
        "${(mbps * 1000.0).roundToLong()} Kbps"
    }
}

fun formatKeepAliveBytes(bytes: Long): String {
    return when {
        bytes >= 1024L * 1024L -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
        bytes >= 1024L -> "${bytes / 1024L} KB"
        else -> "$bytes B"
    }
}
