package com.omniformat.app.ui.tools

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.omniformat.app.data.engine.BarcodeCodecEngine
import com.omniformat.app.data.history.SavedSignatureItem
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.MediaCategory
import com.omniformat.app.domain.model.StitchOrientation
import com.omniformat.app.domain.model.ToolWorkspaceId
import com.omniformat.app.domain.model.ToolWorkspaceSpec
import com.omniformat.app.domain.model.VideoCropAspect
import com.omniformat.app.domain.model.VideoRotationOption
import com.omniformat.app.ui.components.A4LayoutOptionsPanel
import com.omniformat.app.ui.components.AnimatedExportOptionsPanel
import com.omniformat.app.ui.components.ArchivePasswordInputField
import com.omniformat.app.ui.components.ImageEditOptionsPanel
import com.omniformat.app.ui.components.ImageGridOptionsPanel
import com.omniformat.app.ui.components.LiquidGlassCapsuleSelector
import com.omniformat.app.ui.components.LongImagePdfSplitSwitchRow
import com.omniformat.app.ui.components.MediaSpeedVolumePanel
import com.omniformat.app.ui.components.MediaSplitSegmentsSection
import com.omniformat.app.ui.components.MediaTrimOptionsPanel
import com.omniformat.app.ui.components.QrBarcodeWorkspacePanel
import com.omniformat.app.ui.components.VideoFramesOptionsPanel
import com.omniformat.app.ui.components.MetadataScrubScopeCard
import com.omniformat.app.ui.components.OcrScriptSelectorRow
import com.omniformat.app.ui.components.OmniPrimaryButton
import com.omniformat.app.ui.components.OmniSelectableTile
import com.omniformat.app.ui.components.OmniUiIcons
import com.omniformat.app.ui.components.OutputFileNameSection
import com.omniformat.app.ui.components.PDF_OCR_ELIGIBLE_TARGETS
import com.omniformat.app.ui.components.PdfPageNumberOptionsPanel
import com.omniformat.app.ui.components.PdfPageOrganizerPanel
import com.omniformat.app.ui.components.PdfProtectOptionsPanel
import com.omniformat.app.ui.components.PdfSignOptionsPanel
import com.omniformat.app.ui.components.PdfWatermarkOptionsPanel
import com.omniformat.app.ui.components.PrivacyRedactOptionsPanel
import com.omniformat.app.ui.components.QualityPresetSection
import com.omniformat.app.ui.components.QualityUiMode
import com.omniformat.app.ui.components.ScanEnhanceOptionsPanel
import com.omniformat.app.ui.components.ScannedPdfOcrSection
import com.omniformat.app.ui.components.VideoTransformOptionsPanel
import com.omniformat.app.ui.components.resolveAdaptiveTileCornerDp
import com.omniformat.app.ui.components.resolveQualityUiMode
import com.omniformat.app.ui.components.squircleShape
import com.omniformat.app.ui.home.WorkspaceAction
import com.omniformat.app.ui.home.WorkspacePlatformActions
import com.omniformat.app.ui.home.WorkspaceUiState
import com.omniformat.app.ui.theme.LocalOmniColors
import com.omniformat.app.ui.theme.LocalOmniStrings
import com.omniformat.app.ui.theme.OmniStrings
import kotlin.math.abs

/**
 * Declarative dispatcher rendering dedicated Level-2 option panels, contextual hints,
 * password/OCR/naming sections, and quality controls driven by [ToolUiRegistry.descriptorFor].
 */
