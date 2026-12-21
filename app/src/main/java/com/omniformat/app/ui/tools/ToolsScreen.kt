package com.omniformat.app.ui.tools

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniformat.app.domain.model.ConversionRecipe
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.MediaCategory
import com.omniformat.app.domain.model.ToolWorkspaceId
import com.omniformat.app.domain.routing.FormatRouter
import com.omniformat.app.ui.components.CompactSpecFormatGrid
import com.omniformat.app.ui.components.DomainIconBadge
import com.omniformat.app.ui.components.OmniCard
import com.omniformat.app.ui.components.OmniSelectableTile
import com.omniformat.app.ui.components.PrecisionCategoryGrid
import com.omniformat.app.ui.components.SpecFormatCell
import com.omniformat.app.ui.components.liquidPressScale
import com.omniformat.app.ui.components.pressSurfaceGlow
import com.omniformat.app.ui.components.resolveAdaptiveTileCornerDp
import com.omniformat.app.ui.components.squircleShape
import com.omniformat.app.ui.theme.LocalOmniColors
import com.omniformat.app.ui.theme.LocalOmniStrings
import com.omniformat.app.ui.theme.domainAccentFor

private data class ToolCategoryShortcut(
    val toolId: ToolWorkspaceId,
    val title: String,
    val subtitle: String,
    val icon: ImageVector
)

private data class ToolWorkflowShortcut(
    val toolId: ToolWorkspaceId,
    val title: String,
    val subtitle: String,
    val icon: ImageVector
)

private data class ToolWorkflowGroup(
    val id: String,
    val tabLabel: String,
    val title: String,
    val items: List<ToolWorkflowShortcut>
)

