// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

package features.proxy.server.editor

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.LocalAppServices
import app.LocalAppStateStore
import app.LocalNavigator
import app.R
import app.collectAppState
import app.displayTitle
import app.navigation.ProxyServerEditResult
import features.proxy.server.display.displayName
import features.proxy.server.display.displayNameById
import features.proxy.server.display.displayNameWithGroup
import features.proxy.server.model.Custom
import features.proxy.server.model.ProxyServer
import features.proxy.server.model.ProxyServerValidationIssue
import features.proxy.server.model.V2RayParameters
import features.proxy.server.model.isChainMember
import features.proxy.server.model.usesXdrive
import features.proxy.server.usecase.ProxyServerCopyTextResult
import features.proxy.server.usecase.proxyServerCopyText
import features.proxy.server.usecase.withSavedProxyServer
import features.proxy.server.validation.rememberProxyServerValidationMessageResolver
import features.subscription.DefaultSubscriptionGroupId
import features.vless.ui.ConfirmDialog
import features.vless.ui.IconAction
import features.vless.ui.LocalVlessColors
import features.vless.ui.TextAction
import features.vless.ui.VlessPage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Copy
import ui.clipboard.setPlainText
import ui.layout.EditorListItem
import ui.layout.EditorListPane
import ui.layout.pageReadableWidth
import ui.layout.rememberCodeEditorFocusState

