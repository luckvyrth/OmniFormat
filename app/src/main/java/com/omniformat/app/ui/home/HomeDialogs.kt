package com.omniformat.app.ui.home

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.omniformat.app.domain.model.AppDistribution
import com.omniformat.app.domain.model.ConversionPipeline
import com.omniformat.app.domain.model.ConversionTask
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.OmniTab
import com.omniformat.app.ui.components.AppUpdateSheet
import com.omniformat.app.ui.components.BeforeAfterCompareDialog
import com.omniformat.app.ui.components.ContinueProcessingSheet
import com.omniformat.app.ui.components.ConversionConfigSheet
import com.omniformat.app.ui.components.FileInspectionDialog
import com.omniformat.app.ui.components.GlassIconButton
import com.omniformat.app.ui.components.OcrTextPreviewDialog
import com.omniformat.app.ui.components.OfflineBackupExportSheet
import com.omniformat.app.ui.components.OfflineBackupPasswordDialog
import com.omniformat.app.ui.components.OmniUiIcons
import com.omniformat.app.ui.components.QuickShareOverlaySheet
import com.omniformat.app.ui.components.omniMinTouchTarget
import com.omniformat.app.ui.components.resolveAdaptiveTileCornerDp
import com.omniformat.app.ui.components.squircleShape
import com.omniformat.app.ui.theme.LocalOmniColors
import com.omniformat.app.ui.theme.LocalOmniStrings

internal data class HomeDialogState(
    val renameTargetTask: ConversionTask? = null,
    val renameDraft: String = "",
    val previewOcrTask: ConversionTask? = null,
    val previewOcrText: String? = null,
    val previewOcrTruncated: Boolean = false,
    val previewOcrLoading: Boolean = false,
    val compareImageTask: ConversionTask? = null,
    val continueTargetTask: ConversionTask? = null
)

/**
 * Centralized host for all modal sheets and dialogs displayed above [HomeScreen].
 */
