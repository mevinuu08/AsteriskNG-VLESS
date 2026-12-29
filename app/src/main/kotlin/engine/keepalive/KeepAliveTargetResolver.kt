// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

package engine.keepalive

import android.net.Network
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

internal object KeepAliveTargetResolver {
    private const val BrowserUserAgent =
        "Mozilla/5.0 (Linux; Android 14; SM-G981B) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    private const val OoklaJsonApiUrl = "https://www.speedtest.net/api/js/servers?engine=js&limit=8"
    private const val OoklaXmlApiUrl = "https://www.speedtest.net/speedtest-servers-static.php"
    private const val FastComApiUrl =
        "https://api.fast.com/netflix/speedtest/v2?https=true&token=YXNkZmFzZGxmbnNkYWZoYXNkZmhrYWxm&urlCount=3"

    private const val MaxResponseBytes = 512 * 1024

    private fun cloudflareFallback(pulseMode: KeepAlivePulseMode): KeepAliveEndpoint {
        val bytes = pulseMode.targetBytes.coerceAtLeast(1024)
        return KeepAliveEndpoint(
            url = "https://speed.cloudflare.com/__down?bytes=$bytes",
            displayHost = "speed.cloudflare.com",
            source = "Cloudflare",
        )
    }

    private fun fastPageFallback(): KeepAliveEndpoint = KeepAliveEndpoint(
        url = "https://fast.com/",
        displayHost = "fast.com",
        source = "Fast.com",
    )

    private fun speedtestPageFallback(): KeepAliveEndpoint = KeepAliveEndpoint(
        url = "https://www.speedtest.net/",
        displayHost = "www.speedtest.net",
        source = "Speedtest",
    )

    /**
     * Discovers live Speedtest.net Ookla server URLs and/or Fast.com Netflix OCA CDN URLs,
     * races them with a lightweight real HTTP probe over [network], and returns them ordered
     * fastest-first so Keep-Alive automatically fails over if any server drops.
     */
    suspend fun resolveOrderedEndpoints(
        mode: KeepAliveTargetMode,
        pulseMode: KeepAlivePulseMode,
        customTarget: String,
        network: Network?,
    ): List<KeepAliveEndpoint> = withContext(Dispatchers.IO) {
        val rawCandidates = when (mode) {
            KeepAliveTargetMode.Custom -> {
                val normalized = normalizeKeepAliveTargetInput(customTarget).orEmpty()
                when {
                    normalized.isEmpty() -> {
                        fetchSpeedtestEndpoints(network, pulseMode) + fetchFastComEndpoints(network) + cloudflareFallback(pulseMode)
                    }
                    // If user typed `speedtest.net` or `www.speedtest.net` without a custom path,
                    // automatically upgrade to live Ookla speedtest server endpoints (mimics tapping Go!)
                    !normalized.contains('/') && isSpecialSpeedtestDomain(normalized) -> {
                        val bareHost = sanitizeKeepAliveHost(normalized).orEmpty()
                        if (bareHost == "speedtest.net" || bareHost.endsWith(".speedtest.net")) {
                            buildList {
                                addAll(fetchSpeedtestEndpoints(network, pulseMode))
                                add(KeepAliveEndpoint("https://$bareHost/", normalized, "Custom"))
                            }
                        } else {
                            val path = if (pulseMode == KeepAlivePulseMode.PingOnly) {
                                "/speedtest/latency.txt"
                            } else {
                                "/download?size=${pulseMode.targetBytes}"
                            }
                            buildList {
                                add(KeepAliveEndpoint("https://$normalized$path", normalized, "Ookla"))
                                add(KeepAliveEndpoint("http://$normalized$path", normalized, "Ookla"))
                                addAll(fetchSpeedtestEndpoints(network, pulseMode).take(2))
                            }
                        }
                    }
                    // If user typed `fast.com` without a custom path, automatically fetch live OCA download URLs!
                    !normalized.contains('/') && isSpecialFastComDomain(normalized) -> {
                        buildList {
                            addAll(fetchFastComEndpoints(network))
                            add(fastPageFallback())
                        }
                    }
                    normalized.startsWith("http://", ignoreCase = true) ||
                        normalized.startsWith("https://", ignoreCase = true) -> {
                        val host = sanitizeKeepAliveHost(normalized) ?: normalized
                        listOf(KeepAliveEndpoint(normalized, host, "Custom"))
                    }
                    else -> {
                        val host = sanitizeKeepAliveHost(normalized) ?: normalized
                        listOf(
                            KeepAliveEndpoint("https://$normalized/", host, "Custom"),
                            KeepAliveEndpoint("http://$normalized/", host, "Custom"),
                        )
                    }
                }
            }

            KeepAliveTargetMode.FastCom -> {
                fetchFastComEndpoints(network) + listOf(fastPageFallback(), cloudflareFallback(pulseMode))
            }

            KeepAliveTargetMode.SpeedtestBest -> {
                fetchSpeedtestEndpoints(network, pulseMode) + listOf(speedtestPageFallback(), cloudflareFallback(pulseMode))
            }

            KeepAliveTargetMode.AutoBest -> coroutineScope {
                val ooklaDeferred = async { fetchSpeedtestEndpoints(network, pulseMode) }
                val fastDeferred = async { fetchFastComEndpoints(network) }
                (ooklaDeferred.await().take(4) + fastDeferred.await().take(3) + listOf(
                    speedtestPageFallback(),
                    fastPageFallback(),
                    cloudflareFallback(pulseMode),
                ))
            }
        }

        val unique = rawCandidates.distinctBy { it.url }
        if (unique.size <= 1) return@withContext unique

        // Race candidates with a real tiny HTTP probe (max 4096 bytes) to pick fastest healthy server
        val probeResults = coroutineScope {
            unique.take(6).map { endpoint ->
                async(Dispatchers.IO) {
                    val outcome = KeepAliveProbe.executeHttpPulse(
                        endpoint = endpoint,
                        targetBytes = 4096,
                        network = network,
                        timeoutMs = 3_000,
                    )
                    endpoint to outcome
                }
            }.awaitAll()
        }

        val healthy = probeResults
            .filter { it.second.error == null && it.second.latencyMs != null }
            .sortedBy { it.second.latencyMs }
            .map { it.first }

        val remaining = unique.filterNot { candidate -> healthy.any { it.url == candidate.url } }
        healthy + remaining
    }

