// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

package engine.keepalive

import android.net.Network
import android.os.SystemClock
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class KeepAliveProbeOutcome(
    val host: String,
    val url: String,
    val latencyMs: Long?,
    val bytesTransferred: Long,
    val speedMbps: Double?,
    val httpCode: Int,
    val method: String,
    val error: String? = null,
)

internal object KeepAliveProbe {
    private const val BrowserUserAgent =
        "Mozilla/5.0 (Linux; Android 14; SM-G981B) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    private const val BufferSizeBytes = 16 * 1024
    private const val HeadPulseMaxBytes = 1024

    /** Custom target that refused HEAD, so later pulses go straight to GET. */
    @Volatile
    private var headRejectedUrl: String? = null

    /**
     * Executes a real HTTP/HTTPS keep-alive pulse bound directly to [network]
     * (matching reloading fast.com / speedtest.net or tapping Go without spawning `su`).
     * Uses Range GET + cache-buster query param so carrier DPI/QoS always treats it as live traffic.
     */
    suspend fun executeHttpPulse(
        endpoint: KeepAliveEndpoint,
        targetBytes: Int,
        network: Network?,
        timeoutMs: Int = 6_000,
    ): KeepAliveProbeOutcome = withContext(Dispatchers.IO) {
        val isCustom = endpoint.source.equals("Custom", ignoreCase = true)
        val isHutch = isHutchKeepAliveTarget(endpoint.url) || isHutchKeepAliveTarget(endpoint.displayHost)
        val desiredBytes = targetBytes.coerceIn(256, 512 * 1024)

        val useHead = isCustom && desiredBytes <= HeadPulseMaxBytes && headRejectedUrl != endpoint.url
        if (useHead) {
            val head = runSingleHttpPulse(
                endpoint = endpoint,
                requestUrl = if (isHutch) endpoint.url else appendCacheBuster(endpoint.url, System.nanoTime()),
                useRange = false,
                sendReferer = false,
                desiredBytes = desiredBytes,
                network = network,
                timeoutMs = timeoutMs,
                requestMethod = "HEAD",
            )
            if (head.error == null) return@withContext head
        }

        val first = runSingleHttpPulse(
            endpoint = endpoint,
            requestUrl = if (isHutch) endpoint.url else appendCacheBuster(endpoint.url, System.nanoTime()),
            useRange = !isHutch,
            sendReferer = !isHutch && !isCustom,
            desiredBytes = desiredBytes,
            network = network,
            timeoutMs = timeoutMs,
        )
        val finalOutcome = if (first.httpCode == 403 && !isHutch) {
            runSingleHttpPulse(
                endpoint = endpoint,
                requestUrl = endpoint.url,
                useRange = false,
                sendReferer = false,
                desiredBytes = desiredBytes,
                network = network,
                timeoutMs = timeoutMs,
            )
        } else {
            first
        }

        val accepted = finalOutcome.error == null ||
            (isCustom && (finalOutcome.httpCode == 403 || finalOutcome.httpCode == 405))
        if (useHead && accepted) headRejectedUrl = endpoint.url

        if (isCustom && (finalOutcome.httpCode == 403 || finalOutcome.httpCode == 405) && finalOutcome.latencyMs != null) {
            finalOutcome.copy(
                method = "${finalOutcome.method} (WAF)",
                error = null,
            )
        } else {
            finalOutcome
        }
    }

