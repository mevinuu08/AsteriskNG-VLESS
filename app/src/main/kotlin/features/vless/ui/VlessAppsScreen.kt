// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

package features.vless.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.LocalAppServices
import app.modes.ProxyAppListModeBlacklist
import app.modes.ProxyAppListModeGlobal
import app.modes.ProxyAppListModeWhitelist
import coil3.compose.AsyncImage
import features.proxy.app.model.ProxyAppIconRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import system.ANDROID_APP_ICON_SIZE_DP
import system.ANDROID_PACKAGE_SCOPE_ALL
import system.ANDROID_PACKAGE_SCOPE_USER
import system.InstalledPackageInfo
import system.toAndroidUserId
import top.yukonga.miuix.kmp.icon.symbol.Search

@Composable
fun VlessAppsScreen(
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    val services = LocalAppServices.current
    val context = LocalContext.current
    val controller = services.vlessRootController
    val state by controller.uiState.collectAsState()
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val iconSizePx = with(density) { ANDROID_APP_ICON_SIZE_DP.dp.roundToPx() }

    var showSystemApps by remember { mutableStateOf(false) }
    val searchState = rememberTextFieldState("")
    val searchQuery = searchState.text.toString()
    var packages by remember { mutableStateOf<List<InstalledPackageInfo>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    // Order is fixed when the list loads, so a row doesn't jump away when it is tapped.
    var selectedWhenListed by remember { mutableStateOf(emptySet<String>()) }

    val picksApps = state.appSplitMode != ProxyAppListModeGlobal
    LaunchedEffect(showSystemApps, picksApps) {
        if (!picksApps) return@LaunchedEffect
        isLoading = true
        val scopeName = if (showSystemApps) ANDROID_PACKAGE_SCOPE_ALL else ANDROID_PACKAGE_SCOPE_USER
        val selfPkg = context.packageName
        packages = withContext(Dispatchers.IO) {
            runCatching {
                services.packageCatalog.getCurrentUserPackagesInfo(scopeName)
                    .filterNot { it.packageName == selfPkg }
                    .distinctBy { "${it.uid}:${it.packageName}" }
                    .sortedBy { it.appLabel.ifBlank { it.packageName }.lowercase() }
            }.getOrDefault(emptyList())
        }
        selectedWhenListed = controller.uiState.value.selectedAppKeys.toSet()
        isLoading = false
    }

    val selectedKeySet = remember(state.selectedAppKeys) { state.selectedAppKeys.toSet() }
    val bypassSet = remember(state.normalVpnBypassPackages) { state.normalVpnBypassPackages.toSet() }

    val filteredPackages = remember(packages, searchQuery, selectedWhenListed) {
        val q = searchQuery.trim().lowercase()
        val matched = if (q.isEmpty()) {
            packages
        } else {
            packages.filter { pkg ->
                pkg.appLabel.lowercase().contains(q) || pkg.packageName.lowercase().contains(q)
            }
        }
        matched.sortedWith(
            compareByDescending<InstalledPackageInfo> { pkg ->
                pkg.selectionKey() in selectedWhenListed
            }.thenBy { pkg ->
                pkg.appLabel.ifBlank { pkg.packageName }.lowercase()
            },
        )
    }

    val setMode: (Int) -> Unit = { mode ->
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        controller.setAppSplitPolicy(mode = mode, selectedAppKeys = state.selectedAppKeys)
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            top = contentPadding.calculateTopPadding() + 12.dp,
            bottom = contentPadding.calculateBottomPadding(),
        ),
    ) {
        item(key = "apps-header") {
            Column {
                ScreenTitle(text = "Apps")
                Column(modifier = Modifier.selectableGroup()) {
                    ChoiceRow(
                        title = "All apps use the VPN",
                        selected = state.appSplitMode == ProxyAppListModeGlobal,
                        onClick = { setMode(ProxyAppListModeGlobal) },
                    )
                    ChoiceRow(
                        title = "Only the apps I choose",
                        selected = state.appSplitMode == ProxyAppListModeWhitelist,
                        onClick = { setMode(ProxyAppListModeWhitelist) },
                    )
                    ChoiceRow(
                        title = "All except the apps I choose",
                        selected = state.appSplitMode == ProxyAppListModeBlacklist,
                        onClick = { setMode(ProxyAppListModeBlacklist) },
                    )
                }
                if (picksApps) {
                    GroupDivider()
                    ToggleRow(
                        title = "Show system apps",
                        checked = showSystemApps,
                        onCheckedChange = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            showSystemApps = it
                        },
                    )
                    SearchField(
                        state = searchState,
                        hint = "Search apps",
                        modifier = Modifier.padding(horizontal = ScreenEdge, vertical = 8.dp),
                    )
                }
            }
        }

        when {
            !picksApps -> Unit
            isLoading -> item(key = "apps-loading") { AppsNote("Loading your apps…") }
            filteredPackages.isEmpty() -> item(key = "apps-empty") {
                AppsNote(if (searchQuery.isBlank()) "No apps found." else "Nothing matches \"$searchQuery\".")
            }
            else -> items(
                items = filteredPackages,
                key = { pkg -> "${pkg.uid}:${pkg.packageName}" },
                contentType = { "app_row" },
            ) { pkg ->
                val selectionKey = pkg.selectionKey()
                AppRow(
                    pkg = pkg,
                    iconSizePx = iconSizePx,
                    checked = selectionKey in selectedKeySet,
                    isOtherVpn = state.isRootMode && pkg.packageName in bypassSet,
                    onCheckedChange = { checked ->
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        controller.toggleAppSplitKey(
                            mode = state.appSplitMode,
                            appKey = selectionKey,
                            checked = checked,
                        )
                    },
                )
            }
        }
    }
}

@Composable
private fun AppsNote(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyLarge,
        color = LocalVlessColors.current.muted,
        modifier = Modifier.padding(horizontal = ScreenEdge, vertical = 16.dp),
    )
}

@Composable
private fun AppRow(
    pkg: InstalledPackageInfo,
    iconSizePx: Int,
    checked: Boolean,
    isOtherVpn: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val colors = LocalVlessColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = onCheckedChange)
            .padding(horizontal = ScreenEdge, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        AsyncImage(
            model = ProxyAppIconRequest(packageName = pkg.packageName, sizePx = iconSizePx),
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier.size(40.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = pkg.appLabel.ifBlank { pkg.packageName },
                style = MaterialTheme.typography.bodyLarge,
                color = colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = if (isOtherVpn) "Another VPN, always left alone" else pkg.packageName,
                style = MaterialTheme.typography.bodySmall,
                color = colors.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Checkbox(
            checked = checked,
            onCheckedChange = null,
            colors = CheckboxDefaults.colors(
                checkedColor = colors.accent,
                checkmarkColor = colors.onAccent,
                uncheckedColor = colors.faint,
            ),
        )
    }
}

private fun InstalledPackageInfo.selectionKey(): String {
    return "${uid.toAndroidUserId()}:$packageName"
}