@Composable
internal fun ToolOptionsPanelHost(
    toolId: ToolWorkspaceId,
    spec: ToolWorkspaceSpec,
    descriptor: ToolUiDescriptor,
    state: WorkspaceUiState,
    savedSignatures: List<SavedSignatureItem>,
    hideScrubTargetGrid: Boolean,
    inputFieldShape: Shape,
    onAction: (WorkspaceAction) -> Unit,
    platformActions: WorkspacePlatformActions,
    onPdfChunkErrorChange: (Boolean) -> Unit = {},
    onVideoSizeErrorChange: (Boolean) -> Unit = {}
) {
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    val focusManager = LocalFocusManager.current
    val primary = MaterialTheme.colorScheme.primary
    val accentInk = omniColors.accentInk
    val stagedFiles = state.toolStagedFiles
    val selectedTarget = state.toolSelectedTarget

    // Contextual notes above specialized option panels
    if (spec.isOcrWorkspace) {
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = if (selectedTarget == FileFormat.PDF) {
                strings.ocr.toolWsOcrSearchablePdfNote
            } else {
                strings.ocr.toolWsOcrEditableNote
            },
            style = MaterialTheme.typography.bodySmall,
            color = if (selectedTarget == FileFormat.PDF) accentInk else MaterialTheme.colorScheme.onSurfaceVariant
        )
    } else if (toolId == ToolWorkspaceId.WORKFLOW_PDF_IMAGES ||
        (toolId == ToolWorkspaceId.CATEGORY_DOCUMENT &&
            (selectedTarget == FileFormat.PNG || selectedTarget == FileFormat.JPG))
    ) {
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = strings.toolWsPdfMultiPageNote,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    } else if (stagedFiles.size > 1 &&
        selectedTarget == FileFormat.PDF &&
        stagedFiles.all { it.format.category == MediaCategory.IMAGE } &&
        !spec.supportsImageReordering
    ) {
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = strings.configMultiImagePdfHint,
            style = MaterialTheme.typography.bodySmall,
            color = primary
        )
    } else if (spec.isArchivePackWorkspace && stagedFiles.size > 1) {
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = strings.configMultiArchivePackHint,
            style = MaterialTheme.typography.bodySmall,
            color = primary
        )
    }

    val showFolderBatchHint = !spec.isArchivePackWorkspace &&
        spec.supportsFolderImport &&
        stagedFiles.any { !it.relativePath.isNullOrBlank() }
    if (showFolderBatchHint) {
        Spacer(modifier = Modifier.height(10.dp))
        val hintShape = remember(omniColors.cardCornerRadiusDp) {
            squircleShape(
                resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, ratio = 0.56f, minDp = 8f, maxDp = 16f)
            )
        }
        val hintAccent = omniColors.accentInk
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(hintShape)
                .background(omniColors.accentContainer.copy(alpha = if (omniColors.isDark) 0.56f else 0.72f))
                .border(0.65.dp, omniColors.hairlineDivider, hintShape)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = OmniUiIcons.FolderOpen,
                contentDescription = null,
                tint = hintAccent,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = strings.v131.folderBatchHint,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )
        }
    }

    val showImageSlider = descriptor.optionsSlot == ToolOptionsSlot.IMAGE_EDIT &&
        stagedFiles.none { it.format == FileFormat.LIVP } &&
        !(stagedFiles.size > 1 && selectedTarget == FileFormat.PDF) &&
        selectedTarget?.category != MediaCategory.ARCHIVE &&
        selectedTarget != FileFormat.GIF &&
        selectedTarget != FileFormat.APNG

    // Primary slot-driven dedicated options panel
    when (descriptor.optionsSlot) {
        ToolOptionsSlot.STITCH_IMAGE -> {
            Spacer(modifier = Modifier.height(18.dp))
            Text(
                text = strings.toolWsStitchDirectionLabel,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(10.dp))
            LiquidGlassCapsuleSelector(
                options = StitchOrientation.entries,
                selected = state.toolStitchOrientation,
                labelProvider = {
                    if (it == StitchOrientation.VERTICAL) strings.stitchVerticalLabel
                    else strings.stitchHorizontalLabel
                },
                onSelect = { onAction(WorkspaceAction.SelectStitchOrientation(it)) }
            )
        }

        ToolOptionsSlot.PDF_ORGANIZE -> {
            val pdfPaths = stagedFiles.mapNotNull { it.cachedPath }
            val firstPdfPath = pdfPaths.firstOrNull()
            if (firstPdfPath != null && state.toolPdfPagePlan.isNotEmpty()) {
                Spacer(modifier = Modifier.height(16.dp))
                PdfPageOrganizerPanel(
                    pdfPath = firstPdfPath,
                    totalOriginalPages = (state.toolPdfPageCount ?: state.toolPdfPagePlan.size)
                        .coerceAtLeast(state.toolPdfPagePlan.size),
                    pagePlan = state.toolPdfPagePlan,
                    onRotatePage = { onAction(WorkspaceAction.RotatePdfPage(it)) },
                    onMovePage = { from, to -> onAction(WorkspaceAction.MovePdfPage(from, to)) },
                    onDeletePage = { onAction(WorkspaceAction.DeletePdfPage(it)) },
                    onRestoreAll = { onAction(WorkspaceAction.RestoreAllPdfPages) },
                    pdfPaths = pdfPaths,
                    outlineBookmarks = state.toolPdfOutlineBookmarks,
                    onInsertBlankPage = { onAction(WorkspaceAction.InsertBlankPdfPage()) },
                    onAddBookmark = { bm ->
                        onAction(WorkspaceAction.AddPdfOutlineBookmark(bm.title, bm.pageIndex))
                    },
                    onRemoveBookmark = { onAction(WorkspaceAction.RemovePdfOutlineBookmark(it)) }
                )
            }
        }

        ToolOptionsSlot.PDF_PROTECT -> {
            Spacer(modifier = Modifier.height(16.dp))
            PdfProtectOptionsPanel(
                unlockMode = state.toolPdfUnlockMode,
                password = state.toolArchivePassword,
                onSelectUnlockMode = { onAction(WorkspaceAction.SelectPdfUnlockMode(it)) },
                onChangePassword = { onAction(WorkspaceAction.UpdateArchivePassword(it)) }
            )
        }

        ToolOptionsSlot.PDF_WATERMARK,
        ToolOptionsSlot.IMAGE_WATERMARK -> {
            Spacer(modifier = Modifier.height(16.dp))
            PdfWatermarkOptionsPanel(
                options = state.toolPdfWatermarkOptions,
                onUpdate = { onAction(WorkspaceAction.UpdatePdfWatermarkOptions(it)) },
                showColorPicker = descriptor.optionsSlot == ToolOptionsSlot.IMAGE_WATERMARK
            )
        }

        ToolOptionsSlot.PDF_PAGE_NUMBER -> {
            Spacer(modifier = Modifier.height(16.dp))
            PdfPageNumberOptionsPanel(
                format = state.toolPdfPageNumberFormat,
                position = state.toolPdfPageNumberPosition,
                fontSizePt = state.toolPdfPageNumberFontSize,
                marginPt = state.toolPdfPageNumberMarginPt,
                skipFirstPage = state.toolPdfPageNumberSkipFirst,
                onSelectFormat = { onAction(WorkspaceAction.SelectPdfPageNumberFormat(it)) },
                onSelectPosition = { onAction(WorkspaceAction.SelectPdfPageNumberPosition(it)) },
                onChangeFontSize = { onAction(WorkspaceAction.UpdatePdfPageNumberFontSize(it)) },
                onChangeMarginPt = { onAction(WorkspaceAction.UpdatePdfPageNumberMarginPt(it)) },
                onToggleSkipFirst = { onAction(WorkspaceAction.TogglePdfPageNumberSkipFirst(it)) }
            )
        }

        ToolOptionsSlot.IMAGE_GRID -> {
            Spacer(modifier = Modifier.height(16.dp))
            ImageGridOptionsPanel(
                mode = state.toolImageGridMode,
                onSelectMode = { onAction(WorkspaceAction.SelectImageGridMode(it)) }
            )
        }

        ToolOptionsSlot.SCAN_ENHANCE -> {
            Spacer(modifier = Modifier.height(16.dp))
            ScanEnhanceOptionsPanel(
                firstFile = stagedFiles.firstOrNull(),
                mode = state.toolScanEnhanceMode,
                contrastBoost = state.toolScanContrastBoost,
                perspectiveQuad = state.toolScanPerspectiveQuad,
                targetFormat = selectedTarget,
                enableSearchableOcr = state.toolEnableScannedPdfOcr,
                ocrScript = state.toolOcrScript,
                onSelectMode = { onAction(WorkspaceAction.SelectScanEnhanceMode(it)) },
                onChangeContrastBoost = { onAction(WorkspaceAction.UpdateScanContrastBoost(it)) },
                onUpdatePerspectiveQuad = { onAction(WorkspaceAction.UpdateScanPerspectiveQuad(it)) },
                onToggleSearchableOcr = { onAction(WorkspaceAction.ToggleScannedPdfOcr(it)) },
                onSelectOcrScript = { onAction(WorkspaceAction.SelectOcrScript(it)) }
            )
        }

        ToolOptionsSlot.A4_LAYOUT -> {
            Spacer(modifier = Modifier.height(16.dp))
            A4LayoutOptionsPanel(
                stagedFiles = stagedFiles,
                mode = state.toolA4LayoutMode,
                marginPreset = state.toolA4MarginPreset,
                showCutLines = state.toolA4ShowCutLines,
                watermarkText = state.toolA4WatermarkText,
                onSelectMode = { onAction(WorkspaceAction.SelectA4LayoutMode(it)) },
                onSelectMarginPreset = { onAction(WorkspaceAction.SelectA4MarginPreset(it)) },
                onToggleCutLines = { onAction(WorkspaceAction.ToggleA4ShowCutLines(it)) },
                onChangeWatermarkText = { onAction(WorkspaceAction.UpdateA4WatermarkText(it)) }
            )
        }

        ToolOptionsSlot.PDF_SIGN -> {
            Spacer(modifier = Modifier.height(16.dp))
            PdfSignOptionsPanel(
                pdfPath = stagedFiles.firstOrNull()?.cachedPath,
                pageCount = (state.toolPdfPageCount ?: 1).coerceAtLeast(1),
                pageIndex = state.toolPdfSignPageIndex,
                scope = state.toolPdfSignPageScope,
                signatureImagePath = state.toolPdfSignImagePath,
                savedSignatures = savedSignatures,
                dateFormat = state.toolPdfSignDateFormat,
                centerXRatio = state.toolPdfSignCenterXRatio,
                centerYRatio = state.toolPdfSignCenterYRatio,
                widthRatio = state.toolPdfSignWidthRatio,
                onChangePageIndex = { onAction(WorkspaceAction.UpdatePdfSignPageIndex(it)) },
                onSelectScope = { onAction(WorkspaceAction.SelectPdfSignScope(it)) },
                onSelectDateFormat = { onAction(WorkspaceAction.SelectPdfSignDateFormat(it)) },
                onUpdatePlacement = { x, y -> onAction(WorkspaceAction.UpdatePdfSignPlacement(x, y)) },
                onChangeWidthRatio = { onAction(WorkspaceAction.UpdatePdfSignWidthRatio(it)) },
                onSignatureSaved = { onAction(WorkspaceAction.SetPdfSignImagePath(it)) },
                onSelectSavedSignature = { onAction(WorkspaceAction.SelectSavedSignature(it)) },
                onDeleteSavedSignature = { onAction(WorkspaceAction.DeleteSavedSignature(it)) },
                onPickSignaturePhoto = platformActions.onPickToolSignaturePhoto
            )
        }

        ToolOptionsSlot.PRIVACY_REDACT -> {
            Spacer(modifier = Modifier.height(16.dp))
            PrivacyRedactOptionsPanel(
                stagedFile = stagedFiles.firstOrNull(),
                pageCount = (state.toolPdfPageCount ?: 1).coerceAtLeast(1),
                pageIndex = state.toolRedactionPageIndex,
                style = state.toolRedactionStyle,
                toolMode = state.toolRedactionToolMode,
                brushWidthRatio = state.toolRedactionBrushWidth,
                ops = state.toolRedactionOps,
                onChangePageIndex = { onAction(WorkspaceAction.UpdateRedactionPageIndex(it)) },
                onSelectStyle = { onAction(WorkspaceAction.SelectRedactionStyle(it)) },
                onSelectToolMode = { onAction(WorkspaceAction.SelectRedactionToolMode(it)) },
                onSelectBrushWidth = { onAction(WorkspaceAction.SelectRedactionBrushWidth(it)) },
                onAddBox = { onAction(WorkspaceAction.AddRedactionBox(it)) },
                onAddStroke = { onAction(WorkspaceAction.AddRedactionStroke(it)) },
                onUndoOp = { onAction(WorkspaceAction.UndoRedactionOp) },
                onClearPageOps = { onAction(WorkspaceAction.ClearRedactionPageOps(it)) }
            )
        }

        ToolOptionsSlot.METADATA_SCRUB -> {
            Spacer(modifier = Modifier.height(14.dp))
            MetadataScrubScopeCard(
                reports = state.toolPrivacyReports,
                isInspecting = state.toolPrivacyInspecting,
                showPreserveOriginalNote = hideScrubTargetGrid
            )
        }

        ToolOptionsSlot.MEDIA_TRIM -> {
            Spacer(modifier = Modifier.height(16.dp))
            MediaTrimOptionsPanel(
                durationMs = state.toolMediaDurationMs,
                startMs = state.toolMediaTrimStartMs,
                endMs = state.toolMediaTrimEndMs,
                accurateMode = state.toolMediaTrimAccurate,
                onChangeRange = { start, end -> onAction(WorkspaceAction.UpdateMediaTrimRange(start, end)) },
                onSelectAccurate = { onAction(WorkspaceAction.SelectMediaTrimAccurate(it)) }
            )
            Spacer(modifier = Modifier.height(16.dp))
            MediaSplitSegmentsSection(
                multiSplitMode = state.toolMediaSplitMode,
                durationMs = state.toolMediaDurationMs,
                currentStartMs = state.toolMediaTrimStartMs,
                currentEndMs = state.toolMediaTrimEndMs,
                segments = state.toolMediaSplitSegments,
                onToggleMultiMode = { onAction(WorkspaceAction.ToggleMediaSplitMode(it)) },
                onApplyEqualSplit = { onAction(WorkspaceAction.ApplyEqualMediaSplit(it)) },
                onAddCurrentSegment = { s, e -> onAction(WorkspaceAction.AddMediaSplitSegment(s, e)) },
                onRemoveSegment = { onAction(WorkspaceAction.RemoveMediaSplitSegment(it)) }
            )
        }

        ToolOptionsSlot.VIDEO_FRAMES -> {
            Spacer(modifier = Modifier.height(16.dp))
            VideoFramesOptionsPanel(
                sourceVideoPath = stagedFiles.firstOrNull()?.cachedPath,
                durationMs = state.toolMediaDurationMs,
                singleFrameMode = state.toolVideoFrameSingleMode,
                timestampMs = state.toolVideoFrameTimestampMs,
                intervalSec = state.toolVideoFrameIntervalSec,
                outputPng = state.toolVideoFrameOutputPng,
                stagedFileCount = stagedFiles.size,
                onToggleSingleMode = { onAction(WorkspaceAction.ToggleVideoFrameSingleMode(it)) },
                onChangeTimestampMs = { onAction(WorkspaceAction.UpdateVideoFrameTimestampMs(it)) },
                onChangeIntervalSec = { onAction(WorkspaceAction.UpdateVideoFrameIntervalSec(it)) },
                onSelectOutputPng = { onAction(WorkspaceAction.SelectVideoFrameOutputPng(it)) }
            )
        }

        ToolOptionsSlot.QR_BARCODE -> {
            Spacer(modifier = Modifier.height(16.dp))
            QrBarcodeWorkspacePanel(
                decodeMode = state.toolBarcodeDecodeMode,
                format = state.toolBarcodeFormat,
                payload = state.toolBarcodePayload,
                qrEcc = state.toolBarcodeQrEcc,
                sizePx = state.toolBarcodeSizePx,
                fgArgb = state.toolBarcodeFgArgb,
                bgArgb = state.toolBarcodeBgArgb,
                hasStagedFile = stagedFiles.isNotEmpty(),
                decodedText = state.toolBarcodeDecodedText,
                decodedFormat = state.toolBarcodeDecodedFormat,
                isDecoding = state.toolBarcodeDecoding,
                onToggleDecodeMode = { onAction(WorkspaceAction.ToggleBarcodeDecodeMode(it)) },
                onSelectFormat = { onAction(WorkspaceAction.SelectBarcodeFormat(it)) },
                onUpdatePayload = { onAction(WorkspaceAction.UpdateBarcodePayload(it)) },
                onSelectQrEcc = { onAction(WorkspaceAction.SelectBarcodeQrEcc(it)) },
                onSelectSizePx = { onAction(WorkspaceAction.SelectBarcodeSizePx(it)) },
                onSelectFgArgb = { onAction(WorkspaceAction.SelectBarcodeFgArgb(it)) }
            )
        }

        ToolOptionsSlot.MEDIA_CONCAT -> {
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = if (stagedFiles.size < 2) {
                    strings.track1.mediaConcatNeedTwoHint
                } else {
                    strings.track1.mediaConcatHint
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (stagedFiles.size < 2) MaterialTheme.colorScheme.onSurfaceVariant else primary
            )
        }

        ToolOptionsSlot.PDF_SPLIT -> {
            PdfSplitOptionsSection(
                state = state,
                inputFieldShape = inputFieldShape,
                onAction = onAction,
                onChunkErrorChange = onPdfChunkErrorChange
            )
        }

        ToolOptionsSlot.VIDEO_COMPRESS -> {
            VideoCompressOptionsSection(
                state = state,
                inputFieldShape = inputFieldShape,
                onAction = onAction,
                onSizeErrorChange = onVideoSizeErrorChange
            )
        }

        ToolOptionsSlot.VIDEO_SUBTITLE -> {
            VideoSubtitleOptionsSection(
                state = state,
                onAction = onAction
            )
        }

        ToolOptionsSlot.OCR -> {
            Spacer(modifier = Modifier.height(16.dp))
            OcrScriptSelectorRow(
                selected = state.toolOcrScript,
                onSelect = { onAction(WorkspaceAction.SelectOcrScript(it)) }
            )
        }

        ToolOptionsSlot.IMAGE_EDIT -> {
            if (showImageSlider) {
                Spacer(modifier = Modifier.height(18.dp))
                ImageEditOptionsPanel(
                    options = state.toolImageEditOptions,
                    onUpdate = { onAction(WorkspaceAction.UpdateImageEditOptions(it)) },
                    selectedTarget = selectedTarget,
                    showQualitySlider = selectedTarget == null ||
                        selectedTarget == FileFormat.JPG ||
                        selectedTarget == FileFormat.WEBP ||
                        selectedTarget == FileFormat.HEIC ||
                        selectedTarget == FileFormat.PDF
                )
            }
        }

        ToolOptionsSlot.ANIMATED_EXPORT,
        ToolOptionsSlot.ARCHIVE_EXTRACT,
        ToolOptionsSlot.NONE -> Unit
    }

    // Cross-cutting conditional option panels
    val showAnimatedExportTuning = descriptor.optionsSlot == ToolOptionsSlot.ANIMATED_EXPORT ||
        (selectedTarget in setOf(FileFormat.GIF, FileFormat.APNG, FileFormat.WEBP) &&
            (toolId == ToolWorkspaceId.CATEGORY_VIDEO ||
                stagedFiles.any { it.format.category == MediaCategory.VIDEO }))
    if (showAnimatedExportTuning) {
        Spacer(modifier = Modifier.height(16.dp))
        AnimatedExportOptionsPanel(
            fps = state.toolAnimatedFps,
            maxWidth = state.toolAnimatedMaxWidth,
            onChangeFps = { onAction(WorkspaceAction.UpdateAnimatedFps(it)) },
            onChangeMaxWidth = { onAction(WorkspaceAction.UpdateAnimatedMaxWidth(it)) }
        )
    }

    val showMediaSpeedVolume = (toolId == ToolWorkspaceId.CATEGORY_AUDIO ||
        toolId == ToolWorkspaceId.CATEGORY_VIDEO ||
        toolId == ToolWorkspaceId.WORKFLOW_EXTRACT_AUDIO ||
        spec.isMediaTrimWorkspace) &&
        (selectedTarget?.category == MediaCategory.AUDIO || selectedTarget?.category == MediaCategory.VIDEO)
    val showAudioEnhancements = toolId == ToolWorkspaceId.CATEGORY_AUDIO ||
        toolId == ToolWorkspaceId.WORKFLOW_EXTRACT_AUDIO ||
        spec.isMediaTrimWorkspace
    if (showMediaSpeedVolume) {
        Spacer(modifier = Modifier.height(16.dp))
        MediaSpeedVolumePanel(
            speed = state.toolMediaSpeed,
            volumePercent = state.toolMediaVolumePercent,
            onChangeSpeed = { onAction(WorkspaceAction.UpdateMediaSpeed(it)) },
            onChangeVolume = { onAction(WorkspaceAction.UpdateMediaVolumePercent(it)) },
            showAudioEnhancements = showAudioEnhancements,
            showAudioDenoise = true,
            fadeInSec = state.toolAudioFadeInSec,
            fadeOutSec = state.toolAudioFadeOutSec,
            normalizeLoudness = state.toolAudioNormalizeLoudness,
            audioDenoise = state.toolAudioDenoise,
            onChangeFadeIn = { onAction(WorkspaceAction.UpdateAudioFadeInSec(it)) },
            onChangeFadeOut = { onAction(WorkspaceAction.UpdateAudioFadeOutSec(it)) },
            onToggleNormalizeLoudness = { onAction(WorkspaceAction.ToggleAudioNormalizeLoudness(it)) },
            onToggleAudioDenoise = { onAction(WorkspaceAction.ToggleAudioDenoise(it)) }
        )
    }

    val showVideoTransform = (toolId == ToolWorkspaceId.CATEGORY_VIDEO ||
        toolId == ToolWorkspaceId.WORKFLOW_VIDEO_COMPRESS ||
        spec.isMediaTrimWorkspace) &&
        selectedTarget?.category == MediaCategory.VIDEO
    if (showVideoTransform) {
        Spacer(modifier = Modifier.height(14.dp))
        VideoTransformOptionsPanel(
            rotation = state.toolVideoRotation,
            cropAspect = state.toolVideoCropAspect,
            onSelectRotation = { onAction(WorkspaceAction.SelectVideoRotation(it)) },
            onSelectCropAspect = { onAction(WorkspaceAction.SelectVideoCropAspect(it)) }
        )
    }

    val showStandaloneLongPdfSwitch = !showImageSlider &&
        selectedTarget == FileFormat.PDF &&
        (toolId == ToolWorkspaceId.WORKFLOW_MERGE_PDF ||
            (toolId == ToolWorkspaceId.CATEGORY_IMAGE && stagedFiles.size > 1))
    if (showStandaloneLongPdfSwitch) {
        Spacer(modifier = Modifier.height(16.dp))
        LongImagePdfSplitSwitchRow(
            checked = state.toolImageEditOptions.splitLongImageToA4Pages,
            onCheckedChange = { checked ->
                onAction(WorkspaceAction.UpdateImageEditOptions { it.copy(splitLongImageToA4Pages = checked) })
            }
        )
    }

    val showArchivePackPassword = spec.isArchivePackWorkspace &&
        (selectedTarget == FileFormat.ZIP ||
            stagedFiles.any { it.format == FileFormat.ZIP || it.format == FileFormat.SEVEN_Z })
    if (showArchivePackPassword) {
        Spacer(modifier = Modifier.height(14.dp))
        ArchivePasswordInputField(
            password = state.toolArchivePassword,
            onPasswordChange = { onAction(WorkspaceAction.UpdateArchivePassword(it)) },
            showAes256Badge = selectedTarget == FileFormat.ZIP,
            shape = inputFieldShape
        )
    }

    val showScannedPdfOcrSwitch = !spec.isOcrWorkspace &&
        selectedTarget in PDF_OCR_ELIGIBLE_TARGETS &&
        (toolId == ToolWorkspaceId.WORKFLOW_PDF_TEXT ||
            stagedFiles.any { it.format == FileFormat.PDF })
    if (showScannedPdfOcrSwitch) {
        Spacer(modifier = Modifier.height(16.dp))
        ScannedPdfOcrSection(
            enabled = state.toolEnableScannedPdfOcr,
            selectedScript = state.toolOcrScript,
            onToggleEnabled = { onAction(WorkspaceAction.ToggleScannedPdfOcr(it)) },
            onSelectScript = { onAction(WorkspaceAction.SelectOcrScript(it)) }
        )
    }

    Spacer(modifier = Modifier.height(16.dp))
    HorizontalDivider(thickness = 0.5.dp, color = omniColors.hairlineDivider)
    Spacer(modifier = Modifier.height(16.dp))

    val singleNameFlow = stagedFiles.size <= 1 ||
        (spec.supportsImageReordering && (!spec.isScanEnhanceWorkspace || selectedTarget == FileFormat.PDF)) ||
        (spec.isArchivePackWorkspace && stagedFiles.size > 1) ||
        (selectedTarget == FileFormat.PDF &&
            stagedFiles.all { it.format.category == MediaCategory.IMAGE })
    OutputFileNameSection(
        customOutputName = state.toolCustomOutputName,
        onCustomOutputNameChange = { onAction(WorkspaceAction.UpdateCustomOutputName(it)) },
        isSingleOutputNameFlow = singleNameFlow,
        sampleDisplayName = stagedFiles.firstOrNull()?.displayName,
        previewTargetFormat = selectedTarget ?: stagedFiles.firstOrNull()?.format,
        totalCount = stagedFiles.size,
        isExtractArchive = spec.isArchiveExtractWorkspace,
        shape = inputFieldShape
    )

    val qualityUiMode = resolveWorkspaceQualityUiMode(
        toolId = toolId,
        spec = spec,
        descriptor = descriptor,
        state = state,
        hasImageSlider = showImageSlider
    )
    QualityPresetSection(
        mode = qualityUiMode,
        selectedQuality = state.toolSelectedQuality,
        onSelectQuality = { onAction(WorkspaceAction.SelectQuality(it)) }
    )
}

