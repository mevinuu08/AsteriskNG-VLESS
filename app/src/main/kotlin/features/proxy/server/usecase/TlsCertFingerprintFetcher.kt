// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

package features.proxy.server.usecase

import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.net.URLEncoder
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class TlsCertFingerprintInfo(
    val sha256Hex: String,
    val subject: String,
    val issuer: String,
    val notAfterEpochMs: Long,
    val host: String,
    val port: Int,
    val sni: String,
    /** True when Android accepts the certificate for [sni] by itself, so it needs no fingerprint. */
    val validOnItsOwn: Boolean,
)

internal enum class CertificateCheck { AlreadyValid, SameAsSaved, New, Changed }

/**
 * Whoever is between the phone and the server can answer with a certificate of their own, so a
 * fingerprint is never saved before the user has compared it.
 */
internal fun TlsCertFingerprintInfo.compareWithSaved(savedPins: String?): CertificateCheck {
    val saved = savedPins.orEmpty()
        .split(',', '~')
        .map { it.trim().lowercase().replace(":", "") }
        .filter(String::isNotEmpty)
    return when {
        sha256Hex in saved -> CertificateCheck.SameAsSaved
        saved.isNotEmpty() -> CertificateCheck.Changed
        validOnItsOwn -> CertificateCheck.AlreadyValid
        else -> CertificateCheck.New
    }
}

/**
 * Connects directly to a TLS endpoint solely to inspect its leaf X.509 certificate
 * and compute the lowercase 64-character SHA-256 fingerprint used by Xray `pcs` /
 * `pinnedPeerCertSha256`. Never used for application HTTP traffic.
 */
internal object TlsCertFingerprintFetcher {
    private const val ConnectTimeoutMs = 7_000
    private const val ReadTimeoutMs = 7_000

