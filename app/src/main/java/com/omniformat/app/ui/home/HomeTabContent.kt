package com.omniformat.app.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.omniformat.app.domain.model.ConversionTask
import com.omniformat.app.domain.model.MediaCategory
import com.omniformat.app.domain.model.TaskStatus
import com.omniformat.app.domain.model.ToolWorkspaceId
import com.omniformat.app.ui.components.HeroImportCard
import com.omniformat.app.ui.components.OmniCard
import com.omniformat.app.ui.components.OmniSearchBar
import com.omniformat.app.ui.components.OmniSelectableTile
import com.omniformat.app.ui.components.OmniUiIcons
import com.omniformat.app.ui.components.SettingsCardsColumn
import com.omniformat.app.ui.components.TaskRecordCard
import com.omniformat.app.ui.components.liquidPressScale
import com.omniformat.app.ui.components.omniHeading
import com.omniformat.app.ui.components.omniMinTouchTarget
import com.omniformat.app.ui.components.resolveAdaptiveTileCornerDp
import com.omniformat.app.ui.components.squircleShape
import com.omniformat.app.ui.theme.LocalOmniColors
import com.omniformat.app.ui.theme.LocalOmniStrings
import com.omniformat.app.ui.tools.ToolsTabContent
import kotlinx.coroutines.flow.StateFlow

@Composable
internal fun ToolsTabHost(
    uiState: HomeUiState,
    selectedTopTabIdx: Int,
    onSelectTopTabIdx: (Int) -> Unit,
    selectedWorkflowGroupIdx: Int,
    onSelectWorkflowGroupIdx: (Int) -> Unit,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    selectedMatrixCategoryIdx: Int,
    onSelectMatrixCategoryIdx: (Int) -> Unit,
    highlightSelectedTool: Boolean,
    categoryColumns: Int,
    hasBottomNav: Boolean,
    topContentPadding: Dp,
    listState: LazyListState,
    recentToolIds: List<ToolWorkspaceId> = emptyList(),
    onAction: (OmniUiAction) -> Unit
) {
    ToolsTabContent(
        onOpenToolWorkspace = { onAction(WorkspaceAction.Open(it)) },
        recipes = uiState.recipes,
        onOpenRecipe = { onAction(WorkspaceAction.OpenRecipe(it)) },
        onDeleteRecipe = { onAction(WorkspaceAction.DeleteRecipe(it)) },
        pipelines = uiState.pipeline.pipelines,
        onOpenPipeline = { onAction(PipelineAction.OpenRunner(it)) },
        onCreatePipeline = { onAction(PipelineAction.OpenBuilder(null, false)) },
        selectedTopTabIdx = selectedTopTabIdx,
        onSelectTopTabIdx = onSelectTopTabIdx,
        selectedWorkflowGroupIdx = selectedWorkflowGroupIdx,
        onSelectWorkflowGroupIdx = onSelectWorkflowGroupIdx,
        searchQuery = searchQuery,
        onSearchQueryChange = onSearchQueryChange,
        selectedMatrixCategoryIdx = selectedMatrixCategoryIdx,
        onSelectMatrixCategoryIdx = onSelectMatrixCategoryIdx,
        selectedToolId = if (highlightSelectedTool) uiState.workspace.activeToolWorkspace else null,
        categoryColumns = categoryColumns,
        hasBottomNav = hasBottomNav,
        topContentPadding = topContentPadding,
        listState = listState,
        recentToolIds = recentToolIds
    )
}

