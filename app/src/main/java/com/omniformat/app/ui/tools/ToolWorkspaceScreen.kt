package com.omniformat.app.ui.tools

import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.util.LruCache
import java.io.File
import kotlin.math.roundToInt
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.ImageEditOptions
import com.omniformat.app.domain.model.ImportedFileItem
import com.omniformat.app.domain.model.MediaCategory
import com.omniformat.app.domain.model.QualityPreset
import com.omniformat.app.domain.model.StitchOrientation
import com.omniformat.app.domain.model.ToolWorkspaceId
import com.omniformat.app.domain.model.spec
import com.omniformat.app.ui.components.A4LayoutOptionsPanel
import com.omniformat.app.ui.components.AnimatedExportOptionsPanel
import com.omniformat.app.ui.components.ArchiveEntryBrowserPanel
import com.omniformat.app.ui.components.BatchNameTemplateBar
import com.omniformat.app.ui.components.CompactSpecFormatGrid
import com.omniformat.app.ui.components.DomainIconBadge
import com.omniformat.app.ui.components.FormatTargetSelectorGrid
import com.omniformat.app.ui.components.ImageEditOptionsPanel
import com.omniformat.app.ui.components.ImageGridOptionsPanel
import com.omniformat.app.ui.components.LiquidGlassCapsuleSelector
import com.omniformat.app.ui.components.OmniSelectableTile
import com.omniformat.app.ui.components.MediaSpeedVolumePanel
import com.omniformat.app.ui.components.MediaTrimOptionsPanel
import com.omniformat.app.ui.components.MetadataScrubScopeCard
import com.omniformat.app.ui.components.OcrScriptSelectorRow
import com.omniformat.app.ui.components.OmniCard
import com.omniformat.app.ui.components.OmniPrimaryButton
import com.omniformat.app.ui.components.PDF_OCR_ELIGIBLE_TARGETS
import com.omniformat.app.ui.components.PdfPageNumberOptionsPanel
import com.omniformat.app.ui.components.PdfPageOrganizerPanel
import com.omniformat.app.ui.components.PdfProtectOptionsPanel
import com.omniformat.app.ui.components.PdfSignOptionsPanel
import com.omniformat.app.ui.components.PdfWatermarkOptionsPanel
import com.omniformat.app.ui.components.PrivacyRedactOptionsPanel
import com.omniformat.app.ui.components.QualityPresetSection
import com.omniformat.app.ui.components.ScanEnhanceOptionsPanel
import com.omniformat.app.ui.components.ScannedPdfOcrSwitchRow
import com.omniformat.app.ui.components.liquidPressScale
import com.omniformat.app.ui.components.resolveAdaptiveTileCornerDp
import com.omniformat.app.ui.components.resolveQualityUiMode
import com.omniformat.app.ui.components.resolveSpecGridColumns
import com.omniformat.app.ui.components.splitSupportedInputSpecs
import com.omniformat.app.ui.components.OmniBrandIcons
import com.omniformat.app.ui.theme.LocalOmniColors
import com.omniformat.app.ui.theme.LocalOmniStrings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

fun ToolWorkspaceId.icon(): ImageVector = when (this) {
    ToolWorkspaceId.CATEGORY_AUDIO -> OmniBrandIcons.AudioWave
    ToolWorkspaceId.CATEGORY_VIDEO -> OmniBrandIcons.VideoFilm
    ToolWorkspaceId.CATEGORY_IMAGE -> OmniBrandIcons.ImageFocus
    ToolWorkspaceId.CATEGORY_DOCUMENT -> OmniBrandIcons.DocumentSheet
    ToolWorkspaceId.CATEGORY_SUBTITLE -> OmniBrandIcons.SubtitleBubble
    ToolWorkspaceId.CATEGORY_DATA -> OmniBrandIcons.DataNodes
    ToolWorkspaceId.CATEGORY_ARCHIVE -> OmniBrandIcons.ArchiveCube
    ToolWorkspaceId.CATEGORY_FONT -> OmniBrandIcons.FontSpecimen
    ToolWorkspaceId.WORKFLOW_EXTRACT_AUDIO -> OmniBrandIcons.WfExtractAudio
    ToolWorkspaceId.WORKFLOW_VIDEO_GIF -> OmniBrandIcons.WfVideoGif
    ToolWorkspaceId.WORKFLOW_VIDEO_MUTE -> OmniBrandIcons.WfVideoMute
    ToolWorkspaceId.WORKFLOW_VIDEO_COMPRESS -> OmniBrandIcons.WfVideoCompress
    ToolWorkspaceId.WORKFLOW_VIDEO_FRAMES -> OmniBrandIcons.WfVideoFrames
    ToolWorkspaceId.WORKFLOW_VIDEO_SUBTITLE -> OmniBrandIcons.WfVideoSubtitle
    ToolWorkspaceId.WORKFLOW_MEDIA_TRIM -> OmniBrandIcons.WfMediaTrim
    ToolWorkspaceId.WORKFLOW_MEDIA_CONCAT -> OmniBrandIcons.WfMediaConcat
    ToolWorkspaceId.WORKFLOW_MERGE_PDF -> OmniBrandIcons.WfMergePdf
    ToolWorkspaceId.WORKFLOW_STITCH_IMAGE -> OmniBrandIcons.WfStitchImage
    ToolWorkspaceId.WORKFLOW_IMAGE_WATERMARK -> OmniBrandIcons.WfImageWatermark
    ToolWorkspaceId.WORKFLOW_IMAGE_GRID -> OmniBrandIcons.WfImageGrid
    ToolWorkspaceId.WORKFLOW_STRIP_EXIF -> OmniBrandIcons.WfStripExif
    ToolWorkspaceId.WORKFLOW_LIVE_PHOTO -> OmniBrandIcons.WfLivePhoto
    ToolWorkspaceId.WORKFLOW_PDF_MERGE -> OmniBrandIcons.WfPdfMerge
    ToolWorkspaceId.WORKFLOW_PDF_SPLIT -> OmniBrandIcons.WfPdfSplit
    ToolWorkspaceId.WORKFLOW_PDF_ORGANIZE -> OmniBrandIcons.WfPdfOrganize
    ToolWorkspaceId.WORKFLOW_PDF_PROTECT -> OmniBrandIcons.WfPdfProtect
    ToolWorkspaceId.WORKFLOW_PDF_WATERMARK -> OmniBrandIcons.WfPdfWatermark
    ToolWorkspaceId.WORKFLOW_PDF_PAGE_NUMBER -> OmniBrandIcons.WfPdfPageNumber
    ToolWorkspaceId.WORKFLOW_PDF_LONG_IMAGE -> OmniBrandIcons.WfPdfLongImage
    ToolWorkspaceId.WORKFLOW_PDF_IMAGES -> OmniBrandIcons.WfPdfImages
    ToolWorkspaceId.WORKFLOW_PDF_TEXT -> OmniBrandIcons.WfPdfText
    ToolWorkspaceId.WORKFLOW_OCR -> OmniBrandIcons.WfOcr
    ToolWorkspaceId.WORKFLOW_DOC_SCAN_ENHANCE -> OmniBrandIcons.WfDocScan
    ToolWorkspaceId.WORKFLOW_A4_LAYOUT -> OmniBrandIcons.WfA4Layout
    ToolWorkspaceId.WORKFLOW_PDF_SIGN -> OmniBrandIcons.WfPdfSign
    ToolWorkspaceId.WORKFLOW_PRIVACY_REDACT -> OmniBrandIcons.WfPrivacyRedact
    ToolWorkspaceId.WORKFLOW_EXTRACT_ARCHIVE -> OmniBrandIcons.WfExtractArchive
}

