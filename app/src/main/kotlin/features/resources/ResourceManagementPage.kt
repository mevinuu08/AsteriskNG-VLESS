// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

package features.resources

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.CustomResourceFileState
import app.CustomResourceFileStatus
import app.LocalAppServices
import app.LocalAppStateStore
import app.LocalNavigator
import app.LocalUpdateAppState
import app.R
import app.ResourceFileKind
import app.ResourceFileStatus
import app.ResourceFilesStatus
import app.collectAppState
import app.customResourceFileNameOrNull
import app.resourceFileUpdateSource
import app.statusOf
import features.resources.runtime.withScannedResourceFiles
import features.vless.ui.ActionPadding
import features.vless.ui.AsteriskVlessTheme
import features.vless.ui.ChoiceRow
import features.vless.ui.ControlShape
import features.vless.ui.ListRow
import features.vless.ui.LocalVlessColors
import features.vless.ui.PageHeader
import features.vless.ui.ScreenEdge
import features.vless.ui.SectionTitle
import features.vless.ui.StatusBarCover
import features.vless.ui.TextAction
import features.vless.ui.ToggleRow
import features.vless.ui.VlessSheet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.icon.symbol.Add
import top.yukonga.miuix.kmp.icon.symbol.Delete
import top.yukonga.miuix.kmp.icon.symbol.Edit
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import ui.components.DeleteConfirmationDialog
import ui.text.formatTemplate
import utils.ReadableByteUnit
import utils.toReadableBytes
import utils.toReadableDateTimeOrDash

