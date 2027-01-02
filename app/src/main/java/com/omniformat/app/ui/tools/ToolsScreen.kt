package com.omniformat.app.ui.tools

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniformat.app.domain.model.AppDistribution
import com.omniformat.app.domain.model.ConversionPipeline
import com.omniformat.app.domain.model.ConversionRecipe
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.MediaCategory
import com.omniformat.app.domain.model.PipelineStepKind
import com.omniformat.app.domain.model.ToolWorkspaceId
import com.omniformat.app.domain.routing.FormatRouter
import com.omniformat.app.ui.components.AsymmetricSquircleShape
import com.omniformat.app.ui.components.CompactSpecFormatGrid
import com.omniformat.app.ui.components.LiquidGlassCapsuleSelector
import com.omniformat.app.ui.components.OmniBrandIcons
import com.omniformat.app.ui.components.OmniCard
import com.omniformat.app.ui.components.OmniPrimaryButton
import com.omniformat.app.ui.components.OmniSearchBar
import com.omniformat.app.ui.components.OmniSelectableTile
import com.omniformat.app.ui.components.OmniSheetDragHandle
import com.omniformat.app.ui.components.PipelineSummaryCard
import com.omniformat.app.ui.components.PrecisionCategoryGrid
import com.omniformat.app.ui.components.SpecFormatCell
import com.omniformat.app.ui.components.liquidPressScale
import com.omniformat.app.ui.components.omniHeading
import com.omniformat.app.ui.components.pressSurfaceGlow
import com.omniformat.app.ui.components.resolveAdaptiveTileCornerDp
import com.omniformat.app.ui.components.sheetBoundaryBorder
import com.omniformat.app.ui.components.squircleShape
import com.omniformat.app.ui.theme.LocalOmniColors
import com.omniformat.app.ui.theme.LocalOmniStrings
import com.omniformat.app.ui.theme.OmniStrings
import com.omniformat.app.ui.theme.domainAccentFor
import kotlinx.coroutines.launch

private enum class ToolsTopTab {
    FORMATS,
    WORKFLOWS,
    FLOWS
}

private fun ToolboxGroupId.tabLabel(strings: OmniStrings): String = when (this) {
    ToolboxGroupId.FORMATS -> strings.v120.toolsTopTabFormats
    ToolboxGroupId.MEDIA -> strings.mediaExtras.toolsGroupTabMedia
    ToolboxGroupId.IMAGE -> strings.mediaExtras.toolsGroupTabImage
    ToolboxGroupId.PDF_DOC -> strings.mediaExtras.toolsGroupTabDocPdf
    ToolboxGroupId.UTILITY -> strings.v140.toolsGroupTabUtility
}

private fun ToolboxGroupId.groupTitle(strings: OmniStrings): String = when (this) {
    ToolboxGroupId.FORMATS -> strings.v120.toolsTopTabFormats
    ToolboxGroupId.MEDIA -> strings.toolsGroupMediaTitle
    ToolboxGroupId.IMAGE -> strings.toolsGroupImageTitle
    ToolboxGroupId.PDF_DOC -> strings.toolsGroupPdfTitle
    ToolboxGroupId.UTILITY -> strings.v140.toolsGroupUtilityTitle
}

private fun MediaCategory.hubToolId(): ToolWorkspaceId = when (this) {
    MediaCategory.AUDIO -> ToolWorkspaceId.CATEGORY_AUDIO
    MediaCategory.VIDEO -> ToolWorkspaceId.CATEGORY_VIDEO
    MediaCategory.IMAGE -> ToolWorkspaceId.CATEGORY_IMAGE
    MediaCategory.DOCUMENT -> ToolWorkspaceId.CATEGORY_DOCUMENT
    MediaCategory.SUBTITLE -> ToolWorkspaceId.CATEGORY_SUBTITLE
    MediaCategory.DATA -> ToolWorkspaceId.CATEGORY_DATA
    MediaCategory.ARCHIVE -> ToolWorkspaceId.CATEGORY_ARCHIVE
    MediaCategory.FONT -> ToolWorkspaceId.CATEGORY_FONT
}

private sealed interface ToolboxGridEntry {
    val stableKey: String
    val title: String
    val searchSubtitle: String
    val searchKeywords: String
    val icon: ImageVector
    val category: MediaCategory

    data class RecipeEntry(
        val recipe: ConversionRecipe,
        override val title: String,
        override val searchSubtitle: String,
        override val searchKeywords: String = "",
        override val icon: ImageVector,
        override val category: MediaCategory
    ) : ToolboxGridEntry {
        override val stableKey: String get() = "rec_${recipe.id}"
    }

    data class WorkflowEntry(
        val toolId: ToolWorkspaceId,
        override val title: String,
        override val searchSubtitle: String,
        override val searchKeywords: String = "",
        override val icon: ImageVector,
        override val category: MediaCategory
    ) : ToolboxGridEntry {
        override val stableKey: String get() = "wf_${toolId.name}"
    }
}

