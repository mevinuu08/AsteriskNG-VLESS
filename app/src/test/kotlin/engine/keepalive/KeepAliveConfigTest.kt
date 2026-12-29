// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

package engine.keepalive

import app.AppState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KeepAliveConfigTest {

    @Test
    fun sanitizeKeepAliveHost_extractsCleanDomainAndRejectsShellChars() {
        assertEquals("fast.com", sanitizeKeepAliveHost("  https://fast.com/ "))
        assertEquals("colombo.speedtest.net", sanitizeKeepAliveHost("http://colombo.speedtest.net:8080/speedtest/upload.php"))
        assertEquals("1.1.1.1", sanitizeKeepAliveHost("1.1.1.1:443"))
        assertEquals("2606:4700:4700::1111", sanitizeKeepAliveHost("[2606:4700:4700::1111]:443"))

        assertNull(sanitizeKeepAliveHost(""))
        assertNull(sanitizeKeepAliveHost("fast.com; rm -rf /"))
        assertNull(sanitizeKeepAliveHost("fast.com && id"))
        assertNull(sanitizeKeepAliveHost("$(whoami).fast.com"))
        assertNull(sanitizeKeepAliveHost("bad..domain.com"))
    }

    @Test
    fun normalizeKeepAliveTargetInput_acceptsDomainsHostPortAndFullUrls() {
        assertEquals("speedtest.net", normalizeKeepAliveTargetInput("  speedtest.net "))
        assertEquals("cmb1.ooklaserver.net:8080", normalizeKeepAliveTargetInput("cmb1.ooklaserver.net:8080"))
        assertEquals(
            "https://speed.cloudflare.com/__down?bytes=65536",
            normalizeKeepAliveTargetInput("https://speed.cloudflare.com/__down?bytes=65536"),
        )
        assertEquals(
            "http://cmb1.ooklaserver.net:8080/download?size=65536",
            normalizeKeepAliveTargetInput("http://cmb1.ooklaserver.net:8080/download?size=65536"),
        )

        assertNull(normalizeKeepAliveTargetInput(""))
        assertNull(normalizeKeepAliveTargetInput("ftp://example.com/file"))
        assertNull(normalizeKeepAliveTargetInput("example.com; reboot"))
        assertNull(normalizeKeepAliveTargetInput("bad..host.com"))
        assertNull(normalizeKeepAliveTargetInput("https://example.com/has space"))
    }

    @Test
    fun extractSpeedtestEndpointsFromJson_preservesPortAndHttpsFunctional() {
        val sampleJson = """
            [
              {"host":"cmb1.ooklaserver.net:8080","url":"http:\/\/cmb1.ooklaserver.net:8080\/speedtest\/upload.php","https_functional":1},
              {"host":"speedtest.slt.lk:8080","url":"http:\/\/speedtest.slt.lk:8080\/speedtest\/upload.php","https_functional":"0"},
              {"host":"cmb1.ooklaserver.net:8080","url":"http:\/\/cmb1.ooklaserver.net:8080\/speedtest\/upload.php","https_functional":1}
            ]
        """.trimIndent()

        val warm = extractSpeedtestEndpointsFromJson(sampleJson, KeepAlivePulseMode.Warm)
        assertEquals(2, warm.size)
        assertEquals("https://cmb1.ooklaserver.net:8080/download?size=65536", warm[0].url)
        assertEquals("cmb1.ooklaserver.net:8080", warm[0].displayHost)
        assertEquals("Ookla", warm[0].source)
        assertEquals("http://speedtest.slt.lk:8080/download?size=65536", warm[1].url)
        assertEquals("speedtest.slt.lk:8080", warm[1].displayHost)

        val ping = extractSpeedtestEndpointsFromJson(sampleJson, KeepAlivePulseMode.PingOnly)
        assertEquals("https://cmb1.ooklaserver.net:8080/speedtest/latency.txt", ping[0].url)
        assertEquals("http://speedtest.slt.lk:8080/speedtest/latency.txt", ping[1].url)
    }

    @Test
    fun extractSpeedtestEndpointsFromXml_parsesLegacyServerList() {
        val xml = """
            <settings><servers>
              <server url="http://cmb2.ooklaserver.net:8080/speedtest/upload.php" host="cmb2.ooklaserver.net:8080" />
              <server url="http://cmb2.ooklaserver.net:8080/speedtest/upload.php" host="cmb2.ooklaserver.net:8080" />
              <server url="http://dialog.lk:8080/speedtest/upload.php" host="dialog.lk:8080" />
            </servers></settings>
        """.trimIndent()
        val endpoints = extractSpeedtestEndpointsFromXml(xml, KeepAlivePulseMode.Boost)
        assertEquals(2, endpoints.size)
        assertEquals("http://cmb2.ooklaserver.net:8080/download?size=262144", endpoints[0].url)
        assertEquals("http://dialog.lk:8080/download?size=262144", endpoints[1].url)
        assertEquals("Ookla", endpoints[0].source)
    }

    @Test
    fun extractFastComEndpointsFromJson_extractsOcaUrlsOnly() {
        val json = """
            {"targets":[
              {"url":"https:\/\/ipv4-c001-cmb001-slt-isp.1.oca.nflxvideo.net\/speedtest?e=123"},
              {"url":"https://evil.example.com/speedtest"},
              {"url":"https://fast.com/test"}
            ]}
        """.trimIndent()
        val endpoints = extractFastComEndpointsFromJson(json)
        assertEquals(2, endpoints.size)
        assertEquals("ipv4-c001-cmb001-slt-isp.1.oca.nflxvideo.net", endpoints[0].displayHost)
        assertEquals("https://ipv4-c001-cmb001-slt-isp.1.oca.nflxvideo.net/speedtest?e=123", endpoints[0].url)
        assertEquals("Fast.com", endpoints[0].source)
        assertEquals("fast.com", endpoints[1].displayHost)
    }

    @Test
    fun extractSpeedtestHostsFromJson_parsesUniqueHostnames() {
        val sampleJson = """
            [
              {"host":"cmb1.ooklaserver.net:8080","url":"http:\/\/cmb1.ooklaserver.net:8080\/speedtest\/upload.php"},
              {"host":"speedtest.slt.lk:8080","url":"https:\/\/speedtest.slt.lk:8080\/speedtest\/upload.php"},
              {"host":"cmb1.ooklaserver.net:8080","url":"http:\/\/cmb1.ooklaserver.net:8080\/speedtest\/upload.php"}
            ]
        """.trimIndent()
        assertEquals(
            listOf("cmb1.ooklaserver.net", "speedtest.slt.lk"),
            extractSpeedtestHostsFromJson(sampleJson),
        )
    }

    @Test
    fun specialDomainHelpers_matchSpeedtestAndFastComSubdomains() {
        assertTrue(isSpecialSpeedtestDomain("https://www.speedtest.net"))
        assertTrue(isSpecialSpeedtestDomain("cmb1.ooklaserver.net:8080"))
        assertFalse(isSpecialSpeedtestDomain("fast.com"))
        assertTrue(isSpecialFastComDomain("fast.com"))
        assertTrue(isSpecialFastComDomain("ipv4-c001.1.oca.nflxvideo.net"))
        assertFalse(isSpecialFastComDomain("speedtest.net"))
    }

    @Test
    fun formatHelpers_formatSpeedAndBytesHumanReadably() {
        assertEquals("—", formatKeepAliveSpeed(null))
        assertEquals("—", formatKeepAliveSpeed(0.0))
        assertEquals("450 Kbps", formatKeepAliveSpeed(0.45))
        assertEquals("14.2 Mbps", formatKeepAliveSpeed(14.24))

        assertEquals("512 B", formatKeepAliveBytes(512L))
        assertEquals("64 KB", formatKeepAliveBytes(64L * 1024L))
        assertEquals("1.5 MB", formatKeepAliveBytes((1.5 * 1024 * 1024).toLong()))
    }

    @Test
    fun parseRootPingLatencyMs_readsStandardAndSubMsOutputs() {
        assertEquals(25L, parseRootPingLatencyMs("64 bytes from 23.1.2.3: icmp_seq=1 ttl=56 time=24.6 ms"))
        assertEquals(1L, parseRootPingLatencyMs("64 bytes from 127.0.0.1: icmp_seq=1 ttl=64 time<0.4 ms"))
        assertNull(parseRootPingLatencyMs("ping: unknown host"))
    }

    @Test
    fun effectiveKeepAliveIntervalSeconds_appliesScreenOffBackoffAndClamping() {
        assertEquals(3, effectiveKeepAliveIntervalSeconds(baseSeconds = 1, isScreenInteractive = true, screenOffBackoff = true))
        assertEquals(15, effectiveKeepAliveIntervalSeconds(baseSeconds = 15, isScreenInteractive = true, screenOffBackoff = true))
        assertEquals(300, effectiveKeepAliveIntervalSeconds(baseSeconds = 5, isScreenInteractive = false, screenOffBackoff = true))
        assertEquals(420, effectiveKeepAliveIntervalSeconds(baseSeconds = 420, isScreenInteractive = false, screenOffBackoff = true))
        assertEquals(30, effectiveKeepAliveIntervalSeconds(baseSeconds = 30, isScreenInteractive = false, screenOffBackoff = false))
    }

    @Test
    fun nextKeepAliveDelaySeconds_backsOffFailuresAndResetsToInterval() {
        val config = KeepAliveConfig(enabled = true, intervalSeconds = 15)
        assertEquals(15, nextKeepAliveDelaySeconds(config, isScreenInteractive = true, consecutiveFailures = 0))
        assertEquals(
            listOf(4, 8, 16, 32, 60, 60),
            (1..6).map { nextKeepAliveDelaySeconds(config, isScreenInteractive = true, consecutiveFailures = it) },
        )
        assertEquals(15, nextKeepAliveDelaySeconds(config, isScreenInteractive = false, consecutiveFailures = 1))
        assertEquals(600, nextKeepAliveDelaySeconds(config, isScreenInteractive = false, consecutiveFailures = Int.MAX_VALUE))
    }

    @Test
    fun hasRecentMobileTraffic_requiresSupportedCountersAndRealTraffic() {
        assertTrue(hasRecentMobileTraffic(previousBytes = 10_000L, currentBytes = 20_000L))
        assertFalse(hasRecentMobileTraffic(previousBytes = 10_000L, currentBytes = 14_000L))
        assertFalse(hasRecentMobileTraffic(previousBytes = -1L, currentBytes = 20_000L))
        assertFalse(hasRecentMobileTraffic(previousBytes = 10_000L, currentBytes = -1L))
    }

    @Test
    fun keepAliveDefaults_matchTheLowPowerPreset() {
        val lowPower = KeepAliveQuickPresets.first { it.id == "low_power" }
        assertTrue(lowPower.matches(KeepAliveConfig()))
        val appDefaults = AppState()
        assertEquals(lowPower.pulseMode.id, appDefaults.mobileKeepAlivePulseMode)
        assertEquals(lowPower.intervalSeconds, appDefaults.mobileKeepAliveIntervalSeconds)
    }

    @Test
    fun keepAliveServiceRequests_defersStopUntilStartAcknowledged() {
        val acks = mutableListOf<() -> Unit>()
        val timeouts = mutableListOf<() -> Unit>()
        val requests = KeepAliveServiceRequests(
            scheduleTimeout = { _, action -> timeouts += action },
            createAcknowledgement = { onAck ->
                acks += onAck
                null
            },
        )
        var stopCount = 0

        assertTrue(requests.start { true })
        assertTrue(requests.stop { stopCount += 1 })
        // Must wait for startForeground() acknowledgement before issuing stopService().
        assertEquals(0, stopCount)

        acks.single().invoke()
        assertEquals(1, stopCount)

        // Timeout firing after acknowledgement must be a no-op.
        timeouts.single().invoke()
        assertEquals(1, stopCount)

        // Duplicate stop without a new start must be ignored.
        assertFalse(requests.stop { stopCount += 1 })
        assertEquals(1, stopCount)
    }

    @Test
    fun keepAliveServiceRequests_runsStopImmediatelyWhenStartFailed() {
        val requests = KeepAliveServiceRequests(
            scheduleTimeout = { _, _ -> },
            createAcknowledgement = { null },
        )
        var stopCount = 0

        assertFalse(requests.start { false })
        assertTrue(requests.stop { stopCount += 1 })
        assertEquals(1, stopCount)
    }

    @Test
    fun tryStartKeepAliveService_returnsFalseOnForegroundStartException() {
        assertTrue(tryStartKeepAliveService { })
        assertFalse(tryStartKeepAliveService { throw IllegalStateException("background start blocked") })
    }

    @Test
    fun formatKeepAliveConfigKv_serializesAllDaemonFieldsAndSanitizesNewlines() {
        val cfg = KeepAliveConfig(
            enabled = true,
            mode = KeepAliveTargetMode.Custom,
            pulseMode = KeepAlivePulseMode.Boost,
            customHost = "cmb1.ooklaserver.net:8080\nextra=bad",
            intervalSeconds = 10,
            cellularOnly = true,
            screenOffBackoff = false,
        )
        val kv = formatKeepAliveConfigKv(cfg, screenInteractive = false, pulseNonce = 77L)
        assertTrue(kv.contains("enabled=1"))
        assertTrue(kv.contains("mode=3"))
        assertTrue(kv.contains("pulse_bytes=262144"))
        assertTrue(kv.contains("custom_target=cmb1.ooklaserver.net:8080 extra=bad"))
        assertTrue(kv.contains("interval_sec=10"))
        assertTrue(kv.contains("cellular_only=1"))
        assertTrue(kv.contains("screen_off_backoff=0"))
        assertTrue(kv.contains("screen_interactive=0"))
        assertTrue(kv.contains("pulse_nonce=77"))
    }

    @Test
    fun keepAliveStabilityHelpers_capsRingAndCalculatesLossPercent() {
        var samples = emptyList<KeepAliveProbeSample>()
        assertEquals(0, calculateKeepAliveLossPercent(samples))

        repeat(20) { i ->
            samples = appendKeepAliveSample(
                existing = samples,
                sample = KeepAliveProbeSample(ok = i % 5 != 0, latencyMs = 20L + i),
                maxCount = 14,
            )
        }
        assertEquals(14, samples.size)
        // Indices 6..19 -> failures at 10, 15 (2 of 14 = 14.28% -> 14%)
        assertEquals(14, calculateKeepAliveLossPercent(samples))
        assertEquals(39L, samples.last().latencyMs)
    }

    @Test
    fun keepAliveQuickPresets_hutchLkIsValidAndMatchesConfig() {
        val hutch = KeepAliveQuickPresets.first { it.id == "hutch_lk" }
        assertEquals("https://oneapp.hutch.lk/", normalizeKeepAliveTargetInput(hutch.customHost))
        assertEquals(5, hutch.intervalSeconds)
        assertEquals(KeepAlivePulseMode.PingOnly, hutch.pulseMode)

        val matching = KeepAliveConfig(
            enabled = true,
            mode = hutch.mode,
            pulseMode = hutch.pulseMode,
            customHost = hutch.customHost,
            intervalSeconds = hutch.intervalSeconds,
            cellularOnly = hutch.cellularOnly,
        )
        assertTrue(hutch.matches(matching))
        assertFalse(hutch.matches(matching.copy(intervalSeconds = 15)))

        val kv = formatKeepAliveConfigKv(matching, screenInteractive = true, pulseNonce = 1L)
        assertTrue(kv.contains("mode=3"))
        assertTrue(kv.contains("custom_target=https://oneapp.hutch.lk/"))
        assertTrue(kv.contains("interval_sec=5"))
        assertTrue(kv.contains("pulse_bytes=1024"))
        assertTrue(kv.contains("cellular_only=1"))
    }
}

