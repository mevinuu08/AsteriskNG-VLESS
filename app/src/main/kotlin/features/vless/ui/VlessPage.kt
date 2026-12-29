// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

package features.vless.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Back

/** A page opened from another screen. The header stays put, so its actions are always in reach. */
@Composable
internal fun VlessPage(
    padding: PaddingValues,
    title: String,
    onBack: () -> Unit,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable BoxScope.(PaddingValues) -> Unit,
) {
    AsteriskVlessTheme {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(LocalVlessColors.current.background)
                .padding(top = padding.calculateTopPadding())
                .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)),
        ) {
            PageHeader(title = title, onBack = onBack, modifier = Modifier.padding(vertical = 8.dp), actions = actions)
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                content(PaddingValues(bottom = padding.calculateBottomPadding() + 24.dp))
            }
        }
    }
}

@Composable
internal fun PageHeader(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .padding(start = 10.dp, end = ScreenEdge - ActionPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconAction(symbol = MiuixIcons.Symbol.Back, description = "Back", onClick = onBack)
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            color = LocalVlessColors.current.ink,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .padding(start = 8.dp)
                .semantics { heading() },
        )
        actions()
    }
}
