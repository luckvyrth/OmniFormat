package com.omniformat.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.omniformat.app.data.io.MediaStoreOutputWriter
import com.omniformat.app.data.io.UriCacheRepository
import com.omniformat.app.data.preferences.UserPreferencesRepository
import com.omniformat.app.domain.model.ConversionTask
import com.omniformat.app.domain.model.ToolWorkspaceId
import com.omniformat.app.system.OmniShortcutManager
import com.omniformat.app.ui.home.HomeScreen
import com.omniformat.app.ui.home.HomeViewModel
import com.omniformat.app.ui.theme.OmniFormatTheme
import com.omniformat.app.ui.theme.stringsForLanguage
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var uriCacheRepository: UriCacheRepository

    @Inject
    lateinit var outputWriter: MediaStoreOutputWriter

    @Inject
    lateinit var userPreferencesRepository: UserPreferencesRepository

    private enum class PickerTarget { HOME, TOOL, PIPELINE }
    private val viewModel: HomeViewModel by viewModels()
    private val pendingQuickImportTrigger = mutableStateOf(0)
    private var pendingPickerTarget: PickerTarget = PickerTarget.HOME

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        requestHighRefreshRate()
        if (savedInstanceState == null) {
            handleIncomingIntent(intent)
        }

        setContent {
            val themeState by viewModel.themeState.collectAsStateWithLifecycle()

            val safPickerLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.OpenMultipleDocuments()
            ) { uris ->
                val target = pendingPickerTarget
                pendingPickerTarget = PickerTarget.HOME
                when {
                    target == PickerTarget.PIPELINE && viewModel.uiState.value.activePipelineForRun != null ->
                        viewModel.stagePipelineUris(uris)
                    target == PickerTarget.TOOL && viewModel.uiState.value.activeToolWorkspace != null ->
                        viewModel.appendToolUris(uris)
                    else -> viewModel.importUris(uris)
                }
            }

            val quickImportSignal = pendingQuickImportTrigger.value
            LaunchedEffect(quickImportSignal) {
                if (quickImportSignal > 0) {
                    pendingQuickImportTrigger.value = 0
                    pendingPickerTarget = PickerTarget.HOME
                    viewModel.setPendingPreferredTarget(null)
                    safPickerLauncher.launch(arrayOf("*/*"))
                }
            }

            val folderPickerLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.OpenDocumentTree()
            ) { treeUri ->
                if (treeUri != null) {
                    viewModel.appendToolFolder(treeUri)
                }
            }

            val signaturePhotoPickerLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.OpenDocument()
            ) { uri ->
                if (uri != null) {
                    viewModel.importSignaturePhoto(uri)
                }
            }

            val backupImportPickerLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.OpenDocument()
            ) { uri ->
                if (uri != null) {
                    viewModel.importOfflineBackupUri(uri)
                }
            }

            val notificationPermissionLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestPermission()
            ) {
                // Start conversion regardless of grant; WorkManager falls back gracefully if denied.
                viewModel.startActiveConversion()
            }

            val legacyStoragePermissionLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestPermission()
            ) { granted ->
                if (granted) {
                    viewModel.startActiveConversion()
                } else {
                    val s = stringsForLanguage(viewModel.uiState.value.appLanguage)
                    viewModel.showBannerMessage(s.bannerNeedStoragePerm)
                }
            }

            val launchConversionWithPermissions: () -> Unit = {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
                    ContextCompat.checkSelfPermission(
                        this,
                        Manifest.permission.WRITE_EXTERNAL_STORAGE
                    ) != PackageManager.PERMISSION_GRANTED
                ) {
                    legacyStoragePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    ContextCompat.checkSelfPermission(
                        this,
                        Manifest.permission.POST_NOTIFICATIONS
                    ) != PackageManager.PERMISSION_GRANTED &&
                    !userPreferencesRepository.hasRequestedNotificationPermission()
                ) {
                    userPreferencesRepository.markNotificationPermissionRequested()
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    viewModel.startActiveConversion()
                }
            }

            OmniFormatTheme(
                themeMode = themeState.themeMode,
                dynamicColor = themeState.dynamicColorEnabled,
                accentPreset = themeState.accentPreset,
                colorStyle = themeState.colorStyle,
                customAccentEnabled = themeState.customAccentEnabled,
                customAccentArgb = themeState.customAccentArgb,
                duotonePreset = themeState.duotonePreset,
                duotoneSwapped = themeState.duotoneSwapped,
                liquidGlassLevel = themeState.liquidGlassLevel,
                cardCornerRadiusDp = themeState.cornerRadiusDp,
                tileStyle = themeState.tileStyle,
                sliderStyle = themeState.sliderStyle,
                appLanguage = themeState.appLanguage
            ) {
                OmniFormatHomeHost(
                    viewModel = viewModel,
                    onImportClick = {
                        pendingPickerTarget = PickerTarget.HOME
                        viewModel.setPendingPreferredTarget(null)
                        safPickerLauncher.launch(arrayOf("*/*"))
                    },
                    onImportWithMimeTypes = { mimes, preferredTarget ->
                        pendingPickerTarget = PickerTarget.HOME
                        viewModel.setPendingPreferredTarget(preferredTarget)
                        safPickerLauncher.launch(mimes)
                    },
                    onStartConversion = launchConversionWithPermissions,
                    onShareTask = ::shareConvertedTask,
                    onOpenTask = ::openConvertedTask,
                    onPickToolFiles = { mimes ->
                        pendingPickerTarget = PickerTarget.TOOL
                        safPickerLauncher.launch(mimes)
                    },
                    onPickPipelineFiles = { mimes ->
                        pendingPickerTarget = PickerTarget.PIPELINE
                        safPickerLauncher.launch(mimes)
                    },
                    onPickToolFolder = {
                        val initialDocumentsUri = android.provider.DocumentsContract.buildDocumentUri(
                            "com.android.externalstorage.documents",
                            "primary:Documents"
                        )
                        folderPickerLauncher.launch(initialDocumentsUri)
                    },
                    onPickToolSignaturePhoto = {
                        signaturePhotoPickerLauncher.launch(arrayOf("image/*"))
                    },
                    onPickBackupImport = {
                        backupImportPickerLauncher.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
                    }
                )
            }
        }
    }

    @Composable
    private fun OmniFormatHomeHost(
        viewModel: HomeViewModel,
        onImportClick: () -> Unit,
        onImportWithMimeTypes: (Array<String>, com.omniformat.app.domain.model.FileFormat?) -> Unit,
        onStartConversion: () -> Unit,
        onShareTask: (ConversionTask) -> Unit,
        onOpenTask: (ConversionTask) -> Unit,
        onPickToolFiles: (Array<String>) -> Unit,
        onPickPipelineFiles: (Array<String>) -> Unit,
        onPickToolFolder: () -> Unit,
        onPickToolSignaturePhoto: () -> Unit,
        onPickBackupImport: () -> Unit
    ) {
        val uiState by viewModel.uiState.collectAsStateWithLifecycle()
        HomeScreen(
            uiState = uiState,
            activeTasksFlow = viewModel.activeTasks,
            onSelectTab = viewModel::selectTab,
            onImportClick = onImportClick,
            onImportWithMimeTypes = onImportWithMimeTypes,
            onSelectLanguage = viewModel::selectAppLanguage,
            onSelectThemeMode = viewModel::selectThemeMode,
            onToggleDynamicColor = viewModel::toggleDynamicColor,
            onSelectAccentPreset = viewModel::selectAccentPreset,
            onSelectColorStyle = viewModel::selectColorStyle,
            onSelectCustomAccentColor = viewModel::selectCustomAccentColor,
            onSelectDuotonePreset = viewModel::selectDuotonePreset,
            onToggleDuotoneSwap = viewModel::toggleDuotoneSwap,
            onSwitchToSingleColorTheme = viewModel::switchToSingleColorTheme,
            onSwitchToDuotoneTheme = viewModel::switchToDuotoneTheme,
            onSelectLiquidGlassLevel = viewModel::selectLiquidGlassLevel,
            onChangeCornerRadius = viewModel::updateCornerRadius,
            onSelectTileStyle = viewModel::selectTileStyle,
            onSelectSliderStyle = viewModel::selectSliderStyle,
            onSaveOutputSubfolder = viewModel::saveOutputSubfolder,
            onToggleWidgetHideFilename = viewModel::setWidgetHideFilename,
            onClearCache = viewModel::clearCache,
            onClearHistory = viewModel::clearHistoryRecords,
            onSelectTargetFormat = viewModel::selectTargetFormat,
            onSelectExtractArchive = viewModel::selectHomeExtractArchive,
            onChangeCustomOutputName = viewModel::updateHomeCustomOutputName,
            onChangeArchivePassword = viewModel::updateHomeArchivePassword,
            onUpdateHomeImageEditOptions = viewModel::updateHomeImageEditOptions,
            onToggleHomeScannedPdfOcr = viewModel::toggleHomeScannedPdfOcr,
            onSelectHomeOcrScript = viewModel::selectHomeOcrScript,
            onSelectQuality = viewModel::selectQuality,
            onStartConversion = onStartConversion,
            onDismissConfigSheet = viewModel::dismissConfigSheet,
            onExpandQuickShareToFullConfig = viewModel::expandQuickShareToFullConfig,
            onApplyQuickShareRecipe = viewModel::openPendingQuickShareInRecipe,
            onApplyQuickSharePipeline = viewModel::applyQuickSharePipeline,
            onDeleteTask = viewModel::deleteHistoryTask,
            onBatchDeleteTasks = viewModel::deleteHistoryTasks,
            onBatchShareTasks = ::shareConvertedTasksBatch,
            onBatchZipShareTasks = ::zipAndShareConvertedTasksBatch,
            onCancelTask = viewModel::cancelActiveTask,
            onShareTask = onShareTask,
            onOpenTask = onOpenTask,
            onRenameTask = viewModel::renameCompletedTask,
            onRetryTask = viewModel::retryFailedTask,
            onContinueTaskGeneral = viewModel::continueTaskToGeneralConvert,
            onContinueTaskWorkspace = viewModel::continueTaskToWorkspace,
            onContinueTaskPipeline = viewModel::continueTaskToPipeline,
            onInspectTaskFile = viewModel::inspectTaskFile,
            onDismissFileInspection = viewModel::dismissFileInspection,
            onBannerShown = viewModel::clearBannerMessage,
            onOpenToolWorkspace = viewModel::openToolWorkspace,
            onOpenRecipe = viewModel::openRecipe,
            onDeleteRecipe = viewModel::deleteCustomRecipe,
            onSaveWorkspaceAsRecipe = viewModel::saveCurrentWorkspaceAsRecipe,
            onOpenPipeline = viewModel::openPipelineRunner,
            onDeletePipeline = viewModel::deleteCustomPipeline,
            onOpenPipelineBuilder = viewModel::openPipelineBuilder,
            onDismissPipelineBuilder = viewModel::dismissPipelineBuilder,
            onSaveCustomPipeline = viewModel::saveCustomPipeline,
            onDismissPipelineRunner = viewModel::dismissPipelineRunner,
            onPickPipelineFiles = onPickPipelineFiles,
            onRemovePipelineStagedFile = viewModel::removePipelineStagedFile,
            onRunActivePipeline = viewModel::runActivePipeline,
            onOpenBackupExport = viewModel::openBackupExportSheet,
            onDismissBackupExport = viewModel::dismissBackupExportSheet,
            onConfirmBackupExport = viewModel::exportOfflineBackup,
            onPickBackupImport = onPickBackupImport,
            onConfirmBackupPassword = viewModel::confirmEncryptedBackupRestore,
            onDismissBackupPassword = viewModel::dismissBackupPasswordDialog,
            onCloseToolWorkspace = viewModel::closeToolWorkspace,
            onPickToolFiles = onPickToolFiles,
            onPickToolFolder = onPickToolFolder,
            onRemoveToolFile = viewModel::removeToolStagedFile,
            onMoveToolFile = viewModel::moveToolStagedFile,
            onClearToolFiles = viewModel::clearToolStagedFiles,
            onSelectToolTarget = viewModel::selectToolTarget,
            onSelectToolQuality = viewModel::selectToolQuality,
            onChangeToolCustomOutputName = viewModel::updateToolCustomOutputName,
            onChangeToolArchivePassword = viewModel::updateToolArchivePassword,
            onUpdateToolImageEditOptions = viewModel::updateToolImageEditOptions,
            onSelectToolStitchOrientation = viewModel::selectToolStitchOrientation,
            onSelectToolPdfSplitMode = viewModel::selectToolPdfSplitMode,
            onChangeToolPdfSplitRange = viewModel::updateToolPdfSplitRange,
            onChangeToolPdfSplitChunkSize = viewModel::updateToolPdfSplitChunkSize,
            onRotateToolPdfPage = viewModel::rotateToolPdfPage,
            onMoveToolPdfPage = viewModel::moveToolPdfPage,
            onDeleteToolPdfPage = viewModel::deleteToolPdfPage,
            onRestoreAllToolPdfPages = viewModel::restoreAllToolPdfPages,
            onSelectToolPdfUnlockMode = viewModel::selectToolPdfUnlockMode,
            onUpdateToolPdfWatermarkOptions = viewModel::updateToolPdfWatermarkOptions,
            onSelectToolVideoTargetHeight = viewModel::selectToolVideoTargetHeight,
            onChangeToolVideoTargetSizeMb = viewModel::updateToolVideoTargetSizeMb,
            onSelectToolVideoSubtitleBurnIn = viewModel::selectToolVideoSubtitleBurnIn,
            onChangeToolMediaTrimRange = viewModel::updateToolMediaTrimRange,
            onSelectToolMediaTrimAccurate = viewModel::selectToolMediaTrimAccurate,
            onChangeToolAnimatedFps = viewModel::updateToolAnimatedFps,
            onChangeToolAnimatedMaxWidth = viewModel::updateToolAnimatedMaxWidth,
            onChangeToolMediaSpeed = viewModel::updateToolMediaSpeed,
            onChangeToolMediaVolume = viewModel::updateToolMediaVolumePercent,
            onChangeToolAudioFadeIn = viewModel::updateToolAudioFadeInSec,
            onChangeToolAudioFadeOut = viewModel::updateToolAudioFadeOutSec,
            onToggleToolAudioNormalizeLoudness = viewModel::toggleToolAudioNormalizeLoudness,
            onToggleToolAudioDenoise = viewModel::toggleToolAudioDenoise,
            onSelectToolVideoRotation = viewModel::selectToolVideoRotation,
            onSelectToolVideoCropAspect = viewModel::selectToolVideoCropAspect,
            onSelectToolPdfPageNumberFormat = viewModel::selectToolPdfPageNumberFormat,
            onSelectToolPdfPageNumberPosition = viewModel::selectToolPdfPageNumberPosition,
            onChangeToolPdfPageNumberFontSize = viewModel::updateToolPdfPageNumberFontSize,
            onChangeToolPdfPageNumberMarginPt = viewModel::updateToolPdfPageNumberMarginPt,
            onToggleToolPdfPageNumberSkipFirst = viewModel::toggleToolPdfPageNumberSkipFirst,
            onSelectToolImageGridMode = viewModel::selectToolImageGridMode,
            onToggleToolScannedPdfOcr = viewModel::toggleToolScannedPdfOcr,
            onSelectToolOcrScript = viewModel::selectToolOcrScript,
            onSelectToolScanEnhanceMode = viewModel::selectToolScanEnhanceMode,
            onChangeToolScanContrastBoost = viewModel::updateToolScanContrastBoost,
            onUpdateToolScanPerspectiveQuad = viewModel::updateToolScanPerspectiveQuad,
            onSelectToolA4LayoutMode = viewModel::selectToolA4LayoutMode,
            onSelectToolA4MarginPreset = viewModel::selectToolA4MarginPreset,
            onToggleToolA4ShowCutLines = viewModel::toggleToolA4ShowCutLines,
            onChangeToolA4WatermarkText = viewModel::updateToolA4WatermarkText,
            onChangeToolPdfSignPageIndex = viewModel::updateToolPdfSignPageIndex,
            onSelectToolPdfSignScope = viewModel::selectToolPdfSignScope,
            onSelectToolPdfSignDateFormat = viewModel::selectToolPdfSignDateFormat,
            onUpdateToolPdfSignPlacement = viewModel::updateToolPdfSignPlacement,
            onChangeToolPdfSignWidthRatio = viewModel::updateToolPdfSignWidthRatio,
            onToolPdfSignImageSaved = viewModel::setToolPdfSignImagePath,
            onSelectSavedSignature = viewModel::selectSavedSignature,
            onDeleteSavedSignature = viewModel::deleteSavedSignature,
            onPickToolSignaturePhoto = onPickToolSignaturePhoto,
            onSelectToolRedactionStyle = viewModel::selectToolRedactionStyle,
            onSelectToolRedactionToolMode = viewModel::selectToolRedactionToolMode,
            onSelectToolRedactionBrushWidth = viewModel::selectToolRedactionBrushWidth,
            onChangeToolRedactionPageIndex = viewModel::updateToolRedactionPageIndex,
            onAddToolRedactionBox = viewModel::addToolRedactionBox,
            onAddToolRedactionStroke = viewModel::addToolRedactionStroke,
            onUndoToolRedactionOp = viewModel::undoToolRedactionOp,
            onClearToolRedactionPageOps = viewModel::clearToolRedactionPageOps,
            onToggleToolArchiveEntry = viewModel::toggleToolArchiveEntry,
            onSelectAllToolArchiveEntries = viewModel::selectAllToolArchiveEntries,
            onClearAllToolArchiveEntries = viewModel::clearAllToolArchiveEntries,
            onRefreshToolArchiveEntries = viewModel::refreshToolArchiveEntries,
            onPreviewToolArchiveEntry = viewModel::previewToolArchiveEntry,
            onDismissToolArchivePreview = viewModel::dismissToolArchivePreview,
            onStartToolConversion = onStartConversion
        )
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        if ((intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) return

        when (intent.action) {
            OmniShortcutManager.ACTION_QUICK_IMPORT -> {
                intent.action = Intent.ACTION_MAIN
                setIntent(Intent(Intent.ACTION_MAIN))
                viewModel.dismissConfigSheet()
                viewModel.closeToolWorkspace()
                pendingQuickImportTrigger.value += 1
                return
            }
            OmniShortcutManager.ACTION_OPEN_WORKSPACE -> {
                val wsName = intent.getStringExtra(OmniShortcutManager.EXTRA_WORKSPACE_ID)
                intent.action = Intent.ACTION_MAIN
                setIntent(Intent(Intent.ACTION_MAIN))
                viewModel.dismissConfigSheet()
                wsName?.let { raw ->
                    runCatching { ToolWorkspaceId.valueOf(raw) }.getOrNull()?.let { wsId ->
                        viewModel.openToolWorkspace(wsId)
                    }
                }
                return
            }
            OmniShortcutManager.ACTION_OPEN_RECIPE -> {
                val recipeId = intent.getStringExtra(OmniShortcutManager.EXTRA_RECIPE_ID)
                intent.action = Intent.ACTION_MAIN
                setIntent(Intent(Intent.ACTION_MAIN))
                viewModel.dismissConfigSheet()
                if (!recipeId.isNullOrBlank()) {
                    viewModel.openRecipeById(recipeId)
                }
                return
            }
        }

        val sharedUris = uriCacheRepository.extractSharedUris(intent)
        if (sharedUris.isNotEmpty()) {
            // Clear consumed share intent so Activity recreation / Recents relaunch never replays expired URIs.
            intent.action = Intent.ACTION_MAIN
            intent.removeExtra(Intent.EXTRA_STREAM)
            intent.clipData = null
            setIntent(Intent(Intent.ACTION_MAIN))
            viewModel.importUris(sharedUris, fromExternalShare = true, useQuickShareOverlay = true)
        }
    }

    private fun requestHighRefreshRate() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            runCatching {
                val display = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    this.display
                } else {
                    @Suppress("DEPRECATION")
                    windowManager.defaultDisplay
                } ?: return
                val currentMode = display.mode
                val bestMode = display.supportedModes
                    .filter { it.physicalWidth == currentMode.physicalWidth && it.physicalHeight == currentMode.physicalHeight }
                    .maxByOrNull { it.refreshRate }
                    ?: display.supportedModes.maxByOrNull { it.refreshRate }
                if (bestMode != null) {
                    val params = window.attributes
                    params.preferredDisplayModeId = bestMode.modeId
                    params.preferredRefreshRate = bestMode.refreshRate
                    window.attributes = params
                }
            }
        }
    }

    private fun shareConvertedTask(task: ConversionTask) {
        val s = stringsForLanguage(viewModel.uiState.value.appLanguage)
        val uriString = task.outputUriString
        if (uriString.isNullOrBlank()) {
            viewModel.showBannerMessage(s.bannerNoOutputUri)
            return
        }
        val shareIntent = outputWriter.buildShareIntent(uriString, task.targetFormat, task.outputDisplayPath)
        runCatching {
            startActivity(Intent.createChooser(shareIntent, s.bannerShareChooserTitle))
        }.onFailure {
            viewModel.showBannerMessage(s.bannerCannotShare)
        }
    }

    private fun shareConvertedTasksBatch(tasks: List<ConversionTask>) {
        val s = stringsForLanguage(viewModel.uiState.value.appLanguage)
        val intent = outputWriter.buildMultiShareIntent(tasks)
        if (intent == null) {
            viewModel.showBannerMessage(s.bannerNoOutputUri)
            return
        }
        runCatching {
            startActivity(Intent.createChooser(intent, s.bannerShareChooserTitle))
        }.onFailure {
            viewModel.showBannerMessage(s.bannerCannotShare)
        }
    }

    private fun zipAndShareConvertedTasksBatch(tasks: List<ConversionTask>, onDone: () -> Unit) {
        val s = stringsForLanguage(viewModel.uiState.value.appLanguage)
        lifecycleScope.launch {
            try {
                val intent = outputWriter.buildBatchZipShareIntent(tasks)
                if (intent == null) {
                    viewModel.showBannerMessage(s.mediaExtras.historyBatchZipFailed)
                    return@launch
                }
                runCatching {
                    startActivity(Intent.createChooser(intent, s.bannerShareChooserTitle))
                }.onFailure {
                    viewModel.showBannerMessage(s.bannerCannotShare)
                }
            } catch (_: Throwable) {
                viewModel.showBannerMessage(s.mediaExtras.historyBatchZipFailed)
            } finally {
                onDone()
            }
        }
    }

    private fun openConvertedTask(task: ConversionTask) {
        val s = stringsForLanguage(viewModel.uiState.value.appLanguage)
        val folderIntent = outputWriter.buildOpenFolderIntent(
            uriString = task.outputUriString,
            targetFormat = task.targetFormat,
            displayPath = task.outputDisplayPath
        )
        runCatching {
            startActivity(folderIntent)
        }.recoverCatching {
            startActivity(outputWriter.buildDownloadsFallbackIntent())
        }.onFailure {
            viewModel.showBannerMessage(s.bannerNoOpenApp(task.outputDisplayPath))
        }
    }
}