fun ToolWorkspaceId.domainCategory(): MediaCategory = when (this) {
    ToolWorkspaceId.CATEGORY_AUDIO,
    ToolWorkspaceId.WORKFLOW_EXTRACT_AUDIO,
    ToolWorkspaceId.WORKFLOW_LIVE_PHOTO -> MediaCategory.AUDIO
    ToolWorkspaceId.CATEGORY_VIDEO,
    ToolWorkspaceId.WORKFLOW_VIDEO_GIF,
    ToolWorkspaceId.WORKFLOW_MEDIA_TRIM,
    ToolWorkspaceId.WORKFLOW_PDF_IMAGES -> MediaCategory.VIDEO
    ToolWorkspaceId.CATEGORY_IMAGE,
    ToolWorkspaceId.WORKFLOW_VIDEO_MUTE,
    ToolWorkspaceId.WORKFLOW_MEDIA_CONCAT,
    ToolWorkspaceId.WORKFLOW_STITCH_IMAGE,
    ToolWorkspaceId.WORKFLOW_IMAGE_WATERMARK,
    ToolWorkspaceId.WORKFLOW_IMAGE_GRID,
    ToolWorkspaceId.WORKFLOW_PDF_LONG_IMAGE -> MediaCategory.IMAGE
    ToolWorkspaceId.CATEGORY_DOCUMENT,
    ToolWorkspaceId.WORKFLOW_MERGE_PDF,
    ToolWorkspaceId.WORKFLOW_PDF_MERGE,
    ToolWorkspaceId.WORKFLOW_PDF_ORGANIZE,
    ToolWorkspaceId.WORKFLOW_PDF_PAGE_NUMBER,
    ToolWorkspaceId.WORKFLOW_PDF_SIGN -> MediaCategory.DOCUMENT
    ToolWorkspaceId.CATEGORY_SUBTITLE,
    ToolWorkspaceId.WORKFLOW_VIDEO_FRAMES,
    ToolWorkspaceId.WORKFLOW_STRIP_EXIF,
    ToolWorkspaceId.WORKFLOW_PRIVACY_REDACT,
    ToolWorkspaceId.WORKFLOW_OCR,
    ToolWorkspaceId.WORKFLOW_DOC_SCAN_ENHANCE,
    ToolWorkspaceId.WORKFLOW_PDF_WATERMARK -> MediaCategory.SUBTITLE
    ToolWorkspaceId.CATEGORY_DATA,
    ToolWorkspaceId.WORKFLOW_VIDEO_SUBTITLE,
    ToolWorkspaceId.WORKFLOW_A4_LAYOUT,
    ToolWorkspaceId.WORKFLOW_PDF_TEXT -> MediaCategory.DATA
    ToolWorkspaceId.CATEGORY_ARCHIVE,
    ToolWorkspaceId.WORKFLOW_VIDEO_COMPRESS,
    ToolWorkspaceId.WORKFLOW_PDF_SPLIT,
    ToolWorkspaceId.WORKFLOW_PDF_PROTECT,
    ToolWorkspaceId.WORKFLOW_EXTRACT_ARCHIVE -> MediaCategory.ARCHIVE
    ToolWorkspaceId.CATEGORY_FONT -> MediaCategory.FONT
}