@Composable
internal fun HomeDialogsHost(
    uiState: HomeUiState,
    dialogState: HomeDialogState,
    onAction: (OmniUiAction) -> Unit,
    platformActions: HomePlatformActions,
    onRenameDraftChange: (String) -> Unit,
    onDismissRename: () -> Unit,
    onDismissCompare: () -> Unit,
    onDismissOcrPreview: () -> Unit,
    onDismissContinue: () -> Unit
) {
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    val haptic = LocalHapticFeedback.current
    val focusManager = LocalFocusManager.current
    val appContext = LocalContext.current
    val qi = uiState.quickImport
    val backup = uiState.backup
    val update = uiState.update
    val visibleAvailableTargets = remember(qi.availableTargetFormats) {
        if (AppDistribution.hasRarSupport) {
            qi.availableTargetFormats
        } else {
            qi.availableTargetFormats.filterNot { it == FileFormat.RAR }
        }
    }
    val visibleSelectedTarget = qi.selectedTargetFormat?.takeIf {
        AppDistribution.hasRarSupport || it != FileFormat.RAR
    }

    if (qi.showQuickShareSheet) {
        QuickShareOverlaySheet(
            importedFiles = qi.pendingImportFiles,
            availableTargets = visibleAvailableTargets,
            selectedTarget = visibleSelectedTarget,
            extractArchiveSelected = qi.extractArchiveSelected,
            recipes = uiState.recipes,
            pipelines = uiState.pipeline.pipelines,
            onSelectTarget = { onAction(HomeAction.SelectTargetFormat(it)) },
            onSelectExtractArchive = { onAction(HomeAction.SelectExtractArchive(it)) },
            onStartQuickConvert = platformActions.onStartConversion,
            onApplyRecipe = { onAction(HomeAction.ApplyQuickShareRecipe(it)) },
            onApplyPipeline = { onAction(HomeAction.ApplyQuickSharePipeline(it)) },
            onExpandFullConfig = { onAction(HomeAction.ExpandQuickShareToFullConfig) },
            onDismiss = { onAction(HomeAction.DismissConfigSheet) }
        )
    }

    if (backup.showBackupExportSheet) {
        OfflineBackupExportSheet(
            isBusy = backup.isBackupBusy,
            appLanguage = uiState.appearance.appLanguage,
            onConfirmExport = { password, includeSigs ->
                onAction(SettingsAction.ConfirmBackupExport(password, includeSigs))
            },
            onDismiss = { onAction(SettingsAction.DismissBackupExport) }
        )
    }

    if (backup.pendingBackupRestorePath != null) {
        OfflineBackupPasswordDialog(
            errorMessage = backup.backupPasswordError,
            isBusy = backup.isBackupBusy,
            appLanguage = uiState.appearance.appLanguage,
            onConfirmPassword = { onAction(SettingsAction.ConfirmBackupPassword(it)) },
            onDismiss = { onAction(SettingsAction.DismissBackupPassword) }
        )
    }

    if (qi.showConfigSheet) {
        ConversionConfigSheet(
            importedFiles = qi.pendingImportFiles,
            availableTargets = visibleAvailableTargets,
            selectedTarget = visibleSelectedTarget,
            extractArchiveSelected = qi.extractArchiveSelected,
            customOutputName = qi.customOutputName,
            archivePassword = qi.homeArchivePassword,
            imageEditOptions = qi.homeImageEditOptions,
            enableScannedPdfOcr = qi.homeEnableScannedPdfOcr,
            ocrScript = qi.homeOcrScript,
            selectedQuality = qi.selectedQuality,
            onSelectTarget = { onAction(HomeAction.SelectTargetFormat(it)) },
            onSelectExtractArchive = { onAction(HomeAction.SelectExtractArchive(it)) },
            onChangeCustomOutputName = { onAction(HomeAction.UpdateCustomOutputName(it)) },
            onChangeArchivePassword = { onAction(HomeAction.UpdateArchivePassword(it)) },
            onUpdateImageEditOptions = { onAction(HomeAction.UpdateImageEditOptions(it)) },
            onToggleScannedPdfOcr = { onAction(HomeAction.ToggleScannedPdfOcr(it)) },
            onSelectOcrScript = { onAction(HomeAction.SelectOcrScript(it)) },
            onSelectQuality = { onAction(HomeAction.SelectQuality(it)) },
            onInspectFile = { onAction(HomeAction.InspectStagedFile(it)) },
            onStartConversion = platformActions.onStartConversion,
            onDismiss = { onAction(HomeAction.DismissConfigSheet) }
        )
    }

    dialogState.compareImageTask?.let { activeCompareTask ->
        BeforeAfterCompareDialog(
            task = activeCompareTask,
            onDismiss = onDismissCompare
        )
    }

    uiState.activeInspectionReport?.let { inspectionReport ->
        FileInspectionDialog(
            report = inspectionReport,
            onDismiss = { onAction(HomeAction.DismissFileInspection) }
        )
    }

    dialogState.renameTargetTask?.let { pendingRenameTask ->
        val actualExt = resolveActualOutputExtension(
            pendingRenameTask.outputDisplayPath.substringAfterLast('/'),
            pendingRenameTask.targetFormat.extension
        )
        val inputShape = remember(omniColors.cardCornerRadiusDp) {
            squircleShape(
                resolveAdaptiveTileCornerDp(
                    omniColors.cardCornerRadiusDp,
                    ratio = 0.62f,
                    minDp = 8f,
                    maxDp = 16f
                )
            )
        }
        AlertDialog(
            onDismissRequest = onDismissRename,
            containerColor = omniColors.sheetCardBackground,
            shape = squircleShape(omniColors.cardCornerRadiusDp),
            title = { Text(strings.renameDialogTitle) },
            text = {
                OutlinedTextField(
                    value = dialogState.renameDraft,
                    onValueChange = onRenameDraftChange,
                    label = { Text(strings.renameInputLabel) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                    shape = inputShape,
                    suffix = if (actualExt.isNotBlank()) ({ Text(".$actualExt") }) else null,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    enabled = dialogState.renameDraft.trim().isNotEmpty(),
                    onClick = {
                        onAction(HomeAction.RenameTask(pendingRenameTask, dialogState.renameDraft))
                        onDismissRename()
                    }
                ) {
                    Text(strings.customColorConfirm)
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissRename) {
                    Text(strings.customColorCancel)
                }
            }
        )
    }

    dialogState.previewOcrTask?.let { activePreviewTask ->
        OcrTextPreviewDialog(
            title = strings.ocr.ocrPreviewTitle,
            text = dialogState.previewOcrText,
            isLoading = dialogState.previewOcrLoading,
            isTruncated = dialogState.previewOcrTruncated,
            isExporting = false,
            copyLabel = strings.ocr.ocrCopyAction,
            shareLabel = strings.v131.ocrShareAction,
            saveTxtLabel = strings.v131.ocrSaveTxtAction,
            saveMdLabel = strings.v131.ocrSaveMdAction,
            closeLabel = strings.ocr.ocrPreviewCloseAction,
            truncatedNote = strings.ocr.ocrPreviewTruncatedNote,
            readFailedText = strings.ocr.ocrPreviewReadFailed,
            onCopy = { copyText ->
                if (copyText.isNotEmpty()) {
                    val cm = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText("OmniFormat OCR", copyText))
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onDismissOcrPreview()
                    onAction(HomeAction.ShowBanner(strings.ocr.ocrCopiedBanner, BannerSeverity.SUCCESS))
                }
            },
            onShare = { txt ->
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                platformActions.onShareOcrText(activePreviewTask.sourceName, txt)
            },
            onSaveTxt = { txt ->
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onDismissOcrPreview()
                onAction(HomeAction.ExportOcrTextCopy(activePreviewTask.sourceName, txt, asMarkdown = false))
            },
            onSaveMd = { txt ->
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onDismissOcrPreview()
                onAction(HomeAction.ExportOcrTextCopy(activePreviewTask.sourceName, txt, asMarkdown = true))
            },
            onDismiss = onDismissOcrPreview
        )
    }

    dialogState.continueTargetTask?.let { pendingContinue ->
        ContinueProcessingSheet(
            task = pendingContinue,
            pipelines = uiState.pipeline.pipelines,
            onDismiss = onDismissContinue,
            onContinueGeneralConvert = { onAction(HomeAction.ContinueTaskGeneral(it)) },
            onContinueToWorkspace = { task, toolId ->
                onAction(HomeAction.ContinueTaskWorkspace(task, toolId))
            },
            onContinueToPipeline = { task, pipeline ->
                onAction(HomeAction.ContinueTaskPipeline(task, pipeline))
            }
        )
    }

    if (update.showAppUpdateSheet) {
        AppUpdateSheet(
            state = update.appUpdateState,
            onDismiss = { onAction(UpdateAction.DismissSheet) },
            onStartDownload = { onAction(UpdateAction.StartDownload(it)) },
            onCancelDownload = { onAction(UpdateAction.CancelDownload) },
            onInstallApk = platformActions.onInstallUpdateApk,
            onGrantInstallPermission = platformActions.onGrantUpdateInstallPermission,
            onRetryCheck = { onAction(UpdateAction.CheckForUpdates(userInitiated = true)) },
            onOpenReleaseInBrowser = platformActions.onOpenUpdateReleaseInBrowser
        )
    }
}

