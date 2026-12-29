// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

package desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import features.vless.ui.AsteriskVlessTheme
import features.vless.ui.ControlShape
import features.vless.ui.LocalVlessColors
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay

internal enum class Section(val label: String) {
    Connect("Connect"),
    Servers("Servers"),
    Subscriptions("Subscriptions"),
    Settings("Settings"),
    Logs("Logs"),
}

/** [active] is false while the window is hidden, and then nothing is measured or redrawn. */
@Composable
internal fun DesktopApp(controller: DesktopController, traySupported: Boolean, active: Boolean) {
    val state by controller.state.collectAsState()
    val message by controller.message.collectAsState()
    var section by remember { mutableStateOf(Section.Connect) }
    val dark = when (state.theme) {
        ThemeChoice.System -> isSystemInDarkTheme()
        ThemeChoice.Light -> false
        ThemeChoice.Dark -> true
    }

    LaunchedEffect(message) {
        if (message != null) {
            delay(5.seconds)
            controller.showMessage(null)
        }
    }

    AsteriskVlessTheme(darkTheme = dark) {
        val colors = LocalVlessColors.current
        Row(modifier = Modifier.fillMaxSize().background(colors.background)) {
            Sidebar(selected = section, onSelect = { section = it })
            Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                Box(modifier = Modifier.fillMaxHeight().widthIn(max = 680.dp).fillMaxWidth()) {
                    when (section) {
                        Section.Connect -> ConnectScreen(controller, active, onChooseServer = { section = Section.Servers }, onOpenLogs = { section = Section.Logs })
                        Section.Servers -> ServersScreen(controller)
                        Section.Subscriptions -> SubscriptionsScreen(controller)
                        Section.Settings -> SettingsScreen(controller, traySupported)
                        Section.Logs -> LogsScreen()
                    }
                }
                message?.let { text ->
                    Snackbar(
                        containerColor = colors.ink,
                        contentColor = colors.background,
                        shape = ControlShape,
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(20.dp)
                            .widthIn(max = 560.dp)
                            .semantics { liveRegion = LiveRegionMode.Polite },
                    ) { Text(text, style = MaterialTheme.typography.bodyMedium) }
                }
            }
        }
    }
}

@Composable
private fun Sidebar(selected: Section, onSelect: (Section) -> Unit) {
    val colors = LocalVlessColors.current
    Column(
        modifier = Modifier
            .width(184.dp)
            .fillMaxHeight()
            .background(colors.panel)
            .padding(12.dp)
            .selectableGroup(),
    ) {
        Text(
            text = "AsteriskNG",
            style = MaterialTheme.typography.titleMedium,
            color = colors.ink,
            modifier = Modifier.padding(start = 12.dp, top = 12.dp, bottom = 20.dp),
        )
        Section.entries.forEach { section ->
            val isSelected = section == selected
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(ControlShape)
                    .background(if (isSelected) colors.accentWash else colors.panel)
                    .selectable(selected = isSelected, role = Role.Tab, onClick = { onSelect(section) })
                    .heightIn(min = 42.dp)
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(
                    text = section.label,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (isSelected) colors.accent else colors.muted,
                )
            }
        }
    }
}