@Composable
fun ResourceManagementPage(
    padding: PaddingValues,
) {
    AsteriskVlessTheme {
        val colors = LocalVlessColors.current
        val navigator = LocalNavigator.current
        val appState by LocalAppStateStore.current.collectAppState()
        val updateAppState = LocalUpdateAppState.current
        val services = LocalAppServices.current
        val haptics = LocalHapticFeedback.current
        val resourceFileUseCase = services.resourceFileUseCase
        val resourceFileUpdateCoordinator = services.resourceFileUpdateCoordinator
        val updateQueueState by resourceFileUpdateCoordinator.state.collectAsState()
        val sourceOptions = settingsResourceFileSourceOptions()
        val tipNotifier = services.tipNotifier

        var status by remember { mutableStateOf(ResourceFilesStatus()) }
        var resourceActionRunning by remember { mutableStateOf(false) }
        var showSourceSheet by remember { mutableStateOf(false) }
        var showCustomSourceDialog by remember { mutableStateOf(false) }
        var showIntervalDialog by rememberSaveable { mutableStateOf(false) }
        val showCustomResourceFileDialog = remember { mutableStateOf(false) }
        var editingCustomResourceFile by remember { mutableStateOf<CustomResourceFileState?>(null) }
        var pendingCustomResourceFileDeletion by remember { mutableStateOf<CustomResourceFileState?>(null) }

        val customResourceFileNameState = rememberTextFieldState()
        val customResourceFileUrlState = rememberTextFieldState()
        val editCustomResourceFileNameState = rememberTextFieldState()
        val editCustomResourceFileUrlState = rememberTextFieldState()
        val geoIpUrlDraftState = rememberTextFieldState(initialText = appState.customResourceFileGeoIpUrl)
        val geoSiteUrlDraftState = rememberTextFieldState(initialText = appState.customResourceFileGeoSiteUrl)
        val geoIpOnlyCnPrivateUrlDraftState = rememberTextFieldState(initialText = appState.customResourceFileGeoIpOnlyCnPrivateUrl)
        val directCidrIpv4UrlDraftState = rememberTextFieldState(initialText = appState.customResourceFileDirectCidrIpv4Url)
        val directCidrIpv6UrlDraftState = rememberTextFieldState(initialText = appState.customResourceFileDirectCidrIpv6Url)
        val intervalDraftState = rememberTextFieldState(initialText = appState.resourceAutoUpdateInterval)

        val updatedMessage = stringResource(R.string.settings_resource_files_updated)
        val updatedOneMessage = stringResource(R.string.settings_resource_file_updated)
        val replacedMessage = stringResource(R.string.settings_resource_files_replaced)
        val restoredMessage = stringResource(R.string.settings_resource_files_restored)
        val deletedMessage = stringResource(R.string.settings_resource_files_deleted)
        val invalidNameMessage = stringResource(R.string.settings_resource_files_custom_name_invalid)
        val duplicateNameMessage = stringResource(R.string.settings_resource_files_custom_name_duplicate)

        fun runResourceFileAction(
            action: suspend () -> ResourceFilesStatus?,
            successMessage: String?,
        ) {
            if (resourceActionRunning) return
            resourceActionRunning = true
            services.appScope.launch {
                try {
                    action()?.let {
                        withContext(Dispatchers.Main.immediate) { status = it }
                        successMessage?.let { message -> tipNotifier.show(message) }
                    }
                } catch (error: Throwable) {
                    tipNotifier.showError(error)
                } finally {
                    withContext(Dispatchers.Main.immediate) { resourceActionRunning = false }
                }
            }
        }

        fun showResourceFileEditorError(message: String) {
            services.appScope.launch { tipNotifier.show(message) }
        }

        fun updateResourceFile(kind: ResourceFileKind) {
            resourceFileUpdateCoordinator.enqueue(
                ResourceFileUpdateRequest.BuiltIn(
                    kind = kind,
                    source = appState.resourceFileUpdateSource(),
                    options = appState.resourceFileUpdateOptions(),
                    customResourceFiles = appState.customResourceFiles.toList(),
                ),
            )
        }

        fun updateCustomResourceFile(file: CustomResourceFileState) {
            resourceFileUpdateCoordinator.enqueue(
                ResourceFileUpdateRequest.Custom(
                    file = file,
                    options = appState.resourceFileUpdateOptions(),
                    customResourceFiles = appState.customResourceFiles.toList(),
                ),
            )
        }

        fun updateAllFiles() {
            resourceFileUpdateCoordinator.enqueue(
                ResourceFileUpdateRequest.All(
                    source = appState.resourceFileUpdateSource(),
                    options = appState.resourceFileUpdateOptions(),
                    customResourceFiles = appState.customResourceFiles.toList(),
                ),
            )
        }

        fun reservedNames(editingFileId: Int? = null): Set<String> {
            return ResourceFileKind.entries.map { it.fileName }.toSet() +
                appState.customResourceFiles.filterNot { it.id == editingFileId }.map { it.name }
        }

        fun validateFileName(name: String, reserved: Set<String>): String? {
            val fileName = customResourceFileNameOrNull(name)
            if (fileName == null || !isSupportedCustomResourceName(fileName)) {
                showResourceFileEditorError(invalidNameMessage)
                return null
            }
            if (reserved.any { it.equals(fileName, ignoreCase = true) }) {
                showResourceFileEditorError(duplicateNameMessage)
                return null
            }
            return fileName
        }

        fun addCustomResourceFile(name: String, url: String): Boolean {
            val fileName = validateFileName(name, reservedNames()) ?: return false
            var addedFile: CustomResourceFileState? = null
            var nextList = appState.customResourceFiles
            updateAppState { state ->
                val id = state.nextCustomResourceFileId
                val next = CustomResourceFileState(id = id, name = fileName, url = url.trim())
                addedFile = next
                nextList = state.customResourceFiles + next
                state.copy(customResourceFiles = nextList, nextCustomResourceFileId = id + 1)
            }
            addedFile?.takeIf { it.url.isBlank() }?.let { file ->
                runResourceFileAction(
                    action = { resourceFileUseCase.replaceCustom(file, nextList) },
                    successMessage = replacedMessage.formatTemplate("name" to file.name),
                )
            }
            return true
        }

        fun editCustomResourceFile(file: CustomResourceFileState, name: String, url: String): Boolean {
            val fileName = validateFileName(name, reservedNames(file.id)) ?: return false
            var edited: CustomResourceFileState? = null
            var nextList = appState.customResourceFiles
            updateAppState { state ->
                val next = file.copy(name = fileName, url = url.trim())
                edited = next
                nextList = state.customResourceFiles.map { if (it.id == file.id) next else it }
                state.copy(customResourceFiles = nextList)
            }
            edited?.let { nextFile ->
                runResourceFileAction(
                    action = { resourceFileUseCase.renameCustom(file, nextFile, nextList) },
                    successMessage = null,
                )
            }
            return true
        }

        fun deleteCustomResourceFile(file: CustomResourceFileState) {
            runResourceFileAction(
                action = {
                    var remaining = emptyList<CustomResourceFileState>()
                    updateAppState { state ->
                        remaining = state.customResourceFiles.filterNot { it.id == file.id }
                        state.copy(customResourceFiles = remaining)
                    }
                    resourceFileUseCase.deleteCustom(file, remaining)
                },
                successMessage = deletedMessage.formatTemplate("name" to file.name),
            )
        }

        fun requestDelete(file: CustomResourceFileState) {
            if (appState.enableDeletionConfirmation) {
                pendingCustomResourceFileDeletion = file
            } else {
                deleteCustomResourceFile(file)
            }
        }

        LaunchedEffect(appState.customResourceFiles, updateQueueState.completionRevision, resourceActionRunning) {
            if (resourceActionRunning) return@LaunchedEffect
            val registered = appState.customResourceFiles
            status = resourceFileUseCase.status(registered)
            val scanned = status.customResourceFiles.map { it.file }
            updateAppState { current ->
                if (current.customResourceFiles == registered) current.withScannedResourceFiles(scanned) else current
            }
        }

        LaunchedEffect(resourceFileUpdateCoordinator, updatedMessage, updatedOneMessage) {
            resourceFileUpdateCoordinator.results.collect { result ->
                when (result) {
                    is ResourceFileUpdateResult.Success -> {
                        val message = when (val request = result.request) {
                            is ResourceFileUpdateRequest.All -> updatedMessage
                            is ResourceFileUpdateRequest.BuiltIn -> updatedOneMessage.formatTemplate(
                                "name" to request.kind.displayName,
                            )
                            is ResourceFileUpdateRequest.Custom -> updatedOneMessage.formatTemplate(
                                "name" to request.file.name,
                            )
                        }
                        tipNotifier.show(message)
                    }
                    is ResourceFileUpdateResult.Failure -> tipNotifier.showError(result.error)
                    is ResourceFileUpdateResult.Cancelled -> Unit
                }
            }
        }

        val dataFiles = remember { ResourceFileKind.entries.filterNot { it == ResourceFileKind.XrayCore } }
        val selectedSourceIndex = appState.resourceFileSource.takeIf { it in sourceOptions.indices } ?: 0
        val selectedSourceName = sourceOptions.getOrElse(selectedSourceIndex) { "Loyalsoldier" }
        val busy = updateQueueState.isBusy
        val listState = rememberLazyListState()

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.background),
        ) {
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(
                    top = padding.calculateTopPadding() + 12.dp,
                    bottom = padding.calculateBottomPadding() + 24.dp,
                ),
            ) {
                item(key = "header") {
                    PageHeader(title = "Rule files", onBack = { navigator.pop() }) {
                        TextAction(
                            label = "Add",
                            onClick = {
                                customResourceFileNameState.clearText()
                                customResourceFileUrlState.clearText()
                                showCustomResourceFileDialog.value = true
                            },
                        )
                    }
                }

                item(key = "source") {
                    Column(modifier = Modifier.padding(top = 8.dp)) {
                        ListRow(title = "Download from", detail = selectedSourceName, onClick = { showSourceSheet = true }) {
                            TextAction(label = "Change", onClick = { showSourceSheet = true })
                        }
                        ToggleRow(
                            title = "Update automatically",
                            checked = appState.enableResourceAutoUpdate,
                            onCheckedChange = { enabled ->
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                updateAppState { it.copy(enableResourceAutoUpdate = enabled) }
                            },
                        )
                        if (appState.enableResourceAutoUpdate) {
                            ListRow(
                                title = "How often",
                                value = "Every ${appState.resourceAutoUpdateInterval} hours",
                                onClick = {
                                    intervalDraftState.setTextAndPlaceCursorAtEnd(appState.resourceAutoUpdateInterval)
                                    showIntervalDialog = true
                                },
                            )
                        }

                        val buttonModifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = ScreenEdge, vertical = 8.dp)
                            .heightIn(min = 52.dp)
                        if (busy) {
                            OutlinedButton(
                                onClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    resourceFileUpdateCoordinator.cancelAll()
                                },
                                shape = ControlShape,
                                border = BorderStroke(1.dp, colors.faint),
                                modifier = buttonModifier,
                            ) {
                                Text("Stop updating", color = colors.ink, style = MaterialTheme.typography.titleMedium)
                            }
                        } else {
                            Button(
                                onClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    updateAllFiles()
                                },
                                enabled = !resourceActionRunning,
                                shape = ControlShape,
                                modifier = buttonModifier,
                            ) {
                                Text("Update all", style = MaterialTheme.typography.titleMedium)
                            }
                        }
                    }
                }

                item(key = "section_rules") {
                    SectionTitle("Built-in")
                }

                items(dataFiles, key = { it.fileName }) { kind ->
                    val target = ResourceFileUpdateTarget.BuiltIn(kind)
                    val displayState = updateQueueState.displayStateOf(target)
                    val progress = if (updateQueueState.activeTarget == target) updateQueueState.progressPercent else null
                    val errText = updateQueueState.lastErrors[target]
                    RuleFileRow(
                        title = kind.displayName,
                        subtitle = kind.friendlyDescription(),
                        status = status.statusOf(kind),
                        displayState = displayState,
                        progressPercent = progress,
                        errorMessage = errText,
                        actionsEnabled = !resourceActionRunning,
                        onUpdate = { updateResourceFile(kind) },
                        onReplace = {
                            runResourceFileAction(
                                action = { resourceFileUseCase.replace(kind, appState.customResourceFiles) },
                                successMessage = replacedMessage.formatTemplate("name" to kind.displayName),
                            )
                        },
                        onRestore = {
                            runResourceFileAction(
                                action = { resourceFileUseCase.restoreBundled(kind, appState.customResourceFiles) },
                                successMessage = restoredMessage.formatTemplate("name" to kind.displayName),
                            )
                        },
                    )
                }

                // Custom Rule Files
                if (appState.customResourceFiles.isNotEmpty()) {
                    item(key = "section_custom") {
                        SectionTitle("Added by you")
                    }
                    items(appState.customResourceFiles, key = { "custom_${it.id}" }) { customFile ->
                        val target = ResourceFileUpdateTarget.Custom(customFile.id)
                        val customStatus = status.statusOf(customFile)
                        RuleFileRow(
                            title = customFile.name,
                            subtitle = customFile.url.ifBlank { "Added from this phone" },
                            status = customStatus.status,
                            displayState = updateQueueState.displayStateOf(target),
                            progressPercent = if (updateQueueState.activeTarget == target) updateQueueState.progressPercent else null,
                            errorMessage = updateQueueState.lastErrors[target],
                            actionsEnabled = !resourceActionRunning,
                            onUpdate = if (customFile.url.isNotBlank()) ({ updateCustomResourceFile(customFile) }) else null,
                            onReplace = {
                                runResourceFileAction(
                                    action = { resourceFileUseCase.replaceCustom(customFile, appState.customResourceFiles) },
                                    successMessage = replacedMessage.formatTemplate("name" to customFile.name),
                                )
                            },
                            onEdit = {
                                editCustomResourceFileNameState.setTextAndPlaceCursorAtEnd(customFile.name)
                                editCustomResourceFileUrlState.setTextAndPlaceCursorAtEnd(customFile.url)
                                editingCustomResourceFile = customFile
                            },
                            onDelete = { requestDelete(customFile) },
                        )
                    }
                }

                // Core Engine Binary
                item(key = "section_core") {
                    SectionTitle("Xray core")
                }
                item(key = "xray_core") {
                    val coreKind = ResourceFileKind.XrayCore
                    RuleFileRow(
                        title = coreKind.displayName,
                        subtitle = if (status.statusOf(coreKind).isBundledCore) {
                            "The version that comes with Asterisk"
                        } else {
                            "Your own version"
                        },
                        status = status.statusOf(coreKind),
                        displayState = ResourceFileUpdateDisplayState.Idle,
                        progressPercent = null,
                        errorMessage = null,
                        actionsEnabled = !resourceActionRunning,
                        onReplace = {
                            runResourceFileAction(
                                action = {
                                    resourceFileUseCase.replace(coreKind)?.also {
                                        services.refreshXrayCoreBoot(appState)
                                    }
                                },
                                successMessage = replacedMessage.formatTemplate("name" to coreKind.displayName),
                            )
                        },
                        onRestore = {
                            runResourceFileAction(
                                action = {
                                    services.restoreSharedXrayCore(
                                        state = appState,
                                        onRootStopped = { updateAppState { it.copy(proxyRunning = false) } },
                                    )
                                },
                                successMessage = restoredMessage.formatTemplate("name" to coreKind.displayName),
                            )
                        },
                    )
                }
            }

            StatusBarCover(height = padding.calculateTopPadding(), color = colors.background)

            // Source picker modal sheet
            if (showSourceSheet) {
                VlessSheet(onDismiss = { showSourceSheet = false }) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectableGroup()
                            .padding(bottom = 24.dp),
                    ) {
                        Text(
                            text = "Download from",
                            style = MaterialTheme.typography.titleLarge,
                            color = colors.ink,
                            modifier = Modifier.padding(horizontal = ScreenEdge, vertical = 8.dp),
                        )
                        sourceOptions.forEachIndexed { index, label ->
                            val selected = index == selectedSourceIndex
                            ChoiceRow(
                                title = label,
                                selected = selected,
                                onClick = {
                                    showSourceSheet = false
                                    if (index == ResourceFileSourceCustom) {
                                        val cur = appState.resourceFileUpdateSource()
                                        geoIpUrlDraftState.setTextAndPlaceCursorAtEnd(appState.customResourceFileGeoIpUrl.ifBlank { cur.geoIpUrl })
                                        geoSiteUrlDraftState.setTextAndPlaceCursorAtEnd(appState.customResourceFileGeoSiteUrl.ifBlank { cur.geoSiteUrl })
                                        geoIpOnlyCnPrivateUrlDraftState.setTextAndPlaceCursorAtEnd(appState.customResourceFileGeoIpOnlyCnPrivateUrl.ifBlank { cur.geoIpOnlyCnPrivateUrl })
                                        directCidrIpv4UrlDraftState.setTextAndPlaceCursorAtEnd(appState.customResourceFileDirectCidrIpv4Url.ifBlank { cur.directCidrIpv4Url })
                                        directCidrIpv6UrlDraftState.setTextAndPlaceCursorAtEnd(appState.customResourceFileDirectCidrIpv6Url.ifBlank { cur.directCidrIpv6Url })
                                        showCustomSourceDialog = true
                                    } else {
                                        updateAppState { it.copy(resourceFileSource = index.coerceIn(sourceOptions.indices)) }
                                    }
                                },
                            )
                        }
                    }
                }
            }

            // Custom source URLs editor
            OverlayDialog(
                show = showCustomSourceDialog,
                title = stringResource(R.string.settings_resource_files_source_custom_title),
                onDismissRequest = { showCustomSourceDialog = false },
                content = {
                    val cur = appState.resourceFileUpdateSource()
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                    ) {
                        TextField(geoIpUrlDraftState, label = ResourceFileGeoIpName, lineLimits = TextFieldLineLimits.SingleLine, modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp))
                        TextField(geoSiteUrlDraftState, label = ResourceFileGeoSiteName, lineLimits = TextFieldLineLimits.SingleLine, modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp))
                        TextField(geoIpOnlyCnPrivateUrlDraftState, label = ResourceFileGeoIpOnlyCnPrivateName, lineLimits = TextFieldLineLimits.SingleLine, modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp))
                        TextField(directCidrIpv4UrlDraftState, label = ResourceFileDirectCidrIpv4Name, lineLimits = TextFieldLineLimits.SingleLine, modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp))
                        TextField(directCidrIpv6UrlDraftState, label = ResourceFileDirectCidrIpv6Name, lineLimits = TextFieldLineLimits.SingleLine, modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            TextButton(stringResource(R.string.common_cancel), onClick = { showCustomSourceDialog = false }, modifier = Modifier.weight(1f))
                            TextButton(
                                text = stringResource(R.string.common_save),
                                onClick = {
                                    updateAppState { state ->
                                        state.copy(
                                            resourceFileSource = ResourceFileSourceCustom,
                                            customResourceFileGeoIpUrl = geoIpUrlDraftState.text.toString().trim().ifBlank { cur.geoIpUrl },
                                            customResourceFileGeoSiteUrl = geoSiteUrlDraftState.text.toString().trim().ifBlank { cur.geoSiteUrl },
                                            customResourceFileGeoIpOnlyCnPrivateUrl = geoIpOnlyCnPrivateUrlDraftState.text.toString().trim().ifBlank { cur.geoIpOnlyCnPrivateUrl },
                                            customResourceFileDirectCidrIpv4Url = directCidrIpv4UrlDraftState.text.toString().trim().ifBlank { cur.directCidrIpv4Url },
                                            customResourceFileDirectCidrIpv6Url = directCidrIpv6UrlDraftState.text.toString().trim().ifBlank { cur.directCidrIpv6Url },
                                        )
                                    }
                                    showCustomSourceDialog = false
                                },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                },
            )

            // Auto-update interval dialog
            val intervalValid = resourceAutoUpdateIntervalMillis(true, intervalDraftState.text.toString()) != null
            OverlayDialog(
                show = showIntervalDialog,
                title = stringResource(R.string.settings_resource_files_auto_update_interval_title),
                onDismissRequest = { showIntervalDialog = false },
                content = {
                    Column {
                        TextField(
                            state = intervalDraftState,
                            label = stringResource(R.string.settings_resource_files_auto_update_interval),
                            lineLimits = TextFieldLineLimits.SingleLine,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (!intervalValid) {
                            Text(
                                text = stringResource(R.string.common_error_update_interval),
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.danger,
                                modifier = Modifier.padding(top = 8.dp),
                            )
                        }
                        Row(modifier = Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            TextButton(stringResource(R.string.common_cancel), onClick = { showIntervalDialog = false }, modifier = Modifier.weight(1f))
                            TextButton(
                                text = stringResource(R.string.common_save),
                                enabled = intervalValid,
                                onClick = {
                                    updateAppState { it.copy(resourceAutoUpdateInterval = intervalDraftState.text.toString().trim()) }
                                    showIntervalDialog = false
                                },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                },
            )

            CustomResourceFileEditorDialog(
                show = showCustomResourceFileDialog.value,
                nameState = customResourceFileNameState,
                urlState = customResourceFileUrlState,
                onDismissRequest = { showCustomResourceFileDialog.value = false },
                onSave = ::addCustomResourceFile,
            )
            CustomResourceFileEditorDialog(
                show = editingCustomResourceFile != null,
                nameState = editCustomResourceFileNameState,
                urlState = editCustomResourceFileUrlState,
                onDismissRequest = { editingCustomResourceFile = null },
                onSave = { name, url ->
                    editingCustomResourceFile?.let { editCustomResourceFile(it, name, url) } ?: false
                },
            )
            pendingCustomResourceFileDeletion?.let { file ->
                DeleteConfirmationDialog(
                    show = true,
                    title = stringResource(R.string.deletion_confirmation_delete_resource_file),
                    onDismissRequest = { pendingCustomResourceFileDeletion = null },
                    onConfirm = {
                        pendingCustomResourceFileDeletion = null
                        deleteCustomResourceFile(file)
                    },
                )
            }
        }
    }
}

/** Tapping the row shows the less common actions. */
@Composable
private fun RuleFileRow(
    title: String,
    subtitle: String,
    status: ResourceFileStatus,
    displayState: ResourceFileUpdateDisplayState,
    progressPercent: Int?,
    errorMessage: String?,
    actionsEnabled: Boolean,
    onReplace: () -> Unit,
    onUpdate: (() -> Unit)? = null,
    onRestore: (() -> Unit)? = null,
    onEdit: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
) {
    val colors = LocalVlessColors.current
    var expanded by rememberSaveable { mutableStateOf(false) }
    val idle = displayState == ResourceFileUpdateDisplayState.Idle
    val enabled = actionsEnabled && idle
    val failed = idle && !errorMessage.isNullOrBlank()
    val state = when {
        displayState == ResourceFileUpdateDisplayState.Running -> {
            progressPercent?.let { "Downloading, $it%" } ?: "Downloading…"
        }
        displayState == ResourceFileUpdateDisplayState.Queued -> "Waiting to download"
        failed -> errorMessage
        !status.exists -> "Missing. Update to download it."
        else -> {
            val size = status.sizeBytes.toReadableBytes(maxUnit = ReadableByteUnit.MiB)
            if (status.isBundledCore) size else "$size, ${status.updatedAtMillis.toReadableDateTimeOrDash()}"
        }
    }

    Column {
        ListRow(
            title = title,
            detail = "$subtitle\n$state",
            detailColor = if (failed || (idle && !status.exists)) colors.danger else null,
            onClick = { expanded = !expanded },
            modifier = Modifier.semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" },
        ) {
            if (onUpdate != null) TextAction(label = "Update", onClick = onUpdate, enabled = enabled)
        }
        if (expanded) {
            FlowRow(
                modifier = Modifier.padding(horizontal = ScreenEdge - ActionPadding),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TextAction(label = "Use a file from this phone", onClick = onReplace, enabled = enabled)
                if (onRestore != null) TextAction(label = "Put the original back", onClick = onRestore, enabled = enabled)
                if (onEdit != null) TextAction(label = "Edit", onClick = onEdit, enabled = enabled)
                if (onDelete != null) TextAction(label = "Delete", onClick = onDelete, enabled = enabled, color = colors.danger)
            }
        }
    }
}

private fun ResourceFileKind.friendlyDescription(): String = when (this) {
    ResourceFileKind.GeoIp -> "Which country an address is in"
    ResourceFileKind.GeoSite -> "Website lists, including ads"
    ResourceFileKind.GeoIpOnlyCnPrivate -> "Addresses in China and private networks"
    ResourceFileKind.DirectCidrIpv4 -> "IPv4 addresses that skip the VPN"
    ResourceFileKind.DirectCidrIpv6 -> "IPv6 addresses that skip the VPN"
    ResourceFileKind.XrayCore -> "Xray-core routing binary"
}

private fun ResourceFilesStatus.statusOf(customFile: CustomResourceFileState): CustomResourceFileStatus {
    return customResourceFiles.firstOrNull { it.file.id == customFile.id }
        ?: CustomResourceFileStatus(file = customFile)
}
