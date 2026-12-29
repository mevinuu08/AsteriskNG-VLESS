// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

package engine.vpn

object VpnDefaults {
    const val LOCAL_PROXY_PORT = 10_808
    const val VPN_APPEND_HTTP_PROXY_FALLBACK_PORT = 10_809
    // The TUN ends in the local TCP/IP stack, so its MTU is independent of the physical link. Larger
    // packets cost fewer TUN reads and writes, and 8192 still fits a UDP packet in one Xray buffer.
    const val MTU = 8192
    const val MTU_MIN = 1280
    const val MTU_MAX = 65_535
    // An address inside the tunnel, answered by Xray. With a public resolver such as 8.8.8.8, Android
    // switches to that resolver's own encrypted DNS over UDP 443, which the default rules block, and
    // every name lookup then waits for a timeout.
    const val IPV4_DNS = "172.19.0.2"
    /** The upstream when no other server is set. Also the [IPV4_DNS] that installs up to 1.5.7 saved. */
    const val PUBLIC_IPV4_DNS = "8.8.8.8"
    val PROXY_DNS_SERVERS = listOf("https://8.8.8.8/dns-query")
    val DIRECT_DNS_SERVERS = listOf("localhost")
    const val IPV4_CIDR = "172.19.0.1/30"
    const val IPV6_CIDR = "fdfe:dcba:9876::1/126"
}
