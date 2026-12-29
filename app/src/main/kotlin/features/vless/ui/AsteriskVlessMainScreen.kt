// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

package features.vless.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.MainPagerState
import app.rememberMainPagerState
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.GlobalVpn
import top.yukonga.miuix.kmp.icon.symbol.GridView
import top.yukonga.miuix.kmp.icon.symbol.Power
import top.yukonga.miuix.kmp.icon.symbol.Settings
import top.yukonga.miuix.kmp.symbol.VariableSymbol
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter

private data class VlessTab(
    val title: String,
    val symbol: VariableSymbol,
)

private val VlessTabs = listOf(
    VlessTab(title = "Connect", symbol = MiuixIcons.Symbol.Power),
    VlessTab(title = "Servers", symbol = MiuixIcons.Symbol.GlobalVpn),
    VlessTab(title = "Apps", symbol = MiuixIcons.Symbol.GridView),
    VlessTab(title = "Settings", symbol = MiuixIcons.Symbol.Settings),
)

@Composable
fun AsteriskVlessMainScreen(
    outerPadding: PaddingValues = PaddingValues(),
    mainPagerState: MainPagerState = rememberMainPagerState(
        rememberPagerState(initialPage = 0, pageCount = { VlessTabs.size }),
    ),
    modifier: Modifier = Modifier,
) {
    AsteriskVlessTheme {
        val colors = LocalVlessColors.current
        val batterySaverEnabled = rememberBatterySaverEnabled()
        val focusManager = LocalFocusManager.current
        val haptics = LocalHapticFeedback.current
        val connectionResults = remember { VlessConnectionResults() }

        val topInsets = WindowInsets.statusBars.union(WindowInsets.displayCutout).asPaddingValues()
        val bottomInsets = WindowInsets.navigationBars.union(WindowInsets.displayCutout).asPaddingValues()
        val pagePadding = PaddingValues(
            top = maxOf(topInsets.calculateTopPadding(), outerPadding.calculateTopPadding()),
            bottom = 24.dp,
        )

        val selectTab: (Int) -> Unit = { targetIndex ->
            if (targetIndex != mainPagerState.selectedPage) {
                focusManager.clearFocus()
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                mainPagerState.animateToPage(targetIndex)
            }
        }

        Column(
            modifier = modifier
                .fillMaxSize()
                .background(colors.background),
        ) {
            HorizontalPager(
                state = mainPagerState.pagerState,
                beyondViewportPageCount = 0,
                userScrollEnabled = false,
                modifier = Modifier.weight(1f),
            ) { pageIndex ->
                Box {
                    when (pageIndex) {
                        0 -> VlessHomeScreen(
                            results = connectionResults,
                            batterySaverEnabled = batterySaverEnabled,
                            contentPadding = pagePadding,
                            onNavigateToServers = { selectTab(1) },
                            onNavigateToApps = { selectTab(2) },
                            onNavigateToSettings = { selectTab(3) },
                        )
                        1 -> VlessNodesScreen(contentPadding = pagePadding)
                        2 -> VlessAppsScreen(contentPadding = pagePadding)
                        3 -> VlessSettingsScreen(contentPadding = pagePadding)
                    }
                    // The Connect page draws its own, in the colour of its header.
                    if (pageIndex != 0) {
                        StatusBarCover(height = pagePadding.calculateTopPadding(), color = colors.background)
                    }
                }
            }

            VlessTabBar(
                selectedIndex = mainPagerState.selectedPage,
                onSelectTab = selectTab,
                modifier = Modifier.padding(
                    bottom = maxOf(bottomInsets.calculateBottomPadding(), outerPadding.calculateBottomPadding()),
                ),
            )
        }
    }
}

@Composable
private fun VlessTabBar(
    selectedIndex: Int,
    onSelectTab: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalVlessColors.current
    Column(modifier = modifier) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(colors.line),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup(),
        ) {
            VlessTabs.forEachIndexed { index, tab ->
                val selected = index == selectedIndex
                val tint = if (selected) colors.accent else colors.muted
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .selectable(selected = selected, role = Role.Tab, onClick = { onSelectTab(index) })
                        .heightIn(min = 60.dp)
                        .padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
                ) {
                    Icon(
                        painter = rememberSymbolPainter(tab.symbol),
                        contentDescription = null,
                        tint = tint,
                        modifier = Modifier.size(22.dp),
                    )
                    Text(
                        text = tab.title,
                        style = MaterialTheme.typography.labelMedium,
                        color = tint,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}
