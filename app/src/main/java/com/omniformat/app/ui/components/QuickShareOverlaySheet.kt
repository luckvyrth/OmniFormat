package com.omniformat.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.omniformat.app.data.io.UriCacheRepository
import com.omniformat.app.domain.model.ConversionPipeline
import com.omniformat.app.domain.model.ConversionRecipe
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.ImportedFileItem
import com.omniformat.app.domain.model.MediaCategory
import com.omniformat.app.domain.model.PipelineInputDomain
import com.omniformat.app.domain.model.spec
import com.omniformat.app.ui.theme.LocalOmniColors
import com.omniformat.app.ui.theme.LocalOmniStrings
import com.omniformat.app.ui.tools.domainCategory
import com.omniformat.app.ui.tools.icon

/**
 * Pure helper: ranks the most practical everyday target formats first for the compact
 * external-share quick-convert overlay, guaranteeing every returned format is strictly
 * present in [availableTargets] (zero dead links).
 */
fun resolveQuickShareTargets(
    sourceFormats: List<FileFormat>,
    availableTargets: List<FileFormat>,
    maxCount: Int = 8
): List<FileFormat> {
    if (availableTargets.isEmpty() || maxCount <= 0) return emptyList()
    val first = sourceFormats.firstOrNull()
    val preferredOrder: List<FileFormat> = when {
        first == FileFormat.PDF -> listOf(
            FileFormat.DOCX, FileFormat.JPG, FileFormat.PNG, FileFormat.XLSX,
            FileFormat.TXT, FileFormat.MARKDOWN, FileFormat.EPUB, FileFormat.HTML
        )
        first?.category == MediaCategory.IMAGE -> listOf(
            FileFormat.JPG, FileFormat.PNG, FileFormat.WEBP, FileFormat.PDF,
            FileFormat.HEIC, FileFormat.GIF, FileFormat.ICO, FileFormat.ZIP
        )
        first?.category == MediaCategory.VIDEO -> listOf(
            FileFormat.MP4, FileFormat.MP3, FileFormat.GIF, FileFormat.WEBP,
            FileFormat.MKV, FileFormat.MOV, FileFormat.M4A, FileFormat.SRT
        )
        first?.category == MediaCategory.AUDIO -> listOf(
            FileFormat.MP3, FileFormat.WAV, FileFormat.M4A, FileFormat.FLAC,
            FileFormat.AAC, FileFormat.OGG, FileFormat.OPUS, FileFormat.ZIP
        )
        first?.category == MediaCategory.DOCUMENT -> listOf(
            FileFormat.PDF, FileFormat.DOCX, FileFormat.TXT, FileFormat.MARKDOWN,
            FileFormat.HTML, FileFormat.EPUB, FileFormat.XLSX, FileFormat.ZIP
        )
        first?.category == MediaCategory.ARCHIVE -> listOf(
            FileFormat.ZIP, FileFormat.TGZ, FileFormat.TAR, FileFormat.TBZ2
        )
        first?.category == MediaCategory.SUBTITLE -> listOf(
            FileFormat.SRT, FileFormat.VTT, FileFormat.ASS, FileFormat.LRC, FileFormat.TXT
        )
        first?.category == MediaCategory.DATA -> listOf(
            FileFormat.JSON, FileFormat.YAML, FileFormat.CSV, FileFormat.XLSX,
            FileFormat.XML, FileFormat.TOML
        )
        first?.category == MediaCategory.FONT -> listOf(
            FileFormat.TTF, FileFormat.WOFF2, FileFormat.WOFF, FileFormat.OTF
        )
        else -> emptyList()
    }
    val availSet = availableTargets.toSet()
    val ranked = buildList {
        preferredOrder.forEach { fmt ->
            if (fmt in availSet && fmt !in this) add(fmt)
        }
        availableTargets.forEach { fmt ->
            if (fmt !in this) add(fmt)
        }
    }
    return ranked.take(maxCount)
}

/**
 * Pure helper: selects compatible built-in & user recipes for externally shared files,
 * prioritizing user-created recipes first while enforcing `spec.accepts(fmt)` & `minFileCount`.
 */
fun resolveQuickShareRecipes(
    sourceFormats: List<FileFormat>,
    recipes: List<ConversionRecipe>,
    maxCount: Int = 4
): List<ConversionRecipe> {
    if (sourceFormats.isEmpty() || recipes.isEmpty() || maxCount <= 0) return emptyList()
    val compatible = recipes.filter { recipe ->
        val spec = recipe.toolId.spec()
        sourceFormats.size >= spec.minFileCount &&
            sourceFormats.all { fmt -> spec.accepts(fmt) }
    }
    val customFirst = compatible.filter { !it.isBuiltIn } + compatible.filter { it.isBuiltIn }
    return customFirst.distinctBy { it.id }.take(maxCount)
}

