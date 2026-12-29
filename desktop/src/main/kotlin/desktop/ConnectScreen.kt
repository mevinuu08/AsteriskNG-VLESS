// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

package desktop

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import features.vless.ui.ControlShape
import features.vless.ui.ListRow
import features.vless.ui.LocalVlessColors
import features.vless.ui.ScreenEdge
import features.vless.ui.TextAction
import features.vless.ui.connectionSummary
import features.vless.ui.formatConnectedFor
import java.time.Duration
import java.time.Instant
import java.util.Locale
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.delay

@Composable
internal fun ConnectScreen(
    controller: DesktopController,
    active: Boolean,
    onChooseServer: () -> Unit,
    onOpenLogs: () -> Unit,
) {
    val colors = LocalVlessColors.current
    val state by controller.state.collectAsState()
    val connection by controller.connection.collectAsState()
    val delays by controller.delays.collectAsState()
    val server = state.selectedServer?.summary(state.selectedServerId)
    val isOn = connection.phase == ConnectionPhase.On
    val connectedFor = rememberConnectedFor(connection.since.takeIf { isOn && active })
    val delay = delays[server?.id]
    val noReply = isOn && delay == Delay.NoReply
    val busy = connection.phase == ConnectionPhase.Connecting || connection.phase == ConnectionPhase.Disconnecting

    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(if (isOn && !noReply) colors.accentWash else colors.background)
                .padding(start = ScreenEdge, end = ScreenEdge, top = 36.dp, bottom = 24.dp),
        ) {
            Text(
                text = when (connection.phase) {
                    ConnectionPhase.Connecting -> "Connecting…"
                    ConnectionPhase.Disconnecting -> "Disconnecting…"
                    ConnectionPhase.On -> if (noReply) "No reply" else "Connected"
                    ConnectionPhase.Off -> if (server == null) "No server yet" else "Not connected"
                },
                style = MaterialTheme.typography.displaySmall,
                color = colors.ink,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
            Text(
                text = when {
                    server == null -> "Add one from a vless:// link or a subscription."
                    noReply -> "${server.remarks} isn't answering. Check your internet, or choose another server."
                    isOn && connectedFor != null -> "to ${server.remarks} for $connectedFor"
                    isOn || busy -> "to ${server.remarks}"
                    else -> "${server.remarks} is ready"
                },
                style = MaterialTheme.typography.bodyLarge,
                color = colors.muted,
            )
            Spacer(modifier = Modifier.height(24.dp))
            val buttonModifier = Modifier.widthIn(min = 220.dp).heightIn(min = 48.dp)
            if (isOn) {
                OutlinedButton(
                    onClick = { controller.toggle() },
                    shape = ControlShape,
                    border = BorderStroke(1.dp, colors.faint),
                    modifier = buttonModifier,
                ) { Text("Disconnect", color = colors.ink, style = MaterialTheme.typography.titleMedium) }
            } else {
                Button(
                    onClick = { if (server == null) onChooseServer() else controller.toggle() },
                    enabled = !busy,
                    shape = ControlShape,
                    modifier = buttonModifier,
                ) { Text(if (server == null) "Add a server" else "Connect", style = MaterialTheme.typography.titleMedium) }
            }
        }

        connection.error?.let { error ->
            ListRow(title = "Something went wrong", detail = error, detailColor = colors.danger) {
                TextAction(label = "View logs", onClick = onOpenLogs)
            }
        }
        if (server == null) return@Column

        Spacer(modifier = Modifier.height(8.dp))
        ListRow(
            title = server.remarks,
            detail = "${server.host}:${server.port}\n${server.connectionSummary()}",
        ) { TextAction(label = "Change", onClick = onChooseServer) }
        ListRow(
            title = "Ping",
            value = delay?.label() ?: "Click to test",
            valueColor = if (delay == Delay.NoReply) colors.danger else null,
            onClick = { controller.testDelays(setOf(server.id)) },
        )
        if (isOn) {
            ProxyUseRow(state.port, connection.systemProxySet, controller)
            val address = connection.exitAddress
            ListRow(
                title = "Address websites see",
                detail = address?.let { listOf(it.city, it.countryCode, it.org).filter(String::isNotBlank).joinToString(", ") },
                value = address?.ip ?: "Click to check",
                onClick = controller::lookUpExitAddress,
            )
            if (active) SpeedRow(controller)
        }
    }
}

@Composable
private fun ProxyUseRow(port: Int, systemProxySet: Boolean, controller: DesktopController) {
    if (systemProxySet) {
        ListRow(
            title = "What is protected",
            detail = "Browsers and other apps that follow this computer's proxy setting. Games and some other apps ignore it.",
        )
    } else {
        ListRow(
            title = "Set your apps to use the proxy",
            detail = "Only apps you set to $LoopbackHost, port $port are protected. It works as an HTTP or SOCKS5 proxy.",
            detailColor = LocalVlessColors.current.warning,
        ) {
            TextAction(
                label = "Copy",
                onClick = {
                    copyText("$LoopbackHost:$port")
                    controller.showMessage("Copied.")
                },
            )
        }
    }
}

@Composable
private fun SpeedRow(controller: DesktopController) {
    val speed by produceState<Pair<Traffic, Traffic>?>(null) {
        var last: Traffic? = null
        var lastAt = TimeSource.Monotonic.markNow()
        while (true) {
            val now = controller.traffic()
            val previous = last
            val millis = lastAt.elapsedNow().inWholeMilliseconds.coerceAtLeast(1)
            if (now != null) {
                val rate = Traffic(
                    down = previous?.let { (now.down - it.down) * 1000 / millis } ?: 0,
                    up = previous?.let { (now.up - it.up) * 1000 / millis } ?: 0,
                )
                value = rate to now
            }
            last = now
            lastAt = TimeSource.Monotonic.markNow()
            delay(SpeedInterval)
        }
    }
    val [rate, total] = speed ?: (Traffic(0, 0) to Traffic(0, 0))
    ListRow(
        title = "Speed",
        detail = "${formatBytes(total.down + total.up)} used since you connected",
        value = "${formatBytes(rate.down)}/s down\n${formatBytes(rate.up)}/s up",
    )
}

private val SpeedInterval = 2_000.milliseconds

@Composable
private fun rememberConnectedFor(since: Instant?): String? {
    val text by produceState<String?>(null, since) {
        while (true) {
            value = since?.let { formatConnectedFor(Duration.between(it, Instant.now()).toMillis()) }
            if (since == null) break
            delay(15.seconds)
        }
    }
    return text
}

internal fun Delay.label(): String = when (this) {
    Delay.Testing -> "Testing…"
    Delay.NoReply -> "No reply"
    is Delay.Millis -> "$value ms"
}

internal fun formatBytes(bytes: Long): String {
    val units = listOf("KB", "MB", "GB", "TB")
    var value = bytes / 1024.0
    var unit = 0
    while (value >= 1000 && unit < units.lastIndex) {
        value /= 1024
        unit++
    }
    val digits = if (unit == 0 || value >= 100) 0 else 1
    return String.format(Locale.ROOT, "%.${digits}f %s", value, units[unit])
}
