// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

package desktop

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import features.vless.ui.ConfirmDialog
import features.vless.ui.FormField
import features.vless.ui.ListRow
import features.vless.ui.LocalVlessColors
import features.vless.ui.ScreenEdge
import features.vless.ui.ScreenTitle
import features.vless.ui.TextAction
import java.text.DateFormat
import java.util.Date

@Composable
internal fun SubscriptionsScreen(controller: DesktopController) {
    val colors = LocalVlessColors.current
    val state by controller.state.collectAsState()
    var adding by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<DesktopSubscription?>(null) }

    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        ScreenTitle("Subscriptions", modifier = Modifier.padding(top = 20.dp, bottom = 4.dp)) {
            TextAction("Add", onClick = { adding = true })
        }
        if (state.subscriptions.isEmpty()) {
            Text(
                text = "A subscription is a web address from your provider that lists all of its servers.",
                style = MaterialTheme.typography.bodyLarge,
                color = colors.muted,
                modifier = Modifier.padding(horizontal = ScreenEdge, vertical = 8.dp),
            )
        }
        state.subscriptions.forEach { subscription ->
            val count = state.servers.count { it.groupId == subscription.id }
            val updated = subscription.updatedAtMillis.takeIf { it > 0 }
                ?.let { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(it)) }
            ListRow(
                title = subscription.name,
                detail = if (updated == null) "Not updated yet" else "${servers(count)}, updated $updated",
            ) {
                TextAction("Update", onClick = { controller.updateSubscription(subscription.id) })
                TextAction("Delete", onClick = { deleting = subscription }, color = colors.danger)
            }
        }
    }

    if (adding) AddSubscriptionDialog(controller, onDismiss = { adding = false })
    deleting?.let { subscription ->
        ConfirmDialog(
            title = "Delete ${subscription.name}?",
            message = "This also deletes its ${servers(state.servers.count { it.groupId == subscription.id })}.",
            confirmLabel = "Delete",
            dismissLabel = "Cancel",
            onConfirm = {
                deleting = null
                controller.removeSubscription(subscription.id)
            },
            onDismiss = { deleting = null },
        )
    }
}

@Composable
private fun AddSubscriptionDialog(controller: DesktopController, onDismiss: () -> Unit) {
    val colors = LocalVlessColors.current
    val name = rememberTextFieldState()
    val url = rememberTextFieldState()
    var error by remember { mutableStateOf<String?>(null) }
    val unencrypted = url.text.trim().startsWith("http://", ignoreCase = true)
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.sheet,
        title = { Text("Add a subscription", style = MaterialTheme.typography.titleMedium) },
        text = {
            Column(modifier = Modifier.widthIn(min = 420.dp)) {
                FormField(url, "Web address", error = error)
                FormField(name, "Name (optional)", modifier = Modifier.padding(top = 12.dp))
                if (unencrypted) {
                    Text(
                        text = "This address isn't encrypted. Others on your network could read or change the servers in it.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.danger,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = colors.muted) } },
        confirmButton = {
            TextButton(
                onClick = {
                    if (parseWebAddress(url.text.toString()) == null) {
                        error = "Enter an address that starts with https://"
                    } else {
                        controller.addSubscription(name.text.toString(), url.text.toString())
                        onDismiss()
                    }
                },
            ) { Text(if (unencrypted) "Add anyway" else "Add") }
        },
    )
}
