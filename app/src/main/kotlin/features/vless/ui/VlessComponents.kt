// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

package features.vless.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Search
import top.yukonga.miuix.kmp.icon.symbol.SearchBoxClear
import top.yukonga.miuix.kmp.symbol.VariableSymbol
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter

/** Text starts here on every screen. Rows run edge to edge so the whole width can be tapped. */
internal val ScreenEdge = 20.dp
internal val ActionPadding = 8.dp
internal val ControlShape = RoundedCornerShape(12.dp)

@Composable
internal fun ScreenTitle(
    text: String,
    modifier: Modifier = Modifier,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .padding(start = ScreenEdge, end = ScreenEdge - ActionPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.titleLarge,
            color = LocalVlessColors.current.ink,
            modifier = Modifier
                .weight(1f)
                .semantics { heading() },
        )
        trailing()
    }
}

@Composable
internal fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        color = LocalVlessColors.current.accent,
        modifier = modifier
            .padding(start = ScreenEdge, end = ScreenEdge, top = 24.dp, bottom = 4.dp)
            .semantics { heading() },
    )
}

@Composable
internal fun GroupDivider(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .padding(vertical = 8.dp)
            .fillMaxWidth()
            .height(1.dp)
            .background(LocalVlessColors.current.line),
    )
}

@Composable
private fun RowScope.RowText(title: String, detail: String?, enabled: Boolean = true, detailColor: Color? = null) {
    val colors = LocalVlessColors.current
    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge,
            color = if (enabled) colors.ink else colors.faint,
        )
        if (!detail.isNullOrBlank()) {
            Text(
                text = detail,
                style = MaterialTheme.typography.bodyMedium,
                color = detailColor ?: colors.muted,
            )
        }
    }
}

private fun Modifier.rowLayout(): Modifier = this
    .fillMaxWidth()
    .heightIn(min = 56.dp)
    .padding(horizontal = ScreenEdge, vertical = 10.dp)

@Composable
internal fun ListRow(
    title: String,
    modifier: Modifier = Modifier,
    detail: String? = null,
    detailColor: Color? = null,
    value: String? = null,
    valueColor: Color? = null,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val colors = LocalVlessColors.current
    Row(
        modifier = modifier
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .rowLayout(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RowText(title = title, detail = detail, detailColor = detailColor)
        if (value != null) {
            Text(
                text = value,
                style = MaterialTheme.typography.bodyLarge,
                color = valueColor ?: colors.muted,
                textAlign = TextAlign.End,
                modifier = Modifier.widthIn(max = 180.dp),
            )
        }
        if (trailing != null) {
            // Cancels the padding inside the last action, so its label lines up with plain values.
            Row(
                modifier = Modifier.offset(x = ActionPadding),
                verticalAlignment = Alignment.CenterVertically,
                content = trailing,
            )
        }
    }
}

@Composable
internal fun ToggleRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    detail: String? = null,
    detailColor: Color? = null,
) {
    Row(
        modifier = modifier
            .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange)
            .rowLayout(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        RowText(title = title, detail = detail, detailColor = detailColor)
        PlainSwitch(checked = checked, onCheckedChange = null)
    }
}

@Composable
internal fun ChoiceRow(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    detail: String? = null,
) {
    val colors = LocalVlessColors.current
    Row(
        modifier = modifier
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .rowLayout(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        RadioButton(
            selected = selected,
            onClick = null,
            colors = RadioButtonDefaults.colors(selectedColor = colors.accent, unselectedColor = colors.faint),
        )
        RowText(title = title, detail = detail)
    }
}

/** Pass a null [onCheckedChange] when the surrounding row already handles the tap. */
@Composable
internal fun PlainSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val colors = LocalVlessColors.current
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        modifier = modifier,
        colors = SwitchDefaults.colors(
            checkedThumbColor = colors.onAccent,
            checkedTrackColor = colors.accent,
            uncheckedThumbColor = colors.faint,
            uncheckedTrackColor = Color.Transparent,
            uncheckedBorderColor = colors.faint,
        ),
    )
}

@Composable
internal fun TextAction(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    color: Color = LocalVlessColors.current.accent,
) {
    Box(
        modifier = modifier
            .clip(ControlShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = ActionPadding),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = if (enabled) color else LocalVlessColors.current.faint,
        )
    }
}

@Composable
internal fun IconAction(
    symbol: VariableSymbol,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = LocalVlessColors.current
    Box(
        modifier = modifier
            .size(width = 40.dp, height = 48.dp)
            .clip(ControlShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = rememberSymbolPainter(symbol),
            contentDescription = description,
            tint = if (enabled) colors.muted else colors.faint,
            modifier = Modifier.size(20.dp),
        )
    }
}

/** One option in a small set where the choices are short enough to sit side by side. */
@Composable
internal fun OptionChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalVlessColors.current
    Box(
        modifier = modifier
            .clip(ControlShape)
            .background(if (selected) colors.accent else colors.control)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .heightIn(min = 44.dp)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = if (selected) colors.onAccent else colors.ink,
        )
    }
}

@Composable
internal fun SearchField(
    state: TextFieldState,
    hint: String,
    modifier: Modifier = Modifier,
) {
    val colors = LocalVlessColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(ControlShape)
            .background(colors.panel)
            .heightIn(min = 48.dp)
            .padding(start = 14.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            painter = rememberSymbolPainter(MiuixIcons.Symbol.Search),
            contentDescription = null,
            tint = colors.muted,
            modifier = Modifier.size(18.dp),
        )
        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (state.text.isEmpty()) {
                Text(
                    text = hint,
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                state = state,
                lineLimits = TextFieldLineLimits.SingleLine,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.ink),
                cursorBrush = SolidColor(colors.accent),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (state.text.isNotEmpty()) {
            IconAction(
                symbol = MiuixIcons.Symbol.SearchBoxClear,
                description = "Clear search",
                onClick = { state.clearText() },
            )
        }
    }
}

/** Keeps scrolled content from showing through behind the clock and system icons. */
@Composable
internal fun StatusBarCover(height: Dp, color: Color) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(height)
            .background(color),
    )
}
