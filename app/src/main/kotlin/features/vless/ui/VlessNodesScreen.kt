// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

package features.vless.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.LocalAppServices
import app.LocalAppStateStore
import app.LocalNavigator
import app.LocalUpdateAppState
import app.collectAppState
import app.navigation.Route
import engine.proxy.ProxyServiceResult
import engine.proxy.latency.ProxyServerLatencyTestMode
import engine.proxy.latency.ProxyServerLatencyTestResult
import features.proxy.server.list.ProxyServerEditResultHandler
import features.proxy.server.list.proxyServerListMessages
import features.proxy.server.usecase.CertificateCheck
import features.proxy.server.usecase.TlsCertFingerprintFetcher
import features.proxy.server.usecase.TlsCertFingerprintInfo
import features.proxy.server.usecase.compareWithSaved
import features.vless.VlessNodeSummary
import features.vless.parseAndValidateVlessUri
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Delete
import top.yukonga.miuix.kmp.icon.symbol.Edit
import top.yukonga.miuix.kmp.icon.symbol.Paste
import top.yukonga.miuix.kmp.icon.symbol.Scan
import top.yukonga.miuix.kmp.icon.symbol.Search
import top.yukonga.miuix.kmp.symbol.VariableSymbol
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import ui.clipboard.getPlainText

private const val VlessEditResultKey = "vless-node-edit-result"

// Fewer servers than this fit on one screen, so a search box would only be in the way.
private const val SearchThreshold = 6

