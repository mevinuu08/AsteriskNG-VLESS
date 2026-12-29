// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

package features.logs

import android.content.Context
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.LocalAppServices
import app.LocalNavigator
import app.R
import features.vless.ui.ActionPadding
import features.vless.ui.LocalVlessColors
import features.vless.ui.ScreenEdge
import features.vless.ui.TextAction
import features.vless.ui.VlessPage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ui.clipboard.setPlainText
import ui.layout.PageScrollBar
import ui.layout.pageReadableWidth
import ui.text.formatTemplate

@Composable
fun CoreLogsPage(
    padding: PaddingValues,
) {
    val services = LocalAppServices.current
    val context = LocalContext.current
    LogViewerPage(
        padding = padding,
        title = stringResource(R.string.core_logs_title),
        repository = services.coreLogRepository,
        onClear = { context.clearCoreLogFile(XrayLogFile.Error) },
    )
}

@Composable
fun AccessLogsPage(
    padding: PaddingValues,
) {
    val services = LocalAppServices.current
    val context = LocalContext.current
    LogViewerPage(
        padding = padding,
        title = stringResource(R.string.settings_access_logs),
        repository = services.accessLogRepository,
        onClear = { context.clearCoreLogFile(XrayLogFile.Access) },
    )
}

@Composable
fun LogcatLogsPage(
    padding: PaddingValues,
) {
    val services = LocalAppServices.current
    LogViewerPage(
        padding = padding,
        title = stringResource(R.string.logcat_logs_title),
        repository = services.logcatRepository,
        showLogMetadata = true,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LogViewerPage(
    padding: PaddingValues,
    title: String,
    repository: CoreLogRepository,
    showLogMetadata: Boolean = false,
    onClear: suspend () -> Unit = {},
) {
    val navigator = LocalNavigator.current
    val clipboard = LocalClipboard.current
    val context = LocalContext.current
    val services = LocalAppServices.current
    val tipNotifier = services.tipNotifier
    val logFileCreator = services.logFileCreator
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    var logEntries by remember(repository) { mutableStateOf(repository.entries.value) }
    var paused by remember { mutableStateOf(false) }
    val displayedLogEntries = remember(logEntries) { logEntries.asReversed() }
    val copiedMessage = stringResource(R.string.common_copied)
    val exportedMessage = stringResource(R.string.logs_exported)
    val exportFailedMessage = stringResource(R.string.logs_export_failed)

    LaunchedEffect(repository, paused) {
        collectLogViewerEntries(repository, paused) { entries ->
            logEntries = entries
        }
    }

    val lazyListState = rememberLazyListState()

    VlessPage(
        padding = padding,
        title = title,
        onBack = { navigator.pop() },
        actions = {
            Text(
                text = stringResource(R.string.logs_count).formatTemplate("count" to logEntries.size),
                style = MaterialTheme.typography.bodyMedium,
                color = LocalVlessColors.current.muted,
                modifier = Modifier.padding(horizontal = ActionPadding),
            )
        },
    ) { listPadding ->
        Column(modifier = Modifier.pageReadableWidth().fillMaxSize()) {
            FlowRow(
                modifier = Modifier.padding(horizontal = ScreenEdge - ActionPadding),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TextAction(
                    label = stringResource(if (paused) R.string.logs_resume else R.string.logs_pause),
                    onClick = { paused = !paused },
                )
                TextAction(
                    label = stringResource(R.string.logs_export),
                    enabled = logEntries.isNotEmpty(),
                    onClick = {
                        val exportEntries = logEntries.toList()
                        scope.launch {
                            val uri = logFileCreator(logExportFileName(title)) ?: return@launch
                            runCatching {
                                context.exportLogEntries(uri, exportEntries, showLogMetadata)
                            }.onSuccess {
                                tipNotifier.show(exportedMessage)
                            }.onFailure { error ->
                                tipNotifier.showError(error, exportFailedMessage)
                            }
                        }
                    },
                )
                TextAction(
                    label = stringResource(R.string.logs_clear),
                    enabled = logEntries.isNotEmpty(),
                    onClick = {
                        scope.launch {
                            onClear()
                            repository.clear()
                            logEntries = emptyList()
                        }
                    },
                )
            }
            Box(modifier = Modifier.weight(1f)) {
                PullToRefreshBox(
                    isRefreshing = refreshing,
                    onRefresh = {
                        if (!refreshing) {
                            scope.launch {
                                refreshing = true
                                withFrameNanos { }
                                try {
                                    repository.refresh()
                                    logEntries = repository.entries.value
                                } finally {
                                    withFrameNanos { }
                                    refreshing = false
                                }
                            }
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                ) {
                    LazyColumn(
                        state = lazyListState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = listPadding,
                    ) {
                        if (displayedLogEntries.isEmpty()) {
                            item(key = "log_empty") {
                                LogEmptyMessage()
                            }
                        } else {
                            items(
                                items = displayedLogEntries,
                                key = { it.id },
                            ) { entry ->
                                LogEntryRow(
                                    entry = entry,
                                    showMetadata = showLogMetadata,
                                    onClick = {
                                        scope.launch {
                                            clipboard.setPlainText(entry.displayText(showLogMetadata))
                                            tipNotifier.show(copiedMessage)
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
                PageScrollBar(
                    state = lazyListState,
                    scrollBehavior = null,
                    trackPadding = listPadding,
                    thumbWidth = 5.dp,
                    thumbMinLength = 48.dp,
                    thumbColor = LocalVlessColors.current.faint,
                )
            }
        }
    }
}

private suspend fun Context.exportLogEntries(
    uri: Uri,
    entries: List<CoreLogEntry>,
    showMetadata: Boolean,
) {
    withContext(Dispatchers.IO) {
        val outputStream = contentResolver.openOutputStream(uri) ?: throw IllegalStateException()
        outputStream.writer(Charsets.UTF_8).use { writer ->
            entries.forEachIndexed { index, entry ->
                if (index > 0) writer.write("\n")
                writer.write(entry.displayText(showMetadata))
            }
        }
    }
}

private fun logExportFileName(title: String): String {
    val safeTitle = title
        .trim()
        .map { char -> if (char.isLetterOrDigit()) char else '-' }
        .joinToString("")
        .trim('-')
        .ifBlank { "logs" }
    return "asteriskng-$safeTitle-${System.currentTimeMillis()}.log"
}