@Composable
private fun PdfSplitOptionsSection(
    state: WorkspaceUiState,
    inputFieldShape: Shape,
    onAction: (WorkspaceAction) -> Unit,
    onChunkErrorChange: (Boolean) -> Unit
) {
    val strings = LocalOmniStrings.current
    val focusManager = LocalFocusManager.current
    val primary = MaterialTheme.colorScheme.primary
    Spacer(modifier = Modifier.height(18.dp))
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = strings.toolWsPdfSplitModeLabel,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        state.toolPdfPageCount?.let { count ->
            Text(
                text = strings.toolWsPdfPageCountBadge(count),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = primary
            )
        }
    }
    Spacer(modifier = Modifier.height(10.dp))
    LiquidGlassCapsuleSelector(
        options = listOf(false, true),
        selected = state.toolPdfSplitByChunks,
        labelProvider = { byChunks ->
            if (byChunks) strings.toolWsPdfSplitModeChunks else strings.toolWsPdfSplitModeRange
        },
        onSelect = { onAction(WorkspaceAction.SelectPdfSplitMode(it)) }
    )
    Spacer(modifier = Modifier.height(12.dp))
    if (!state.toolPdfSplitByChunks) {
        OutlinedTextField(
            value = state.toolPdfSplitRange,
            onValueChange = { onAction(WorkspaceAction.UpdatePdfSplitRange(it)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
            label = { Text(strings.toolWsPdfSplitRangeLabel) },
            placeholder = { Text("1-3, 5") },
            shape = inputFieldShape,
            modifier = Modifier.fillMaxWidth()
        )
    } else {
        var chunkDraft by remember {
            mutableStateOf(state.toolPdfSplitChunkSize.toString())
        }
        LaunchedEffect(state.toolPdfSplitChunkSize) {
            val currentParsed = chunkDraft.toIntOrNull()
            if (currentParsed == null || currentParsed != state.toolPdfSplitChunkSize) {
                chunkDraft = state.toolPdfSplitChunkSize.toString()
            }
        }
        val parsedChunk = chunkDraft.toIntOrNull()
        val isChunkError = chunkDraft.isEmpty() || parsedChunk == null || parsedChunk !in 1..500
        val latestOnChunkErrorChange by rememberUpdatedState(onChunkErrorChange)
        LaunchedEffect(isChunkError) {
            latestOnChunkErrorChange(isChunkError)
        }
        DisposableEffect(Unit) {
            onDispose { latestOnChunkErrorChange(false) }
        }
        OutlinedTextField(
            value = chunkDraft,
            onValueChange = { raw ->
                val digits = raw.filter { it.isDigit() }.take(3)
                chunkDraft = digits
                val parsed = digits.toIntOrNull()
                if (parsed != null && parsed in 1..500) {
                    onAction(WorkspaceAction.UpdatePdfSplitChunkSize(parsed))
                }
            },
            singleLine = true,
            isError = isChunkError,
            supportingText = if (isChunkError) {
                { Text("1–500") }
            } else {
                null
            },
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Number,
                imeAction = ImeAction.Done
            ),
            keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
            label = { Text(strings.toolWsPdfSplitChunkLabel) },
            placeholder = { Text("1") },
            shape = inputFieldShape,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun VideoCompressOptionsSection(
    state: WorkspaceUiState,
    inputFieldShape: Shape,
    onAction: (WorkspaceAction) -> Unit,
    onSizeErrorChange: (Boolean) -> Unit
) {
    val strings = LocalOmniStrings.current
    val focusManager = LocalFocusManager.current
    val targetMb = state.toolVideoTargetSizeMb
    val byTargetSize = targetMb > 0f
    Spacer(modifier = Modifier.height(16.dp))
    Text(
        text = strings.videoCompressModeLabel,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Spacer(modifier = Modifier.height(10.dp))
    LiquidGlassCapsuleSelector(
        options = listOf(false, true),
        selected = byTargetSize,
        labelProvider = { isSizeMode ->
            if (isSizeMode) strings.videoCompressModeTargetSize else strings.videoCompressModeResolution
        },
        onSelect = { isSizeMode ->
            if (isSizeMode && targetMb <= 0f) {
                onAction(WorkspaceAction.UpdateVideoTargetSizeMb(10f))
            } else if (!isSizeMode && targetMb > 0f) {
                onAction(WorkspaceAction.UpdateVideoTargetSizeMb(0f))
            }
        }
    )
    Spacer(modifier = Modifier.height(12.dp))
    if (!byTargetSize) {
        Text(
            text = strings.videoTargetHeightLabel,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf(480 to "480p", 720 to "720p", 1080 to "1080p").forEach { (h, label) ->
                OmniSelectableTile(
                    title = label,
                    selected = state.toolVideoTargetHeight == h,
                    onClick = { onAction(WorkspaceAction.SelectVideoTargetHeight(h)) },
                    compact = true,
                    minHeight = 48.dp,
                    titleFontSizeSp = 13f,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    } else {
        var sizeDraft by remember {
            val formatted = if (targetMb % 1f == 0f) targetMb.toInt().toString() else targetMb.toString()
            mutableStateOf(formatted)
        }
        LaunchedEffect(targetMb) {
            val currentParsed = sizeDraft.toFloatOrNull()
            if (currentParsed == null || abs(currentParsed - targetMb) >= 0.01f) {
                sizeDraft = if (targetMb % 1f == 0f) targetMb.toInt().toString() else targetMb.toString()
            }
        }
        val parsedSize = sizeDraft.toFloatOrNull()
        val isSizeError = sizeDraft.isEmpty() || parsedSize == null || parsedSize < 0.2f || parsedSize > 4096f
        val latestOnSizeErrorChange by rememberUpdatedState(onSizeErrorChange)
        LaunchedEffect(isSizeError) {
            latestOnSizeErrorChange(isSizeError)
        }
        DisposableEffect(Unit) {
            onDispose { latestOnSizeErrorChange(false) }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf(5f to "5 MB", 10f to "10 MB", 25f to "25 MB", 50f to "50 MB").forEach { (mb, label) ->
                OmniSelectableTile(
                    title = label,
                    selected = !isSizeError && abs(targetMb - mb) < 0.05f,
                    onClick = {
                        sizeDraft = mb.toInt().toString()
                        onAction(WorkspaceAction.UpdateVideoTargetSizeMb(mb))
                    },
                    compact = true,
                    minHeight = 48.dp,
                    titleFontSizeSp = 12f,
                    horizontalPaddingOverride = 4.dp,
                    modifier = Modifier.weight(1f)
                )
            }
        }
        Spacer(modifier = Modifier.height(10.dp))
        OutlinedTextField(
            value = sizeDraft,
            onValueChange = { raw ->
                val cleaned = raw.filter { it.isDigit() || it == '.' }.take(6)
                sizeDraft = cleaned
                cleaned.toFloatOrNull()?.let { parsed ->
                    if (parsed in 0.2f..4096f) {
                        onAction(WorkspaceAction.UpdateVideoTargetSizeMb(parsed))
                    }
                }
            },
            singleLine = true,
            isError = isSizeError,
            supportingText = if (isSizeError) {
                { Text("0.2–4096 MB") }
            } else {
                null
            },
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Decimal,
                imeAction = ImeAction.Done
            ),
            keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
            label = { Text(strings.videoTargetSizeMbLabel) },
            placeholder = { Text(strings.videoTargetSizeMbHint) },
            suffix = { Text("MB") },
            shape = inputFieldShape,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun VideoSubtitleOptionsSection(
    state: WorkspaceUiState,
    onAction: (WorkspaceAction) -> Unit
) {
    val strings = LocalOmniStrings.current
    val hasVideo = state.toolStagedFiles.any { it.format.category == MediaCategory.VIDEO }
    val hasSub = state.toolStagedFiles.any { it.format.category == MediaCategory.SUBTITLE }
    Spacer(modifier = Modifier.height(12.dp))
    when {
        hasVideo && hasSub -> {
            Text(
                text = strings.videoSubtitleMergeHint,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = strings.videoSubtitleModeLabel,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(10.dp))
            LiquidGlassCapsuleSelector(
                options = listOf(false, true),
                selected = state.toolVideoSubtitleBurnIn,
                labelProvider = { burnIn ->
                    if (burnIn) strings.videoSubtitleBurnIn else strings.videoSubtitleSoftMux
                },
                onSelect = { onAction(WorkspaceAction.SelectVideoSubtitleBurnIn(it)) }
            )
        }
        hasVideo -> {
            Text(
                text = strings.videoSubtitleExtractHint,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        hasSub -> {
            Text(
                text = strings.videoSubtitleNeedVideoHint,
                style = MaterialTheme.typography.bodySmall,
                color = LocalOmniColors.current.dangerInk
            )
        }
    }
}

internal fun resolveWorkspaceQualityUiMode(
    toolId: ToolWorkspaceId,
    spec: ToolWorkspaceSpec,
    descriptor: ToolUiDescriptor,
    state: WorkspaceUiState,
    hasImageSlider: Boolean
): QualityUiMode {
    val isLosslessWorkflow = descriptor.isInherentlyLossless ||
        (toolId == ToolWorkspaceId.WORKFLOW_VIDEO_COMPRESS && state.toolVideoTargetSizeMb > 0f)
    val isOcrTextExport = spec.isOcrWorkspace && state.toolSelectedTarget != FileFormat.PDF
    val isSoftMuxSub = spec.isVideoSubtitleWorkspace &&
        !state.toolVideoSubtitleBurnIn &&
        state.toolSelectedTarget?.category == MediaCategory.VIDEO
    val isFastLosslessTrim = spec.isMediaTrimWorkspace &&
        !state.toolMediaTrimAccurate &&
        abs(state.toolMediaSpeed - 1.0f) < 0.01f &&
        state.toolMediaVolumePercent == 100 &&
        state.toolAudioFadeInSec < 0.05f &&
        state.toolAudioFadeOutSec < 0.05f &&
        !state.toolAudioNormalizeLoudness &&
        !state.toolAudioDenoise &&
        state.toolVideoRotation == VideoRotationOption.NONE &&
        state.toolVideoCropAspect == VideoCropAspect.NONE &&
        (state.toolStagedFiles.isEmpty() || state.toolStagedFiles.firstOrNull()?.format == state.toolSelectedTarget)
    return if (isLosslessWorkflow || isSoftMuxSub || isOcrTextExport || isFastLosslessTrim) {
        QualityUiMode.HIDDEN
    } else {
        resolveQualityUiMode(
            selectedTarget = state.toolSelectedTarget,
            isExtractArchive = spec.isArchiveExtractWorkspace,
            hasImageSlider = hasImageSlider
        )
    }
}

internal fun resolveWorkspaceActionText(
    toolId: ToolWorkspaceId,
    spec: ToolWorkspaceSpec,
    state: WorkspaceUiState,
    strings: OmniStrings
): String {
    val stagedFiles = state.toolStagedFiles
    val selectedTarget = state.toolSelectedTarget
    return when {
        spec.isScanEnhanceWorkspace && selectedTarget != null ->
            strings.routeB.scanAction(selectedTarget.label, stagedFiles.size)
        spec.isA4LayoutWorkspace && selectedTarget != null ->
            strings.routeB.a4Action(selectedTarget.label, stagedFiles.size)
        spec.isPdfSignWorkspace -> strings.routeB.signAction
        spec.isPrivacyRedactWorkspace && selectedTarget != null ->
            strings.routeC.redactAction(selectedTarget.label, state.toolRedactionOps.size)
        spec.isMetadataScrubWorkspace -> strings.routeC.scrubAction(stagedFiles.size)
        spec.isOcrWorkspace && selectedTarget != null ->
            strings.ocr.toolWsOcrAction(selectedTarget.label, stagedFiles.size)
        spec.isArchiveExtractWorkspace &&
            stagedFiles.size == 1 &&
            state.toolArchiveEntries.isNotEmpty() &&
            state.toolArchiveSelectedPaths.size < state.toolArchiveEntries.size ->
            strings.routeC.archiveExtractSelectedAction(state.toolArchiveSelectedPaths.size)
        spec.isArchiveExtractWorkspace -> strings.toolWsExtractActionCount(stagedFiles.size)
        spec.isStitchImageWorkspace -> strings.toolWsStitchAction(stagedFiles.size)
        toolId == ToolWorkspaceId.WORKFLOW_PDF_MERGE -> strings.toolWsPdfMergeAction(stagedFiles.size)
        spec.isPdfSplitWorkspace -> strings.toolWsPdfSplitAction
        spec.isPdfOrganizeWorkspace -> strings.track1.pdfOrganizeAction(state.toolPdfPagePlan.size.coerceAtLeast(1))
        spec.isPdfProtectWorkspace ->
            if (state.toolPdfUnlockMode) strings.track1.pdfProtectUnlockAction else strings.track1.pdfProtectEncryptAction
        spec.isPdfWatermarkWorkspace -> strings.track1.pdfWatermarkAction
        spec.isPdfPageNumberWorkspace -> strings.mediaExtras.pdfPageNumAction(stagedFiles.size)
        spec.isImageWatermarkWorkspace && selectedTarget != null ->
            strings.mediaExtras.imageWatermarkAction(selectedTarget.label, stagedFiles.size)
        spec.isImageGridWorkspace ->
            strings.mediaExtras.imageGridAction(state.toolImageGridMode.tileCount, stagedFiles.size)
        spec.isMediaTrimWorkspace -> strings.track1.mediaTrimAction
        spec.isMediaConcatWorkspace -> strings.track1.mediaConcatAction(stagedFiles.size)
        spec.isQrBarcodeWorkspace -> if (!state.toolBarcodeDecodeMode) {
            strings.v140.barcodeGenerateStartAction
        } else if (selectedTarget != null) {
            strings.uiCraft.startActionWithFormat(selectedTarget.label, stagedFiles.size)
        } else {
            strings.toolWsStartActionCount(stagedFiles.size)
        }
        toolId == ToolWorkspaceId.WORKFLOW_PDF_LONG_IMAGE -> strings.toolWsPdfLongImgAction
        spec.supportsImageReordering -> strings.toolWsMergePdfAction(stagedFiles.size)
        selectedTarget != null -> strings.uiCraft.startActionWithFormat(selectedTarget.label, stagedFiles.size)
        else -> strings.toolWsStartActionCount(stagedFiles.size)
    }
}

internal fun canStartWorkspaceConversion(
    spec: ToolWorkspaceSpec,
    state: WorkspaceUiState,
    hasInvalidNumericInput: Boolean = false
): Boolean {
    val stagedFiles = state.toolStagedFiles
    val hasRequiredVideoForSub = !spec.isVideoSubtitleWorkspace ||
        stagedFiles.any { it.format.category == MediaCategory.VIDEO }
    val hasRequiredOrganizePages = !spec.isPdfOrganizeWorkspace || state.toolPdfPagePlan.isNotEmpty()
    val hasRequiredProtectPwd = !spec.isPdfProtectWorkspace ||
        state.toolPdfUnlockMode ||
        state.toolArchivePassword.isNotBlank()
    val hasRequiredTrimRange = !spec.isMediaTrimWorkspace ||
        if (state.toolMediaSplitMode) {
            state.toolMediaSplitSegments.isNotEmpty()
        } else {
            state.toolMediaDurationMs <= 0L ||
                state.toolMediaTrimEndMs > state.toolMediaTrimStartMs
        }
    val hasRequiredBarcodeInput = !spec.isQrBarcodeWorkspace ||
        if (state.toolBarcodeDecodeMode) {
            stagedFiles.isNotEmpty()
        } else {
            BarcodeCodecEngine.validatePayload(state.toolBarcodePayload, state.toolBarcodeFormat, state.toolBarcodeQrEcc)
        }
    return stagedFiles.size >= spec.minFileCount &&
        state.toolSelectedTarget != null &&
        hasRequiredVideoForSub &&
        hasRequiredOrganizePages &&
        hasRequiredProtectPwd &&
        hasRequiredTrimRange &&
        hasRequiredBarcodeInput &&
        !hasInvalidNumericInput &&
        !state.isToolImporting
}

@Composable
internal fun WorkspaceStickyActionBar(
    toolId: ToolWorkspaceId,
    spec: ToolWorkspaceSpec,
    state: WorkspaceUiState,
    hasInvalidNumericInput: Boolean = false,
    onStartConversion: () -> Unit
) {
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                if (omniColors.isDark) omniColors.cardBackground.copy(alpha = 0.92f)
                else MaterialTheme.colorScheme.background.copy(alpha = 0.96f)
            )
    ) {
        HorizontalDivider(thickness = 0.65.dp, color = omniColors.hairlineDivider)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 12.dp)
        ) {
            val actionText = resolveWorkspaceActionText(toolId, spec, state, strings)
            val canStart = canStartWorkspaceConversion(spec, state, hasInvalidNumericInput)
            OmniPrimaryButton(
                onClick = onStartConversion,
                enabled = canStart,
                height = 52.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(imageVector = OmniUiIcons.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = actionText,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
internal fun SaveRecipeDialog(
    nameDraft: String,
    inputFieldShape: Shape,
    onNameDraftChange: (String) -> Unit,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    val focusManager = LocalFocusManager.current
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = omniColors.sheetCardBackground,
        shape = squircleShape(omniColors.cardCornerRadiusDp),
        title = { Text(strings.track2.recipesDialogTitle) },
        text = {
            OutlinedTextField(
                value = nameDraft,
                onValueChange = { onNameDraftChange(it.take(28)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                label = { Text(strings.track2.recipesNameLabel) },
                placeholder = { Text(strings.track2.recipesNameHint) },
                shape = inputFieldShape,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TextButton(enabled = nameDraft.trim().isNotEmpty(), onClick = { onConfirm(nameDraft.trim()) }) {
                Text(strings.settingsSaveAction)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(strings.customColorCancel)
            }
        }
    )
}
