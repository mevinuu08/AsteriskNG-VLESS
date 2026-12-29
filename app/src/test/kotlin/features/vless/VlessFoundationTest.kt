// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

package features.vless

import app.AppState
import app.ProxyServerState
import app.modes.RunModeBpf2Socks
import app.modes.RunModeVpnService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VlessFoundationTest {
    @Test
    fun appStateDefaults_workWithoutRootAndSaveBattery() {
        val state = AppState()

        assertEquals(RunModeVpnService, state.runMode)
        assertTrue(state.enableRootDeepSleep)
        assertTrue(state.enableNormalVpnCoexistence)
        assertFalse(state.enableNetMergeCoexistence)
        assertFalse(state.enableTrafficStatsNotification)
        assertFalse(state.enableMux)
    }

    @Test
    fun parseAndValidateVlessUri_parsesRealityVisionLink() {
        val uri = "vless://11111111-1111-4111-8111-111111111111@example.com:443" +
            "?encryption=none&flow=xtls-rprx-vision&security=reality&sni=www.cloudflare.com" +
            "&fp=chrome&pbk=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA&sid=abcd1234&type=tcp#MyVLESS"

        val parsed = parseAndValidateVlessUri(uri)

        assertTrue(parsed.isSuccess)
        val vless = parsed.getOrThrow()
        assertEquals("MyVLESS", vless.remarks)
        assertEquals("example.com", vless.server)
        assertEquals("443", vless.port)
        assertEquals("xtls-rprx-vision", vless.flow)
        assertEquals("reality", vless.parms.security)

        val summary = ProxyServerState(id = 7, groupId = 1, server = vless)
            .toVlessNodeSummaryOrNull(selectedServerId = 7)
        assertNotNull(summary)
        assertTrue(summary!!.isSelected)
        assertEquals("reality", summary.security)
        assertEquals("raw", summary.transport)
    }

    @Test
    fun parseAndValidateVlessUri_rejectsNonVlessScheme() {
        val result = parseAndValidateVlessUri("vmess://eyJhZGQiOiIxLjEuMS4xIn0=")

        assertTrue(result.isFailure)
    }

    @Test
    fun withRootVlessLowBatteryProfile_configuresFullSpeedAndKeepsVpnMode() {
        val base = AppState(
            runMode = RunModeVpnService,
            enableRootDeepSleep = false,
            enableTrafficStatsNotification = true,
            enableMux = true,
            enableAccessLog = true,
            enableNormalVpnCoexistence = false,
        )

        val tuned = base.withRootVlessLowBatteryProfile(
            coexistWithNormalVpn = true,
            fullSpeedGlobalRouting = true,
        )

        assertEquals(RunModeVpnService, tuned.runMode)
        assertTrue(tuned.enableRootDeepSleep)
        assertFalse(tuned.enableTrafficStatsNotification)
        assertFalse(tuned.enableMux)
        assertFalse(tuned.enableAccessLog)
        assertEquals(4, tuned.coreLogLevel)
        assertFalse(tuned.enableSniffing)
        assertTrue(tuned.enableDnsServeStale)
        assertFalse(tuned.enableDnsParallelQuery)
        assertTrue(tuned.enableNormalVpnCoexistence)
        assertEquals(listOf("private_direct", "private_domains_direct"), tuned.routeRules.map { it.remarks })
    }

    @Test
    fun withRootVlessLowBatteryProfile_preservesExistingRootTransportMode() {
        val base = AppState(runMode = RunModeBpf2Socks)

        val tuned = base.withRootVlessLowBatteryProfile()

        assertEquals(RunModeBpf2Socks, tuned.runMode)
    }
}