@Composable
internal fun SettingsTabHost(
    uiState: HomeUiState,
    topContentPadding: Dp,
    listState: LazyListState,
    onAction: (OmniUiAction) -> Unit,
    onPickBackupImport: () -> Unit
) {
    val appearance = uiState.appearance
    SettingsCardsColumn(
        appLanguage = appearance.appLanguage,
        onSelectLanguage = { onAction(SettingsAction.SelectLanguage(it)) },
        themeMode = appearance.themeMode,
        onSelectThemeMode = { onAction(SettingsAction.SelectThemeMode(it)) },
        dynamicColorEnabled = appearance.dynamicColorEnabled,
        colorStyle = appearance.colorStyle,
        duotonePreset = appearance.duotonePreset,
        onSwitchToSingleColorTheme = { onAction(SettingsAction.SwitchToSingleColorTheme) },
        liquidGlassLevel = appearance.liquidGlassLevel,
        cornerRadiusDp = appearance.cornerRadiusDp,
        outputSubfolder = appearance.outputSubfolder,
        onSaveOutputSubfolder = { onAction(SettingsAction.SaveOutputSubfolder(it)) },
        cacheSizeText = appearance.cacheSizeText,
        onClearCache = { onAction(SettingsAction.ClearCache) },
        recentTasksCount = uiState.recentTasks.size,
        onClearHistory = { onAction(SettingsAction.ClearHistory) },
        lifetimeConvertedCount = appearance.lifetimeConvertedCount,
        lifetimeSavedBytes = appearance.lifetimeSavedBytes,
        onOpenBackupExport = { onAction(SettingsAction.OpenBackupExport) },
        onPickBackupImport = onPickBackupImport,
        onOpenAppearance = { onAction(SettingsAction.OpenAppearance) },
        onOpenAbout = { onAction(HomeAction.OpenAbout) },
        widgetHideFilename = appearance.widgetHideFilename,
        onToggleWidgetHideFilename = { onAction(SettingsAction.SetWidgetHideFilename(it)) },
        topContentPadding = topContentPadding,
        listState = listState
    )
}

/**
 * Primary Home tab feed showing the hero import card (on phone/foldable), active tasks,
 * retry/batch bars, filterable history, and editorial empty state.
 */
