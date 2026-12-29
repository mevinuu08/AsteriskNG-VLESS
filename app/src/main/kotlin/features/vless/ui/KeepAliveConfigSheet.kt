// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

package features.vless.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.LocalAppServices
import engine.keepalive.KeepAliveConfig
import engine.keepalive.KeepAliveIntervalPresetsSeconds
import engine.keepalive.KeepAlivePulseMode
import engine.keepalive.KeepAliveQuickPresets
import engine.keepalive.KeepAliveStatusSnapshot
import engine.keepalive.KeepAliveTargetMode
import engine.keepalive.MaxKeepAliveIntervalSeconds
import engine.keepalive.MinKeepAliveIntervalSeconds
import engine.keepalive.normalizeKeepAliveTargetInput

@Composable
fun KeepAliveConfigSheet(
    onDismiss: () -> Unit,
) {
    val colors = LocalVlessColors.current
    val services = LocalAppServices.current
    val keepAlive = services.mobileKeepAliveController
    val uiState by keepAlive.uiState.collectAsState()
    val config = uiState.config
    val status = uiState.status
    val haptics = LocalHapticFeedback.current

    var customHostDraft by remember(config.customHost) { mutableStateOf(config.customHost) }
    var customIntervalDraft by remember(config.intervalSeconds) {
        mutableStateOf(config.sanitizedIntervalSeconds.toString())
    }

    val tap: () -> Unit = { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove) }

    VlessSheet(onDismiss = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 24.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .toggleable(
                        value = config.enabled,
                        role = Role.Switch,
                        onValueChange = { enabled ->
                            tap()
                            keepAlive.setEnabled(enabled)
                        },
                    )
                    .padding(horizontal = ScreenEdge, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(
                    text = "Keep mobile data awake",
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.ink,
                    modifier = Modifier.weight(1f),
                )
                PlainSwitch(checked = config.enabled, onCheckedChange = null)
            }
            Text(
                text = "Sends a small request now and then so the network doesn't put your connection to sleep. " +
                    "Works with or without the VPN.",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.muted,
                modifier = Modifier.padding(horizontal = ScreenEdge),
            )

            ListRow(
                title = when {
                    status.waitingForCellular && config.enabled -> "Waiting for mobile data"
                    status.lastError != null -> "The last request failed"
                    status.lastLatencyMs != null -> "Last reply in ${status.lastLatencyMs} ms"
                    config.enabled -> "Starting…"
                    else -> "Not running"
                },
                detail = statusDetail(status),
                detailColor = if (status.lastError != null) colors.danger else null,
                modifier = Modifier.padding(top = 8.dp),
            ) {
                TextAction(
                    label = "Send one now",
                    onClick = {
                        tap()
                        keepAlive.pingNow()
                    },
                )
            }

            SectionTitle("Ready-made")
            KeepAliveQuickPresets.forEach { preset ->
                ChoiceRow(
                    title = preset.label,
                    detail = preset.subtitle,
                    selected = preset.matches(config),
                    onClick = {
                        tap()
                        customHostDraft = preset.customHost
                        customIntervalDraft = preset.intervalSeconds.toString()
                        keepAlive.applyPreset(preset)
                    },
                )
            }

            SectionTitle("Send it to")
            OptionRow {
                KeepAliveTargetMode.entries.forEach { mode ->
                    OptionChip(
                        label = mode.shortLabel,
                        selected = config.mode == mode,
                        onClick = {
                            tap()
                            keepAlive.setTargetMode(mode)
                        },
                    )
                }
            }
            AnimatedVisibility(visible = config.mode == KeepAliveTargetMode.Custom) {
                val validTarget = remember(customHostDraft) { normalizeKeepAliveTargetInput(customHostDraft) }
                val isInvalid = customHostDraft.isNotBlank() && validTarget == null
                DraftField(
                    value = customHostDraft,
                    onValueChange = { customHostDraft = it },
                    label = "Website or address",
                    supportingText = if (isInvalid) "That isn't a website or address." else "For example speedtest.net or https://example.com",
                    isError = isInvalid,
                    action = "Use",
                    actionEnabled = validTarget != null && validTarget != config.customHost,
                    onAction = {
                        validTarget?.let {
                            customHostDraft = it
                            keepAlive.setCustomHost(it)
                        }
                    },
                )
            }

            SectionTitle("How often")
            OptionRow {
                KeepAliveIntervalPresetsSeconds.forEach { seconds ->
                    OptionChip(
                        label = if (seconds < 60) "$seconds s" else "${seconds / 60} min",
                        selected = config.sanitizedIntervalSeconds == seconds,
                        onClick = {
                            tap()
                            customIntervalDraft = seconds.toString()
                            keepAlive.setIntervalSeconds(seconds)
                        },
                    )
                }
            }
            val draftSeconds = customIntervalDraft.toIntOrNull()
            val validSeconds = draftSeconds?.takeIf { it in MinKeepAliveIntervalSeconds..MaxKeepAliveIntervalSeconds }
            DraftField(
                value = customIntervalDraft,
                onValueChange = { input -> customIntervalDraft = input.filter { it.isDigit() }.take(3) },
                label = "Seconds",
                supportingText = "From $MinKeepAliveIntervalSeconds to $MaxKeepAliveIntervalSeconds. Longer uses less battery.",
                isError = draftSeconds != null && validSeconds == null,
                action = "Use",
                actionEnabled = validSeconds != null && validSeconds != config.sanitizedIntervalSeconds,
                onAction = { validSeconds?.let(keepAlive::setIntervalSeconds) },
                keyboardType = KeyboardType.Number,
            )

            SectionTitle("Size of each request")
            OptionRow {
                KeepAlivePulseMode.entries.forEach { size ->
                    OptionChip(
                        label = size.shortLabel,
                        selected = config.pulseMode == size,
                        onClick = {
                            tap()
                            keepAlive.setPulseMode(size)
                        },
                    )
                }
            }
            Text(
                text = "1 KB is enough for most networks. Try a bigger size if your speed still drops when idle.",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.muted,
                modifier = Modifier.padding(horizontal = ScreenEdge, vertical = 8.dp),
            )

            GroupDivider()
            ToggleRow(
                title = "Only on mobile data",
                detail = "Pauses on Wi-Fi.",
                checked = config.cellularOnly,
                onCheckedChange = {
                    tap()
                    keepAlive.setCellularOnly(it)
                },
            )
            ToggleRow(
                title = "Slow down with the screen off",
                detail = "At most one request every 5 minutes.",
                checked = config.screenOffBackoff,
                onCheckedChange = {
                    tap()
                    keepAlive.setScreenOffBackoff(it)
                },
            )

            if (status.recentLog.isNotBlank()) {
                SectionTitle("Recent requests")
                Text(
                    text = status.recentLog,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.muted,
                    modifier = Modifier.padding(horizontal = ScreenEdge),
                )
            }
        }
    }
}

