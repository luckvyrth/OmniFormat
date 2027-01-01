package com.omniformat.app.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.omniformat.app.domain.model.AccentPreset
import com.omniformat.app.domain.model.AppLanguage
import com.omniformat.app.domain.model.ConversionTask
import com.omniformat.app.domain.model.DuotonePreset
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.ImportedFileItem
import com.omniformat.app.domain.model.LiquidGlassLevel
import com.omniformat.app.domain.model.OmniTab
import com.omniformat.app.domain.model.QualityPreset
import com.omniformat.app.domain.model.ThemeMode
import com.omniformat.app.domain.model.ToolWorkspaceId
import com.omniformat.app.domain.model.spec
import com.omniformat.app.ui.components.AboutScreenContent
import com.omniformat.app.ui.components.BeforeAfterCompareDialog
import com.omniformat.app.ui.components.ContinueProcessingSheet
import com.omniformat.app.ui.components.ConversionConfigSheet
import com.omniformat.app.ui.components.FloatingGlassNavBar
import com.omniformat.app.ui.components.FloatingGlassNavRail
import com.omniformat.app.ui.components.FloatingLiquidGlassTopBar
import com.omniformat.app.ui.components.GlassIconButton
import com.omniformat.app.ui.components.HeroImportCard
import com.omniformat.app.ui.components.OmniCard
import com.omniformat.app.ui.components.OmniUiIcons
import com.omniformat.app.ui.components.OmniWindowLayout
import com.omniformat.app.ui.components.SettingsCardsColumn
import com.omniformat.app.ui.components.TabletWorkspaceEmptyPane
import com.omniformat.app.ui.components.TaskRecordCard
import com.omniformat.app.ui.components.liquidPressScale
import com.omniformat.app.ui.components.resolveAdaptiveTileCornerDp
import com.omniformat.app.ui.components.resolveOmniWindowLayout
import com.omniformat.app.ui.components.squircleShape
import com.omniformat.app.ui.theme.LocalOmniColors
import com.omniformat.app.ui.theme.LocalOmniStrings
import com.omniformat.app.ui.tools.ToolWorkspaceContent
import com.omniformat.app.ui.tools.ToolsTabContent

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    uiState: HomeUiState,
    activeTasksFlow: StateFlow<List<ConversionTask>>,
    onSelectTab: (OmniTab) -> Unit,
    onImportClick: () -> Unit,
    onImportWithMimeTypes: (Array<String>, FileFormat?) -> Unit,
    onSelectLanguage: (AppLanguage) -> Unit,
    onSelectThemeMode: (ThemeMode) -> Unit,
    onToggleDynamicColor: (Boolean) -> Unit,
    onSelectAccentPreset: (AccentPreset) -> Unit,
    onSelectColorStyle: (com.omniformat.app.domain.model.ColorStyle) -> Unit = {},
    onSelectCustomAccentColor: (Long) -> Unit,
    onSelectDuotonePreset: (DuotonePreset) -> Unit = {},
    onToggleDuotoneSwap: () -> Unit = {},
    onSwitchToSingleColorTheme: () -> Unit = {},
    onSwitchToDuotoneTheme: () -> Unit = {},
    onSelectLiquidGlassLevel: (LiquidGlassLevel) -> Unit,
    onChangeCornerRadius: (Float) -> Unit,
    onSelectTileStyle: (com.omniformat.app.domain.model.TileStyle) -> Unit = {},
    onSelectSliderStyle: (com.omniformat.app.domain.model.SliderStyle) -> Unit = {},
    onSaveOutputSubfolder: (String) -> Unit,
    onToggleWidgetHideFilename: (Boolean) -> Unit = {},
    onClearCache: () -> Unit,
    onClearHistory: () -> Unit,
    onSelectTargetFormat: (FileFormat) -> Unit,
    onSelectExtractArchive: (Boolean) -> Unit,
    onChangeCustomOutputName: (String) -> Unit,
    onChangeArchivePassword: (String) -> Unit = {},
    onUpdateHomeImageEditOptions: ((com.omniformat.app.domain.model.ImageEditOptions) -> com.omniformat.app.domain.model.ImageEditOptions) -> Unit,
    onToggleHomeScannedPdfOcr: (Boolean) -> Unit = {},
    onSelectHomeOcrScript: (com.omniformat.app.domain.model.OcrScript) -> Unit = {},
    onSelectQuality: (QualityPreset) -> Unit,
    onStartConversion: () -> Unit,
    onDismissConfigSheet: () -> Unit,
    onExpandQuickShareToFullConfig: () -> Unit = {},
    onApplyQuickShareRecipe: (com.omniformat.app.domain.model.ConversionRecipe) -> Unit = {},
    onApplyQuickSharePipeline: (com.omniformat.app.domain.model.ConversionPipeline) -> Unit = {},
    onDeleteTask: (String) -> Unit,
    onBatchDeleteTasks: (Set<String>) -> Unit = {},
    onBatchShareTasks: (List<ConversionTask>) -> Unit = {},
    onBatchZipShareTasks: (List<ConversionTask>, () -> Unit) -> Unit = { _, done -> done() },
    onCancelTask: (ConversionTask) -> Unit,
    onShareTask: (ConversionTask) -> Unit,
    onOpenTask: (ConversionTask) -> Unit,
    onRenameTask: (ConversionTask, String) -> Unit,
    onRetryTask: (ConversionTask) -> Unit = {},
    onContinueTaskGeneral: (ConversionTask) -> Unit = {},
    onContinueTaskWorkspace: (ConversionTask, ToolWorkspaceId) -> Unit = { _, _ -> },
    onContinueTaskPipeline: (ConversionTask, com.omniformat.app.domain.model.ConversionPipeline) -> Unit = { _, _ -> },
    onInspectTaskFile: (ConversionTask) -> Unit = {},
    onDismissFileInspection: () -> Unit = {},
    onBannerShown: () -> Unit,
    onOpenToolWorkspace: (ToolWorkspaceId) -> Unit,
    onOpenRecipe: (com.omniformat.app.domain.model.ConversionRecipe) -> Unit = {},
    onDeleteRecipe: (String) -> Unit = {},
    onSaveWorkspaceAsRecipe: (String) -> Unit = {},
    onOpenPipeline: (com.omniformat.app.domain.model.ConversionPipeline) -> Unit = {},
    onDeletePipeline: (String) -> Unit = {},
    onOpenPipelineBuilder: (com.omniformat.app.domain.model.ConversionPipeline?, Boolean) -> Unit = { _, _ -> },
    onDismissPipelineBuilder: () -> Unit = {},
    onSaveCustomPipeline: (com.omniformat.app.domain.model.ConversionPipeline) -> Unit = {},
    onDismissPipelineRunner: () -> Unit = {},
    onPickPipelineFiles: (Array<String>) -> Unit = {},
    onRemovePipelineStagedFile: (Int) -> Unit = {},
    onRunActivePipeline: (String, String, String) -> Unit = { _, _, _ -> },
    onOpenBackupExport: () -> Unit = {},
    onDismissBackupExport: () -> Unit = {},
    onConfirmBackupExport: (String, Boolean) -> Unit = { _, _ -> },
    onPickBackupImport: () -> Unit = {},
    onConfirmBackupPassword: (String) -> Unit = {},
    onDismissBackupPassword: () -> Unit = {},
    onCloseToolWorkspace: () -> Unit,
    onPickToolFiles: (Array<String>) -> Unit,
    onPickToolFolder: () -> Unit,
    onRemoveToolFile: (String) -> Unit,
    onMoveToolFile: (Int, Int) -> Unit,
    onClearToolFiles: () -> Unit,
    onSelectToolTarget: (FileFormat) -> Unit,
    onSelectToolQuality: (QualityPreset) -> Unit,
    onChangeToolCustomOutputName: (String) -> Unit,
    onChangeToolArchivePassword: (String) -> Unit = {},
    onUpdateToolImageEditOptions: ((com.omniformat.app.domain.model.ImageEditOptions) -> com.omniformat.app.domain.model.ImageEditOptions) -> Unit,
    onSelectToolStitchOrientation: (com.omniformat.app.domain.model.StitchOrientation) -> Unit,
    onSelectToolPdfSplitMode: (Boolean) -> Unit,
    onChangeToolPdfSplitRange: (String) -> Unit,
    onChangeToolPdfSplitChunkSize: (Int) -> Unit,
    onRotateToolPdfPage: (Int) -> Unit = {},
    onMoveToolPdfPage: (Int, Int) -> Unit = { _, _ -> },
    onDeleteToolPdfPage: (Int) -> Unit = {},
    onRestoreAllToolPdfPages: () -> Unit = {},
    onSelectToolPdfUnlockMode: (Boolean) -> Unit = {},
    onUpdateToolPdfWatermarkOptions: ((com.omniformat.app.domain.model.PdfWatermarkOptions) -> com.omniformat.app.domain.model.PdfWatermarkOptions) -> Unit = {},
    onSelectToolVideoTargetHeight: (Int) -> Unit = {},
    onChangeToolVideoTargetSizeMb: (Float) -> Unit = {},
    onSelectToolVideoSubtitleBurnIn: (Boolean) -> Unit = {},
    onChangeToolMediaTrimRange: (Long, Long) -> Unit = { _, _ -> },
    onSelectToolMediaTrimAccurate: (Boolean) -> Unit = {},
    onChangeToolAnimatedFps: (Int) -> Unit = {},
    onChangeToolAnimatedMaxWidth: (Int) -> Unit = {},
    onChangeToolMediaSpeed: (Float) -> Unit = {},
    onChangeToolMediaVolume: (Int) -> Unit = {},
    onChangeToolAudioFadeIn: (Float) -> Unit = {},
    onChangeToolAudioFadeOut: (Float) -> Unit = {},
    onToggleToolAudioNormalizeLoudness: (Boolean) -> Unit = {},
    onToggleToolAudioDenoise: (Boolean) -> Unit = {},
    onSelectToolVideoRotation: (com.omniformat.app.domain.model.VideoRotationOption) -> Unit = {},
    onSelectToolVideoCropAspect: (com.omniformat.app.domain.model.VideoCropAspect) -> Unit = {},
    onSelectToolPdfPageNumberFormat: (com.omniformat.app.domain.model.PdfPageNumberFormat) -> Unit = {},
    onSelectToolPdfPageNumberPosition: (com.omniformat.app.domain.model.PdfPageNumberPosition) -> Unit = {},
    onChangeToolPdfPageNumberFontSize: (Float) -> Unit = {},
    onChangeToolPdfPageNumberMarginPt: (Float) -> Unit = {},
    onToggleToolPdfPageNumberSkipFirst: (Boolean) -> Unit = {},
    onSelectToolImageGridMode: (com.omniformat.app.domain.model.ImageGridMode) -> Unit = {},
    onToggleToolScannedPdfOcr: (Boolean) -> Unit = {},
    onSelectToolOcrScript: (com.omniformat.app.domain.model.OcrScript) -> Unit = {},
    onSelectToolScanEnhanceMode: (com.omniformat.app.domain.model.ScanEnhanceMode) -> Unit = {},
    onChangeToolScanContrastBoost: (Float) -> Unit = {},
    onUpdateToolScanPerspectiveQuad: (com.omniformat.app.domain.model.PerspectiveQuad) -> Unit = {},
    onSelectToolA4LayoutMode: (com.omniformat.app.domain.model.A4LayoutMode) -> Unit = {},
    onSelectToolA4MarginPreset: (com.omniformat.app.domain.model.A4MarginPreset) -> Unit = {},
    onToggleToolA4ShowCutLines: (Boolean) -> Unit = {},
    onChangeToolA4WatermarkText: (String) -> Unit = {},
    onChangeToolPdfSignPageIndex: (Int) -> Unit = {},
    onSelectToolPdfSignScope: (com.omniformat.app.domain.model.PdfSignPageScope) -> Unit = {},
    onSelectToolPdfSignDateFormat: (com.omniformat.app.domain.model.PdfSignDateFormat) -> Unit = {},
    onUpdateToolPdfSignPlacement: (Float, Float) -> Unit = { _, _ -> },
    onChangeToolPdfSignWidthRatio: (Float) -> Unit = {},
    onToolPdfSignImageSaved: (String) -> Unit = {},
    onSelectSavedSignature: (String) -> Unit = {},
    onDeleteSavedSignature: (String) -> Unit = {},
    onPickToolSignaturePhoto: () -> Unit = {},
    onSelectToolRedactionStyle: (com.omniformat.app.domain.model.RedactionStyle) -> Unit = {},
    onSelectToolRedactionToolMode: (com.omniformat.app.domain.model.RedactionToolMode) -> Unit = {},
    onSelectToolRedactionBrushWidth: (Float) -> Unit = {},
    onChangeToolRedactionPageIndex: (Int) -> Unit = {},
    onAddToolRedactionBox: (com.omniformat.app.domain.model.RedactionBox) -> Unit = {},
    onAddToolRedactionStroke: (com.omniformat.app.domain.model.RedactionStroke) -> Unit = {},
    onUndoToolRedactionOp: () -> Unit = {},
    onClearToolRedactionPageOps: (Int) -> Unit = {},
    onToggleToolArchiveEntry: (String) -> Unit = {},
    onSelectAllToolArchiveEntries: () -> Unit = {},
    onClearAllToolArchiveEntries: () -> Unit = {},
    onRefreshToolArchiveEntries: () -> Unit = {},
    onPreviewToolArchiveEntry: (String) -> Unit = {},
    onDismissToolArchivePreview: () -> Unit = {},
    onStartToolConversion: () -> Unit
) {
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    val haptic = LocalHapticFeedback.current
    val configuration = LocalConfiguration.current
    val windowLayout = remember(configuration.screenWidthDp) {
        resolveOmniWindowLayout(configuration.screenWidthDp.toFloat())
    }
    val isExpandedTablet = windowLayout == OmniWindowLayout.EXPANDED
    val isMediumFoldable = windowLayout == OmniWindowLayout.MEDIUM
    val adaptiveCategoryColumns = remember(windowLayout) {
        com.omniformat.app.ui.components.resolveAdaptiveCategoryColumns(windowLayout)
    }
    val snackbarHostState = remember { SnackbarHostState() }
    val activeTool = uiState.activeToolWorkspace
    val isToolVisible = activeTool != null && (!isExpandedTablet || uiState.selectedTab == OmniTab.TOOLS)
    val topContentPadding = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 74.dp
    // Hoist per-tab scroll states & Tools sub-tab state outside AnimatedContent so entering/leaving
    // any Level-2 workspace or switching tabs preserves exact tab, group, search & scroll position.
    val homeListState = rememberLazyListState()
    val toolsListState = rememberLazyListState()
    val settingsListState = rememberLazyListState()
    val aboutListState = rememberLazyListState()
    var toolsTopTabIdx by rememberSaveable { mutableIntStateOf(0) }
    var toolsWorkflowGroupIdx by rememberSaveable { mutableIntStateOf(0) }
    var toolsSearchQuery by rememberSaveable { mutableStateOf("") }
    var toolsMatrixCategoryIdx by rememberSaveable { mutableIntStateOf(0) }
    var showAboutPage by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(uiState.selectedTab, activeTool) {
        if (uiState.selectedTab != OmniTab.SETTINGS || activeTool != null) {
            showAboutPage = false
        }
    }
    val isAboutVisible = showAboutPage && uiState.selectedTab == OmniTab.SETTINGS && !isToolVisible
    val activeListState = when {
        isAboutVisible -> aboutListState
        uiState.selectedTab == OmniTab.HOME -> homeListState
        uiState.selectedTab == OmniTab.TOOLS -> toolsListState
        else -> settingsListState
    }
    val isTopBarScrolled by remember(activeTool, isExpandedTablet, isAboutVisible, activeListState) {
        derivedStateOf {
            (!isExpandedTablet && activeTool != null) ||
                activeListState.firstVisibleItemIndex > 0 ||
                activeListState.firstVisibleItemScrollOffset > 20
        }
    }
    val backdropLayer = rememberGraphicsLayer()
    val enableRealBackdropBlur = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S &&
        omniColors.liquidGlassLevel != LiquidGlassLevel.NONE
    val renameTargetTask = remember { mutableStateOf<ConversionTask?>(null) }
    val renameDraft = remember { mutableStateOf("") }
    val previewOcrTask = remember { mutableStateOf<ConversionTask?>(null) }
    val previewOcrText = remember { mutableStateOf<String?>(null) }
    val previewOcrTruncated = remember { mutableStateOf(false) }
    val previewOcrLoading = remember { mutableStateOf(false) }
    val compareImageTask = remember { mutableStateOf<ConversionTask?>(null) }
    val continueTargetTask = remember { mutableStateOf<ConversionTask?>(null) }
    val appContext = LocalContext.current
    val uiScope = rememberCoroutineScope()
    val openOcrPreviewDialog: (ConversionTask) -> Unit = remember(appContext) {
        { taskToPreview ->
            previewOcrTask.value = taskToPreview
            previewOcrText.value = null
            previewOcrTruncated.value = false
            previewOcrLoading.value = true
            uiScope.launch {
                val (loadedText, truncated) = withContext(Dispatchers.IO) {
                    readPreviewTextSafely(appContext, taskToPreview.outputUriString)
                }
                if (previewOcrTask.value?.id == taskToPreview.id) {
                    previewOcrText.value = loadedText
                    previewOcrTruncated.value = truncated
                    previewOcrLoading.value = false
                }
            }
        }
    }
    val openRenameDialog: (ConversionTask) -> Unit = remember {
        { taskToRename ->
            val currentDisplayName = taskToRename.outputDisplayPath.substringAfterLast('/')
            val actualExt = resolveActualOutputExtension(currentDisplayName, taskToRename.targetFormat.extension)
            renameDraft.value = when {
                taskToRename.outputBaseName.isNotBlank() -> taskToRename.outputBaseName
                actualExt.isNotBlank() && currentDisplayName.endsWith(".$actualExt", ignoreCase = true) ->
                    currentDisplayName.dropLast(actualExt.length + 1)
                else -> taskToRename.sourceName.substringBeforeLast('.', taskToRename.sourceName)
            }
            renameTargetTask.value = taskToRename
        }
    }

    // Freeze exiting tool workspace state in a non-state holder so updating it during composition
    // never triggers an extra redundant recomposition frame.
    val lastToolSnapshot = remember { SnapshotHolder<ToolWorkspaceSnapshot?>(null) }
    val currentToolSnapshot = if (activeTool != null) {
        ToolWorkspaceSnapshot(
            toolId = activeTool,
            stagedFiles = uiState.toolStagedFiles,
            availableTargets = uiState.toolAvailableTargets,
            selectedTarget = uiState.toolSelectedTarget,
            selectedQuality = uiState.toolSelectedQuality,
            customOutputName = uiState.toolCustomOutputName,
            archivePassword = uiState.toolArchivePassword,
            imageEditOptions = uiState.toolImageEditOptions,
            stitchOrientation = uiState.toolStitchOrientation,
            pdfPageCount = uiState.toolPdfPageCount,
            pdfSplitByChunks = uiState.toolPdfSplitByChunks,
            pdfSplitRange = uiState.toolPdfSplitRange,
            pdfSplitChunkSize = uiState.toolPdfSplitChunkSize,
            pdfPagePlan = uiState.toolPdfPagePlan,
            pdfUnlockMode = uiState.toolPdfUnlockMode,
            pdfWatermarkOptions = uiState.toolPdfWatermarkOptions,
            videoTargetHeight = uiState.toolVideoTargetHeight,
            videoTargetSizeMb = uiState.toolVideoTargetSizeMb,
            videoSubtitleBurnIn = uiState.toolVideoSubtitleBurnIn,
            mediaDurationMs = uiState.toolMediaDurationMs,
            mediaTrimStartMs = uiState.toolMediaTrimStartMs,
            mediaTrimEndMs = uiState.toolMediaTrimEndMs,
            mediaTrimAccurate = uiState.toolMediaTrimAccurate,
            animatedFps = uiState.toolAnimatedFps,
            animatedMaxWidth = uiState.toolAnimatedMaxWidth,
            mediaSpeed = uiState.toolMediaSpeed,
            mediaVolumePercent = uiState.toolMediaVolumePercent,
            audioFadeInSec = uiState.toolAudioFadeInSec,
            audioFadeOutSec = uiState.toolAudioFadeOutSec,
            audioNormalizeLoudness = uiState.toolAudioNormalizeLoudness,
            audioDenoise = uiState.toolAudioDenoise,
            videoRotation = uiState.toolVideoRotation,
            videoCropAspect = uiState.toolVideoCropAspect,
            pdfPageNumberFormat = uiState.toolPdfPageNumberFormat,
            pdfPageNumberPosition = uiState.toolPdfPageNumberPosition,
            pdfPageNumberFontSize = uiState.toolPdfPageNumberFontSize,
            pdfPageNumberMarginPt = uiState.toolPdfPageNumberMarginPt,
            pdfPageNumberSkipFirst = uiState.toolPdfPageNumberSkipFirst,
            imageGridMode = uiState.toolImageGridMode,
            enableScannedPdfOcr = uiState.toolEnableScannedPdfOcr,
            ocrScript = uiState.toolOcrScript,
            scanEnhanceMode = uiState.toolScanEnhanceMode,
            scanContrastBoost = uiState.toolScanContrastBoost,
            scanPerspectiveQuad = uiState.toolScanPerspectiveQuad,
            a4LayoutMode = uiState.toolA4LayoutMode,
            a4MarginPreset = uiState.toolA4MarginPreset,
            a4ShowCutLines = uiState.toolA4ShowCutLines,
            a4WatermarkText = uiState.toolA4WatermarkText,
            pdfSignImagePath = uiState.toolPdfSignImagePath,
            savedSignatures = uiState.savedSignatures,
            pdfSignPageIndex = uiState.toolPdfSignPageIndex,
            pdfSignPageScope = uiState.toolPdfSignPageScope,
            pdfSignDateFormat = uiState.toolPdfSignDateFormat,
            pdfSignCenterXRatio = uiState.toolPdfSignCenterXRatio,
            pdfSignCenterYRatio = uiState.toolPdfSignCenterYRatio,
            pdfSignWidthRatio = uiState.toolPdfSignWidthRatio,
            redactionStyle = uiState.toolRedactionStyle,
            redactionToolMode = uiState.toolRedactionToolMode,
            redactionBrushWidth = uiState.toolRedactionBrushWidth,
            redactionOps = uiState.toolRedactionOps,
            redactionPageIndex = uiState.toolRedactionPageIndex,
            privacyReports = uiState.toolPrivacyReports,
            privacyInspecting = uiState.toolPrivacyInspecting,
            archiveEntries = uiState.toolArchiveEntries,
            archiveSelectedPaths = uiState.toolArchiveSelectedPaths,
            archiveBrowserLoading = uiState.toolArchiveBrowserLoading,
            archiveBrowserError = uiState.toolArchiveBrowserError,
            archivePreview = uiState.toolArchivePreview,
            archivePreviewLoading = uiState.toolArchivePreviewLoading,
            isImporting = uiState.isToolImporting
        ).also { lastToolSnapshot.value = it }
    } else {
        null
    }

    BackHandler(enabled = uiState.showPipelineBuilder) {
        onDismissPipelineBuilder()
    }
    BackHandler(enabled = uiState.activePipelineForRun != null && !uiState.showPipelineBuilder) {
        onDismissPipelineRunner()
    }
    BackHandler(enabled = isAboutVisible && !uiState.showPipelineBuilder && uiState.activePipelineForRun == null) {
        showAboutPage = false
    }
    BackHandler(enabled = isToolVisible && !uiState.showPipelineBuilder && uiState.activePipelineForRun == null) {
        onCloseToolWorkspace()
    }
    BackHandler(
        enabled = !isToolVisible &&
            !isAboutVisible &&
            !uiState.showPipelineBuilder &&
            uiState.activePipelineForRun == null &&
            uiState.selectedTab != OmniTab.HOME
    ) {
        onSelectTab(OmniTab.HOME)
    }

    LaunchedEffect(uiState.bannerEvent?.id) {
        val event = uiState.bannerEvent ?: return@LaunchedEffect
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        snackbarHostState.showSnackbar(event.message)
        onBannerShown()
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets(0, 0, 0, 0)
        ) { _ ->
            val bgColor = MaterialTheme.colorScheme.background
            val primaryGlow = MaterialTheme.colorScheme.primary
            val canvasAmbientBrush = remember(bgColor, primaryGlow, omniColors.isDark, omniColors.isDuotoneTheme, omniColors.isMonochromeStyle) {
                when {
                    omniColors.isDuotoneTheme || omniColors.isMonochromeStyle -> Brush.verticalGradient(
                        listOf(Color.Transparent, Color.Transparent)
                    )
                    omniColors.isDark -> Brush.verticalGradient(
                        colorStops = arrayOf(
                            0.0f to primaryGlow.copy(alpha = 0.09f),
                            0.24f to Color.Transparent
                        )
                    )
                    else -> Brush.verticalGradient(
                        colorStops = arrayOf(
                            0.0f to primaryGlow.copy(alpha = 0.03f),
                            0.20f to Color.Transparent
                        )
                    )
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if (enableRealBackdropBlur) {
                            Modifier.drawWithContent {
                                backdropLayer.record {
                                    drawRect(color = bgColor)
                                    this@drawWithContent.drawContent()
                                }
                                drawLayer(backdropLayer)
                            }
                        } else {
                            Modifier
                        }
                    )
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(bgColor)
                        .background(canvasAmbientBrush)
                ) {
                    if (isExpandedTablet) {
                        Spacer(modifier = Modifier.width(94.dp))
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    ) {
                AnimatedContent(
                    targetState = Triple(
                        if (isExpandedTablet) null else activeTool,
                        isAboutVisible,
                        uiState.selectedTab
                    ),
                    modifier = Modifier
                        .fillMaxSize()
                        .background(bgColor),
                transitionSpec = {
                    val enteringSub = (targetState.first != null && initialState.first == null) ||
                        (targetState.second && !initialState.second)
                    val leavingSub = (targetState.first == null && initialState.first != null) ||
                        (!targetState.second && initialState.second)
                    when {
                        enteringSub -> {
                            val transform = slideInHorizontally(
                                animationSpec = tween(250, easing = FastOutSlowInEasing)
                            ) { it } togetherWith slideOutHorizontally(
                                animationSpec = tween(250, easing = FastOutSlowInEasing)
                            ) { -it / 4 }
                            transform.targetContentZIndex = 1f
                            transform.using(SizeTransform(clip = false))
                        }
                        leavingSub -> {
                            val transform = slideInHorizontally(
                                animationSpec = tween(250, easing = FastOutSlowInEasing)
                            ) { -it / 4 } togetherWith slideOutHorizontally(
                                animationSpec = tween(250, easing = FastOutSlowInEasing)
                            ) { it }
                            transform.targetContentZIndex = -1f
                            transform.using(SizeTransform(clip = false))
                        }
                        else -> (fadeIn(tween(180)) togetherWith fadeOut(tween(140)))
                            .using(SizeTransform(clip = false))
                    }
                },
                label = "omni_tab_content"
            ) { (workspaceTool, showingAbout, tab) ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(bgColor)
                        .background(canvasAmbientBrush)
                ) {
                if (showingAbout) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.TopCenter
                    ) {
                        Box(
                            modifier = if (isExpandedTablet || isMediumFoldable) {
                                Modifier.fillMaxHeight().widthIn(max = 760.dp)
                            } else {
                                Modifier.fillMaxSize()
                            }
                        ) {
                            AboutScreenContent(
                                topContentPadding = topContentPadding,
                                listState = aboutListState,
                                onShowMessage = { msg ->
                                    uiScope.launch {
                                        snackbarHostState.showSnackbar(msg)
                                    }
                                }
                            )
                        }
                    }
                } else if (workspaceTool != null) {
                    val snap = if (currentToolSnapshot != null && currentToolSnapshot.toolId == workspaceTool) {
                        currentToolSnapshot
                    } else {
                        lastToolSnapshot.value?.takeIf { it.toolId == workspaceTool }
                            ?: ToolWorkspaceSnapshot(
                                toolId = workspaceTool,
                                stagedFiles = uiState.toolStagedFiles,
                                availableTargets = uiState.toolAvailableTargets,
                                selectedTarget = uiState.toolSelectedTarget,
                                selectedQuality = uiState.toolSelectedQuality,
                                customOutputName = uiState.toolCustomOutputName,
                                archivePassword = uiState.toolArchivePassword,
                                imageEditOptions = uiState.toolImageEditOptions,
                                stitchOrientation = uiState.toolStitchOrientation,
                                pdfPageCount = uiState.toolPdfPageCount,
                                pdfSplitByChunks = uiState.toolPdfSplitByChunks,
                                pdfSplitRange = uiState.toolPdfSplitRange,
                                pdfSplitChunkSize = uiState.toolPdfSplitChunkSize,
                                pdfPagePlan = uiState.toolPdfPagePlan,
                                pdfUnlockMode = uiState.toolPdfUnlockMode,
                                pdfWatermarkOptions = uiState.toolPdfWatermarkOptions,
                                videoTargetHeight = uiState.toolVideoTargetHeight,
                                videoTargetSizeMb = uiState.toolVideoTargetSizeMb,
                                videoSubtitleBurnIn = uiState.toolVideoSubtitleBurnIn,
                                mediaDurationMs = uiState.toolMediaDurationMs,
                                mediaTrimStartMs = uiState.toolMediaTrimStartMs,
                                mediaTrimEndMs = uiState.toolMediaTrimEndMs,
                                mediaTrimAccurate = uiState.toolMediaTrimAccurate,
                                animatedFps = uiState.toolAnimatedFps,
                                animatedMaxWidth = uiState.toolAnimatedMaxWidth,
                                mediaSpeed = uiState.toolMediaSpeed,
                                mediaVolumePercent = uiState.toolMediaVolumePercent,
                                audioFadeInSec = uiState.toolAudioFadeInSec,
                                audioFadeOutSec = uiState.toolAudioFadeOutSec,
                                audioNormalizeLoudness = uiState.toolAudioNormalizeLoudness,
                                audioDenoise = uiState.toolAudioDenoise,
                                videoRotation = uiState.toolVideoRotation,
                                videoCropAspect = uiState.toolVideoCropAspect,
                                pdfPageNumberFormat = uiState.toolPdfPageNumberFormat,
                                pdfPageNumberPosition = uiState.toolPdfPageNumberPosition,
                                pdfPageNumberFontSize = uiState.toolPdfPageNumberFontSize,
                                pdfPageNumberMarginPt = uiState.toolPdfPageNumberMarginPt,
                                pdfPageNumberSkipFirst = uiState.toolPdfPageNumberSkipFirst,
                                imageGridMode = uiState.toolImageGridMode,
                                enableScannedPdfOcr = uiState.toolEnableScannedPdfOcr,
                                ocrScript = uiState.toolOcrScript,
                                scanEnhanceMode = uiState.toolScanEnhanceMode,
                                scanContrastBoost = uiState.toolScanContrastBoost,
                                scanPerspectiveQuad = uiState.toolScanPerspectiveQuad,
                                a4LayoutMode = uiState.toolA4LayoutMode,
                                a4MarginPreset = uiState.toolA4MarginPreset,
                                a4ShowCutLines = uiState.toolA4ShowCutLines,
                                a4WatermarkText = uiState.toolA4WatermarkText,
                                pdfSignImagePath = uiState.toolPdfSignImagePath,
                                savedSignatures = uiState.savedSignatures,
                                pdfSignPageIndex = uiState.toolPdfSignPageIndex,
                                pdfSignPageScope = uiState.toolPdfSignPageScope,
                                pdfSignDateFormat = uiState.toolPdfSignDateFormat,
                                pdfSignCenterXRatio = uiState.toolPdfSignCenterXRatio,
                                pdfSignCenterYRatio = uiState.toolPdfSignCenterYRatio,
                                pdfSignWidthRatio = uiState.toolPdfSignWidthRatio,
                                isImporting = uiState.isToolImporting
                            )
                    }
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.TopCenter
                    ) {
                        Box(
                            modifier = if (isMediumFoldable) {
                                Modifier.fillMaxHeight().widthIn(max = 760.dp)
                            } else {
                                Modifier.fillMaxSize()
                            }
                        ) {
                            ToolWorkspaceContent(
                                toolId = snap.toolId,
                                stagedFiles = snap.stagedFiles,
                                availableTargets = snap.availableTargets,
                                selectedTarget = snap.selectedTarget,
                                selectedQuality = snap.selectedQuality,
                                customOutputName = snap.customOutputName,
                                imageEditOptions = snap.imageEditOptions,
                                stitchOrientation = snap.stitchOrientation,
                                pdfPageCount = snap.pdfPageCount,
                                pdfSplitByChunks = snap.pdfSplitByChunks,
                                pdfSplitRange = snap.pdfSplitRange,
                                pdfSplitChunkSize = snap.pdfSplitChunkSize,
                                pdfPagePlan = snap.pdfPagePlan,
                                pdfUnlockMode = snap.pdfUnlockMode,
                                pdfWatermarkOptions = snap.pdfWatermarkOptions,
                                videoTargetHeight = snap.videoTargetHeight,
                                videoTargetSizeMb = snap.videoTargetSizeMb,
                                videoSubtitleBurnIn = snap.videoSubtitleBurnIn,
                                mediaDurationMs = snap.mediaDurationMs,
                                mediaTrimStartMs = snap.mediaTrimStartMs,
                                mediaTrimEndMs = snap.mediaTrimEndMs,
                                mediaTrimAccurate = snap.mediaTrimAccurate,
                                animatedFps = snap.animatedFps,
                                animatedMaxWidth = snap.animatedMaxWidth,
                                mediaSpeed = snap.mediaSpeed,
                                mediaVolumePercent = snap.mediaVolumePercent,
                                audioFadeInSec = snap.audioFadeInSec,
                                audioFadeOutSec = snap.audioFadeOutSec,
                                audioNormalizeLoudness = snap.audioNormalizeLoudness,
                                audioDenoise = snap.audioDenoise,
                                videoRotation = snap.videoRotation,
                                videoCropAspect = snap.videoCropAspect,
                                pdfPageNumberFormat = snap.pdfPageNumberFormat,
                                pdfPageNumberPosition = snap.pdfPageNumberPosition,
                                pdfPageNumberFontSize = snap.pdfPageNumberFontSize,
                                pdfPageNumberMarginPt = snap.pdfPageNumberMarginPt,
                                pdfPageNumberSkipFirst = snap.pdfPageNumberSkipFirst,
                                imageGridMode = snap.imageGridMode,
                                enableScannedPdfOcr = snap.enableScannedPdfOcr,
                                ocrScript = snap.ocrScript,
                                scanEnhanceMode = snap.scanEnhanceMode,
                                scanContrastBoost = snap.scanContrastBoost,
                                scanPerspectiveQuad = snap.scanPerspectiveQuad,
                                a4LayoutMode = snap.a4LayoutMode,
                                a4MarginPreset = snap.a4MarginPreset,
                                a4ShowCutLines = snap.a4ShowCutLines,
                                a4WatermarkText = snap.a4WatermarkText,
                                pdfSignImagePath = snap.pdfSignImagePath,
                                savedSignatures = snap.savedSignatures,
                                pdfSignPageIndex = snap.pdfSignPageIndex,
                                pdfSignPageScope = snap.pdfSignPageScope,
                                pdfSignDateFormat = snap.pdfSignDateFormat,
                                pdfSignCenterXRatio = snap.pdfSignCenterXRatio,
                                pdfSignCenterYRatio = snap.pdfSignCenterYRatio,
                                pdfSignWidthRatio = snap.pdfSignWidthRatio,
                                redactionStyle = snap.redactionStyle,
                                redactionToolMode = snap.redactionToolMode,
                                redactionBrushWidth = snap.redactionBrushWidth,
                                redactionOps = snap.redactionOps,
                                redactionPageIndex = snap.redactionPageIndex,
                                privacyReports = snap.privacyReports,
                                privacyInspecting = snap.privacyInspecting,
                                archiveEntries = snap.archiveEntries,
                                archiveSelectedPaths = snap.archiveSelectedPaths,
                                archiveBrowserLoading = snap.archiveBrowserLoading,
                                archiveBrowserError = snap.archiveBrowserError,
                                archivePreview = snap.archivePreview,
                                archivePreviewLoading = snap.archivePreviewLoading,
                                isImporting = snap.isImporting,
                                onPickFiles = onPickToolFiles,
                                onPickFolder = onPickToolFolder,
                                onRemoveFile = onRemoveToolFile,
                                onMoveFile = onMoveToolFile,
                                onClearFiles = onClearToolFiles,
                                onSelectTarget = onSelectToolTarget,
                                onSelectQuality = onSelectToolQuality,
                                onChangeCustomOutputName = onChangeToolCustomOutputName,
                                archivePassword = snap.archivePassword,
                                onChangeArchivePassword = onChangeToolArchivePassword,
                                onUpdateImageEditOptions = onUpdateToolImageEditOptions,
                                onSelectStitchOrientation = onSelectToolStitchOrientation,
                                onSelectPdfSplitMode = onSelectToolPdfSplitMode,
                                onChangePdfSplitRange = onChangeToolPdfSplitRange,
                                onChangePdfSplitChunkSize = onChangeToolPdfSplitChunkSize,
                                onRotatePdfPage = onRotateToolPdfPage,
                                onMovePdfPage = onMoveToolPdfPage,
                                onDeletePdfPage = onDeleteToolPdfPage,
                                onRestoreAllPdfPages = onRestoreAllToolPdfPages,
                                onSelectPdfUnlockMode = onSelectToolPdfUnlockMode,
                                onUpdatePdfWatermarkOptions = onUpdateToolPdfWatermarkOptions,
                                onSelectVideoTargetHeight = onSelectToolVideoTargetHeight,
                                onChangeVideoTargetSizeMb = onChangeToolVideoTargetSizeMb,
                                onSelectVideoSubtitleBurnIn = onSelectToolVideoSubtitleBurnIn,
                                onChangeMediaTrimRange = onChangeToolMediaTrimRange,
                                onSelectMediaTrimAccurate = onSelectToolMediaTrimAccurate,
                                onChangeAnimatedFps = onChangeToolAnimatedFps,
                                onChangeAnimatedMaxWidth = onChangeToolAnimatedMaxWidth,
                                onChangeMediaSpeed = onChangeToolMediaSpeed,
                                onChangeMediaVolume = onChangeToolMediaVolume,
                                onChangeAudioFadeIn = onChangeToolAudioFadeIn,
                                onChangeAudioFadeOut = onChangeToolAudioFadeOut,
                                onToggleAudioNormalizeLoudness = onToggleToolAudioNormalizeLoudness,
                                onToggleAudioDenoise = onToggleToolAudioDenoise,
                                onSelectVideoRotation = onSelectToolVideoRotation,
                                onSelectVideoCropAspect = onSelectToolVideoCropAspect,
                                onSelectPdfPageNumberFormat = onSelectToolPdfPageNumberFormat,
                                onSelectPdfPageNumberPosition = onSelectToolPdfPageNumberPosition,
                                onChangePdfPageNumberFontSize = onChangeToolPdfPageNumberFontSize,
                                onChangePdfPageNumberMarginPt = onChangeToolPdfPageNumberMarginPt,
                                onTogglePdfPageNumberSkipFirst = onToggleToolPdfPageNumberSkipFirst,
                                onSelectImageGridMode = onSelectToolImageGridMode,
                                onToggleScannedPdfOcr = onToggleToolScannedPdfOcr,
                                onSelectOcrScript = onSelectToolOcrScript,
                                onSelectScanEnhanceMode = onSelectToolScanEnhanceMode,
                                onChangeScanContrastBoost = onChangeToolScanContrastBoost,
                                onUpdateScanPerspectiveQuad = onUpdateToolScanPerspectiveQuad,
                                onSelectA4LayoutMode = onSelectToolA4LayoutMode,
                                onSelectA4MarginPreset = onSelectToolA4MarginPreset,
                                onToggleA4ShowCutLines = onToggleToolA4ShowCutLines,
                                onChangeA4WatermarkText = onChangeToolA4WatermarkText,
                                onChangePdfSignPageIndex = onChangeToolPdfSignPageIndex,
                                onSelectPdfSignScope = onSelectToolPdfSignScope,
                                onSelectPdfSignDateFormat = onSelectToolPdfSignDateFormat,
                                onUpdatePdfSignPlacement = onUpdateToolPdfSignPlacement,
                                onChangePdfSignWidthRatio = onChangeToolPdfSignWidthRatio,
                                onPdfSignImageSaved = onToolPdfSignImageSaved,
                                onSelectSavedSignature = onSelectSavedSignature,
                                onDeleteSavedSignature = onDeleteSavedSignature,
                                onPickSignaturePhoto = onPickToolSignaturePhoto,
                                onSelectRedactionStyle = onSelectToolRedactionStyle,
                                onSelectRedactionToolMode = onSelectToolRedactionToolMode,
                                onSelectRedactionBrushWidth = onSelectToolRedactionBrushWidth,
                                onChangeRedactionPageIndex = onChangeToolRedactionPageIndex,
                                onAddRedactionBox = onAddToolRedactionBox,
                                onAddRedactionStroke = onAddToolRedactionStroke,
                                onUndoRedactionOp = onUndoToolRedactionOp,
                                onClearRedactionPageOps = onClearToolRedactionPageOps,
                                onToggleArchiveEntry = onToggleToolArchiveEntry,
                                onSelectAllArchiveEntries = onSelectAllToolArchiveEntries,
                                onClearAllArchiveEntries = onClearAllToolArchiveEntries,
                                onRefreshArchiveEntries = onRefreshToolArchiveEntries,
                                onPreviewArchiveEntry = onPreviewToolArchiveEntry,
                                onDismissArchivePreview = onDismissToolArchivePreview,
                                onSaveAsRecipe = onSaveWorkspaceAsRecipe,
                                onStartConversion = onStartToolConversion,
                                topContentPadding = topContentPadding
                            )
                        }
                    }
                } else when (tab) {
                    OmniTab.HOME -> {
                        if (isExpandedTablet) {
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 20.dp),
                                horizontalArrangement = Arrangement.spacedBy(20.dp)
                            ) {
                                Column(
                                    modifier = Modifier
                                        .weight(0.42f)
                                        .fillMaxHeight()
                                        .verticalScroll(rememberScrollState())
                                        .navigationBarsPadding()
                                        .padding(top = topContentPadding, bottom = 20.dp)
                                ) {
                                    HeroImportCard(
                                        onImportClick = onImportClick,
                                        onCategoryClick = { mimes -> onImportWithMimeTypes(mimes, null) }
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .weight(0.58f)
                                        .fillMaxHeight()
                                ) {
                                    HomeTabListContent(
                                        activeTasksFlow = activeTasksFlow,
                                        recentTasks = uiState.recentTasks,
                                        isImporting = uiState.isImporting,
                                        topContentPadding = topContentPadding,
                                        listState = homeListState,
                                        onImportClick = onImportClick,
                                        onImportWithMimeTypes = onImportWithMimeTypes,
                                        onClearHistory = onClearHistory,
                                        onDeleteTask = onDeleteTask,
                                        onBatchDeleteTasks = onBatchDeleteTasks,
                                        onBatchShareTasks = onBatchShareTasks,
                                        onBatchZipShareTasks = onBatchZipShareTasks,
                                        onCancelTask = onCancelTask,
                                        onShareTask = onShareTask,
                                        onOpenTask = onOpenTask,
                                        onRenameTask = openRenameDialog,
                                        onPreviewOcrText = openOcrPreviewDialog,
                                        onCompareImages = { compareImageTask.value = it },
                                        onRetryTask = onRetryTask,
                                        onContinueTask = { continueTargetTask.value = it },
                                        onInspectFile = onInspectTaskFile,
                                        showHeroCardInList = false,
                                        horizontalPadding = 0.dp,
                                        hasBottomNav = false
                                    )
                                }
                            }
                        } else {
                            Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = Alignment.TopCenter
                            ) {
                                Box(
                                    modifier = if (isMediumFoldable) {
                                        Modifier.fillMaxHeight().widthIn(max = 700.dp)
                                    } else {
                                        Modifier.fillMaxSize()
                                    }
                                ) {
                                    HomeTabListContent(
                                        activeTasksFlow = activeTasksFlow,
                                        recentTasks = uiState.recentTasks,
                                        isImporting = uiState.isImporting,
                                        topContentPadding = topContentPadding,
                                        listState = homeListState,
                                        onImportClick = onImportClick,
                                        onImportWithMimeTypes = onImportWithMimeTypes,
                                        onClearHistory = onClearHistory,
                                        onDeleteTask = onDeleteTask,
                                        onBatchDeleteTasks = onBatchDeleteTasks,
                                        onBatchShareTasks = onBatchShareTasks,
                                        onBatchZipShareTasks = onBatchZipShareTasks,
                                        onCancelTask = onCancelTask,
                                        onShareTask = onShareTask,
                                        onOpenTask = onOpenTask,
                                        onRenameTask = openRenameDialog,
                                        onPreviewOcrText = openOcrPreviewDialog,
                                        onCompareImages = { compareImageTask.value = it },
                                        onRetryTask = onRetryTask,
                                        onContinueTask = { continueTargetTask.value = it },
                                        onInspectFile = onInspectTaskFile
                                    )
                                }
                            }
                        }
                    }

                    OmniTab.TOOLS -> {
                        if (isExpandedTablet) {
                            Row(modifier = Modifier.fillMaxSize()) {
                                Box(
                                    modifier = Modifier
                                        .weight(0.45f)
                                        .fillMaxHeight()
                                ) {
                                    ToolsTabContent(
                                        onOpenToolWorkspace = onOpenToolWorkspace,
                                        recipes = uiState.recipes,
                                        onOpenRecipe = onOpenRecipe,
                                        onDeleteRecipe = onDeleteRecipe,
                                        pipelines = uiState.pipelines,
                                        onOpenPipeline = onOpenPipeline,
                                        onCreatePipeline = { onOpenPipelineBuilder(null, false) },
                                        selectedTopTabIdx = toolsTopTabIdx,
                                        onSelectTopTabIdx = { toolsTopTabIdx = it },
                                        selectedWorkflowGroupIdx = toolsWorkflowGroupIdx,
                                        onSelectWorkflowGroupIdx = { toolsWorkflowGroupIdx = it },
                                        searchQuery = toolsSearchQuery,
                                        onSearchQueryChange = { toolsSearchQuery = it },
                                        selectedMatrixCategoryIdx = toolsMatrixCategoryIdx,
                                        onSelectMatrixCategoryIdx = { toolsMatrixCategoryIdx = it },
                                        selectedToolId = activeTool,
                                        categoryColumns = adaptiveCategoryColumns,
                                        hasBottomNav = false,
                                        topContentPadding = topContentPadding,
                                        listState = toolsListState
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .width(0.67.dp)
                                        .fillMaxHeight()
                                        .padding(top = topContentPadding)
                                        .background(omniColors.hairlineDivider)
                                )
                                Box(
                                    modifier = Modifier
                                        .weight(0.55f)
                                        .fillMaxHeight()
                                ) {
                                    val tabletSnap = currentToolSnapshot
                                    if (tabletSnap != null) {
                                        key(tabletSnap.toolId) {
                                            ToolWorkspaceContent(
                                                toolId = tabletSnap.toolId,
                                                stagedFiles = tabletSnap.stagedFiles,
                                                availableTargets = tabletSnap.availableTargets,
                                                selectedTarget = tabletSnap.selectedTarget,
                                                selectedQuality = tabletSnap.selectedQuality,
                                                customOutputName = tabletSnap.customOutputName,
                                                imageEditOptions = tabletSnap.imageEditOptions,
                                                stitchOrientation = tabletSnap.stitchOrientation,
                                                pdfPageCount = tabletSnap.pdfPageCount,
                                                pdfSplitByChunks = tabletSnap.pdfSplitByChunks,
                                                pdfSplitRange = tabletSnap.pdfSplitRange,
                                                pdfSplitChunkSize = tabletSnap.pdfSplitChunkSize,
                                                pdfPagePlan = tabletSnap.pdfPagePlan,
                                                pdfUnlockMode = tabletSnap.pdfUnlockMode,
                                                pdfWatermarkOptions = tabletSnap.pdfWatermarkOptions,
                                                videoTargetHeight = tabletSnap.videoTargetHeight,
                                                videoTargetSizeMb = tabletSnap.videoTargetSizeMb,
                                                videoSubtitleBurnIn = tabletSnap.videoSubtitleBurnIn,
                                                mediaDurationMs = tabletSnap.mediaDurationMs,
                                                mediaTrimStartMs = tabletSnap.mediaTrimStartMs,
                                                mediaTrimEndMs = tabletSnap.mediaTrimEndMs,
                                                mediaTrimAccurate = tabletSnap.mediaTrimAccurate,
                                                animatedFps = tabletSnap.animatedFps,
                                                animatedMaxWidth = tabletSnap.animatedMaxWidth,
                                                mediaSpeed = tabletSnap.mediaSpeed,
                                                mediaVolumePercent = tabletSnap.mediaVolumePercent,
                                                audioFadeInSec = tabletSnap.audioFadeInSec,
                                                audioFadeOutSec = tabletSnap.audioFadeOutSec,
                                                audioNormalizeLoudness = tabletSnap.audioNormalizeLoudness,
                                                audioDenoise = tabletSnap.audioDenoise,
                                                videoRotation = tabletSnap.videoRotation,
                                                videoCropAspect = tabletSnap.videoCropAspect,
                                                pdfPageNumberFormat = tabletSnap.pdfPageNumberFormat,
                                                pdfPageNumberPosition = tabletSnap.pdfPageNumberPosition,
                                                pdfPageNumberFontSize = tabletSnap.pdfPageNumberFontSize,
                                                pdfPageNumberMarginPt = tabletSnap.pdfPageNumberMarginPt,
                                                pdfPageNumberSkipFirst = tabletSnap.pdfPageNumberSkipFirst,
                                                imageGridMode = tabletSnap.imageGridMode,
                                                enableScannedPdfOcr = tabletSnap.enableScannedPdfOcr,
                                                ocrScript = tabletSnap.ocrScript,
                                                scanEnhanceMode = tabletSnap.scanEnhanceMode,
                                                scanContrastBoost = tabletSnap.scanContrastBoost,
                                                scanPerspectiveQuad = tabletSnap.scanPerspectiveQuad,
                                                a4LayoutMode = tabletSnap.a4LayoutMode,
                                                a4MarginPreset = tabletSnap.a4MarginPreset,
                                                a4ShowCutLines = tabletSnap.a4ShowCutLines,
                                                a4WatermarkText = tabletSnap.a4WatermarkText,
                                                pdfSignImagePath = tabletSnap.pdfSignImagePath,
                                                savedSignatures = tabletSnap.savedSignatures,
                                                pdfSignPageIndex = tabletSnap.pdfSignPageIndex,
                                                pdfSignPageScope = tabletSnap.pdfSignPageScope,
                                                pdfSignDateFormat = tabletSnap.pdfSignDateFormat,
                                                pdfSignCenterXRatio = tabletSnap.pdfSignCenterXRatio,
                                                pdfSignCenterYRatio = tabletSnap.pdfSignCenterYRatio,
                                                pdfSignWidthRatio = tabletSnap.pdfSignWidthRatio,
                                                redactionStyle = tabletSnap.redactionStyle,
                                                redactionToolMode = tabletSnap.redactionToolMode,
                                                redactionBrushWidth = tabletSnap.redactionBrushWidth,
                                                redactionOps = tabletSnap.redactionOps,
                                                redactionPageIndex = tabletSnap.redactionPageIndex,
                                                privacyReports = tabletSnap.privacyReports,
                                                privacyInspecting = tabletSnap.privacyInspecting,
                                                archiveEntries = tabletSnap.archiveEntries,
                                                archiveSelectedPaths = tabletSnap.archiveSelectedPaths,
                                                archiveBrowserLoading = tabletSnap.archiveBrowserLoading,
                                                archiveBrowserError = tabletSnap.archiveBrowserError,
                                                archivePreview = tabletSnap.archivePreview,
                                                archivePreviewLoading = tabletSnap.archivePreviewLoading,
                                                isImporting = tabletSnap.isImporting,
                                                onPickFiles = onPickToolFiles,
                                                onPickFolder = onPickToolFolder,
                                                onRemoveFile = onRemoveToolFile,
                                                onMoveFile = onMoveToolFile,
                                                onClearFiles = onClearToolFiles,
                                                onSelectTarget = onSelectToolTarget,
                                                onSelectQuality = onSelectToolQuality,
                                                onChangeCustomOutputName = onChangeToolCustomOutputName,
                                                archivePassword = tabletSnap.archivePassword,
                                                onChangeArchivePassword = onChangeToolArchivePassword,
                                                onUpdateImageEditOptions = onUpdateToolImageEditOptions,
                                                onSelectStitchOrientation = onSelectToolStitchOrientation,
                                                onSelectPdfSplitMode = onSelectToolPdfSplitMode,
                                                onChangePdfSplitRange = onChangeToolPdfSplitRange,
                                                onChangePdfSplitChunkSize = onChangeToolPdfSplitChunkSize,
                                                onRotatePdfPage = onRotateToolPdfPage,
                                                onMovePdfPage = onMoveToolPdfPage,
                                                onDeletePdfPage = onDeleteToolPdfPage,
                                                onRestoreAllPdfPages = onRestoreAllToolPdfPages,
                                                onSelectPdfUnlockMode = onSelectToolPdfUnlockMode,
                                                onUpdatePdfWatermarkOptions = onUpdateToolPdfWatermarkOptions,
                                                onSelectVideoTargetHeight = onSelectToolVideoTargetHeight,
                                                onChangeVideoTargetSizeMb = onChangeToolVideoTargetSizeMb,
                                                onSelectVideoSubtitleBurnIn = onSelectToolVideoSubtitleBurnIn,
                                                onChangeMediaTrimRange = onChangeToolMediaTrimRange,
                                                onSelectMediaTrimAccurate = onSelectToolMediaTrimAccurate,
                                                onChangeAnimatedFps = onChangeToolAnimatedFps,
                                                onChangeAnimatedMaxWidth = onChangeToolAnimatedMaxWidth,
                                                onChangeMediaSpeed = onChangeToolMediaSpeed,
                                                onChangeMediaVolume = onChangeToolMediaVolume,
                                                onChangeAudioFadeIn = onChangeToolAudioFadeIn,
                                                onChangeAudioFadeOut = onChangeToolAudioFadeOut,
                                                onToggleAudioNormalizeLoudness = onToggleToolAudioNormalizeLoudness,
                                                onToggleAudioDenoise = onToggleToolAudioDenoise,
                                                onSelectVideoRotation = onSelectToolVideoRotation,
                                                onSelectVideoCropAspect = onSelectToolVideoCropAspect,
                                                onSelectPdfPageNumberFormat = onSelectToolPdfPageNumberFormat,
                                                onSelectPdfPageNumberPosition = onSelectToolPdfPageNumberPosition,
                                                onChangePdfPageNumberFontSize = onChangeToolPdfPageNumberFontSize,
                                                onChangePdfPageNumberMarginPt = onChangeToolPdfPageNumberMarginPt,
                                                onTogglePdfPageNumberSkipFirst = onToggleToolPdfPageNumberSkipFirst,
                                                onSelectImageGridMode = onSelectToolImageGridMode,
                                                onToggleScannedPdfOcr = onToggleToolScannedPdfOcr,
                                                onSelectOcrScript = onSelectToolOcrScript,
                                                onSelectScanEnhanceMode = onSelectToolScanEnhanceMode,
                                                onChangeScanContrastBoost = onChangeToolScanContrastBoost,
                                                onUpdateScanPerspectiveQuad = onUpdateToolScanPerspectiveQuad,
                                                onSelectA4LayoutMode = onSelectToolA4LayoutMode,
                                                onSelectA4MarginPreset = onSelectToolA4MarginPreset,
                                                onToggleA4ShowCutLines = onToggleToolA4ShowCutLines,
                                                onChangeA4WatermarkText = onChangeToolA4WatermarkText,
                                                onChangePdfSignPageIndex = onChangeToolPdfSignPageIndex,
                                                onSelectPdfSignScope = onSelectToolPdfSignScope,
                                                onSelectPdfSignDateFormat = onSelectToolPdfSignDateFormat,
                                                onUpdatePdfSignPlacement = onUpdateToolPdfSignPlacement,
                                                onChangePdfSignWidthRatio = onChangeToolPdfSignWidthRatio,
                                                onPdfSignImageSaved = onToolPdfSignImageSaved,
                                                onSelectSavedSignature = onSelectSavedSignature,
                                                onDeleteSavedSignature = onDeleteSavedSignature,
                                                onPickSignaturePhoto = onPickToolSignaturePhoto,
                                                onSelectRedactionStyle = onSelectToolRedactionStyle,
                                                onSelectRedactionToolMode = onSelectToolRedactionToolMode,
                                                onSelectRedactionBrushWidth = onSelectToolRedactionBrushWidth,
                                                onChangeRedactionPageIndex = onChangeToolRedactionPageIndex,
                                                onAddRedactionBox = onAddToolRedactionBox,
                                                onAddRedactionStroke = onAddToolRedactionStroke,
                                                onUndoRedactionOp = onUndoToolRedactionOp,
                                                onClearRedactionPageOps = onClearToolRedactionPageOps,
                                                onToggleArchiveEntry = onToggleToolArchiveEntry,
                                                onSelectAllArchiveEntries = onSelectAllToolArchiveEntries,
                                                onClearAllArchiveEntries = onClearAllToolArchiveEntries,
                                                onRefreshArchiveEntries = onRefreshToolArchiveEntries,
                                                onPreviewArchiveEntry = onPreviewToolArchiveEntry,
                                                onDismissArchivePreview = onDismissToolArchivePreview,
                                                onSaveAsRecipe = onSaveWorkspaceAsRecipe,
                                                onStartConversion = onStartToolConversion,
                                                topContentPadding = topContentPadding
                                            )
                                        }
                                    } else {
                                        TabletWorkspaceEmptyPane(
                                            modifier = Modifier.padding(top = topContentPadding)
                                        )
                                    }
                                }
                            }
                        } else {
                            Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = Alignment.TopCenter
                            ) {
                                Box(
                                    modifier = if (isMediumFoldable) {
                                        Modifier.fillMaxHeight().widthIn(max = 760.dp)
                                    } else {
                                        Modifier.fillMaxSize()
                                    }
                                ) {
                                    ToolsTabContent(
                                        onOpenToolWorkspace = onOpenToolWorkspace,
                                        recipes = uiState.recipes,
                                        onOpenRecipe = onOpenRecipe,
                                        onDeleteRecipe = onDeleteRecipe,
                                        pipelines = uiState.pipelines,
                                        onOpenPipeline = onOpenPipeline,
                                        onCreatePipeline = { onOpenPipelineBuilder(null, false) },
                                        selectedTopTabIdx = toolsTopTabIdx,
                                        onSelectTopTabIdx = { toolsTopTabIdx = it },
                                        selectedWorkflowGroupIdx = toolsWorkflowGroupIdx,
                                        onSelectWorkflowGroupIdx = { toolsWorkflowGroupIdx = it },
                                        searchQuery = toolsSearchQuery,
                                        onSearchQueryChange = { toolsSearchQuery = it },
                                        selectedMatrixCategoryIdx = toolsMatrixCategoryIdx,
                                        onSelectMatrixCategoryIdx = { toolsMatrixCategoryIdx = it },
                                        categoryColumns = adaptiveCategoryColumns,
                                        topContentPadding = topContentPadding,
                                        listState = toolsListState
                                    )
                                }
                            }
                        }
                    }

                    OmniTab.SETTINGS -> {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.TopCenter
                        ) {
                            Box(
                                modifier = if (isExpandedTablet || isMediumFoldable) {
                                    Modifier.fillMaxHeight().widthIn(max = 760.dp)
                                } else {
                                    Modifier.fillMaxSize()
                                }
                            ) {
                                SettingsCardsColumn(
                                    appLanguage = uiState.appLanguage,
                                    onSelectLanguage = onSelectLanguage,
                                    themeMode = uiState.themeMode,
                                    onSelectThemeMode = onSelectThemeMode,
                                    dynamicColorEnabled = uiState.dynamicColorEnabled,
                                    onToggleDynamicColor = onToggleDynamicColor,
                                    accentPreset = uiState.accentPreset,
                                    onSelectAccentPreset = onSelectAccentPreset,
                                    colorStyle = uiState.colorStyle,
                                    onSelectColorStyle = onSelectColorStyle,
                                    customAccentEnabled = uiState.customAccentEnabled,
                                    customAccentArgb = uiState.customAccentArgb,
                                    hasSavedCustomAccent = uiState.hasSavedCustomAccent,
                                    onSelectCustomAccentColor = onSelectCustomAccentColor,
                                    duotonePreset = uiState.duotonePreset,
                                    duotoneSwapped = uiState.duotoneSwapped,
                                    duotoneSwappedPresets = uiState.duotoneSwappedPresets,
                                    onSelectDuotonePreset = onSelectDuotonePreset,
                                    onToggleDuotoneSwap = onToggleDuotoneSwap,
                                    onSwitchToSingleColorTheme = onSwitchToSingleColorTheme,
                                    onSwitchToDuotoneTheme = onSwitchToDuotoneTheme,
                                    liquidGlassLevel = uiState.liquidGlassLevel,
                                    onSelectLiquidGlassLevel = onSelectLiquidGlassLevel,
                                    cornerRadiusDp = uiState.cornerRadiusDp,
                                    onChangeCornerRadius = onChangeCornerRadius,
                                    tileStyle = uiState.tileStyle,
                                    onSelectTileStyle = onSelectTileStyle,
                                    sliderStyle = uiState.sliderStyle,
                                    onSelectSliderStyle = onSelectSliderStyle,
                                    outputSubfolder = uiState.outputSubfolder,
                                    onSaveOutputSubfolder = onSaveOutputSubfolder,
                                    cacheSizeText = uiState.cacheSizeText,
                                    onClearCache = onClearCache,
                                    recentTasksCount = uiState.recentTasks.size,
                                    onClearHistory = onClearHistory,
                                    lifetimeConvertedCount = uiState.lifetimeConvertedCount,
                                    lifetimeSavedBytes = uiState.lifetimeSavedBytes,
                                    onOpenBackupExport = onOpenBackupExport,
                                    onPickBackupImport = onPickBackupImport,
                                    onOpenAbout = { showAboutPage = true },
                                    widgetHideFilename = uiState.widgetHideFilename,
                                    onToggleWidgetHideFilename = onToggleWidgetHideFilename,
                                    topContentPadding = topContentPadding,
                                    listState = settingsListState
                                )
                            }
                        }
                    }
                }
                }
            }
            }
            }
            }
        }

        val topTitle = when {
            isAboutVisible -> strings.mediaExtras.settingsAboutTitle
            activeTool != null && (!isExpandedTablet || uiState.selectedTab == OmniTab.TOOLS) ->
                activeTool.spec().titleProvider(strings)
            else -> when (uiState.selectedTab) {
                OmniTab.HOME -> "OmniFormat"
                OmniTab.TOOLS -> strings.tabTools
                OmniTab.SETTINGS -> strings.tabSettings
            }
        }
        val showSubPageBack = isAboutVisible || (activeTool != null && !isExpandedTablet)
        FloatingLiquidGlassTopBar(
            title = topTitle,
            isSecondaryTitle = showSubPageBack,
            showBackButton = showSubPageBack,
            backDescription = strings.navBackDesc,
            onBackClick = {
                if (isAboutVisible) showAboutPage = false else onCloseToolWorkspace()
            },
            backdropLayer = if (enableRealBackdropBlur) backdropLayer else null,
            isScrolled = isTopBarScrolled,
            startContentPadding = if (isExpandedTablet) 114.dp else 20.dp,
            modifier = Modifier.align(Alignment.TopCenter),
            trailingContent = if (!isToolVisible && !isAboutVisible && uiState.selectedTab == OmniTab.HOME) {
                {
                    GlassIconButton(
                        icon = OmniUiIcons.CleaningServices,
                        contentDescription = strings.navClearCacheDesc,
                        backdropLayer = if (enableRealBackdropBlur) backdropLayer else null,
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onClearCache()
                        }
                    )
                }
            } else {
                null
            }
        )

        if (isExpandedTablet) {
            FloatingGlassNavRail(
                selectedTab = uiState.selectedTab,
                onSelectTab = onSelectTab,
                backdropLayer = if (enableRealBackdropBlur) backdropLayer else null,
                modifier = Modifier.align(Alignment.CenterStart)
            )
        } else {
            AnimatedVisibility(
                visible = activeTool == null && !isAboutVisible && uiState.activePipelineForRun == null && !uiState.showPipelineBuilder,
                enter = slideInVertically(tween(220)) { it } + fadeIn(tween(180)),
                exit = slideOutVertically(tween(180)) { it } + fadeOut(tween(140)),
                modifier = Modifier.align(Alignment.BottomCenter)
            ) {
                FloatingGlassNavBar(
                    selectedTab = uiState.selectedTab,
                    onSelectTab = onSelectTab,
                    backdropLayer = if (enableRealBackdropBlur) backdropLayer else null
                )
            }
        }

        val activePipe = uiState.activePipelineForRun
        AnimatedVisibility(
            visible = activePipe != null && !uiState.showPipelineBuilder,
            enter = slideInHorizontally(tween(240, easing = FastOutSlowInEasing)) { it } + fadeIn(tween(180)),
            exit = slideOutHorizontally(tween(200, easing = FastOutSlowInEasing)) { it } + fadeOut(tween(140)),
            modifier = Modifier.fillMaxSize()
        ) {
            if (activePipe != null) {
                com.omniformat.app.ui.components.PipelineRunnerScreen(
                    pipeline = activePipe,
                    stagedFiles = uiState.pipelineStagedFiles,
                    onPickFiles = onPickPipelineFiles,
                    onRemoveFile = onRemovePipelineStagedFile,
                    onRunPipeline = onRunActivePipeline,
                    onEditPipeline = { onOpenPipelineBuilder(activePipe, false) },
                    onForkPipeline = { onOpenPipelineBuilder(activePipe, true) },
                    onDeletePipeline = { onDeletePipeline(activePipe.id) },
                    onBack = onDismissPipelineRunner
                )
            }
        }

        AnimatedVisibility(
            visible = uiState.showPipelineBuilder,
            enter = slideInHorizontally(tween(240, easing = FastOutSlowInEasing)) { it } + fadeIn(tween(180)),
            exit = slideOutHorizontally(tween(200, easing = FastOutSlowInEasing)) { it } + fadeOut(tween(140)),
            modifier = Modifier.fillMaxSize()
        ) {
            com.omniformat.app.ui.components.PipelineEditorScreen(
                initialPipeline = uiState.editingPipeline,
                isForking = uiState.isForkingPipeline,
                onSavePipeline = onSaveCustomPipeline,
                onBack = onDismissPipelineBuilder
            )
        }

        // Top-most toast banner host so feedback stays visible across ALL screens including Level-2 Flows
        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(
                    start = if (isExpandedTablet && uiState.activePipelineForRun == null && !uiState.showPipelineBuilder) 114.dp else 20.dp,
                    end = 20.dp,
                    bottom = when {
                        uiState.activePipelineForRun != null -> 88.dp
                        uiState.showPipelineBuilder -> 24.dp
                        isExpandedTablet -> if (isToolVisible) 84.dp else 20.dp
                        isAboutVisible -> 24.dp
                        activeTool == null -> 92.dp
                        else -> 84.dp
                    }
                )
        ) { data ->
            val toastShape = squircleShape(omniColors.cardCornerRadiusDp.coerceAtLeast(22f))
            Surface(
                shape = toastShape,
                color = if (omniColors.isDark || omniColors.isDuotoneTheme) omniColors.sheetCardBackground else Color.White.copy(alpha = 0.96f),
                contentColor = MaterialTheme.colorScheme.onSurface,
                border = BorderStroke(0.9.dp, omniColors.sheetBorderTop),
                shadowElevation = 6.dp,
                tonalElevation = 0.dp,
                modifier = if (isExpandedTablet) {
                    Modifier.widthIn(max = 520.dp).fillMaxWidth()
                } else {
                    Modifier.fillMaxWidth()
                }
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = OmniUiIcons.Check,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = data.visuals.message,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }

    if (uiState.showQuickShareSheet) {
        com.omniformat.app.ui.components.QuickShareOverlaySheet(
            importedFiles = uiState.pendingImportFiles,
            availableTargets = uiState.availableTargetFormats,
            selectedTarget = uiState.selectedTargetFormat,
            extractArchiveSelected = uiState.extractArchiveSelected,
            recipes = uiState.recipes,
            pipelines = uiState.pipelines,
            onSelectTarget = onSelectTargetFormat,
            onSelectExtractArchive = onSelectExtractArchive,
            onStartQuickConvert = onStartConversion,
            onApplyRecipe = onApplyQuickShareRecipe,
            onApplyPipeline = onApplyQuickSharePipeline,
            onExpandFullConfig = onExpandQuickShareToFullConfig,
            onDismiss = onDismissConfigSheet
        )
    }

    if (uiState.showBackupExportSheet) {
        com.omniformat.app.ui.components.OfflineBackupExportSheet(
            isBusy = uiState.isBackupBusy,
            onConfirmExport = onConfirmBackupExport,
            onDismiss = onDismissBackupExport
        )
    }

    if (uiState.pendingBackupRestorePath != null) {
        com.omniformat.app.ui.components.OfflineBackupPasswordDialog(
            errorMessage = uiState.backupPasswordError,
            isBusy = uiState.isBackupBusy,
            onConfirmPassword = onConfirmBackupPassword,
            onDismiss = onDismissBackupPassword
        )
    }

    if (uiState.showConfigSheet) {
        ConversionConfigSheet(
            importedFiles = uiState.pendingImportFiles,
            availableTargets = uiState.availableTargetFormats,
            selectedTarget = uiState.selectedTargetFormat,
            extractArchiveSelected = uiState.extractArchiveSelected,
            customOutputName = uiState.customOutputName,
            archivePassword = uiState.homeArchivePassword,
            imageEditOptions = uiState.homeImageEditOptions,
            enableScannedPdfOcr = uiState.homeEnableScannedPdfOcr,
            ocrScript = uiState.homeOcrScript,
            selectedQuality = uiState.selectedQuality,
            onSelectTarget = onSelectTargetFormat,
            onSelectExtractArchive = onSelectExtractArchive,
            onChangeCustomOutputName = onChangeCustomOutputName,
            onChangeArchivePassword = onChangeArchivePassword,
            onUpdateImageEditOptions = onUpdateHomeImageEditOptions,
            onToggleScannedPdfOcr = onToggleHomeScannedPdfOcr,
            onSelectOcrScript = onSelectHomeOcrScript,
            onSelectQuality = onSelectQuality,
            onStartConversion = onStartConversion,
            onDismiss = onDismissConfigSheet
        )
    }

    val pendingRenameTask = renameTargetTask.value
    val activeCompareTask = compareImageTask.value
    if (activeCompareTask != null) {
        BeforeAfterCompareDialog(
            task = activeCompareTask,
            onDismiss = { compareImageTask.value = null }
        )
    }
    uiState.activeInspectionReport?.let { inspectionReport ->
        com.omniformat.app.ui.components.FileInspectionDialog(
            report = inspectionReport,
            onDismiss = onDismissFileInspection
        )
    }
    if (pendingRenameTask != null) {
        val actualExt = resolveActualOutputExtension(
            pendingRenameTask.outputDisplayPath.substringAfterLast('/'),
            pendingRenameTask.targetFormat.extension
        )
        val inputShape = remember(omniColors.cardCornerRadiusDp) {
            com.omniformat.app.ui.components.squircleShape(
                resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, ratio = 0.62f, minDp = 8f, maxDp = 16f)
            )
        }
        AlertDialog(
            onDismissRequest = { renameTargetTask.value = null },
            containerColor = omniColors.sheetCardBackground,
            shape = com.omniformat.app.ui.components.squircleShape(omniColors.cardCornerRadiusDp),
            title = { Text(strings.renameDialogTitle) },
            text = {
                OutlinedTextField(
                    value = renameDraft.value,
                    onValueChange = { renameDraft.value = it },
                    label = { Text(strings.renameInputLabel) },
                    singleLine = true,
                    shape = inputShape,
                    suffix = if (actualExt.isNotBlank()) ({ Text(".$actualExt") }) else null,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    enabled = renameDraft.value.trim().isNotEmpty(),
                    onClick = {
                        onRenameTask(pendingRenameTask, renameDraft.value)
                        renameTargetTask.value = null
                    }
                ) {
                    Text(strings.customColorConfirm)
                }
            },
            dismissButton = {
                TextButton(onClick = { renameTargetTask.value = null }) {
                    Text(strings.customColorCancel)
                }
            }
        )
    }

    val activePreviewTask = previewOcrTask.value
    if (activePreviewTask != null) {
        val previewBoxShape = remember(omniColors.cardCornerRadiusDp) {
            com.omniformat.app.ui.components.squircleShape(
                resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, ratio = 0.56f, minDp = 8f, maxDp = 16f)
            )
        }
        AlertDialog(
            onDismissRequest = { previewOcrTask.value = null },
            containerColor = omniColors.sheetCardBackground,
            shape = com.omniformat.app.ui.components.squircleShape(omniColors.cardCornerRadiusDp),
            title = { Text(strings.ocr.ocrPreviewTitle) },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (previewOcrLoading.value) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(120.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.4.dp)
                        }
                    } else {
                        val contentText = previewOcrText.value
                        if (contentText == null) {
                            Text(
                                text = strings.ocr.ocrPreviewReadFailed,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(260.dp)
                                    .clip(previewBoxShape)
                                    .background(omniColors.secondaryCardBackground.copy(alpha = 0.65f))
                                    .border(0.6.dp, omniColors.hairlineDivider, previewBoxShape)
                                    .verticalScroll(rememberScrollState())
                                    .padding(12.dp)
                            ) {
                                SelectionContainer {
                                    Text(
                                        text = contentText,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                            if (previewOcrTruncated.value) {
                                Text(
                                    text = strings.ocr.ocrPreviewTruncatedNote,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                val copyText = previewOcrText.value
                TextButton(
                    enabled = !previewOcrLoading.value && !copyText.isNullOrEmpty(),
                    onClick = {
                        if (!copyText.isNullOrEmpty()) {
                            val cm = appContext.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                            cm?.setPrimaryClip(android.content.ClipData.newPlainText("OmniFormat OCR", copyText))
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            previewOcrTask.value = null
                            uiScope.launch {
                                snackbarHostState.showSnackbar(strings.ocr.ocrCopiedBanner)
                            }
                        }
                    }
                ) {
                    Text(strings.ocr.ocrCopyAction)
                }
            },
            dismissButton = {
                TextButton(onClick = { previewOcrTask.value = null }) {
                    Text(strings.ocr.ocrPreviewCloseAction)
                }
            }
        )
    }

    val pendingContinue = continueTargetTask.value
    if (pendingContinue != null) {
        ContinueProcessingSheet(
            task = pendingContinue,
            pipelines = uiState.pipelines,
            onDismiss = { continueTargetTask.value = null },
            onContinueGeneralConvert = onContinueTaskGeneral,
            onContinueToWorkspace = onContinueTaskWorkspace,
            onContinueToPipeline = onContinueTaskPipeline
        )
    }
}

private fun readPreviewTextSafely(
    context: android.content.Context,
    uriString: String?,
    maxBytes: Int = 32 * 1024
): Pair<String?, Boolean> {
    if (uriString.isNullOrBlank()) return null to false
    return runCatching {
        val uri = android.net.Uri.parse(uriString)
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

private fun resolveActualOutputExtension(fileName: String, fallbackExt: String): String {
    val lower = fileName.lowercase()
    return when {
        lower.endsWith(".tar.gz") -> "tar.gz"
        lower.endsWith(".tar.bz2") -> "tar.bz2"
        lower.endsWith(".tar.xz") -> "tar.xz"
        '.' in fileName && fileName != "..." -> fileName.substringAfterLast('.')
        else -> fallbackExt
    }
}

@Composable
private fun HomeTabListContent(
    activeTasksFlow: StateFlow<List<ConversionTask>>,
    recentTasks: List<ConversionTask>,
    isImporting: Boolean,
    topContentPadding: androidx.compose.ui.unit.Dp,
    listState: LazyListState,
    onImportClick: () -> Unit,
    onImportWithMimeTypes: (Array<String>, FileFormat?) -> Unit,
    onClearHistory: () -> Unit,
    onDeleteTask: (String) -> Unit,
    onBatchDeleteTasks: (Set<String>) -> Unit = {},
    onBatchShareTasks: (List<ConversionTask>) -> Unit = {},
    onBatchZipShareTasks: (List<ConversionTask>, () -> Unit) -> Unit = { _, done -> done() },
    onCancelTask: (ConversionTask) -> Unit,
    onShareTask: (ConversionTask) -> Unit,
    onOpenTask: (ConversionTask) -> Unit,
    onRenameTask: (ConversionTask) -> Unit,
    onPreviewOcrText: (ConversionTask) -> Unit,
    onCompareImages: (ConversionTask) -> Unit = {},
    onRetryTask: (ConversionTask) -> Unit = {},
    onContinueTask: (ConversionTask) -> Unit = {},
    onInspectFile: ((ConversionTask) -> Unit)? = null,
    showHeroCardInList: Boolean = true,
    horizontalPadding: androidx.compose.ui.unit.Dp = 20.dp,
    hasBottomNav: Boolean = true
) {
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    val activeTasks by activeTasksFlow.collectAsStateWithLifecycle()
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    var historyFilterExpanded by remember { mutableStateOf(false) }
    var historySearchQuery by remember { mutableStateOf("") }
    var selectedHistoryFilter by remember { mutableStateOf(HomeHistoryFilter.ALL) }
    var historySelectionMode by remember { mutableStateOf(false) }
    var selectedTaskIds by remember { mutableStateOf(setOf<String>()) }
    var isBatchZipping by remember { mutableStateOf(false) }
    val filteredRecentTasks = remember(recentTasks, historySearchQuery, selectedHistoryFilter) {
        filterRecentTasks(recentTasks, historySearchQuery, selectedHistoryFilter)
    }
    val validRecentIds = remember(recentTasks) { recentTasks.mapTo(HashSet(recentTasks.size)) { it.id } }
    LaunchedEffect(recentTasks) {
        if (recentTasks.isEmpty()) {
            historyFilterExpanded = false
            historySearchQuery = ""
            selectedHistoryFilter = HomeHistoryFilter.ALL
            historySelectionMode = false
            selectedTaskIds = emptySet()
        } else if (selectedTaskIds.isNotEmpty()) {
            val pruned = selectedTaskIds.filterTo(HashSet()) { it in validRecentIds }
            if (pruned.size != selectedTaskIds.size) {
                selectedTaskIds = pruned
            }
        }
    }
    BackHandler(enabled = historySelectionMode) {
        historySelectionMode = false
        selectedTaskIds = emptySet()
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = horizontalPadding,
            end = horizontalPadding,
            top = topContentPadding,
            bottom = navBottom + if (hasBottomNav) 104.dp else 24.dp
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (showHeroCardInList) {
            item(key = "hero_import", contentType = "hero_import") {
                HeroImportCard(
                    onImportClick = onImportClick,
                    onCategoryClick = { mimes -> onImportWithMimeTypes(mimes, null) }
                )
            }
        }

        if (isImporting) {
            item(key = "importing_indicator", contentType = "importing_indicator") {
                OmniCard(
                    shape = RoundedCornerShape(omniColors.cardCornerRadiusDp.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp
                        )
                        Text(
                            text = strings.importingHint,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        if (activeTasks.isNotEmpty()) {
            item(key = "header_active", contentType = "section_header") {
                SectionHeader(
                    title = strings.activeTasksHeader,
                    count = activeTasks.size,
                    showLiveDot = true
                )
            }

            items(
                items = activeTasks,
                key = { it.id },
                contentType = { "active_task" }
            ) { task ->
                TaskRecordCard(
                    task = task,
                    onDelete = onDeleteTask,
                    onCancel = onCancelTask,
                    onShare = onShareTask,
                    onOpen = onOpenTask,
                    onRename = onRenameTask,
                    onPreviewOcrText = onPreviewOcrText,
                    onCompareImages = onCompareImages,
                    onRetry = onRetryTask,
                    onContinue = onContinueTask,
                    onInspectFile = onInspectFile,
                    modifier = Modifier.animateItem(
                        fadeInSpec = spring(stiffness = Spring.StiffnessLow),
                        placementSpec = spring(
                            dampingRatio = Spring.DampingRatioLowBouncy,
                            stiffness = Spring.StiffnessLow
                        )
                    )
                )
            }
        }

        item(key = "header_recent", contentType = "section_header") {
            val filterActive = historySearchQuery.isNotBlank() || selectedHistoryFilter != HomeHistoryFilter.ALL
            SectionHeader(
                title = strings.recentTasksHeader,
                count = if (filterActive) filteredRecentTasks.size else recentTasks.size,
                actionLabel = if (recentTasks.isNotEmpty() && !historySelectionMode) strings.clearHistoryAction else null,
                onActionClick = onClearHistory,
                showSelectToggle = recentTasks.isNotEmpty(),
                selectionMode = historySelectionMode,
                onToggleSelectMode = {
                    if (historySelectionMode) {
                        historySelectionMode = false
                        selectedTaskIds = emptySet()
                    } else {
                        historySelectionMode = true
                        selectedTaskIds = emptySet()
                    }
                },
                showFilterToggle = recentTasks.isNotEmpty(),
                filterExpanded = historyFilterExpanded || filterActive,
                onToggleFilter = {
                    if (historyFilterExpanded && !filterActive) {
                        historyFilterExpanded = false
                    } else if (historyFilterExpanded && filterActive) {
                        historySearchQuery = ""
                        selectedHistoryFilter = HomeHistoryFilter.ALL
                        historyFilterExpanded = false
                    } else {
                        historyFilterExpanded = true
                    }
                }
            )
        }

        if (recentTasks.isNotEmpty() && historySelectionMode) {
            item(key = "recent_batch_bar", contentType = "history_batch_bar") {
                val visibleIds = filteredRecentTasks.map { it.id }
                val allVisibleSelected = visibleIds.isNotEmpty() && visibleIds.all { it in selectedTaskIds }
                val selectedTasks = recentTasks.filter { it.id in selectedTaskIds }
                val shareableSelected = selectedTasks.filter {
                    it.status == com.omniformat.app.domain.model.TaskStatus.COMPLETED && !it.isExtractArchive && !it.outputUriString.isNullOrBlank()
                }
                HomeHistoryBatchActionBar(
                    selectedCount = selectedTaskIds.size,
                    totalCount = filteredRecentTasks.size,
                    allSelected = allVisibleSelected,
                    canShare = shareableSelected.isNotEmpty() && !isBatchZipping,
                    canDelete = selectedTaskIds.isNotEmpty() && !isBatchZipping,
                    isZipping = isBatchZipping,
                    onToggleSelectAll = {
                        selectedTaskIds = if (allVisibleSelected) emptySet() else visibleIds.toSet()
                    },
                    onDone = {
                        historySelectionMode = false
                        selectedTaskIds = emptySet()
                    },
                    onShare = {
                        onBatchShareTasks(shareableSelected)
                    },
                    onZipShare = {
                        isBatchZipping = true
                        onBatchZipShareTasks(shareableSelected) {
                            isBatchZipping = false
                        }
                    },
                    onDelete = {
                        val toRemove = selectedTaskIds
                        historySelectionMode = false
                        selectedTaskIds = emptySet()
                        onBatchDeleteTasks(toRemove)
                    }
                )
            }
        }

        if (recentTasks.isNotEmpty() && (historyFilterExpanded || historySearchQuery.isNotBlank() || selectedHistoryFilter != HomeHistoryFilter.ALL)) {
            item(key = "recent_filter_panel", contentType = "history_filter") {
                HomeHistoryFilterPanel(
                    query = historySearchQuery,
                    onQueryChange = { historySearchQuery = it },
                    selectedFilter = selectedHistoryFilter,
                    onSelectFilter = { selectedHistoryFilter = it }
                )
            }
        }

        if (recentTasks.isEmpty()) {
            item(key = "empty_recent", contentType = "empty_state") {
                EmptyRecentStateCard()
            }
        } else if (filteredRecentTasks.isEmpty()) {
            item(key = "empty_filtered_recent", contentType = "empty_filter_state") {
                OmniCard(
                    shape = RoundedCornerShape(omniColors.cardCornerRadiusDp.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 22.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = strings.workflowExtras.historyFilterEmptyTitle,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        TextButton(
                            onClick = {
                                historySearchQuery = ""
                                selectedHistoryFilter = HomeHistoryFilter.ALL
                            }
                        ) {
                            Text(strings.workflowExtras.historyFilterResetAction)
                        }
                    }
                }
            }
        } else {
            items(
                items = filteredRecentTasks,
                key = { it.id },
                contentType = { "recent_task" }
            ) { task ->
                TaskRecordCard(
                    task = task,
                    onDelete = onDeleteTask,
                    onCancel = onCancelTask,
                    onShare = onShareTask,
                    onOpen = onOpenTask,
                    onRename = onRenameTask,
                    onPreviewOcrText = onPreviewOcrText,
                    onCompareImages = onCompareImages,
                    onRetry = onRetryTask,
                    onContinue = onContinueTask,
                    onInspectFile = onInspectFile,
                    selectionMode = historySelectionMode,
                    selected = task.id in selectedTaskIds,
                    onToggleSelect = { id ->
                        selectedTaskIds = if (id in selectedTaskIds) {
                            selectedTaskIds - id
                        } else {
                            selectedTaskIds + id
                        }
                    },
                    onLongPressSelect = { id ->
                        historySelectionMode = true
                        selectedTaskIds = selectedTaskIds + id
                    }
                )
            }
        }

        item(key = "bottom_spacer") {
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun EmptyRecentStateCard() {
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    val primary = MaterialTheme.colorScheme.primary
    val sheetShape = RoundedCornerShape(14.dp)
    val sheetFill = when {
        omniColors.isDuotoneTheme -> Brush.verticalGradient(
            listOf(omniColors.secondaryCardBackground, omniColors.secondaryCardBackground)
        )
        omniColors.isDark -> Brush.linearGradient(
            listOf(Color(0xFF2B2D36).copy(alpha = 0.92f), Color(0xFF22242C).copy(alpha = 0.88f))
        )
        else -> Brush.linearGradient(
            listOf(Color.White.copy(alpha = 0.98f), Color(0xFFF2F3F7).copy(alpha = 0.92f))
        )
    }
    val sheetBorder = when {
        omniColors.isDuotoneTheme -> omniColors.hairlineDivider
        omniColors.isDark -> Color.White.copy(alpha = 0.14f)
        else -> Color.White
    }

    OmniCard(
        shape = com.omniformat.app.ui.components.squircleShape(omniColors.cardCornerRadiusDp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 22.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // 3A Editorial Floating Glass File Metaphor Illustration
            Box(
                modifier = Modifier
                    .width(136.dp)
                    .height(92.dp),
                contentAlignment = Alignment.Center
            ) {
                // Left tilted frosted file sheet
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .offset(x = 12.dp, y = (-2).dp)
                        .size(width = 56.dp, height = 70.dp)
                        .graphicsLayer { rotationZ = -8f }
                        .then(
                            if (!omniColors.isDark) {
                                Modifier.shadow(6.dp, sheetShape, ambientColor = omniColors.cardShadowColor, spotColor = omniColors.cardShadowColor)
                            } else Modifier
                        )
                        .clip(sheetShape)
                        .background(sheetFill)
                        .border(0.9.dp, sheetBorder, sheetShape)
                        .padding(10.dp)
                ) {
                    Column(
                        modifier = Modifier.align(Alignment.BottomStart),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .width(22.dp)
                                .height(4.dp)
                                .clip(CircleShape)
                                .background(
                                    if (omniColors.isDuotoneTheme) {
                                        MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.72f)
                                    } else {
                                        primary.copy(alpha = 0.55f)
                                    }
                                )
                        )
                        Box(
                            modifier = Modifier
                                .width(32.dp)
                                .height(3.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.25f))
                        )
                        Box(
                            modifier = Modifier
                                .width(18.dp)
                                .height(3.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.18f))
                        )
                    }
                }

                // Right tilted frosted file sheet
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .offset(x = (-12).dp, y = 2.dp)
                        .size(width = 56.dp, height = 70.dp)
                        .graphicsLayer { rotationZ = 8f }
                        .then(
                            if (!omniColors.isDark) {
                                Modifier.shadow(6.dp, sheetShape, ambientColor = omniColors.cardShadowColor, spotColor = omniColors.cardShadowColor)
                            } else Modifier
                        )
                        .clip(sheetShape)
                        .background(sheetFill)
                        .border(0.9.dp, sheetBorder, sheetShape)
                        .padding(10.dp)
                ) {
                    Column(
                        modifier = Modifier.align(Alignment.BottomStart),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .width(26.dp)
                                .height(4.dp)
                                .clip(CircleShape)
                                .background(
                                    if (omniColors.isDuotoneTheme) {
                                        MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.55f)
                                    } else {
                                        omniColors.success.copy(alpha = 0.65f)
                                    }
                                )
                        )
                        Box(
                            modifier = Modifier
                                .width(32.dp)
                                .height(3.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.25f))
                        )
                        Box(
                            modifier = Modifier
                                .width(22.dp)
                                .height(3.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.18f))
                        )
                    }
                }

                // Centered elevated circular frosted swap badge
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .shadow(
                            elevation = if (omniColors.isDark) 10.dp else 8.dp,
                            shape = CircleShape,
                            ambientColor = primary.copy(alpha = 0.35f),
                            spotColor = primary.copy(alpha = 0.30f)
                        )
                        .clip(CircleShape)
                        .background(omniColors.cardBackground)
                        .border(
                            1.dp,
                            if (omniColors.isDuotoneTheme) omniColors.hairlineDivider
                            else if (omniColors.isDark) Color.White.copy(alpha = 0.20f) else Color.White,
                            CircleShape
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = OmniUiIcons.SwapHoriz,
                        contentDescription = null,
                        tint = if (omniColors.isDuotoneTheme) MaterialTheme.colorScheme.onPrimaryContainer else primary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            Text(
                text = strings.uiCraft.emptyStateTitle,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = strings.uiCraft.emptyStateSubtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun SectionHeader(
    title: String,
    count: Int,
    showLiveDot: Boolean = false,
    actionLabel: String? = null,
    onActionClick: (() -> Unit)? = null,
    showSelectToggle: Boolean = false,
    selectionMode: Boolean = false,
    onToggleSelectMode: (() -> Unit)? = null,
    showFilterToggle: Boolean = false,
    filterExpanded: Boolean = false,
    onToggleFilter: (() -> Unit)? = null
) {
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    val haptic = LocalHapticFeedback.current
    val primary = MaterialTheme.colorScheme.primary
    val pillBg = if (showLiveDot) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        omniColors.secondaryCardBackground.copy(alpha = if (omniColors.isDark) 0.72f else 0.78f)
    }
    val pillContent = if (showLiveDot) primary else MaterialTheme.colorScheme.onSurfaceVariant
    val pillBorder = if (showLiveDot) primary.copy(alpha = 0.26f) else omniColors.hairlineDivider

    val badgeShape = remember(omniColors.cardCornerRadiusDp) {
        RoundedCornerShape((omniColors.cardCornerRadiusDp * 0.42f).coerceIn(6f, 11f).dp)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 10.dp, bottom = 2.dp, start = 4.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium.copy(
                    platformStyle = PlatformTextStyle(includeFontPadding = false)
                ),
                color = MaterialTheme.colorScheme.onBackground,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false)
            )
            Spacer(modifier = Modifier.width(7.dp))
            Row(
                modifier = Modifier
                    .clip(badgeShape)
                    .background(pillBg)
                    .border(0.6.dp, pillBorder, badgeShape)
                    .padding(horizontal = 8.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                if (showLiveDot) {
                    Box(
                        modifier = Modifier
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(primary)
                    )
                }
                Text(
                    text = strings.itemCountTemplate(count),
                    style = MaterialTheme.typography.labelSmall.copy(
                        platformStyle = PlatformTextStyle(includeFontPadding = false)
                    ),
                    color = pillContent,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
        if ((showFilterToggle && onToggleFilter != null) || (showSelectToggle && onToggleSelectMode != null)) {
            Spacer(modifier = Modifier.width(6.dp))
            if (showSelectToggle && onToggleSelectMode != null) {
                val selectInteraction = remember { MutableInteractionSource() }
                val selectBg = if (selectionMode) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    omniColors.secondaryCardBackground.copy(alpha = if (omniColors.isDark) 0.72f else 0.78f)
                }
                val selectFg = if (selectionMode) {
                    if (omniColors.isDuotoneTheme) MaterialTheme.colorScheme.onPrimaryContainer else primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
                Box(
                    modifier = Modifier
                        .liquidPressScale(selectInteraction, pressedScaleX = 0.90f, pressedScaleY = 0.90f)
                        .size(28.dp)
                        .clip(badgeShape)
                        .background(selectBg)
                        .border(0.6.dp, if (selectionMode) selectFg.copy(alpha = 0.4f) else omniColors.hairlineDivider, badgeShape)
                        .clickable(
                            interactionSource = selectInteraction,
                            indication = null
                        ) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onToggleSelectMode()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (selectionMode) OmniUiIcons.Close else OmniUiIcons.Checklist,
                        contentDescription = strings.mediaExtras.historySelectToggleDesc,
                        tint = selectFg,
                        modifier = Modifier.size(15.dp)
                    )
                }
                if (showFilterToggle && onToggleFilter != null) {
                    Spacer(modifier = Modifier.width(6.dp))
                }
            }
            if (showFilterToggle && onToggleFilter != null) {
                val filterInteraction = remember { MutableInteractionSource() }
                val filterBg = if (filterExpanded) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    omniColors.secondaryCardBackground.copy(alpha = if (omniColors.isDark) 0.72f else 0.78f)
                }
                val filterFg = if (filterExpanded) {
                    if (omniColors.isDuotoneTheme) MaterialTheme.colorScheme.onPrimaryContainer else primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
                Box(
                    modifier = Modifier
                        .liquidPressScale(filterInteraction, pressedScaleX = 0.90f, pressedScaleY = 0.90f)
                        .size(28.dp)
                        .clip(badgeShape)
                        .background(filterBg)
                        .border(0.6.dp, if (filterExpanded) filterFg.copy(alpha = 0.4f) else omniColors.hairlineDivider, badgeShape)
                        .clickable(
                            interactionSource = filterInteraction,
                            indication = null
                        ) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onToggleFilter()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (filterExpanded) OmniUiIcons.Close else OmniUiIcons.Search,
                        contentDescription = strings.workflowExtras.historyFilterToggleDesc,
                        tint = filterFg,
                        modifier = Modifier.size(15.dp)
                    )
                }
            }
            if (actionLabel != null && onActionClick != null) {
                Spacer(modifier = Modifier.width(6.dp))
            }
        } else if (actionLabel != null && onActionClick != null) {
            Spacer(modifier = Modifier.width(6.dp))
        }
        if (actionLabel != null && onActionClick != null) {
            val clearInteraction = remember { MutableInteractionSource() }
            Row(
                modifier = Modifier
                    .liquidPressScale(clearInteraction, pressedScaleX = 0.92f, pressedScaleY = 0.92f)
                    .clip(badgeShape)
                    .background(omniColors.secondaryCardBackground.copy(alpha = if (omniColors.isDark) 0.72f else 0.78f))
                    .border(0.6.dp, omniColors.hairlineDivider, badgeShape)
                    .clickable(
                        interactionSource = clearInteraction,
                        indication = null
                    ) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onActionClick()
                    }
                    .padding(horizontal = 9.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = OmniUiIcons.DeleteOutline,
                    contentDescription = actionLabel,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = actionLabel,
                    style = MaterialTheme.typography.labelMedium.copy(
                        platformStyle = PlatformTextStyle(includeFontPadding = false)
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

private class SnapshotHolder<T>(var value: T)

@Immutable
private data class ToolWorkspaceSnapshot(
    val toolId: ToolWorkspaceId,
    val stagedFiles: List<ImportedFileItem>,
    val availableTargets: List<FileFormat>,
    val selectedTarget: FileFormat?,
    val selectedQuality: QualityPreset,
    val customOutputName: String,
    val archivePassword: String = "",
    val imageEditOptions: com.omniformat.app.domain.model.ImageEditOptions =
        com.omniformat.app.domain.model.ImageEditOptions(),
    val stitchOrientation: com.omniformat.app.domain.model.StitchOrientation =
        com.omniformat.app.domain.model.StitchOrientation.VERTICAL,
    val pdfPageCount: Int? = null,
    val pdfSplitByChunks: Boolean = false,
    val pdfSplitRange: String = "",
    val pdfSplitChunkSize: Int = 1,
    val pdfPagePlan: List<com.omniformat.app.domain.model.PdfPagePlanItem> = emptyList(),
    val pdfUnlockMode: Boolean = false,
    val pdfWatermarkOptions: com.omniformat.app.domain.model.PdfWatermarkOptions =
        com.omniformat.app.domain.model.PdfWatermarkOptions(),
    val videoTargetHeight: Int = 720,
    val videoTargetSizeMb: Float = 0f,
    val videoSubtitleBurnIn: Boolean = false,
    val mediaDurationMs: Long = 0L,
    val mediaTrimStartMs: Long = 0L,
    val mediaTrimEndMs: Long = 0L,
    val mediaTrimAccurate: Boolean = false,
    val animatedFps: Int = 12,
    val animatedMaxWidth: Int = 480,
    val mediaSpeed: Float = 1.0f,
    val mediaVolumePercent: Int = 100,
    val audioFadeInSec: Float = 0f,
    val audioFadeOutSec: Float = 0f,
    val audioNormalizeLoudness: Boolean = false,
    val audioDenoise: Boolean = false,
    val videoRotation: com.omniformat.app.domain.model.VideoRotationOption =
        com.omniformat.app.domain.model.VideoRotationOption.NONE,
    val videoCropAspect: com.omniformat.app.domain.model.VideoCropAspect =
        com.omniformat.app.domain.model.VideoCropAspect.NONE,
    val pdfPageNumberFormat: com.omniformat.app.domain.model.PdfPageNumberFormat =
        com.omniformat.app.domain.model.PdfPageNumberFormat.PAGE_OF_TOTAL,
    val pdfPageNumberPosition: com.omniformat.app.domain.model.PdfPageNumberPosition =
        com.omniformat.app.domain.model.PdfPageNumberPosition.BOTTOM_CENTER,
    val pdfPageNumberFontSize: Float = 11f,
    val pdfPageNumberMarginPt: Float = 24f,
    val pdfPageNumberSkipFirst: Boolean = false,
    val imageGridMode: com.omniformat.app.domain.model.ImageGridMode =
        com.omniformat.app.domain.model.ImageGridMode.GRID_3X3,
    val enableScannedPdfOcr: Boolean = false,
    val ocrScript: com.omniformat.app.domain.model.OcrScript = com.omniformat.app.domain.model.OcrScript.CHINESE,
    val scanEnhanceMode: com.omniformat.app.domain.model.ScanEnhanceMode =
        com.omniformat.app.domain.model.ScanEnhanceMode.BW_DOCUMENT,
    val scanContrastBoost: Float = 1.0f,
    val scanPerspectiveQuad: com.omniformat.app.domain.model.PerspectiveQuad =
        com.omniformat.app.domain.model.PerspectiveQuad.FULL,
    val a4LayoutMode: com.omniformat.app.domain.model.A4LayoutMode =
        com.omniformat.app.domain.model.A4LayoutMode.INVOICE_2UP,
    val a4MarginPreset: com.omniformat.app.domain.model.A4MarginPreset =
        com.omniformat.app.domain.model.A4MarginPreset.STANDARD,
    val a4ShowCutLines: Boolean = true,
    val a4WatermarkText: String = "",
    val pdfSignImagePath: String = "",
    val savedSignatures: List<com.omniformat.app.data.history.SavedSignatureItem> = emptyList(),
    val pdfSignPageIndex: Int = 0,
    val pdfSignPageScope: com.omniformat.app.domain.model.PdfSignPageScope =
        com.omniformat.app.domain.model.PdfSignPageScope.CURRENT_PAGE,
    val pdfSignDateFormat: com.omniformat.app.domain.model.PdfSignDateFormat =
        com.omniformat.app.domain.model.PdfSignDateFormat.NONE,
    val pdfSignCenterXRatio: Float = 0.72f,
    val pdfSignCenterYRatio: Float = 0.82f,
    val pdfSignWidthRatio: Float = 0.28f,
    val redactionStyle: com.omniformat.app.domain.model.RedactionStyle =
        com.omniformat.app.domain.model.RedactionStyle.MOSAIC,
    val redactionToolMode: com.omniformat.app.domain.model.RedactionToolMode =
        com.omniformat.app.domain.model.RedactionToolMode.RECTANGLE,
    val redactionBrushWidth: Float = 0.050f,
    val redactionOps: List<com.omniformat.app.domain.model.RedactionOp> = emptyList(),
    val redactionPageIndex: Int = 0,
    val privacyReports: List<com.omniformat.app.data.engine.FilePrivacyReport> = emptyList(),
    val privacyInspecting: Boolean = false,
    val archiveEntries: List<com.omniformat.app.data.engine.ArchiveEntryInfo> = emptyList(),
    val archiveSelectedPaths: Set<String> = emptySet(),
    val archiveBrowserLoading: Boolean = false,
    val archiveBrowserError: String? = null,
    val archivePreview: com.omniformat.app.data.engine.ArchiveEntryPreview? = null,
    val archivePreviewLoading: Boolean = false,
    val isImporting: Boolean
)

enum class HomeHistoryFilter {
    ALL, AUDIO, VIDEO, IMAGE, DOCUMENT, ARCHIVE, FONT, OTHER
}

internal fun filterRecentTasks(
    tasks: List<ConversionTask>,
    query: String,
    filter: HomeHistoryFilter
): List<ConversionTask> {
    val cleanQuery = query.trim().lowercase()
    return tasks.filter { task ->
        val categoryMatches = when (filter) {
            HomeHistoryFilter.ALL -> true
            HomeHistoryFilter.AUDIO -> task.sourceFormat.category == com.omniformat.app.domain.model.MediaCategory.AUDIO ||
                task.targetFormat.category == com.omniformat.app.domain.model.MediaCategory.AUDIO
            HomeHistoryFilter.VIDEO -> task.sourceFormat.category == com.omniformat.app.domain.model.MediaCategory.VIDEO ||
                task.targetFormat.category == com.omniformat.app.domain.model.MediaCategory.VIDEO
            HomeHistoryFilter.IMAGE -> task.sourceFormat.category == com.omniformat.app.domain.model.MediaCategory.IMAGE ||
                task.targetFormat.category == com.omniformat.app.domain.model.MediaCategory.IMAGE
            HomeHistoryFilter.DOCUMENT -> task.sourceFormat.category == com.omniformat.app.domain.model.MediaCategory.DOCUMENT ||
                task.targetFormat.category == com.omniformat.app.domain.model.MediaCategory.DOCUMENT
            HomeHistoryFilter.ARCHIVE -> task.sourceFormat.category == com.omniformat.app.domain.model.MediaCategory.ARCHIVE ||
                task.targetFormat.category == com.omniformat.app.domain.model.MediaCategory.ARCHIVE
            HomeHistoryFilter.FONT -> task.sourceFormat.category == com.omniformat.app.domain.model.MediaCategory.FONT ||
                task.targetFormat.category == com.omniformat.app.domain.model.MediaCategory.FONT
            HomeHistoryFilter.OTHER -> task.sourceFormat.category == com.omniformat.app.domain.model.MediaCategory.SUBTITLE ||
                task.sourceFormat.category == com.omniformat.app.domain.model.MediaCategory.DATA ||
                task.targetFormat.category == com.omniformat.app.domain.model.MediaCategory.SUBTITLE ||
                task.targetFormat.category == com.omniformat.app.domain.model.MediaCategory.DATA
        }
        if (!categoryMatches) return@filter false
        if (cleanQuery.isEmpty()) return@filter true
        task.sourceName.lowercase().contains(cleanQuery) ||
            task.outputBaseName.lowercase().contains(cleanQuery) ||
            task.sourceFormat.label.lowercase().contains(cleanQuery) ||
            task.targetFormat.label.lowercase().contains(cleanQuery) ||
            task.outputDisplayPath.lowercase().contains(cleanQuery)
    }
}

@Composable
private fun HomeHistoryFilterPanel(
    query: String,
    onQueryChange: (String) -> Unit,
    selectedFilter: HomeHistoryFilter,
    onSelectFilter: (HomeHistoryFilter) -> Unit
) {
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    val haptic = LocalHapticFeedback.current
    val cardShape = remember(omniColors.cardCornerRadiusDp) {
        RoundedCornerShape(omniColors.cardCornerRadiusDp.dp)
    }
    val inputShape = remember(omniColors.cardCornerRadiusDp) {
        RoundedCornerShape(resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, ratio = 0.62f, minDp = 8f, maxDp = 16f).dp)
    }
    val tileShape = remember(omniColors.cardCornerRadiusDp) {
        RoundedCornerShape(resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, ratio = 0.50f, minDp = 7f, maxDp = 14f).dp)
    }
    val filterOptions = remember(strings) {
        listOf(
            HomeHistoryFilter.ALL to strings.workflowExtras.historyFilterAll,
            HomeHistoryFilter.AUDIO to strings.categoryAudio,
            HomeHistoryFilter.VIDEO to strings.categoryVideo,
            HomeHistoryFilter.IMAGE to strings.categoryImage,
            HomeHistoryFilter.DOCUMENT to strings.categoryDocument,
            HomeHistoryFilter.ARCHIVE to strings.categoryArchive,
            HomeHistoryFilter.FONT to strings.workflowExtras.categoryFont,
            HomeHistoryFilter.OTHER to strings.workflowExtras.historyFilterOther
        )
    }

    OmniCard(
        shape = cardShape,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                placeholder = {
                    Text(
                        text = strings.workflowExtras.historySearchPlaceholder,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = OmniUiIcons.Search,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                },
                trailingIcon = if (query.isNotEmpty()) {
                    {
                        androidx.compose.material3.IconButton(onClick = { onQueryChange("") }) {
                            Icon(
                                imageVector = OmniUiIcons.Close,
                                contentDescription = strings.workflowExtras.historyFilterResetAction,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                } else null,
                shape = inputShape,
                modifier = Modifier.fillMaxWidth()
            )
            // Exact 4x2 equal-width unified OmniSelectableTile category filter matrix
            filterOptions.chunked(4).forEach { rowItems ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    rowItems.forEach { (filter, label) ->
                        val isSelected = filter == selectedFilter
                        com.omniformat.app.ui.components.OmniSelectableTile(
                            title = label,
                            selected = isSelected,
                            onClick = { if (!isSelected) onSelectFilter(filter) },
                            compact = true,
                            minHeight = 40.dp,
                            titleFontSizeSp = 12f,
                            horizontalPaddingOverride = 4.dp,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    repeat(4 - rowItems.size) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeHistoryBatchActionBar(
    selectedCount: Int,
    totalCount: Int,
    allSelected: Boolean,
    canShare: Boolean,
    canDelete: Boolean,
    isZipping: Boolean,
    onToggleSelectAll: () -> Unit,
    onDone: () -> Unit,
    onShare: () -> Unit,
    onZipShare: () -> Unit,
    onDelete: () -> Unit
) {
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    val haptic = LocalHapticFeedback.current
    val accent = if (omniColors.isDuotoneTheme) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.primary
    val cardShape = remember(omniColors.cardCornerRadiusDp) {
        com.omniformat.app.ui.components.squircleShape(omniColors.cardCornerRadiusDp)
    }
    val btnShape = remember(omniColors.cardCornerRadiusDp) {
        com.omniformat.app.ui.components.squircleShape(
            resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, ratio = 0.56f, minDp = 8f, maxDp = 16f)
        )
    }

    OmniCard(
        shape = cardShape,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = strings.mediaExtras.historySelectedCount(selectedCount, totalCount),
                    style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = if (allSelected) strings.mediaExtras.historyDeselectAll else strings.mediaExtras.historySelectAll,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = accent,
                        modifier = Modifier
                            .clickable {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onToggleSelectAll()
                            }
                            .padding(horizontal = 4.dp, vertical = 2.dp)
                    )
                    Text(
                        text = strings.mediaExtras.historySelectDone,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .clickable {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onDone()
                            }
                            .padding(horizontal = 4.dp, vertical = 2.dp)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                BatchBarActionTile(
                    icon = OmniUiIcons.Share,
                    label = strings.mediaExtras.historyBatchShare,
                    enabled = canShare,
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = accent,
                    shape = btnShape,
                    onClick = onShare,
                    modifier = Modifier.weight(1f)
                )
                BatchBarActionTile(
                    icon = OmniUiIcons.FolderZip,
                    label = strings.mediaExtras.historyBatchZipShare,
                    enabled = canShare,
                    loading = isZipping,
                    containerColor = omniColors.insetBackground,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    shape = btnShape,
                    onClick = onZipShare,
                    modifier = Modifier.weight(1f)
                )
                BatchBarActionTile(
                    icon = OmniUiIcons.DeleteOutline,
                    label = strings.mediaExtras.historyBatchDelete,
                    enabled = canDelete,
                    containerColor = if (omniColors.isDuotoneTheme) {
                        omniColors.insetBackground
                    } else {
                        MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.82f)
                    },
                    contentColor = if (omniColors.isDuotoneTheme) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.error
                    },
                    shape = btnShape,
                    onClick = onDelete,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun BatchBarActionTile(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    enabled: Boolean,
    containerColor: Color,
    contentColor: Color,
    shape: androidx.compose.ui.graphics.Shape,
    onClick: () -> Unit,
    loading: Boolean = false,
    modifier: Modifier = Modifier
) {
    val omniColors = LocalOmniColors.current
    val haptic = LocalHapticFeedback.current
    val bg = if (enabled || loading) containerColor else omniColors.secondaryCardBackground.copy(alpha = 0.55f)
    val fg = if (enabled || loading) contentColor else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.48f)
    Row(
        modifier = modifier
            .height(42.dp)
            .clip(shape)
            .background(bg)
            .border(0.55.dp, omniColors.hairlineDivider, shape)
            .clickable(enabled = enabled && !loading) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        if (loading) {
            CircularProgressIndicator(
                modifier = Modifier.size(15.dp),
                strokeWidth = 2.dp,
                color = fg
            )
        } else {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = fg,
                modifier = Modifier.size(15.dp)
            )
        }
        Spacer(modifier = Modifier.width(5.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