/**
 * Pure helper: selects compatible multi-step pipelines for externally shared files.
 * Every source format must satisfy [ConversionPipeline.acceptsInitialFormat]; custom pipelines
 * are prioritized ahead of built-in templates, deduplicated by id, and capped at [maxCount].
 */
fun resolveQuickSharePipelines(
    sourceFormats: List<FileFormat>,
    pipelines: List<ConversionPipeline>,
    maxCount: Int = 4
): List<ConversionPipeline> {
    if (sourceFormats.isEmpty() || pipelines.isEmpty() || maxCount <= 0) return emptyList()
    val compatible = pipelines.filter { pipeline ->
        sourceFormats.all { fmt -> pipeline.acceptsInitialFormat(fmt) }
    }
    val customFirst = compatible.filter { !it.isBuiltIn } + compatible.filter { it.isBuiltIn }
    return customFirst.distinctBy { it.id }.take(maxCount)
}

private fun PipelineInputDomain.toBadgeCategory(): MediaCategory = when (this) {
    PipelineInputDomain.IMAGE -> MediaCategory.IMAGE
    PipelineInputDomain.PDF, PipelineInputDomain.DOCUMENT -> MediaCategory.DOCUMENT
    PipelineInputDomain.VIDEO -> MediaCategory.VIDEO
    PipelineInputDomain.AUDIO -> MediaCategory.AUDIO
}

