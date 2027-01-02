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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BottomSheetDefaults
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
import com.omniformat.app.domain.model.AppDistribution
import com.omniformat.app.domain.model.ConversionPipeline
import com.omniformat.app.domain.model.ConversionTask
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.MediaCategory
import com.omniformat.app.domain.model.PipelineInputDomain
import com.omniformat.app.domain.model.PipelineStepKind
import com.omniformat.app.domain.model.ToolWorkspaceId
import com.omniformat.app.domain.model.spec
import com.omniformat.app.ui.theme.LocalOmniColors
import com.omniformat.app.ui.theme.LocalOmniStrings
import com.omniformat.app.ui.tools.ToolUiRegistry

/**
 * Pure deterministic lookup of the most useful follow-up specialized workflows
 * for a completed output file format (used by A1 seamless output handoff).
 */
fun resolveNextWorkflowsForFormat(format: FileFormat): List<ToolWorkspaceId> {
    val candidates = when {
        format == FileFormat.PDF -> listOf(
            ToolWorkspaceId.WORKFLOW_PDF_WATERMARK,
            ToolWorkspaceId.WORKFLOW_PDF_PROTECT,
            ToolWorkspaceId.WORKFLOW_PDF_SIGN,
            ToolWorkspaceId.WORKFLOW_PDF_PAGE_NUMBER,
            ToolWorkspaceId.WORKFLOW_OCR,
            ToolWorkspaceId.WORKFLOW_A4_LAYOUT,
            ToolWorkspaceId.WORKFLOW_PDF_ORGANIZE,
            ToolWorkspaceId.WORKFLOW_PRIVACY_REDACT
        )
        format == FileFormat.OFD -> listOf(
            ToolWorkspaceId.WORKFLOW_A4_LAYOUT
        )
        format.category == MediaCategory.IMAGE -> listOf(
            ToolWorkspaceId.WORKFLOW_IMAGE_WATERMARK,
            ToolWorkspaceId.WORKFLOW_PRIVACY_REDACT,
            ToolWorkspaceId.WORKFLOW_STRIP_EXIF,
            ToolWorkspaceId.WORKFLOW_IMAGE_GRID,
            ToolWorkspaceId.WORKFLOW_DOC_SCAN_ENHANCE,
            ToolWorkspaceId.WORKFLOW_A4_LAYOUT,
            ToolWorkspaceId.WORKFLOW_MERGE_PDF
        )
        format.category == MediaCategory.VIDEO -> listOf(
            ToolWorkspaceId.WORKFLOW_MEDIA_TRIM,
            ToolWorkspaceId.WORKFLOW_VIDEO_COMPRESS,
            ToolWorkspaceId.WORKFLOW_VIDEO_GIF,
            ToolWorkspaceId.WORKFLOW_EXTRACT_AUDIO,
            ToolWorkspaceId.WORKFLOW_VIDEO_MUTE,
            ToolWorkspaceId.WORKFLOW_VIDEO_SUBTITLE,
            ToolWorkspaceId.WORKFLOW_MEDIA_CONCAT,
            ToolWorkspaceId.WORKFLOW_STRIP_EXIF
        )
        format.category == MediaCategory.AUDIO -> listOf(
            ToolWorkspaceId.WORKFLOW_MEDIA_TRIM,
            ToolWorkspaceId.WORKFLOW_MEDIA_CONCAT,
            ToolWorkspaceId.WORKFLOW_STRIP_EXIF
        )
        format.category == MediaCategory.ARCHIVE -> listOf(
            ToolWorkspaceId.WORKFLOW_EXTRACT_ARCHIVE
        )
        else -> emptyList()
    }
    return candidates.filter {
        it.spec().accepts(format) && (AppDistribution.hasOfflineOcr || it != ToolWorkspaceId.WORKFLOW_OCR)
    }
}

/**
 * Pure helper: selects compatible follow-up multi-step pipelines for a completed output format,
 * prioritizing user-created pipelines before built-in templates, deduplicated by id.
 */