internal fun readPreviewTextSafely(
    context: Context,
    uriString: String?,
    maxBytes: Int = 32 * 1024
): Pair<String?, Boolean> {
    if (uriString.isNullOrBlank()) return null to false
    return runCatching {
        val uri = Uri.parse(uriString)
        context.contentResolver.openInputStream(uri)?.use { stream ->
            val buf = ByteArray(maxBytes + 1)
            var total = 0
            while (total < buf.size) {
                val read = stream.read(buf, total, buf.size - total)
                if (read <= 0) break
                total += read
            }
            val truncated = total > maxBytes
            val sliceLen = if (truncated) maxBytes else total
            String(buf, 0, sliceLen, Charsets.UTF_8) to truncated
        } ?: (null to false)
    }.getOrDefault(null to false)
}

internal fun resolveActualOutputExtension(fileName: String, fallbackExt: String): String {
    val lower = fileName.lowercase()
    return when {
        lower.endsWith(".tar.gz") -> "tar.gz"
        lower.endsWith(".tar.bz2") -> "tar.bz2"
        lower.endsWith(".tar.xz") -> "tar.xz"
        '.' in fileName && fileName != "..." -> fileName.substringAfterLast('.')
        else -> fallbackExt
    }
}

internal class OmniSnackbarVisuals(
    override val message: String,
    override val actionLabel: String?,
    override val withDismissAction: Boolean,
    override val duration: SnackbarDuration,
    val severity: BannerSeverity,
    val bannerAction: BannerAction? = null
) : androidx.compose.material3.SnackbarVisuals