    private fun runSingleHttpPulse(
        endpoint: KeepAliveEndpoint,
        requestUrl: String,
        useRange: Boolean,
        sendReferer: Boolean,
        desiredBytes: Int,
        network: Network?,
        timeoutMs: Int,
        requestMethod: String = "GET",
    ): KeepAliveProbeOutcome {
        val isHead = requestMethod == "HEAD"
        var reusable = false
        val isHttps = requestUrl.startsWith("https://", ignoreCase = true)
        val methodLabel = "${endpoint.source} ${if (isHttps) "HTTPS" else "HTTP"}"
        var connection: HttpURLConnection? = null
        val tStart = SystemClock.elapsedRealtime()
        return try {
            val url = URL(requestUrl)
            connection = (if (network != null) {
                network.openConnection(url)
            } else {
                url.openConnection()
            }) as HttpURLConnection

            connection.instanceFollowRedirects = !isHead
            connection.connectTimeout = timeoutMs
            connection.readTimeout = timeoutMs
            connection.useCaches = false
            connection.requestMethod = requestMethod
            connection.setRequestProperty("User-Agent", BrowserUserAgent)
            connection.setRequestProperty(
                "Accept",
                if (useRange) "*/*" else "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
            )
            connection.setRequestProperty("Accept-Language", "en-US,en;q=0.9")
            connection.setRequestProperty("Connection", "keep-alive")
            connection.setRequestProperty("Cache-Control", "no-cache, no-store")
            connection.setRequestProperty("Pragma", "no-cache")
            if (useRange && desiredBytes > 0) {
                connection.setRequestProperty("Range", "bytes=0-${desiredBytes - 1}")
            }
            if (sendReferer) {
                when {
                    endpoint.source.equals("Fast.com", ignoreCase = true) -> {
                        connection.setRequestProperty("Referer", "https://fast.com/")
                        connection.setRequestProperty("Origin", "https://fast.com")
                    }
                    endpoint.source.equals("Ookla", ignoreCase = true) ||
                        endpoint.source.equals("Speedtest", ignoreCase = true) -> {
                        connection.setRequestProperty("Referer", "https://www.speedtest.net/")
                        connection.setRequestProperty("Origin", "https://www.speedtest.net")
                    }
                }
            }

            connection.connect()
            val code = connection.responseCode
            val firstByteTime = SystemClock.elapsedRealtime()
            val rttMs = (firstByteTime - tStart).coerceAtLeast(1L)

            val stream = if (code in 200..399) connection.inputStream else connection.errorStream
            var totalRead = 0L
            var reachedEnd = stream == null
            if (stream != null) {
                val localBuf = ByteArray(minOf(BufferSizeBytes, desiredBytes))
                stream.use { input ->
                    while (totalRead < desiredBytes) {
                        val toRead = minOf(localBuf.size.toLong(), desiredBytes - totalRead).toInt()
                        val n = input.read(localBuf, 0, toRead)
                        if (n <= 0) {
                            reachedEnd = true
                            break
                        }
                        totalRead += n
                    }
                }
            }

            // Leaving the socket open lets the next pulse skip the TCP and TLS handshakes.
            reusable = isHead || reachedEnd || connection.contentLengthLong == totalRead

            val totalElapsedMs = (SystemClock.elapsedRealtime() - tStart).coerceAtLeast(1L)
            val downloadDurationMs = (SystemClock.elapsedRealtime() - firstByteTime).coerceAtLeast(1L)
            val speedMbps = if (totalRead >= 1024L && code in 200..399) {
                val divisorMs = if (totalRead >= 32 * 1024L) maxOf(downloadDurationMs, 15L) else totalElapsedMs
                (totalRead * 8.0) / (divisorMs * 1000.0)
            } else {
                null
            }

            if (code in 200..399) {
                KeepAliveProbeOutcome(
                    host = endpoint.displayHost,
                    url = endpoint.url,
                    latencyMs = rttMs,
                    bytesTransferred = totalRead,
                    speedMbps = speedMbps,
                    httpCode = code,
                    method = methodLabel,
                )
            } else {
                KeepAliveProbeOutcome(
                    host = endpoint.displayHost,
                    url = endpoint.url,
                    latencyMs = rttMs,
                    bytesTransferred = totalRead,
                    speedMbps = null,
                    httpCode = code,
                    method = methodLabel,
                    error = "HTTP $code from ${endpoint.displayHost}",
                )
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (t: Throwable) {
            val sinkholed = try {
                val host = sanitizeKeepAliveHost(endpoint.displayHost)
                if (host != null) {
                    val addrs = if (network != null) network.getAllByName(host) else java.net.InetAddress.getAllByName(host)
                    addrs.isNotEmpty() && addrs.all { it.isAnyLocalAddress || it.isLoopbackAddress }
                } else {
                    false
                }
            } catch (_: Throwable) {
                false
            }
            val msg = if (sinkholed) {
                "Blocked by hosts adblocker (grant root for DNS bypass)"
            } else {
                t.message?.take(64)?.ifBlank { null } ?: "Connection error (${endpoint.displayHost})"
            }
            KeepAliveProbeOutcome(
                host = endpoint.displayHost,
                url = endpoint.url,
                latencyMs = null,
                bytesTransferred = 0L,
                speedMbps = null,
                httpCode = 0,
                method = methodLabel,
                error = msg,
            )
        } finally {
            if (!reusable) {
                try {
                    connection?.disconnect()
                } catch (_: Throwable) {
                }
            }
        }
    }

    private fun appendCacheBuster(url: String, nonce: Long): String {
        val separator = if (url.contains('?')) '&' else '?'
        return "$url${separator}r=$nonce"
    }
}
