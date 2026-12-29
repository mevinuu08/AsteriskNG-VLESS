// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

package features.vless.ui

import features.vless.VlessNodeSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VlessLabelsTest {
    private fun node(transport: String, security: String, flow: String) = VlessNodeSummary(
        id = 1,
        remarks = "Test",
        host = "example.com",
        port = "443",
        transport = transport,
        security = security,
        flow = flow,
        latency = "",
        isSelected = true,
    )

    @Test
    fun connectionSummaryUsesReadableNames() {
        assertEquals("TCP, Reality, Vision", node("raw", "reality", "xtls-rprx-vision").connectionSummary())
        assertEquals("WebSocket, TLS", node("ws", "tls", "").connectionSummary())
        assertEquals("gRPC, no TLS", node("grpc", "none", "").connectionSummary())
        assertEquals("XHTTP, TLS", node("xhttp", "tls", "").connectionSummary())
    }

    @Test
    fun connectedForStartsAfterOneMinute() {
        assertNull(formatConnectedFor(59_999L))
        assertEquals("1 min", formatConnectedFor(60_000L))
        assertEquals("59 min", formatConnectedFor(3_599_999L))
        assertEquals("1 h", formatConnectedFor(3_600_000L))
        assertEquals("26 h 5 min", formatConnectedFor((26 * 60 + 5) * 60_000L))
    }

    @Test
    fun bitRatePicksAReadableUnit() {
        assertEquals("0 Kbps", formatBitRate(0.0))
        assertEquals("180 Kbps", formatBitRate(180_000.0))
        assertEquals("1.5 Mbps", formatBitRate(1_500_000.0))
        assertEquals("85 Mbps", formatBitRate(85_000_000.0))
    }
}
