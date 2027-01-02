package com.omniformat.app.ui.components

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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniformat.app.domain.model.A4LayoutMode
import com.omniformat.app.domain.model.AppDistribution
import com.omniformat.app.domain.model.ConversionPipeline
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.ImageGridMode
import com.omniformat.app.domain.model.ImportedFileItem
import com.omniformat.app.domain.model.MediaCategory
import com.omniformat.app.domain.model.OcrScript
import com.omniformat.app.domain.model.PdfPageNumberFormat
import com.omniformat.app.domain.model.PdfPageNumberPosition
import com.omniformat.app.domain.model.PipelineInputDomain
import com.omniformat.app.domain.model.PipelineStep
import com.omniformat.app.domain.model.PipelineStepGroup
import com.omniformat.app.domain.model.PipelineStepKind
import com.omniformat.app.domain.model.PipelineValidator
import com.omniformat.app.domain.model.ScanEnhanceMode
import com.omniformat.app.domain.model.StitchOrientation
import com.omniformat.app.domain.model.VideoCropAspect
import com.omniformat.app.domain.model.VideoRotationOption
import com.omniformat.app.ui.theme.LocalOmniColors
import com.omniformat.app.ui.theme.LocalOmniStrings
import com.omniformat.app.ui.theme.OmniStrings
import com.omniformat.app.ui.theme.domainAccentFor
import org.json.JSONObject
import java.util.UUID

/**
 * Clean 2-column poster card shown on the Flows tab (zero noisy action buttons on card face;
 * edit / duplicate / delete live cleanly inside the Level-2 Runner screen's top bar).
 */
@Composable
fun PipelineSummaryCard(
    pipeline: ConversionPipeline,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    val interaction = remember { MutableInteractionSource() }
    val shape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(omniColors.cardCornerRadiusDp)
    }
    val domainCategory = when (pipeline.inputDomain) {
        PipelineInputDomain.IMAGE -> MediaCategory.IMAGE
        PipelineInputDomain.PDF, PipelineInputDomain.DOCUMENT -> MediaCategory.DOCUMENT
        PipelineInputDomain.VIDEO -> MediaCategory.VIDEO
        PipelineInputDomain.AUDIO -> MediaCategory.AUDIO
    }
    val accentInk = if (omniColors.isDuotoneTheme) {
        omniColors.accentInk
    } else {
        domainAccentFor(domainCategory, omniColors.isDark).content
    }
    val domainIcon = OmniBrandIcons.forPipelineDomain(pipeline.inputDomain)
    val title = if (pipeline.isBuiltIn) {
        strings.v120.builtInPipelineName(pipeline.builtInKey.orEmpty())
    } else {
        pipeline.name
    }
    val finalFormat = remember(pipeline) { pipeline.resolvedFinalOutputFormat() }
    val routeBadge = "${strings.v120.domainLabel(pipeline.inputDomain)} → ${finalFormat.label}"

    OmniCard(
        shape = shape,
        modifier = modifier
            .liquidPressScale(interaction, pressedScaleX = 0.96f, pressedScaleY = 0.95f)
            .clip(shape)
            .pressSurfaceGlow(interactionSource = interaction, glowColor = MaterialTheme.colorScheme.onSurface, maxAlpha = 0.06f)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick
            )
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            // Large faded tilted domain icon watermark at top-right (unified with Formats & Tools)
            Icon(
                imageVector = domainIcon,
                contentDescription = null,
                tint = accentInk.copy(alpha = if (omniColors.isDark) 0.14f else 0.10f),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(58.dp)
                    .offset(x = 8.dp, y = (-6).dp)
                    .graphicsLayer { rotationZ = -10f }
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 15.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = domainIcon,
                        contentDescription = title,
                        tint = accentInk,
                        modifier = Modifier.size(23.dp)
                    )
                    Text(
                        text = strings.v120.pipelineStepsBadge(pipeline.steps.size),
                        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontSize = 15.5.sp,
                            letterSpacing = (-0.2).sp
                        ),
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = routeBadge,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = accentInk,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

/**
 * Clean 2-card Level-2 screen for running a validated multi-step [ConversionPipeline].
 * Integrated under the scaffold's unified [FloatingLiquidGlassTopBar] (Fork / Edit / Delete
 * actions live in the shared top bar, while destructive deletion requires confirmation).
 */
