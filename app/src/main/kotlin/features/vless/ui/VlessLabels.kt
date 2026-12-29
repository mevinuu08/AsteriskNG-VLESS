// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

package features.vless.ui

import features.vless.RootTransportMode
import features.vless.VlessNodeSummary

/** For example "TCP, Reality, Vision". */
internal fun VlessNodeSummary.connectionSummary(): String {
    return listOf(transportLabel(transport), securityLabel(security), flowLabel(flow))
        .filter(String::isNotBlank)
        .joinToString(", ")
}

internal fun transportLabel(transport: String): String = when (transport.lowercase()) {
    "", "raw", "tcp" -> "TCP"
    "ws", "websocket" -> "WebSocket"
    "grpc" -> "gRPC"
    "httpupgrade" -> "HTTPUpgrade"
    else -> transport.uppercase()
}

internal fun securityLabel(security: String): String = when (security.lowercase()) {
    "", "none" -> "no TLS"
    "reality" -> "Reality"
    else -> security.uppercase()
}

private fun flowLabel(flow: String): String = when {
    flow.contains("vision", ignoreCase = true) -> "Vision"
    else -> flow
}

internal fun RootTransportMode.label(): String = when (this) {
    RootTransportMode.Tproxy -> "TPROXY"
    RootTransportMode.Bpf2Socks -> "BPF2SOCKS"
    RootTransportMode.Tun2Socks -> "TUN2SOCKS"
    RootTransportMode.VpnService -> "VPN"
}

/** "12 min" or "2 h 5 min"; null during the first minute. */
internal fun formatConnectedFor(elapsedMs: Long): String? {
    val minutes = elapsedMs / 60_000L
    val hours = minutes / 60
    return when {
        minutes < 1 -> null
        hours < 1 -> "$minutes min"
        minutes % 60 == 0L -> "$hours h"
        else -> "$hours h ${minutes % 60} min"
    }
}