    private fun fetchSpeedtestEndpoints(
        network: Network?,
        pulseMode: KeepAlivePulseMode,
    ): List<KeepAliveEndpoint> {
        val fromJson = fetchText(
            urlString = OoklaJsonApiUrl,
            network = network,
            referer = "https://www.speedtest.net/",
            accept = "application/json",
        )?.let { extractSpeedtestEndpointsFromJson(it, pulseMode) }.orEmpty()
        if (fromJson.isNotEmpty()) return fromJson

        return fetchText(
            urlString = OoklaXmlApiUrl,
            network = network,
            referer = "https://www.speedtest.net/",
            accept = "application/xml,text/xml",
        )?.let { extractSpeedtestEndpointsFromXml(it, pulseMode) }.orEmpty()
    }

    private fun fetchFastComEndpoints(network: Network?): List<KeepAliveEndpoint> {
        return fetchText(
            urlString = FastComApiUrl,
            network = network,
            referer = "https://fast.com/",
            accept = "application/json",
        )?.let { extractFastComEndpointsFromJson(it) }.orEmpty()
    }

    private fun fetchText(
        urlString: String,
        network: Network?,
        referer: String,
        accept: String,
    ): String? {
        return try {
            val url = URL(urlString)
            val connection = (if (network != null) {
                network.openConnection(url)
            } else {
                url.openConnection()
            }) as HttpURLConnection
            connection.instanceFollowRedirects = true
            connection.connectTimeout = 4_000
            connection.readTimeout = 4_000
            connection.requestMethod = "GET"
            connection.setRequestProperty("User-Agent", BrowserUserAgent)
            connection.setRequestProperty("Accept", accept)
            connection.setRequestProperty("Referer", referer)
            connection.setRequestProperty("Origin", referer.trimEnd('/'))
            connection.setRequestProperty("Cache-Control", "no-cache")
            try {
                if (connection.responseCode !in 200..299) return null
                connection.inputStream.use { input ->
                    input.readNBytesCompat(MaxResponseBytes).decodeToString()
                }
            } finally {
                connection.disconnect()
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
    }

    // InputStream.readNBytes requires API 33.
    private fun InputStream.readNBytesCompat(limit: Int): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        while (output.size() < limit) {
            val count = read(buffer, 0, minOf(buffer.size, limit - output.size()))
            if (count < 0) break
            output.write(buffer, 0, count)
        }
        return output.toByteArray()
    }
}
