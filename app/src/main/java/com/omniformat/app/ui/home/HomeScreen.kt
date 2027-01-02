package com.omniformat.app.ui.home

import android.os.Build
import androidx.activity.BackEventCompat
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import com.omniformat.app.ui.components.resolveNavRailReservedWidth
import androidx.compose.ui.unit.dp
import com.omniformat.app.data.history.SavedSignatureItem
import com.omniformat.app.domain.model.ConversionPipeline
import com.omniformat.app.domain.model.ConversionTask
import com.omniformat.app.domain.model.LiquidGlassLevel
import com.omniformat.app.domain.model.OmniTab
import com.omniformat.app.ui.components.AboutScreenContent
import com.omniformat.app.ui.components.AppearanceSettingsScreen
import com.omniformat.app.ui.components.FloatingGlassNavBar
import com.omniformat.app.ui.components.FloatingGlassNavRail
import com.omniformat.app.ui.components.FloatingLiquidGlassTopBar
import com.omniformat.app.ui.components.HeroImportCard
import com.omniformat.app.ui.components.OmniWindowLayout
import com.omniformat.app.ui.components.OpenSourceLicensesScreen
import com.omniformat.app.ui.components.PipelineEditorScreen
import com.omniformat.app.ui.components.PipelineRunnerScreen
import com.omniformat.app.ui.components.TabletWorkspaceEmptyPane
import com.omniformat.app.ui.components.rememberReducedMotion
import com.omniformat.app.ui.components.resolveAdaptiveCategoryColumns
import com.omniformat.app.ui.components.resolveOmniWindowMetrics
import com.omniformat.app.ui.theme.LocalOmniColors
import com.omniformat.app.ui.theme.LocalOmniStrings
import com.omniformat.app.ui.tools.ToolUiRegistry
import com.omniformat.app.ui.tools.ToolWorkspaceContent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Pure declarative resolver for [SnackbarHost] bottom clearance across all routes and form factors.
 */
internal fun resolveSnackbarBottomPadding(
    topRoute: OmniRoute?,
    isExpandedTablet: Boolean,
    isToolVisibleOnTablet: Boolean
): Dp = when {
    topRoute is OmniRoute.PipelineRunner -> 88.dp
    topRoute is OmniRoute.PipelineEditor -> 24.dp
    topRoute == OmniRoute.About || topRoute == OmniRoute.Appearance || topRoute == OmniRoute.Licenses -> 24.dp
    isExpandedTablet -> if (isToolVisibleOnTablet) 84.dp else 20.dp
    topRoute is OmniRoute.ToolWorkspace -> 84.dp
    else -> 92.dp
}

private class ReferenceHolder<T>(var value: T)

