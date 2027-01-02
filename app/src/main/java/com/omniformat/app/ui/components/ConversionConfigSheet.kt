package com.omniformat.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.omniformat.app.data.io.UriCacheRepository
import com.omniformat.app.domain.model.AppDistribution
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.ImageCropAspect
import com.omniformat.app.domain.model.ImageEditOptions
import com.omniformat.app.domain.model.ImageRotationOption
import com.omniformat.app.domain.model.ImageScaleMode
import com.omniformat.app.domain.model.ImportedFileItem
import com.omniformat.app.domain.model.MediaCategory
import com.omniformat.app.domain.model.QualityPreset
import com.omniformat.app.ui.theme.LocalOmniColors
import com.omniformat.app.ui.theme.LocalOmniStrings
import kotlin.math.roundToInt

val PDF_OCR_ELIGIBLE_TARGETS: Set<FileFormat> = setOf(
    FileFormat.DOCX,
    FileFormat.XLSX,
    FileFormat.TXT,
    FileFormat.MARKDOWN,
    FileFormat.HTML,
    FileFormat.EPUB
)

@Composable
fun ScannedPdfOcrSwitchRow(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    if (!AppDistribution.hasOfflineOcr) return
    val strings = LocalOmniStrings.current
    val omniColors = LocalOmniColors.current
    val haptic = LocalHapticFeedback.current
    val shape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, ratio = 0.62f, minDp = 8f, maxDp = 16f))
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(omniColors.secondaryCardBackground.copy(alpha = if (omniColors.isDark) 0.56f else 0.60f))
            .border(0.65.dp, omniColors.hairlineDivider, shape)
            .toggleable(
                value = checked,
                role = Role.Switch
            ) { next ->
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onCheckedChange(next)
            }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp)
        ) {
            Text(
                text = strings.ocr.scannedPdfOcrSwitchTitle,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = strings.ocr.scannedPdfOcrSwitchSubtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        LiquidGlassSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            decorativeOnly = true
        )
    }
}

/**
 * 3-column equal-width offline OCR script selector (CN/EN, JP/EN, KR/EN).
 * Strictly non-capsule, concentric corner radius, Duotone-safe.
 */
