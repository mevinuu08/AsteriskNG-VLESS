// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

package features.subscription

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.byValue
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.text.input.then
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.core.net.toUri
import app.AppState
import app.R
import app.SubscriptionGroupState
import data.AppSettingsPreferences
import features.proxy.server.display.displayName
import features.proxy.server.display.displayNameById
import features.proxy.server.display.displayNameWithGroup
import features.vless.ui.ActionPadding
import features.vless.ui.ConfirmDialog
import features.vless.ui.ControlShape
import features.vless.ui.FormField
import features.vless.ui.ListRow
import features.vless.ui.LocalVlessColors
import features.vless.ui.OptionsSheet
import features.vless.ui.PickerOption
import features.vless.ui.PickerRow
import features.vless.ui.PlainSwitch
import features.vless.ui.ScreenEdge
import features.vless.ui.TextAction
import features.vless.ui.ToggleRow
import ui.components.AnimatedFoldDialog
import ui.layout.EditorEntryTransition
import ui.layout.InlineEditorPane
import ui.layout.LocalAdaptiveWindow
import ui.text.formatTemplate

@Composable
internal fun SubscriptionGroupEditorDialog(
    show: Boolean,
    editorSession: Int,
    group: SubscriptionGroupState?,
    appState: AppState,
    onDismissRequest: () -> Unit,
    onSave: (SubscriptionGroupState, isNew: Boolean) -> Unit,
    onInvalidUrl: () -> Unit,
    onDirtyChanged: (Boolean) -> Unit,
    inline: Boolean,
    modifier: Modifier = Modifier,
) {
    val isEditing = group != null
    val builtIn = group?.builtIn == true
    val defaultGroupName = stringResource(R.string.subscription_default_group)
    val unnamedGroupName = stringResource(R.string.subscription_unnamed_group)
    val unknownGroupName = stringResource(R.string.common_unknown_group)
    val defaultProxyServerTemplate = stringResource(R.string.routing_default_proxy_server)
    var name by remember(editorSession, group?.id, defaultGroupName, builtIn) {
        mutableStateOf(
            when {
                builtIn -> group.displayName(defaultGroupName)
                else -> group?.name.orEmpty()
            },
        )
    }
    var url by remember(editorSession, group?.id) { mutableStateOf(group?.url ?: "") }
    val hasSubscription = url.isNotBlank()
    var aliasFilter by remember(editorSession, group?.id) { mutableStateOf(group?.aliasFilter.orEmpty()) }
    val validAliasFilter = remember(aliasFilter) { runCatching { aliasFilter.compileSubscriptionAliasFilter() }.isSuccess }
    val savedAliasFilter = if (hasSubscription) aliasFilter.ifBlank { "" } else group?.aliasFilter.orEmpty()
    val context = LocalContext.current.applicationContext
    val defaultRequestHeaders = remember(context) {
        defaultSubscriptionRequestHeaders(AppSettingsPreferences(context).getOrCreateSubscriptionHwid())
    }
    val initialRequestHeaders = remember(editorSession, group?.id, defaultRequestHeaders) {
        formatSubscriptionRequestHeaders(group?.requestHeaders ?: defaultRequestHeaders)
    }
    var requestHeadersInput by remember(editorSession, group?.id) { mutableStateOf(initialRequestHeaders) }
    val requestHeaders = remember(requestHeadersInput) { parseSubscriptionRequestHeaders(requestHeadersInput) }
    var ageSecretKey by remember(editorSession, group?.id) { mutableStateOf(group?.ageSecretKey ?: "") }
    val initialUserAgent = group?.userAgent ?: DefaultSubscriptionUserAgent
    var userAgentSelection by remember(editorSession, group?.id, initialUserAgent) {
        mutableStateOf(subscriptionUserAgentSelectionFor(initialUserAgent))
    }
    var customUserAgent by remember(editorSession, group?.id, initialUserAgent) {
        mutableStateOf(
            initialUserAgent.takeIf {
                subscriptionUserAgentSelectionFor(it) == SubscriptionUserAgentSelection.Custom
            }.orEmpty(),
        )
    }
    var interval by remember(editorSession, group?.id) {
        mutableStateOf(sanitizeSubscriptionIntervalInput(group?.updateInterval.orEmpty()))
    }
    var updateViaProxy by remember(editorSession, group?.id) {
        mutableStateOf(group?.updateViaProxy ?: false)
    }
    var detour by remember(editorSession, group?.id) { mutableStateOf(group?.detour) }
    var landing by remember(editorSession, group?.id) { mutableStateOf(group?.landing) }
    var showCustomUserAgentDialog by remember(editorSession, group?.id) { mutableStateOf(false) }
    var showHttpSubscriptionWarning by remember(editorSession, group?.id) { mutableStateOf(false) }
    val customUserAgentDraftState = rememberTextFieldState(initialText = customUserAgent)
    val customSummary = customUserAgent.trim().ifBlank {
        stringResource(R.string.subscription_user_agent_custom_summary)
    }
    val userAgentItems = SubscriptionUserAgentSelections.map { selection ->
        PickerOption(
            title = stringResource(selection.labelResId()),
            detail = selection.userAgentOrNull() ?: customSummary,
        )
    }
    val selectedUserAgentIndex = SubscriptionUserAgentSelections
        .indexOf(userAgentSelection)
        .coerceAtLeast(0)
    val resolvedUserAgent = userAgentSelection.resolveUserAgent(customUserAgent)
    val dirty = (!builtIn && name != group?.name.orEmpty()) || url != group?.url.orEmpty() ||
        savedAliasFilter != group?.aliasFilter.orEmpty() ||
        requestHeadersInput != initialRequestHeaders ||
        ageSecretKey != group?.ageSecretKey.orEmpty() ||
        resolvedUserAgent != initialUserAgent ||
        interval != sanitizeSubscriptionIntervalInput(group?.updateInterval.orEmpty()) ||
        updateViaProxy != (group?.updateViaProxy ?: false) ||
        detour != group?.detour || landing != group?.landing
    SideEffect { onDirtyChanged(show && dirty) }

    fun saveGroup(allowPlainHttp: Boolean = false) {
        if (!show || (hasSubscription && !validAliasFilter) || !isValidSubscriptionIntervalInput(interval)) return
        val savedUrl = url.trim()
        if (savedUrl.isNotBlank() && requestHeaders == null) return
        if (savedUrl.isNotBlank() && !savedUrl.isValidManualSubscriptionUrl()) {
            onInvalidUrl()
            return
        }
        if (!allowPlainHttp && savedUrl.isPlainHttpSubscriptionUrl()) {
            showHttpSubscriptionWarning = true
            return
        }

        showHttpSubscriptionWarning = false
        val storedRequestHeaders = requestHeaders?.withoutImplicitSubscriptionHeaders(
            group?.requestHeaders, defaultRequestHeaders,
        )
        val savedUserAgent = userAgentSelection.resolveUserAgent(customUserAgent)
        // A blank name on a URL group is auto-assigned on its first sync.
        val savedName = name.trim().ifBlank {
            if (savedUrl.isNotBlank()) "" else unnamedGroupName
        }
        val savedGroup = group?.copy(
            name = if (group.builtIn) group.name else savedName,
            url = savedUrl,
            aliasFilter = savedAliasFilter,
            requestHeaders = storedRequestHeaders,
            ageSecretKey = ageSecretKey.trim(),
            userAgent = savedUserAgent,
            updateInterval = interval.trim().takeIf { savedUrl.isNotBlank() }.orEmpty(),
            updateViaProxy = updateViaProxy && savedUrl.isNotBlank(),
            detour = detour,
            landing = landing,
        ) ?: SubscriptionGroupState(
                id = appState.nextSubscriptionGroupId,
                name = savedName,
                url = savedUrl,
                aliasFilter = savedAliasFilter,
                requestHeaders = storedRequestHeaders,
                ageSecretKey = ageSecretKey.trim(),
                userAgent = savedUserAgent,
                updateInterval = interval.trim().takeIf { savedUrl.isNotBlank() }.orEmpty(),
                updateViaProxy = updateViaProxy && savedUrl.isNotBlank(),
                detour = detour,
                landing = landing,
                enabled = true,
            )
        onSave(savedGroup, group == null)
        onDismissRequest()
    }

    SubscriptionEditorContainer(
        show = show,
        title = if (isEditing) stringResource(R.string.subscription_edit) else stringResource(R.string.subscription_add),
        onDismissRequest = onDismissRequest,
        inline = inline,
        selectedId = group?.id,
        modifier = modifier,
    ) {
        val proxyChoices = remember(
            appState.proxyServers, appState.subscriptionGroups, defaultGroupName, unknownGroupName, defaultProxyServerTemplate,
        ) {
            val groupNames = appState.subscriptionGroups.displayNameById(defaultGroupName)
            appState.subscriptionGroupProxyChoices().associate { server ->
                server.id to server.displayNameWithGroup(defaultProxyServerTemplate, groupNames, unknownGroupName)
            }
        }
        key(editorSession, group?.id, builtIn) {
            Column(modifier = Modifier.fillMaxWidth()) {
                val scrollState = rememberScrollState()
                var viewportHeight by remember { mutableIntStateOf(0) }
                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .fillMaxWidth()
                        .onSizeChanged { viewportHeight = it.height }
                        .clipToBounds()
                        .verticalScroll(scrollState)
                        .padding(bottom = 16.dp),
                ) {
                    val fieldModifier = Modifier
                        .padding(horizontal = ScreenEdge)
                        .padding(bottom = 14.dp)
                    FormField(
                        state = rememberTextFieldState(initialText = name),
                        inputTransformation = InputTransformation {
                            name = asCharSequence().toString()
                        },
                        label = if (name.isBlank() && !builtIn) {
                            stringResource(R.string.subscription_group_name_placeholder)
                        } else {
                            stringResource(R.string.subscription_group_name)
                        },
                        enabled = !builtIn,
                        modifier = fieldModifier.keepSubscriptionFieldVisible(viewportHeight),
                    )
                    FormField(
                        state = rememberTextFieldState(initialText = url),
                        inputTransformation = InputTransformation {
                            url = asCharSequence().toString()
                        },
                        label = stringResource(R.string.subscription_url),
                        modifier = fieldModifier.keepSubscriptionFieldVisible(viewportHeight),
                    )
                    AnimatedVisibility(
                        visible = hasSubscription,
                        enter = fadeIn() + expandVertically(),
                        exit = shrinkVertically() + fadeOut(),
                    ) {
                        Column {
                            FormField(
                                state = rememberTextFieldState(initialText = interval),
                                inputTransformation = InputTransformation
                                    .byValue { _, proposed ->
                                        sanitizeSubscriptionIntervalInput(proposed.toString())
                                    }
                                    .then { interval = asCharSequence().toString() },
                                label = stringResource(R.string.subscription_auto_update_interval),
                                modifier = fieldModifier.keepSubscriptionFieldVisible(viewportHeight),
                            )
                            ToggleRow(
                                title = stringResource(R.string.subscription_update_via_proxy),
                                detail = stringResource(R.string.subscription_update_via_proxy_summary),
                                checked = updateViaProxy,
                                onCheckedChange = { updateViaProxy = it },
                            )
                        }
                    }
                    SubscriptionGroupProxyPicker(
                        title = stringResource(R.string.subscription_group_detour),
                        choices = proxyChoices,
                        selected = detour,
                        onSelect = { detour = it },
                    )
                    SubscriptionGroupProxyPicker(
                        title = stringResource(R.string.subscription_group_landing_proxy),
                        choices = proxyChoices,
                        selected = landing,
                        onSelect = { landing = it },
                    )
                    AnimatedVisibility(
                        visible = hasSubscription,
                        enter = expandVertically(),
                        exit = shrinkVertically() + fadeOut(),
                    ) {
                        Column {
                            PickerRow(
                                title = stringResource(R.string.subscription_user_agent),
                                options = userAgentItems,
                                selectedIndex = selectedUserAgentIndex,
                                onSelect = { index ->
                                    val selection = SubscriptionUserAgentSelections[index]
                                    if (selection == SubscriptionUserAgentSelection.Custom) {
                                        customUserAgentDraftState.setTextAndPlaceCursorAtEnd(
                                            customUserAgent.ifBlank { resolvedUserAgent },
                                        )
                                        showCustomUserAgentDialog = true
                                    } else {
                                        userAgentSelection = selection
                                    }
                                },
                                modifier = Modifier.padding(bottom = 8.dp),
                            )
                            FormField(
                                state = rememberTextFieldState(initialText = aliasFilter),
                                inputTransformation = InputTransformation {
                                    aliasFilter = asCharSequence().toString()
                                },
                                label = stringResource(R.string.subscription_alias_filter),
                                error = stringResource(R.string.common_error_invalid_regex).takeUnless { validAliasFilter },
                                modifier = fieldModifier.keepSubscriptionFieldVisible(viewportHeight),
                            )
                            FormField(
                                state = rememberTextFieldState(initialText = ageSecretKey),
                                inputTransformation = InputTransformation {
                                    ageSecretKey = asCharSequence().toString()
                                },
                                label = stringResource(R.string.subscription_age_secret_key),
                                modifier = fieldModifier.keepSubscriptionFieldVisible(viewportHeight),
                            )
                            FormField(
                                state = rememberTextFieldState(initialText = requestHeadersInput),
                                inputTransformation = InputTransformation {
                                    requestHeadersInput = asCharSequence().toString()
                                },
                                label = stringResource(R.string.subscription_request_headers),
                                error = stringResource(R.string.subscription_request_headers_invalid)
                                    .takeIf { requestHeaders == null },
                                lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 5),
                                modifier = fieldModifier.keepSubscriptionFieldVisible(viewportHeight),
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = ScreenEdge - ActionPadding, end = ScreenEdge)
                        .padding(vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextAction(
                        label = stringResource(R.string.common_cancel),
                        onClick = onDismissRequest,
                        color = LocalVlessColors.current.muted,
                    )
                    Button(
                        onClick = { saveGroup() },
                        enabled = isValidSubscriptionIntervalInput(interval) &&
                            (!hasSubscription || (validAliasFilter && requestHeaders != null)),
                        shape = ControlShape,
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    ) {
                        Text(stringResource(R.string.common_save), style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
        }
    }
    if (showCustomUserAgentDialog && show) {
        CustomUserAgentDialog(
            state = customUserAgentDraftState,
            onDismissRequest = { showCustomUserAgentDialog = false },
            onSave = {
                customUserAgent = customUserAgentDraftState.text.toString().trim()
                    .ifBlank { DefaultSubscriptionUserAgent }
                userAgentSelection = SubscriptionUserAgentSelection.Custom
                showCustomUserAgentDialog = false
            },
        )
    }
    if (showHttpSubscriptionWarning && show) {
        ConfirmDialog(
            title = stringResource(R.string.subscription_http_warning_title),
            message = stringResource(R.string.subscription_http_warning_message),
            dismissLabel = stringResource(R.string.common_cancel),
            confirmLabel = stringResource(R.string.subscription_http_warning_confirm),
            onDismiss = { showHttpSubscriptionWarning = false },
            onConfirm = { saveGroup(allowPlainHttp = true) },
        )
    }
}

@Composable
private fun SubscriptionGroupProxyPicker(
    title: String,
    choices: Map<Int, String>,
    selected: Int?,
    onSelect: (Int?) -> Unit,
) {
    val unavailable = selected != null && selected !in choices
    val ids = listOf(null) + choices.keys + listOfNotNull(selected.takeIf { unavailable })
    val notSpecified = stringResource(R.string.subscription_group_proxy_not_specified)
    val unavailableLabel = stringResource(R.string.common_unavailable)
    PickerRow(
        title = title,
        options = ids.map { id ->
            PickerOption(title = if (id == null) notSpecified else choices[id] ?: unavailableLabel)
        },
        selectedIndex = ids.indexOf(selected),
        onSelect = { index -> onSelect(ids[index]) },
    )
}

@Composable
private fun SubscriptionEditorContainer(
    show: Boolean,
    title: String,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    inline: Boolean = false,
    selectedId: Int? = null,
    content: @Composable () -> Unit,
) {
    if (inline) {
        InlineEditorPane(show = show, modifier = modifier) {
            EditorEntryTransition(selectedId = selectedId, animateChanges = show) {
                SubscriptionEditorCard(title, Modifier.fillMaxWidth(), content)
            }
        }
        return
    }

    val window = LocalAdaptiveWindow.current
    if (window.hasSeparatingFold) {
        AnimatedFoldDialog(
            show = show,
            alignment = Alignment.Center,
            onDismissRequest = onDismissRequest,
        ) {
            SubscriptionEditorCard(
                title = title,
                modifier = Modifier.imePadding().padding(horizontal = 16.dp, vertical = 12.dp)
                    .widthIn(max = 460.dp).fillMaxWidth(),
                content = content,
            )
        }
    } else if (show) {
        OptionsSheet(title = title, onDismiss = onDismissRequest) { content() }
    }
}

@Composable
private fun Modifier.keepSubscriptionFieldVisible(viewportHeight: Int): Modifier {
    val requester = remember { BringIntoViewRequester() }
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(focused, viewportHeight) {
        if (focused && viewportHeight > 0) {
            withFrameNanos { }
            requester.bringIntoView()
        }
    }
    return bringIntoViewRequester(requester).onFocusChanged { focused = it.hasFocus }
}

@Composable
private fun SubscriptionEditorCard(
    title: String,
    modifier: Modifier,
    content: @Composable () -> Unit,
) {
    val colors = LocalVlessColors.current
    Surface(modifier = modifier, shape = ControlShape, color = colors.panel, contentColor = colors.ink) {
        Column(modifier = Modifier.padding(top = 16.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(start = ScreenEdge, end = ScreenEdge, bottom = 12.dp),
            )
            content()
        }
    }
}

@Composable
private fun CustomUserAgentDialog(
    state: TextFieldState,
    onDismissRequest: () -> Unit,
    onSave: () -> Unit,
) {
    val colors = LocalVlessColors.current
    AlertDialog(
        onDismissRequest = onDismissRequest,
        containerColor = colors.sheet,
        text = { FormField(state = state, label = stringResource(R.string.subscription_custom_user_agent)) },
        dismissButton = {
            TextButton(onClick = onDismissRequest) { Text(stringResource(R.string.common_cancel), color = colors.muted) }
        },
        confirmButton = { TextButton(onClick = onSave) { Text(stringResource(R.string.common_save)) } },
    )
}

private fun SubscriptionUserAgentSelection.labelResId(): Int = when (this) {
    SubscriptionUserAgentSelection.V2rayNg -> R.string.subscription_user_agent_v2rayng
    SubscriptionUserAgentSelection.ClashMeta -> R.string.subscription_user_agent_clash_meta
    SubscriptionUserAgentSelection.Custom -> R.string.subscription_user_agent_custom
}

/** Tapping the row shows its actions. With the editor alongside, they always show and a tap opens the group. */
@Composable
internal fun SubscriptionGroupRow(
    group: SubscriptionGroupState,
    isDragging: Boolean,
    onToggle: (Boolean) -> Unit,
    onUpdate: (() -> Unit)?,
    onShare: (() -> Unit)?,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    dragModifier: Modifier = Modifier,
    editing: Boolean = false,
    editEnabled: Boolean = true,
    deleteEnabled: Boolean = true,
    quickSelection: Boolean = false,
) {
    val colors = LocalVlessColors.current
    val name = group.displayName(stringResource(R.string.subscription_default_group))
    var expanded by rememberSaveable { mutableStateOf(false) }
    val background = when {
        isDragging -> colors.panel
        editing -> colors.accentWash
        else -> colors.background
    }

    Column(
        modifier = modifier
            .zIndex(if (isDragging) 1f else 0f)
            .background(background)
            .then(dragModifier),
    ) {
        ListRow(
            title = name,
            detail = group.listDetail(name),
            onClick = {
                if (!quickSelection) {
                    expanded = !expanded
                } else if (editEnabled) {
                    onEdit()
                }
            },
            modifier = if (quickSelection) {
                Modifier.semantics { selected = editing }
            } else {
                Modifier.semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" }
            },
            trailing = if (group.builtIn) {
                null
            } else {
                {
                    PlainSwitch(
                        checked = group.enabled,
                        onCheckedChange = onToggle,
                        modifier = Modifier
                            .padding(end = ActionPadding)
                            .semantics { contentDescription = name },
                    )
                }
            },
        )
        if (expanded || quickSelection) {
            FlowRow(
                modifier = Modifier.padding(horizontal = ScreenEdge - ActionPadding),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (onUpdate != null) TextAction(label = stringResource(R.string.common_update), onClick = onUpdate)
                TextAction(label = stringResource(R.string.common_edit), onClick = onEdit, enabled = editEnabled)
                if (onShare != null) TextAction(label = stringResource(R.string.common_share), onClick = onShare)
                if (!group.builtIn) {
                    TextAction(
                        label = stringResource(R.string.common_delete),
                        onClick = onDelete,
                        enabled = deleteEnabled,
                        color = colors.danger,
                    )
                }
            }
        }
    }
}

/** The site only: the rest of a subscription link is usually a private token. */
@Composable
private fun SubscriptionGroupState.listDetail(name: String): String {
    if (url.isBlank()) return stringResource(R.string.subscription_manual_group)
    // A group without a name of its own is already titled with its site.
    val site = (url.toUri().host ?: url).takeIf { it != name }
    val interval = updateInterval.takeIf(String::isNotBlank)?.let {
        stringResource(R.string.subscription_update_interval).formatTemplate("interval" to it)
    }
    return listOfNotNull(site, interval).joinToString("\n")
}

@Composable
internal fun SubscriptionGroupShareSheet(
    actions: List<SubscriptionGroupShareAction>,
    onDismiss: () -> Unit,
    onAction: (SubscriptionGroupShareAction) -> Unit,
) {
    OptionsSheet(title = stringResource(R.string.common_share), onDismiss = onDismiss) {
        actions.forEach { action ->
            ListRow(
                title = when (action) {
                    SubscriptionGroupShareAction.SubscriptionQrCode -> stringResource(R.string.subscription_share_qr_code)
                    SubscriptionGroupShareAction.SubscriptionUrl -> stringResource(R.string.subscription_share_url)
                    SubscriptionGroupShareAction.ServerUrls -> stringResource(R.string.proxy_server_list_copy_all_urls)
                    SubscriptionGroupShareAction.ServerUrlsFile -> stringResource(R.string.subscription_share_export_file)
                },
                onClick = { onAction(action) },
            )
        }
    }
}