@Composable
internal fun HomeTabListContent(
    activeTasksFlow: StateFlow<List<ConversionTask>>,
    recentTasks: List<ConversionTask>,
    isImporting: Boolean,
    topContentPadding: Dp,
    listState: LazyListState,
    historyFilterExpanded: Boolean,
    onHistoryFilterExpandedChange: (Boolean) -> Unit,
    historySearchQuery: String,
    onHistorySearchQueryChange: (String) -> Unit,
    selectedHistoryFilter: HomeHistoryFilter,
    onSelectHistoryFilter: (HomeHistoryFilter) -> Unit,
    historySelectionMode: Boolean,
    onHistorySelectionModeChange: (Boolean) -> Unit,
    selectedTaskIds: Set<String>,
    onSelectedTaskIdsChange: (Set<String>) -> Unit,
    onAction: (OmniUiAction) -> Unit,
    platformActions: HomePlatformActions,
    onRequestRename: (ConversionTask) -> Unit,
    onRequestOcrPreview: (ConversionTask) -> Unit,
    onRequestCompareImages: (ConversionTask) -> Unit,
    onRequestContinue: (ConversionTask) -> Unit,
    showHeroCardInList: Boolean = true,
    horizontalPadding: Dp = 20.dp,
    hasBottomNav: Boolean = true
) {
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    val activeTasks by activeTasksFlow.collectAsStateWithLifecycle()
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val haptic = LocalHapticFeedback.current
    var isBatchZipping by remember { mutableStateOf(false) }
    var showClearHistoryConfirm by remember { mutableStateOf(false) }
    val filteredRecentTasks = remember(recentTasks, historySearchQuery, selectedHistoryFilter) {
        filterRecentTasks(recentTasks, historySearchQuery, selectedHistoryFilter)
    }
    val retryableFailedCount = remember(recentTasks) {
        recentTasks.count {
            it.status == TaskStatus.FAILED &&
                !it.requiresPassword &&
                it.sourcePaths.isNotEmpty()
        }
    }
    val latestFilterExpanded by rememberUpdatedState(onHistoryFilterExpandedChange)
    val latestSearchQuery by rememberUpdatedState(onHistorySearchQueryChange)
    val latestSelectFilter by rememberUpdatedState(onSelectHistoryFilter)
    val latestSelectionMode by rememberUpdatedState(onHistorySelectionModeChange)
    val latestSelectedTaskIds by rememberUpdatedState(onSelectedTaskIdsChange)
    val validRecentIds = remember(recentTasks) { recentTasks.mapTo(HashSet(recentTasks.size)) { it.id } }
    LaunchedEffect(recentTasks) {
        if (recentTasks.isEmpty()) {
            latestFilterExpanded(false)
            latestSearchQuery("")
            latestSelectFilter(HomeHistoryFilter.ALL)
            latestSelectionMode(false)
            latestSelectedTaskIds(emptySet())
            showClearHistoryConfirm = false
        } else if (selectedTaskIds.isNotEmpty()) {
            val pruned = selectedTaskIds.filterTo(HashSet()) { it in validRecentIds }
            if (pruned.size != selectedTaskIds.size) {
                latestSelectedTaskIds(pruned)
            }
        }
    }
    BackHandler(enabled = historySelectionMode) {
        onHistorySelectionModeChange(false)
        onSelectedTaskIdsChange(emptySet())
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
                    onImportClick = platformActions.onImportClick,
                    onCategoryClick = { mimes -> platformActions.onImportWithMimeTypes(mimes, null) }
                )
            }
        }

        if (isImporting) {
            item(key = "importing_indicator", contentType = "importing_indicator") {
                OmniCard(
                    shape = squircleShape(omniColors.cardCornerRadiusDp),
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
                    showLiveDot = true,
                    actionLabel = if (activeTasks.size >= 2) strings.v131.batchCancelAllAction else null,
                    actionIcon = OmniUiIcons.Close,
                    onActionClick = if (activeTasks.size >= 2) {
                        { onAction(HomeAction.CancelAllActiveTasks) }
                    } else null
                )
            }

            items(
                items = activeTasks,
                key = { it.id },
                contentType = { "active_task" }
            ) { task ->
                TaskRecordCard(
                    task = task,
                    onDelete = { onAction(HomeAction.DeleteTask(it)) },
                    onCancel = { onAction(HomeAction.CancelTask(it)) },
                    onShare = platformActions.onShareTask,
                    onOpen = platformActions.onOpenTask,
                    onRename = onRequestRename,
                    onPreviewOcrText = onRequestOcrPreview,
                    onCompareImages = onRequestCompareImages,
                    onRetry = { onAction(HomeAction.RetryTask(it)) },
                    onContinue = onRequestContinue,
                    onInspectFile = { onAction(HomeAction.InspectTaskFile(it)) },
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
                onActionClick = { showClearHistoryConfirm = true },
                showSelectToggle = recentTasks.isNotEmpty(),
                selectionMode = historySelectionMode,
                onToggleSelectMode = {
                    onHistorySelectionModeChange(!historySelectionMode)
                    onSelectedTaskIdsChange(emptySet())
                },
                showFilterToggle = recentTasks.isNotEmpty(),
                filterExpanded = historyFilterExpanded || filterActive,
                onToggleFilter = {
                    if (historyFilterExpanded && !filterActive) {
                        onHistoryFilterExpandedChange(false)
                    } else if (historyFilterExpanded && filterActive) {
                        onHistorySearchQueryChange("")
                        onSelectHistoryFilter(HomeHistoryFilter.ALL)
                        onHistoryFilterExpandedChange(false)
                    } else {
                        onHistoryFilterExpandedChange(true)
                    }
                }
            )
        }

        if (!historySelectionMode && retryableFailedCount >= 1) {
            item(key = "recent_retry_failed_bar", contentType = "retry_failed_bar") {
                val barShape = remember(omniColors.cardCornerRadiusDp) {
                    squircleShape(
                        resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, ratio = 0.62f, minDp = 10f, maxDp = 18f)
                    )
                }
                val retryAccent = omniColors.accentInk
                val retryContainer = if (omniColors.isDuotoneTheme) {
                    omniColors.accentContainer
                } else {
                    omniColors.cardBackground
                }
                val retryBorder = if (omniColors.accentOutline != Color.Transparent && omniColors.isDuotoneTheme) {
                    omniColors.accentOutline
                } else {
                    omniColors.hairlineDivider
                }
                val interaction = remember { MutableInteractionSource() }
                val haptic = LocalHapticFeedback.current
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .liquidPressScale(interaction, pressedScaleX = 0.98f, pressedScaleY = 0.97f)
                        .clip(barShape)
                        .background(retryContainer)
                        .border(if (omniColors.isDuotoneTheme) 0.9.dp else 0.7.dp, retryBorder, barShape)
                        .clickable(interactionSource = interaction, indication = null, role = Role.Button) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onAction(HomeAction.RetryAllFailedTasks)
                        }
                        .padding(horizontal = 14.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = OmniUiIcons.Refresh,
                        contentDescription = null,
                        tint = retryAccent,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = strings.v131.batchRetryFailedAction(retryableFailedCount),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = retryAccent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        if (recentTasks.isNotEmpty() && historySelectionMode) {
            item(key = "recent_batch_bar", contentType = "history_batch_bar") {
                val visibleIds = filteredRecentTasks.map { it.id }
                val allVisibleSelected = visibleIds.isNotEmpty() && visibleIds.all { it in selectedTaskIds }
                val selectedTasks = recentTasks.filter { it.id in selectedTaskIds }
                val shareableSelected = selectedTasks.filter {
                    it.status == TaskStatus.COMPLETED &&
                        !it.isExtractArchive &&
                        !it.outputUriString.isNullOrBlank()
                }
                HomeHistoryBatchActionBar(
                    selectedCount = selectedTaskIds.size,
                    totalCount = filteredRecentTasks.size,
                    allSelected = allVisibleSelected,
                    canShare = shareableSelected.isNotEmpty() && !isBatchZipping,
                    canDelete = selectedTaskIds.isNotEmpty() && !isBatchZipping,
                    isZipping = isBatchZipping,
                    onToggleSelectAll = {
                        onSelectedTaskIdsChange(if (allVisibleSelected) emptySet() else visibleIds.toSet())
                    },
                    onDone = {
                        onHistorySelectionModeChange(false)
                        onSelectedTaskIdsChange(emptySet())
                    },
                    onShare = { platformActions.onBatchShareTasks(shareableSelected) },
                    onZipShare = {
                        isBatchZipping = true
                        platformActions.onBatchZipShareTasks(shareableSelected) {
                            isBatchZipping = false
                        }
                    },
                    onDelete = {
                        val toRemove = selectedTaskIds
                        onHistorySelectionModeChange(false)
                        onSelectedTaskIdsChange(emptySet())
                        onAction(HomeAction.BatchDeleteTasks(toRemove))
                    }
                )
            }
        }

        if (recentTasks.isNotEmpty() &&
            (historyFilterExpanded || historySearchQuery.isNotBlank() || selectedHistoryFilter != HomeHistoryFilter.ALL)
        ) {
            item(key = "recent_filter_panel", contentType = "history_filter") {
                HomeHistoryFilterPanel(
                    query = historySearchQuery,
                    onQueryChange = onHistorySearchQueryChange,
                    selectedFilter = selectedHistoryFilter,
                    onSelectFilter = onSelectHistoryFilter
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
                    shape = squircleShape(omniColors.cardCornerRadiusDp),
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
                                onHistorySearchQueryChange("")
                                onSelectHistoryFilter(HomeHistoryFilter.ALL)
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
                    onDelete = { onAction(HomeAction.DeleteTask(it)) },
                    onCancel = { onAction(HomeAction.CancelTask(it)) },
                    onShare = platformActions.onShareTask,
                    onOpen = platformActions.onOpenTask,
                    onRename = onRequestRename,
                    onPreviewOcrText = onRequestOcrPreview,
                    onCompareImages = onRequestCompareImages,
                    onRetry = { onAction(HomeAction.RetryTask(it)) },
                    onContinue = onRequestContinue,
                    onInspectFile = { onAction(HomeAction.InspectTaskFile(it)) },
                    selectionMode = historySelectionMode,
                    selected = task.id in selectedTaskIds,
                    onToggleSelect = { id ->
                        onSelectedTaskIdsChange(
                            if (id in selectedTaskIds) selectedTaskIds - id else selectedTaskIds + id
                        )
                    },
                    onLongPressSelect = { id ->
                        onHistorySelectionModeChange(true)
                        onSelectedTaskIdsChange(selectedTaskIds + id)
                    }
                )
            }
        }

        item(key = "bottom_spacer") {
            Spacer(modifier = Modifier.height(16.dp))
        }
    }

    if (showClearHistoryConfirm && recentTasks.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { showClearHistoryConfirm = false },
            containerColor = omniColors.sheetCardBackground,
            shape = squircleShape(omniColors.cardCornerRadiusDp),
            title = { Text(strings.v140.confirmClearHistoryTitle) },
            text = { Text(strings.v140.confirmClearHistoryDesc) },
            confirmButton = {
                TextButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        showClearHistoryConfirm = false
                        onAction(SettingsAction.ClearHistory)
                    }
                ) {
                    Text(
                        text = strings.clearHistoryAction,
                        color = omniColors.dangerInk,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearHistoryConfirm = false }) {
                    Text(strings.customColorCancel)
                }
            }
        )
    }
}

