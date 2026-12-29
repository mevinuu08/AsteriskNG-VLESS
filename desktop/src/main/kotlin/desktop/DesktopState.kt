// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

package desktop

import app.AppState
import app.ProxyServerState
import app.modes.RunModeVpnService
import features.proxy.server.model.VLESS
import features.vless.VlessNodeSummary
import features.vless.buildFullSpeedGlobalRouteRules
import features.vless.toVlessNodeSummaryOrNull
import kotlinx.serialization.Serializable

internal const val OwnServersGroupId = 0
internal const val DefaultPort = 10808

@Serializable
internal enum class ThemeChoice(val label: String) {
    System("Automatic"),
    Light("Light"),
    Dark("Dark"),
}

@Serializable
internal data class DesktopServer(val id: Int, val groupId: Int, val server: VLESS)

@Serializable
internal data class DesktopSubscription(
    val id: Int,
    val name: String,
    val url: String,
    val updatedAtMillis: Long = 0,
)

@Serializable
internal data class DesktopState(
    val servers: List<DesktopServer> = emptyList(),
    val subscriptions: List<DesktopSubscription> = emptyList(),
    val selectedServerId: Int? = null,
    val nextId: Int = 1,
    val port: Int = DefaultPort,
    val setSystemProxy: Boolean = true,
    val keepRunningWhenClosed: Boolean = true,
    val theme: ThemeChoice = ThemeChoice.System,
) {
    val selectedServer: DesktopServer?
        get() = servers.firstOrNull { it.id == selectedServerId }
}

internal fun DesktopServer.toServerState() = ProxyServerState(id = id, server = server, groupId = groupId)

internal fun DesktopServer.summary(selectedId: Int?): VlessNodeSummary =
    checkNotNull(toServerState().toVlessNodeSummaryOrNull(selectedId ?: -1))

internal fun DesktopState.addServers(groupId: Int, added: List<VLESS>): DesktopState {
    val known = servers.filter { it.groupId == groupId }.mapTo(mutableSetOf()) { it.server }
    val fresh = added.distinct().filterNot(known::contains)
        .mapIndexed { index, server -> DesktopServer(nextId + index, groupId, server) }
    return copy(
        servers = servers + fresh,
        nextId = nextId + fresh.size,
        selectedServerId = selectedServer?.id ?: fresh.firstOrNull()?.id,
    )
}

/** Servers that are still in the subscription keep their id, so the selected one stays selected. */
internal fun DesktopState.replaceSubscriptionServers(groupId: Int, received: List<VLESS>, now: Long): DesktopState {
    val old = servers.filter { it.groupId == groupId }.toMutableList()
    var id = nextId
    val updated = received.distinct().map { server ->
        val match = old.firstOrNull { it.server == server }
            ?: old.singleOrNull { it.server.remarks == server.remarks }
        if (match != null) old.remove(match)
        DesktopServer(match?.id ?: id++, groupId, server)
    }
    val all = servers.filterNot { it.groupId == groupId } + updated
    return copy(
        servers = all,
        nextId = id,
        selectedServerId = selectedServerId?.takeIf { selected -> all.any { it.id == selected } } ?: all.firstOrNull()?.id,
        subscriptions = subscriptions.map { if (it.id == groupId) it.copy(updatedAtMillis = now) else it },
    )
}

internal fun DesktopState.removeServer(id: Int): DesktopState {
    val left = servers.filterNot { it.id == id }
    return copy(
        servers = left,
        selectedServerId = if (selectedServerId == id) left.firstOrNull()?.id else selectedServerId,
    )
}

internal fun DesktopState.removeSubscription(id: Int): DesktopState {
    val left = servers.filterNot { it.groupId == id }
    return copy(
        subscriptions = subscriptions.filterNot { it.id == id },
        servers = left,
        selectedServerId = selectedServerId?.takeIf { selected -> left.any { it.id == selected } } ?: left.firstOrNull()?.id,
    )
}

/** What the shared Xray config code expects, with the app's low-latency global profile. */
internal fun DesktopState.toAppState(): AppState {
    val rules = buildFullSpeedGlobalRouteRules()
    return AppState(
        runMode = RunModeVpnService,
        proxyServers = servers.map(DesktopServer::toServerState),
        selectedProxyServerId = selectedServerId ?: -1,
        localProxyPort = port.toString(),
        routeRules = rules,
        nextRouteRuleId = rules.size + 1,
        enableSniffing = false,
        enableMux = false,
        enableDnsServeStale = true,
        coreLogLevel = WarningLogLevel,
    )
}

private const val WarningLogLevel = 2
