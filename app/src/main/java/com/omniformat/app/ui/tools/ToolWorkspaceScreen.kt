package com.omniformat.app.ui.tools

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.omniformat.app.data.history.SavedSignatureItem
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.MediaCategory
import com.omniformat.app.domain.model.ToolWorkspaceId
import com.omniformat.app.domain.model.spec
import com.omniformat.app.ui.components.ArchiveEntryBrowserPanel
import com.omniformat.app.ui.components.ArchivePasswordInputField
import com.omniformat.app.ui.components.CompactSpecFormatGrid
import com.omniformat.app.ui.components.DomainIconBadge
import com.omniformat.app.ui.components.FormatTargetSelectorGrid
import com.omniformat.app.ui.components.OmniBrandIcons
import com.omniformat.app.ui.components.OmniCard
import com.omniformat.app.ui.components.OmniPrimaryButton
import com.omniformat.app.ui.components.OmniUiIcons
import com.omniformat.app.ui.components.OutputFileNameSection
import com.omniformat.app.ui.components.TargetFormatHeaderRow
import com.omniformat.app.ui.components.liquidPressScale
import com.omniformat.app.ui.components.omniMinTouchTarget
import com.omniformat.app.ui.components.resolveAdaptiveTileCornerDp
import com.omniformat.app.ui.components.resolveSpecGridColumns
import com.omniformat.app.ui.components.splitSupportedInputSpecs
import com.omniformat.app.ui.components.squircleShape
import com.omniformat.app.ui.home.WorkspaceAction
import com.omniformat.app.ui.home.WorkspacePlatformActions
import com.omniformat.app.ui.home.WorkspaceUiState
import com.omniformat.app.ui.theme.LocalOmniColors
import com.omniformat.app.ui.theme.LocalOmniStrings

fun ToolWorkspaceId.icon(): ImageVector = ToolUiRegistry.iconFor(this)

fun ToolWorkspaceId.domainCategory(): MediaCategory = ToolUiRegistry.domainCategoryFor(this)