@Composable
fun ToolsTabContent(
    onOpenToolWorkspace: (ToolWorkspaceId) -> Unit,
    recipes: List<ConversionRecipe> = ConversionRecipe.BUILT_IN_PRESETS,
    onOpenRecipe: (ConversionRecipe) -> Unit = {},
    onDeleteRecipe: (String) -> Unit = {},
    selectedToolId: ToolWorkspaceId? = null,
    categoryColumns: Int = 2,
    hasBottomNav: Boolean = true,
    topContentPadding: Dp = 8.dp,
    listState: LazyListState = rememberLazyListState(),
    modifier: Modifier = Modifier
) {
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    val haptic = LocalHapticFeedback.current

    val shortcuts = remember(strings) {
        listOf(
            ToolCategoryShortcut(
                toolId = ToolWorkspaceId.CATEGORY_AUDIO,
                title = strings.toolsAudioTitle,
                subtitle = "MP3 / FLAC / APE / WV …",
                icon = ToolWorkspaceId.CATEGORY_AUDIO.icon()
            ),
            ToolCategoryShortcut(
                toolId = ToolWorkspaceId.CATEGORY_VIDEO,
                title = strings.toolsVideoTitle,
                subtitle = "MP4 / MKV / OGV / VOB …",
                icon = ToolWorkspaceId.CATEGORY_VIDEO.icon()
            ),
            ToolCategoryShortcut(
                toolId = ToolWorkspaceId.CATEGORY_IMAGE,
                title = strings.toolsImageTitle,
                subtitle = "JPG / PNG / HEIC / ICO …",
                icon = ToolWorkspaceId.CATEGORY_IMAGE.icon()
            ),
            ToolCategoryShortcut(
                toolId = ToolWorkspaceId.CATEGORY_DOCUMENT,
                title = strings.toolsDocTitle,
                subtitle = "MD / PDF / DOC / DOCX …",
                icon = ToolWorkspaceId.CATEGORY_DOCUMENT.icon()
            ),
            ToolCategoryShortcut(
                toolId = ToolWorkspaceId.CATEGORY_SUBTITLE,
                title = strings.toolsSubtitleTitle,
                subtitle = "SRT / VTT / ASS / LRC …",
                icon = ToolWorkspaceId.CATEGORY_SUBTITLE.icon()
            ),
            ToolCategoryShortcut(
                toolId = ToolWorkspaceId.CATEGORY_DATA,
                title = strings.toolsDataTitle,
                subtitle = "JSON / YAML / CSV / VCF …",
                icon = ToolWorkspaceId.CATEGORY_DATA.icon()
            ),
            ToolCategoryShortcut(
                toolId = ToolWorkspaceId.CATEGORY_ARCHIVE,
                title = strings.toolsArchiveTitle,
                subtitle = "ZIP / TAR / GZ / TAR.GZ",
                icon = ToolWorkspaceId.CATEGORY_ARCHIVE.icon()
            ),
            ToolCategoryShortcut(
                toolId = ToolWorkspaceId.CATEGORY_FONT,
                title = strings.workflowExtras.toolsFontTitle,
                subtitle = "TTF / OTF / WOFF / WOFF2",
                icon = ToolWorkspaceId.CATEGORY_FONT.icon()
            )
        )
    }

    val workflowGroups = remember(strings) {
        listOf(
            ToolWorkflowGroup(
                id = "media",
                tabLabel = strings.mediaExtras.toolsGroupTabMedia,
                title = strings.toolsGroupMediaTitle,
                items = listOf(
                    ToolWorkflowShortcut(
                        toolId = ToolWorkspaceId.WORKFLOW_EXTRACT_AUDIO,
                        title = strings.toolsWfExtractTitle,
                        subtitle = strings.toolsWfExtractSub,
                        icon = ToolWorkspaceId.WORKFLOW_EXTRACT_AUDIO.icon()
                    ),
                    ToolWorkflowShortcut(
                        toolId = ToolWorkspaceId.WORKFLOW_VIDEO_GIF,
                        title = strings.toolsWfGifTitle,
                        subtitle = strings.toolsWfGifSub,
                        icon = ToolWorkspaceId.WORKFLOW_VIDEO_GIF.icon()
                    ),
                    ToolWorkflowShortcut(
                        toolId = ToolWorkspaceId.WORKFLOW_VIDEO_MUTE,
                        title = strings.toolWsVideoMuteTitle,
                        subtitle = strings.toolWsVideoMuteDesc,
                        icon = ToolWorkspaceId.WORKFLOW_VIDEO_MUTE.icon()
                    ),
                    ToolWorkflowShortcut(
                        toolId = ToolWorkspaceId.WORKFLOW_VIDEO_COMPRESS,
                        title = strings.toolWsVideoCompressTitle,
                        subtitle = strings.toolWsVideoCompressDesc,
                        icon = ToolWorkspaceId.WORKFLOW_VIDEO_COMPRESS.icon()
                    ),
                    ToolWorkflowShortcut(
                        toolId = ToolWorkspaceId.WORKFLOW_VIDEO_FRAMES,
                        title = strings.toolWsVideoFramesTitle,
                        subtitle = strings.toolWsVideoFramesDesc,
                        icon = ToolWorkspaceId.WORKFLOW_VIDEO_FRAMES.icon()
                    ),
                    ToolWorkflowShortcut(
                        toolId = ToolWorkspaceId.WORKFLOW_VIDEO_SUBTITLE,
                        title = strings.toolWsVideoSubtitleTitle,
                        subtitle = strings.toolWsVideoSubtitleDesc,
                        icon = ToolWorkspaceId.WORKFLOW_VIDEO_SUBTITLE.icon()
                    ),
                    ToolWorkflowShortcut(
                        toolId = ToolWorkspaceId.WORKFLOW_MEDIA_TRIM,
                        title = strings.track1.toolWsMediaTrimTitle,
                        subtitle = strings.track1.toolWsMediaTrimDesc,
                        icon = ToolWorkspaceId.WORKFLOW_MEDIA_TRIM.icon()
                    ),
                    ToolWorkflowShortcut(
                        toolId = ToolWorkspaceId.WORKFLOW_MEDIA_CONCAT,
                        title = strings.track1.toolWsMediaConcatTitle,
                        subtitle = strings.track1.toolWsMediaConcatDesc,
                        icon = ToolWorkspaceId.WORKFLOW_MEDIA_CONCAT.icon()
                    )
                )
            ),
            ToolWorkflowGroup(
                id = "image",
                tabLabel = strings.mediaExtras.toolsGroupTabImage,
                title = strings.toolsGroupImageTitle,
                items = listOf(
                    ToolWorkflowShortcut(
                        toolId = ToolWorkspaceId.WORKFLOW_MERGE_PDF,
                        title = strings.toolsWfMergePdfTitle,
                        subtitle = strings.toolsWfMergePdfSub,
                        icon = ToolWorkspaceId.WORKFLOW_MERGE_PDF.icon()
                    ),
                    ToolWorkflowShortcut(
                        toolId = ToolWorkspaceId.WORKFLOW_STITCH_IMAGE,
                        title = strings.toolsWfStitchTitle,
                        subtitle = strings.toolsWfStitchSub,
                        icon = ToolWorkspaceId.WORKFLOW_STITCH_IMAGE.icon()
                    ),
                    ToolWorkflowShortcut(
                        toolId = ToolWorkspaceId.WORKFLOW_IMAGE_WATERMARK,
                        title = strings.mediaExtras.toolWsImageWatermarkTitle,
                        subtitle = strings.mediaExtras.toolWsImageWatermarkDesc,
                        icon = ToolWorkspaceId.WORKFLOW_IMAGE_WATERMARK.icon()
                    ),
                    ToolWorkflowShortcut(
                        toolId = ToolWorkspaceId.WORKFLOW_IMAGE_GRID,
                        title = strings.mediaExtras.toolWsImageGridTitle,
                        subtitle = strings.mediaExtras.toolWsImageGridDesc,
                        icon = ToolWorkspaceId.WORKFLOW_IMAGE_GRID.icon()
                    ),
                    ToolWorkflowShortcut(
                        toolId = ToolWorkspaceId.WORKFLOW_PRIVACY_REDACT,
                        title = strings.routeC.toolWsRedactTitle,
                        subtitle = strings.routeC.toolWsRedactDesc,
                        icon = ToolWorkspaceId.WORKFLOW_PRIVACY_REDACT.icon()
                    ),
                    ToolWorkflowShortcut(
                        toolId = ToolWorkspaceId.WORKFLOW_STRIP_EXIF,
                        title = strings.routeC.toolWsScrubTitle,
                        subtitle = strings.routeC.toolWsScrubDesc,
                        icon = ToolWorkspaceId.WORKFLOW_STRIP_EXIF.icon()
                    ),
                    ToolWorkflowShortcut(
                        toolId = ToolWorkspaceId.WORKFLOW_LIVE_PHOTO,
                        title = strings.toolWsLivePhotoTitle,
                        subtitle = strings.toolWsLivePhotoDesc,
                        icon = ToolWorkspaceId.WORKFLOW_LIVE_PHOTO.icon()
                    )
                )
            ),
            ToolWorkflowGroup(
                id = "pdf_doc",
                tabLabel = strings.mediaExtras.toolsGroupTabDocPdf,
                title = strings.toolsGroupPdfTitle,
                items = listOf(
                    ToolWorkflowShortcut(
                        toolId = ToolWorkspaceId.WORKFLOW_DOC_SCAN_ENHANCE,
                        title = strings.routeB.toolWsScanTitle,
                        subtitle = strings.routeB.toolWsScanDesc,
                        icon = ToolWorkspaceId.WORKFLOW_DOC_SCAN_ENHANCE.icon()
                    ),
                    ToolWorkflowShortcut(
                        toolId = ToolWorkspaceId.WORKFLOW_A4_LAYOUT,
                        title = strings.routeB.toolWsA4Title,
                        subtitle = strings.routeB.toolWsA4Desc,
                        icon = ToolWorkspaceId.WORKFLOW_A4_LAYOUT.icon()
                    ),
                    ToolWorkflowShortcut(
                        toolId = ToolWorkspaceId.WORKFLOW_PDF_SIGN,
                        title = strings.routeB.toolWsSignTitle,
                        subtitle = strings.routeB.toolWsSignDesc,
                        icon = ToolWorkspaceId.WORKFLOW_PDF_SIGN.icon()
                    ),
                    ToolWorkflowShortcut(
                        toolId = ToolWorkspaceId.WORKFLOW_OCR,
                        title = strings.ocr.toolWsOcrTitle,
                        subtitle = strings.ocr.toolWsOcrDesc,
                        icon = ToolWorkspaceId.WORKFLOW_OCR.icon()
                    ),
                    ToolWorkflowShortcut(
                        toolId = ToolWorkspaceId.WORKFLOW_PDF_MERGE,
                        title = strings.toolsWfPdfMergeTitle,
                        subtitle = strings.toolsWfPdfMergeSub,
                        icon = ToolWorkspaceId.WORKFLOW_PDF_MERGE.icon()
                    ),
                    ToolWorkflowShortcut(
                        toolId = ToolWorkspaceId.WORKFLOW_PDF_SPLIT,
                        title = strings.toolsWfPdfSplitTitle,
                        subtitle = strings.toolsWfPdfSplitSub,
                        icon = ToolWorkspaceId.WORKFLOW_PDF_SPLIT.icon()
                    ),
                    ToolWorkflowShortcut(
                        toolId = ToolWorkspaceId.WORKFLOW_PDF_ORGANIZE,
                        title = strings.track1.toolWsPdfOrganizeTitle,
                        subtitle = strings.track1.toolWsPdfOrganizeDesc,
                        icon = ToolWorkspaceId.WORKFLOW_PDF_ORGANIZE.icon()
                    ),
                    ToolWorkflowShortcut(
                        toolId = ToolWorkspaceId.WORKFLOW_PDF_PROTECT,
                        title = strings.track1.toolWsPdfProtectTitle,
                        subtitle = strings.track1.toolWsPdfProtectDesc,
                        icon = ToolWorkspaceId.WORKFLOW_PDF_PROTECT.icon()
                    ),
                    ToolWorkflowShortcut(
                        toolId = ToolWorkspaceId.WORKFLOW_PDF_WATERMARK,
                        title = strings.track1.toolWsPdfWatermarkTitle,
                        subtitle = strings.track1.toolWsPdfWatermarkDesc,
                        icon = ToolWorkspaceId.WORKFLOW_PDF_WATERMARK.icon()
                    ),
                    ToolWorkflowShortcut(
                        toolId = ToolWorkspaceId.WORKFLOW_PDF_PAGE_NUMBER,
                        title = strings.mediaExtras.toolWsPdfPageNumTitle,
                        subtitle = strings.mediaExtras.toolWsPdfPageNumDesc,
                        icon = ToolWorkspaceId.WORKFLOW_PDF_PAGE_NUMBER.icon()
                    ),
                    ToolWorkflowShortcut(
                        toolId = ToolWorkspaceId.WORKFLOW_PDF_LONG_IMAGE,
                        title = strings.toolsWfPdfLongImgTitle,
                        subtitle = strings.toolsWfPdfLongImgSub,
                        icon = ToolWorkspaceId.WORKFLOW_PDF_LONG_IMAGE.icon()
                    ),
                    ToolWorkflowShortcut(
                        toolId = ToolWorkspaceId.WORKFLOW_PDF_IMAGES,
                        title = strings.toolsWfPdfImgTitle,
                        subtitle = strings.toolsWfPdfImgSub,
                        icon = ToolWorkspaceId.WORKFLOW_PDF_IMAGES.icon()
                    ),
                    ToolWorkflowShortcut(
                        toolId = ToolWorkspaceId.WORKFLOW_PDF_TEXT,
                        title = strings.toolsWfPdfTxtTitle,
                        subtitle = strings.toolsWfPdfTxtSub,
                        icon = ToolWorkspaceId.WORKFLOW_PDF_TEXT.icon()
                    )
                )
            ),
            ToolWorkflowGroup(
                id = "archive",
                tabLabel = strings.mediaExtras.toolsGroupTabArchive,
                title = strings.toolsGroupArchiveTitle,
                items = listOf(
                    ToolWorkflowShortcut(
                        toolId = ToolWorkspaceId.WORKFLOW_EXTRACT_ARCHIVE,
                        title = strings.toolsWfExtractArchiveTitle,
                        subtitle = strings.toolsWfExtractArchiveSub,
                        icon = ToolWorkspaceId.WORKFLOW_EXTRACT_ARCHIVE.icon()
                    )
                )
            )
        )
    }

    var selectedMatrixCategory by remember { mutableStateOf(MediaCategory.AUDIO) }
    var selectedWorkflowGroupIdx by rememberSaveable { mutableIntStateOf(0) }
    var workflowSearchQuery by rememberSaveable { mutableStateOf("") }
    val safeGroupIdx = selectedWorkflowGroupIdx.coerceIn(0, workflowGroups.lastIndex)
    val totalWorkflowCount = remember(workflowGroups) { workflowGroups.sumOf { it.items.size } }
    val normalizedQuery = workflowSearchQuery.trim()
    val displayedWorkflows = remember(workflowGroups, safeGroupIdx, normalizedQuery) {
        if (normalizedQuery.isNotEmpty()) {
            workflowGroups.flatMap { group ->
                val groupMatches = group.title.contains(normalizedQuery, ignoreCase = true) ||
                    group.tabLabel.contains(normalizedQuery, ignoreCase = true)
                group.items.filter { item ->
                    groupMatches ||
                        item.title.contains(normalizedQuery, ignoreCase = true) ||
                        item.subtitle.contains(normalizedQuery, ignoreCase = true)
                }
            }
        } else {
            workflowGroups[safeGroupIdx].items
        }
    }
    val workflowGridRows = remember(displayedWorkflows) { displayedWorkflows.chunked(2) }
    val safeCols = categoryColumns.coerceIn(2, 4)
    val shortcutRows = remember(shortcuts, safeCols) { shortcuts.chunked(safeCols) }
    val recipePairs = remember(recipes) { recipes.chunked(2) }
    val cardShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(omniColors.cardCornerRadiusDp)
    }
    val searchShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, ratio = 0.68f, minDp = 12f, maxDp = 18f))
    }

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
        // 1. Source-type pickers decomposed into individual row items for smooth lazy recycling
        item(key = "header_category_pickers", contentType = "section_header") {
            Text(
                text = strings.toolsByCategoryTitle,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.padding(start = 4.dp, bottom = 2.dp)
            )
        }

        items(
            items = shortcutRows,
            key = { row -> "cat_row_${row.first().toolId.name}_$safeCols" },
            contentType = { row -> if (row.size == 1) "cat_row_wide" else "cat_row_grid" }
        ) { row ->
            if (row.size == 1) {
                val item = row.first()
                CategoryToolTile(
                    item = item,
                    isWide = true,
                    isSelected = item.toolId == selectedToolId,
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onOpenToolWorkspace(item.toolId)
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    row.forEach { item ->
                        CategoryToolTile(
                            item = item,
                            isWide = false,
                            isSelected = item.toolId == selectedToolId,
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onOpenToolWorkspace(item.toolId)
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    repeat(safeCols - row.size) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }

        // 1.5 One-Tap Quick Recipes Grid (Built-in + User Custom Presets)
        if (recipePairs.isNotEmpty()) {
            item(key = "header_quick_recipes", contentType = "section_header") {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = strings.track2.recipesSectionTitle,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.padding(start = 4.dp, bottom = 2.dp)
                )
            }
            items(
                items = recipePairs,
                key = { pair -> "recipe_row_${pair.first().id}" },
                contentType = { "recipe_row_pair" }
            ) { pair ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    pair.forEach { recipe ->
                        key(recipe.id) {
                            QuickRecipeTile(
                                recipe = recipe,
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onOpenRecipe(recipe)
                                },
                                onDelete = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onDeleteRecipe(recipe.id)
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    if (pair.size == 1) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }

        // 2. 6A Direct-intent workflows: fixed aligned header + instant search + 4-col group tabs + 2-col compact grid
        item(key = "header_quick_workflows", contentType = "section_header") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = strings.toolsQuickWorkflowsTitle,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = strings.mediaExtras.toolsGroupCountSub(totalWorkflowCount),
                        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                // Concentric quick-search box for instant filtering across all specialized tools
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp)
                        .clip(searchShape)
                        .background(omniColors.cardBackground)
                        .border(0.75.dp, omniColors.hairlineDivider, searchShape)
                        .padding(horizontal = 13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                    Box(
                        modifier = Modifier.weight(1f),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        if (workflowSearchQuery.isEmpty()) {
                            Text(
                                text = strings.mediaExtras.toolsSearchHint,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        BasicTextField(
                            value = workflowSearchQuery,
                            onValueChange = { workflowSearchQuery = it.take(40) },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(
                                color = MaterialTheme.colorScheme.onSurface
                            ),
                            cursorBrush = SolidColor(
                                if (omniColors.isDuotoneTheme) MaterialTheme.colorScheme.onPrimaryContainer
                                else MaterialTheme.colorScheme.primary
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    if (workflowSearchQuery.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(omniColors.secondaryCardBackground)
                                .clickable {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    workflowSearchQuery = ""
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = strings.workflowExtras.historyFilterResetAction,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                }

                // Equal-width 4-column group switcher synced with TileStyle (hidden while actively searching)
                if (normalizedQuery.isEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        workflowGroups.forEachIndexed { idx, group ->
                            OmniSelectableTile(
                                title = group.tabLabel,
                                subtitle = strings.mediaExtras.toolsGroupCountSub(group.items.size),
                                selected = idx == safeGroupIdx,
                                onClick = { selectedWorkflowGroupIdx = idx },
                                compact = true,
                                minHeight = 52.dp,
                                titleFontSizeSp = 12f,
                                horizontalPaddingOverride = 4.dp,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
        }

        if (displayedWorkflows.isEmpty()) {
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
        } else if (displayedWorkflows.size == 1) {
            val single = displayedWorkflows.first()
            item(key = "wf_single_${single.toolId.name}", contentType = "workflow_single") {
                WorkflowGridTile(
                    workflow = single,
                    isSelected = single.toolId == selectedToolId,
                    isWide = true,
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onOpenToolWorkspace(single.toolId)
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        } else {
            items(
                items = workflowGridRows,
                key = { row -> "wf_row_${row.first().toolId.name}_${normalizedQuery.isNotEmpty()}" },
                contentType = { "workflow_grid_row" }
            ) { row ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    row.forEach { workflow ->
                        WorkflowGridTile(
                            workflow = workflow,
                            isSelected = workflow.toolId == selectedToolId,
                            isWide = false,
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onOpenToolWorkspace(workflow.toolId)
                            },
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                        )
                    }
                    if (row.size == 1) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }

        // 3. Equal-width non-capsule supported format capability matrix
        item(key = "section_matrix", contentType = "matrix_card") {
            Text(
                text = strings.toolsMatrixTitle,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.padding(start = 4.dp, top = 8.dp, bottom = 8.dp)
            )
            OmniCard(
                shape = cardShape,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp)
                ) {
                    PrecisionCategoryGrid(
                        items = MediaCategory.entries,
                        selected = selectedMatrixCategory,
                        labelProvider = { strings.categoryLabel(it) },
                        onSelect = { selectedMatrixCategory = it },
                        columns = 4
                    )

                    Spacer(modifier = Modifier.height(14.dp))

                    val (inputs, outputs) = remember(selectedMatrixCategory, strings) {
                        formatSpecCellsFor(selectedMatrixCategory, strings)
                    }

                    Text(
                        text = strings.toolsMatrixInputsLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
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
                        color = if (omniColors.isDuotoneTheme) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.primary
                        }
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    CompactSpecFormatGrid(
                        cells = outputs,
                        highlighted = true
                    )
                }
            }
        }
    }
}

private fun formatSpecCellsFor(
    category: MediaCategory,
    strings: com.omniformat.app.ui.theme.OmniStrings
): Pair<List<SpecFormatCell>, List<SpecFormatCell>> {
    fun canonicalCode(fmt: FileFormat): String = when (fmt) {
        FileFormat.MARKDOWN -> "MD"
        FileFormat.PROPERTIES -> "PROP"
        else -> fmt.label
    }
    val sources = FileFormat.entries.filter { it.category == category }
    val inputs = sources.map { SpecFormatCell(code = canonicalCode(it)) }
    val outputs = sources
        .flatMap { FormatRouter.targetsFor(it) }
        .distinct()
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

@Composable
private fun QuickRecipeTile(
    recipe: ConversionRecipe,
    onClick: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    val interaction = remember { MutableInteractionSource() }
    val shape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(omniColors.cardCornerRadiusDp)
    }
    val title = if (recipe.isBuiltIn) {
        strings.track2.builtInRecipeName(recipe.builtInKey.orEmpty())
    } else {
        recipe.name
    }
    val subtitle = if (recipe.isBuiltIn) {
        strings.track2.builtInRecipeSubtitle(recipe.builtInKey.orEmpty())
    } else {
        when (recipe.toolId) {
            ToolWorkspaceId.WORKFLOW_PDF_WATERMARK,
            ToolWorkspaceId.WORKFLOW_IMAGE_WATERMARK ->
                recipe.pdfWatermarkText.ifBlank { strings.track1.pdfWatermarkDefaultText }
            ToolWorkspaceId.WORKFLOW_PDF_PAGE_NUMBER ->
                com.omniformat.app.data.engine.PdfToolbox.formatPageNumberLabel(1, 12, recipe.pdfPageNumberFormat)
            ToolWorkspaceId.WORKFLOW_IMAGE_GRID ->
                "${recipe.imageGridMode.cols}×${recipe.imageGridMode.rows} · ${recipe.targetFormat.label}"
            ToolWorkspaceId.WORKFLOW_VIDEO_COMPRESS ->
                if (recipe.videoTargetSizeMb > 0.1f) {
                    "${recipe.targetFormat.label} · ${recipe.videoTargetSizeMb.toInt()} MB"
                } else {
                    "${recipe.targetFormat.label} · ${recipe.videoTargetHeight}p"
                }
            ToolWorkspaceId.WORKFLOW_OCR ->
                "${recipe.targetFormat.label} · ${strings.ocrScriptLabel(recipe.ocrScript)}"
            ToolWorkspaceId.WORKFLOW_DOC_SCAN_ENHANCE -> {
                val modeLabel = when (recipe.scanEnhanceMode) {
                    com.omniformat.app.domain.model.ScanEnhanceMode.BW_DOCUMENT -> strings.routeB.scanModeBw
                    com.omniformat.app.domain.model.ScanEnhanceMode.COLOR_ENHANCED -> strings.routeB.scanModeColor
                    com.omniformat.app.domain.model.ScanEnhanceMode.GRAYSCALE_CLEAN -> strings.routeB.scanModeGray
                }
                "${recipe.targetFormat.label} · $modeLabel"
            }
            ToolWorkspaceId.WORKFLOW_A4_LAYOUT -> {
                val modeLabel = when (recipe.a4LayoutMode) {
                    com.omniformat.app.domain.model.A4LayoutMode.ID_CARD_1TO1 -> strings.routeB.a4ModeIdCard
                    com.omniformat.app.domain.model.A4LayoutMode.INVOICE_2UP -> strings.routeB.a4ModeInvoice2
                    com.omniformat.app.domain.model.A4LayoutMode.INVOICE_4UP -> strings.routeB.a4ModeInvoice4
                    com.omniformat.app.domain.model.A4LayoutMode.PHOTO_GRID_2X2 -> strings.routeB.a4ModeGrid2x2
                }
                "${recipe.targetFormat.label} · $modeLabel"
            }
            else -> "${recipe.targetFormat.label} · ${strings.qualityLabel(recipe.quality)}"
        }
    }
    val badgeLabel = if (recipe.isBuiltIn) strings.track2.recipesBuiltInBadge else strings.track2.recipesCustomBadge
    val accent = if (omniColors.isDuotoneTheme) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.primary

    OmniCard(
        shape = shape,
        modifier = modifier
            .liquidPressScale(interaction, pressedScaleX = 0.96f, pressedScaleY = 0.96f)
            .clip(shape)
            .pressSurfaceGlow(interaction, glowColor = MaterialTheme.colorScheme.onSurface, maxAlpha = 0.08f)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 13.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                DomainIconBadge(
                    icon = recipe.toolId.icon(),
                    category = recipe.toolId.domainCategory(),
                    contentDescription = title,
                    iconSize = 23.dp
                )
                if (!recipe.isBuiltIn) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .clickable(onClick = onDelete),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(omniColors.secondaryCardBackground.copy(alpha = 0.7f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = strings.track2.recipesDeleteDesc,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(13.dp)
                            )
                        }
                    }
                } else {
                    Text(
                        text = badgeLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = accent,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                }
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * F1-C Ultra-Minimal Editorial Magazine Poster Category Tile:
 * - Clean concentric squircle OmniCard (zero stamp teeth or bottom-right wave clutter for maximum airy calm)
 * - Frameless I2 architectural monoline icon at top-left
 * - Oversized, bold, faded, tilted (-8°) editorial format-count numeral lightly kissing the top-right corner
 */
@Composable
private fun CategoryToolTile(
    item: ToolCategoryShortcut,
    isWide: Boolean = false,
    isSelected: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val omniColors = LocalOmniColors.current
    val interaction = remember { MutableInteractionSource() }
    val category = item.toolId.domainCategory()
    val formatCount = remember(category) {
        FileFormat.entries.count { it.category == category }
    }
    val accentInk = if (omniColors.isDuotoneTheme) {
        MaterialTheme.colorScheme.onPrimaryContainer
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
                onClick = onClick
            )
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            // F1-C Oversized bold faded tilted editorial format-count watermark numeral kissing top-right corner
            Text(
                text = "$formatCount",
                style = MaterialTheme.typography.headlineMedium.copy(
                    fontSize = 40.sp,
                    lineHeight = 40.sp,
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
            )

            if (isWide) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Icon(
                        imageVector = item.icon,
                        contentDescription = item.title,
                        tint = accentInk,
                        modifier = Modifier.size(28.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = item.title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = item.subtitle,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 15.dp)
                ) {
                    Icon(
                        imageVector = item.icon,
                        contentDescription = item.title,
                        tint = accentInk,
                        modifier = Modifier.size(26.dp)
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = item.subtitle,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun WorkflowGridTile(
    workflow: ToolWorkflowShortcut,
    isSelected: Boolean,
    isWide: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val omniColors = LocalOmniColors.current
    val interaction = remember(workflow.toolId) { MutableInteractionSource() }
    val tileShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape((omniColors.cardCornerRadiusDp - 2f).coerceAtLeast(10f))
    }
    val selectedBorderColor = if (omniColors.isDuotoneTheme) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.primary
    }

    OmniCard(
        shape = tileShape,
        modifier = modifier
            .liquidPressScale(interaction, pressedScaleX = 0.96f, pressedScaleY = 0.95f)
            .clip(tileShape)
            .then(
                if (isSelected) Modifier.border(1.4.dp, selectedBorderColor, tileShape)
                else Modifier
            )
            .pressSurfaceGlow(
                interactionSource = interaction,
                glowColor = MaterialTheme.colorScheme.onSurface,
                maxAlpha = 0.07f
            )
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick
            )
    ) {
        if (isWide) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 15.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                DomainIconBadge(
                    icon = workflow.icon,
                    category = workflow.toolId.domainCategory(),
                    contentDescription = workflow.title,
                    iconSize = 26.dp
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = workflow.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = workflow.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(11.dp)
            ) {
                DomainIconBadge(
                    icon = workflow.icon,
                    category = workflow.toolId.domainCategory(),
                    contentDescription = workflow.title,
                    iconSize = 24.dp
                )
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = workflow.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = workflow.subtitle,
                        style = MaterialTheme.typography.bodySmall.copy(lineHeight = 15.5.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}