@Composable
fun VlessNodesScreen(
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    val colors = LocalVlessColors.current
    val services = LocalAppServices.current
    val navigator = LocalNavigator.current
    val clipboard = LocalClipboard.current
    val appState by LocalAppStateStore.current.collectAppState()
    val updateAppState = LocalUpdateAppState.current
    val controller = services.vlessRootController
    val state by controller.uiState.collectAsState()
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val messages = proxyServerListMessages()

    ProxyServerEditResultHandler(
        navigator = navigator,
        resultKey = VlessEditResultKey,
        messages = messages,
        updateAppState = updateAppState,
        tipNotifier = services.tipNotifier,
        onSelectedGroupIdChange = {},
    )

    val searchState = rememberTextFieldState("")
    val searchQuery = searchState.text.toString()
    var showImportSheet by remember { mutableStateOf(false) }
    var importUriDraft by remember { mutableStateOf("") }
    var isTestingAll by remember { mutableStateOf(false) }
    var pendingDeleteNode by remember { mutableStateOf<VlessNodeSummary?>(null) }
    var isDeletingNode by remember { mutableStateOf(false) }
    var isFetchingCertPin by remember { mutableStateOf(false) }
    var fetchedCertStatus by remember { mutableStateOf<String?>(null) }
    var certToConfirm by remember { mutableStateOf<TlsCertFingerprintInfo?>(null) }
    val latencyResults = remember { mutableStateMapOf<Int, ProxyServerLatencyTestResult>() }

    val filteredServers = remember(state.servers, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) {
            state.servers
        } else {
            state.servers.filter { node ->
                node.remarks.lowercase().contains(q) ||
                    node.host.lowercase().contains(q) ||
                    node.security.lowercase().contains(q) ||
                    node.transport.lowercase().contains(q) ||
                    node.flow.lowercase().contains(q)
            }
        }
    }

    val pasteLink: () -> Unit = {
        scope.launch {
            try {
                val clip = clipboard.getPlainText()?.trim().orEmpty()
                if (clip.startsWith("vless://", ignoreCase = true) &&
                    parseAndValidateVlessUri(clip).isSuccess
                ) {
                    controller.importVlessUri(clip, selectAfterImport = true)
                        .onSuccess { imported ->
                            services.tipNotifier.show("Added ${imported.remarks}")
                        }
                        .onFailure {
                            importUriDraft = clip
                            showImportSheet = true
                        }
                } else {
                    importUriDraft = clip
                    showImportSheet = true
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (t: Throwable) {
                services.tipNotifier.show(t.message ?: "Couldn't read the clipboard")
            }
        }
    }
    val scanQrCode: () -> Unit = {
        scope.launch {
            try {
                val scanned = services.qrScanner()?.trim().orEmpty()
                if (scanned.isEmpty()) return@launch
                controller.importVlessUri(scanned, selectAfterImport = true)
                    .onSuccess { imported ->
                        services.tipNotifier.show("Added ${imported.remarks}")
                    }
                    .onFailure { error ->
                        importUriDraft = scanned
                        showImportSheet = true
                        services.tipNotifier.show(error.message ?: "That QR code isn't a vless:// link")
                    }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (t: Throwable) {
                services.tipNotifier.show(t.message ?: "Couldn't scan")
            }
        }
    }
    val testAll: () -> Unit = {
        scope.launch {
            isTestingAll = true
            try {
                for (node in filteredServers) {
                    val res = controller.testLatency(
                        serverId = node.id,
                        mode = ProxyServerLatencyTestMode.RealConnection,
                    )
                    latencyResults[node.id] = res
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (t: Throwable) {
                services.tipNotifier.show(t.message ?: "Couldn't test the servers")
            } finally {
                isTestingAll = false
            }
        }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            top = contentPadding.calculateTopPadding() + 12.dp,
            bottom = contentPadding.calculateBottomPadding(),
        ),
    ) {
        item(key = "servers-header") {
            Column {
                ScreenTitle(text = "Servers") {
                    if (state.servers.size > 1) {
                        TextAction(
                            label = if (isTestingAll) "Testing…" else "Test all",
                            onClick = testAll,
                            enabled = !isTestingAll && filteredServers.isNotEmpty(),
                        )
                    }
                }
                if (state.servers.size > SearchThreshold || searchQuery.isNotEmpty()) {
                    SearchField(
                        state = searchState,
                        hint = "Search by name or address",
                        modifier = Modifier.padding(horizontal = ScreenEdge, vertical = 8.dp),
                    )
                }
            }
        }

        if (state.servers.isEmpty()) {
            item(key = "servers-empty") {
                Text(
                    text = "Your provider gives you a link that starts with vless://, or a QR code. Add either one below.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.muted,
                    modifier = Modifier.padding(start = ScreenEdge, end = ScreenEdge, top = 8.dp, bottom = 16.dp),
                )
            }
        } else if (filteredServers.isEmpty()) {
            item(key = "servers-no-match") {
                Text(
                    text = "Nothing matches \"$searchQuery\".",
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.muted,
                    modifier = Modifier.padding(horizontal = ScreenEdge, vertical = 16.dp),
                )
            }
        } else {
            items(
                items = filteredServers,
                key = { node -> node.id },
                contentType = { "vless_node" },
            ) { node ->
                ServerRow(
                    node = node,
                    isSelected = node.id == state.selectedServer?.id,
                    latencyResult = latencyResults[node.id],
                    onSelect = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        scope.launch {
                            try {
                                val result = controller.selectServer(
                                    serverId = node.id,
                                    requestVpnPermission = services.requestVpnPermission,
                                )
                                if (result is ProxyServiceResult.Failed) {
                                    services.tipNotifier.show(result.error.message ?: "Couldn't switch server")
                                }
                            } catch (e: kotlinx.coroutines.CancellationException) {
                                throw e
                            } catch (t: Throwable) {
                                services.tipNotifier.show(t.message ?: "Couldn't switch server")
                            }
                        }
                    },
                    onEdit = {
                        val record = appState.proxyServers.firstOrNull { it.id == node.id }
                        if (record != null) {
                            navigator.navigateForResult(
                                route = Route.ProxyServerEditor(
                                    ps = record.server,
                                    serverId = record.id,
                                    groupId = record.groupId,
                                    returnGroupId = record.groupId,
                                    resultKey = VlessEditResultKey,
                                ),
                                requestKey = VlessEditResultKey,
                            )
                        }
                    },
                    onDelete = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        pendingDeleteNode = node
                    },
                )
            }
        }

        item(key = "servers-add") {
            Column {
                if (state.servers.isNotEmpty()) GroupDivider()
                AddServerRow(MiuixIcons.Symbol.Paste, "Paste a link", pasteLink)
                AddServerRow(MiuixIcons.Symbol.Scan, "Scan a QR code", scanQrCode)
                AddServerRow(MiuixIcons.Symbol.Edit, "Type a link") {
                    importUriDraft = ""
                    showImportSheet = true
                }
            }
        }
    }

    if (showImportSheet) {
        val parsedPreview = remember(importUriDraft) {
            if (importUriDraft.isBlank()) null else parseAndValidateVlessUri(importUriDraft)
        }
        val parsedNode = parsedPreview?.getOrNull()

        VlessSheet(onDismiss = { showImportSheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "Add a server",
                        style = MaterialTheme.typography.titleLarge,
                        color = colors.ink,
                        modifier = Modifier.weight(1f),
                    )
                    TextAction(
                        label = "Paste",
                        onClick = {
                            scope.launch {
                                try {
                                    clipboard.getPlainText()?.trim()?.let { importUriDraft = it }
                                } catch (e: kotlinx.coroutines.CancellationException) {
                                    throw e
                                } catch (_: Throwable) {
                                }
                            }
                        },
                    )
                }

                OutlinedTextField(
                    value = importUriDraft,
                    onValueChange = { importUriDraft = it },
                    placeholder = {
                        Text(
                            text = "vless://…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.muted,
                        )
                    },
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.ink, fontFamily = FontFamily.Monospace),
                    minLines = 3,
                    maxLines = 5,
                    shape = ControlShape,
                    modifier = Modifier.fillMaxWidth(),
                )

                if (parsedNode != null) {
                    Text(
                        text = listOf(
                            transportLabel(parsedNode.parms.type),
                            securityLabel(parsedNode.parms.security),
                            parsedNode.flow,
                        ).filter(String::isNotBlank).joinToString(", "),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.muted,
                    )
                    if (parsedNode.parms.security.equals("tls", ignoreCase = true)) {
                        val target = remember(importUriDraft) {
                            TlsCertFingerprintFetcher.extractTargetFromVlessUri(importUriDraft)
                        }
                        TextAction(
                            label = when {
                                isFetchingCertPin -> "Reading the certificate…"
                                parsedNode.parms.pcs.isNullOrBlank() -> "Check this server's certificate"
                                else -> "Certificate trusted. Read it again"
                            },
                            enabled = !isFetchingCertPin && target != null,
                            onClick = {
                                val (host, port, sni) = target ?: return@TextAction
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                scope.launch {
                                    isFetchingCertPin = true
                                    fetchedCertStatus = "Asking $host:$port…"
                                    try {
                                        val result = TlsCertFingerprintFetcher.fetch(host, port, sni)
                                        result.onSuccess { info ->
                                            if (TlsCertFingerprintFetcher.extractTargetFromVlessUri(importUriDraft) != target) {
                                                fetchedCertStatus = "The link changed. Check it again."
                                                return@onSuccess
                                            }
                                            fetchedCertStatus = null
                                            when (info.compareWithSaved(parsedNode.parms.pcs)) {
                                                CertificateCheck.SameAsSaved ->
                                                    fetchedCertStatus = "It's the certificate you trust."
                                                CertificateCheck.AlreadyValid ->
                                                    fetchedCertStatus = "This certificate is already valid. You don't need to trust it yourself."
                                                CertificateCheck.New, CertificateCheck.Changed ->
                                                    certToConfirm = info
                                            }
                                        }.onFailure { err ->
                                            fetchedCertStatus = "Couldn't read it: ${err.message?.take(60) ?: err.javaClass.simpleName}"
                                        }
                                    } catch (e: kotlinx.coroutines.CancellationException) {
                                        throw e
                                    } catch (t: Throwable) {
                                        fetchedCertStatus = "Couldn't read it: ${t.message?.take(60) ?: t.javaClass.simpleName}"
                                    } finally {
                                        isFetchingCertPin = false
                                    }
                                }
                            },
                            modifier = Modifier.offset(x = (-8).dp),
                        )
                        fetchedCertStatus?.let { statusText ->
                            Text(
                                text = statusText,
                                style = MaterialTheme.typography.bodySmall,
                                color = when {
                                    statusText.startsWith("Trusted") -> colors.accent
                                    statusText.startsWith("Couldn't") -> colors.danger
                                    else -> colors.muted
                                },
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    val hadLegacyInsecure = importUriDraft.contains("allowInsecure", ignoreCase = true) ||
                        importUriDraft.contains("insecure=", ignoreCase = true)
                    if (hadLegacyInsecure) {
                        val inferredVcn = parsedNode.parms.vcn.orEmpty()
                        Text(
                            text = if (inferredVcn.isNotBlank()) {
                                "This link turned certificate checks off. Asterisk will check for the name $inferredVcn instead."
                            } else {
                                "This link turned certificate checks off, which Xray no longer allows. If the server made its own certificate, check it above."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.warning,
                        )
                    }
                } else if (importUriDraft.isNotBlank()) {
                    Text(
                        text = "That isn't a complete vless:// link.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.danger,
                    )
                }

                Button(
                    onClick = {
                        controller.importVlessUri(importUriDraft, selectAfterImport = true)
                            .onSuccess { imported ->
                                showImportSheet = false
                                importUriDraft = ""
                                scope.launch {
                                    services.tipNotifier.show("Added ${imported.remarks}")
                                }
                            }
                            .onFailure { error ->
                                scope.launch {
                                    services.tipNotifier.show(error.message ?: "Couldn't add that link")
                                }
                            }
                    },
                    enabled = parsedNode != null,
                    shape = ControlShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp),
                ) {
                    Text("Add server", style = MaterialTheme.typography.titleMedium)
                }

                Spacer(modifier = Modifier.height(14.dp))
            }
        }
    }

    certToConfirm?.let { info ->
        val savedPins = parseAndValidateVlessUri(importUriDraft).getOrNull()?.parms?.pcs
        TrustCertificateDialog(
            info = info,
            changed = info.compareWithSaved(savedPins) == CertificateCheck.Changed,
            onTrust = {
                importUriDraft = TlsCertFingerprintFetcher.applyPinToVlessUri(importUriDraft, info.sha256Hex)
                fetchedCertStatus = "Trusted. Add the server to keep it."
                certToConfirm = null
            },
            onDismiss = {
                fetchedCertStatus = "Not trusted. Nothing was changed."
                certToConfirm = null
            },
        )
    }

    pendingDeleteNode?.let { targetNode ->
        val isActiveRunning = state.isRunning && targetNode.id == state.selectedServer?.id
        AlertDialog(
            onDismissRequest = { if (!isDeletingNode) pendingDeleteNode = null },
            containerColor = colors.sheet,
            titleContentColor = colors.ink,
            textContentColor = colors.muted,
            title = {
                Text(
                    text = "Delete ${targetNode.remarks}?",
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.ink,
                )
            },
            text = {
                Text(
                    text = if (isActiveRunning) {
                        "You're connected through this server. Deleting it disconnects you."
                    } else {
                        "You'll need the link again to add it back."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.muted,
                )
            },
            dismissButton = {
                TextButton(
                    onClick = { pendingDeleteNode = null },
                    enabled = !isDeletingNode,
                ) {
                    Text("Cancel", color = colors.muted)
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !isDeletingNode,
                    onClick = {
                        scope.launch {
                            isDeletingNode = true
                            try {
                                val res = controller.deleteServer(targetNode.id)
                                res.onSuccess { wasRunning ->
                                    latencyResults.remove(targetNode.id)
                                    pendingDeleteNode = null
                                    services.tipNotifier.show(
                                        if (wasRunning) "Disconnected and deleted ${targetNode.remarks}"
                                        else "Deleted ${targetNode.remarks}",
                                    )
                                }.onFailure { err ->
                                    services.tipNotifier.show(err.message ?: "Couldn't delete it")
                                }
                            } catch (e: kotlinx.coroutines.CancellationException) {
                                throw e
                            } catch (t: Throwable) {
                                services.tipNotifier.show(t.message ?: "Couldn't delete it")
                            } finally {
                                isDeletingNode = false
                            }
                        }
                    },
                ) {
                    Text(
                        text = if (isDeletingNode) "Deleting…" else "Delete",
                        color = colors.danger,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            },
        )
    }
}

@Composable
private fun AddServerRow(
    symbol: VariableSymbol,
    label: String,
    onClick: () -> Unit,
) {
    val colors = LocalVlessColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 52.dp)
            .padding(horizontal = ScreenEdge),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Icon(
            painter = rememberSymbolPainter(symbol),
            contentDescription = null,
            tint = colors.accent,
            modifier = Modifier.size(20.dp),
        )
        Text(text = label, style = MaterialTheme.typography.bodyLarge, color = colors.accent)
    }
}

@Composable
private fun ServerRow(
    node: VlessNodeSummary,
    isSelected: Boolean,
    latencyResult: ProxyServerLatencyTestResult?,
    onSelect: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = LocalVlessColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = isSelected, role = Role.RadioButton, onClick = onSelect)
            .padding(start = ScreenEdge, end = ScreenEdge - 10.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(
            selected = isSelected,
            onClick = null,
            colors = RadioButtonDefaults.colors(selectedColor = colors.accent, unselectedColor = colors.faint),
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = 16.dp, end = 8.dp),
        ) {
            Text(
                text = node.remarks,
                style = MaterialTheme.typography.bodyLarge,
                color = colors.ink,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${node.host}:${node.port}",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = node.connectionSummary(),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.muted,
            )
        }
        when (latencyResult) {
            is ProxyServerLatencyTestResult.Success -> Text(
                text = "${latencyResult.elapsedMillis} ms",
                style = MaterialTheme.typography.bodyLarge,
                color = colors.ink,
            )
            is ProxyServerLatencyTestResult.Failed,
            is ProxyServerLatencyTestResult.Unsupported -> Text(
                text = "No reply",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.danger,
            )
            null -> Unit
        }
        IconAction(symbol = MiuixIcons.Symbol.Edit, description = "Edit ${node.remarks}", onClick = onEdit)
        IconAction(symbol = MiuixIcons.Symbol.Delete, description = "Delete ${node.remarks}", onClick = onDelete)
    }
}