/**
 * Dedicated Level-2 tool workspace allowing file inspection, append/remove,
 * multi-image page reordering, and parameter selection before enqueuing conversion.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ToolWorkspaceContent(
    state: WorkspaceUiState,
    savedSignatures: List<SavedSignatureItem>,
    onAction: (WorkspaceAction) -> Unit,
    platformActions: WorkspacePlatformActions,
    topContentPadding: Dp = 8.dp,
    modifier: Modifier = Modifier
) {
    val toolId = state.activeToolWorkspace ?: return
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    val haptic = LocalHapticFeedback.current
    val isLargeFont = LocalDensity.current.fontScale >= 1.3f
    val spec = remember(toolId) { toolId.spec() }
    val descriptor = remember(toolId) { ToolUiRegistry.descriptorFor(toolId) }
    val supportsFolderImport = spec.supportsFolderImport
    val stagedFiles = state.toolStagedFiles
    val cardShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(omniColors.cardCornerRadiusDp)
    }
    val inputFieldShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(
            resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, ratio = 0.62f, minDp = 8f, maxDp = 18f)
        )
    }
    val primary = MaterialTheme.colorScheme.primary
    val accentColor = omniColors.accentInk
    val accentContainer = omniColors.accentContainer
    val headerActionShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(
            resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, ratio = 0.50f, minDp = 8f, maxDp = 14f)
        )
    }
    var showSaveRecipeDialog by rememberSaveable(toolId) { mutableStateOf(false) }
    var recipeNameDraft by rememberSaveable(toolId) { mutableStateOf("") }
    var pdfChunkInputError by remember(toolId) { mutableStateOf(false) }
    var videoSizeInputError by remember(toolId) { mutableStateOf(false) }
    val hasInvalidNumericInput = (spec.isPdfSplitWorkspace && state.toolPdfSplitByChunks && pdfChunkInputError) ||
        (toolId == ToolWorkspaceId.WORKFLOW_VIDEO_COMPRESS && state.toolVideoTargetSizeMb > 0f && videoSizeInputError)

    Column(modifier = modifier.fillMaxSize().imePadding()) {
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(
                start = 20.dp,
                end = 20.dp,
                top = topContentPadding,
                bottom = 18.dp
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 1. Unified Overview + Supported Formats + File Picker Card
            item(key = "ws_hero_picker") {
                OmniCard(shape = cardShape, modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            DomainIconBadge(
                                icon = ToolUiRegistry.iconFor(toolId),
                                category = ToolUiRegistry.domainCategoryFor(toolId),
                                contentDescription = ToolUiRegistry.title(toolId, strings),
                                iconSize = 26.dp
                            )
                            Text(
                                text = ToolUiRegistry.description(toolId, strings),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f)
                            )
                        }

                        Spacer(modifier = Modifier.height(12.dp))
                        HorizontalDivider(thickness = 0.5.dp, color = omniColors.hairlineDivider)
                        Spacer(modifier = Modifier.height(10.dp))

                        val (inputSpecCells, inputSpecNotes) = remember(spec.supportedInputs) {
                            splitSupportedInputSpecs(spec.supportedInputs)
                        }
                        val specCols = remember(inputSpecCells) { resolveSpecGridColumns(inputSpecCells) }
                        val canFoldSpecs = inputSpecCells.size > specCols
                        var specsExpanded by rememberSaveable(toolId) { mutableStateOf(false) }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = strings.uiCraft.supportedInputCountHeader(inputSpecCells.size),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = if (isLargeFont) 2 else 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            if (canFoldSpecs) {
                                Box(
                                    modifier = Modifier
                                        .omniMinTouchTarget()
                                        .clip(squircleShape(6f))
                                        .clickable(role = Role.Button) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            specsExpanded = !specsExpanded
                                        }
                                        .padding(horizontal = 4.dp, vertical = 2.dp),
                                    contentAlignment = Alignment.CenterEnd
                                ) {
                                    Text(
                                        text = if (specsExpanded) strings.uiCraft.collapseFormats else strings.uiCraft.expandFormats,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Medium,
                                        color = accentColor,
                                        maxLines = if (isLargeFont) 2 else 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        CompactSpecFormatGrid(
                            cells = inputSpecCells,
                            highlighted = false,
                            collapsible = canFoldSpecs,
                            expanded = specsExpanded,
                            onToggleExpanded = { specsExpanded = !specsExpanded }
                        )
                        if (inputSpecNotes.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = inputSpecNotes.joinToString("  ·  "),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        if (stagedFiles.isEmpty()) {
                            Spacer(modifier = Modifier.height(16.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                OmniPrimaryButton(
                                    onClick = { platformActions.onPickToolFiles(spec.mimeTypes) },
                                    height = if (isLargeFont) 58.dp else 48.dp,
                                    contentPadding = PaddingValues(horizontal = 12.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        imageVector = OmniBrandIcons.ActionPlus,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(5.dp))
                                    Text(
                                        text = strings.toolWsPickFiles,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = if (isLargeFont) 2 else 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (supportsFolderImport) {
                                    val folderInteraction = remember { MutableInteractionSource() }
                                    val folderBtnShape = remember(omniColors.cardCornerRadiusDp) {
                                        squircleShape((omniColors.cardCornerRadiusDp - 6f).coerceIn(10f, 16f))
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            platformActions.onPickToolFolder()
                                        },
                                        interactionSource = folderInteraction,
                                        shape = folderBtnShape,
                                        border = BorderStroke(
                                            width = 0.9.dp,
                                            color = if (omniColors.accentOutline != Color.Transparent) {
                                                omniColors.accentOutline
                                            } else {
                                                accentColor.copy(alpha = 0.42f)
                                            }
                                        ),
                                        contentPadding = PaddingValues(horizontal = 10.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 48.dp)
                                            .liquidPressScale(folderInteraction, pressedScaleX = 0.96f, pressedScaleY = 0.94f)
                                    ) {
                                        Icon(
                                            imageVector = OmniUiIcons.FolderOpen,
                                            contentDescription = null,
                                            tint = accentColor,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.width(5.dp))
                                        Text(
                                            text = strings.toolWsPickFolder,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = accentColor,
                                            maxLines = if (isLargeFont) 2 else 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 2. Importing indicator
            if (state.isToolImporting) {
                item(key = "ws_importing") {
                    OmniCard(shape = cardShape, modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.4.dp,
                                color = primary
                            )
                            Text(
                                text = strings.importingHint,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }
            }

            // 3. Staged Files Header & List
            if (stagedFiles.isNotEmpty()) {
                item(key = "ws_files_header", contentType = "ws_files_header") {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = strings.toolWsSelectedFiles(stagedFiles.size),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onBackground,
                            maxLines = if (isLargeFont) 2 else 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            val headerBorderColor = if (omniColors.accentOutline != Color.Transparent) {
                                omniColors.accentOutline
                            } else {
                                accentColor.copy(alpha = 0.30f)
                            }
                            if (supportsFolderImport) {
                                Box(
                                    modifier = Modifier
                                        .omniMinTouchTarget()
                                        .clickable(role = Role.Button) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            platformActions.onPickToolFolder()
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .clip(headerActionShape)
                                            .background(accentContainer)
                                            .border(0.65.dp, headerBorderColor, headerActionShape)
                                            .padding(horizontal = 10.dp, vertical = 6.dp)
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Icon(
                                                imageVector = OmniUiIcons.FolderOpen,
                                                contentDescription = null,
                                                tint = accentColor,
                                                modifier = Modifier.size(14.dp)
                                            )
                                            Text(
                                                text = strings.toolWsPickFolder,
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = accentColor,
                                                maxLines = if (isLargeFont) 2 else 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                            Box(
                                modifier = Modifier
                                    .omniMinTouchTarget()
                                    .clickable(role = Role.Button) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        platformActions.onPickToolFiles(spec.mimeTypes)
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Box(
                                    modifier = Modifier
                                        .clip(headerActionShape)
                                        .background(accentContainer)
                                        .border(0.65.dp, headerBorderColor, headerActionShape)
                                        .padding(horizontal = 10.dp, vertical = 6.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(
                                            imageVector = OmniBrandIcons.ActionPlus,
                                            contentDescription = null,
                                            tint = accentColor,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Text(
                                            text = strings.toolWsPickMore,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = accentColor,
                                            maxLines = if (isLargeFont) 2 else 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                            Box(
                                modifier = Modifier
                                    .omniMinTouchTarget()
                                    .clickable(role = Role.Button) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onAction(WorkspaceAction.ClearStagedFiles)
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Box(
                                    modifier = Modifier
                                        .clip(headerActionShape)
                                        .background(omniColors.dangerContainer.copy(alpha = 0.72f))
                                        .border(0.6.dp, omniColors.dangerInk.copy(alpha = 0.22f), headerActionShape)
                                        .padding(horizontal = 10.dp, vertical = 6.dp)
                                ) {
                                    Text(
                                        text = strings.toolWsClearFiles,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = omniColors.dangerInk,
                                        maxLines = if (isLargeFont) 2 else 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                    if (spec.supportsImageReordering && stagedFiles.size > 1) {
                        Text(
                            text = if (spec.isOcrWorkspace) strings.ocr.toolWsOcrReorderHint else strings.toolWsReorderHint,
                            style = MaterialTheme.typography.bodySmall,
                            color = primary,
                            modifier = Modifier.padding(start = 4.dp, top = 4.dp)
                        )
                    }
                }

                itemsIndexed(
                    items = stagedFiles,
                    key = { _, item -> item.id },
                    contentType = { _, _ -> if (spec.showImageThumbnails) "staged_image" else "staged_file" }
                ) { index, item ->
                    StagedWorkspaceFileCard(
                        item = item,
                        index = index,
                        totalCount = stagedFiles.size,
                        showImageThumbnail = spec.showImageThumbnails,
                        supportsReordering = spec.supportsImageReordering,
                        onMoveUp = { onAction(WorkspaceAction.MoveStagedFile(index, index - 1)) },
                        onMoveDown = { onAction(WorkspaceAction.MoveStagedFile(index, index + 1)) },
                        onInspectFile = { platformActions.onInspectStagedFile(it) },
                        onRemove = { onAction(WorkspaceAction.RemoveStagedFile(item.id)) },
                        modifier = Modifier.animateItem()
                    )
                }
            }

            // 4. Target Format & Dedicated Tool Options Card
            item(key = "ws_config_card") {
                OmniCard(shape = cardShape, modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                        if (spec.isArchiveExtractWorkspace) {
                            Text(
                                text = strings.taskExtractTargetLabel,
                                style = MaterialTheme.typography.labelLarge,
                                color = primary
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = strings.toolWsExtractArchiveNote,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            val showExtractPassword = stagedFiles.isEmpty() ||
                                stagedFiles.any { it.format == FileFormat.ZIP || it.format == FileFormat.SEVEN_Z }
                            if (showExtractPassword) {
                                Spacer(modifier = Modifier.height(14.dp))
                                ArchivePasswordInputField(
                                    password = state.toolArchivePassword,
                                    onPasswordChange = { onAction(WorkspaceAction.UpdateArchivePassword(it)) },
                                    shape = inputFieldShape
                                )
                            }
                            if (stagedFiles.size == 1 &&
                                (state.toolArchiveBrowserLoading ||
                                    state.toolArchiveEntries.isNotEmpty() ||
                                    state.toolArchiveBrowserError != null)
                            ) {
                                Spacer(modifier = Modifier.height(14.dp))
                                ArchiveEntryBrowserPanel(
                                    entries = state.toolArchiveEntries,
                                    selectedPaths = state.toolArchiveSelectedPaths,
                                    isLoading = state.toolArchiveBrowserLoading,
                                    errorMessage = state.toolArchiveBrowserError,
                                    previewResult = state.toolArchivePreview,
                                    isPreviewLoading = state.toolArchivePreviewLoading,
                                    onToggleEntry = { onAction(WorkspaceAction.ToggleArchiveEntry(it)) },
                                    onSelectAll = { onAction(WorkspaceAction.SelectAllArchiveEntries) },
                                    onClearAll = { onAction(WorkspaceAction.ClearAllArchiveEntries) },
                                    onRefresh = { onAction(WorkspaceAction.RefreshArchiveEntries) },
                                    onPreviewEntry = { onAction(WorkspaceAction.PreviewArchiveEntry(it)) },
                                    onDismissPreview = { onAction(WorkspaceAction.DismissArchivePreview) }
                                )
                            }
                            Spacer(modifier = Modifier.height(14.dp))
                            HorizontalDivider(thickness = 0.5.dp, color = omniColors.hairlineDivider)
                            Spacer(modifier = Modifier.height(14.dp))
                            OutputFileNameSection(
                                customOutputName = state.toolCustomOutputName,
                                onCustomOutputNameChange = { onAction(WorkspaceAction.UpdateCustomOutputName(it)) },
                                isSingleOutputNameFlow = true,
                                shape = inputFieldShape
                            )
                        } else {
                            val hideScrubTargetGrid = spec.isMetadataScrubWorkspace &&
                                stagedFiles.isNotEmpty() &&
                                stagedFiles.any { it.format.category != MediaCategory.IMAGE }
                            val effectiveAvailableTargets = if (spec.isQrBarcodeWorkspace) {
                                if (state.toolBarcodeDecodeMode) {
                                    listOf(FileFormat.TXT)
                                } else {
                                    state.toolAvailableTargets.filter { it != FileFormat.TXT }
                                }
                            } else {
                                state.toolAvailableTargets
                            }
                            val singleFixedTarget = if (!hideScrubTargetGrid && effectiveAvailableTargets.size == 1) {
                                effectiveAvailableTargets.first()
                            } else {
                                null
                            }
                            val saveRecipeInteraction = remember { MutableInteractionSource() }
                            val saveRecipeShape = remember(omniColors.cardCornerRadiusDp) {
                                squircleShape(
                                    resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, ratio = 0.48f, minDp = 8f, maxDp = 14f)
                                )
                            }
                            val saveRecipeBg = omniColors.accentContainer
                            TargetFormatHeaderRow(
                                lockedTarget = singleFixedTarget,
                                trailingContent = {
                                    Box(
                                        modifier = Modifier
                                            .omniMinTouchTarget()
                                            .clickable(
                                                interactionSource = saveRecipeInteraction,
                                                indication = null,
                                                role = Role.Button
                                            ) {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                recipeNameDraft = ToolUiRegistry.title(toolId, strings).take(28)
                                                showSaveRecipeDialog = true
                                            },
                                        contentAlignment = Alignment.CenterEnd
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .liquidPressScale(saveRecipeInteraction, 0.94f, 0.94f)
                                                .clip(saveRecipeShape)
                                                .background(saveRecipeBg)
                                                .padding(horizontal = 10.dp, vertical = 5.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Icon(
                                                imageVector = OmniUiIcons.BookmarkAdd,
                                                contentDescription = null,
                                                tint = accentColor,
                                                modifier = Modifier.size(14.dp)
                                            )
                                            Text(
                                                text = strings.track2.recipesSaveAction,
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = accentColor,
                                                maxLines = if (isLargeFont) 2 else 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            )
                            if (!hideScrubTargetGrid && singleFixedTarget == null) {
                                Spacer(modifier = Modifier.height(10.dp))
                                FormatTargetSelectorGrid(
                                    availableTargets = effectiveAvailableTargets,
                                    selectedTarget = state.toolSelectedTarget,
                                    onSelectTarget = { onAction(WorkspaceAction.SelectTarget(it)) }
                                )
                                Spacer(modifier = Modifier.height(14.dp))
                                HorizontalDivider(thickness = 0.5.dp, color = omniColors.hairlineDivider)
                            }
                            ToolOptionsPanelHost(
                                toolId = toolId,
                                spec = spec,
                                descriptor = descriptor,
                                state = state,
                                savedSignatures = savedSignatures,
                                hideScrubTargetGrid = hideScrubTargetGrid,
                                inputFieldShape = inputFieldShape,
                                onAction = onAction,
                                platformActions = platformActions,
                                onPdfChunkErrorChange = { pdfChunkInputError = it },
                                onVideoSizeErrorChange = { videoSizeInputError = it }
                            )
                        }
                    }
                }
            }
        }

        // Bottom Sticky Action Bar
        WorkspaceStickyActionBar(
            toolId = toolId,
            spec = spec,
            state = state,
            hasInvalidNumericInput = hasInvalidNumericInput,
            onStartConversion = platformActions.onStartToolConversion
        )
    }

    if (showSaveRecipeDialog) {
        SaveRecipeDialog(
            nameDraft = recipeNameDraft,
            inputFieldShape = inputFieldShape,
            onNameDraftChange = { recipeNameDraft = it },
            onConfirm = { trimmed ->
                onAction(WorkspaceAction.SaveAsRecipe(trimmed))
                showSaveRecipeDialog = false
            },
            onDismiss = { showSaveRecipeDialog = false }
        )
    }
}
