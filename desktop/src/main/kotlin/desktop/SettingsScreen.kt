// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

package desktop

import app.ProjectInfo
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import features.vless.ui.FormField
import features.vless.ui.ListRow
import features.vless.ui.LocalVlessColors
import features.vless.ui.PickerOption
import features.vless.ui.PickerRow
import features.vless.ui.ScreenEdge
import features.vless.ui.ScreenTitle
import features.vless.ui.SectionTitle
import features.vless.ui.TextAction
import features.vless.ui.ToggleRow

@Composable
internal fun SettingsScreen(controller: DesktopController, traySupported: Boolean) {
    val state by controller.state.collectAsState()
    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        ScreenTitle("Settings", modifier = Modifier.padding(top = 20.dp, bottom = 4.dp))

        SectionTitle("Connection")
        if (controller.canSetSystemProxy) {
            ToggleRow(
                title = "Set up this computer's apps",
                detail = "Changes the computer's proxy setting while you are connected, and puts yours back afterwards.",
                checked = state.setSystemProxy,
                onCheckedChange = { on ->
                    controller.update { it.copy(setSystemProxy = on) }
                    controller.reconnect()
                },
            )
        } else {
            ListRow(
                title = "Set up each app yourself",
                detail = "This desktop has no proxy setting that the app can change. Point your browser to $LoopbackHost, port ${state.port}.",
            )
        }
        PortRow(controller, state.port)

        SectionTitle("App")
        if (traySupported) {
            ToggleRow(
                title = "Stay connected when the window is closed",
                detail = "The app keeps running next to the clock.",
                checked = state.keepRunningWhenClosed,
                onCheckedChange = { on -> controller.update { it.copy(keepRunningWhenClosed = on) } },
            )
        }
        PickerRow(
            title = "Appearance",
            options = ThemeChoice.entries.map { PickerOption(it.label) },
            selectedIndex = state.theme.ordinal,
            onSelect = { index -> controller.update { it.copy(theme = ThemeChoice.entries[index]) } },
        )
        ListRow(title = "Version", value = ProjectInfo.VERSION_NAME)
    }
}

@Composable
private fun PortRow(controller: DesktopController, port: Int) {
    val field = rememberTextFieldState(port.toString())
    val typed = field.text.toString().trim().toIntOrNull()
    val valid = typed != null && typed in 1024..65535
    Row(
        modifier = Modifier.padding(horizontal = ScreenEdge, vertical = 8.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        FormField(field, "Local port", modifier = Modifier.width(180.dp), error = if (valid) null else "1024 to 65535")
        if (valid && typed != port) {
            TextAction(
                label = "Save",
                onClick = {
                    controller.update { it.copy(port = typed) }
                    controller.reconnect()
                },
                modifier = Modifier.padding(start = 12.dp),
            )
        }
    }
}

@Composable
internal fun LogsScreen() {
    val colors = LocalVlessColors.current
    val lines by AppLog.lines.collectAsState()
    Column(modifier = Modifier.fillMaxSize()) {
        ScreenTitle("Logs", modifier = Modifier.padding(top = 20.dp, bottom = 4.dp)) {
            TextAction("Copy", onClick = { copyText(lines.joinToString("\n")) }, enabled = lines.isNotEmpty())
            TextAction("Clear", onClick = AppLog::clear, enabled = lines.isNotEmpty())
        }
        if (lines.isEmpty()) {
            Text(
                text = "Nothing logged yet",
                style = MaterialTheme.typography.bodyLarge,
                color = colors.muted,
                modifier = Modifier.padding(horizontal = ScreenEdge, vertical = 8.dp),
            )
        }
        SelectionContainer {
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(lines.asReversed()) { line ->
                    Text(
                        text = line,
                        style = MaterialTheme.typography.bodySmall,
                        color = when {
                            "[Error]" in line -> colors.danger
                            "[Warning]" in line -> colors.warning
                            else -> colors.ink
                        },
                        modifier = Modifier.padding(horizontal = ScreenEdge, vertical = 4.dp),
                    )
                }
            }
        }
    }
}
