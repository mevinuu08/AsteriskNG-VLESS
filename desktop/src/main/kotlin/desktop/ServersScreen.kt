// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

package desktop

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import features.vless.ui.ActionPadding
import features.vless.ui.ChoiceRow
import features.vless.ui.ConfirmDialog
import features.vless.ui.FormField
import features.vless.ui.IconAction
import features.vless.ui.LocalVlessColors
import features.vless.ui.ScreenEdge
import features.vless.ui.ScreenTitle
import features.vless.ui.SectionTitle
import features.vless.ui.TextAction
import features.vless.ui.connectionSummary
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Copy
import top.yukonga.miuix.kmp.icon.symbol.Delete
import top.yukonga.miuix.kmp.icon.symbol.Edit

@Composable
internal fun ServersScreen(controller: DesktopController) {
    val colors = LocalVlessColors.current
    val state by controller.state.collectAsState()
    val delays by controller.delays.collectAsState()
    var editing by remember { mutableStateOf<DesktopServer?>(null) }
    var deleting by remember { mutableStateOf<DesktopServer?>(null) }

    Column(modifier = Modifier.fillMaxSize()) {
        ScreenTitle("Servers", modifier = Modifier.padding(top = 20.dp, bottom = 4.dp)) {
            if (state.servers.isNotEmpty()) TextAction("Test all", onClick = { controller.testDelays() })
            TextAction("Paste a link", onClick = { controller.addFromText(pasteText()) })
        }
        if (state.servers.isEmpty()) {
            Text(
                text = "Copy a vless:// link, then choose \"Paste a link\". To add many at once, use Subscriptions.",
                style = MaterialTheme.typography.bodyLarge,
                color = colors.muted,
                modifier = Modifier.padding(horizontal = ScreenEdge, vertical = 8.dp),
            )
        }
        LazyColumn(modifier = Modifier.fillMaxSize()) {
            val groups = listOf(OwnServersGroupId to "Added by you") + state.subscriptions.map { it.id to it.name }
            val filled = groups.filter { [id, _] -> state.servers.any { it.groupId == id } }
            filled.forEach { [groupId, name] ->
                if (filled.size > 1 || groupId != OwnServersGroupId) item(key = "group-$groupId") { SectionTitle(name) }
                items(state.servers.filter { it.groupId == groupId }, key = DesktopServer::id) { server ->
                    val summary = server.summary(state.selectedServerId)
                    val delay = delays[server.id]
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(end = ScreenEdge - ActionPadding),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ChoiceRow(
                            title = summary.remarks,
                            detail = "${summary.host}:${summary.port}\n${summary.connectionSummary()}",
                            selected = summary.isSelected,
                            onClick = { controller.select(server.id) },
                            modifier = Modifier.weight(1f),
                        )
                        if (delay != null) {
                            Text(
                                text = delay.label(),
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (delay == Delay.NoReply) colors.danger else colors.muted,
                                modifier = Modifier.padding(end = 8.dp),
                            )
                        }
                        IconAction(MiuixIcons.Symbol.Copy, "Copy link for ${summary.remarks}", onClick = {
                            copyText(server.server.getUrl())
                            controller.showMessage("Copied. Anyone with this link can use the server.")
                        })
                        IconAction(MiuixIcons.Symbol.Edit, "Edit ${summary.remarks}", onClick = { editing = server })
                        IconAction(MiuixIcons.Symbol.Delete, "Delete ${summary.remarks}", onClick = { deleting = server })
                    }
                }
            }
        }
    }

    editing?.let { server -> EditServerDialog(server, controller, onDismiss = { editing = null }) }
    deleting?.let { server ->
        ConfirmDialog(
            title = "Delete ${server.summary(null).remarks}?",
            message = if (server.groupId == OwnServersGroupId) {
                "You need its link to add it again."
            } else {
                "It comes back when you update the subscription."
            },
            confirmLabel = "Delete",
            dismissLabel = "Cancel",
            onConfirm = {
                deleting = null
                controller.removeServer(server.id)
            },
            onDismiss = { deleting = null },
        )
    }
}

@Composable
private fun EditServerDialog(server: DesktopServer, controller: DesktopController, onDismiss: () -> Unit) {
    val name = rememberTextFieldState(server.server.remarks)
    val link = rememberTextFieldState(server.server.getUrl())
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = LocalVlessColors.current.sheet,
        title = { Text("Edit server", style = MaterialTheme.typography.titleMedium) },
        text = {
            Column(modifier = Modifier.widthIn(min = 420.dp)) {
                FormField(name, "Name")
                FormField(
                    link,
                    "Link",
                    modifier = Modifier.padding(top = 12.dp),
                    error = error,
                    lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 4, maxHeightInLines = 8),
                )
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = LocalVlessColors.current.muted) } },
        confirmButton = {
            TextButton(
                onClick = {
                    error = controller.saveServer(server.id, name.text.toString(), link.text.toString().filterNot(Char::isWhitespace))
                    if (error == null) onDismiss()
                },
            ) { Text("Save") }
        },
    )
}

internal fun copyText(text: String) = Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)

internal fun pasteText(): String = runCatching {
    Toolkit.getDefaultToolkit().systemClipboard.getData(DataFlavor.stringFlavor) as String
}.getOrDefault("")
