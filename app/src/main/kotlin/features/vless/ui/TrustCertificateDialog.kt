// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

package features.vless.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import features.proxy.server.usecase.TlsCertFingerprintInfo
import java.text.DateFormat
import java.util.Date

@Composable
internal fun TrustCertificateDialog(
    info: TlsCertFingerprintInfo,
    changed: Boolean,
    onTrust: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalVlessColors.current
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.sheet,
        titleContentColor = colors.ink,
        textContentColor = colors.ink,
        title = {
            Text(
                text = if (changed) "The certificate has changed" else "Is this the right certificate?",
                style = MaterialTheme.typography.titleMedium,
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = if (changed) {
                        "It isn't the one you trusted before. Ask the person who runs the server if they replaced it."
                    } else {
                        "Compare this fingerprint with the one from the person who runs the server."
                    } + " If it doesn't match, someone else may be answering for the server.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (changed) colors.danger else colors.ink,
                )
                SelectionContainer {
                    Text(
                        text = info.sha256Hex.chunked(4).chunked(4).joinToString("\n") { it.joinToString(" ") },
                        style = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
                    )
                }
                Text(
                    text = "From ${info.host}:${info.port}\n" +
                        "Made for ${info.subject.commonName()}\n" +
                        "Made by ${info.issuer.commonName()}\n" +
                        "Valid until ${DateFormat.getDateInstance().format(Date(info.notAfterEpochMs))}",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.muted,
                )
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = colors.muted) } },
        confirmButton = { TextButton(onClick = onTrust) { Text("It matches") } },
    )
}

private fun String.commonName(): String =
    split(',').map(String::trim).firstOrNull { it.startsWith("CN=", ignoreCase = true) }?.drop(3)
        ?: ifBlank { "nobody named" }