@Composable
private fun EmptyRecentStateCard() {
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    val primary = MaterialTheme.colorScheme.primary
    val sheetShape = squircleShape(14f)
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
        shape = squircleShape(omniColors.cardCornerRadiusDp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 22.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .width(136.dp)
                    .height(92.dp),
                contentAlignment = Alignment.Center
            ) {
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
                                        omniColors.accentInk.copy(alpha = 0.72f)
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
                                        omniColors.accentInk.copy(alpha = 0.55f)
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
                        tint = omniColors.accentInk,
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
    actionIcon: ImageVector = OmniUiIcons.DeleteOutline,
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
        squircleShape((omniColors.cardCornerRadiusDp * 0.42f).coerceIn(6f, 11f))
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
                modifier = Modifier
                    .weight(1f, fill = false)
                    .omniHeading()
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
                    omniColors.accentContainer
                } else {
                    omniColors.secondaryCardBackground.copy(alpha = if (omniColors.isDark) 0.72f else 0.78f)
                }
                val selectFg = if (selectionMode) {
                    omniColors.accentInk
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
                Box(
                    modifier = Modifier
                        .omniMinTouchTarget()
                        .clickable(
                            interactionSource = selectInteraction,
                            indication = null,
                            role = Role.Button
                        ) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onToggleSelectMode()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .liquidPressScale(selectInteraction, pressedScaleX = 0.90f, pressedScaleY = 0.90f)
                            .size(28.dp)
                            .clip(badgeShape)
                            .background(selectBg)
                            .border(0.6.dp, if (selectionMode) selectFg.copy(alpha = 0.4f) else omniColors.hairlineDivider, badgeShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (selectionMode) OmniUiIcons.Close else OmniUiIcons.Checklist,
                            contentDescription = strings.mediaExtras.historySelectToggleDesc,
                            tint = selectFg,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
            }
            if (showFilterToggle && onToggleFilter != null) {
                val filterInteraction = remember { MutableInteractionSource() }
                val filterBg = if (filterExpanded) {
                    omniColors.accentContainer
                } else {
                    omniColors.secondaryCardBackground.copy(alpha = if (omniColors.isDark) 0.72f else 0.78f)
                }
                val filterFg = if (filterExpanded) {
                    omniColors.accentInk
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
                Box(
                    modifier = Modifier
                        .omniMinTouchTarget()
                        .clickable(
                            interactionSource = filterInteraction,
                            indication = null,
                            role = Role.Button
                        ) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onToggleFilter()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .liquidPressScale(filterInteraction, pressedScaleX = 0.90f, pressedScaleY = 0.90f)
                            .size(28.dp)
                            .clip(badgeShape)
                            .background(filterBg)
                            .border(0.6.dp, if (filterExpanded) filterFg.copy(alpha = 0.4f) else omniColors.hairlineDivider, badgeShape),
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
                    .omniMinTouchTarget()
                    .liquidPressScale(clearInteraction, pressedScaleX = 0.92f, pressedScaleY = 0.92f)
                    .clip(badgeShape)
                    .background(omniColors.secondaryCardBackground.copy(alpha = if (omniColors.isDark) 0.72f else 0.78f))
                    .border(0.6.dp, omniColors.hairlineDivider, badgeShape)
                    .clickable(interactionSource = clearInteraction, indication = null, role = Role.Button) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onActionClick()
                    }
                    .padding(horizontal = 9.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = actionIcon,
                    contentDescription = null,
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
                    overflow = TextOverflow.Ellipsis,
                    softWrap = false
                )
            }
        }
    }
}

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
            HomeHistoryFilter.AUDIO -> task.sourceFormat.category == MediaCategory.AUDIO ||
                task.targetFormat.category == MediaCategory.AUDIO
            HomeHistoryFilter.VIDEO -> task.sourceFormat.category == MediaCategory.VIDEO ||
                task.targetFormat.category == MediaCategory.VIDEO
            HomeHistoryFilter.IMAGE -> task.sourceFormat.category == MediaCategory.IMAGE ||
                task.targetFormat.category == MediaCategory.IMAGE
            HomeHistoryFilter.DOCUMENT -> task.sourceFormat.category == MediaCategory.DOCUMENT ||
                task.targetFormat.category == MediaCategory.DOCUMENT
            HomeHistoryFilter.ARCHIVE -> task.sourceFormat.category == MediaCategory.ARCHIVE ||
                task.targetFormat.category == MediaCategory.ARCHIVE
            HomeHistoryFilter.FONT -> task.sourceFormat.category == MediaCategory.FONT ||
                task.targetFormat.category == MediaCategory.FONT
            HomeHistoryFilter.OTHER -> task.sourceFormat.category == MediaCategory.SUBTITLE ||
                task.sourceFormat.category == MediaCategory.DATA ||
                task.targetFormat.category == MediaCategory.SUBTITLE ||
                task.targetFormat.category == MediaCategory.DATA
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
    val cardShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(omniColors.cardCornerRadiusDp)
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
            val focusManager = LocalFocusManager.current
            OmniSearchBar(
                value = query,
                onValueChange = onQueryChange,
                placeholder = strings.workflowExtras.historySearchPlaceholder,
                clearContentDescription = strings.workflowExtras.historyFilterResetAction,
                onImeAction = { focusManager.clearFocus() },
                modifier = Modifier.fillMaxWidth()
            )
            val isLargeFont = LocalDensity.current.fontScale >= 1.25f
            val hasLongFilterLabel = remember(filterOptions) {
                filterOptions.any { it.second.length >= 6 }
            }
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val narrowForLongLabel = hasLongFilterLabel && maxWidth < 320.dp
                val columns = if (isLargeFont || maxWidth < 260.dp || narrowForLongLabel) 2 else 4
                val tileFontSp = if (columns == 2) 12.5f else 11.5f
                val tilePad = if (columns == 2) 8.dp else 4.dp
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    filterOptions.chunked(columns).forEach { rowItems ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            rowItems.forEach { (filter, label) ->
                                val isSelected = filter == selectedFilter
                                OmniSelectableTile(
                                    title = label,
                                    selected = isSelected,
                                    onClick = { if (!isSelected) onSelectFilter(filter) },
                                    compact = true,
                                    minHeight = 48.dp,
                                    titleFontSizeSp = tileFontSp,
                                    horizontalPaddingOverride = tilePad,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            repeat(columns - rowItems.size) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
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
    val accent = omniColors.accentInk
    val cardShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(omniColors.cardCornerRadiusDp)
    }
    val btnShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(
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
                            .omniMinTouchTarget()
                            .clickable(role = Role.Button) {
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
                            .omniMinTouchTarget()
                            .clickable(role = Role.Button) {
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
                    containerColor = omniColors.dangerContainer.copy(alpha = 0.82f),
                    contentColor = omniColors.dangerInk,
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
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    containerColor: Color,
    contentColor: Color,
    shape: Shape,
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
            .heightIn(min = 48.dp)
            .clip(shape)
            .background(bg)
            .border(0.55.dp, omniColors.hairlineDivider, shape)
            .clickable(enabled = enabled && !loading, role = Role.Button) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }
            .padding(horizontal = 8.dp, vertical = 6.dp),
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
