// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

package features.vless

import app.AppState
import app.DefaultRouteOutboundTag
import app.ProxyServerState
import app.modes.RunModeBpf2Socks
import app.modes.RunModeTproxy
import app.modes.RunModeTun2Socks
import app.modes.RunModeVpnService
import features.proxy.server.model.ProxyServer
import features.proxy.server.model.ProxyServerConstants
import features.proxy.server.model.VLESS
import features.proxy.server.model.toCanonicalV2RayTransportType
import features.routing.model.RouteRule

enum class RootTransportMode(val runMode: Int) {
    Tproxy(RunModeTproxy),
    Bpf2Socks(RunModeBpf2Socks),
    Tun2Socks(RunModeTun2Socks),
    VpnService(RunModeVpnService),
    ;

    companion object {
        fun fromRunMode(runMode: Int): RootTransportMode {
            return entries.firstOrNull { it.runMode == runMode } ?: Tproxy
        }
    }
}

data class VlessNodeSummary(
    val id: Int,
    val remarks: String,
    val host: String,
    val port: String,
    val transport: String,
    val security: String,
    val flow: String,
    val latency: String,
    val isSelected: Boolean,
)

internal fun ProxyServerState.toVlessNodeSummaryOrNull(selectedServerId: Int): VlessNodeSummary? {
    val vless = server as? VLESS ?: return null
    val transport = vless.parms.type.toCanonicalV2RayTransportType().ifBlank { "raw" }
    val security = vless.parms.security.ifBlank { "none" }
    return VlessNodeSummary(
        id = id,
        remarks = vless.remarks.ifBlank { "${vless.server}:${vless.port}" },
        host = vless.server,
        port = vless.port,
        transport = transport,
        security = security,
        flow = vless.flow,
        latency = latency,
        isSelected = id == selectedServerId,
    )
}

internal fun parseAndValidateVlessUri(rawUri: String): Result<VLESS> {
    val trimmed = rawUri.trim()
    if (!trimmed.startsWith("${ProxyServerConstants.PROTOCOL_VLESS}://", ignoreCase = true)) {
        return Result.failure(IllegalArgumentException("Only vless:// URIs are supported"))
    }
    return runCatching {
        val parsed = ProxyServer.parse(trimmed) as? VLESS
            ?: throw IllegalArgumentException("Parsed configuration is not a VLESS node")
        val issues = parsed.validateFull()
        if (issues.isNotEmpty()) {
            throw IllegalArgumentException(
                "Invalid VLESS configuration (${issues.size} validation issue(s))",
            )
        }
        parsed
    }
}

internal fun buildFullSpeedGlobalRouteRules(): List<RouteRule> {
    return listOf(
        RouteRule(
            id = 1,
            remarks = "private_direct",
            outboundTag = "direct",
            ip = listOf("geoip:private"),
            enabled = true,
        ),
        RouteRule(
            id = 2,
            remarks = "private_domains_direct",
            outboundTag = "direct",
            domain = listOf("geosite:private"),
            enabled = true,
        ),
    )
}

internal fun AppState.withRootVlessLowBatteryProfile(
    coexistWithNormalVpn: Boolean = true,
    fullSpeedGlobalRouting: Boolean = false,
): AppState {
    val updated = copy(
        enableRootDeepSleep = true,
        enableTrafficStatsNotification = false,
        enableMux = false,
        enableAccessLog = false,
        coreLogLevel = CoreLogLevelErrorOnly,
        enableDnsServeStale = true,
        enableDnsParallelQuery = false,
        enableSniffing = if (fullSpeedGlobalRouting) false else enableSniffing,
        enableNormalVpnCoexistence = coexistWithNormalVpn,
    )
    if (!fullSpeedGlobalRouting) return updated
    val globalRules = buildFullSpeedGlobalRouteRules()
    return updated.copy(
        defaultRouteOutboundTag = DefaultRouteOutboundTag,
        routeRules = globalRules,
        nextRouteRuleId = maxOf(nextRouteRuleId, globalRules.maxOf(RouteRule::id) + 1),
    )
}

private const val CoreLogLevelErrorOnly = 4
