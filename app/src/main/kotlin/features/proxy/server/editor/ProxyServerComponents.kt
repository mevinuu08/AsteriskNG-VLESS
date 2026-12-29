// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

package features.proxy.server.editor

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import app.R
import features.proxy.server.display.strategyGroupLabels
import features.proxy.server.model.ChainProxy
import features.proxy.server.model.StrategyGroup
import features.proxy.server.model.XrayTlsFingerprints
import features.vless.ui.ActionPadding
import features.vless.ui.FormField
import features.vless.ui.IconAction
import features.vless.ui.PickerOption
import features.vless.ui.PickerRow
import features.vless.ui.ScreenEdge
import features.vless.ui.SectionTitle
import features.vless.ui.TextAction
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Delete
import ui.text.formatTemplate

internal data class ProxyServerEditorGroupOption(
    val id: Int?,
    val label: String,
)

internal data class ProxyServerEditorMemberOption(
    val id: Int,
    val label: String,
)

internal fun LazyListScope.strategyGroupProxyServer(
    strategyGroupEdit: StrategyGroup,
    groupOptions: List<ProxyServerEditorGroupOption>,
) {
    item(key = "properties") {
        val strategyLabels = strategyGroupLabels()
        val strategyValues = strategyLabels.keys.toList()
        val effectiveGroupOptions = groupOptions.ifEmpty {
            listOf(ProxyServerEditorGroupOption(null, stringResource(R.string.proxy_editor_strategy_group_all_groups)))
        }
        val strategyIndex = remember {
            mutableIntStateOf(strategyValues.indexOf(strategyGroupEdit.strategy).coerceAtLeast(0))
        }
        val groupIndex = remember {
            mutableIntStateOf(
                effectiveGroupOptions
                    .indexOfFirst { option -> option.id == strategyGroupEdit.subscriptionGroupId }
                    .coerceAtLeast(0),
            )
        }

        ProxyEditorTextField(stringResource(R.string.proxy_editor_remarks), strategyGroupEdit.remarks) { strategyGroupEdit.remarks = it }
        PickerRow(
            title = stringResource(R.string.proxy_editor_strategy_group_type),
            options = strategyLabels.values.map { PickerOption(it) },
            selectedIndex = strategyIndex.intValue,
            onSelect = { index ->
                strategyIndex.intValue = index
                strategyGroupEdit.strategy = strategyValues[index]
            },
        )
        PickerRow(
            title = stringResource(R.string.proxy_editor_strategy_group_source_group),
            options = effectiveGroupOptions.map { option -> PickerOption(option.label) },
            selectedIndex = groupIndex.intValue,
            onSelect = { index ->
                groupIndex.intValue = index
                strategyGroupEdit.subscriptionGroupId = effectiveGroupOptions[index].id
            },
        )
        ProxyEditorTextField(stringResource(R.string.proxy_editor_strategy_group_filter), strategyGroupEdit.filter) { strategyGroupEdit.filter = it }
    }
}
internal fun LazyListScope.chainProxyServer(
    chainProxyEdit: ChainProxy,
    memberOptions: List<ProxyServerEditorMemberOption>,
) {
    item(key = "properties") {
        var members by remember(chainProxyEdit) {
            mutableStateOf(chainProxyEdit.proxyServerIds.ifEmpty { listOf(0, 0) })
        }
        val unselectedMember = ProxyServerEditorMemberOption(
            id = 0,
            label = stringResource(R.string.proxy_editor_chain_member_unselected),
        )
        val effectiveMemberOptions = listOf(unselectedMember) + memberOptions

        fun updateMembers(nextMembers: List<Int>) {
            members = nextMembers
            chainProxyEdit.proxyServerIds = nextMembers.filter { id -> id != unselectedMember.id }
        }

        ProxyEditorTextField(stringResource(R.string.proxy_editor_remarks), chainProxyEdit.remarks) { chainProxyEdit.remarks = it }
        SectionTitle(text = stringResource(R.string.proxy_editor_chain_members))
        members.forEachIndexed { index, memberId ->
            val selectedIndex = effectiveMemberOptions
                .indexOfFirst { option -> option.id == memberId }
                .coerceAtLeast(0)
            Row(verticalAlignment = Alignment.CenterVertically) {
                PickerRow(
                    title = stringResource(R.string.proxy_editor_chain_member)
                        .formatTemplate("index" to index + 1),
                    options = effectiveMemberOptions.map { option -> PickerOption(option.label) },
                    selectedIndex = selectedIndex,
                    modifier = Modifier.weight(1f),
                    onSelect = { optionIndex ->
                        updateMembers(members.toMutableList().also { it[index] = effectiveMemberOptions[optionIndex].id })
                    },
                )
                IconAction(
                    symbol = MiuixIcons.Symbol.Delete,
                    description = stringResource(R.string.common_delete),
                    enabled = members.size > 1,
                    onClick = {
                        updateMembers(members.filterIndexed { memberIndex, _ -> memberIndex != index })
                    },
                    modifier = Modifier.padding(end = ScreenEdge - ActionPadding),
                )
            }
        }
        TextAction(
            label = stringResource(R.string.proxy_editor_chain_add_member),
            onClick = {
                updateMembers(members + unselectedMember.id)
            },
            modifier = Modifier.padding(horizontal = ScreenEdge - ActionPadding),
        )
    }
}

