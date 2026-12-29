// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

package features.subscription

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import app.AppServices
import app.AppState
import app.LocalAppServices
import app.LocalAppStateStore
import app.LocalNavigator
import app.LocalUpdateAppState
import app.R
import app.SubscriptionGroupState
import app.collectAppState
import data.AndroidAppStateStore
import features.proxy.server.display.displayName
import features.proxy.server.list.ProxyServerQrCodeDialog
import features.proxy.server.list.copyProxyServerShareUrls
import features.proxy.server.list.emptyMessage
import features.proxy.server.list.proxyServerShareUrls
import features.proxy.server.usecase.withUpdatedSubscriptionServers
import features.subscription.usecase.subscriptionUpdateMessage
import features.subscription.usecase.toSubscriptionFetchOptions
import features.subscription.usecase.updateSubscriptions
import features.vless.ui.ConfirmDialog
import features.vless.ui.ScreenEdge
import features.vless.ui.TextAction
import features.vless.ui.VlessPage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import sh.calvin.reorderable.ReorderableItem
import top.yukonga.miuix.kmp.anim.folmeSpring
import ui.clipboard.setPlainText
import ui.components.longPressReorderDragHandle
import ui.components.rememberAsteriskReorderableLazyListState
import ui.components.rememberReorderPreview
import ui.components.reorderByIds
import ui.layout.InlineEditorLayout
import ui.layout.LocalAdaptiveWindow

