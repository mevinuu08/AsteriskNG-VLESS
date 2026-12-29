// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

package features.logs

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.R
import features.vless.ui.LocalVlessColors
import features.vless.ui.ScreenEdge
import ui.layout.LocalAdaptiveWindow

@Composable
internal fun LogEmptyMessage(modifier: Modifier = Modifier) {
    Text(
        text = stringResource(R.string.logs_empty),
        style = MaterialTheme.typography.bodyLarge,
        color = LocalVlessColors.current.muted,
        modifier = modifier.padding(horizontal = ScreenEdge, vertical = 12.dp),
    )
}

@Composable
internal fun LogEntryRow(
    entry: CoreLogEntry,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    showMetadata: Boolean = false,
) {
    val colors = LocalVlessColors.current
    val rowModifier = modifier
        .fillMaxWidth()
        .clickable(onClick = onClick)
        .heightIn(min = 48.dp)
        .wrapContentHeight()
        .padding(horizontal = ScreenEdge, vertical = 6.dp)
    val aligned = showMetadata && LocalAdaptiveWindow.current.showTwoColumns &&
        LocalDensity.current.fontScale <= 1.3f
    val style = MaterialTheme.typography.bodySmall
    val color = when (entry.level) {
        "error" -> colors.danger
        "warning" -> colors.warning
        else -> colors.ink
    }
    if (aligned) {
        Row(modifier = rowModifier, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(entry.time, modifier = Modifier.width(140.dp), style = style, color = colors.muted)
            Text(entry.level, modifier = Modifier.width(80.dp), style = style, color = color)
            Text(entry.message, modifier = Modifier.weight(1f), style = style, color = color)
        }
    } else {
        Text(entry.displayText(showMetadata), modifier = rowModifier, style = style, color = color)
    }
}