@Composable
fun PipelineRunnerScreen(
    pipeline: ConversionPipeline,
    stagedFiles: List<ImportedFileItem>,
    onPickFiles: (Array<String>) -> Unit,
    onRemoveFile: (Int) -> Unit,
    onRunPipeline: (watermarkOverride: String, pdfPassword: String, zipPassword: String) -> Unit,
    onDeletePipeline: () -> Unit,
    topContentPadding: Dp = 8.dp,
    showDeleteConfirmDialog: Boolean = false,
    onDismissDeleteConfirm: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    val focusManager = LocalFocusManager.current
    val haptic = LocalHapticFeedback.current
    val accent = omniColors.accentInk
    val cardShape = remember(omniColors.cardCornerRadiusDp) { squircleShape(omniColors.cardCornerRadiusDp) }
    val fieldShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, ratio = 0.62f, minDp = 10f, maxDp = 18f))
    }

    val hasWatermark = pipeline.hasWatermarkStep
    val requiresPdfPassword = pipeline.requiresPdfProtectPassword
    val supportsZipPassword = pipeline.supportsZipPassword
    val defaultWm = remember(pipeline, strings) {
        pipeline.steps.firstOrNull { it.watermarkText.isNotBlank() }?.watermarkText.orEmpty()
    }
    var watermarkDraft by remember(pipeline.id) { mutableStateOf(defaultWm) }
    var pdfPasswordDraft by remember(pipeline.id) { mutableStateOf("") }
    var zipPasswordDraft by remember(pipeline.id) { mutableStateOf("") }

    val canRun = stagedFiles.isNotEmpty() && (!requiresPdfPassword || pdfPasswordDraft.isNotBlank())
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .imePadding(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Scrollable 2-Card Body (sits cleanly beneath the unified glass top bar)
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .widthIn(max = 760.dp)
                .fillMaxWidth(),
            contentPadding = PaddingValues(
                start = 20.dp,
                end = 20.dp,
                top = topContentPadding,
                bottom = 12.dp
            ),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Card 1: Clean Vertical Timeline Steps
            item(key = "runner_card_steps") {
                val repFmt = stagedFiles.firstOrNull()?.format ?: pipeline.inputDomain.representativeFormat()
                val finalFmt = pipeline.resolvedFinalOutputFormat(repFmt)
                OmniCard(shape = cardShape, modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = strings.v120.pipelineStepsBadge(pipeline.steps.size),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "${strings.v120.domainLabel(pipeline.inputDomain)} → ${finalFmt.label}",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = accent
                            )
                        }

                        var curFmt = repFmt
                        Column(modifier = Modifier.fillMaxWidth()) {
                            pipeline.steps.forEachIndexed { idx, step ->
                                val outFmt = step.resolvedOutputFormat(curFmt)
                                val summary = formatStepSummary(step, curFmt, strings)
                                val isLast = idx == pipeline.steps.lastIndex
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(IntrinsicSize.Min),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        modifier = Modifier.fillMaxHeight()
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(24.dp)
                                                .clip(CircleShape)
                                                .background(MaterialTheme.colorScheme.primary),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = "${idx + 1}",
                                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.onPrimary
                                            )
                                        }
                                        if (!isLast) {
                                            Box(
                                                modifier = Modifier
                                                    .width(1.5.dp)
                                                    .weight(1f)
                                                    .padding(vertical = 4.dp)
                                                    .background(omniColors.hairlineDivider)
                                            )
                                        }
                                    }
                                    Column(
                                        modifier = Modifier
                                            .weight(1f)
                                            .padding(bottom = if (isLast) 0.dp else 14.dp),
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Text(
                                            text = strings.v120.stepKindLabel(step.kind),
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = summary,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                curFmt = outFmt
                            }
                        }
                    }
                }
            }

            // Card 2: File Import & Conditional Runtime Options
            item(key = "runner_card_inputs") {
                OmniCard(shape = cardShape, modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (stagedFiles.isEmpty()) {
                                    strings.v120.pipelineRunnerSelectFiles
                                } else {
                                    strings.v120.pipelineRunnerSelectedCount(stagedFiles.size)
                                },
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "+ ${strings.v120.domainLabel(pipeline.inputDomain)}",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = accent,
                                modifier = Modifier
                                    .omniMinTouchTarget()
                                    .clip(squircleShape(10f))
                                    .background(omniColors.secondaryCardBackground)
                                    .clickable(role = Role.Button) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onPickFiles(pipeline.effectivePickerMimeTypes())
                                    }
                                    .padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }

                        if (stagedFiles.isEmpty()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(fieldShape)
                                    .background(omniColors.secondaryCardBackground.copy(alpha = 0.65f))
                                    .border(0.85.dp, omniColors.hairlineDivider, fieldShape)
                                    .clickable(role = Role.Button) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onPickFiles(pipeline.effectivePickerMimeTypes())
                                    }
                                    .padding(vertical = 22.dp, horizontal = 14.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = OmniBrandIcons.ActionPlus,
                                        contentDescription = null,
                                        tint = accent,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = strings.v120.pipelineRunnerSelectFiles,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        } else {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(fieldShape)
                                    .background(omniColors.secondaryCardBackground)
                            ) {
                                stagedFiles.forEachIndexed { idx, file ->
                                    if (idx > 0) {
                                        HorizontalDivider(
                                            modifier = Modifier.padding(horizontal = 12.dp),
                                            thickness = 0.5.dp,
                                            color = omniColors.hairlineDivider
                                        )
                                    }
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            text = file.displayName,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Text(
                                            text = file.format.label,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Box(
                                            modifier = Modifier
                                                .omniMinTouchTarget()
                                                .clip(CircleShape)
                                                .clickable(role = Role.Button) {
                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    onRemoveFile(idx)
                                                },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = OmniBrandIcons.ActionClose,
                                                contentDescription = strings.v120.pipelineRemoveStepDesc,
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        if (hasWatermark) {
                            OutlinedTextField(
                                value = watermarkDraft,
                                onValueChange = { watermarkDraft = it.take(48) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                                label = { Text(strings.v120.pipelineRunnerWatermarkLabel) },
                                placeholder = { Text(strings.track1.pdfWatermarkDefaultText) },
                                shape = fieldShape,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        if (requiresPdfPassword) {
                            OutlinedTextField(
                                value = pdfPasswordDraft,
                                onValueChange = { pdfPasswordDraft = it.take(64) },
                                singleLine = true,
                                visualTransformation = PasswordVisualTransformation(),
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Password,
                                    imeAction = ImeAction.Done
                                ),
                                keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                                isError = stagedFiles.isNotEmpty() && pdfPasswordDraft.isBlank(),
                                label = { Text(strings.v120.pipelineRunnerPdfPassLabel) },
                                shape = fieldShape,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        if (supportsZipPassword) {
                            OutlinedTextField(
                                value = zipPasswordDraft,
                                onValueChange = { zipPasswordDraft = it.take(64) },
                                singleLine = true,
                                visualTransformation = PasswordVisualTransformation(),
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Password,
                                    imeAction = ImeAction.Done
                                ),
                                keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                                label = { Text(strings.v120.pipelineRunnerZipPassLabel) },
                                shape = fieldShape,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
            }
        }

        // Fixed Bottom Primary Action
        Box(
            modifier = Modifier
                .widthIn(max = 760.dp)
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(top = 8.dp, bottom = navBottom + 16.dp)
        ) {
            OmniPrimaryButton(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onRunPipeline(watermarkDraft.trim(), pdfPasswordDraft.trim(), zipPasswordDraft)
                },
                enabled = canRun,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = if (requiresPdfPassword && pdfPasswordDraft.isBlank() && stagedFiles.isNotEmpty()) {
                        strings.v120.pipelineRunnerPdfPassRequiredCta
                    } else {
                        strings.v120.pipelineRunnerRunAction
                    },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }

    if (showDeleteConfirmDialog && !pipeline.isBuiltIn) {
        AlertDialog(
            onDismissRequest = onDismissDeleteConfirm,
            containerColor = omniColors.sheetCardBackground,
            shape = cardShape,
            title = { Text(strings.v140.pipelineDeleteConfirmTitle) },
            text = { Text(strings.v140.pipelineDeleteConfirmDesc) },
            confirmButton = {
                TextButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onDismissDeleteConfirm()
                        onDeletePipeline()
                    }
                ) {
                    Text(
                        text = strings.v120.pipelineDeleteAction,
                        color = omniColors.dangerInk,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissDeleteConfirm) {
                    Text(strings.customColorCancel)
                }
            }
        )
    }
}

/**
 * Clean 2-card Level-2 screen for creating or editing a 2-5 step [ConversionPipeline].
 * Integrated under the scaffold's unified [FloatingLiquidGlassTopBar] (Save action is hosted
 * in the shared top bar and driven by [onHeaderStateChanged]).
 */
@Composable
fun PipelineEditorScreen(
    initialPipeline: ConversionPipeline? = null,
    routeEditingPipelineId: String? = null,
    isForking: Boolean = false,
    pipelinesLoaded: Boolean = true,
    onSavePipeline: (ConversionPipeline) -> Unit,
    topContentPadding: Dp = 8.dp,
    onHeaderStateChanged: (canSave: Boolean, onSave: () -> Unit) -> Unit = { _, _ -> },
    onDirtyStateChanged: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    val focusManager = LocalFocusManager.current
    val haptic = LocalHapticFeedback.current
    val accent = omniColors.accentInk
    val cardShape = remember(omniColors.cardCornerRadiusDp) { squircleShape(omniColors.cardCornerRadiusDp) }
    val fieldShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, ratio = 0.62f, minDp = 10f, maxDp = 18f))
    }

    val editingId = rememberSaveable(routeEditingPipelineId ?: initialPipeline?.id, isForking) {
        when {
            !isForking && !routeEditingPipelineId.isNullOrBlank() && !routeEditingPipelineId.startsWith("builtin_") ->
                routeEditingPipelineId
            initialPipeline != null && !initialPipeline.isBuiltIn && !isForking ->
                initialPipeline.id
            else -> "custom_pipe_${UUID.randomUUID().toString().take(8)}"
        }
    }
    val initialName = remember(initialPipeline, isForking, strings) {
        when {
            initialPipeline == null -> ""
            initialPipeline.isBuiltIn -> "${strings.v120.builtInPipelineName(initialPipeline.builtInKey.orEmpty())} (2)"
            isForking -> "${initialPipeline.name} (2)"
            else -> initialPipeline.name
        }.take(32)
    }

    var nameDraft by rememberSaveable(editingId) { mutableStateOf(initialName) }
    var domainName by rememberSaveable(editingId) {
        mutableStateOf((initialPipeline?.inputDomain ?: PipelineInputDomain.IMAGE).name)
    }
    val domain = remember(domainName) {
        runCatching { PipelineInputDomain.valueOf(domainName) }.getOrDefault(PipelineInputDomain.IMAGE)
    }
    var stepsJson by rememberSaveable(editingId) {
        val draft = ConversionPipeline(
            id = editingId,
            name = "draft",
            inputDomain = initialPipeline?.inputDomain ?: PipelineInputDomain.IMAGE,
            steps = initialPipeline?.steps ?: emptyList()
        )
        mutableStateOf(ConversionPipeline.toJson(draft).toString())
    }
    val steps = remember(stepsJson) {
        runCatching { ConversionPipeline.fromJson(JSONObject(stepsJson))?.steps }.getOrNull() ?: emptyList()
    }
    val updateSteps: (PipelineInputDomain, List<PipelineStep>) -> Unit = { targetDomain, nextSteps ->
        stepsJson = ConversionPipeline.toJson(
            ConversionPipeline(
                id = editingId,
                name = "draft",
                inputDomain = targetDomain,
                steps = nextSteps
            )
        ).toString()
    }
    var showAddStepSheet by rememberSaveable(editingId) { mutableStateOf(false) }
    var editingStepIdx by rememberSaveable(editingId) { mutableIntStateOf(-1) }

    val candidate = remember(editingId, nameDraft, domain, steps) {
        ConversionPipeline(
            id = editingId,
            name = nameDraft.trim().take(32),
            builtInKey = null,
            inputDomain = domain,
            steps = steps
        )
    }
    val validation = remember(candidate) { PipelineValidator.validate(candidate) }
    val tailState = remember(domain, steps) {
        var f = domain.representativeFormat()
        var locked = false
        steps.forEach { s ->
            f = s.resolvedOutputFormat(f)
            if (s.kind == PipelineStepKind.PDF_PROTECT) locked = true
        }
        f to locked
    }
    val nextAllowed = remember(tailState, steps) {
        if (steps.size >= ConversionPipeline.MAX_STEPS) {
            emptyList()
        } else {
            PipelineValidator.nextAllowedKinds(
                currentFormat = tailState.first,
                previousKind = steps.lastOrNull()?.kind,
                pdfLocked = tailState.second
            )
        }
    }
    val canSave = pipelinesLoaded && nameDraft.trim().isNotEmpty() && validation.isValid
    val isDirty = nameDraft != initialName ||
        domain != (initialPipeline?.inputDomain ?: PipelineInputDomain.IMAGE) ||
        steps != (initialPipeline?.steps ?: emptyList<PipelineStep>())
    val latestCandidate by rememberUpdatedState(candidate)
    val latestCanSave by rememberUpdatedState(canSave)
    val latestOnSave by rememberUpdatedState(onSavePipeline)
    val latestHeaderCallback by rememberUpdatedState(onHeaderStateChanged)
    val latestDirtyCallback by rememberUpdatedState(onDirtyStateChanged)
    val stableSaveAction = remember {
        {
            if (latestCanSave) {
                latestOnSave(latestCandidate)
            }
        }
    }
    LaunchedEffect(canSave) {
        latestHeaderCallback(canSave, stableSaveAction)
    }
    LaunchedEffect(isDirty) {
        latestDirtyCallback(isDirty)
    }
    SideEffect {
        latestHeaderCallback(canSave, stableSaveAction)
    }
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .imePadding(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Scrollable 2-Card Body (sits cleanly beneath the unified glass top bar)
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .widthIn(max = 760.dp)
                .fillMaxWidth(),
            contentPadding = PaddingValues(
                start = 20.dp,
                end = 20.dp,
                top = topContentPadding,
                bottom = navBottom + 28.dp
            ),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Card 1: Basic Info (Name + 5 Domains)
            item(key = "editor_card_basic") {
                OmniCard(shape = cardShape, modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        OutlinedTextField(
                            value = nameDraft,
                            onValueChange = { nameDraft = it.take(32) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                            label = { Text(strings.v120.pipelineNameLabel) },
                            placeholder = { Text(strings.v120.pipelineNameHint) },
                            shape = fieldShape,
                            modifier = Modifier.fillMaxWidth()
                        )

                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = strings.v120.pipelineDomainLabel,
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                PipelineInputDomain.entries.forEach { dom ->
                                    OmniSelectableTile(
                                        title = strings.v120.domainLabel(dom),
                                        selected = dom == domain,
                                        onClick = {
                                            if (dom != domain) {
                                                domainName = dom.name
                                                updateSteps(dom, emptyList())
                                                editingStepIdx = -1
                                            }
                                        },
                                        compact = true,
                                        minHeight = 48.dp,
                                        titleFontSizeSp = 12f,
                                        horizontalPaddingOverride = 2.dp,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Card 2: Vertical Step List + Frameless Rounded Controls + "+ Add Step"
            item(key = "editor_card_steps") {
                OmniCard(shape = cardShape, modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${strings.v120.pipelineStepsLabel} · ${steps.size}/${ConversionPipeline.MAX_STEPS}",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (steps.isNotEmpty()) {
                                Text(
                                    text = "→ ${tailState.first.label}",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = accent
                                )
                            }
                        }

                        if (steps.isEmpty()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(fieldShape)
                                    .border(0.85.dp, omniColors.hairlineDivider, fieldShape)
                                    .padding(vertical = 22.dp, horizontal = 14.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = strings.v120.pipelineEmptyStepsHint,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        } else {
                            var runningFmt = domain.representativeFormat()
                            Column(modifier = Modifier.fillMaxWidth()) {
                                steps.forEachIndexed { idx, step ->
                                    val inFmt = runningFmt
                                    val outFmt = step.resolvedOutputFormat(inFmt)
                                    runningFmt = outFmt
                                    if (idx > 0) {
                                        HorizontalDivider(
                                            modifier = Modifier.padding(start = 36.dp),
                                            thickness = 0.67.dp,
                                            color = omniColors.hairlineDivider
                                        )
                                    }
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable(role = Role.Button) {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                editingStepIdx = idx
                                            }
                                            .padding(vertical = 10.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(24.dp)
                                                    .clip(CircleShape)
                                                    .background(MaterialTheme.colorScheme.primary),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Text(
                                                    text = "${idx + 1}",
                                                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                                    fontWeight = FontWeight.Bold,
                                                    color = MaterialTheme.colorScheme.onPrimary
                                                )
                                            }
                                            Column(
                                                modifier = Modifier.weight(1f),
                                                verticalArrangement = Arrangement.spacedBy(2.dp)
                                            ) {
                                                Text(
                                                    text = strings.v120.stepKindLabel(step.kind),
                                                    style = MaterialTheme.typography.titleSmall,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = "${formatStepSummary(step, inFmt, strings)} · ${strings.v120.pipelineTapStepToConfig}",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                        // Frameless, bold, rounded action icons on dedicated second row (zero squeeze on 360dp phones)
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.End
                                        ) {
                                            if (idx > 0) {
                                                Box(
                                                    modifier = Modifier
                                                        .omniMinTouchTarget()
                                                        .clip(CircleShape)
                                                        .clickable(role = Role.Button) {
                                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                            val mutable = steps.toMutableList()
                                                            val tmp = mutable[idx - 1]
                                                            mutable[idx - 1] = mutable[idx]
                                                            mutable[idx] = tmp
                                                            updateSteps(domain, mutable)
                                                        },
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Icon(
                                                        imageVector = OmniBrandIcons.ActionArrowUp,
                                                        contentDescription = strings.toolWsMoveUpDesc,
                                                        tint = MaterialTheme.colorScheme.onSurface,
                                                        modifier = Modifier.size(19.dp)
                                                    )
                                                }
                                            }
                                            if (idx < steps.lastIndex) {
                                                Box(
                                                    modifier = Modifier
                                                        .omniMinTouchTarget()
                                                        .clip(CircleShape)
                                                        .clickable(role = Role.Button) {
                                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                            val mutable = steps.toMutableList()
                                                            val tmp = mutable[idx + 1]
                                                            mutable[idx + 1] = mutable[idx]
                                                            mutable[idx] = tmp
                                                            updateSteps(domain, mutable)
                                                        },
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Icon(
                                                        imageVector = OmniBrandIcons.ActionArrowDown,
                                                        contentDescription = strings.toolWsMoveDownDesc,
                                                        tint = MaterialTheme.colorScheme.onSurface,
                                                        modifier = Modifier.size(19.dp)
                                                    )
                                                }
                                            }
                                            Box(
                                                modifier = Modifier
                                                    .omniMinTouchTarget()
                                                    .clip(CircleShape)
                                                    .clickable(role = Role.Button) {
                                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                        updateSteps(domain, steps.toMutableList().apply { removeAt(idx) })
                                                        if (editingStepIdx == idx) editingStepIdx = -1
                                                    },
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    imageVector = OmniBrandIcons.ActionClose,
                                                    contentDescription = strings.v120.pipelineRemoveStepDesc,
                                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // Pure calm inline feedback (NO auto-swap button per user preference)
                        val warningText = validation.warningCode?.let(strings::formatPipelineValidationWarning)
                            ?: validation.warningReason
                        if (warningText != null) {
                            Text(
                                text = warningText,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(fieldShape)
                                    .background(omniColors.secondaryCardBackground)
                                    .padding(horizontal = 12.dp, vertical = 9.dp)
                            )
                        }
                        val errorText = validation.errorCode?.let(strings::formatPipelineValidationError)
                            ?: validation.errorReason
                        if (steps.isNotEmpty() && !validation.isValid && errorText != null) {
                            Text(
                                text = errorText,
                                style = MaterialTheme.typography.bodySmall,
                                color = omniColors.dangerInk,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(fieldShape)
                                    .background(omniColors.dangerContainer)
                                    .padding(horizontal = 12.dp, vertical = 9.dp)
                            )
                        }

                        // Single clean "+ Add Step" trigger
                        if (nextAllowed.isNotEmpty()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .omniMinTouchTarget()
                                    .clip(fieldShape)
                                    .border(0.9.dp, accent.copy(alpha = 0.45f), fieldShape)
                                    .clickable(role = Role.Button) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        showAddStepSheet = true
                                    }
                                    .padding(vertical = 12.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = OmniBrandIcons.ActionPlus,
                                    contentDescription = null,
                                    tint = accent,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = strings.v120.pipelineAddStepAction,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = accent
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddStepSheet && nextAllowed.isNotEmpty()) {
        AddPipelineStepSheet(
            allowedKinds = nextAllowed,
            currentInputFormat = tailState.first,
            onSelectKind = { kind ->
                updateSteps(
                    domain,
                    steps + PipelineStep(
                        kind = kind,
                        targetFormat = kind.defaultTargetFormat(tailState.first)
                    )
                )
                showAddStepSheet = false
            },
            onDismiss = { showAddStepSheet = false }
        )
    }

    val activeEditIdx = editingStepIdx
    if (activeEditIdx in steps.indices) {
        val inFmtForEdit = remember(domain, steps, activeEditIdx) {
            var f = domain.representativeFormat()
            for (i in 0 until activeEditIdx) f = steps[i].resolvedOutputFormat(f)
            f
        }
        StepConfigBottomSheet(
            stepIndex = activeEditIdx,
            step = steps[activeEditIdx],
            inputFormat = inFmtForEdit,
            onUpdateStep = { updated ->
                updateSteps(domain, steps.toMutableList().also { it[activeEditIdx] = updated })
            },
            onDismiss = { editingStepIdx = -1 }
        )
    }
}

/**
 * Zero-capsule grouped hairline-list bottom sheet for picking the next compatible pipeline step.
 * Matches AboutScreen & SettingsAndStorageSheet calm grouped-card visual language.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddPipelineStepSheet(
    allowedKinds: List<PipelineStepKind>,
    currentInputFormat: FileFormat,
    onSelectKind: (PipelineStepKind) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    val haptic = LocalHapticFeedback.current
    val accent = omniColors.accentInk
    val groupCardShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, ratio = 0.78f, minDp = 14f, maxDp = 22f))
    }
    val grouped = remember(allowedKinds) {
        val visibleKinds = if (AppDistribution.hasOfflineOcr) {
            allowedKinds
        } else {
            allowedKinds.filterNot { it == PipelineStepKind.OFFLINE_OCR }
        }
        PipelineStepGroup.entries.mapNotNull { grp ->
            val items = visibleKinds.filter { it.group == grp }
            if (items.isEmpty()) null else grp to items
        }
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
                .padding(bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            OmniSheetDragHandle()

            Text(
                text = strings.v120.pipelineAddStepSheetTitle,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )

            grouped.forEach { (group, kinds) ->
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Text(
                        text = strings.v120.stepGroupLabel(group),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 4.dp)
                    )
                    OmniCard(
                        shape = groupCardShape,
                        containerColor = omniColors.secondaryCardBackground,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(groupCardShape)
                        ) {
                            kinds.forEachIndexed { idx, kind ->
                                if (idx > 0) {
                                    HorizontalDivider(
                                        modifier = Modifier.padding(start = 50.dp, end = 14.dp),
                                        thickness = 0.67.dp,
                                        color = omniColors.hairlineDivider
                                    )
                                }
                                val outLabel = if (kind == PipelineStepKind.SCRUB_METADATA) {
                                    currentInputFormat.label
                                } else {
                                    kind.defaultTargetFormat(currentInputFormat).label
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .omniMinTouchTarget()
                                        .clickable(role = Role.Button) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            onSelectKind(kind)
                                        }
                                        .padding(horizontal = 14.dp, vertical = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Icon(
                                        imageVector = OmniBrandIcons.forPipelineStep(kind),
                                        contentDescription = null,
                                        tint = accent,
                                        modifier = Modifier.size(21.dp)
                                    )
                                    Text(
                                        text = strings.v120.stepKindLabel(kind),
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        text = outLabel,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Icon(
                                        imageVector = OmniBrandIcons.ActionPlus,
                                        contentDescription = null,
                                        tint = accent,
                                        modifier = Modifier.size(18.dp)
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

/**
 * Focused on-demand single-step parameter configuration bottom sheet.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StepConfigBottomSheet(
    stepIndex: Int,
    step: PipelineStep,
    inputFormat: FileFormat,
    onUpdateStep: (PipelineStep) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    val focusManager = LocalFocusManager.current
    val fieldShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, ratio = 0.62f, minDp = 10f, maxDp = 18f))
    }
    val allowedFormats = remember(step.kind, inputFormat) { step.kind.allowedTargetFormats(inputFormat) }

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
                .padding(bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            OmniSheetDragHandle()

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${stepIndex + 1}. ${strings.v120.stepKindLabel(step.kind)}",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = strings.v120.pipelineDoneAction,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = omniColors.accentInk,
                    modifier = Modifier
                        .omniMinTouchTarget()
                        .clip(squircleShape(10f))
                        .clickable(role = Role.Button, onClick = onDismiss)
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                )
            }

            // Target format picker whenever step supports >1 output format
            if (allowedFormats.size > 1 && step.kind != PipelineStepKind.SCRUB_METADATA) {
                val selectedFmt = step.resolvedOutputFormat(inputFormat)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = strings.configTargetFormat,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        allowedFormats.forEach { fmt ->
                            OmniSelectableTile(
                                title = fmt.label,
                                selected = fmt == selectedFmt,
                                onClick = { onUpdateStep(step.copy(targetFormat = fmt)) },
                                compact = true,
                                minHeight = 48.dp,
                                titleFontSizeSp = 12f,
                                horizontalPaddingOverride = 4.dp,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            var hasExtraControls = allowedFormats.size > 1 && step.kind != PipelineStepKind.SCRUB_METADATA

            when (step.kind) {
                PipelineStepKind.IMAGE_COMPRESS_KB -> {
                    hasExtraControls = true
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(100 to "100 KB", 200 to "200 KB", 500 to "500 KB", 1024 to "1 MB").forEach { (kb, lbl) ->
                            OmniSelectableTile(
                                title = lbl,
                                selected = step.targetSizeKb == kb,
                                onClick = { onUpdateStep(step.copy(targetSizeKb = kb)) },
                                compact = true,
                                minHeight = 48.dp,
                                titleFontSizeSp = 11.5f,
                                horizontalPaddingOverride = 4.dp,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }

                PipelineStepKind.IMAGE_TRANSFORM -> {
                    hasExtraControls = true
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(50 to "50%", 75 to "75%", 100 to "100%", 150 to "150%").forEach { (pct, lbl) ->
                            OmniSelectableTile(
                                title = lbl,
                                selected = step.imageScalePercent == pct,
                                onClick = { onUpdateStep(step.copy(imageScalePercent = pct)) },
                                compact = true,
                                minHeight = 48.dp,
                                titleFontSizeSp = 12f,
                                horizontalPaddingOverride = 4.dp,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(0 to "0°", 90 to "90°", 180 to "180°", 270 to "270°").forEach { (deg, lbl) ->
                            OmniSelectableTile(
                                title = lbl,
                                selected = step.imageRotationDegrees == deg,
                                onClick = { onUpdateStep(step.copy(imageRotationDegrees = deg)) },
                                compact = true,
                                minHeight = 48.dp,
                                titleFontSizeSp = 12f,
                                horizontalPaddingOverride = 4.dp,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = strings.imgOptGrayscale,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        LiquidGlassSwitch(
                            checked = step.imageGrayscale,
                            onCheckedChange = { onUpdateStep(step.copy(imageGrayscale = it)) }
                        )
                    }
                }

                PipelineStepKind.IMAGE_WATERMARK, PipelineStepKind.PDF_WATERMARK -> {
                    hasExtraControls = true
                    OutlinedTextField(
                        value = step.watermarkText,
                        onValueChange = { onUpdateStep(step.copy(watermarkText = it.take(48))) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                        label = { Text(strings.track1.pdfWatermarkTextLabel) },
                        placeholder = { Text(strings.track1.pdfWatermarkDefaultText) },
                        shape = fieldShape,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                PipelineStepKind.IMAGE_STITCH -> {
                    hasExtraControls = true
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OmniSelectableTile(
                            title = strings.stitchVerticalLabel,
                            selected = step.stitchOrientation == StitchOrientation.VERTICAL,
                            onClick = { onUpdateStep(step.copy(stitchOrientation = StitchOrientation.VERTICAL)) },
                            compact = true,
                            minHeight = 48.dp,
                            modifier = Modifier.weight(1f)
                        )
                        OmniSelectableTile(
                            title = strings.stitchHorizontalLabel,
                            selected = step.stitchOrientation == StitchOrientation.HORIZONTAL,
                            onClick = { onUpdateStep(step.copy(stitchOrientation = StitchOrientation.HORIZONTAL)) },
                            compact = true,
                            minHeight = 48.dp,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                PipelineStepKind.IMAGE_GRID_SPLIT -> {
                    hasExtraControls = true
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            ImageGridMode.GRID_3X3 to "3×3",
                            ImageGridMode.GRID_3X2 to "3×2",
                            ImageGridMode.GRID_3X1 to "3×1"
                        ).forEach { (mode, lbl) ->
                            OmniSelectableTile(
                                title = lbl,
                                selected = step.imageGridMode == mode,
                                onClick = { onUpdateStep(step.copy(imageGridMode = mode)) },
                                compact = true,
                                minHeight = 48.dp,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }

                PipelineStepKind.IMAGE_TO_PDF -> {
                    hasExtraControls = true
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = strings.v110.longImagePdfSplitTitle,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f).padding(end = 12.dp)
                        )
                        LiquidGlassSwitch(
                            checked = step.splitLongImageToA4,
                            onCheckedChange = { onUpdateStep(step.copy(splitLongImageToA4 = it)) }
                        )
                    }
                }

                PipelineStepKind.A4_LAYOUT -> {
                    hasExtraControls = true
                    val modes = listOf(
                        A4LayoutMode.ID_CARD_1TO1 to strings.routeB.a4ModeIdCard,
                        A4LayoutMode.INVOICE_2UP to strings.routeB.a4ModeInvoice2,
                        A4LayoutMode.INVOICE_4UP to strings.routeB.a4ModeInvoice4,
                        A4LayoutMode.PHOTO_GRID_2X2 to strings.routeB.a4ModeGrid2x2
                    )
                    modes.chunked(2).forEach { pair ->
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            pair.forEach { (mode, lbl) ->
                                OmniSelectableTile(
                                    title = lbl,
                                    selected = step.a4LayoutMode == mode,
                                    onClick = { onUpdateStep(step.copy(a4LayoutMode = mode)) },
                                    compact = true,
                                    minHeight = 48.dp,
                                    titleFontSizeSp = 12f,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }

                PipelineStepKind.DOC_SCAN_ENHANCE -> {
                    hasExtraControls = true
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            ScanEnhanceMode.BW_DOCUMENT to strings.routeB.scanModeBw,
                            ScanEnhanceMode.COLOR_ENHANCED to strings.routeB.scanModeColor,
                            ScanEnhanceMode.GRAYSCALE_CLEAN to strings.routeB.scanModeGray
                        ).forEach { (mode, lbl) ->
                            OmniSelectableTile(
                                title = lbl,
                                selected = step.scanEnhanceMode == mode,
                                onClick = { onUpdateStep(step.copy(scanEnhanceMode = mode)) },
                                compact = true,
                                minHeight = 48.dp,
                                titleFontSizeSp = 12f,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }

                PipelineStepKind.OFFLINE_OCR -> {
                    hasExtraControls = true
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OcrScript.entries.forEach { script ->
                            OmniSelectableTile(
                                title = strings.ocrScriptLabel(script),
                                selected = step.ocrScript == script,
                                onClick = { onUpdateStep(step.copy(ocrScript = script)) },
                                compact = true,
                                minHeight = 48.dp,
                                titleFontSizeSp = 12f,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }

                PipelineStepKind.PDF_PAGE_NUMBER -> {
                    hasExtraControls = true
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            PdfPageNumberFormat.PAGE_OF_TOTAL to "1 / N",
                            PdfPageNumberFormat.PAGE_ONLY to "1",
                            PdfPageNumberFormat.CJK_PAGE to strings.mediaExtras.pdfPageNumStyleCjk
                        ).forEach { (fmt, lbl) ->
                            OmniSelectableTile(
                                title = lbl,
                                selected = step.pdfPageNumberFormat == fmt,
                                onClick = { onUpdateStep(step.copy(pdfPageNumberFormat = fmt)) },
                                compact = true,
                                minHeight = 48.dp,
                                titleFontSizeSp = 12f,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = strings.mediaExtras.pdfPageNumSkipFirstTitle,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        LiquidGlassSwitch(
                            checked = step.pdfPageNumberSkipFirst,
                            onCheckedChange = { onUpdateStep(step.copy(pdfPageNumberSkipFirst = it)) }
                        )
                    }
                }

                PipelineStepKind.VIDEO_COMPRESS -> {
                    hasExtraControls = true
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            Triple(480, 0f, "480p"),
                            Triple(720, 0f, "720p"),
                            Triple(1080, 0f, "1080p"),
                            Triple(720, 10f, "10 MB")
                        ).forEach { (h, mb, lbl) ->
                            val selected = if (mb > 0f) step.videoTargetSizeMb == mb else (step.videoTargetSizeMb <= 0.1f && step.videoTargetHeight == h)
                            OmniSelectableTile(
                                title = lbl,
                                selected = selected,
                                onClick = { onUpdateStep(step.copy(videoTargetHeight = h, videoTargetSizeMb = mb)) },
                                compact = true,
                                minHeight = 48.dp,
                                titleFontSizeSp = 12f,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }

                PipelineStepKind.VIDEO_TRANSFORM -> {
                    hasExtraControls = true
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            VideoRotationOption.NONE to "0°",
                            VideoRotationOption.ROTATE_90_CW to "90°",
                            VideoRotationOption.ROTATE_180 to "180°",
                            VideoRotationOption.ROTATE_90_CCW to "270°"
                        ).forEach { (rot, lbl) ->
                            OmniSelectableTile(
                                title = lbl,
                                selected = step.videoRotation == rot,
                                onClick = { onUpdateStep(step.copy(videoRotation = rot)) },
                                compact = true,
                                minHeight = 48.dp,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            VideoCropAspect.NONE to strings.v110.videoCropOriginal,
                            VideoCropAspect.RATIO_16_9 to "16:9",
                            VideoCropAspect.RATIO_9_16 to "9:16",
                            VideoCropAspect.SQUARE to "1:1"
                        ).forEach { (asp, lbl) ->
                            OmniSelectableTile(
                                title = lbl,
                                selected = step.videoCropAspect == asp,
                                onClick = { onUpdateStep(step.copy(videoCropAspect = asp)) },
                                compact = true,
                                minHeight = 48.dp,
                                titleFontSizeSp = 11.5f,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }

                PipelineStepKind.AUDIO_ENHANCE -> {
                    hasExtraControls = true
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = strings.v110.audioDenoiseTitle,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        LiquidGlassSwitch(
                            checked = step.audioDenoise,
                            onCheckedChange = { onUpdateStep(step.copy(audioDenoise = it)) }
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = strings.mediaExtras.audioLoudnormTitle,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        LiquidGlassSwitch(
                            checked = step.audioNormalizeLoudness,
                            onCheckedChange = { onUpdateStep(step.copy(audioNormalizeLoudness = it)) }
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = strings.mediaExtras.audioFadeInLabel,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        LiquidGlassSwitch(
                            checked = step.audioFadeEnabled,
                            onCheckedChange = { onUpdateStep(step.copy(audioFadeEnabled = it)) }
                        )
                    }
                }

                else -> Unit
            }

            if (!hasExtraControls) {
                Text(
                    text = strings.v120.pipelineStepNoParamsNote,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

private fun formatStepSummary(
    step: PipelineStep,
    inputFormat: FileFormat,
    strings: OmniStrings
): String {
    val outLabel = step.resolvedOutputFormat(inputFormat).label
    return when (step.kind) {
        PipelineStepKind.IMAGE_COMPRESS_KB -> "${step.targetSizeKb} KB · $outLabel"
        PipelineStepKind.IMAGE_TRANSFORM -> buildList {
            if (step.imageScalePercent != 100) add("${step.imageScalePercent}%")
            if (step.imageRotationDegrees != 0) add("${step.imageRotationDegrees}°")
            if (step.imageGrayscale) add(strings.imgOptGrayscale)
            add(outLabel)
        }.joinToString(" · ")
        PipelineStepKind.IMAGE_WATERMARK, PipelineStepKind.PDF_WATERMARK ->
            step.watermarkText.ifBlank { strings.track1.pdfWatermarkDefaultText }
        PipelineStepKind.IMAGE_GRID_SPLIT -> "${step.imageGridMode.cols}×${step.imageGridMode.rows} · $outLabel"
        PipelineStepKind.IMAGE_TO_PDF -> if (step.splitLongImageToA4) strings.v110.longImagePdfSplitTitle else outLabel
        PipelineStepKind.DOC_SCAN_ENHANCE -> {
            val modeLbl = when (step.scanEnhanceMode) {
                ScanEnhanceMode.BW_DOCUMENT -> strings.routeB.scanModeBw
                ScanEnhanceMode.COLOR_ENHANCED -> strings.routeB.scanModeColor
                ScanEnhanceMode.GRAYSCALE_CLEAN -> strings.routeB.scanModeGray
            }
            "$modeLbl · $outLabel"
        }
        PipelineStepKind.OFFLINE_OCR -> "${strings.ocrScriptLabel(step.ocrScript)} · $outLabel"
        PipelineStepKind.VIDEO_COMPRESS ->
            if (step.videoTargetSizeMb > 0.1f) "${step.videoTargetSizeMb.toInt()} MB · $outLabel" else "${step.videoTargetHeight}p · $outLabel"
        PipelineStepKind.AUDIO_ENHANCE -> outLabel
        PipelineStepKind.SCRUB_METADATA -> inputFormat.label
        else -> outLabel
    }
}
