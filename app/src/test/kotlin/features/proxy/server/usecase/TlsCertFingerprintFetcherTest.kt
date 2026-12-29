// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

package features.proxy.server.usecase

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TlsCertFingerprintFetcherTest {
    @Test
    fun formatSha256HexMatchesKnownVector() {
        val hex = TlsCertFingerprintFetcher.formatSha256Hex("abc".toByteArray(Charsets.UTF_8))
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            hex,
        )
    }

    @Test
    fun isIpLiteralDistinguishesIpsFromDomains() {
        assertTrue(TlsCertFingerprintFetcher.isIpLiteral("1.1.1.1"))
        assertTrue(TlsCertFingerprintFetcher.isIpLiteral("[2001:db8::1]"))
        assertFalse(TlsCertFingerprintFetcher.isIpLiteral("example.com"))
        assertFalse(TlsCertFingerprintFetcher.isIpLiteral("oneapp.hutch.lk"))
    }

    @Test
    fun applyPinToVlessUriReplacesPcsAndStripsInsecureFlags() {
        val pin = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
        val raw = "vless://uuid@example.com:443?security=tls&sni=cdn.example.com&insecure=1&allowInsecure=1&pcs=old#SG-1"
        val updated = TlsCertFingerprintFetcher.applyPinToVlessUri(raw, pin.uppercase())
        assertTrue(updated.contains("pcs=$pin"))
        assertFalse(updated.contains("allowInsecure", ignoreCase = true))
        assertFalse(updated.contains("insecure=", ignoreCase = true))
        assertFalse(updated.contains("pcs=old"))
        assertTrue(updated.endsWith("#SG-1"))
    }

    @Test
    fun extractTargetFromVlessUriPrefersSniThenHostThenServer() {
        val raw = "vless://uuid@1.2.3.4:8443?security=tls&sni=edge.example.com&host=ws.example.com#Node"
        val target = TlsCertFingerprintFetcher.extractTargetFromVlessUri(raw)
        assertEquals(Triple("1.2.3.4", 8443, "edge.example.com"), target)
    }

    @Test
    fun compareWithSavedAsksUnlessTheCertificateIsKnownOrValid() {
        val pin = "ab".repeat(32)
        val other = "cd".repeat(32)
        val selfSigned = certificate(pin, validOnItsOwn = false)
        val publicCa = certificate(pin, validOnItsOwn = true)

        assertEquals(CertificateCheck.New, selfSigned.compareWithSaved(null))
        assertEquals(CertificateCheck.New, selfSigned.compareWithSaved("  "))
        assertEquals(CertificateCheck.AlreadyValid, publicCa.compareWithSaved(""))
        assertEquals(CertificateCheck.Changed, selfSigned.compareWithSaved(other))
        assertEquals(CertificateCheck.Changed, publicCa.compareWithSaved(other))
        assertEquals(CertificateCheck.SameAsSaved, selfSigned.compareWithSaved("$other,${pin.uppercase()}"))
        assertEquals(CertificateCheck.SameAsSaved, selfSigned.compareWithSaved(pin.chunked(2).joinToString(":")))
    }

    private fun certificate(sha256Hex: String, validOnItsOwn: Boolean) = TlsCertFingerprintInfo(
        sha256Hex = sha256Hex,
        subject = "CN=example.com",
        issuer = "CN=example.com",
        notAfterEpochMs = 0L,
        host = "example.com",
        port = 443,
        sni = "example.com",
        validOnItsOwn = validOnItsOwn,
    )
}