/**
 * Dedicated Level-2 tool workspace allowing file inspection, append/remove,
 * multi-image page reordering, and parameter selection before enqueuing conversion.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ToolWorkspaceContent(
    toolId: ToolWorkspaceId,
    stagedFiles: List<ImportedFileItem>,
    availableTargets: List<FileFormat>,
    selectedTarget: FileFormat?,
    customOutputName: String,
    archivePassword: String = "",
    imageEditOptions: ImageEditOptions = ImageEditOptions(),
    stitchOrientation: StitchOrientation = StitchOrientation.VERTICAL,
    pdfPageCount: Int? = null,
    pdfSplitByChunks: Boolean = false,
    pdfSplitRange: String = "",
    pdfSplitChunkSize: Int = 1,
    pdfPagePlan: List<com.omniformat.app.domain.model.PdfPagePlanItem> = emptyList(),
    pdfUnlockMode: Boolean = false,
    pdfWatermarkOptions: com.omniformat.app.domain.model.PdfWatermarkOptions =
        com.omniformat.app.domain.model.PdfWatermarkOptions(),
    videoTargetHeight: Int = 720,
    videoTargetSizeMb: Float = 0f,
    videoSubtitleBurnIn: Boolean = false,
    mediaDurationMs: Long = 0L,
    mediaTrimStartMs: Long = 0L,
    mediaTrimEndMs: Long = 0L,
    mediaTrimAccurate: Boolean = false,
    animatedFps: Int = 12,
    animatedMaxWidth: Int = 480,
    mediaSpeed: Float = 1.0f,
    mediaVolumePercent: Int = 100,
    audioFadeInSec: Float = 0f,
    audioFadeOutSec: Float = 0f,
    audioNormalizeLoudness: Boolean = false,
    audioDenoise: Boolean = false,
    videoRotation: com.omniformat.app.domain.model.VideoRotationOption =
        com.omniformat.app.domain.model.VideoRotationOption.NONE,
    videoCropAspect: com.omniformat.app.domain.model.VideoCropAspect =
        com.omniformat.app.domain.model.VideoCropAspect.NONE,
    pdfPageNumberFormat: com.omniformat.app.domain.model.PdfPageNumberFormat =
        com.omniformat.app.domain.model.PdfPageNumberFormat.PAGE_OF_TOTAL,
    pdfPageNumberPosition: com.omniformat.app.domain.model.PdfPageNumberPosition =
        com.omniformat.app.domain.model.PdfPageNumberPosition.BOTTOM_CENTER,
    pdfPageNumberFontSize: Float = 11f,
    pdfPageNumberMarginPt: Float = 24f,
    pdfPageNumberSkipFirst: Boolean = false,
    imageGridMode: com.omniformat.app.domain.model.ImageGridMode =
        com.omniformat.app.domain.model.ImageGridMode.GRID_3X3,
    enableScannedPdfOcr: Boolean = false,
    ocrScript: com.omniformat.app.domain.model.OcrScript = com.omniformat.app.domain.model.OcrScript.CHINESE,
    scanEnhanceMode: com.omniformat.app.domain.model.ScanEnhanceMode = com.omniformat.app.domain.model.ScanEnhanceMode.BW_DOCUMENT,
    scanContrastBoost: Float = 1.0f,
    scanPerspectiveQuad: com.omniformat.app.domain.model.PerspectiveQuad = com.omniformat.app.domain.model.PerspectiveQuad.FULL,
    a4LayoutMode: com.omniformat.app.domain.model.A4LayoutMode = com.omniformat.app.domain.model.A4LayoutMode.INVOICE_2UP,
    a4MarginPreset: com.omniformat.app.domain.model.A4MarginPreset = com.omniformat.app.domain.model.A4MarginPreset.STANDARD,
    a4ShowCutLines: Boolean = true,
    a4WatermarkText: String = "",
    pdfSignImagePath: String = "",
    savedSignatures: List<com.omniformat.app.data.history.SavedSignatureItem> = emptyList(),
    pdfSignPageIndex: Int = 0,
    pdfSignPageScope: com.omniformat.app.domain.model.PdfSignPageScope = com.omniformat.app.domain.model.PdfSignPageScope.CURRENT_PAGE,
    pdfSignDateFormat: com.omniformat.app.domain.model.PdfSignDateFormat = com.omniformat.app.domain.model.PdfSignDateFormat.NONE,
    pdfSignCenterXRatio: Float = 0.72f,
    pdfSignCenterYRatio: Float = 0.82f,
    pdfSignWidthRatio: Float = 0.28f,
    redactionStyle: com.omniformat.app.domain.model.RedactionStyle = com.omniformat.app.domain.model.RedactionStyle.MOSAIC,
    redactionToolMode: com.omniformat.app.domain.model.RedactionToolMode = com.omniformat.app.domain.model.RedactionToolMode.RECTANGLE,
    redactionBrushWidth: Float = 0.050f,
    redactionOps: List<com.omniformat.app.domain.model.RedactionOp> = emptyList(),
    redactionPageIndex: Int = 0,
    privacyReports: List<com.omniformat.app.data.engine.FilePrivacyReport> = emptyList(),
    privacyInspecting: Boolean = false,
    archiveEntries: List<com.omniformat.app.data.engine.ArchiveEntryInfo> = emptyList(),
    archiveSelectedPaths: Set<String> = emptySet(),
    archiveBrowserLoading: Boolean = false,
    archiveBrowserError: String? = null,
    archivePreview: com.omniformat.app.data.engine.ArchiveEntryPreview? = null,
    archivePreviewLoading: Boolean = false,
    selectedQuality: QualityPreset,
    isImporting: Boolean,
    onPickFiles: (Array<String>) -> Unit,
    onPickFolder: () -> Unit = {},
    onRemoveFile: (String) -> Unit,
    onMoveFile: (Int, Int) -> Unit,
    onClearFiles: () -> Unit,
    onSelectTarget: (FileFormat) -> Unit,
    onChangeCustomOutputName: (String) -> Unit,
    onChangeArchivePassword: (String) -> Unit = {},
    onUpdateImageEditOptions: ((ImageEditOptions) -> ImageEditOptions) -> Unit = {},
    onSelectStitchOrientation: (StitchOrientation) -> Unit = {},
    onSelectPdfSplitMode: (Boolean) -> Unit = {},
    onChangePdfSplitRange: (String) -> Unit = {},
    onChangePdfSplitChunkSize: (Int) -> Unit = {},
    onRotatePdfPage: (Int) -> Unit = {},
    onMovePdfPage: (Int, Int) -> Unit = { _, _ -> },
    onDeletePdfPage: (Int) -> Unit = {},
    onRestoreAllPdfPages: () -> Unit = {},
    onSelectPdfUnlockMode: (Boolean) -> Unit = {},
    onUpdatePdfWatermarkOptions: ((com.omniformat.app.domain.model.PdfWatermarkOptions) -> com.omniformat.app.domain.model.PdfWatermarkOptions) -> Unit = {},
    onSelectVideoTargetHeight: (Int) -> Unit = {},
    onChangeVideoTargetSizeMb: (Float) -> Unit = {},
    onSelectVideoSubtitleBurnIn: (Boolean) -> Unit = {},
    onChangeMediaTrimRange: (Long, Long) -> Unit = { _, _ -> },
    onSelectMediaTrimAccurate: (Boolean) -> Unit = {},
    onChangeAnimatedFps: (Int) -> Unit = {},
    onChangeAnimatedMaxWidth: (Int) -> Unit = {},
    onChangeMediaSpeed: (Float) -> Unit = {},
    onChangeMediaVolume: (Int) -> Unit = {},
    onChangeAudioFadeIn: (Float) -> Unit = {},
    onChangeAudioFadeOut: (Float) -> Unit = {},
    onToggleAudioNormalizeLoudness: (Boolean) -> Unit = {},
    onToggleAudioDenoise: (Boolean) -> Unit = {},
    onSelectVideoRotation: (com.omniformat.app.domain.model.VideoRotationOption) -> Unit = {},
    onSelectVideoCropAspect: (com.omniformat.app.domain.model.VideoCropAspect) -> Unit = {},
    onSelectPdfPageNumberFormat: (com.omniformat.app.domain.model.PdfPageNumberFormat) -> Unit = {},
    onSelectPdfPageNumberPosition: (com.omniformat.app.domain.model.PdfPageNumberPosition) -> Unit = {},
    onChangePdfPageNumberFontSize: (Float) -> Unit = {},
    onChangePdfPageNumberMarginPt: (Float) -> Unit = {},
    onTogglePdfPageNumberSkipFirst: (Boolean) -> Unit = {},
    onSelectImageGridMode: (com.omniformat.app.domain.model.ImageGridMode) -> Unit = {},
    onToggleScannedPdfOcr: (Boolean) -> Unit = {},
    onSelectOcrScript: (com.omniformat.app.domain.model.OcrScript) -> Unit = {},
    onSelectScanEnhanceMode: (com.omniformat.app.domain.model.ScanEnhanceMode) -> Unit = {},
    onChangeScanContrastBoost: (Float) -> Unit = {},
    onUpdateScanPerspectiveQuad: (com.omniformat.app.domain.model.PerspectiveQuad) -> Unit = {},
    onSelectA4LayoutMode: (com.omniformat.app.domain.model.A4LayoutMode) -> Unit = {},
    onSelectA4MarginPreset: (com.omniformat.app.domain.model.A4MarginPreset) -> Unit = {},
    onToggleA4ShowCutLines: (Boolean) -> Unit = {},
    onChangeA4WatermarkText: (String) -> Unit = {},
    onChangePdfSignPageIndex: (Int) -> Unit = {},
    onSelectPdfSignScope: (com.omniformat.app.domain.model.PdfSignPageScope) -> Unit = {},
    onSelectPdfSignDateFormat: (com.omniformat.app.domain.model.PdfSignDateFormat) -> Unit = {},
    onUpdatePdfSignPlacement: (Float, Float) -> Unit = { _, _ -> },
    onChangePdfSignWidthRatio: (Float) -> Unit = {},
    onPdfSignImageSaved: (String) -> Unit = {},
    onSelectSavedSignature: (String) -> Unit = {},
    onDeleteSavedSignature: (String) -> Unit = {},
    onPickSignaturePhoto: () -> Unit = {},
    onSelectRedactionStyle: (com.omniformat.app.domain.model.RedactionStyle) -> Unit = {},
    onSelectRedactionToolMode: (com.omniformat.app.domain.model.RedactionToolMode) -> Unit = {},
    onSelectRedactionBrushWidth: (Float) -> Unit = {},
    onChangeRedactionPageIndex: (Int) -> Unit = {},
    onAddRedactionBox: (com.omniformat.app.domain.model.RedactionBox) -> Unit = {},
    onAddRedactionStroke: (com.omniformat.app.domain.model.RedactionStroke) -> Unit = {},
    onUndoRedactionOp: () -> Unit = {},
    onClearRedactionPageOps: (Int) -> Unit = {},
    onToggleArchiveEntry: (String) -> Unit = {},
    onSelectAllArchiveEntries: () -> Unit = {},
    onClearAllArchiveEntries: () -> Unit = {},
    onRefreshArchiveEntries: () -> Unit = {},
    onPreviewArchiveEntry: (String) -> Unit = {},
    onDismissArchivePreview: () -> Unit = {},
    onSelectQuality: (QualityPreset) -> Unit,
    onSaveAsRecipe: (String) -> Unit = {},
    onStartConversion: () -> Unit,
    topContentPadding: Dp = 8.dp,
    modifier: Modifier = Modifier
) {
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    val haptic = LocalHapticFeedback.current
    val spec = remember(toolId) { toolId.spec() }
    val cardShape = remember(omniColors.cardCornerRadiusDp) {
        RoundedCornerShape(omniColors.cardCornerRadiusDp.dp)
    }
    val inputFieldShape = remember(omniColors.cardCornerRadiusDp) {
        RoundedCornerShape(resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, ratio = 0.62f, minDp = 8f, maxDp = 18f).dp)
    }
    val primary = MaterialTheme.colorScheme.primary
    val primaryContainer = MaterialTheme.colorScheme.primaryContainer
    var showSaveRecipeDialog by remember(toolId) { mutableStateOf(false) }
    var recipeNameDraft by remember(toolId) { mutableStateOf("") }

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
                OmniCard(
                    shape = cardShape,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp)
                    ) {
                        // Deduplicated compact overview row (title is already pinned in the top bar)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            DomainIconBadge(
                                icon = toolId.icon(),
                                category = toolId.domainCategory(),
                                contentDescription = spec.titleProvider(strings),
                                iconSize = 26.dp
                            )
                            Text(
                                text = spec.descriptionProvider(strings),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f)
                            )
                        }

                        Spacer(modifier = Modifier.height(12.dp))
                        HorizontalDivider(thickness = 0.5.dp, color = omniColors.hairlineDivider)
                        Spacer(modifier = Modifier.height(10.dp))

                        // Equal-width precision architectural supported-format micro-grid (zero capsules)
                        val (inputSpecCells, inputSpecNotes) = remember(spec.supportedInputs) {
                            splitSupportedInputSpecs(spec.supportedInputs)
                        }
                        val specCols = remember(inputSpecCells) { resolveSpecGridColumns(inputSpecCells) }
                        val canFoldSpecs = inputSpecCells.size > specCols
                        var specsExpanded by remember(toolId) { mutableStateOf(false) }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = strings.uiCraft.supportedInputCountHeader(inputSpecCells.size),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (canFoldSpecs) {
                                Text(
                                    text = if (specsExpanded) strings.uiCraft.collapseFormats else strings.uiCraft.expandFormats,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Medium,
                                    color = if (omniColors.isDuotoneTheme) {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    } else {
                                        primary
                                    },
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .clickable {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            specsExpanded = !specsExpanded
                                        }
                                        .padding(horizontal = 4.dp, vertical = 2.dp)
                                )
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
                                    onClick = { onPickFiles(spec.mimeTypes) },
                                    height = 48.dp,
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
                                        maxLines = 1
                                    )
                                }
                                if (spec.isArchivePackWorkspace) {
                                    val folderInteraction = remember { MutableInteractionSource() }
                                    val folderAccent = if (omniColors.isDuotoneTheme) {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    } else {
                                        primary
                                    }
                                    val folderBtnShape = remember(omniColors.cardCornerRadiusDp) {
                                        com.omniformat.app.ui.components.squircleShape(
                                            (omniColors.cardCornerRadiusDp - 6f).coerceIn(10f, 16f)
                                        )
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            onPickFolder()
                                        },
                                        interactionSource = folderInteraction,
                                        shape = folderBtnShape,
                                        border = androidx.compose.foundation.BorderStroke(
                                            width = 0.9.dp,
                                            color = if (omniColors.isDuotoneTheme && omniColors.primaryOutlineColor != androidx.compose.ui.graphics.Color.Transparent) {
                                                omniColors.primaryOutlineColor
                                            } else {
                                                folderAccent.copy(alpha = 0.42f)
                                            }
                                        ),
                                        contentPadding = PaddingValues(horizontal = 10.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(48.dp)
                                            .liquidPressScale(folderInteraction, pressedScaleX = 0.96f, pressedScaleY = 0.94f)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.FolderOpen,
                                            contentDescription = null,
                                            tint = folderAccent,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.width(5.dp))
                                        Text(
                                            text = strings.toolWsPickFolder,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = folderAccent,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 2. Importing banner if staging in progress
            if (isImporting) {
                item(key = "ws_importing") {
                    OmniCard(
                        shape = cardShape,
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

            // 3. Staged Files Header & File List (shown once files are picked)
            if (stagedFiles.isNotEmpty()) {
                item(key = "ws_files_header", contentType = "ws_files_header") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = strings.toolWsSelectedFiles(stagedFiles.size),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onBackground,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            if (spec.isArchivePackWorkspace) {
                                Box(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(primaryContainer)
                                        .border(0.6.dp, primary.copy(alpha = 0.25f), CircleShape)
                                        .clickable {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            onPickFolder()
                                        }
                                        .padding(horizontal = 10.dp, vertical = 6.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.FolderOpen,
                                            contentDescription = null,
                                            tint = primary,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Text(
                                            text = strings.toolWsPickFolder,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = primary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(primaryContainer)
                                    .border(0.6.dp, primary.copy(alpha = 0.25f), CircleShape)
                                    .clickable {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onPickFiles(spec.mimeTypes)
                                    }
                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = OmniBrandIcons.ActionPlus,
                                        contentDescription = null,
                                        tint = primary,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Text(
                                        text = strings.toolWsPickMore,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = primary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            Text(
                                text = strings.toolWsClearFiles,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.error,
                                maxLines = 1,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onClearFiles()
                                    }
                                    .padding(horizontal = 8.dp, vertical = 6.dp)
                            )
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
                        onMoveUp = { onMoveFile(index, index - 1) },
                        onMoveDown = { onMoveFile(index, index + 1) },
                        onRemove = { onRemoveFile(item.id) },
                        modifier = Modifier.animateItem()
                    )
                }
            }

            // 4. Target Format & Quality Parameter Card (or extraction destination info)
            item(key = "ws_config_card") {
                OmniCard(
                    shape = cardShape,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp)
                    ) {
                        if (spec.isArchiveExtractWorkspace) {
                            Text(
                                text = strings.taskExtractTargetLabel,
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary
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
                                OutlinedTextField(
                                    value = archivePassword,
                                    onValueChange = onChangeArchivePassword,
                                    singleLine = true,
                                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                                    label = { Text(strings.archivePasswordLabel) },
                                    placeholder = { Text(strings.archivePasswordHint) },
                                    shape = inputFieldShape,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            if (stagedFiles.size == 1 && (archiveBrowserLoading || archiveEntries.isNotEmpty() || archiveBrowserError != null)) {
                                Spacer(modifier = Modifier.height(14.dp))
                                ArchiveEntryBrowserPanel(
                                    entries = archiveEntries,
                                    selectedPaths = archiveSelectedPaths,
                                    isLoading = archiveBrowserLoading,
                                    errorMessage = archiveBrowserError,
                                    previewResult = archivePreview,
                                    isPreviewLoading = archivePreviewLoading,
                                    onToggleEntry = onToggleArchiveEntry,
                                    onSelectAll = onSelectAllArchiveEntries,
                                    onClearAll = onClearAllArchiveEntries,
                                    onRefresh = onRefreshArchiveEntries,
                                    onPreviewEntry = onPreviewArchiveEntry,
                                    onDismissPreview = onDismissArchivePreview
                                )
                            }
                            Spacer(modifier = Modifier.height(14.dp))
                            Text(
                                text = strings.configCustomNameLabel,
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            OutlinedTextField(
                                value = customOutputName,
                                onValueChange = onChangeCustomOutputName,
                                singleLine = true,
                                placeholder = {
                                    Text(
                                        text = strings.configCustomNameSingleHint,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                shape = inputFieldShape,
                                modifier = Modifier.fillMaxWidth()
                            )
                        } else {
                            val hideScrubTargetGrid = spec.isMetadataScrubWorkspace &&
                                stagedFiles.isNotEmpty() &&
                                stagedFiles.any { it.format.category != com.omniformat.app.domain.model.MediaCategory.IMAGE }
                            val singleFixedTarget = if (!hideScrubTargetGrid && availableTargets.size == 1) {
                                availableTargets.first()
                            } else null
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = strings.configTargetFormat,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    if (singleFixedTarget != null) {
                                        val lockedShape = remember(omniColors.cardCornerRadiusDp) {
                                            com.omniformat.app.ui.components.squircleShape(
                                                resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, ratio = 0.44f, minDp = 7f, maxDp = 12f)
                                            )
                                        }
                                        val lockedMeta = remember(singleFixedTarget, strings) {
                                            com.omniformat.app.ui.components.formatTileMetaFor(singleFixedTarget, strings.uiCraft)
                                        }
                                        val lockedFg = if (omniColors.isDuotoneTheme) {
                                            MaterialTheme.colorScheme.onPrimaryContainer
                                        } else {
                                            primary
                                        }
                                        val lockedBg = if (omniColors.isDuotoneTheme) {
                                            primaryContainer
                                        } else {
                                            primary.copy(alpha = if (omniColors.isDark) 0.16f else 0.10f)
                                        }
                                        Box(
                                            modifier = Modifier
                                                .clip(lockedShape)
                                                .background(lockedBg)
                                                .padding(horizontal = 8.dp, vertical = 3.dp)
                                        ) {
                                            Text(
                                                text = "${lockedMeta.code} · ${lockedMeta.tag}",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = lockedFg,
                                                maxLines = 1
                                            )
                                        }
                                    }
                                }
                                val saveRecipeInteraction = remember { MutableInteractionSource() }
                                val accentColor = if (omniColors.isDuotoneTheme) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    primary
                                }
                                val saveRecipeShape = remember(omniColors.cardCornerRadiusDp) {
                                    com.omniformat.app.ui.components.squircleShape(
                                        resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, ratio = 0.48f, minDp = 8f, maxDp = 14f)
                                    )
                                }
                                val saveRecipeBg = if (omniColors.isDuotoneTheme) {
                                    primaryContainer
                                } else {
                                    primary.copy(alpha = if (omniColors.isDark) 0.18f else 0.11f)
                                }
                                Row(
                                    modifier = Modifier
                                        .liquidPressScale(saveRecipeInteraction, 0.94f, 0.94f)
                                        .clip(saveRecipeShape)
                                        .background(saveRecipeBg)
                                        .clickable(interactionSource = saveRecipeInteraction, indication = null) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            recipeNameDraft = spec.titleProvider(strings).take(28)
                                            showSaveRecipeDialog = true
                                        }
                                        .padding(horizontal = 10.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.BookmarkAdd,
                                        contentDescription = null,
                                        tint = accentColor,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = strings.track2.recipesSaveAction,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = accentColor,
                                        maxLines = 1
                                    )
                                }
                            }
                            if (!hideScrubTargetGrid && singleFixedTarget == null) {
                                Spacer(modifier = Modifier.height(10.dp))

                                FormatTargetSelectorGrid(
                                    availableTargets = availableTargets,
                                    selectedTarget = selectedTarget,
                                    onSelectTarget = onSelectTarget
                                )
                            }

                            if (spec.isOcrWorkspace) {
                                Spacer(modifier = Modifier.height(10.dp))
                                Text(
                                    text = if (selectedTarget == FileFormat.PDF) {
                                        strings.ocr.toolWsOcrSearchablePdfNote
                                    } else {
                                        strings.ocr.toolWsOcrEditableNote
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = when {
                                        selectedTarget != FileFormat.PDF -> MaterialTheme.colorScheme.onSurfaceVariant
                                        omniColors.isDuotoneTheme -> MaterialTheme.colorScheme.onPrimaryContainer
                                        else -> primary
                                    }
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
                                stagedFiles.all { it.format.category == com.omniformat.app.domain.model.MediaCategory.IMAGE } &&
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

                            if (spec.isStitchImageWorkspace) {
                                Spacer(modifier = Modifier.height(18.dp))
                                Text(
                                    text = strings.toolWsStitchDirectionLabel,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(modifier = Modifier.height(10.dp))
                                LiquidGlassCapsuleSelector(
                                    options = StitchOrientation.entries,
                                    selected = stitchOrientation,
                                    labelProvider = {
                                        if (it == StitchOrientation.VERTICAL) strings.stitchVerticalLabel
                                        else strings.stitchHorizontalLabel
                                    },
                                    onSelect = onSelectStitchOrientation
                                )
                            }

                            if (spec.isPdfOrganizeWorkspace) {
                                val firstPdfPath = stagedFiles.firstOrNull()?.cachedPath
                                if (firstPdfPath != null && pdfPagePlan.isNotEmpty()) {
                                    Spacer(modifier = Modifier.height(16.dp))
                                    PdfPageOrganizerPanel(
                                        pdfPath = firstPdfPath,
                                        totalOriginalPages = (pdfPageCount ?: pdfPagePlan.size).coerceAtLeast(pdfPagePlan.size),
                                        pagePlan = pdfPagePlan,
                                        onRotatePage = onRotatePdfPage,
                                        onMovePage = onMovePdfPage,
                                        onDeletePage = onDeletePdfPage,
                                        onRestoreAll = onRestoreAllPdfPages
                                    )
                                }
                            }

                            if (spec.isPdfProtectWorkspace) {
                                Spacer(modifier = Modifier.height(16.dp))
                                PdfProtectOptionsPanel(
                                    unlockMode = pdfUnlockMode,
                                    password = archivePassword,
                                    onSelectUnlockMode = onSelectPdfUnlockMode,
                                    onChangePassword = onChangeArchivePassword
                                )
                            }

                            if (spec.isPdfWatermarkWorkspace || spec.isImageWatermarkWorkspace) {
                                Spacer(modifier = Modifier.height(16.dp))
                                PdfWatermarkOptionsPanel(
                                    options = pdfWatermarkOptions,
                                    onUpdate = onUpdatePdfWatermarkOptions,
                                    showColorPicker = spec.isImageWatermarkWorkspace
                                )
                            }

                            if (spec.isPdfPageNumberWorkspace) {
                                Spacer(modifier = Modifier.height(16.dp))
                                PdfPageNumberOptionsPanel(
                                    format = pdfPageNumberFormat,
                                    position = pdfPageNumberPosition,
                                    fontSizePt = pdfPageNumberFontSize,
                                    marginPt = pdfPageNumberMarginPt,
                                    skipFirstPage = pdfPageNumberSkipFirst,
                                    onSelectFormat = onSelectPdfPageNumberFormat,
                                    onSelectPosition = onSelectPdfPageNumberPosition,
                                    onChangeFontSize = onChangePdfPageNumberFontSize,
                                    onChangeMarginPt = onChangePdfPageNumberMarginPt,
                                    onToggleSkipFirst = onTogglePdfPageNumberSkipFirst
                                )
                            }

                            if (spec.isImageGridWorkspace) {
                                Spacer(modifier = Modifier.height(16.dp))
                                ImageGridOptionsPanel(
                                    mode = imageGridMode,
                                    onSelectMode = onSelectImageGridMode
                                )
                            }

                            if (spec.isScanEnhanceWorkspace) {
                                Spacer(modifier = Modifier.height(16.dp))
                                ScanEnhanceOptionsPanel(
                                    firstFile = stagedFiles.firstOrNull(),
                                    mode = scanEnhanceMode,
                                    contrastBoost = scanContrastBoost,
                                    perspectiveQuad = scanPerspectiveQuad,
                                    targetFormat = selectedTarget,
                                    enableSearchableOcr = enableScannedPdfOcr,
                                    ocrScript = ocrScript,
                                    onSelectMode = onSelectScanEnhanceMode,
                                    onChangeContrastBoost = onChangeScanContrastBoost,
                                    onUpdatePerspectiveQuad = onUpdateScanPerspectiveQuad,
                                    onToggleSearchableOcr = onToggleScannedPdfOcr,
                                    onSelectOcrScript = onSelectOcrScript
                                )
                            }

                            if (spec.isA4LayoutWorkspace) {
                                Spacer(modifier = Modifier.height(16.dp))
                                A4LayoutOptionsPanel(
                                    stagedFiles = stagedFiles,
                                    mode = a4LayoutMode,
                                    marginPreset = a4MarginPreset,
                                    showCutLines = a4ShowCutLines,
                                    watermarkText = a4WatermarkText,
                                    onSelectMode = onSelectA4LayoutMode,
                                    onSelectMarginPreset = onSelectA4MarginPreset,
                                    onToggleCutLines = onToggleA4ShowCutLines,
                                    onChangeWatermarkText = onChangeA4WatermarkText
                                )
                            }

                            if (spec.isPdfSignWorkspace) {
                                Spacer(modifier = Modifier.height(16.dp))
                                PdfSignOptionsPanel(
                                    pdfPath = stagedFiles.firstOrNull()?.cachedPath,
                                    pageCount = (pdfPageCount ?: 1).coerceAtLeast(1),
                                    pageIndex = pdfSignPageIndex,
                                    scope = pdfSignPageScope,
                                    signatureImagePath = pdfSignImagePath,
                                    savedSignatures = savedSignatures,
                                    dateFormat = pdfSignDateFormat,
                                    centerXRatio = pdfSignCenterXRatio,
                                    centerYRatio = pdfSignCenterYRatio,
                                    widthRatio = pdfSignWidthRatio,
                                    onChangePageIndex = onChangePdfSignPageIndex,
                                    onSelectScope = onSelectPdfSignScope,
                                    onSelectDateFormat = onSelectPdfSignDateFormat,
                                    onUpdatePlacement = onUpdatePdfSignPlacement,
                                    onChangeWidthRatio = onChangePdfSignWidthRatio,
                                    onSignatureSaved = onPdfSignImageSaved,
                                    onSelectSavedSignature = onSelectSavedSignature,
                                    onDeleteSavedSignature = onDeleteSavedSignature,
                                    onPickSignaturePhoto = onPickSignaturePhoto
                                )
                            }

                            if (spec.isPrivacyRedactWorkspace) {
                                Spacer(modifier = Modifier.height(16.dp))
                                PrivacyRedactOptionsPanel(
                                    stagedFile = stagedFiles.firstOrNull(),
                                    pageCount = (pdfPageCount ?: 1).coerceAtLeast(1),
                                    pageIndex = redactionPageIndex,
                                    style = redactionStyle,
                                    toolMode = redactionToolMode,
                                    brushWidthRatio = redactionBrushWidth,
                                    ops = redactionOps,
                                    onChangePageIndex = onChangeRedactionPageIndex,
                                    onSelectStyle = onSelectRedactionStyle,
                                    onSelectToolMode = onSelectRedactionToolMode,
                                    onSelectBrushWidth = onSelectRedactionBrushWidth,
                                    onAddBox = onAddRedactionBox,
                                    onAddStroke = onAddRedactionStroke,
                                    onUndoOp = onUndoRedactionOp,
                                    onClearPageOps = onClearRedactionPageOps
                                )
                            }

                            if (spec.isMetadataScrubWorkspace) {
                                Spacer(modifier = Modifier.height(14.dp))
                                MetadataScrubScopeCard(
                                    reports = privacyReports,
                                    isInspecting = privacyInspecting,
                                    showPreserveOriginalNote = hideScrubTargetGrid
                                )
                            }

                            if (spec.isMediaTrimWorkspace) {
                                Spacer(modifier = Modifier.height(16.dp))
                                MediaTrimOptionsPanel(
                                    durationMs = mediaDurationMs,
                                    startMs = mediaTrimStartMs,
                                    endMs = mediaTrimEndMs,
                                    accurateMode = mediaTrimAccurate,
                                    onChangeRange = onChangeMediaTrimRange,
                                    onSelectAccurate = onSelectMediaTrimAccurate
                                )
                            }

                            val showAnimatedExportTuning = toolId == ToolWorkspaceId.WORKFLOW_VIDEO_GIF ||
                                (selectedTarget in setOf(FileFormat.GIF, FileFormat.APNG, FileFormat.WEBP) &&
                                    (toolId == ToolWorkspaceId.CATEGORY_VIDEO ||
                                        stagedFiles.any { it.format.category == MediaCategory.VIDEO }))
                            if (showAnimatedExportTuning) {
                                Spacer(modifier = Modifier.height(16.dp))
                                AnimatedExportOptionsPanel(
                                    fps = animatedFps,
                                    maxWidth = animatedMaxWidth,
                                    onChangeFps = onChangeAnimatedFps,
                                    onChangeMaxWidth = onChangeAnimatedMaxWidth
                                )
                            }

                            val showMediaSpeedVolume = (toolId == ToolWorkspaceId.CATEGORY_AUDIO ||
                                toolId == ToolWorkspaceId.CATEGORY_VIDEO ||
                                toolId == ToolWorkspaceId.WORKFLOW_EXTRACT_AUDIO ||
                                spec.isMediaTrimWorkspace) &&
                                (selectedTarget?.category == MediaCategory.AUDIO ||
                                    selectedTarget?.category == MediaCategory.VIDEO)
                            val showAudioEnhancements = toolId == ToolWorkspaceId.CATEGORY_AUDIO ||
                                toolId == ToolWorkspaceId.WORKFLOW_EXTRACT_AUDIO ||
                                spec.isMediaTrimWorkspace
                            if (showMediaSpeedVolume) {
                                Spacer(modifier = Modifier.height(16.dp))
                                MediaSpeedVolumePanel(
                                    speed = mediaSpeed,
                                    volumePercent = mediaVolumePercent,
                                    onChangeSpeed = onChangeMediaSpeed,
                                    onChangeVolume = onChangeMediaVolume,
                                    showAudioEnhancements = showAudioEnhancements,
                                    showAudioDenoise = true,
                                    fadeInSec = audioFadeInSec,
                                    fadeOutSec = audioFadeOutSec,
                                    normalizeLoudness = audioNormalizeLoudness,
                                    audioDenoise = audioDenoise,
                                    onChangeFadeIn = onChangeAudioFadeIn,
                                    onChangeFadeOut = onChangeAudioFadeOut,
                                    onToggleNormalizeLoudness = onToggleAudioNormalizeLoudness,
                                    onToggleAudioDenoise = onToggleAudioDenoise
                                )
                            }

                            val showVideoTransform = (toolId == ToolWorkspaceId.CATEGORY_VIDEO ||
                                toolId == ToolWorkspaceId.WORKFLOW_VIDEO_COMPRESS ||
                                spec.isMediaTrimWorkspace) &&
                                selectedTarget?.category == MediaCategory.VIDEO
                            if (showVideoTransform) {
                                Spacer(modifier = Modifier.height(14.dp))
                                com.omniformat.app.ui.components.VideoTransformOptionsPanel(
                                    rotation = videoRotation,
                                    cropAspect = videoCropAspect,
                                    onSelectRotation = onSelectVideoRotation,
                                    onSelectCropAspect = onSelectVideoCropAspect
                                )
                            }

                            if (spec.isMediaConcatWorkspace) {
                                Spacer(modifier = Modifier.height(10.dp))
                                Text(
                                    text = if (stagedFiles.size < 2) {
                                        strings.track1.mediaConcatNeedTwoHint
                                    } else {
                                        strings.track1.mediaConcatHint
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (stagedFiles.size < 2) {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    } else {
                                        primary
                                    }
                                )
                            }

                            if (spec.isPdfSplitWorkspace) {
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
                                    if (pdfPageCount != null) {
                                        Text(
                                            text = strings.toolWsPdfPageCountBadge(pdfPageCount),
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = primary
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(10.dp))
                                LiquidGlassCapsuleSelector(
                                    options = listOf(false, true),
                                    selected = pdfSplitByChunks,
                                    labelProvider = { byChunks ->
                                        if (byChunks) strings.toolWsPdfSplitModeChunks
                                        else strings.toolWsPdfSplitModeRange
                                    },
                                    onSelect = onSelectPdfSplitMode
                                )
                                Spacer(modifier = Modifier.height(12.dp))
                                if (!pdfSplitByChunks) {
                                    OutlinedTextField(
                                        value = pdfSplitRange,
                                        onValueChange = onChangePdfSplitRange,
                                        singleLine = true,
                                        label = { Text(strings.toolWsPdfSplitRangeLabel) },
                                        placeholder = { Text("1-3, 5") },
                                        shape = inputFieldShape,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                } else {
                                    var chunkDraft by remember(pdfSplitChunkSize) {
                                        mutableStateOf(pdfSplitChunkSize.toString())
                                    }
                                    OutlinedTextField(
                                        value = chunkDraft,
                                        onValueChange = { raw ->
                                            val digits = raw.filter { it.isDigit() }.take(3)
                                            chunkDraft = digits
                                            digits.toIntOrNull()?.let { parsed ->
                                                onChangePdfSplitChunkSize(parsed.coerceIn(1, 500))
                                            }
                                        },
                                        singleLine = true,
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                        label = { Text(strings.toolWsPdfSplitChunkLabel) },
                                        placeholder = { Text("1") },
                                        shape = inputFieldShape,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            }

                            if (toolId == ToolWorkspaceId.WORKFLOW_VIDEO_COMPRESS) {
                                Spacer(modifier = Modifier.height(16.dp))
                                Text(
                                    text = strings.videoCompressModeLabel,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(modifier = Modifier.height(10.dp))
                                val byTargetSize = videoTargetSizeMb > 0f
                                LiquidGlassCapsuleSelector(
                                    options = listOf(false, true),
                                    selected = byTargetSize,
                                    labelProvider = { isSizeMode ->
                                        if (isSizeMode) strings.videoCompressModeTargetSize
                                        else strings.videoCompressModeResolution
                                    },
                                    onSelect = { isSizeMode ->
                                        if (isSizeMode && videoTargetSizeMb <= 0f) {
                                            onChangeVideoTargetSizeMb(10f)
                                        } else if (!isSizeMode && videoTargetSizeMb > 0f) {
                                            onChangeVideoTargetSizeMb(0f)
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
                                                selected = videoTargetHeight == h,
                                                onClick = { onSelectVideoTargetHeight(h) },
                                                compact = true,
                                                minHeight = 44.dp,
                                                titleFontSizeSp = 13f,
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                    }
                                } else {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        listOf(5f to "5 MB", 10f to "10 MB", 25f to "25 MB", 50f to "50 MB").forEach { (mb, label) ->
                                            val selected = kotlin.math.abs(videoTargetSizeMb - mb) < 0.05f
                                            OmniSelectableTile(
                                                title = label,
                                                selected = selected,
                                                onClick = { onChangeVideoTargetSizeMb(mb) },
                                                compact = true,
                                                minHeight = 44.dp,
                                                titleFontSizeSp = 12f,
                                                horizontalPaddingOverride = 4.dp,
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(10.dp))
                                    var sizeDraft by remember {
                                        val formatted = if (videoTargetSizeMb % 1f == 0f) {
                                            videoTargetSizeMb.toInt().toString()
                                        } else {
                                            videoTargetSizeMb.toString()
                                        }
                                        mutableStateOf(formatted)
                                    }
                                    androidx.compose.runtime.LaunchedEffect(videoTargetSizeMb) {
                                        val currentParsed = sizeDraft.toFloatOrNull()
                                        if (currentParsed == null || kotlin.math.abs(currentParsed - videoTargetSizeMb) >= 0.01f) {
                                            sizeDraft = if (videoTargetSizeMb % 1f == 0f) {
                                                videoTargetSizeMb.toInt().toString()
                                            } else {
                                                videoTargetSizeMb.toString()
                                            }
                                        }
                                    }
                                    OutlinedTextField(
                                        value = sizeDraft,
                                        onValueChange = { raw ->
                                            val cleaned = raw.filter { it.isDigit() || it == '.' }.take(6)
                                            sizeDraft = cleaned
                                            cleaned.toFloatOrNull()?.let { parsed ->
                                                if (parsed >= 0.2f) {
                                                    onChangeVideoTargetSizeMb(parsed.coerceIn(0.2f, 4096f))
                                                }
                                            }
                                        },
                                        singleLine = true,
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                        label = { Text(strings.videoTargetSizeMbLabel) },
                                        placeholder = { Text(strings.videoTargetSizeMbHint) },
                                        suffix = { Text("MB") },
                                        shape = inputFieldShape,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            }

                            if (spec.isVideoSubtitleWorkspace) {
                                val hasVideo = stagedFiles.any {
                                    it.format.category == com.omniformat.app.domain.model.MediaCategory.VIDEO
                                }
                                val hasSub = stagedFiles.any {
                                    it.format.category == com.omniformat.app.domain.model.MediaCategory.SUBTITLE
                                }
                                Spacer(modifier = Modifier.height(12.dp))
                                when {
                                    hasVideo && hasSub -> {
                                        Text(
                                            text = strings.videoSubtitleMergeHint,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = primary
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
                                            selected = videoSubtitleBurnIn,
                                            labelProvider = { burnIn ->
                                                if (burnIn) strings.videoSubtitleBurnIn
                                                else strings.videoSubtitleSoftMux
                                            },
                                            onSelect = onSelectVideoSubtitleBurnIn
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
                                            color = MaterialTheme.colorScheme.error
                                        )
                                    }
                                }
                            }

                            val showImageSlider = spec.supportsImageEditOptions &&
                                stagedFiles.none { it.format == FileFormat.LIVP } &&
                                !(stagedFiles.size > 1 && selectedTarget == FileFormat.PDF) &&
                                selectedTarget?.category != com.omniformat.app.domain.model.MediaCategory.ARCHIVE &&
                                selectedTarget != FileFormat.GIF &&
                                selectedTarget != FileFormat.APNG
                            if (showImageSlider) {
                                Spacer(modifier = Modifier.height(18.dp))
                                ImageEditOptionsPanel(
                                    options = imageEditOptions,
                                    onUpdate = onUpdateImageEditOptions,
                                    selectedTarget = selectedTarget,
                                    showQualitySlider = selectedTarget == null ||
                                        selectedTarget == FileFormat.JPG ||
                                        selectedTarget == FileFormat.WEBP ||
                                        selectedTarget == FileFormat.HEIC ||
                                        selectedTarget == FileFormat.PDF
                                )
                            }

                            val showStandaloneLongPdfSwitch = !showImageSlider &&
                                selectedTarget == FileFormat.PDF &&
                                (toolId == ToolWorkspaceId.WORKFLOW_MERGE_PDF ||
                                    (toolId == ToolWorkspaceId.CATEGORY_IMAGE && stagedFiles.size > 1))
                            if (showStandaloneLongPdfSwitch) {
                                Spacer(modifier = Modifier.height(16.dp))
                                com.omniformat.app.ui.components.LongImagePdfSplitSwitchRow(
                                    checked = imageEditOptions.splitLongImageToA4Pages,
                                    onCheckedChange = { checked ->
                                        onUpdateImageEditOptions { it.copy(splitLongImageToA4Pages = checked) }
                                    }
                                )
                            }

                            val showArchivePassword = when {
                                spec.isArchiveExtractWorkspace ->
                                    stagedFiles.isEmpty() || stagedFiles.any {
                                        it.format == FileFormat.ZIP || it.format == FileFormat.SEVEN_Z
                                    }
                                spec.isArchivePackWorkspace ->
                                    selectedTarget == FileFormat.ZIP ||
                                        stagedFiles.any {
                                            it.format == FileFormat.ZIP || it.format == FileFormat.SEVEN_Z
                                        }
                                else -> false
                            }
                            if (showArchivePassword) {
                                Spacer(modifier = Modifier.height(14.dp))
                                OutlinedTextField(
                                    value = archivePassword,
                                    onValueChange = onChangeArchivePassword,
                                    singleLine = true,
                                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                                    label = { Text(strings.archivePasswordLabel) },
                                    placeholder = { Text(strings.archivePasswordHint) },
                                    supportingText = if (spec.isArchivePackWorkspace && selectedTarget == FileFormat.ZIP && archivePassword.isNotBlank()) {
                                        {
                                            Text(
                                                text = strings.routeC.archiveAes256Badge,
                                                color = if (omniColors.isDuotoneTheme) MaterialTheme.colorScheme.onPrimaryContainer else primary,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        }
                                    } else null,
                                    shape = inputFieldShape,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }

                            if (spec.isOcrWorkspace) {
                                Spacer(modifier = Modifier.height(16.dp))
                                OcrScriptSelectorRow(
                                    selected = ocrScript,
                                    onSelect = onSelectOcrScript
                                )
                            }

                            val showScannedPdfOcrSwitch = !spec.isOcrWorkspace &&
                                selectedTarget in PDF_OCR_ELIGIBLE_TARGETS &&
                                (toolId == ToolWorkspaceId.WORKFLOW_PDF_TEXT ||
                                    stagedFiles.any { it.format == FileFormat.PDF })
                            if (showScannedPdfOcrSwitch) {
                                Spacer(modifier = Modifier.height(16.dp))
                                ScannedPdfOcrSwitchRow(
                                    checked = enableScannedPdfOcr,
                                    onCheckedChange = onToggleScannedPdfOcr
                                )
                                if (enableScannedPdfOcr) {
                                    Spacer(modifier = Modifier.height(10.dp))
                                    OcrScriptSelectorRow(
                                        selected = ocrScript,
                                        onSelect = onSelectOcrScript
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(18.dp))

                            val singleNameFlow = stagedFiles.size <= 1 ||
                                (spec.supportsImageReordering && (!spec.isScanEnhanceWorkspace || selectedTarget == FileFormat.PDF)) ||
                                (spec.isArchivePackWorkspace && stagedFiles.size > 1) ||
                                (selectedTarget == FileFormat.PDF &&
                                    stagedFiles.all { it.format.category == com.omniformat.app.domain.model.MediaCategory.IMAGE })
                            Text(
                                text = strings.configCustomNameLabel,
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            OutlinedTextField(
                                value = customOutputName,
                                onValueChange = onChangeCustomOutputName,
                                singleLine = true,
                                placeholder = {
                                    Text(
                                        text = if (singleNameFlow) {
                                            strings.configCustomNameSingleHint
                                        } else {
                                            strings.workflowExtras.batchTemplateHint
                                        },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                shape = inputFieldShape,
                                modifier = Modifier.fillMaxWidth()
                            )
                            val previewTarget = selectedTarget ?: stagedFiles.firstOrNull()?.format
                            if (!singleNameFlow && stagedFiles.size > 1 && previewTarget != null) {
                                Spacer(modifier = Modifier.height(8.dp))
                                BatchNameTemplateBar(
                                    template = customOutputName,
                                    sampleDisplayName = stagedFiles.first().displayName,
                                    targetFormat = previewTarget,
                                    totalCount = stagedFiles.size,
                                    isExtractArchive = spec.isArchiveExtractWorkspace,
                                    onTemplateChange = onChangeCustomOutputName
                                )
                            }

                            val isLosslessWorkflow = toolId == ToolWorkspaceId.WORKFLOW_PDF_MERGE ||
                                spec.isPdfSplitWorkspace ||
                                spec.isPdfOrganizeWorkspace ||
                                spec.isPdfProtectWorkspace ||
                                spec.isPdfWatermarkWorkspace ||
                                spec.isPdfPageNumberWorkspace ||
                                spec.isPdfSignWorkspace ||
                                spec.isMetadataScrubWorkspace ||
                                toolId == ToolWorkspaceId.WORKFLOW_VIDEO_MUTE ||
                                toolId == ToolWorkspaceId.WORKFLOW_LIVE_PHOTO ||
                                (toolId == ToolWorkspaceId.WORKFLOW_VIDEO_COMPRESS && videoTargetSizeMb > 0f)
                            val isOcrTextExport = spec.isOcrWorkspace && selectedTarget != FileFormat.PDF
                            val isSoftMuxSub = spec.isVideoSubtitleWorkspace &&
                                !videoSubtitleBurnIn &&
                                selectedTarget?.category == com.omniformat.app.domain.model.MediaCategory.VIDEO
                            val isFastLosslessTrim = spec.isMediaTrimWorkspace &&
                                !mediaTrimAccurate &&
                                kotlin.math.abs(mediaSpeed - 1.0f) < 0.01f &&
                                mediaVolumePercent == 100 &&
                                audioFadeInSec < 0.05f &&
                                audioFadeOutSec < 0.05f &&
                                !audioNormalizeLoudness &&
                                !audioDenoise &&
                                videoRotation == com.omniformat.app.domain.model.VideoRotationOption.NONE &&
                                videoCropAspect == com.omniformat.app.domain.model.VideoCropAspect.NONE &&
                                (stagedFiles.isEmpty() || stagedFiles.firstOrNull()?.format == selectedTarget)
                            val qualityUiMode = when {
                                isLosslessWorkflow || isSoftMuxSub || isOcrTextExport || isFastLosslessTrim ->
                                    com.omniformat.app.ui.components.QualityUiMode.HIDDEN
                                else -> resolveQualityUiMode(
                                    selectedTarget = selectedTarget,
                                    isExtractArchive = spec.isArchiveExtractWorkspace,
                                    hasImageSlider = showImageSlider
                                )
                            }
                            QualityPresetSection(
                                mode = qualityUiMode,
                                selectedQuality = selectedQuality,
                                onSelectQuality = onSelectQuality
                            )
                        }
                    }
                }
            }
        }

        // Bottom Sticky Action Bar with soft translucent top rim separation
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    if (omniColors.isDark) {
                        omniColors.cardBackground.copy(alpha = 0.92f)
                    } else {
                        MaterialTheme.colorScheme.background.copy(alpha = 0.96f)
                    }
                )
        ) {
            HorizontalDivider(thickness = 0.65.dp, color = omniColors.hairlineDivider)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 12.dp)
            ) {
                val actionText = when {
                    spec.isScanEnhanceWorkspace && selectedTarget != null ->
                        strings.routeB.scanAction(selectedTarget.label, stagedFiles.size)
                    spec.isA4LayoutWorkspace && selectedTarget != null ->
                        strings.routeB.a4Action(selectedTarget.label, stagedFiles.size)
                    spec.isPdfSignWorkspace -> strings.routeB.signAction
                    spec.isPrivacyRedactWorkspace && selectedTarget != null ->
                        strings.routeC.redactAction(selectedTarget.label, redactionOps.size)
                    spec.isMetadataScrubWorkspace -> strings.routeC.scrubAction(stagedFiles.size)
                    spec.isOcrWorkspace && selectedTarget != null ->
                        strings.ocr.toolWsOcrAction(selectedTarget.label, stagedFiles.size)
                    spec.isArchiveExtractWorkspace &&
                        stagedFiles.size == 1 &&
                        archiveEntries.isNotEmpty() &&
                        archiveSelectedPaths.size < archiveEntries.size ->
                        strings.routeC.archiveExtractSelectedAction(archiveSelectedPaths.size)
                    spec.isArchiveExtractWorkspace -> strings.toolWsExtractActionCount(stagedFiles.size)
                    spec.isStitchImageWorkspace -> strings.toolWsStitchAction(stagedFiles.size)
                    toolId == ToolWorkspaceId.WORKFLOW_PDF_MERGE -> strings.toolWsPdfMergeAction(stagedFiles.size)
                    spec.isPdfSplitWorkspace -> strings.toolWsPdfSplitAction
                    spec.isPdfOrganizeWorkspace -> strings.track1.pdfOrganizeAction(pdfPagePlan.size.coerceAtLeast(1))
                    spec.isPdfProtectWorkspace -> if (pdfUnlockMode) strings.track1.pdfProtectUnlockAction else strings.track1.pdfProtectEncryptAction
                    spec.isPdfWatermarkWorkspace -> strings.track1.pdfWatermarkAction
                    spec.isPdfPageNumberWorkspace -> strings.mediaExtras.pdfPageNumAction(stagedFiles.size)
                    spec.isImageWatermarkWorkspace && selectedTarget != null ->
                        strings.mediaExtras.imageWatermarkAction(selectedTarget.label, stagedFiles.size)
                    spec.isImageGridWorkspace ->
                        strings.mediaExtras.imageGridAction(imageGridMode.tileCount, stagedFiles.size)
                    spec.isMediaTrimWorkspace -> strings.track1.mediaTrimAction
                    spec.isMediaConcatWorkspace -> strings.track1.mediaConcatAction(stagedFiles.size)
                    toolId == ToolWorkspaceId.WORKFLOW_PDF_LONG_IMAGE -> strings.toolWsPdfLongImgAction
                    spec.supportsImageReordering -> strings.toolWsMergePdfAction(stagedFiles.size)
                    selectedTarget != null -> strings.uiCraft.startActionWithFormat(selectedTarget.label, stagedFiles.size)
                    else -> strings.toolWsStartActionCount(stagedFiles.size)
                }
                val hasRequiredVideoForSub = !spec.isVideoSubtitleWorkspace ||
                    stagedFiles.any { it.format.category == com.omniformat.app.domain.model.MediaCategory.VIDEO }
                val hasRequiredOrganizePages = !spec.isPdfOrganizeWorkspace || pdfPagePlan.isNotEmpty()
                val hasRequiredProtectPwd = !spec.isPdfProtectWorkspace || pdfUnlockMode || archivePassword.isNotBlank()
                val hasRequiredTrimRange = !spec.isMediaTrimWorkspace ||
                    mediaDurationMs <= 0L ||
                    mediaTrimEndMs > mediaTrimStartMs
                val canStart = stagedFiles.size >= spec.minFileCount &&
                    selectedTarget != null &&
                    hasRequiredVideoForSub &&
                    hasRequiredOrganizePages &&
                    hasRequiredProtectPwd &&
                    hasRequiredTrimRange &&
                    !isImporting

                OmniPrimaryButton(
                    onClick = onStartConversion,
                    enabled = canStart,
                    height = 52.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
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

    if (showSaveRecipeDialog) {
        AlertDialog(
            onDismissRequest = { showSaveRecipeDialog = false },
            containerColor = omniColors.sheetCardBackground,
            shape = com.omniformat.app.ui.components.squircleShape(omniColors.cardCornerRadiusDp),
            title = { Text(strings.track2.recipesDialogTitle) },
            text = {
                OutlinedTextField(
                    value = recipeNameDraft,
                    onValueChange = { recipeNameDraft = it.take(28) },
                    singleLine = true,
                    label = { Text(strings.track2.recipesNameLabel) },
                    placeholder = { Text(strings.track2.recipesNameHint) },
                    shape = inputFieldShape,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    enabled = recipeNameDraft.trim().isNotEmpty(),
                    onClick = {
                        onSaveAsRecipe(recipeNameDraft.trim())
                        showSaveRecipeDialog = false
                    }
                ) {
                    Text(strings.settingsSaveAction)
                }
            },
            dismissButton = {
                TextButton(onClick = { showSaveRecipeDialog = false }) {
                    Text(strings.customColorCancel)
                }
            }
        )
    }
}

@Composable
private fun StagedWorkspaceFileCard(
    item: ImportedFileItem,
    index: Int,
    totalCount: Int,
    showImageThumbnail: Boolean,
    supportsReordering: Boolean,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier
) {
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    val haptic = LocalHapticFeedback.current
    val primary = MaterialTheme.colorScheme.primary
    val primaryContainer = MaterialTheme.colorScheme.primaryContainer
    val cardShape = remember(omniColors.cardCornerRadiusDp) {
        RoundedCornerShape((omniColors.cardCornerRadiusDp - 2f).coerceAtLeast(14f).dp)
    }

    OmniCard(
        shape = cardShape,
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (showImageThumbnail) {
                val isPdfItem = item.format == FileFormat.PDF
                val cachedThumb = remember(item.cachedPath, isPdfItem) {
                    if (isPdfItem) null else item.cachedPath?.let { WorkspaceThumbnailCache.get(it) }
                }
                val thumb by produceState<ImageBitmap?>(initialValue = cachedThumb, key1 = item.cachedPath, key2 = isPdfItem) {
                    if (isPdfItem || value != null) return@produceState
                    val path = item.cachedPath
                    value = if (path != null && !WorkspaceThumbnailCache.isFailed(path)) {
                        decodeThumbnailCached(path, targetSizePx = 160)
                    } else null
                }
                val thumbShape = remember(omniColors.cardCornerRadiusDp) {
                    RoundedCornerShape(resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, ratio = 0.56f, minDp = 8f, maxDp = 16f).dp)
                }
                Box(
                    modifier = Modifier
                        .size(54.dp)
                        .clip(thumbShape)
                        .background(omniColors.secondaryCardBackground)
                        .border(0.6.dp, omniColors.hairlineDivider, thumbShape),
                    contentAlignment = Alignment.Center
                ) {
                    val bitmap = thumb
                    if (bitmap != null) {
                        Image(
                            bitmap = bitmap,
                            contentDescription = item.displayName,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Icon(
                            imageVector = if (isPdfItem) OmniBrandIcons.DocumentSheet else OmniBrandIcons.ImageFocus,
                            contentDescription = null,
                            tint = primary,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Surface(
                        color = primary,
                        shape = RoundedCornerShape(bottomEnd = 8.dp),
                        modifier = Modifier.align(Alignment.TopStart)
                    ) {
                        Text(
                            text = "${index + 1}",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                        )
                    }
                }
            } else {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(primaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = item.format.label.take(4),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = primary,
                        maxLines = 1
                    )
                }
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.displayName,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "${item.format.label} · ${item.sizeFormatted}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }

            if (supportsReordering) {
                IconButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onMoveUp()
                    },
                    enabled = index > 0,
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        imageVector = OmniBrandIcons.ActionArrowUp,
                        contentDescription = strings.toolWsMoveUpDesc,
                        tint = if (index > 0) primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f),
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onMoveDown()
                    },
                    enabled = index < totalCount - 1,
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        imageVector = OmniBrandIcons.ActionArrowDown,
                        contentDescription = strings.toolWsMoveDownDesc,
                        tint = if (index < totalCount - 1) primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f),
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            IconButton(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onRemove()
                },
                modifier = Modifier.size(32.dp)
            ) {
                Icon(
                    imageVector = OmniBrandIcons.ActionClose,
                    contentDescription = strings.toolWsRemoveFileDesc,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

internal object WorkspaceThumbnailCache {
    // 8 MB in-memory LRU cache keyed by path so scrolling/reordering staged images is 0-latency.
    private val cache = object : LruCache<String, ImageBitmap>(8 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap): Int {
            val bytes = value.width.toLong() * value.height.toLong() * 4L
            return (bytes / 1024L).toInt().coerceAtLeast(1)
        }
    }
    private val failedPaths = java.util.Collections.synchronizedSet(HashSet<String>())

    fun get(path: String): ImageBitmap? = cache.get(path)

    fun put(path: String, bitmap: ImageBitmap) {
        failedPaths.remove(path)
        cache.put(path, bitmap)
    }

    fun markFailed(path: String) {
        if (failedPaths.size > 512) failedPaths.clear()
        failedPaths.add(path)
    }

    fun isFailed(path: String): Boolean = path in failedPaths

    fun evict(paths: Collection<String>) {
        paths.forEach { p ->
            cache.remove(p)
            failedPaths.remove(p)
        }
    }

    fun clear() {
        cache.evictAll()
        failedPaths.clear()
    }
}

private suspend fun decodeThumbnailCached(path: String, targetSizePx: Int): ImageBitmap? {
    WorkspaceThumbnailCache.get(path)?.let { return it }
    if (WorkspaceThumbnailCache.isFailed(path)) return null
    return withContext(Dispatchers.IO) {
        val decoded = runCatching {
            val file = File(path)
            if (!file.exists()) return@runCatching null
            // ImageDecoder (API 28+) automatically applies EXIF orientation and supports HEIC/WebP/PNG/JPG.
            val source = ImageDecoder.createSource(file)
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val w = info.size.width
                val h = info.size.height
                val longest = maxOf(w, h)
                if (longest > targetSizePx && longest > 0) {
                    val ratio = targetSizePx.toFloat() / longest.toFloat()
                    decoder.setTargetSize(
                        (w * ratio).roundToInt().coerceAtLeast(1),
                        (h * ratio).roundToInt().coerceAtLeast(1)
                    )
                }
            }.asImageBitmap()
        }.getOrNull() ?: runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, bounds)
            val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
            if (maxDim <= 0) return@runCatching null
            var sample = 1
            while (maxDim / (sample * 2) >= targetSizePx) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            BitmapFactory.decodeFile(path, opts)?.asImageBitmap()
        }.getOrNull()
        if (decoded != null) {
            WorkspaceThumbnailCache.put(path, decoded)
        } else {
            WorkspaceThumbnailCache.markFailed(path)
        }
        decoded
    }
}