/**
 * Compact, zero-clutter Quick-Convert Bottom Sheet shown when files are shared into OmniFormat
 * from external apps (WeChat, Gallery, Browser, Files).
 *
 * - 1-tap target selection (4-column equal-width OmniSelectableTile grid, zero variable capsules)
 * - Compatible 1-tap recipes that hand staged files directly into the pre-configured workspace
 * - Compatible multi-step pipelines that hand staged files directly into PipelineRunnerScreen
 * - Seamless "Full options >" escape hatch to expand into the complete [ConversionConfigSheet]
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickShareOverlaySheet(
    importedFiles: List<ImportedFileItem>,
    availableTargets: List<FileFormat>,
    selectedTarget: FileFormat?,
    extractArchiveSelected: Boolean,
    recipes: List<ConversionRecipe>,
    pipelines: List<ConversionPipeline> = emptyList(),
    onSelectTarget: (FileFormat) -> Unit,
    onSelectExtractArchive: (Boolean) -> Unit,
    onStartQuickConvert: () -> Unit,
    onApplyRecipe: (ConversionRecipe) -> Unit,
    onApplyPipeline: (ConversionPipeline) -> Unit = {},
    onExpandFullConfig: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val haptic = LocalHapticFeedback.current
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    val primary = MaterialTheme.colorScheme.primary
    val accentInk = if (omniColors.isDuotoneTheme) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        primary
    }

    val sourceFormats = remember(importedFiles) { importedFiles.map { it.format } }
    val allArchives = remember(sourceFormats) {
        sourceFormats.isNotEmpty() && sourceFormats.all { it.category == MediaCategory.ARCHIVE }
    }
    val quickTargets = remember(sourceFormats, availableTargets) {
        resolveQuickShareTargets(sourceFormats, availableTargets, maxCount = if (allArchives) 7 else 8)
    }
    val matchingRecipes = remember(sourceFormats, recipes) {
        resolveQuickShareRecipes(sourceFormats, recipes, maxCount = 4)
    }
    val matchingPipelines = remember(sourceFormats, pipelines) {
        resolveQuickSharePipelines(sourceFormats, pipelines, maxCount = 4)
    }
    val totalSizeText = remember(importedFiles) {
        UriCacheRepository.formatBytes(importedFiles.sumOf { it.sizeBytes })
    }
    val firstFile = importedFiles.firstOrNull()
    val cardShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, ratio = 0.72f, minDp = 12f, maxDp = 22f))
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
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 26.dp)
        ) {
            OmniSheetDragHandle()

            // Header: Title + "Full options >" link
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = strings.v110.quickShareTitle,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Row(
                    modifier = Modifier
                        .omniMinTouchTarget()
                        .clip(squircleShape(10f))
                        .clickable(role = Role.Button) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onExpandFullConfig()
                        }
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = strings.v110.quickShareMoreOptions,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = accentInk,
                        maxLines = 1,
                        softWrap = false
                    )
                    Icon(
                        imageVector = OmniBrandIcons.ActionChevronRight,
                        contentDescription = null,
                        tint = accentInk,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Compact File Summary Card
            if (firstFile != null) {
                OmniCard(
                    shape = cardShape,
                    containerColor = omniColors.secondaryCardBackground,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        DomainIconBadge(
                            icon = if (importedFiles.size > 1) {
                                OmniBrandIcons.MultiFileStack
                            } else {
                                OmniBrandIcons.forCategory(firstFile.format.category)
                            },
                            category = firstFile.format.category,
                            contentDescription = null,
                            iconSize = 24.dp
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (importedFiles.size == 1) {
                                    firstFile.displayName
                                } else {
                                    strings.v110.quickShareBatchSummary(firstFile.displayName, importedFiles.size)
                                },
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = "${firstFile.format.label} · $totalSizeText",
                                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            // 1. Recommended Target Formats (Equal-width 4-column grid, zero capsules)
            Text(
                text = strings.v110.quickShareTargetsLabel,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(10.dp))

            FormatTargetSelectorGrid(
                availableTargets = quickTargets,
                selectedTarget = if (extractArchiveSelected) null else selectedTarget,
                onSelectTarget = { fmt ->
                    onSelectExtractArchive(false)
                    onSelectTarget(fmt)
                },
                extractActionLabel = if (allArchives) strings.configExtractActionPill else null,
                extractActionSelected = extractArchiveSelected,
                onSelectExtractAction = if (allArchives) ({ onSelectExtractArchive(true) }) else null
            )

            // 2. Compatible 1-Tap Recipes (2-column equal-width cards)
            if (matchingRecipes.isNotEmpty()) {
                Spacer(modifier = Modifier.height(18.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = strings.v110.quickShareRecipesLabel,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = strings.v110.quickShareRecipeTapHint,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
                val recipeShape = remember(omniColors.cardCornerRadiusDp) {
                    squircleShape(resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, ratio = 0.62f, minDp = 10f, maxDp = 18f))
                }
                matchingRecipes.chunked(2).forEachIndexed { rowIdx, pair ->
                    if (rowIdx > 0) Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        pair.forEach { recipe ->
                            val interaction = remember { MutableInteractionSource() }
                            val title = if (recipe.isBuiltIn) {
                                strings.track2.builtInRecipeName(recipe.builtInKey.orEmpty())
                            } else {
                                recipe.name
                            }
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .liquidPressScale(interaction, pressedScaleX = 0.97f, pressedScaleY = 0.97f)
                                    .clip(recipeShape)
                                    .background(omniColors.secondaryCardBackground)
                                    .border(0.65.dp, omniColors.hairlineDivider, recipeShape)
                                    .clickable(interactionSource = interaction, indication = null, role = Role.Button) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onApplyRecipe(recipe)
                                    }
                                    .padding(horizontal = 12.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(9.dp)
                            ) {
                                DomainIconBadge(
                                    icon = recipe.toolId.icon(),
                                    category = recipe.toolId.domainCategory(),
                                    contentDescription = null,
                                    iconSize = 20.dp
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = title,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = recipe.targetFormat.label,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                        if (pair.size == 1) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }

            // 3. Compatible Multi-Step Pipelines (2-column equal-width squircle cards)
            if (matchingPipelines.isNotEmpty()) {
                Spacer(modifier = Modifier.height(18.dp))
                Text(
                    text = strings.v120.pipelineSectionTitle,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(10.dp))
                val pipelineShape = remember(omniColors.cardCornerRadiusDp) {
                    squircleShape(resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, ratio = 0.62f, minDp = 10f, maxDp = 18f))
                }
                matchingPipelines.chunked(2).forEachIndexed { rowIdx, pair ->
                    if (rowIdx > 0) Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Min),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        pair.forEach { pipeline ->
                            val interaction = remember(pipeline.id) { MutableInteractionSource() }
                            val title = if (pipeline.isBuiltIn) {
                                strings.v120.builtInPipelineName(pipeline.builtInKey.orEmpty())
                            } else {
                                pipeline.name
                            }
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .liquidPressScale(interaction, pressedScaleX = 0.97f, pressedScaleY = 0.97f)
                                    .clip(pipelineShape)
                                    .background(omniColors.secondaryCardBackground)
                                    .border(0.65.dp, omniColors.hairlineDivider, pipelineShape)
                                    .clickable(interactionSource = interaction, indication = null, role = Role.Button) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onApplyPipeline(pipeline)
                                    }
                                    .padding(horizontal = 12.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                DomainIconBadge(
                                    icon = OmniBrandIcons.forPipelineDomain(pipeline.inputDomain),
                                    category = pipeline.inputDomain.toBadgeCategory(),
                                    contentDescription = null,
                                    iconSize = 20.dp
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = title,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = strings.v120.pipelineStepsBadge(pipeline.steps.size),
                                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Icon(
                                    imageVector = OmniBrandIcons.ActionChevronRight,
                                    contentDescription = null,
                                    tint = accentInk,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                        if (pair.size == 1) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(22.dp))

            val startLabel = when {
                extractArchiveSelected -> strings.configExtractActionButton
                selectedTarget != null -> strings.uiCraft.startActionWithFormat(
                    selectedTarget.label,
                    importedFiles.size
                )
                else -> strings.configStartAction
            }
            OmniPrimaryButton(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onStartQuickConvert()
                },
                enabled = extractArchiveSelected || selectedTarget != null,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = startLabel,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