@Composable
fun OcrScriptSelectorRow(
    selected: com.omniformat.app.domain.model.OcrScript,
    onSelect: (com.omniformat.app.domain.model.OcrScript) -> Unit,
    modifier: Modifier = Modifier
) {
    if (!AppDistribution.hasOfflineOcr) return
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    val haptic = LocalHapticFeedback.current
    val tileShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(
            resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, ratio = 0.56f, minDp = 8f, maxDp = 16f)
        )
    }
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = strings.ocr.ocrScriptLabel,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            com.omniformat.app.domain.model.OcrScript.entries.forEach { script ->
                val isSelected = script == selected
                OmniSelectableTile(
                    title = strings.ocrScriptLabel(script),
                    selected = isSelected,
                    onClick = { if (!isSelected) onSelect(script) },
                    compact = true,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

/**
 * 4-column equal-width batch output filename template token picker (`{name}`, `{index}`, `{date}`, `{ext}`)
 * with a live preview of the first resolved output filename.
 */
@Composable
fun BatchNameTemplateBar(
    template: String,
    sampleDisplayName: String,
    targetFormat: FileFormat,
    totalCount: Int,
    isExtractArchive: Boolean = false,
    onTemplateChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    val haptic = LocalHapticFeedback.current
    val tileShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(
            resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, ratio = 0.50f, minDp = 7f, maxDp = 14f)
        )
    }
    val tokens = remember(strings) {
        listOf(
            com.omniformat.app.domain.model.OutputNameTemplate.TOKEN_NAME to strings.workflowExtras.batchTemplateTokenName,
            com.omniformat.app.domain.model.OutputNameTemplate.TOKEN_INDEX to strings.workflowExtras.batchTemplateTokenIndex,
            com.omniformat.app.domain.model.OutputNameTemplate.TOKEN_DATE to strings.workflowExtras.batchTemplateTokenDate,
            com.omniformat.app.domain.model.OutputNameTemplate.TOKEN_EXT to strings.workflowExtras.batchTemplateTokenExt
        )
    }
    val previewName = remember(template, sampleDisplayName, targetFormat, totalCount, isExtractArchive) {
        com.omniformat.app.domain.model.OutputNameTemplate.previewFirstOutput(
            templateOrCustomName = template,
            firstDisplayName = sampleDisplayName,
            targetFormat = targetFormat,
            totalCount = totalCount,
            isExtractArchive = isExtractArchive
        )
    }
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            tokens.forEach { (token, label) ->
                val isUsed = template.contains(token, ignoreCase = true)
                val bg = if (isUsed) {
                    omniColors.accentContainer
                } else {
                    omniColors.secondaryCardBackground.copy(alpha = 0.72f)
                }
                val fg = if (isUsed) {
                    omniColors.accentInk
                } else {
                    MaterialTheme.colorScheme.onSurface
                }
                val border = if (isUsed) {
                    omniColors.accentOutline
                } else {
                    omniColors.hairlineDivider
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .omniMinTouchTarget()
                        .clip(tileShape)
                        .background(bg)
                        .border(if (isUsed) 1.dp else 0.65.dp, border, tileShape)
                        .clickable(role = Role.Button) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onTemplateChange(
                                com.omniformat.app.domain.model.OutputNameTemplate.appendToken(template, token)
                            )
                        }
                        .padding(horizontal = 4.dp, vertical = 7.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = token,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = fg,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isUsed) fg.copy(alpha = 0.85f) else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        Text(
            text = "${strings.workflowExtras.batchTemplatePreviewLabel}: $previewName",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConversionConfigSheet(
    importedFiles: List<ImportedFileItem>,
    availableTargets: List<FileFormat>,
    selectedTarget: FileFormat?,
    extractArchiveSelected: Boolean,
    customOutputName: String,
    archivePassword: String = "",
    imageEditOptions: ImageEditOptions = ImageEditOptions(),
    enableScannedPdfOcr: Boolean = false,
    ocrScript: com.omniformat.app.domain.model.OcrScript = com.omniformat.app.domain.model.OcrScript.CHINESE,
    selectedQuality: QualityPreset,
    onSelectTarget: (FileFormat) -> Unit,
    onSelectExtractArchive: (Boolean) -> Unit,
    onChangeCustomOutputName: (String) -> Unit,
    onChangeArchivePassword: (String) -> Unit = {},
    onUpdateImageEditOptions: ((ImageEditOptions) -> ImageEditOptions) -> Unit = {},
    onToggleScannedPdfOcr: (Boolean) -> Unit = {},
    onSelectOcrScript: (com.omniformat.app.domain.model.OcrScript) -> Unit = {},
    onSelectQuality: (QualityPreset) -> Unit,
    onInspectFile: ((ImportedFileItem) -> Unit)? = null,
    onStartConversion: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val haptic = LocalHapticFeedback.current
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current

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

            Text(
                text = strings.configSheetTitle,
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(16.dp))

            // File Summary Card
            OmniCard(
                shape = squircleShape(omniColors.cardCornerRadiusDp),
                containerColor = omniColors.sheetCardBackground,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val summaryCategory = importedFiles.firstOrNull()?.format?.category ?: MediaCategory.DOCUMENT
                    DomainIconBadge(
                        icon = if (importedFiles.size > 1) OmniBrandIcons.MultiFileStack else OmniBrandIcons.forCategory(summaryCategory),
                        category = summaryCategory,
                        contentDescription = null,
                        iconSize = 26.dp
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        val title = if (importedFiles.size == 1) {
                            importedFiles.first().displayName
                        } else {
                            strings.configMultiTitle(importedFiles.size)
                        }
                        val subtitle = if (importedFiles.size == 1) {
                            val item = importedFiles.first()
                            "${item.format.label} · ${item.sizeFormatted}"
                        } else {
                            val formats = importedFiles.map { it.format.label }.distinct().joinToString(" / ")
                            val totalText = UriCacheRepository.formatBytes(importedFiles.sumOf { it.sizeBytes })
                            "$formats · $totalText"
                        }
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (onInspectFile != null && importedFiles.isNotEmpty()) {
                        val inspectTint = omniColors.accentInk
                        Spacer(modifier = Modifier.width(4.dp))
                        IconButton(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onInspectFile(importedFiles.first())
                            },
                            modifier = Modifier.omniMinTouchTarget()
                        ) {
                            Icon(
                                imageVector = OmniUiIcons.Info,
                                contentDescription = strings.v131.inspectBeforeConvertDesc,
                                tint = inspectTint,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            val allArchives = importedFiles.isNotEmpty() &&
                importedFiles.all { it.format.category == MediaCategory.ARCHIVE }
            val isMultiImagePdf = !extractArchiveSelected && importedFiles.size > 1 &&
                selectedTarget == FileFormat.PDF &&
                importedFiles.all { it.format.category == MediaCategory.IMAGE }
            val isMultiArchivePack = !extractArchiveSelected && importedFiles.size > 1 &&
                selectedTarget?.category == MediaCategory.ARCHIVE

            val targetHintText = when {
                extractArchiveSelected -> strings.toolWsExtractArchiveNote
                isMultiImagePdf -> strings.configMultiImagePdfHint
                isMultiArchivePack -> strings.configMultiArchivePackHint
                else -> null
            }
            TargetFormatHeaderRow(
                hintText = targetHintText,
                hintColor = omniColors.accentInk
            )
            Spacer(modifier = Modifier.height(10.dp))

            FormatTargetSelectorGrid(
                availableTargets = availableTargets,
                selectedTarget = selectedTarget,
                onSelectTarget = onSelectTarget,
                extractActionLabel = if (allArchives) strings.configExtractActionPill else null,
                extractActionSelected = extractArchiveSelected,
                onSelectExtractAction = if (allArchives) ({ onSelectExtractArchive(true) }) else null
            )

            Spacer(modifier = Modifier.height(18.dp))

            val isSingleOutputNameFlow = importedFiles.size <= 1 || isMultiImagePdf || isMultiArchivePack
            val previewTargetFormat = selectedTarget ?: importedFiles.firstOrNull()?.format
            OutputFileNameSection(
                customOutputName = customOutputName,
                onCustomOutputNameChange = onChangeCustomOutputName,
                isSingleOutputNameFlow = isSingleOutputNameFlow,
                sampleDisplayName = importedFiles.firstOrNull()?.displayName,
                previewTargetFormat = previewTargetFormat,
                totalCount = importedFiles.size,
                isExtractArchive = extractArchiveSelected
            )

            val showScannedPdfOcrSwitch = AppDistribution.hasOfflineOcr &&
                !extractArchiveSelected &&
                importedFiles.any { it.format == FileFormat.PDF } &&
                selectedTarget in PDF_OCR_ELIGIBLE_TARGETS
            if (showScannedPdfOcrSwitch) {
                Spacer(modifier = Modifier.height(16.dp))
                ScannedPdfOcrSection(
                    enabled = enableScannedPdfOcr,
                    selectedScript = ocrScript,
                    onToggleEnabled = onToggleScannedPdfOcr,
                    onSelectScript = onSelectOcrScript
                )
            }

            val showImageSlider = !extractArchiveSelected &&
                importedFiles.isNotEmpty() &&
                importedFiles.all { it.format.category == MediaCategory.IMAGE && it.format != FileFormat.LIVP } &&
                !(importedFiles.size > 1 && selectedTarget == FileFormat.PDF) &&
                selectedTarget?.category != MediaCategory.ARCHIVE &&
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

            val showMultiImageLongPdfSwitch = !extractArchiveSelected &&
                !showImageSlider &&
                importedFiles.size > 1 &&
                selectedTarget == FileFormat.PDF &&
                importedFiles.all { it.format.category == MediaCategory.IMAGE && it.format != FileFormat.LIVP }
            if (showMultiImageLongPdfSwitch) {
                Spacer(modifier = Modifier.height(16.dp))
                LongImagePdfSplitSwitchRow(
                    checked = imageEditOptions.splitLongImageToA4Pages,
                    onCheckedChange = { checked ->
                        onUpdateImageEditOptions { it.copy(splitLongImageToA4Pages = checked) }
                    }
                )
            }

            val qualityUiMode = resolveQualityUiMode(
                selectedTarget = selectedTarget,
                isExtractArchive = extractArchiveSelected,
                hasImageSlider = showImageSlider
            )
            QualityPresetSection(
                mode = qualityUiMode,
                selectedQuality = selectedQuality,
                onSelectQuality = onSelectQuality
            )

            val showArchivePassword = when {
                extractArchiveSelected -> importedFiles.any {
                    it.format == FileFormat.ZIP || it.format == FileFormat.SEVEN_Z
                }
                selectedTarget == FileFormat.ZIP -> true
                selectedTarget?.category == MediaCategory.ARCHIVE -> importedFiles.any {
                    it.format == FileFormat.ZIP || it.format == FileFormat.SEVEN_Z
                }
                else -> false
            }
            if (showArchivePassword) {
                Spacer(modifier = Modifier.height(14.dp))
                ArchivePasswordInputField(
                    password = archivePassword,
                    onPasswordChange = onChangeArchivePassword
                )
            }

            Spacer(modifier = Modifier.height(24.dp))

            val startLabel = when {
                extractArchiveSelected -> strings.configExtractActionButton
                selectedTarget != null -> strings.uiCraft.startActionWithFormat(
                    selectedTarget.label,
                    importedFiles.size
                )
                else -> strings.configStartAction
            }
            OmniPrimaryButton(
                onClick = onStartConversion,
                enabled = extractArchiveSelected || selectedTarget != null,
                height = 54.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(
                    imageVector = OmniUiIcons.AutoAwesome,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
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

enum class QualityUiMode {
    HIDDEN,
    VIDEO_OR_IMAGE,
    AUDIO,
    ARCHIVE
}

fun resolveQualityUiMode(
    selectedTarget: FileFormat?,
    isExtractArchive: Boolean,
    hasImageSlider: Boolean
): QualityUiMode {
    if (isExtractArchive || selectedTarget == null) return QualityUiMode.HIDDEN
    if (hasImageSlider && selectedTarget != FileFormat.PDF && selectedTarget.category != MediaCategory.ARCHIVE) {
        return QualityUiMode.HIDDEN
    }
    return when (selectedTarget) {
        // Lossy images that genuinely benefit from quality presets
        FileFormat.JPG, FileFormat.WEBP, FileFormat.HEIC -> QualityUiMode.VIDEO_OR_IMAGE
        // Lossy video / animated formats
        FileFormat.MP4, FileFormat.MKV, FileFormat.MOV, FileFormat.WEBM,
        FileFormat.AVI, FileFormat.FLV, FileFormat.TS, FileFormat.OGV, FileFormat.VOB,
        FileFormat.GIF -> QualityUiMode.VIDEO_OR_IMAGE
        // Lossy audio formats (exclude lossless WAV/FLAC/AIFF/APE/WV/TTA)
        FileFormat.MP3, FileFormat.M4A, FileFormat.AAC, FileFormat.OGG,
        FileFormat.OPUS, FileFormat.AMR, FileFormat.AC3, FileFormat.WMA -> QualityUiMode.AUDIO
        // Compressed archives & compressed web fonts (exclude uncompressed TAR/TTF/OTF)
        FileFormat.ZIP, FileFormat.SEVEN_Z, FileFormat.GZ,
        FileFormat.TGZ, FileFormat.TBZ2, FileFormat.TXZ,
        FileFormat.WOFF, FileFormat.WOFF2 -> QualityUiMode.ARCHIVE
        // Everything else (PNG/BMP/ICO/TIFF/APNG/SVG, WAV/FLAC/AIFF, DOCX/XLSX/EPUB/PDF/TXT/MD/HTML, Fonts, Subtitles, Data)
        else -> QualityUiMode.HIDDEN
    }
}

@Composable
fun QualityPresetSection(
    mode: QualityUiMode,
    selectedQuality: QualityPreset,
    onSelectQuality: (QualityPreset) -> Unit
) {
    if (mode == QualityUiMode.HIDDEN) return
    val strings = LocalOmniStrings.current
    val title = when (mode) {
        QualityUiMode.AUDIO -> strings.configAudioQualityTitle
        QualityUiMode.ARCHIVE -> strings.configArchiveLevelTitle
        QualityUiMode.VIDEO_OR_IMAGE, QualityUiMode.HIDDEN -> strings.configOutputQuality
    }
    val labelFor: (QualityPreset) -> String = { preset ->
        when (mode) {
            QualityUiMode.AUDIO -> when (preset) {
                QualityPreset.FAST_COMPRESS -> strings.audioQualityFast
                QualityPreset.RECOMMENDED -> strings.audioQualityRecommended
                QualityPreset.LOSSLESS -> strings.audioQualityLossless
            }
            QualityUiMode.ARCHIVE -> when (preset) {
                QualityPreset.FAST_COMPRESS -> strings.archiveLevelFast
                QualityPreset.RECOMMENDED -> strings.archiveLevelRecommended
                QualityPreset.LOSSLESS -> strings.archiveLevelBest
            }
            QualityUiMode.VIDEO_OR_IMAGE, QualityUiMode.HIDDEN -> strings.qualityLabel(preset)
        }
    }
    val descFor: (QualityPreset) -> String = { preset ->
        when (mode) {
            QualityUiMode.AUDIO -> when (preset) {
                QualityPreset.FAST_COMPRESS -> strings.audioQualityFastDesc
                QualityPreset.RECOMMENDED -> strings.audioQualityRecommendedDesc
                QualityPreset.LOSSLESS -> strings.audioQualityLosslessDesc
            }
            QualityUiMode.ARCHIVE -> when (preset) {
                QualityPreset.FAST_COMPRESS -> strings.archiveLevelFastDesc
                QualityPreset.RECOMMENDED -> strings.archiveLevelRecommendedDesc
                QualityPreset.LOSSLESS -> strings.archiveLevelBestDesc
            }
            QualityUiMode.VIDEO_OR_IMAGE, QualityUiMode.HIDDEN -> strings.qualityDesc(preset)
        }
    }

    Spacer(modifier = Modifier.height(14.dp))
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        LiquidGlassCapsuleSelector(
            options = QualityPreset.entries,
            selected = selectedQuality,
            labelProvider = labelFor,
            onSelect = onSelectQuality,
            modifier = Modifier.fillMaxWidth()
        )
        Text(
            text = descFor(selectedQuality),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ImageEditOptionsPanel(
    options: ImageEditOptions,
    onUpdate: ((ImageEditOptions) -> ImageEditOptions) -> Unit,
    modifier: Modifier = Modifier,
    selectedTarget: FileFormat? = null,
    showQualitySlider: Boolean = true
) {
    val strings = LocalOmniStrings.current
    val omniColors = LocalOmniColors.current
    val haptic = LocalHapticFeedback.current
    val primary = MaterialTheme.colorScheme.primary
    var showMatteColorPicker by remember { mutableStateOf(false) }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        val hasVisualEdits = options.rotation != ImageRotationOption.NONE ||
            options.flipHorizontal ||
            options.flipVertical ||
            options.trimTransparent ||
            options.cropAspect != ImageCropAspect.NONE ||
            options.grayscale ||
            options.imageQualityPercent < 100 ||
            options.targetSizeKb > 0 ||
            options.hasScaleChange ||
            options.watermarkText.isNotBlank()
        val resetView = androidx.compose.ui.platform.LocalView.current
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = strings.imageEditSectionLabel,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (hasVisualEdits) {
                val resetAccent = omniColors.accentInk
                Text(
                    text = strings.mediaExtras.imgOptReset,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = resetAccent,
                    modifier = Modifier
                        .omniMinTouchTarget()
                        .clickable(role = Role.Button) {
                            resetView.performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK)
                            onUpdate {
                                it.copy(
                                    rotation = ImageRotationOption.NONE,
                                    flipHorizontal = false,
                                    flipVertical = false,
                                    trimTransparent = false,
                                    cropAspect = ImageCropAspect.NONE,
                                    grayscale = false,
                                    imageQualityPercent = 100,
                                    targetSizeKb = 0,
                                    overallScalePercent = 100,
                                    widthScalePercent = 100,
                                    heightScalePercent = 100,
                                    watermarkText = "",
                                    watermarkOpacity = 0.25f,
                                    watermarkColorArgb = 0xFF1F2937L,
                                    watermarkTiled = true
                                )
                            }
                        }
                        .padding(horizontal = 4.dp, vertical = 2.dp)
                )
            }
        }

        // Row 1: 3x2 Equal-Width Precision Icon Tiles (Rotation row)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            PrecisionOptionTile(
                icon = OmniUiIcons.RotateLeft,
                label = strings.imgOptRotateLeft,
                selected = options.rotation == ImageRotationOption.ROTATE_90_LEFT,
                onClick = {
                    onUpdate {
                        val next = if (it.rotation == ImageRotationOption.ROTATE_90_LEFT) ImageRotationOption.NONE else ImageRotationOption.ROTATE_90_LEFT
                        it.copy(rotation = next)
                    }
                },
                modifier = Modifier.weight(1f)
            )
            PrecisionOptionTile(
                icon = OmniUiIcons.RotateRight,
                label = strings.imgOptRotateRight,
                selected = options.rotation == ImageRotationOption.ROTATE_90_RIGHT,
                onClick = {
                    onUpdate {
                        val next = if (it.rotation == ImageRotationOption.ROTATE_90_RIGHT) ImageRotationOption.NONE else ImageRotationOption.ROTATE_90_RIGHT
                        it.copy(rotation = next)
                    }
                },
                modifier = Modifier.weight(1f)
            )
            PrecisionOptionTile(
                icon = OmniUiIcons.Autorenew,
                label = strings.imgOptRotate180,
                selected = options.rotation == ImageRotationOption.ROTATE_180,
                onClick = {
                    onUpdate {
                        val next = if (it.rotation == ImageRotationOption.ROTATE_180) ImageRotationOption.NONE else ImageRotationOption.ROTATE_180
                        it.copy(rotation = next)
                    }
                },
                modifier = Modifier.weight(1f)
            )
        }

        // Row 2: 3x2 Equal-Width Precision Icon Tiles (Flip & Trim row)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            PrecisionOptionTile(
                icon = OmniUiIcons.Flip,
                label = strings.imgOptFlipH,
                selected = options.flipHorizontal,
                onClick = { onUpdate { it.copy(flipHorizontal = !it.flipHorizontal) } },
                modifier = Modifier.weight(1f)
            )
            PrecisionOptionTile(
                icon = OmniUiIcons.SwapVert,
                label = strings.imgOptFlipV,
                selected = options.flipVertical,
                onClick = { onUpdate { it.copy(flipVertical = !it.flipVertical) } },
                modifier = Modifier.weight(1f)
            )
            PrecisionOptionTile(
                icon = OmniUiIcons.Crop,
                label = strings.imgOptTrimAlpha,
                selected = options.trimTransparent,
                onClick = { onUpdate { it.copy(trimTransparent = !it.trimTransparent) } },
                modifier = Modifier.weight(1f)
            )
        }

        HorizontalDivider(thickness = 0.5.dp, color = omniColors.hairlineDivider)

        // Row 3: Unified 5-column OmniSelectableTile row for aspect ratio crop (Option A: >3 options -> TileStyle)
        Text(
            text = strings.imgOptCropAspect,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        val cropOptions = remember {
            listOf(
                ImageCropAspect.NONE,
                ImageCropAspect.SQUARE,
                ImageCropAspect.RATIO_4_3,
                ImageCropAspect.RATIO_16_9,
                ImageCropAspect.RATIO_3_4
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            cropOptions.forEach { aspect ->
                val label = when (aspect) {
                    ImageCropAspect.NONE -> strings.imgOptCropOriginal
                    ImageCropAspect.SQUARE -> "1:1"
                    ImageCropAspect.RATIO_4_3 -> "4:3"
                    ImageCropAspect.RATIO_16_9 -> "16:9"
                    ImageCropAspect.RATIO_3_4 -> "3:4"
                }
                OmniSelectableTile(
                    title = label,
                    selected = options.cropAspect == aspect,
                    onClick = { onUpdate { it.copy(cropAspect = aspect) } },
                    compact = true,
                    minHeight = 48.dp,
                    titleFontSizeSp = if (label.length >= 4) 11.5f else 12.5f,
                    horizontalPaddingOverride = 4.dp,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        HorizontalDivider(thickness = 0.5.dp, color = omniColors.hairlineDivider)

        // 1. 黑白灰度 — LiquidGlassSwitch + subtle description
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .toggleable(
                    value = options.grayscale,
                    role = Role.Switch
                ) { checked ->
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onUpdate { it.copy(grayscale = checked) }
                }
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 12.dp)
            ) {
                Text(
                    text = strings.imgOptGrayscale,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = strings.uiCraft.grayscaleSubtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            LiquidGlassSwitch(
                checked = options.grayscale,
                onCheckedChange = { checked -> onUpdate { it.copy(grayscale = checked) } },
                decorativeOnly = true
            )
        }

        // 2. 抹除 EXIF 隐私 — LiquidGlassSwitch + subtle description
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .toggleable(
                    value = options.stripExif,
                    role = Role.Switch
                ) { checked ->
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onUpdate { it.copy(stripExif = checked) }
                }
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 12.dp)
            ) {
                Text(
                    text = strings.imgOptStripExif,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = strings.uiCraft.stripExifSubtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            LiquidGlassSwitch(
                checked = options.stripExif,
                onCheckedChange = { checked -> onUpdate { it.copy(stripExif = checked) } },
                decorativeOnly = true
            )
        }

        if (selectedTarget == FileFormat.ICO) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .toggleable(
                        value = options.multiSizeIco,
                        role = Role.Switch
                    ) { checked ->
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onUpdate { it.copy(multiSizeIco = checked) }
                    }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = strings.imgOptMultiSizeIco,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f).padding(end = 12.dp)
                )
                LiquidGlassSwitch(
                    checked = options.multiSizeIco,
                    onCheckedChange = { checked -> onUpdate { it.copy(multiSizeIco = checked) } },
                    decorativeOnly = true
                )
            }
        }

        if (selectedTarget == FileFormat.JPG || selectedTarget == FileFormat.HEIC) {
            HorizontalDivider(thickness = 0.5.dp, color = omniColors.hairlineDivider)
            val matteArgb = 0xFF000000L or (options.matteBackgroundArgb and 0xFFFFFFL)
            val presetMattes = remember(strings) {
                listOf(
                    0xFFFFFFFFL to strings.imgOptMatteWhite,
                    0xFF000000L to strings.imgOptMatteBlack,
                    0xFFF2F2F7L to strings.imgOptMatteGray
                )
            }
            val isCustomMatte = presetMattes.none { it.first == matteArgb }
            Text(
                text = strings.imgOptMatteTitle,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                presetMattes.forEach { (argb, label) ->
                    MatteSwatchChip(
                        label = label,
                        swatchColor = Color(argb.toInt()),
                        selected = matteArgb == argb,
                        onClick = { onUpdate { it.copy(matteBackgroundArgb = argb) } },
                        modifier = Modifier.weight(1f)
                    )
                }
                MatteSwatchChip(
                    label = strings.imgOptMatteCustom,
                    swatchColor = if (isCustomMatte) Color(matteArgb.toInt()) else primary,
                    selected = isCustomMatte,
                    onClick = { showMatteColorPicker = true },
                    modifier = Modifier.weight(1f)
                )
            }
        }

        if (showMatteColorPicker) {
            CustomColorPickerDialog(
                initialArgb = options.matteBackgroundArgb,
                onConfirm = { pickedArgb ->
                    onUpdate { it.copy(matteBackgroundArgb = pickedArgb) }
                    showMatteColorPicker = false
                },
                onDismiss = { showMatteColorPicker = false }
            )
        }

        if (selectedTarget == FileFormat.PDF) {
            HorizontalDivider(thickness = 0.5.dp, color = omniColors.hairlineDivider)
            LongImagePdfSplitSwitchRow(
                checked = options.splitLongImageToA4Pages,
                onCheckedChange = { checked ->
                    onUpdate { it.copy(splitLongImageToA4Pages = checked) }
                }
            )
        }

        val hasAdvancedEdits =
            (showQualitySlider && (options.imageQualityPercent < 100 || options.targetSizeKb > 0)) ||
                options.hasScaleChange ||
                options.watermarkText.isNotBlank()
        var advancedExpanded by rememberSaveable { mutableStateOf(hasAdvancedEdits) }
        LaunchedEffect(hasAdvancedEdits) {
            if (hasAdvancedEdits) advancedExpanded = true
        }
        val haptic = LocalHapticFeedback.current
        val advancedToggleShape = remember(omniColors.cardCornerRadiusDp) {
            squircleShape(resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, ratio = 0.56f, minDp = 10f, maxDp = 16f))
        }

        HorizontalDivider(thickness = 0.5.dp, color = omniColors.hairlineDivider)

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clip(advancedToggleShape)
                .background(omniColors.secondaryCardBackground.copy(alpha = if (omniColors.isDark) 0.52f else 0.56f))
                .clickable(role = Role.Button) {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    advancedExpanded = !advancedExpanded
                }
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = if (advancedExpanded) strings.v140.imageEditLessOptionsTitle else strings.v140.imageEditMoreOptionsTitle,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = omniColors.accentInk,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp)
            )
            Icon(
                imageVector = if (advancedExpanded) OmniBrandIcons.ActionChevronUp else OmniBrandIcons.ActionChevronDown,
                contentDescription = null,
                tint = omniColors.accentInk,
                modifier = Modifier.size(18.dp)
            )
        }

        AnimatedVisibility(visible = advancedExpanded) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (showQualitySlider) {
                    ImageQualityOrTargetKbSection(
                        qualityPercent = options.imageQualityPercent,
                        targetSizeKb = options.targetSizeKb,
                        supportsTargetKb = com.omniformat.app.data.engine.ImageTargetSizeEngine.supportsTargetSizeKb(selectedTarget),
                        onChangeQualityPercent = { pct -> onUpdate { it.copy(imageQualityPercent = pct) } },
                        onChangeTargetSizeKb = { kb -> onUpdate { it.copy(targetSizeKb = kb) } }
                    )
                    HorizontalDivider(thickness = 0.5.dp, color = omniColors.hairlineDivider)
                }

                // 3. 缩小放大单开一列，拖动期维持局部草稿，松手时再提交 ViewModel
                Column(modifier = Modifier.fillMaxWidth()) {
                    var scaleDraft by remember(options.scaleMode, options.activeScalePercent) {
                        mutableFloatStateOf(options.activeScalePercent.toFloat())
                    }
                    val displayScalePct = scaleDraft.roundToInt().coerceIn(10, 200)
                    val previewOverall = if (options.scaleMode == ImageScaleMode.OVERALL) displayScalePct else options.overallScalePercent
                    val previewWidth = if (options.scaleMode == ImageScaleMode.WIDTH) displayScalePct else options.widthScalePercent
                    val previewHeight = if (options.scaleMode == ImageScaleMode.HEIGHT) displayScalePct else options.heightScalePercent
                    val activeModeLabel = when (options.scaleMode) {
                        ImageScaleMode.OVERALL -> strings.imgOptScaleOverall
                        ImageScaleMode.WIDTH -> strings.imgOptScaleWidth
                        ImageScaleMode.HEIGHT -> strings.imgOptScaleHeight
                    }
                    val otherModified = buildList {
                        if (options.scaleMode != ImageScaleMode.OVERALL && previewOverall != 100) {
                            add("${strings.imgOptScaleOverall} $previewOverall%")
                        }
                        if (options.scaleMode != ImageScaleMode.WIDTH && previewWidth != 100) {
                            add("${strings.imgOptScaleWidth} $previewWidth%")
                        }
                        if (options.scaleMode != ImageScaleMode.HEIGHT && previewHeight != 100) {
                            add("${strings.imgOptScaleHeight} $previewHeight%")
                        }
                    }
                    val scaleSummary = buildString {
                        append("$activeModeLabel $displayScalePct%")
                        if (otherModified.isNotEmpty()) {
                            append(" · ")
                            append(otherModified.joinToString(" · "))
                        }
                    }

                    val scaleSnaps = remember { listOf(50f, 100f, 150f) }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = strings.imgOptScaleTitle,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        SliderValueReadout(
                            text = scaleSummary,
                            isModified = displayScalePct != 100 || otherModified.isNotEmpty(),
                            isSnapped = isValueAtDetent(displayScalePct.toFloat(), scaleSnaps, epsilon = 0.2f),
                            onResetToDefault = {
                                scaleDraft = 100f
                                onUpdate {
                                    when (it.scaleMode) {
                                        ImageScaleMode.OVERALL -> it.copy(overallScalePercent = 100)
                                        ImageScaleMode.WIDTH -> it.copy(widthScalePercent = 100)
                                        ImageScaleMode.HEIGHT -> it.copy(heightScalePercent = 100)
                                    }
                                }
                            }
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    LiquidGlassCapsuleSelector(
                        options = ImageScaleMode.entries,
                        selected = options.scaleMode,
                        labelProvider = { mode ->
                            when (mode) {
                                ImageScaleMode.OVERALL -> strings.imgOptScaleOverall
                                ImageScaleMode.WIDTH -> strings.imgOptScaleWidth
                                ImageScaleMode.HEIGHT -> strings.imgOptScaleHeight
                            }
                        },
                        onSelect = { mode -> onUpdate { it.copy(scaleMode = mode) } }
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    OmniSlider(
                        value = scaleDraft,
                        onValueChange = { raw -> scaleDraft = raw.coerceIn(10f, 200f) },
                        onValueChangeFinished = {
                            val pct = scaleDraft.roundToInt().coerceIn(10, 200)
                            onUpdate {
                                when (it.scaleMode) {
                                    ImageScaleMode.OVERALL -> it.copy(overallScalePercent = pct)
                                    ImageScaleMode.WIDTH -> it.copy(widthScalePercent = pct)
                                    ImageScaleMode.HEIGHT -> it.copy(heightScalePercent = pct)
                                }
                            }
                        },
                        valueRange = 10f..200f,
                        snapPoints = scaleSnaps,
                        strongSnapPoints = remember { listOf(100f) },
                        snapRadius = 4.5f
                    )
                }

                HorizontalDivider(thickness = 0.5.dp, color = omniColors.hairlineDivider)

                // 4. Cohesive single-pass optional text watermark (zero extra decode/encode loss!)
                val wmFieldShape = remember(omniColors.cardCornerRadiusDp) {
                    squircleShape(resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, ratio = 0.62f, minDp = 8f, maxDp = 18f))
                }
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = strings.mediaExtras.imgOptWatermarkTitle,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    val focusManager = LocalFocusManager.current
                    OutlinedTextField(
                        value = options.watermarkText,
                        onValueChange = { raw -> onUpdate { it.copy(watermarkText = raw.take(48)) } },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                        placeholder = {
                            Text(
                                text = strings.mediaExtras.imgOptWatermarkHint,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        shape = wmFieldShape,
                        modifier = Modifier.fillMaxWidth()
                    )
                    AnimatedVisibility(visible = options.watermarkText.isNotBlank()) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            LiquidGlassCapsuleSelector(
                                options = listOf(true, false),
                                selected = options.watermarkTiled,
                                labelProvider = { tiled ->
                                    if (tiled) strings.track1.pdfWatermarkTiled else strings.track1.pdfWatermarkSingle
                                },
                                onSelect = { tiled -> onUpdate { it.copy(watermarkTiled = tiled) } }
                            )
                            val inkOptions = remember(strings) {
                                listOf(
                                    0xFF1F2937L to strings.mediaExtras.watermarkColorDark,
                                    0xFFFFFFFFL to strings.mediaExtras.watermarkColorWhite,
                                    0xFF6B7280L to strings.mediaExtras.watermarkColorGray
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                inkOptions.forEach { (argb, label) ->
                                    val selected = (options.watermarkColorArgb and 0xFFFFFFL) == (argb and 0xFFFFFFL)
                                    OmniSelectableTile(
                                        title = label,
                                        selected = selected,
                                        onClick = { onUpdate { it.copy(watermarkColorArgb = argb) } },
                                        compact = true,
                                        minHeight = 48.dp,
                                        titleFontSizeSp = 12f,
                                        horizontalPaddingOverride = 4.dp,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                            var wmOpacityDraft by remember(options.watermarkOpacity) {
                                mutableFloatStateOf(options.watermarkOpacity.coerceIn(0.05f, 0.80f))
                            }
                            val wmOpacitySnaps = remember { listOf(0.15f, 0.25f, 0.40f, 0.60f) }
                            val wmPct = (wmOpacityDraft * 100f).roundToInt().coerceIn(5, 80)
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = strings.track1.pdfWatermarkOpacityLabel,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    SliderValueReadout(
                                        text = "$wmPct%",
                                        isModified = wmPct != 25,
                                        isSnapped = isValueAtDetent(wmOpacityDraft, wmOpacitySnaps, epsilon = 0.008f),
                                        onResetToDefault = {
                                            wmOpacityDraft = 0.25f
                                            onUpdate { it.copy(watermarkOpacity = 0.25f) }
                                        }
                                    )
                                }
                                OmniSlider(
                                    value = wmOpacityDraft,
                                    onValueChange = { raw ->
                                        wmOpacityDraft = (raw * 100f).roundToInt().coerceIn(5, 80) / 100f
                                    },
                                    onValueChangeFinished = {
                                        val committed = (wmOpacityDraft * 100f).roundToInt().coerceIn(5, 80) / 100f
                                        onUpdate { it.copy(watermarkOpacity = committed) }
                                    },
                                    valueRange = 0.05f..0.80f,
                                    snapPoints = wmOpacitySnaps,
                                    strongSnapPoints = remember { listOf(0.25f) },
                                    snapRadius = 0.02f
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MatteSwatchChip(
    label: String,
    swatchColor: Color,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    OmniSelectableTile(
        title = label,
        topColorSwatch = swatchColor,
        selected = selected,
        onClick = onClick,
        minHeight = 56.dp,
        titleFontSizeSp = 11.5f,
        horizontalPaddingOverride = 4.dp,
        modifier = modifier
    )
}