    fun formatSha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val out = StringBuilder(digest.size * 2)
        for (b in digest) {
            val v = b.toInt() and 0xFF
            out.append(HexChars[v ushr 4])
            out.append(HexChars[v and 0x0F])
        }
        return out.toString()
    }

    fun isIpLiteral(rawHost: String): Boolean {
        val cleaned = rawHost.trim().removePrefix("[").removeSuffix("]")
        if (cleaned.isEmpty()) return false
        // IPv6 literals always contain ':'.
        if (cleaned.contains(':')) return true
        // IPv4 literal check without doing DNS lookup.
        val parts = cleaned.split('.')
        return parts.size == 4 && parts.all { part ->
            part.isNotEmpty() && part.length <= 3 && part.all(Char::isDigit) && part.toInt() in 0..255
        }
    }

    /**
     * Inserts or replaces `pcs=<sha256>` in a `vless://` URI while preserving fragment/remarks
     * and removing deprecated `insecure`/`allowInsecure` flags.
     */
    fun applyPinToVlessUri(rawUri: String, sha256Hex: String): String {
        val normalizedPin = sha256Hex.trim().lowercase().replace(":", "")
        require(normalizedPin.length == 64 && normalizedPin.all { it in '0'..'9' || it in 'a'..'f' }) {
            "Invalid SHA-256 fingerprint"
        }
        val trimmed = rawUri.trim()
        val hashIndex = trimmed.indexOf('#')
        val withoutFragment = if (hashIndex >= 0) trimmed.substring(0, hashIndex) else trimmed
        val fragment = if (hashIndex >= 0) trimmed.substring(hashIndex) else ""

        val qIndex = withoutFragment.indexOf('?')
        val base = if (qIndex >= 0) withoutFragment.substring(0, qIndex) else withoutFragment
        val query = if (qIndex >= 0) withoutFragment.substring(qIndex + 1) else ""

        val pairs = query
            .split('&')
            .filter { it.isNotBlank() }
            .filterNot { entry ->
                val key = entry.substringBefore('=').lowercase()
                key == "pcs" || key == "allowinsecure" || key == "insecure"
            }
            .toMutableList()
        pairs.add("pcs=${URLEncoder.encode(normalizedPin, Charsets.UTF_8.name())}")

        return "$base?${pairs.joinToString("&")}$fragment"
    }

    /**
     * Extracts `(host, port, sni)` target info from a `vless://` URI without relying on Android `Uri`.
     */
    fun extractTargetFromVlessUri(rawUri: String): Triple<String, Int, String>? {
        return runCatching {
            val uri = URI(rawUri.trim())
            val host = uri.host?.trim()?.removePrefix("[")?.removeSuffix("]").orEmpty()
            if (host.isEmpty()) return null
            val port = if (uri.port in 1..65535) uri.port else 443
            val queryParams = uri.rawQuery
                ?.split('&')
                ?.mapNotNull { entry ->
                    val idx = entry.indexOf('=')
                    if (idx <= 0) return@mapNotNull null
                    val k = entry.substring(0, idx).lowercase()
                    val v = java.net.URLDecoder.decode(entry.substring(idx + 1), Charsets.UTF_8.name()).trim()
                    k to v
                }
                ?.toMap()
                .orEmpty()
            val sni = queryParams["sni"].orEmpty()
                .ifBlank { queryParams["peer"].orEmpty() }
                .ifBlank { queryParams["host"].orEmpty() }
                .ifBlank { host }
            Triple(host, port, sni)
        }.getOrNull()
    }

    suspend fun fetch(
        host: String,
        port: Int,
        sni: String = host,
    ): Result<TlsCertFingerprintInfo> = withContext(Dispatchers.IO) {
        val cleanHost = host.trim().removePrefix("[").removeSuffix("]")
        val cleanSni = sni.trim().removePrefix("[").removeSuffix("]").ifBlank { cleanHost }
        if (cleanHost.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Server host is empty"))
        }
        if (port !in 1..65535) {
            return@withContext Result.failure(IllegalArgumentException("Invalid port: $port"))
        }

        try {
            var serverChain: Array<out X509Certificate> = emptyArray()
            var serverAuthType = ""
            val captureTrustManager = object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
                override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                    serverChain = chain ?: emptyArray()
                    serverAuthType = authType.orEmpty()
                }
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            }
            val sslContext = SSLContext.getInstance("TLS").apply {
                init(null, arrayOf(captureTrustManager), SecureRandom())
            }

            Socket().use { rawSocket ->
                val address = InetAddress.getByName(cleanHost)
                rawSocket.soTimeout = ReadTimeoutMs
                rawSocket.connect(InetSocketAddress(address, port), ConnectTimeoutMs)

                (sslContext.socketFactory.createSocket(rawSocket, cleanSni, port, true) as SSLSocket).use { sslSocket ->
                    sslSocket.soTimeout = ReadTimeoutMs
                    if (!isIpLiteral(cleanSni)) {
                        val params = sslSocket.sslParameters
                        params.serverNames = listOf(SNIHostName(cleanSni))
                        sslSocket.sslParameters = params
                    }
                    sslSocket.startHandshake()
                    val cert = serverChain.firstOrNull() ?: sslSocket.session.peerCertificates.firstOrNull() as? X509Certificate
                        ?: return@withContext Result.failure(IllegalStateException("No peer certificate received"))
                    Result.success(
                        TlsCertFingerprintInfo(
                            sha256Hex = formatSha256Hex(cert.encoded),
                            subject = cert.subjectX500Principal?.name.orEmpty(),
                            issuer = cert.issuerX500Principal?.name.orEmpty(),
                            notAfterEpochMs = cert.notAfter?.time ?: 0L,
                            host = cleanHost,
                            port = port,
                            sni = cleanSni,
                            validOnItsOwn = isAcceptedBySystem(serverChain, serverAuthType) &&
                                HttpsURLConnection.getDefaultHostnameVerifier().verify(cleanSni, sslSocket.session),
                        ),
                    )
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    private fun isAcceptedBySystem(chain: Array<out X509Certificate>, authType: String): Boolean = runCatching {
        val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        factory.init(null as KeyStore?)
        factory.trustManagers.filterIsInstance<X509TrustManager>().first().checkServerTrusted(chain, authType)
    }.isSuccess

    private const val HexChars = "0123456789abcdef"
}
