// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

package desktop

import features.proxy.server.model.VLESS
import features.proxy.server.usecase.ProxyServerImportSource
import features.proxy.server.usecase.importProxyServersFromText
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val MaxBytes = 16 * 1024 * 1024
private const val MaxRedirects = 5

internal data class ImportedServers(val servers: List<VLESS>, val skipped: Int)

internal fun parseWebAddress(text: String): URI? = runCatching { URI(text.trim()) }.getOrNull()
    ?.takeIf { it.scheme?.lowercase() in setOf("http", "https") && !it.host.isNullOrBlank() }

/** Checked again here, so links from a subscription follow the same rules as links that are pasted. */
internal suspend fun readServers(text: String, source: ProxyServerImportSource): ImportedServers {
    val result = importProxyServersFromText(text, source)
    val usable = result.servers.filterIsInstance<VLESS>().filter { it.validateFull().isEmpty() }
    return ImportedServers(usable, skipped = maxOf(result.urlCount, result.servers.size) - usable.size)
}

/** Goes through the VPN when it is on, because subscription sites are often blocked themselves. */
internal suspend fun downloadSubscription(url: String, proxyPort: Int?): String = withContext(Dispatchers.IO) {
    val proxy = proxyPort?.let { Proxy(Proxy.Type.HTTP, InetSocketAddress(LoopbackHost, it)) } ?: Proxy.NO_PROXY
    var address = checkNotNull(parseWebAddress(url)) { "That isn't a web address." }
    repeat(MaxRedirects) {
        val connection = address.toURL().openConnection(proxy) as HttpURLConnection
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("User-Agent", "v2rayNG/1.10.0")
            val code = connection.responseCode
            if (code in 300..399) {
                val next = address.resolve(checkNotNull(connection.getHeaderField("Location")) { "The site sent a broken redirect." })
                check(parseWebAddress(next.toString()) != null) { "The site redirected to something that isn't a web page." }
                check(address.scheme != "https" || next.scheme == "https") { "The site redirected to an unencrypted address." }
                address = next
                return@repeat
            }
            check(code in 200..299) { "The site answered with error $code." }
            val bytes = connection.inputStream.use { it.readNBytes(MaxBytes + 1) }
            check(bytes.size <= MaxBytes) { "The subscription is too large." }
            return@withContext bytes.toString(Charsets.UTF_8)
        } finally {
            connection.disconnect()
        }
    }
    error("The site redirected too many times.")
}