@Composable
internal fun buildHomeTopBarTrailing(
    displayedSecondaryRoute: OmniRoute?,
    selectedTab: OmniTab,
    activePipelineForHeader: ConversionPipeline?,
    pipelineEditorCanSave: Boolean,
    backdropLayer: GraphicsLayer?,
    onAction: (OmniUiAction) -> Unit,
    onRequestDeletePipeline: (String) -> Unit,
    onSavePipelineClick: () -> Unit
): (@Composable () -> Unit)? {
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    val haptic = LocalHapticFeedback.current
    val accent = omniColors.accentInk
    return when {
        displayedSecondaryRoute is OmniRoute.PipelineRunner && activePipelineForHeader != null -> {
            {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (activePipelineForHeader.isBuiltIn) {
                        Box(
                            modifier = Modifier
                                .omniMinTouchTarget()
                                .clip(squircleShape(10f))
                                .clickable(role = Role.Button) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onAction(PipelineAction.OpenBuilder(activePipelineForHeader, fork = true))
                                }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = strings.v120.pipelineForkAction,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = accent
                            )
                        }
                    } else {
                        Box(
                            modifier = Modifier
                                .omniMinTouchTarget()
                                .clip(squircleShape(10f))
                                .clickable(role = Role.Button) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onAction(PipelineAction.OpenBuilder(activePipelineForHeader, fork = false))
                                }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = strings.v120.pipelineEditAction,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = accent
                            )
                        }
                        Box(
                            modifier = Modifier
                                .omniMinTouchTarget()
                                .clip(squircleShape(10f))
                                .clickable(role = Role.Button) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onRequestDeletePipeline(activePipelineForHeader.id)
                                }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = strings.v120.pipelineDeleteAction,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = omniColors.dangerInk
                            )
                        }
                    }
                }
            }
        }
        displayedSecondaryRoute is OmniRoute.PipelineEditor -> {
            {
                Box(
                    modifier = Modifier
                        .omniMinTouchTarget()
                        .clickable(enabled = pipelineEditorCanSave, role = Role.Button) {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onSavePipelineClick()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .clip(squircleShape(12f))
                            .background(
                                if (pipelineEditorCanSave) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.primary.copy(alpha = 0.32f)
                            )
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = strings.v120.pipelineSaveAction,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                    }
                }
            }
        }
        displayedSecondaryRoute == null && selectedTab == OmniTab.HOME -> {
            {
                GlassIconButton(
                    icon = OmniUiIcons.CleaningServices,
                    contentDescription = strings.navClearCacheDesc,
                    backdropLayer = backdropLayer,
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onAction(SettingsAction.ClearCache)
                    }
                )
            }
        }
        else -> null
    }
}

@Composable
internal fun HomeSnackbarHost(
    hostState: SnackbarHostState,
    isExpandedTablet: Boolean,
    bottomPadding: Dp,
    modifier: Modifier = Modifier
) {
    val omniColors = LocalOmniColors.current
    val accent = omniColors.accentInk
    SnackbarHost(
        hostState = hostState,
        modifier = modifier
            .navigationBarsPadding()
            .imePadding()
            .padding(start = if (isExpandedTablet) 114.dp else 20.dp, end = 20.dp, bottom = bottomPadding)
    ) { data ->
        val severity = (data.visuals as? OmniSnackbarVisuals)?.severity ?: BannerSeverity.INFO
        val toastShape = squircleShape(omniColors.cardCornerRadiusDp.coerceAtLeast(22f))
        val toastIcon = when (severity) {
            BannerSeverity.SUCCESS -> OmniUiIcons.Check
            BannerSeverity.INFO -> OmniUiIcons.Info
            BannerSeverity.ERROR -> OmniUiIcons.ErrorOutline
        }
        val iconTint = when (severity) {
            BannerSeverity.ERROR -> omniColors.dangerInk
            BannerSeverity.SUCCESS -> if (omniColors.isDuotoneTheme) omniColors.accentInk else omniColors.success
            BannerSeverity.INFO -> accent
        }
        val borderColor = if (severity == BannerSeverity.ERROR) {
            omniColors.dangerInk.copy(alpha = 0.45f)
        } else {
            omniColors.sheetBorderTop
        }
        Surface(
            shape = toastShape,
            color = if (omniColors.isDark || omniColors.isDuotoneTheme) omniColors.sheetCardBackground else Color.White.copy(alpha = 0.96f),
            contentColor = MaterialTheme.colorScheme.onSurface,
            border = BorderStroke(0.9.dp, borderColor),
            shadowElevation = 6.dp,
            tonalElevation = 0.dp,
            modifier = (if (isExpandedTablet) Modifier.widthIn(max = 520.dp).fillMaxWidth() else Modifier.fillMaxWidth())
                .semantics { liveRegion = LiveRegionMode.Polite }
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(imageVector = toastIcon, contentDescription = null, tint = iconTint, modifier = Modifier.size(20.dp))
                Text(
                    text = data.visuals.message,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
                data.visuals.actionLabel?.let { label ->
                    TextButton(onClick = { data.performAction() }) {
                        Text(text = label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = accent)
                    }
                }
            }
        }
    }
}