// Draft values are plain properties. Return the observable selection for dependent fields.
@Composable
internal fun proxyEditorSelectField(
    title: String,
    options: List<String>,
    value: String,
    defaultLabel: String = "",
    onValueChange: (String) -> Unit,
): String {
    var selected by remember(value) { mutableStateOf(value) }
    val values = if (selected in options) options else listOf(selected) + options
    val emptyLabel = defaultLabel.ifEmpty { stringResource(R.string.subscription_group_proxy_not_specified) }
    PickerRow(
        title = title,
        options = values.map { PickerOption(it.ifEmpty { emptyLabel }) },
        selectedIndex = values.indexOf(selected),
        onSelect = { index ->
            val next = values[index]
            if (next != selected) {
                selected = next
                onValueChange(next)
            }
        },
    )
    return selected
}

private val FingerprintOptions = listOf("") + XrayTlsFingerprints

@Composable
internal fun ProxyEditorFingerprintField(
    value: String?,
    onValueChange: (String) -> Unit,
) {
    proxyEditorSelectField(
        title = stringResource(R.string.proxy_editor_tls_fingerprint),
        options = FingerprintOptions,
        value = value.orEmpty().lowercase(),
        onValueChange = onValueChange,
    )
}

@Composable
internal fun ProxyEditorHeadersField(headers: String?, onValueChange: (String) -> Unit) {
    ProxyEditorTextField(
        label = stringResource(R.string.proxy_editor_http_headers),
        initialText = headers.orEmpty(),
        multiLine = true,
        onValueChange = onValueChange,
    )
}

/** A single editor field: reports each edit, optionally digits-only or multi-line, and closes the keyboard on Done. */
@Composable
internal fun ProxyEditorTextField(
    label: String,
    initialText: String,
    digitsOnly: Boolean = false,
    multiLine: Boolean = false,
    onValueChange: (String) -> Unit,
) {
    val focusManager = LocalFocusManager.current
    val state = rememberTextFieldState(initialText = initialText)
    FormField(
        state = state,
        label = label,
        lineLimits = if (multiLine) {
            TextFieldLineLimits.MultiLine(maxHeightInLines = 20)
        } else {
            TextFieldLineLimits.SingleLine
        },
        modifier = Modifier.padding(horizontal = ScreenEdge).padding(top = 4.dp, bottom = 10.dp),
        inputTransformation = {
            if (digitsOnly && asCharSequence().any { !it.isDigit() }) {
                revertAllChanges()
            } else {
                onValueChange(asCharSequence().toString())
            }
        },
        onKeyboardAction = { focusManager.clearFocus() },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
    )
}