internal fun KeepAliveConfig.targetLabel(): String {
    return if (mode == KeepAliveTargetMode.Custom) customHost.ifBlank { "No address yet" } else mode.shortLabel
}

/** For example "speedtest.net, none lost out of 14". */
private fun statusDetail(status: KeepAliveStatusSnapshot): String? {
    status.lastError?.let { return it }
    val samples = status.recentSamples
    val lost = samples.count { !it.ok }
    return listOfNotNull(
        status.activeHost.ifBlank { null },
        if (samples.isEmpty()) null else if (lost == 0) "none of the last ${samples.size} lost" else "$lost of the last ${samples.size} lost",
    ).joinToString(", ").ifBlank { null }
}

@Composable
private fun OptionRow(content: @Composable FlowRowScope.() -> Unit) {
    FlowRow(
        modifier = Modifier
            .fillMaxWidth()
            .selectableGroup()
            .padding(horizontal = ScreenEdge, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

@Composable
private fun DraftField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    supportingText: String,
    isError: Boolean,
    action: String,
    actionEnabled: Boolean,
    onAction: () -> Unit,
    keyboardType: KeyboardType = KeyboardType.Uri,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        supportingText = { Text(supportingText) },
        isError = isError,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        shape = ControlShape,
        trailingIcon = { TextAction(label = action, onClick = onAction, enabled = actionEnabled) },
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = ScreenEdge, vertical = 8.dp),
    )
}
