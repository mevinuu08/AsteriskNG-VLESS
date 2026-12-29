// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

package engine.vpn

import app.AppState
import app.ProxyServerState
import engine.xray.XrayConfigRequest
import engine.xray.buildXrayDnsPlan
import features.vless.parseAndValidateVlessUri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VpnDnsTest {
    @Test
    fun androidGetsAnAddressInsideTheTunnel() {
        // A public resolver here makes Android use its encrypted DNS over UDP 443, which the default rules block.
        val options = AppState().toTunOptions()

        assertEquals(listOf("172.19.0.2"), options.dnsServers)
        assertEquals("172.19.0.1", options.ipv4Address.address)
        assertEquals(30, options.ipv4Address.prefixLength)
    }

    @Test
    fun xrayNeverUsesTheTunnelAddressAsItsUpstream() {
        val state = AppState(proxyDns = emptyList(), directDns = emptyList())
        val upstream = dnsServersOf(state)

        assertTrue(upstream, upstream.contains("8.8.8.8"))
        assertFalse(upstream, upstream.contains("172.19.0.2"))
        assertTrue(dnsServersOf(state.copy(tunVpnDns = "9.9.9.9")).contains("9.9.9.9"))
    }

    private fun dnsServersOf(state: AppState): String {
        val server = parseAndValidateVlessUri("vless://11111111-1111-4111-8111-111111111111@192.0.2.1:443#Test").getOrThrow()
        return XrayConfigRequest(
            appState = state,
            selectedServer = ProxyServerState(id = 1, groupId = 1, server = server),
            inbounds = emptyList(),
        ).buildXrayDnsPlan().servers.toString()
    }
}