private data class ToolWorkflowGroup(
    val groupId: ToolboxGroupId,
    val tabLabel: String,
    val title: String,
    val workflows: List<ToolboxGridEntry.WorkflowEntry>
)

@Composable
fun ToolsTabContent(
    onOpenToolWorkspace: (ToolWorkspaceId) -> Unit,
    recipes: List<ConversionRecipe> = ConversionRecipe.BUILT_IN_PRESETS,
    onOpenRecipe: (ConversionRecipe) -> Unit = {},
    onDeleteRecipe: (String) -> Unit = {},
    pipelines: List<ConversionPipeline> = ConversionPipeline.BUILT_IN_PIPELINES,
    onOpenPipeline: (ConversionPipeline) -> Unit = {},
    onCreatePipeline: () -> Unit = {},
    selectedTopTabIdx: Int = 0,
    onSelectTopTabIdx: (Int) -> Unit = {},
    selectedWorkflowGroupIdx: Int = 0,
    onSelectWorkflowGroupIdx: (Int) -> Unit = {},
    searchQuery: String = "",
    onSearchQueryChange: (String) -> Unit = {},
    selectedMatrixCategoryIdx: Int = 0,
    onSelectMatrixCategoryIdx: (Int) -> Unit = {},
    selectedToolId: ToolWorkspaceId? = null,
    categoryColumns: Int = 2,
    hasBottomNav: Boolean = true,
    topContentPadding: Dp = 8.dp,
    listState: LazyListState = rememberLazyListState(),
    recentToolIds: List<ToolWorkspaceId> = emptyList(),
    modifier: Modifier = Modifier
) {
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    val haptic = LocalHapticFeedback.current
    val coroutineScope = rememberCoroutineScope()

    val shortcuts = remember {
        ToolUiRegistry.categoryDescriptors()
    }

    val workflowGroups = remember(strings) {
        ToolUiRegistry.workflowGroups.map { groupId ->
            ToolWorkflowGroup(
                groupId = groupId,
                tabLabel = groupId.tabLabel(strings),
                title = groupId.groupTitle(strings),
                workflows = ToolUiRegistry.visibleWorkflowDescriptors(groupId).map { descriptor ->
                    ToolboxGridEntry.WorkflowEntry(
                        toolId = descriptor.id,
                        title = descriptor.titleProvider(strings),
                        searchSubtitle = descriptor.descriptionProvider(strings),
                        searchKeywords = descriptor.searchKeywords,
                        icon = descriptor.icon,
                        category = descriptor.domainCategory
                    )
                }
            )
        }
    }

    // 2B: Pin one-tap recipes directly at the TOP of their corresponding Toolbox group
    val recipeEntriesByGroup = remember(recipes, strings) {
        val map = mutableMapOf<ToolboxGroupId, MutableList<ToolboxGridEntry.RecipeEntry>>()
        recipes.forEach { recipe ->
            if (!AppDistribution.hasOfflineOcr && recipe.toolId == ToolWorkspaceId.WORKFLOW_OCR) {
                return@forEach
            }
            val descriptor = ToolUiRegistry.descriptorFor(recipe.toolId)
            val groupId = ToolUiRegistry.recipeGroupFor(recipe.toolId)
            val title = if (recipe.isBuiltIn) {
                strings.track2.builtInRecipeName(recipe.builtInKey.orEmpty())
            } else {
                recipe.name
            }
            val sub = if (recipe.isBuiltIn) {
                strings.track2.builtInRecipeSubtitle(recipe.builtInKey.orEmpty())
            } else {
                recipe.targetFormat.label
            }
            map.getOrPut(groupId) { mutableListOf() }.add(
                ToolboxGridEntry.RecipeEntry(
                    recipe = recipe,
                    title = title,
                    searchSubtitle = sub,
                    searchKeywords = descriptor.searchKeywords,
                    icon = descriptor.icon,
                    category = descriptor.domainCategory
                )
            )
        }
        map
    }

    val combinedGroupItems = remember(workflowGroups, recipeEntriesByGroup) {
        workflowGroups.map { group ->
            val topRecipes = recipeEntriesByGroup[group.groupId].orEmpty()
            topRecipes + group.workflows
        }
    }

    val selectedTopTab = ToolsTopTab.entries[selectedTopTabIdx.coerceIn(0, ToolsTopTab.entries.lastIndex)]
    val selectedMatrixCategory = MediaCategory.entries[selectedMatrixCategoryIdx.coerceIn(0, MediaCategory.entries.lastIndex)]
    var showFormatMatrixSheet by rememberSaveable { mutableStateOf(false) }
    var pendingDeleteRecipe by remember { mutableStateOf<ToolboxGridEntry.RecipeEntry?>(null) }

    LaunchedEffect(recipes, pendingDeleteRecipe) {
        val pending = pendingDeleteRecipe ?: return@LaunchedEffect
        if (recipes.none { it.id == pending.recipe.id }) {
            pendingDeleteRecipe = null
        }
    }

    // Keep Tablet Master-Detail highlight visible when an external shortcut opens a specific tool
    val latestSelectTopTabIdx by rememberUpdatedState(onSelectTopTabIdx)
    val latestSelectWorkflowGroupIdx by rememberUpdatedState(onSelectWorkflowGroupIdx)
    LaunchedEffect(selectedToolId) {
        val id = selectedToolId ?: return@LaunchedEffect
        val targetGroup = ToolUiRegistry.groupFor(id)
        if (targetGroup == ToolboxGroupId.FORMATS) {
            latestSelectTopTabIdx(ToolsTopTab.FORMATS.ordinal)
        } else {
            val groupIdx = workflowGroups.indexOfFirst { it.groupId == targetGroup }
            if (groupIdx >= 0) {
                latestSelectTopTabIdx(ToolsTopTab.WORKFLOWS.ordinal)
                latestSelectWorkflowGroupIdx(groupIdx)
            }
        }
    }

    val safeGroupIdx = selectedWorkflowGroupIdx.coerceIn(0, workflowGroups.lastIndex)
    val normalizedQuery = searchQuery.trim()
    val isSearching = normalizedQuery.isNotEmpty()

    val matchedCategories = remember(shortcuts, normalizedQuery, strings) {
        if (normalizedQuery.isEmpty()) {
            shortcuts
        } else {
            shortcuts.filter { cat ->
                val domain = cat.domainCategory
                cat.titleProvider(strings).contains(normalizedQuery, ignoreCase = true) ||
                    cat.searchKeywords.contains(normalizedQuery, ignoreCase = true) ||
                    FileFormat.entries.any { fmt ->
                        fmt.category == domain &&
                            (AppDistribution.hasRarSupport || fmt != FileFormat.RAR) && (
                            fmt.label.contains(normalizedQuery, ignoreCase = true) ||
                                fmt.extension.contains(normalizedQuery, ignoreCase = true)
                            )
                    }
            }
        }
    }

    val matchedToolboxEntries = remember(workflowGroups, combinedGroupItems, safeGroupIdx, normalizedQuery) {
        if (normalizedQuery.isNotEmpty()) {
            workflowGroups.flatMapIndexed { idx, group ->
                val groupMatches = group.title.contains(normalizedQuery, ignoreCase = true) ||
                    group.tabLabel.contains(normalizedQuery, ignoreCase = true)
                combinedGroupItems[idx].filter { entry ->
                    groupMatches ||
                        entry.title.contains(normalizedQuery, ignoreCase = true) ||
                        entry.searchSubtitle.contains(normalizedQuery, ignoreCase = true) ||
                        (entry.searchKeywords.isNotEmpty() && entry.searchKeywords.contains(normalizedQuery, ignoreCase = true))
                }
            }
        } else {
            combinedGroupItems[safeGroupIdx]
        }
    }

    val matchedPipelines = remember(pipelines, normalizedQuery, strings) {
        val visiblePipelines = if (AppDistribution.hasOfflineOcr) {
            pipelines
        } else {
            pipelines.filter { pipe ->
                pipe.builtInKey != ConversionPipeline.KEY_SCAN_OCR_WATERMARK &&
                    pipe.steps.none { it.kind == PipelineStepKind.OFFLINE_OCR }
            }
        }
        if (normalizedQuery.isEmpty()) {
            visiblePipelines
        } else {
            visiblePipelines.filter { pipe ->
                val title = if (pipe.isBuiltIn) {
                    strings.v120.builtInPipelineName(pipe.builtInKey.orEmpty())
                } else {
                    pipe.name
                }
                title.contains(normalizedQuery, ignoreCase = true) ||
                    pipe.steps.any { step ->
                        strings.v120.stepKindLabel(step.kind).contains(normalizedQuery, ignoreCase = true)
                    }
            }
        }
    }

    val safeCols = categoryColumns.coerceIn(2, 4)
    val shortcutRows = remember(matchedCategories, safeCols) { matchedCategories.chunked(safeCols) }
    val toolboxGridRows = remember(matchedToolboxEntries) { matchedToolboxEntries.chunked(2) }
    val customPipelines = remember(matchedPipelines) { matchedPipelines.filter { !it.isBuiltIn } }
    val builtInPipelines = remember(matchedPipelines) { matchedPipelines.filter { it.isBuiltIn } }
    val customPipelinePairs = remember(customPipelines) { customPipelines.chunked(2) }
    val builtInPipelinePairs = remember(builtInPipelines) { builtInPipelines.chunked(2) }

    val hasAnySearchHit = matchedCategories.isNotEmpty() ||
        matchedToolboxEntries.isNotEmpty() ||
        matchedPipelines.isNotEmpty()

    val recentEntries = remember(recentToolIds) {
        recentToolIds
            .distinct()
            .filter { AppDistribution.hasOfflineOcr || it != ToolWorkspaceId.WORKFLOW_OCR }
            .take(4)
            .map { id -> ToolUiRegistry.descriptorFor(id) }
    }
    val cardShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(omniColors.cardCornerRadiusDp)
    }
    val recentTileShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, ratio = 0.68f, minDp = 12f, maxDp = 18f))
    }
    val accentInk = omniColors.accentInk

    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 20.dp,
            end = 20.dp,
            top = topContentPadding,
            bottom = navBottom + if (hasBottomNav) 104.dp else 24.dp
        ),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // 0. Global search bar + Naming-B 3-tab selector (Formats | Tools | Flows)
        item(key = "tools_top_controls", contentType = "top_controls") {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                val focusManager = LocalFocusManager.current
                OmniSearchBar(
                    value = searchQuery,
                    onValueChange = { onSearchQueryChange(it.take(40)) },
                    placeholder = strings.v120.toolsGlobalSearchHint,
                    clearContentDescription = strings.workflowExtras.historyFilterResetAction,
                    onImeAction = { focusManager.clearFocus() },
                    modifier = Modifier.fillMaxWidth()
                )

                if (!isSearching) {
                    LiquidGlassCapsuleSelector(
                        options = ToolsTopTab.entries,
                        selected = selectedTopTab,
                        labelProvider = { tab ->
                            when (tab) {
                                ToolsTopTab.FORMATS -> strings.v120.toolsTopTabFormats
                                ToolsTopTab.WORKFLOWS -> strings.v120.toolsTopTabWorkflows
                                ToolsTopTab.FLOWS -> strings.v120.toolsTopTabFlows
                            }
                        },
                        onSelect = { next ->
                            if (next.ordinal != selectedTopTabIdx) {
                                onSelectTopTabIdx(next.ordinal)
                                if (listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0) {
                                    coroutineScope.launch { listState.scrollToItem(0) }
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        if (isSearching && !hasAnySearchHit) {
            item(key = "wf_search_empty", contentType = "workflow_empty") {
                OmniCard(
                    shape = cardShape,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 26.dp, horizontal = 16.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = strings.mediaExtras.toolsSearchEmpty,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // TAB 0 (DEFAULT): 格式 — Big-title subtitle-free F1-C magazine poster cards + thickened Format Matrix row
        val showFormatsSection = if (isSearching) matchedCategories.isNotEmpty() else selectedTopTab == ToolsTopTab.FORMATS
        if (showFormatsSection) {
            if (isSearching) {
                item(key = "search_header_categories", contentType = "section_header") {
                    Text(
                        text = strings.v120.toolsTopTabFormats,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier
                            .padding(start = 4.dp, top = 2.dp)
                            .omniHeading()
                    )
                }
            }

            items(
                items = shortcutRows,
                key = { row -> "cat_row_${row.first().id.name}_$safeCols" },
                contentType = { row -> if (row.size == 1) "cat_row_wide" else "cat_row_grid" }
            ) { row ->
                if (row.size == 1) {
                    val item = row.first()
                    CategoryToolTile(
                        item = item,
                        isWide = true,
                        isSelected = item.id == selectedToolId,
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onOpenToolWorkspace(item.id)
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Min),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        row.forEach { item ->
                            CategoryToolTile(
                                item = item,
                                isWide = false,
                                isSelected = item.id == selectedToolId,
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onOpenToolWorkspace(item.id)
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                            )
                        }
                        repeat(safeCols - row.size) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }

            if (!isSearching) {
                item(key = "section_matrix_entry", contentType = "matrix_entry_row") {
                    val matrixInteraction = remember { MutableInteractionSource() }
                    OmniCard(
                        shape = cardShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp)
                            .liquidPressScale(matrixInteraction, pressedScaleX = 0.98f, pressedScaleY = 0.97f)
                            .clip(cardShape)
                            .pressSurfaceGlow(
                                interactionSource = matrixInteraction,
                                glowColor = MaterialTheme.colorScheme.onSurface,
                                maxAlpha = 0.06f
                            )
                            .clickable(
                                interactionSource = matrixInteraction,
                                indication = null,
                                role = Role.Button
                            ) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                showFormatMatrixSheet = true
                            }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 68.dp)
                                .padding(horizontal = 20.dp, vertical = 20.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = strings.toolsMatrixTitle,
                                style = MaterialTheme.typography.titleMedium.copy(fontSize = 16.sp),
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).padding(end = 10.dp)
                            )
                            Icon(
                                imageVector = OmniBrandIcons.ActionChevronRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }
        }

        // TAB 1: 专项 — 2B Recipes pinned at group tops (bottom-right ● 预设) + subtitle-free big-title cards + top-right large faded watermark icons
        val showWorkflowsSection = if (isSearching) matchedToolboxEntries.isNotEmpty() else selectedTopTab == ToolsTopTab.WORKFLOWS
        if (showWorkflowsSection) {
            if (isSearching) {
                item(key = "search_header_workflows", contentType = "section_header") {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = strings.v120.toolsTopTabWorkflows,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier
                            .padding(start = 4.dp)
                            .omniHeading()
                    )
                }
            } else {
                if (recentEntries.isNotEmpty()) {
                    item(key = "wf_recent_section", contentType = "workflow_recent") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 2.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = strings.v140.toolsRecentHeader,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier
                                    .padding(start = 4.dp)
                                    .omniHeading()
                            )
                            recentEntries.chunked(2).forEach { row ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    row.forEach { descriptor ->
                                        key("recent_${descriptor.id.name}") {
                                            val itemInteraction = remember { MutableInteractionSource() }
                                            val itemAccent = if (omniColors.isDuotoneTheme) {
                                                omniColors.accentInk
                                            } else {
                                                domainAccentFor(descriptor.domainCategory, omniColors.isDark).content
                                            }
                                            val isSelected = descriptor.id == selectedToolId
                                            OmniCard(
                                                shape = recentTileShape,
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .liquidPressScale(itemInteraction, pressedScaleX = 0.96f, pressedScaleY = 0.95f)
                                                    .clip(recentTileShape)
                                                    .then(
                                                        if (isSelected) Modifier.border(1.4.dp, itemAccent, recentTileShape)
                                                        else Modifier
                                                    )
                                                    .pressSurfaceGlow(
                                                        interactionSource = itemInteraction,
                                                        glowColor = MaterialTheme.colorScheme.onSurface,
                                                        maxAlpha = 0.06f
                                                    )
                                                    .clickable(
                                                        interactionSource = itemInteraction,
                                                        indication = null,
                                                        role = Role.Button
                                                    ) {
                                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                        onOpenToolWorkspace(descriptor.id)
                                                    }
                                            ) {
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .heightIn(min = 48.dp)
                                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = descriptor.icon,
                                                        contentDescription = null,
                                                        tint = itemAccent,
                                                        modifier = Modifier.size(19.dp)
                                                    )
                                                    Text(
                                                        text = descriptor.titleProvider(strings),
                                                        style = MaterialTheme.typography.labelLarge,
                                                        fontWeight = FontWeight.Bold,
                                                        color = MaterialTheme.colorScheme.onSurface,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                        modifier = Modifier.weight(1f)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    if (row.size == 1) {
                                        Spacer(modifier = Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }
                }
                item(key = "wf_group_tabs", contentType = "workflow_group_tabs") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        workflowGroups.forEachIndexed { idx, group ->
                            OmniSelectableTile(
                                title = group.tabLabel,
                                subtitle = strings.mediaExtras.toolsGroupCountSub(combinedGroupItems[idx].size),
                                selected = idx == safeGroupIdx,
                                onClick = { onSelectWorkflowGroupIdx(idx) },
                                compact = true,
                                minHeight = 52.dp,
                                titleFontSizeSp = 12f,
                                horizontalPaddingOverride = 4.dp,
                                role = Role.Tab,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            if (matchedToolboxEntries.size == 1) {
                val single = matchedToolboxEntries.first()
                item(key = "wf_single_${single.stableKey}", contentType = "workflow_single") {
                    ToolboxEntryCard(
                        entry = single,
                        isSelected = single is ToolboxGridEntry.WorkflowEntry && single.toolId == selectedToolId,
                        isWide = true,
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            when (single) {
                                is ToolboxGridEntry.RecipeEntry -> onOpenRecipe(single.recipe)
                                is ToolboxGridEntry.WorkflowEntry -> onOpenToolWorkspace(single.toolId)
                            }
                        },
                        onLongPressCustomRecipe = if (single is ToolboxGridEntry.RecipeEntry && !single.recipe.isBuiltIn) {
                            { pendingDeleteRecipe = single }
                        } else {
                            null
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            } else {
                items(
                    items = toolboxGridRows,
                    key = { row -> "wf_row_${row.first().stableKey}_$isSearching" },
                    contentType = { "workflow_grid_row" }
                ) { row ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Min),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        row.forEach { entry ->
                            key(entry.stableKey) {
                                ToolboxEntryCard(
                                    entry = entry,
                                    isSelected = entry is ToolboxGridEntry.WorkflowEntry && entry.toolId == selectedToolId,
                                    isWide = false,
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        when (entry) {
                                            is ToolboxGridEntry.RecipeEntry -> onOpenRecipe(entry.recipe)
                                            is ToolboxGridEntry.WorkflowEntry -> onOpenToolWorkspace(entry.toolId)
                                        }
                                    },
                                    onLongPressCustomRecipe = if (entry is ToolboxGridEntry.RecipeEntry && !entry.recipe.isBuiltIn) {
                                        { pendingDeleteRecipe = entry }
                                    } else {
                                        null
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                )
                            }
                        }
                        if (row.size == 1) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }

        // TAB 2: 流程 — Dedicated exclusively to multi-step Pipelines (clean 2-col poster cards + thickened Create entry)
        val showPipelinesSection = if (isSearching) matchedPipelines.isNotEmpty() else selectedTopTab == ToolsTopTab.FLOWS
        if (showPipelinesSection) {
            if (!isSearching) {
                item(key = "flow_create_entry", contentType = "flow_create_entry") {
                    val createInteraction = remember { MutableInteractionSource() }
                    OmniCard(
                        shape = cardShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 2.dp)
                            .liquidPressScale(createInteraction, pressedScaleX = 0.98f, pressedScaleY = 0.97f)
                            .clip(cardShape)
                            .pressSurfaceGlow(
                                interactionSource = createInteraction,
                                glowColor = MaterialTheme.colorScheme.onSurface,
                                maxAlpha = 0.06f
                            )
                            .clickable(
                                interactionSource = createInteraction,
                                indication = null,
                                role = Role.Button
                            ) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onCreatePipeline()
                            }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 68.dp)
                                .padding(horizontal = 20.dp, vertical = 20.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                imageVector = OmniBrandIcons.ActionPlus,
                                contentDescription = null,
                                tint = accentInk,
                                modifier = Modifier.size(22.dp)
                            )
                            Text(
                                text = strings.v120.pipelineNewFlowCardTitle,
                                style = MaterialTheme.typography.titleMedium.copy(fontSize = 16.sp),
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Icon(
                                imageVector = OmniBrandIcons.ActionChevronRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            } else {
                item(key = "search_header_flows", contentType = "section_header") {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = strings.v120.toolsTopTabFlows,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier
                            .padding(start = 4.dp)
                            .omniHeading()
                    )
                }
            }

            if (customPipelinePairs.isNotEmpty()) {
                if (!isSearching) {
                    item(key = "flows_mine_header", contentType = "section_header") {
                        Text(
                            text = strings.v120.pipelineSectionMine,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .padding(start = 4.dp, top = 4.dp)
                                .omniHeading()
                        )
                    }
                }
                items(
                    items = customPipelinePairs,
                    key = { pair -> "cust_pipe_row_${pair.first().id}" },
                    contentType = { "pipeline_row_pair" }
                ) { pair ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Min),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        pair.forEach { pipeline ->
                            key(pipeline.id) {
                                PipelineSummaryCard(
                                    pipeline = pipeline,
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onOpenPipeline(pipeline)
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                )
                            }
                        }
                        if (pair.size == 1) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }

            if (builtInPipelinePairs.isNotEmpty()) {
                if (!isSearching) {
                    item(key = "flows_templates_header", contentType = "section_header") {
                        Text(
                            text = strings.v120.pipelineSectionTemplates,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .padding(start = 4.dp, top = 4.dp)
                                .omniHeading()
                        )
                    }
                }
                items(
                    items = builtInPipelinePairs,
                    key = { pair -> "bi_pipe_row_${pair.first().id}" },
                    contentType = { "pipeline_row_pair" }
                ) { pair ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Min),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        pair.forEach { pipeline ->
                            key(pipeline.id) {
                                PipelineSummaryCard(
                                    pipeline = pipeline,
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onOpenPipeline(pipeline)
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                )
                            }
                        }
                        if (pair.size == 1) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }

    if (showFormatMatrixSheet) {
        FormatMatrixBottomSheet(
            selectedCategory = selectedMatrixCategory,
            onSelectCategory = { onSelectMatrixCategoryIdx(it.ordinal) },
            onOpenToolWorkspace = onOpenToolWorkspace,
            onDismiss = { showFormatMatrixSheet = false }
        )
    }

    val recipeToDelete = pendingDeleteRecipe
    if (recipeToDelete != null) {
        val deleteAccent = omniColors.dangerInk
        AlertDialog(
            onDismissRequest = { pendingDeleteRecipe = null },
            containerColor = omniColors.sheetCardBackground,
            shape = cardShape,
            title = {
                Text(
                    text = strings.track2.recipesDeleteDesc,
                    color = MaterialTheme.colorScheme.onSurface
                )
            },
            text = {
                Text(
                    text = recipeToDelete.title,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        val targetId = recipeToDelete.recipe.id
                        pendingDeleteRecipe = null
                        onDeleteRecipe(targetId)
                    }
                ) {
                    Text(
                        text = strings.v120.pipelineDeleteAction,
                        color = deleteAccent,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteRecipe = null }) {
                    Text(
                        text = strings.customColorCancel,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FormatMatrixBottomSheet(
    selectedCategory: MediaCategory,
    onSelectCategory: (MediaCategory) -> Unit,
    onOpenToolWorkspace: (ToolWorkspaceId) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    val haptic = LocalHapticFeedback.current
    val (inputs, outputs) = remember(selectedCategory, strings) {
        formatSpecCellsFor(selectedCategory, strings)
    }
    val categoryHubToolId = remember(selectedCategory) {
        selectedCategory.hubToolId()
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = AsymmetricSquircleShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = omniColors.sheetBackground,
        scrimColor = omniColors.sheetScrim,
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) },
        dragHandle = null
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .sheetBoundaryBorder(omniColors)
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 26.dp)
        ) {
            OmniSheetDragHandle()
            Text(
                text = strings.toolsMatrixTitle,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.omniHeading()
            )
            Spacer(modifier = Modifier.height(14.dp))
            PrecisionCategoryGrid(
                items = MediaCategory.entries,
                selected = selectedCategory,
                labelProvider = { strings.categoryLabel(it) },
                onSelect = onSelectCategory,
                columns = 4
            )
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = strings.toolsMatrixInputsLabel,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.omniHeading()
            )
            Spacer(modifier = Modifier.height(8.dp))
            CompactSpecFormatGrid(
                cells = inputs,
                highlighted = false
            )
            Spacer(modifier = Modifier.height(14.dp))
            HorizontalDivider(thickness = 0.5.dp, color = omniColors.hairlineDivider)
            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = strings.toolsMatrixOutputsLabel,
                style = MaterialTheme.typography.labelMedium,
                color = omniColors.accentInk,
                modifier = Modifier.omniHeading()
            )
            Spacer(modifier = Modifier.height(8.dp))
            CompactSpecFormatGrid(
                cells = outputs,
                highlighted = true
            )
            Spacer(modifier = Modifier.height(20.dp))
            OmniPrimaryButton(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onDismiss()
                    onOpenToolWorkspace(categoryHubToolId)
                },
                height = 52.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = strings.v140.formatMatrixOpenCategoryAction(strings.categoryLabel(selectedCategory)),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.size(6.dp))
                Icon(
                    imageVector = OmniBrandIcons.ActionChevronRight,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

private fun formatSpecCellsFor(
    category: MediaCategory,
    strings: OmniStrings
): Pair<List<SpecFormatCell>, List<SpecFormatCell>> {
    fun canonicalCode(fmt: FileFormat): String = when (fmt) {
        FileFormat.MARKDOWN -> "MD"
        FileFormat.PROPERTIES -> "PROP"
        else -> fmt.label
    }
    val sources = FileFormat.entries.filter {
        it.category == category && (AppDistribution.hasRarSupport || it != FileFormat.RAR)
    }
    val inputs = sources.map { SpecFormatCell(code = canonicalCode(it)) }
    val outputs = sources
        .flatMap { FormatRouter.targetsFor(it) }
        .distinct()
        .filter { AppDistribution.hasRarSupport || it != FileFormat.RAR }
        .map { target ->
            when {
                category == MediaCategory.DOCUMENT && target.category == MediaCategory.IMAGE ->
                    SpecFormatCell(code = canonicalCode(target), subTag = "ZIP")
                category == MediaCategory.VIDEO && target.category == MediaCategory.AUDIO ->
                    SpecFormatCell(code = canonicalCode(target), subTag = strings.categoryAudio)
                category == MediaCategory.VIDEO && target.category == MediaCategory.SUBTITLE ->
                    SpecFormatCell(code = canonicalCode(target), subTag = strings.categorySubtitle)
                category == MediaCategory.IMAGE && target == FileFormat.MP4 ->
                    SpecFormatCell(code = "MP4", subTag = strings.uiCraft.tagAnimated)
                else -> SpecFormatCell(code = canonicalCode(target))
            }
        }
        .distinct()
    val finalOutputs = if (category == MediaCategory.ARCHIVE) {
        outputs + listOf(
            SpecFormatCell(code = "GZ"),
            SpecFormatCell(code = strings.taskExtractTargetLabel)
        )
    } else {
        outputs
    }
    return inputs to finalOutputs
}

/**
 * Unified Big-Title Subtitle-Free Editorial Format Category Poster Card:
 * - Clean concentric squircle OmniCard, zero subtitle clutter (detailed description lives inside workspace)
 * - Frameless I2 monoline icon at top-left, larger bold 16.5sp title at bottom-left
 * - Oversized bold faded tilted (-8°) editorial format-count watermark kissing top-right corner
 */
@Composable
private fun CategoryToolTile(
    item: ToolUiDescriptor,
    isWide: Boolean = false,
    isSelected: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    val title = remember(item, strings) { item.titleProvider(strings) }
    val interaction = remember { MutableInteractionSource() }
    val category = item.domainCategory
    val formatCount = remember(category) {
        FileFormat.entries.count {
            it.category == category && (AppDistribution.hasRarSupport || it != FileFormat.RAR)
        }
    }
    val accentInk = if (omniColors.isDuotoneTheme) {
        omniColors.accentInk
    } else {
        domainAccentFor(category, omniColors.isDark).content
    }
    val tileShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(omniColors.cardCornerRadiusDp)
    }

    OmniCard(
        shape = tileShape,
        modifier = modifier
            .liquidPressScale(interaction, pressedScaleX = 0.955f, pressedScaleY = 0.945f)
            .clip(tileShape)
            .then(
                if (isSelected) Modifier.border(1.4.dp, accentInk, tileShape)
                else Modifier
            )
            .pressSurfaceGlow(
                interactionSource = interaction,
                glowColor = MaterialTheme.colorScheme.onSurface,
                maxAlpha = 0.08f
            )
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick
            )
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = "$formatCount",
                style = MaterialTheme.typography.headlineMedium.copy(
                    fontSize = 44.sp,
                    lineHeight = 44.sp,
                    fontWeight = FontWeight.Black,
                    fontStyle = FontStyle.Italic,
                    letterSpacing = (-1.8).sp,
                    fontFeatureSettings = "tnum",
                    platformStyle = PlatformTextStyle(includeFontPadding = false)
                ),
                color = accentInk.copy(alpha = if (omniColors.isDark) 0.20f else 0.16f),
                maxLines = 1,
                softWrap = false,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = (-4).dp, y = (-5).dp)
                    .graphicsLayer { rotationZ = -8f }
                    .clearAndSetSemantics {}
            )

            if (isWide) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 76.dp)
                        .padding(horizontal = 18.dp, vertical = 18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Icon(
                        imageVector = item.icon,
                        contentDescription = null,
                        tint = accentInk,
                        modifier = Modifier.size(28.dp)
                    )
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontSize = 17.sp,
                            letterSpacing = (-0.25).sp
                        ),
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 104.dp)
                        .padding(horizontal = 16.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    Icon(
                        imageVector = item.icon,
                        contentDescription = null,
                        tint = accentInk,
                        modifier = Modifier.size(26.dp)
                    )
                    Spacer(modifier = Modifier.height(18.dp))
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontSize = 16.5.sp,
                            letterSpacing = (-0.25).sp
                        ),
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

/**
 * Unified Big-Title Subtitle-Free Toolbox Card (Workflows + 2B Pinned Presets):
 * - Zero subtitle clutter on card face (full descriptions live inside the workspace)
 * - Top-right oversized tilted (-10°) faded monoline watermark icon matching Tab 0 editorial language
 * - Recipes carry a calm bottom-right `● 预设` mark (zero collision with top-right watermark)
 */
@Composable
private fun ToolboxEntryCard(
    entry: ToolboxGridEntry,
    isSelected: Boolean,
    isWide: Boolean,
    onClick: () -> Unit,
    onLongPressCustomRecipe: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    val haptic = LocalHapticFeedback.current
    val interaction = remember(entry.stableKey) { MutableInteractionSource() }
    val tileShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(omniColors.cardCornerRadiusDp)
    }
    val accentInk = if (omniColors.isDuotoneTheme) {
        omniColors.accentInk
    } else {
        domainAccentFor(entry.category, omniColors.isDark).content
    }
    val recipeEntry = entry as? ToolboxGridEntry.RecipeEntry
    val canLongPressDelete = recipeEntry != null && !recipeEntry.recipe.isBuiltIn && onLongPressCustomRecipe != null

    OmniCard(
        shape = tileShape,
        modifier = modifier
            .liquidPressScale(interaction, pressedScaleX = 0.96f, pressedScaleY = 0.95f)
            .clip(tileShape)
            .then(
                if (isSelected) Modifier.border(1.4.dp, accentInk, tileShape)
                else Modifier
            )
            .pressSurfaceGlow(
                interactionSource = interaction,
                glowColor = MaterialTheme.colorScheme.onSurface,
                maxAlpha = 0.07f
            )
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
                onLongClickLabel = if (canLongPressDelete) strings.track2.recipesDeleteDesc else null,
                onLongClick = if (canLongPressDelete) {
                    {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onLongPressCustomRecipe()
                    }
                } else {
                    null
                }
            )
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            // Large faded tilted (-10°) monoline watermark icon kissing top-right corner
            Icon(
                imageVector = entry.icon,
                contentDescription = null,
                tint = accentInk.copy(alpha = if (omniColors.isDark) 0.14f else 0.10f),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(62.dp)
                    .offset(x = 8.dp, y = (-6).dp)
                    .graphicsLayer { rotationZ = -10f }
            )

            if (isWide) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 76.dp)
                        .padding(horizontal = 18.dp, vertical = 18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Icon(
                        imageVector = entry.icon,
                        contentDescription = null,
                        tint = accentInk,
                        modifier = Modifier.size(27.dp)
                    )
                    Text(
                        text = entry.title,
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontSize = 16.5.sp,
                            letterSpacing = (-0.25).sp
                        ),
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (recipeEntry != null) {
                        PresetDotIndicator(label = strings.v120.recipePresetDotLabel, accent = accentInk)
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 104.dp)
                        .padding(horizontal = 15.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    Icon(
                        imageVector = entry.icon,
                        contentDescription = null,
                        tint = accentInk,
                        modifier = Modifier.size(25.dp)
                    )

                    Spacer(modifier = Modifier.height(16.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = entry.title,
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontSize = 15.5.sp,
                                letterSpacing = (-0.25).sp
                            ),
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (recipeEntry != null) {
                            Spacer(modifier = Modifier.size(6.dp))
                            PresetDotIndicator(label = strings.v120.recipePresetDotLabel, accent = accentInk)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PresetDotIndicator(
    label: String,
    accent: androidx.compose.ui.graphics.Color
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(accent)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = accent,
            maxLines = 1
        )
    }
}