@Composable
fun HomeScreen(
    uiState: HomeUiState,
    activeTasksFlow: StateFlow<List<ConversionTask>>,
    onAction: (OmniUiAction) -> Unit,
    platformActions: HomePlatformActions
) {
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    val haptic = LocalHapticFeedback.current
    val reducedMotion = rememberReducedMotion()
    val configuration = LocalConfiguration.current
    val windowMetrics = remember(configuration.screenWidthDp, configuration.screenHeightDp) {
        resolveOmniWindowMetrics(
            configuration.screenWidthDp.toFloat(),
            configuration.screenHeightDp.toFloat()
        )
    }
    val windowLayout = windowMetrics.layout
    val isExpandedTablet = windowLayout == OmniWindowLayout.EXPANDED
    val isMediumFoldable = windowLayout == OmniWindowLayout.MEDIUM
    val adaptiveCategoryColumns = remember(windowLayout) { resolveAdaptiveCategoryColumns(windowLayout) }
    val snackbarHostState = remember { SnackbarHostState() }
    val topContentPadding = WindowInsets.statusBars.union(WindowInsets.displayCutout).asPaddingValues().calculateTopPadding() +
        if (windowMetrics.isCompactHeight) 56.dp else 74.dp

    val topRoute = uiState.secondaryRoutes.lastOrNull()
    val isToolVisibleOnTablet = isExpandedTablet &&
        uiState.selectedTab == OmniTab.TOOLS &&
        uiState.workspace.activeToolWorkspace != null
    val displayedSecondaryRoute: OmniRoute? = if (topRoute is OmniRoute.ToolWorkspace && isExpandedTablet) null else topRoute

    val homeListState = rememberLazyListState()
    val toolsListState = rememberLazyListState()
    val settingsListState = rememberLazyListState()
    val appearanceListState = rememberLazyListState()
    val aboutListState = rememberLazyListState()
    val licensesListState = rememberLazyListState()
    var toolsTopTabIdx by rememberSaveable { mutableIntStateOf(0) }
    var toolsWorkflowGroupIdx by rememberSaveable { mutableIntStateOf(0) }
    var toolsSearchQuery by rememberSaveable { mutableStateOf("") }
    var toolsMatrixCategoryIdx by rememberSaveable { mutableIntStateOf(0) }
    var historyFilterExpanded by rememberSaveable { mutableStateOf(false) }
    var historySearchQuery by rememberSaveable { mutableStateOf("") }
    var selectedHistoryFilter by rememberSaveable { mutableStateOf(HomeHistoryFilter.ALL) }
    var historySelectionMode by rememberSaveable { mutableStateOf(false) }
    var selectedTaskIds by rememberSaveable(
        stateSaver = listSaver<Set<String>, String>(
            save = { it.toList() },
            restore = { it.toSet() }
        )
    ) { mutableStateOf(emptySet()) }
    var pendingDeletePipelineId by rememberSaveable { mutableStateOf<String?>(null) }
    var pipelineEditorCanSave by remember { mutableStateOf(false) }
    var pipelineEditorDirty by remember { mutableStateOf(false) }
    var showDiscardPipelineDialog by remember { mutableStateOf(false) }
    val pipelineEditorSaveRef = remember { ReferenceHolder<(() -> Unit)?>(null) }

    val activeListState = when {
        displayedSecondaryRoute == OmniRoute.About -> aboutListState
        displayedSecondaryRoute == OmniRoute.Appearance -> appearanceListState
        displayedSecondaryRoute == OmniRoute.Licenses -> licensesListState
        uiState.selectedTab == OmniTab.HOME -> homeListState
        uiState.selectedTab == OmniTab.TOOLS -> toolsListState
        else -> settingsListState
    }
    val isTopBarScrolled by remember(displayedSecondaryRoute, activeListState) {
        derivedStateOf {
            displayedSecondaryRoute is OmniRoute.ToolWorkspace ||
                displayedSecondaryRoute is OmniRoute.PipelineRunner ||
                displayedSecondaryRoute is OmniRoute.PipelineEditor ||
                activeListState.firstVisibleItemIndex > 0 ||
                activeListState.firstVisibleItemScrollOffset > 20
        }
    }
    val backdropLayer = rememberGraphicsLayer()
    val enableRealBackdropBlur = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
        omniColors.liquidGlassLevel != LiquidGlassLevel.NONE

    val appContext = LocalContext.current
    val uiScope = rememberCoroutineScope()
    var savedRenameTaskId by rememberSaveable { mutableStateOf<String?>(null) }
    var savedRenameDraft by rememberSaveable { mutableStateOf("") }
    var savedCompareTaskId by rememberSaveable { mutableStateOf<String?>(null) }
    var savedPreviewOcrTaskId by rememberSaveable { mutableStateOf<String?>(null) }
    var savedContinueTaskId by rememberSaveable { mutableStateOf<String?>(null) }
    var dialogState by remember { mutableStateOf(HomeDialogState()) }
    val openOcrPreviewDialog: (ConversionTask) -> Unit = remember(appContext) {
        { taskToPreview ->
            savedPreviewOcrTaskId = taskToPreview.id
            dialogState = dialogState.copy(
                previewOcrTask = taskToPreview, previewOcrText = null,
                previewOcrTruncated = false, previewOcrLoading = true
            )
            uiScope.launch {
                val (loadedText, truncated) = withContext(Dispatchers.IO) {
                    readPreviewTextSafely(appContext, taskToPreview.outputUriString)
                }
                if (dialogState.previewOcrTask?.id == taskToPreview.id) {
                    dialogState = dialogState.copy(previewOcrText = loadedText, previewOcrTruncated = truncated, previewOcrLoading = false)
                }
            }
        }
    }
    val openRenameDialog: (ConversionTask) -> Unit = remember {
        { taskToRename ->
            val currentDisplayName = taskToRename.outputDisplayPath.substringAfterLast('/')
            val actualExt = resolveActualOutputExtension(currentDisplayName, taskToRename.targetFormat.extension)
            val draft = when {
                taskToRename.outputBaseName.isNotBlank() -> taskToRename.outputBaseName
                actualExt.isNotBlank() && currentDisplayName.endsWith(".$actualExt", ignoreCase = true) ->
                    currentDisplayName.dropLast(actualExt.length + 1)
                else -> taskToRename.sourceName.substringBeforeLast('.', taskToRename.sourceName)
            }
            savedRenameTaskId = taskToRename.id
            savedRenameDraft = draft
            dialogState = dialogState.copy(renameTargetTask = taskToRename, renameDraft = draft)
        }
    }

    // Freeze exiting WorkspaceUiState directly by reference for smooth slide-out transitions.
    val lastWorkspaceState = remember { ReferenceHolder<WorkspaceUiState?>(null) }
    val liveWorkspaceState = uiState.workspace.takeIf { it.activeToolWorkspace != null }
    if (liveWorkspaceState != null) lastWorkspaceState.value = liveWorkspaceState

    // Predictive back gesture for secondary route stack; plain BackHandler for returning to Home tab.
    var backGestureProgress by remember { mutableFloatStateOf(0f) }
    var backGestureEdge by remember { mutableIntStateOf(BackEventCompat.EDGE_LEFT) }
    val hasBackRoute = displayedSecondaryRoute != null || isToolVisibleOnTablet
    LaunchedEffect(displayedSecondaryRoute, isToolVisibleOnTablet) {
        backGestureProgress = 0f
    }
    val requestBackNavigation: () -> Unit = {
        when {
            displayedSecondaryRoute is OmniRoute.PipelineEditor && pipelineEditorDirty ->
                showDiscardPipelineDialog = true
            displayedSecondaryRoute == null && isToolVisibleOnTablet ->
                onAction(WorkspaceAction.Close)
            else ->
                onAction(HomeAction.PopSecondaryRoute)
        }
    }
    PredictiveBackHandler(enabled = hasBackRoute) { progress: Flow<BackEventCompat> ->
        try {
            progress.collect { event ->
                backGestureEdge = event.swipeEdge
                backGestureProgress = event.progress.coerceIn(0f, 1f)
            }
            backGestureProgress = 0f
            requestBackNavigation()
        } catch (_: CancellationException) {
            backGestureProgress = 0f
        }
    }
    BackHandler(enabled = !hasBackRoute && uiState.selectedTab != OmniTab.HOME) {
        onAction(HomeAction.SelectTab(OmniTab.HOME))
    }

    LaunchedEffect(displayedSecondaryRoute) {
        if (displayedSecondaryRoute !is OmniRoute.PipelineRunner) pendingDeletePipelineId = null
        if (displayedSecondaryRoute !is OmniRoute.PipelineEditor) {
            pipelineEditorCanSave = false
            pipelineEditorDirty = false
            showDiscardPipelineDialog = false
            pipelineEditorSaveRef.value = null
        }
    }

    LaunchedEffect(uiState.bannerEvent?.id) {
        val event = uiState.bannerEvent ?: return@LaunchedEffect
        when (event.severity) {
            BannerSeverity.ERROR ->
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            BannerSeverity.SUCCESS ->
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            BannerSeverity.INFO -> Unit
        }
        val action = event.action
        val result = snackbarHostState.showSnackbar(
            OmniSnackbarVisuals(
                message = event.message,
                actionLabel = if (action is BannerAction.UndoDeleteTask) strings.v140.undoAction else null,
                withDismissAction = false,
                duration = if (action != null || event.severity == BannerSeverity.ERROR) SnackbarDuration.Long else SnackbarDuration.Short,
                severity = event.severity,
                bannerAction = action
            )
        )
        if (action is BannerAction.UndoDeleteTask) {
            when (result) {
                SnackbarResult.ActionPerformed -> onAction(HomeAction.UndoDeleteTask(action.taskId))
                SnackbarResult.Dismissed -> onAction(HomeAction.FinalizePendingDelete(action.taskId))
            }
        }
        onAction(HomeAction.DismissBanner(event.id))
    }

    val workspacePlatformActions = remember(platformActions, onAction) {
        WorkspacePlatformActions(
            onPickToolFiles = platformActions.onPickToolFiles,
            onPickToolFolder = platformActions.onPickToolFolder,
            onPickToolSignaturePhoto = platformActions.onPickToolSignaturePhoto,
            onStartToolConversion = platformActions.onStartConversion,
            onInspectStagedFile = { onAction(HomeAction.InspectStagedFile(it)) }
        )
    }
    val activePipelineForHeader: ConversionPipeline? = remember(
        displayedSecondaryRoute, uiState.pipeline.pipelines, uiState.pipeline.activePipelineForRun
    ) {
        if (displayedSecondaryRoute is OmniRoute.PipelineRunner) {
            uiState.pipeline.pipelines.find { it.id == displayedSecondaryRoute.pipelineId }
                ?: uiState.pipeline.activePipelineForRun
        } else null
    }
    LaunchedEffect(uiState.pipeline.pipelinesLoaded, displayedSecondaryRoute, activePipelineForHeader) {
        if (uiState.pipeline.pipelinesLoaded && displayedSecondaryRoute is OmniRoute.PipelineRunner && activePipelineForHeader == null) {
            onAction(HomeAction.PopSecondaryRoute)
        }
    }

    val navRailReservedWidth = if (isExpandedTablet) {
        resolveNavRailReservedWidth(androidx.compose.ui.platform.LocalDensity.current.fontScale)
    } else 0.dp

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
                    omniColors.isDuotoneTheme || omniColors.isMonochromeStyle -> Brush.verticalGradient(listOf(Color.Transparent, Color.Transparent))
                    omniColors.isDark -> Brush.verticalGradient(colorStops = arrayOf(0.0f to primaryGlow.copy(alpha = 0.09f), 0.24f to Color.Transparent))
                    else -> Brush.verticalGradient(colorStops = arrayOf(0.0f to primaryGlow.copy(alpha = 0.03f), 0.20f to Color.Transparent))
                }
            }
            Box(
                modifier = Modifier.fillMaxSize().then(
                    if (enableRealBackdropBlur) {
                        Modifier.drawWithContent {
                            backdropLayer.record { drawRect(color = bgColor); this@drawWithContent.drawContent() }
                            drawLayer(backdropLayer)
                        }
                    } else Modifier
                )
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(bgColor)
                        .background(canvasAmbientBrush)
                        .windowInsetsPadding(WindowInsets.displayCutout.union(WindowInsets.navigationBars).only(WindowInsetsSides.Horizontal))
                ) {
                    if (isExpandedTablet) Spacer(modifier = Modifier.width(navRailReservedWidth))
                    Box(modifier = Modifier.weight(1f).fillMaxHeight().clipToBounds()) {
                        AnimatedContent(
                            targetState = displayedSecondaryRoute to uiState.selectedTab,
                            modifier = Modifier
                                .fillMaxSize()
                                .background(bgColor)
                                .graphicsLayer {
                                    if (!reducedMotion && displayedSecondaryRoute != null && backGestureProgress > 0f) {
                                        val p = backGestureProgress
                                        val dir = if (backGestureEdge == BackEventCompat.EDGE_RIGHT) -1f else 1f
                                        scaleX = 1f - p * 0.05f
                                        scaleY = 1f - p * 0.05f
                                        translationX = dir * p * 28.dp.toPx()
                                    }
                                },
                            transitionSpec = {
                                if (reducedMotion) {
                                    (fadeIn(snap()) togetherWith fadeOut(snap())).using(SizeTransform(clip = false))
                                } else {
                                    val enteringSub = targetState.first != null && initialState.first == null
                                    val leavingSub = targetState.first == null && initialState.first != null
                                    when {
                                        enteringSub -> (slideInHorizontally(tween(250, easing = FastOutSlowInEasing)) { it } togetherWith
                                            slideOutHorizontally(tween(250, easing = FastOutSlowInEasing)) { -it / 4 })
                                            .apply { targetContentZIndex = 1f }.using(SizeTransform(clip = false))
                                        leavingSub -> (slideInHorizontally(tween(250, easing = FastOutSlowInEasing)) { -it / 4 } togetherWith
                                            slideOutHorizontally(tween(250, easing = FastOutSlowInEasing)) { it })
                                            .apply { targetContentZIndex = -1f }.using(SizeTransform(clip = false))
                                        else -> (fadeIn(tween(180)) togetherWith fadeOut(tween(140))).using(SizeTransform(clip = false))
                                    }
                                }
                            },
                            label = "omni_route_content"
                        ) { (route, tab) ->
                            Box(modifier = Modifier.fillMaxSize().background(bgColor).background(canvasAmbientBrush)) {
                                when (route) {
                                    OmniRoute.About -> AdaptiveCenteredPane(isExpandedTablet || isMediumFoldable, 760.dp) {
                                        AboutScreenContent(
                                            topContentPadding = topContentPadding,
                                            listState = aboutListState,
                                            updateState = uiState.update.appUpdateState,
                                            autoCheckUpdates = uiState.update.autoCheckUpdates,
                                            onCheckForUpdates = { onAction(UpdateAction.CheckForUpdates(userInitiated = true)) },
                                            onToggleAutoCheckUpdates = { onAction(UpdateAction.SetAutoCheckUpdates(it)) },
                                            onOpenLicenses = { onAction(HomeAction.OpenLicenses) },
                                            onShowMessage = { msg -> onAction(HomeAction.ShowBanner(msg, BannerSeverity.INFO)) }
                                        )
                                    }

                                    OmniRoute.Licenses -> AdaptiveCenteredPane(isExpandedTablet || isMediumFoldable, 760.dp) {
                                        OpenSourceLicensesScreen(
                                            topContentPadding = topContentPadding,
                                            listState = licensesListState
                                        )
                                    }

                                    OmniRoute.Appearance -> AdaptiveCenteredPane(isExpandedTablet || isMediumFoldable, 760.dp) {
                                        AppearanceSettingsScreen(
                                            appearance = uiState.appearance,
                                            topContentPadding = topContentPadding,
                                            listState = appearanceListState,
                                            onAction = { onAction(it) }
                                        )
                                    }

                                    is OmniRoute.ToolWorkspace -> {
                                        val frozenState = when {
                                            liveWorkspaceState?.activeToolWorkspace == route.toolId -> liveWorkspaceState
                                            else -> lastWorkspaceState.value?.takeIf { it.activeToolWorkspace == route.toolId }
                                                ?: uiState.workspace.copy(activeToolWorkspace = route.toolId)
                                        }
                                        AdaptiveCenteredPane(isMediumFoldable, 760.dp) {
                                            ToolWorkspaceHost(frozenState, uiState.savedSignatures, onAction, workspacePlatformActions, topContentPadding)
                                        }
                                    }

                                    is OmniRoute.PipelineRunner -> {
                                        val pipe = uiState.pipeline.pipelines.find { it.id == route.pipelineId }
                                            ?: uiState.pipeline.activePipelineForRun
                                        if (pipe != null) {
                                            PipelineRunnerScreen(
                                                pipeline = pipe,
                                                stagedFiles = uiState.pipeline.pipelineStagedFiles,
                                                onPickFiles = platformActions.onPickPipelineFiles,
                                                onRemoveFile = { onAction(PipelineAction.RemoveStagedFile(it)) },
                                                onRunPipeline = { wm, pdfPwd, zipPwd -> onAction(PipelineAction.RunActive(wm, pdfPwd, zipPwd)) },
                                                onDeletePipeline = { onAction(PipelineAction.DeleteCustom(pipe.id)) },
                                                topContentPadding = topContentPadding,
                                                showDeleteConfirmDialog = pendingDeletePipelineId == pipe.id,
                                                onDismissDeleteConfirm = { pendingDeletePipelineId = null }
                                            )
                                        }
                                    }

                                    is OmniRoute.PipelineEditor -> PipelineEditorScreen(
                                        initialPipeline = uiState.pipeline.editingPipeline,
                                        routeEditingPipelineId = route.editingPipelineId,
                                        isForking = route.isForking,
                                        pipelinesLoaded = uiState.pipeline.pipelinesLoaded,
                                        onSavePipeline = { onAction(PipelineAction.SaveCustom(it)) },
                                        topContentPadding = topContentPadding,
                                        onHeaderStateChanged = { canSave, saveAction ->
                                            if (pipelineEditorCanSave != canSave) pipelineEditorCanSave = canSave
                                            pipelineEditorSaveRef.value = saveAction
                                        },
                                        onDirtyStateChanged = { dirty ->
                                            if (pipelineEditorDirty != dirty) pipelineEditorDirty = dirty
                                        }
                                    )

                                    null -> when (tab) {
                                        OmniTab.HOME -> if (isExpandedTablet) {
                                            Row(modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                                                Column(
                                                    modifier = Modifier.weight(0.42f).fillMaxHeight()
                                                        .verticalScroll(rememberScrollState()).navigationBarsPadding()
                                                        .padding(top = topContentPadding, bottom = 20.dp)
                                                ) {
                                                    HeroImportCard(
                                                        onImportClick = platformActions.onImportClick,
                                                        onCategoryClick = { mimes -> platformActions.onImportWithMimeTypes(mimes, null) }
                                                    )
                                                }
                                                Box(modifier = Modifier.weight(0.58f).fillMaxHeight()) {
                                                    HomeTabListContent(
                                                        activeTasksFlow = activeTasksFlow, recentTasks = uiState.recentTasks,
                                                        isImporting = uiState.quickImport.isImporting, topContentPadding = topContentPadding,
                                                        listState = homeListState,
                                                        historyFilterExpanded = historyFilterExpanded,
                                                        onHistoryFilterExpandedChange = { historyFilterExpanded = it },
                                                        historySearchQuery = historySearchQuery,
                                                        onHistorySearchQueryChange = { historySearchQuery = it },
                                                        selectedHistoryFilter = selectedHistoryFilter,
                                                        onSelectHistoryFilter = { selectedHistoryFilter = it },
                                                        historySelectionMode = historySelectionMode,
                                                        onHistorySelectionModeChange = { historySelectionMode = it },
                                                        selectedTaskIds = selectedTaskIds,
                                                        onSelectedTaskIdsChange = { selectedTaskIds = it },
                                                        onAction = onAction, platformActions = platformActions,
                                                        onRequestRename = openRenameDialog, onRequestOcrPreview = openOcrPreviewDialog,
                                                        onRequestCompareImages = {
                                                            savedCompareTaskId = it.id
                                                            dialogState = dialogState.copy(compareImageTask = it)
                                                        },
                                                        onRequestContinue = {
                                                            savedContinueTaskId = it.id
                                                            dialogState = dialogState.copy(continueTargetTask = it)
                                                        },
                                                        showHeroCardInList = false, horizontalPadding = 0.dp, hasBottomNav = false
                                                    )
                                                }
                                            }
                                        } else {
                                            AdaptiveCenteredPane(isMediumFoldable, 700.dp) {
                                                HomeTabListContent(
                                                    activeTasksFlow = activeTasksFlow, recentTasks = uiState.recentTasks,
                                                    isImporting = uiState.quickImport.isImporting, topContentPadding = topContentPadding,
                                                    listState = homeListState,
                                                    historyFilterExpanded = historyFilterExpanded,
                                                    onHistoryFilterExpandedChange = { historyFilterExpanded = it },
                                                    historySearchQuery = historySearchQuery,
                                                    onHistorySearchQueryChange = { historySearchQuery = it },
                                                    selectedHistoryFilter = selectedHistoryFilter,
                                                    onSelectHistoryFilter = { selectedHistoryFilter = it },
                                                    historySelectionMode = historySelectionMode,
                                                    onHistorySelectionModeChange = { historySelectionMode = it },
                                                    selectedTaskIds = selectedTaskIds,
                                                    onSelectedTaskIdsChange = { selectedTaskIds = it },
                                                    onAction = onAction, platformActions = platformActions,
                                                    onRequestRename = openRenameDialog, onRequestOcrPreview = openOcrPreviewDialog,
                                                    onRequestCompareImages = {
                                                        savedCompareTaskId = it.id
                                                        dialogState = dialogState.copy(compareImageTask = it)
                                                    },
                                                    onRequestContinue = {
                                                        savedContinueTaskId = it.id
                                                        dialogState = dialogState.copy(continueTargetTask = it)
                                                    }
                                                )
                                            }
                                        }

                                        OmniTab.TOOLS -> if (isExpandedTablet) {
                                            Row(modifier = Modifier.fillMaxSize()) {
                                                Box(modifier = Modifier.weight(0.45f).fillMaxHeight()) {
                                                    ToolsTabHost(
                                                        uiState, toolsTopTabIdx, { toolsTopTabIdx = it }, toolsWorkflowGroupIdx, { toolsWorkflowGroupIdx = it },
                                                        toolsSearchQuery, { toolsSearchQuery = it }, toolsMatrixCategoryIdx, { toolsMatrixCategoryIdx = it },
                                                        true, adaptiveCategoryColumns, false, topContentPadding, toolsListState, uiState.recentToolIds, onAction
                                                    )
                                                }
                                                Box(modifier = Modifier.width(0.67.dp).fillMaxHeight().padding(top = topContentPadding).background(omniColors.hairlineDivider))
                                                Box(
                                                    modifier = Modifier
                                                        .weight(0.55f)
                                                        .fillMaxHeight()
                                                        .clipToBounds()
                                                        .graphicsLayer {
                                                            if (!reducedMotion && isToolVisibleOnTablet && backGestureProgress > 0f) {
                                                                val p = backGestureProgress
                                                                val dir = if (backGestureEdge == BackEventCompat.EDGE_RIGHT) -1f else 1f
                                                                scaleX = 1f - p * 0.05f
                                                                scaleY = 1f - p * 0.05f
                                                                translationX = dir * p * 28.dp.toPx()
                                                            }
                                                        }
                                                ) {
                                                    val tabletTool = liveWorkspaceState?.activeToolWorkspace
                                                    if (tabletTool != null) {
                                                        key(tabletTool) {
                                                            ToolWorkspaceHost(liveWorkspaceState, uiState.savedSignatures, onAction, workspacePlatformActions, topContentPadding)
                                                        }
                                                    } else TabletWorkspaceEmptyPane(modifier = Modifier.padding(top = topContentPadding))
                                                }
                                            }
                                        } else {
                                            AdaptiveCenteredPane(isMediumFoldable, 760.dp) {
                                                ToolsTabHost(
                                                    uiState, toolsTopTabIdx, { toolsTopTabIdx = it }, toolsWorkflowGroupIdx, { toolsWorkflowGroupIdx = it },
                                                    toolsSearchQuery, { toolsSearchQuery = it }, toolsMatrixCategoryIdx, { toolsMatrixCategoryIdx = it },
                                                    false, adaptiveCategoryColumns, true, topContentPadding, toolsListState, uiState.recentToolIds, onAction
                                                )
                                            }
                                        }

                                        OmniTab.SETTINGS -> AdaptiveCenteredPane(isExpandedTablet || isMediumFoldable, 760.dp) {
                                            SettingsTabHost(uiState, topContentPadding, settingsListState, onAction, platformActions.onPickBackupImport)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        val topTitle = when (displayedSecondaryRoute) {
            OmniRoute.About -> strings.mediaExtras.settingsAboutTitle
            OmniRoute.Appearance -> strings.v140.settingsAppearanceTitle
            OmniRoute.Licenses -> strings.v140.aboutLicensesTitle
            is OmniRoute.ToolWorkspace -> ToolUiRegistry.title(displayedSecondaryRoute.toolId, strings)
            is OmniRoute.PipelineRunner -> activePipelineForHeader?.let { pipe ->
                if (pipe.isBuiltIn) strings.v120.builtInPipelineName(pipe.builtInKey.orEmpty()) else pipe.name
            }.orEmpty()
            is OmniRoute.PipelineEditor -> {
                val editing = uiState.pipeline.editingPipeline
                val isEditingExisting = editing != null && !editing.isBuiltIn && !displayedSecondaryRoute.isForking
                if (isEditingExisting) strings.v120.pipelineEditTitle else strings.v120.pipelineBuilderTitle
            }
            null -> {
                val activeTabletWorkspace = uiState.workspace.activeToolWorkspace
                if (isToolVisibleOnTablet && activeTabletWorkspace != null) {
                    ToolUiRegistry.title(activeTabletWorkspace, strings)
                } else when (uiState.selectedTab) {
                    OmniTab.HOME -> "OmniFormat"
                    OmniTab.TOOLS -> strings.tabTools
                    OmniTab.SETTINGS -> strings.tabSettings
                }
            }
        }
        val showSubPageBack = displayedSecondaryRoute != null || isToolVisibleOnTablet
        val blurLayer = if (enableRealBackdropBlur) backdropLayer else null
        val topBarTrailing = buildHomeTopBarTrailing(
            displayedSecondaryRoute = displayedSecondaryRoute,
            selectedTab = uiState.selectedTab,
            activePipelineForHeader = activePipelineForHeader,
            pipelineEditorCanSave = pipelineEditorCanSave,
            backdropLayer = blurLayer,
            onAction = onAction,
            onRequestDeletePipeline = { pendingDeletePipelineId = it },
            onSavePipelineClick = { pipelineEditorSaveRef.value?.invoke() }
        )

        FloatingLiquidGlassTopBar(
            title = topTitle,
            isSecondaryTitle = showSubPageBack,
            showBackButton = showSubPageBack,
            backDescription = strings.navBackDesc,
            onBackClick = requestBackNavigation,
            backdropLayer = blurLayer,
            isScrolled = isTopBarScrolled,
            startContentPadding = if (isExpandedTablet) navRailReservedWidth + 20.dp else 20.dp,
            modifier = Modifier.align(Alignment.TopCenter),
            trailingContent = topBarTrailing,
            compactHeight = windowMetrics.isCompactHeight
        )

        // Expanded tablet nav rail remains persistently visible across every secondary route.
        if (isExpandedTablet) {
            FloatingGlassNavRail(
                selectedTab = uiState.selectedTab,
                onSelectTab = { onAction(HomeAction.SelectTab(it)) },
                backdropLayer = blurLayer,
                compactHeight = windowMetrics.isCompactHeight,
                modifier = Modifier.align(Alignment.CenterStart)
            )
        } else {
            AnimatedVisibility(
                visible = displayedSecondaryRoute == null,
                enter = if (reducedMotion) fadeIn(snap()) else slideInVertically(tween(220)) { it } + fadeIn(tween(180)),
                exit = if (reducedMotion) fadeOut(snap()) else slideOutVertically(tween(180)) { it } + fadeOut(tween(140)),
                modifier = Modifier.align(Alignment.BottomCenter)
            ) {
                FloatingGlassNavBar(
                    selectedTab = uiState.selectedTab,
                    onSelectTab = { onAction(HomeAction.SelectTab(it)) },
                    backdropLayer = blurLayer,
                    compactHeight = windowMetrics.isCompactHeight
                )
            }
        }

        HomeSnackbarHost(
            hostState = snackbarHostState,
            isExpandedTablet = isExpandedTablet,
            bottomPadding = resolveSnackbarBottomPadding(displayedSecondaryRoute, isExpandedTablet, isToolVisibleOnTablet),
            modifier = Modifier.align(Alignment.BottomCenter)
        )
    }

    val effectiveRenameTask = dialogState.renameTargetTask
        ?: savedRenameTaskId?.let { id -> uiState.recentTasks.find { it.id == id } }
    val effectiveCompareTask = dialogState.compareImageTask
        ?: savedCompareTaskId?.let { id -> uiState.recentTasks.find { it.id == id } }
    val effectivePreviewOcrTask = dialogState.previewOcrTask
        ?: savedPreviewOcrTaskId?.let { id -> uiState.recentTasks.find { it.id == id } }
    val effectiveContinueTask = dialogState.continueTargetTask
        ?: savedContinueTaskId?.let { id -> uiState.recentTasks.find { it.id == id } }
    LaunchedEffect(savedPreviewOcrTaskId, effectivePreviewOcrTask?.id) {
        val needsOcrReload = dialogState.previewOcrTask == null &&
            dialogState.previewOcrText == null &&
            !dialogState.previewOcrLoading
        if (effectivePreviewOcrTask != null && needsOcrReload) {
            openOcrPreviewDialog(effectivePreviewOcrTask)
        }
    }
    val effectiveDialogState = dialogState.copy(
        renameTargetTask = effectiveRenameTask,
        renameDraft = savedRenameDraft,
        compareImageTask = effectiveCompareTask,
        previewOcrTask = effectivePreviewOcrTask,
        continueTargetTask = effectiveContinueTask
    )

    HomeDialogsHost(
        uiState = uiState,
        dialogState = effectiveDialogState,
        onAction = onAction,
        platformActions = platformActions,
        onRenameDraftChange = {
            savedRenameDraft = it
            dialogState = dialogState.copy(renameDraft = it)
        },
        onDismissRename = {
            savedRenameTaskId = null
            savedRenameDraft = ""
            dialogState = dialogState.copy(renameTargetTask = null)
        },
        onDismissCompare = {
            savedCompareTaskId = null
            dialogState = dialogState.copy(compareImageTask = null)
        },
        onDismissOcrPreview = {
            savedPreviewOcrTaskId = null
            dialogState = dialogState.copy(previewOcrTask = null)
        },
        onDismissContinue = {
            savedContinueTaskId = null
            dialogState = dialogState.copy(continueTargetTask = null)
        }
    )

    if (showDiscardPipelineDialog) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showDiscardPipelineDialog = false },
            shape = com.omniformat.app.ui.components.squircleShape(24f),
            containerColor = LocalOmniColors.current.sheetCardBackground,
            title = {
                androidx.compose.material3.Text(
                    text = strings.v150.pipelineDiscardTitle,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.Bold
                )
            },
            text = {
                androidx.compose.material3.Text(
                    text = strings.v150.pipelineDiscardBody,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    onClick = {
                        showDiscardPipelineDialog = false
                        onAction(HomeAction.PopSecondaryRoute)
                    }
                ) {
                    androidx.compose.material3.Text(
                        text = strings.v150.pipelineDiscardConfirm,
                        color = LocalOmniColors.current.dangerInk,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold
                    )
                }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(
                    onClick = { showDiscardPipelineDialog = false }
                ) {
                    androidx.compose.material3.Text(
                        text = strings.v150.pipelineDiscardCancel,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold
                    )
                }
            }
        )
    }
}

@Composable
private fun AdaptiveCenteredPane(constrain: Boolean, maxWidth: Dp, content: @Composable () -> Unit) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Box(modifier = if (constrain) Modifier.fillMaxHeight().widthIn(max = maxWidth) else Modifier.fillMaxSize()) {
            content()
        }
    }
}

@Composable
private fun ToolWorkspaceHost(
    state: WorkspaceUiState,
    savedSignatures: List<SavedSignatureItem>,
    onAction: (OmniUiAction) -> Unit,
    platformActions: WorkspacePlatformActions,
    topContentPadding: Dp
) {
    ToolWorkspaceContent(
        state = state,
        savedSignatures = savedSignatures,
        onAction = { onAction(it) },
        platformActions = platformActions,
        topContentPadding = topContentPadding
    )
}