fun resolveNextPipelinesForFormat(
    format: FileFormat,
    pipelines: List<ConversionPipeline>,
    maxCount: Int = 4
): List<ConversionPipeline> {
    if (pipelines.isEmpty() || maxCount <= 0) return emptyList()
    val compatible = pipelines.filter { pipeline ->
        pipeline.acceptsInitialFormat(format) &&
            (AppDistribution.hasOfflineOcr || pipeline.steps.none { it.kind == PipelineStepKind.OFFLINE_OCR })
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
 * A1 Seamless Output Handoff Sheet:
 * Lets the user send any completed conversion output straight into General Format Conversion,
 * a context-aware specialized tool workspace, or a compatible multi-step pipeline without
 * re-picking from the file manager.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContinueProcessingSheet(
    task: ConversionTask,
    pipelines: List<ConversionPipeline> = emptyList(),
    onDismiss: () -> Unit,
    onContinueGeneralConvert: (ConversionTask) -> Unit,
    onContinueToWorkspace: (ConversionTask, ToolWorkspaceId) -> Unit,
    onContinueToPipeline: (ConversionTask, ConversionPipeline) -> Unit = { _, _ -> }
) {
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    val haptic = LocalHapticFeedback.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val cardShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(omniColors.cardCornerRadiusDp)
    }
    val tileShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, ratio = 0.72f, minDp = 12f, maxDp = 18f))
    }
    val outputName = remember(task.outputDisplayPath, task.sourceName) {
        task.outputDisplayPath
            .trimEnd('/')
            .substringAfterLast('/')
            .takeIf { it.isNotBlank() && it != "..." }
            ?: task.sourceName
    }
    val nextWorkflows = remember(task.targetFormat) {
        resolveNextWorkflowsForFormat(task.targetFormat)
    }
    val workflowRows = remember(nextWorkflows) { nextWorkflows.chunked(2) }
    val nextPipelines = remember(task.targetFormat, pipelines) {
        resolveNextPipelinesForFormat(task.targetFormat, pipelines, maxCount = 4)
    }
    val pipelineRows = remember(nextPipelines) { nextPipelines.chunked(2) }
    val accent = if (omniColors.isDuotoneTheme) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.primary
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = AsymmetricSquircleShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = omniColors.sheetBackground,
        scrimColor = BottomSheetDefaults.ScrimColor,
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) },
        dragHandle = null
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .sheetBoundaryBorder(omniColors)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .navigationBarsPadding()
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            OmniSheetDragHandle()
            // Sheet title & output file header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                DomainIconBadge(
                    icon = OmniBrandIcons.forCategory(task.targetFormat.category),
                    category = task.targetFormat.category,
                    contentDescription = null,
                    iconSize = 26.dp
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = strings.mediaExtras.taskContinueSheetTitle,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "$outputName · ${task.targetFormat.label}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // Primary entry: General Format Conversion
            val generalInteraction = remember { MutableInteractionSource() }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidPressScale(generalInteraction, pressedScaleX = 0.97f, pressedScaleY = 0.97f)
                    .clip(cardShape)
                    .background(omniColors.sheetCardBackground)
                    .border(0.85.dp, accent.copy(alpha = 0.35f), cardShape)
                    .clickable(interactionSource = generalInteraction, indication = null, role = Role.Button) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onDismiss()
                        onContinueGeneralConvert(task)
                    }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(
                    imageVector = OmniUiIcons.SwapHoriz,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(24.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = strings.mediaExtras.taskContinueGeneralTitle,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = strings.mediaExtras.taskContinueGeneralSub,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Icon(
                    imageVector = OmniBrandIcons.ActionChevronRight,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(18.dp)
                )
            }

            // Context-aware compatible specialized workspaces (2-col equal-width frameless I2 grid)
            if (workflowRows.isNotEmpty()) {
                Text(
                    text = strings.mediaExtras.taskContinueWorkflowsHeader,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 2.dp, top = 2.dp)
                )
                workflowRows.forEach { row ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Min),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        row.forEach { toolId ->
                            val title = ToolUiRegistry.title(toolId, strings)
                            val tileInteraction = remember(toolId) { MutableInteractionSource() }
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .liquidPressScale(tileInteraction, pressedScaleX = 0.96f, pressedScaleY = 0.96f)
                                    .clip(tileShape)
                                    .background(omniColors.sheetCardBackground)
                                    .border(0.75.dp, omniColors.hairlineDivider, tileShape)
                                    .clickable(interactionSource = tileInteraction, indication = null, role = Role.Button) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onDismiss()
                                        onContinueToWorkspace(task, toolId)
                                    }
                                    .padding(horizontal = 13.dp, vertical = 13.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                DomainIconBadge(
                                    icon = ToolUiRegistry.iconFor(toolId),
                                    category = ToolUiRegistry.domainCategoryFor(toolId),
                                    contentDescription = null,
                                    iconSize = 21.dp
                                )
                                Text(
                                    text = title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                        if (row.size == 1) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }

            // Context-aware compatible multi-step pipelines (2-col equal-width squircle cards)
            if (pipelineRows.isNotEmpty()) {
                Text(
                    text = strings.v120.pipelineSectionTitle,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 2.dp, top = 2.dp)
                )
                pipelineRows.forEach { row ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Min),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        row.forEach { pipeline ->
                            val title = if (pipeline.isBuiltIn) {
                                strings.v120.builtInPipelineName(pipeline.builtInKey.orEmpty())
                            } else {
                                pipeline.name
                            }
                            val tileInteraction = remember(pipeline.id) { MutableInteractionSource() }
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .liquidPressScale(tileInteraction, pressedScaleX = 0.96f, pressedScaleY = 0.96f)
                                    .clip(tileShape)
                                    .background(omniColors.sheetCardBackground)
                                    .border(0.75.dp, omniColors.hairlineDivider, tileShape)
                                    .clickable(interactionSource = tileInteraction, indication = null, role = Role.Button) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onDismiss()
                                        onContinueToPipeline(task, pipeline)
                                    }
                                    .padding(horizontal = 12.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                DomainIconBadge(
                                    icon = OmniBrandIcons.forPipelineDomain(pipeline.inputDomain),
                                    category = pipeline.inputDomain.toBadgeCategory(),
                                    contentDescription = null,
                                    iconSize = 21.dp
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = title,
                                        style = MaterialTheme.typography.bodyMedium,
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
                                    tint = accent,
                                    modifier = Modifier.size(16.dp)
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
    }
}