@Composable
fun SubscriptionGroupListPage(
    padding: PaddingValues,
) {
    val navigator = LocalNavigator.current
    val stateStore = LocalAppStateStore.current
    val services = LocalAppServices.current
    val appState by stateStore.collectAppState()
    val updateAppState = LocalUpdateAppState.current
    val scope = rememberCoroutineScope()
    val groups = appState.subscriptionGroups
    val subscriptionUpdateResultTemplate = stringResource(R.string.proxy_server_list_subscription_update_result)
    val subscriptionUpdateResultWithFailedTemplate =
        stringResource(R.string.proxy_server_list_subscription_update_result_with_failed)
    val duplicateNameTemplate = stringResource(R.string.subscription_group_name_duplicate)
    val invalidSubscriptionUrlMessage = stringResource(R.string.subscription_invalid_url)
    val proxyChangesPendingMessage = stringResource(R.string.subscription_group_proxy_changes_pending)
    var editingGroupId by remember { mutableStateOf<Int?>(null) }
    var closingGroup by remember { mutableStateOf<SubscriptionGroupState?>(null) }
    var showGroupEditor by remember { mutableStateOf(false) }
    var editorSession by remember { mutableIntStateOf(0) }
    var groupEditorDirty by remember { mutableStateOf(false) }
    val useInlineEditor = LocalAdaptiveWindow.current.showTwoColumns && LocalDensity.current.fontScale <= 1.3f
    val showInlineEditor = showGroupEditor && useInlineEditor
    var pendingGroupSwitchId by remember { mutableStateOf<Int?>(null) }
    var pendingGroupDeletion by remember { mutableStateOf<SubscriptionGroupState?>(null) }
    val editingGroup = editingGroupId?.let { id -> groups.firstOrNull { it.id == id } }
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val defaultGroupName = stringResource(R.string.subscription_default_group)
    val copiedMessage = stringResource(R.string.common_copied)
    val unsupportedMessage = stringResource(R.string.common_unsupported)
    val configInvalidMessage = stringResource(R.string.proxy_server_config_invalid)
    val shareSummaryTemplate = stringResource(R.string.proxy_server_share_summary)
    val xdriveNotice = stringResource(R.string.proxy_server_share_xdrive_notice)
    val shareExportedMessage = stringResource(R.string.subscription_share_exported)
    val shareExportFailedMessage = stringResource(R.string.subscription_share_export_failed)
    // The subscription QR code is shown from the page, not the card, so it survives the menu
    // closing and the card recomposing while the dialog is open.
    var shareQrCodeState by remember { mutableStateOf<SubscriptionGroupShareQrState?>(null) }
    var sharingGroup by remember { mutableStateOf<SubscriptionGroupState?>(null) }
    val serverCountsByGroup = remember(appState.proxyServers) {
        appState.proxyServers.groupingBy { server -> server.groupId }.eachCount()
    }

    /** Writes the group's server URLs to a document chosen by the user. */
    fun exportGroupServerUrls(group: SubscriptionGroupState) {
        val appContext = context.applicationContext
        val servers = stateStore.state.value.proxyServers.inSubscriptionGroup(group.id)
        scope.launch {
            val urls = proxyServerShareUrls(servers)
            if (urls.text.isBlank()) {
                services.tipNotifier.show(
                    urls.message(
                        status = urls.emptyMessage(unsupportedMessage, configInvalidMessage),
                        template = shareSummaryTemplate,
                        xdriveNotice = xdriveNotice,
                    ),
                )
                return@launch
            }
            try {
                val fileName = subscriptionGroupShareFileName(group.displayName(defaultGroupName))
                val uri = services.logFileCreator(fileName) ?: return@launch
                appContext.writeSubscriptionGroupShareDocument(uri, urls.text)
                services.tipNotifier.show(urls.message(shareExportedMessage, shareSummaryTemplate, xdriveNotice))
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                services.tipNotifier.showError(error, shareExportFailedMessage)
            }
        }
    }

    fun shareGroup(group: SubscriptionGroupState, action: SubscriptionGroupShareAction) {
        when (action) {
            SubscriptionGroupShareAction.SubscriptionQrCode -> {
                shareQrCodeState = SubscriptionGroupShareQrState(
                    title = group.displayName(defaultGroupName),
                    url = group.url,
                )
            }

            SubscriptionGroupShareAction.SubscriptionUrl -> scope.launch {
                clipboard.setPlainText(group.url)
                services.tipNotifier.show(copiedMessage)
            }

            SubscriptionGroupShareAction.ServerUrls -> {
                val servers = stateStore.state.value.proxyServers.inSubscriptionGroup(group.id)
                scope.launch {
                    copyProxyServerShareUrls(
                        servers = servers,
                        clipboard = clipboard,
                        tipNotifier = services.tipNotifier,
                        copiedMessage = copiedMessage,
                        summaryTemplate = shareSummaryTemplate,
                        xdriveNotice = xdriveNotice,
                        unsupportedMessage = unsupportedMessage,
                        configInvalidMessage = configInvalidMessage,
                    )
                }
            }

            SubscriptionGroupShareAction.ServerUrlsFile -> exportGroupServerUrls(group)
        }
    }

    fun openGroupEditor(groupId: Int?) {
        editingGroupId = groupId
        closingGroup = null
        groupEditorDirty = false
        editorSession += 1
        showGroupEditor = true
    }

    fun requestGroupSwitch(groupId: Int) {
        if (!showGroupEditor) {
            openGroupEditor(groupId)
        } else if (useInlineEditor && groupId != editingGroupId) {
            if (groupEditorDirty) {
                pendingGroupSwitchId = groupId
            } else {
                openGroupEditor(groupId)
            }
        }
    }

    fun closeGroupEditor() {
        if (!showGroupEditor) return
        closingGroup = editingGroup
        showGroupEditor = false
    }

    BackHandler(enabled = showInlineEditor, onBack = ::closeGroupEditor)

    fun saveGroup(group: SubscriptionGroupState, isNew: Boolean) {
        val previous = appState.subscriptionGroups.firstOrNull { it.id == group.id }
        val proxyChanged = previous?.detour != group.detour || previous?.landing != group.landing
        updateAppState { state ->
            if (isNew) {
                val savedGroup = group.copy(id = state.nextSubscriptionGroupId)
                state.copy(
                    subscriptionGroups = state.subscriptionGroups + savedGroup,
                    nextSubscriptionGroupId = state.nextSubscriptionGroupId + 1,
                )
            } else {
                state.copy(
                    subscriptionGroups = state.subscriptionGroups.map {
                        if (it.id == group.id) group else it
                    },
                )
            }
        }
        if (proxyChanged && appState.proxyRunning) {
            scope.launch { services.tipNotifier.show(proxyChangesPendingMessage) }
        }
    }

    fun deleteGroup(group: SubscriptionGroupState) {
        if (group.builtIn) return
        updateAppState { state ->
            val nextServers = state.proxyServers.filterNot { it.groupId == group.id }
            state.copy(
                subscriptionGroups = state.subscriptionGroups.filterNot { it.id == group.id },
                proxyServers = nextServers,
                selectedProxyServerId = if (nextServers.any { it.id == state.selectedProxyServerId }) {
                    state.selectedProxyServerId
                } else {
                    nextServers.firstOrNull()?.id ?: 0
                },
            )
        }
    }

    fun requestGroupDeletion(group: SubscriptionGroupState) {
        if (appState.enableDeletionConfirmation) {
            pendingGroupDeletion = group
        } else {
            deleteGroup(group)
        }
    }

    VlessPage(
        padding = padding,
        title = stringResource(R.string.subscription_group_list_title),
        onBack = { if (showInlineEditor) closeGroupEditor() else navigator.pop() },
        actions = {
            TextAction(
                label = stringResource(R.string.common_add),
                onClick = {
                    if (!showInlineEditor || !groupEditorDirty) {
                        openGroupEditor(null)
                    }
                },
            )
        },
    ) { listPadding ->
        val lazyListState = rememberLazyListState()
        val preview = rememberReorderPreview(groups, SubscriptionGroupState::id) { ids ->
            updateAppState { state ->
                state.copy(
                    subscriptionGroups = state.subscriptionGroups.reorderByIds(ids, SubscriptionGroupState::id),
                )
            }
            true
        }
        val reorderableLazyListState = rememberAsteriskReorderableLazyListState(
            lazyListState = lazyListState,
            itemCount = groups.size,
            scrollThresholdPadding = listPadding,
            onMove = preview.onMove,
        )

        InlineEditorLayout(
            expanded = showInlineEditor,
            editorWeight = 1.12f,
            list = {
                LazyColumn(
                    state = lazyListState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = listPadding,
                ) {
                    items(
                        items = preview.items,
                        key = { it.id },
                    ) { group ->
                        ReorderableItem(reorderableLazyListState.reorderableState, key = group.id) { isDragging ->
                            SubscriptionGroupRow(
                                group = group,
                                isDragging = isDragging,
                                dragModifier = Modifier.longPressReorderDragHandle(
                                    scope = this,
                                    enabled = groups.size > 1,
                                    state = reorderableLazyListState,
                                    onDragStarted = preview.onDragStarted,
                                    onDragStopped = preview.onDragStopped,
                                ),
                                onToggle = { enabled ->
                                    updateAppState { state ->
                                        state.copy(
                                            subscriptionGroups = state.subscriptionGroups.map {
                                                if (it.id == group.id) it.copy(enabled = enabled) else it
                                            },
                                        )
                                    }
                                },
                                onUpdate = if (group.url.isNotBlank()) {
                                    {
                                        updateSubscriptionGroup(
                                            group = group,
                                            stateStore = stateStore,
                                            services = services,
                                            updateAppState = updateAppState,
                                            successTemplate = subscriptionUpdateResultTemplate,
                                            failedTemplate = subscriptionUpdateResultWithFailedTemplate,
                                            duplicateNameTemplate = duplicateNameTemplate,
                                        )
                                    }
                                } else {
                                    null
                                },
                                onShare = if (
                                    subscriptionGroupShareActions(group, serverCountsByGroup[group.id] ?: 0).isNotEmpty()
                                ) {
                                    { sharingGroup = group }
                                } else {
                                    null
                                },
                                onEdit = { requestGroupSwitch(group.id) },
                                editing = showInlineEditor && group.id == editingGroupId,
                                editEnabled = !showGroupEditor || (useInlineEditor && group.id != editingGroupId),
                                quickSelection = useInlineEditor,
                                deleteEnabled = !showInlineEditor || group.id != editingGroupId,
                                onDelete = { requestGroupDeletion(group) },
                                modifier = Modifier.animateItem(
                                    fadeInSpec = null,
                                    fadeOutSpec = null,
                                    placementSpec = folmeSpring(damping = 0.9f, response = 0.38f),
                                ),
                            )
                        }
                    }
                }
            },
            editor = { modifier ->
                SubscriptionGroupEditorDialog(
                    show = showGroupEditor,
                    editorSession = editorSession,
                    group = if (showGroupEditor) editingGroup else closingGroup,
                    appState = appState,
                    onDismissRequest = ::closeGroupEditor,
                    onDirtyChanged = { groupEditorDirty = it },
                    inline = useInlineEditor,
                    modifier = modifier.padding(
                        end = ScreenEdge,
                        bottom = listPadding.calculateBottomPadding(),
                    ),
                    onSave = ::saveGroup,
                    onInvalidUrl = {
                        scope.launch { services.tipNotifier.show(invalidSubscriptionUrlMessage) }
                    },
                )
            },
        )
        sharingGroup?.let { group ->
            SubscriptionGroupShareSheet(
                actions = subscriptionGroupShareActions(group, serverCountsByGroup[group.id] ?: 0),
                onDismiss = { sharingGroup = null },
                onAction = { action ->
                    sharingGroup = null
                    shareGroup(group, action)
                },
            )
        }
        shareQrCodeState?.let { state ->
            ProxyServerQrCodeDialog(
                title = state.title,
                text = state.url,
                onDismissRequest = { shareQrCodeState = null },
            )
        }
        pendingGroupSwitchId?.let { targetId ->
            ConfirmDialog(
                title = stringResource(R.string.editor_switch_unsaved_title),
                message = stringResource(R.string.editor_switch_unsaved_message),
                dismissLabel = stringResource(R.string.editor_switch_cancel),
                confirmLabel = stringResource(R.string.editor_switch_discard),
                onDismiss = { pendingGroupSwitchId = null },
                onConfirm = {
                    pendingGroupSwitchId = null
                    if (stateStore.state.value.subscriptionGroups.any { it.id == targetId }) {
                    openGroupEditor(targetId)
                    }
                },
            )
        }
        pendingGroupDeletion?.let { group ->
            ConfirmDialog(
                title = stringResource(R.string.subscription_delete_group),
                message = stringResource(R.string.deletion_confirmation_summary),
                dismissLabel = stringResource(R.string.common_cancel),
                confirmLabel = stringResource(R.string.common_delete),
                onDismiss = { pendingGroupDeletion = null },
                onConfirm = {
                    pendingGroupDeletion = null
                    deleteGroup(group)
                },
            )
        }
    }
}

/** What the group-level QR dialog encodes: a subscription URL and the group it belongs to. */
private data class SubscriptionGroupShareQrState(
    val title: String,
    val url: String,
)

private fun updateSubscriptionGroup(
    group: SubscriptionGroupState,
    stateStore: AndroidAppStateStore,
    services: AppServices,
    updateAppState: ((AppState) -> AppState) -> Unit,
    successTemplate: String,
    failedTemplate: String,
    duplicateNameTemplate: String,
) {
    if (group.url.isBlank()) return
    services.appScope.launch {
        val result = updateSubscriptions(
            groups = listOf(group),
            subscriptionFetcher = services.subscriptionFetcher,
            fetchOptions = { updateGroup -> stateStore.state.value.toSubscriptionFetchOptions(updateGroup) },
        )
        if (result.updates.isNotEmpty()) {
            updateAppState { state ->
                state.withUpdatedSubscriptionServers(
                    updates = result.updates,
                    updatedAtMillis = result.updatedAtMillis,
                    duplicateNameTemplate = duplicateNameTemplate,
                )
            }
        }
        services.tipNotifier.show(
            subscriptionUpdateMessage(
                result = result,
                successTemplate = successTemplate,
                failedTemplate = failedTemplate,
            ),
        )
    }
}