@Composable
fun ProxyServerPage(
    padding: PaddingValues,
    ps: ProxyServer<*>,
    serverId: Int,
    groupId: Int? = null,
    returnGroupId: Int? = null,
    resultKey: String,
) {
    val stateStore = LocalAppStateStore.current
    val appState by stateStore.collectAppState()
    var activeServerId by rememberSaveable(serverId) { mutableIntStateOf(serverId) }
    val navigator = LocalNavigator.current
    val tipNotifier = LocalAppServices.current.tipNotifier
    val clipboard = LocalClipboard.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val validationMessageOf = rememberProxyServerValidationMessageResolver()
    val copiedMessage = stringResource(R.string.common_copied)
    val xdriveNotice = stringResource(R.string.proxy_server_share_xdrive_notice)
    val unsupportedMessage = stringResource(R.string.common_unsupported)
    val invalidConfigMessage = stringResource(R.string.proxy_server_config_invalid)
    val unknownGroupName = stringResource(R.string.common_unknown_group)
    val defaultGroupName = stringResource(R.string.subscription_default_group)
    val allGroupsLabel = stringResource(R.string.proxy_editor_strategy_group_all_groups)
    val defaultProxyServerTemplate = stringResource(R.string.routing_default_proxy_server)
    val saveFailedMessage = stringResource(R.string.editor_switch_save_failed)
    val targetUnavailableMessage = stringResource(R.string.common_unavailable)

    val editingEntry = remember(activeServerId) {
        stateStore.state.value.proxyServers.firstOrNull { it.id == activeServerId }
    }
    val initialProxy = editingEntry?.server ?: ps
    val serverDraft = remember(activeServerId, initialProxy) {
        initialProxy.editableCopy()
    }
    val configJsonState = remember(activeServerId, serverDraft) {
        (serverDraft as? Custom)?.let { JsonCodeEditorState(it.configJson) }
    }
    val editorFocus = key(activeServerId) {
        rememberCodeEditorFocusState(
            editorFocused = configJsonState?.isFocused == true,
            clearEditorFocus = { configJsonState?.clearFocus() },
        )
    }
    var pendingSwitchId by remember(activeServerId) { mutableStateOf<Int?>(null) }
    var pendingValidation by remember(activeServerId) { mutableStateOf<PendingProxyValidation?>(null) }
    var saving by remember(activeServerId) { mutableStateOf(false) }

    fun syncCustomDraft() {
        if (serverDraft is Custom && configJsonState != null) serverDraft.configJson = configJsonState.snapshotText()
    }
    fun switchTo(targetId: Int) {
        if (stateStore.state.value.proxyServers.none { it.id == targetId }) {
            scope.launch { tipNotifier.show(targetUnavailableMessage) }
            return
        }
        editorFocus.exit()
        activeServerId = targetId
    }
    fun saveProxyServer(switchTargetId: Int?) {
        val current = editingEntry
        if (switchTargetId != null && current != null) {
            val draft = serverDraft.editableCopy()
            pendingSwitchId = switchTargetId
            saving = true
            scope.launch {
                var applied = false
                try {
                    stateStore.update { state ->
                        if (state.proxyServers.none { it.id == current.id && it.server == current.server }) {
                            return@update state
                        }
                        applied = true
                        state.withSavedProxyServer(current.id, draft, current.groupId).state
                    }
                    if (applied) {
                        stateStore.awaitPersistence()
                        switchTo(switchTargetId)
                    } else {
                        tipNotifier.show(saveFailedMessage)
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    stateStore.update { state ->
                        if (state.proxyServers.any { it.id == current.id && it.server === draft }) {
                            state.withSavedProxyServer(current.id, current.server, current.groupId).state
                        } else {
                            state
                        }
                    }
                    tipNotifier.show(saveFailedMessage)
                } finally {
                    pendingSwitchId = null
                    saving = false
                }
            }
        } else {
            navigator.setResult(
                resultKey,
                ProxyServerEditResult(
                    serverId = activeServerId,
                    server = serverDraft,
                    groupId = current?.groupId ?: groupId,
                    returnGroupId = returnGroupId,
                ),
            )
        }
    }
    fun validateAndSave(switchTargetId: Int? = null) {
        if (saving) return
        syncCustomDraft()
        val basicIssue = serverDraft.validateBasic().firstOrNull()
        if (basicIssue != null) {
            pendingSwitchId = null
            scope.launch { tipNotifier.show(validationMessageOf(basicIssue)) }
            return
        }
        val additionalIssues = serverDraft.validateAdditional()
        if (additionalIssues.isNotEmpty()) {
            pendingSwitchId = null
            pendingValidation = PendingProxyValidation(additionalIssues, switchTargetId)
        } else {
            saveProxyServer(switchTargetId)
        }
    }
    val groupOptions = remember(appState.subscriptionGroups, allGroupsLabel, defaultGroupName) {
        listOf(ProxyServerEditorGroupOption(null, allGroupsLabel)) +
            appState.subscriptionGroups
                .filter { group -> group.enabled || group.builtIn || group.id == DefaultSubscriptionGroupId }
                .map { group ->
                    ProxyServerEditorGroupOption(
                        id = group.id,
                        label = group.displayName(defaultGroupName).ifBlank { defaultGroupName },
                    )
                }
    }
    val memberOptions = remember(appState.proxyServers, appState.subscriptionGroups, activeServerId, unknownGroupName, defaultGroupName) {
        val groupNames = appState.subscriptionGroups.displayNameById(defaultGroupName)
        appState.proxyServers
            .filter { server ->
                server.id != activeServerId && server.server.isChainMember()
            }
            .map { server ->
                ProxyServerEditorMemberOption(
                    id = server.id,
                    label = server.displayNameWithGroup(
                        defaultProxyServerTemplate = defaultProxyServerTemplate,
                        groupNames = groupNames,
                        unknownGroupName = unknownGroupName,
                    ),
                )
            }
    }
    val transportDrafts = remember(activeServerId) { mutableMapOf<String, V2RayParameters>() }
    val editorOptions = remember(activeServerId, groupOptions, memberOptions) {
        ProxyServerEditorOptions(
            groupOptions = groupOptions,
            memberOptions = memberOptions,
            transportDrafts = transportDrafts,
            xdriveSelected = mutableStateOf(serverDraft.usesXdrive),
        )
    }
    val title = serverDraft.editorTitle()

    VlessPage(
        padding = padding,
        title = title,
        onBack = {
            if (!saving) {
                if (editorFocus.expanded) editorFocus.exit() else navigator.pop()
            }
        },
        actions = {
            IconAction(
                symbol = MiuixIcons.Symbol.Copy,
                description = stringResource(R.string.proxy_editor_copy_link),
                enabled = !saving,
                onClick = {
                    if (saving) return@IconAction
                    syncCustomDraft()
                    scope.launch {
                        val basicIssues = serverDraft.validateBasic()
                        if (basicIssues.isNotEmpty()) {
                            tipNotifier.show(validationMessageOf(basicIssues.first()))
                            return@launch
                        }
                        when (
                            val result = serverDraft.proxyServerCopyText(
                                context = context,
                                appState = appState,
                                serverId = activeServerId,
                                groupId = editingEntry?.groupId ?: groupId,
                            )
                        ) {
                            is ProxyServerCopyTextResult.Success -> {
                                clipboard.setPlainText(result.text)
                                val message = if (serverDraft.usesXdrive) {
                                    "$copiedMessage\n$xdriveNotice"
                                } else {
                                    copiedMessage
                                }
                                tipNotifier.show(message)
                            }

                            ProxyServerCopyTextResult.Unsupported -> {
                                tipNotifier.show(unsupportedMessage)
                            }

                            ProxyServerCopyTextResult.InvalidConfig -> {
                                tipNotifier.show(invalidConfigMessage)
                            }
                        }
                    }
                },
            )
            TextAction(
                label = stringResource(R.string.common_save),
                enabled = !saving,
                onClick = { validateAndSave() },
            )
        },
    ) { contentPadding ->
        val editorGroup = groupId ?: editingEntry?.groupId
        val entries = remember(appState.proxyServers, editorGroup) {
            appState.proxyServers.filter { editorGroup == null || it.groupId == editorGroup }
                .map { EditorListItem(it.id, it.displayTitle()) }
        }
        EditorListPane(
            title = stringResource(R.string.proxy_server_list_title),
            entries = entries,
            selectedId = activeServerId,
            padding = contentPadding,
            show = !editorFocus.expanded,
            animateFocusLayout = configJsonState != null,
            onSelect = select@{ targetId ->
                if (saving || targetId == activeServerId) return@select
                syncCustomDraft()
                if (serverDraft != initialProxy) {
                    editorFocus.exit()
                    pendingSwitchId = targetId
                } else {
                    switchTo(targetId)
                }
            },
            selectionEnabled = !saving,
        ) {
            key(activeServerId) {
                val lazyListState = rememberLazyListState()
                if (serverDraft is Custom) {
                    CustomProxyServerEditor(
                        customEdit = serverDraft,
                        configJsonState = requireNotNull(configJsonState),
                        editorExpanded = editorFocus.expanded,
                        contentPadding = contentPadding,
                    )
                } else {
                    Box(Modifier.pageReadableWidth(maxWidth = 800.dp)) {
                        LazyColumn(
                            state = lazyListState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = contentPadding,
                        ) {
                            proxyServerEditorContent(serverDraft, editorOptions)
                        }
                    }
                }
            }
        }

        if (pendingSwitchId != null) {
            UnsavedChangesDialog(
                saving = saving,
                onSave = if (editingEntry != null) ({ validateAndSave(pendingSwitchId) }) else null,
                onDiscard = {
                    pendingSwitchId?.let { targetId ->
                        pendingSwitchId = null
                        switchTo(targetId)
                    }
                },
                onDismiss = { pendingSwitchId = null },
            )
        }

        pendingValidation?.let { validation ->
            ConfirmDialog(
                title = stringResource(R.string.proxy_editor_full_validation_warning_title),
                message = stringResource(R.string.proxy_editor_full_validation_warning_summary),
                details = validation.issues.map(validationMessageOf).distinct(),
                dismissLabel = stringResource(R.string.proxy_editor_return_edit),
                confirmLabel = stringResource(R.string.proxy_editor_continue_save),
                onDismiss = { pendingValidation = null },
                onConfirm = {
                    pendingValidation = null
                    saveProxyServer(validation.switchTargetId)
                },
            )
        }
    }
}

private data class PendingProxyValidation(
    val issues: List<ProxyServerValidationIssue>,
    val switchTargetId: Int?,
)

@Composable
private fun UnsavedChangesDialog(
    saving: Boolean,
    onSave: (() -> Unit)?,
    onDiscard: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalVlessColors.current
    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        containerColor = colors.sheet,
        title = { Text(stringResource(R.string.editor_switch_unsaved_title), style = MaterialTheme.typography.titleMedium) },
        text = { Text(stringResource(R.string.editor_switch_unsaved_message), style = MaterialTheme.typography.bodyMedium) },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !saving) {
                Text(stringResource(R.string.editor_switch_cancel), color = colors.muted)
            }
            TextButton(onClick = onDiscard, enabled = !saving) {
                Text(stringResource(R.string.editor_switch_discard))
            }
        },
        confirmButton = {
            if (onSave != null) {
                TextButton(onClick = onSave, enabled = !saving) {
                    Text(stringResource(R.string.editor_switch_save))
                }
            }
        },
    )
}
