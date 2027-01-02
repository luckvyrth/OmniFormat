package com.omniformat.app.ui.home

import com.omniformat.app.data.engine.PdfToolbox
import com.omniformat.app.data.engine.VideoToolbox
import com.omniformat.app.data.io.MediaStoreOutputWriter
import com.omniformat.app.data.io.UriCacheRepository
import com.omniformat.app.domain.model.BarcodeTaskAction
import com.omniformat.app.domain.model.ConversionRecipe
import com.omniformat.app.domain.model.ConversionTask
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.ImageEditOptions
import com.omniformat.app.domain.model.ImportedFileItem
import com.omniformat.app.domain.model.MediaCategory
import com.omniformat.app.domain.model.OutputNameTemplate
import com.omniformat.app.domain.model.PdfTaskAction
import com.omniformat.app.domain.model.PdfWatermarkOptions
import com.omniformat.app.domain.model.QualityPreset
import com.omniformat.app.domain.model.RedactionBox
import com.omniformat.app.domain.model.RedactionOp
import com.omniformat.app.domain.model.RedactionStroke
import com.omniformat.app.domain.model.TaskStatus
import com.omniformat.app.domain.model.ToolWorkspaceId
import com.omniformat.app.domain.model.VideoCropAspect
import com.omniformat.app.domain.model.VideoRotationOption
import com.omniformat.app.domain.model.VideoTaskAction
import com.omniformat.app.ui.components.PDF_OCR_ELIGIBLE_TARGETS
import com.omniformat.app.ui.theme.OmniStrings
import java.util.UUID

/**
 * Pure builder responsible for mapping workspace/quick-import state into [ConversionTask] batches
 * and [ConversionRecipe] snapshots.
 */
internal object ToolWorkspaceTaskBuilder {

    fun applyRecipeToWorkspace(
        baseWorkspace: WorkspaceUiState,
        recipe: ConversionRecipe,
        resolvedTarget: FileFormat?,
        defaultWatermarkText: String
    ): WorkspaceUiState {
        val splitByChunks = if (recipe.toolId == ToolWorkspaceId.WORKFLOW_PDF_SPLIT) {
            recipe.pdfSplitByChunks || resolvedTarget == FileFormat.ZIP
        } else {
            false
        }
        return baseWorkspace.copy(
            toolSelectedQuality = recipe.quality,
            toolImageEditOptions = recipe.imageEditOptions,
            toolOcrScript = recipe.ocrScript,
            toolVideoTargetHeight = recipe.videoTargetHeight,
            toolVideoTargetSizeMb = recipe.videoTargetSizeMb,
            toolPdfSplitByChunks = splitByChunks,
            toolPdfSplitChunkSize = recipe.pdfSplitChunkSize.coerceIn(1, 500),
            toolPdfSplitRange = recipe.pdfSplitRange,
            toolStitchOrientation = recipe.stitchOrientation,
            toolVideoSubtitleBurnIn = recipe.videoSubtitleBurnIn,
            toolMediaTrimAccurate = recipe.mediaTrimAccurate,
            toolEnableScannedPdfOcr = recipe.enableScannedPdfOcr,
            toolPdfUnlockMode = recipe.pdfUnlockMode,
            toolScanEnhanceMode = recipe.scanEnhanceMode,
            toolScanContrastBoost = recipe.scanContrastBoost,
            toolA4LayoutMode = recipe.a4LayoutMode,
            toolA4MarginPreset = recipe.a4MarginPreset,
            toolA4ShowCutLines = recipe.a4ShowCutLines,
            toolA4WatermarkText = recipe.a4WatermarkText,
            toolPdfSignPageScope = recipe.pdfSignPageScope,
            toolPdfSignDateFormat = recipe.pdfSignDateFormat,
            toolPdfSignWidthRatio = recipe.pdfSignWidthRatio,
            toolPdfWatermarkOptions = PdfWatermarkOptions(
                text = recipe.pdfWatermarkText.ifBlank { defaultWatermarkText },
                opacity = recipe.pdfWatermarkOpacity,
                angleDegrees = recipe.pdfWatermarkAngle,
                fontSizeSp = recipe.pdfWatermarkFontSize,
                tiled = recipe.pdfWatermarkTiled,
                colorArgb = recipe.pdfWatermarkColorArgb
            ),
            toolAnimatedFps = recipe.animatedFps.coerceIn(5, 24),
            toolAnimatedMaxWidth = recipe.animatedMaxWidth.coerceIn(240, 1080),
            toolMediaSpeed = recipe.mediaSpeed.coerceIn(0.5f, 2.0f),
            toolMediaVolumePercent = recipe.mediaVolumePercent.coerceIn(0, 200),
            toolAudioFadeInSec = recipe.audioFadeInSec.coerceIn(0f, 5f),
            toolAudioFadeOutSec = recipe.audioFadeOutSec.coerceIn(0f, 5f),
            toolAudioNormalizeLoudness = recipe.audioNormalizeLoudness,
            toolAudioDenoise = recipe.audioDenoise,
            toolVideoRotation = recipe.videoRotation,
            toolVideoCropAspect = recipe.videoCropAspect,
            toolPdfPageNumberFormat = recipe.pdfPageNumberFormat,
            toolPdfPageNumberPosition = recipe.pdfPageNumberPosition,
            toolPdfPageNumberFontSize = recipe.pdfPageNumberFontSize.coerceIn(8f, 20f),
            toolPdfPageNumberMarginPt = recipe.pdfPageNumberMarginPt.coerceIn(12f, 48f),
            toolPdfPageNumberSkipFirst = recipe.pdfPageNumberSkipFirst,
            toolImageGridMode = recipe.imageGridMode
        )
    }

    fun buildRecipeFromWorkspace(
        ws: WorkspaceUiState,
        toolId: ToolWorkspaceId,
        target: FileFormat,
        cleanName: String,
        id: String = "custom_${UUID.randomUUID().toString().take(8)}"
    ): ConversionRecipe = ConversionRecipe(
        id = id,
        name = cleanName,
        builtInKey = null,
        toolId = toolId,
        targetFormat = target,
        quality = ws.toolSelectedQuality,
        imageEditOptions = ws.toolImageEditOptions,
        ocrScript = ws.toolOcrScript,
        videoTargetHeight = ws.toolVideoTargetHeight,
        videoTargetSizeMb = ws.toolVideoTargetSizeMb,
        pdfWatermarkText = ws.toolPdfWatermarkOptions.text,
        pdfWatermarkOpacity = ws.toolPdfWatermarkOptions.opacity,
        pdfWatermarkAngle = ws.toolPdfWatermarkOptions.angleDegrees,
        pdfWatermarkFontSize = ws.toolPdfWatermarkOptions.fontSizeSp,
        pdfWatermarkTiled = ws.toolPdfWatermarkOptions.tiled,
        pdfWatermarkColorArgb = ws.toolPdfWatermarkOptions.colorArgb,
        animatedFps = ws.toolAnimatedFps,
        animatedMaxWidth = ws.toolAnimatedMaxWidth,
        mediaSpeed = ws.toolMediaSpeed,
        mediaVolumePercent = ws.toolMediaVolumePercent,
        audioFadeInSec = ws.toolAudioFadeInSec,
        audioFadeOutSec = ws.toolAudioFadeOutSec,
        audioNormalizeLoudness = ws.toolAudioNormalizeLoudness,
        audioDenoise = ws.toolAudioDenoise,
        videoRotation = ws.toolVideoRotation,
        videoCropAspect = ws.toolVideoCropAspect,
        pdfPageNumberFormat = ws.toolPdfPageNumberFormat,
        pdfPageNumberPosition = ws.toolPdfPageNumberPosition,
        pdfPageNumberFontSize = ws.toolPdfPageNumberFontSize,
        pdfPageNumberMarginPt = ws.toolPdfPageNumberMarginPt,
        pdfPageNumberSkipFirst = ws.toolPdfPageNumberSkipFirst,
        imageGridMode = ws.toolImageGridMode,
        pdfSplitByChunks = ws.toolPdfSplitByChunks,
        pdfSplitChunkSize = ws.toolPdfSplitChunkSize,
        pdfSplitRange = ws.toolPdfSplitRange,
        stitchOrientation = ws.toolStitchOrientation,
        videoSubtitleBurnIn = ws.toolVideoSubtitleBurnIn,
        mediaTrimAccurate = ws.toolMediaTrimAccurate,
        enableScannedPdfOcr = ws.toolEnableScannedPdfOcr,
        pdfUnlockMode = ws.toolPdfUnlockMode,
        scanEnhanceMode = ws.toolScanEnhanceMode,
        scanContrastBoost = ws.toolScanContrastBoost,
        a4LayoutMode = ws.toolA4LayoutMode,
        a4MarginPreset = ws.toolA4MarginPreset,
        a4ShowCutLines = ws.toolA4ShowCutLines,
        a4WatermarkText = ws.toolA4WatermarkText,
        pdfSignPageScope = ws.toolPdfSignPageScope,
        pdfSignDateFormat = ws.toolPdfSignDateFormat,
        pdfSignWidthRatio = ws.toolPdfSignWidthRatio
    )

    fun buildConversionTasks(
        ws: WorkspaceUiState,
        qi: QuickImportUiState,
        files: List<ImportedFileItem>,
        target: FileFormat,
        quality: QualityPreset,
        fromToolWorkspace: Boolean,
        outputSubfolder: String,
        strings: OmniStrings,
        jobId: String = UUID.randomUUID().toString()
    ): List<ConversionTask> {
        val activeTool = if (fromToolWorkspace) ws.activeToolWorkspace else null
        val isExtractArchive = activeTool == ToolWorkspaceId.WORKFLOW_EXTRACT_ARCHIVE ||
            (!fromToolWorkspace && qi.extractArchiveSelected)
        val rawCustomName = (if (fromToolWorkspace) ws.toolCustomOutputName else qi.customOutputName).trim()
        val hasCustomName = rawCustomName.replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001F]"), "_")
            .trim { it <= ' ' || it == '.' }
            .isNotEmpty()
        val isLivePhotoExtract = activeTool == ToolWorkspaceId.WORKFLOW_LIVE_PHOTO && files.isNotEmpty()
        val isVideoSubtitleMerge = activeTool == ToolWorkspaceId.WORKFLOW_VIDEO_SUBTITLE &&
            files.any { it.format.category == MediaCategory.VIDEO } &&
            files.any { it.format.category == MediaCategory.SUBTITLE } &&
            target.category == MediaCategory.VIDEO
        val isVideoSubtitleExtract = activeTool == ToolWorkspaceId.WORKFLOW_VIDEO_SUBTITLE && !isVideoSubtitleMerge
        val videoAction = when {
            isVideoSubtitleMerge -> VideoTaskAction.MERGE_SUBTITLE
            activeTool == ToolWorkspaceId.WORKFLOW_VIDEO_MUTE -> VideoTaskAction.MUTE
            activeTool == ToolWorkspaceId.WORKFLOW_VIDEO_COMPRESS -> VideoTaskAction.COMPRESS
            activeTool == ToolWorkspaceId.WORKFLOW_VIDEO_FRAMES ->
                if (ws.toolVideoFrameSingleMode) VideoTaskAction.EXTRACT_SINGLE_FRAME else VideoTaskAction.EXTRACT_FRAMES
            activeTool == ToolWorkspaceId.WORKFLOW_MEDIA_TRIM ->
                if (ws.toolMediaSplitMode && ws.toolMediaSplitSegments.isNotEmpty()) VideoTaskAction.SPLIT_SEGMENTS else VideoTaskAction.TRIM_MEDIA
            activeTool == ToolWorkspaceId.WORKFLOW_MEDIA_CONCAT -> VideoTaskAction.CONCAT_MEDIA
            else -> VideoTaskAction.NONE
        }
        val isQrBarcode = activeTool == ToolWorkspaceId.WORKFLOW_QR_BARCODE
        val isMediaConcat = activeTool == ToolWorkspaceId.WORKFLOW_MEDIA_CONCAT && files.size >= 2
        val isPdfOrganize = activeTool == ToolWorkspaceId.WORKFLOW_PDF_ORGANIZE && files.isNotEmpty()
        val isPdfProtect = activeTool == ToolWorkspaceId.WORKFLOW_PDF_PROTECT && files.isNotEmpty()
        val isPdfWatermark = activeTool == ToolWorkspaceId.WORKFLOW_PDF_WATERMARK && files.isNotEmpty()
        val isPdfPageNumber = activeTool == ToolWorkspaceId.WORKFLOW_PDF_PAGE_NUMBER && files.isNotEmpty()
        val isImageWatermark = activeTool == ToolWorkspaceId.WORKFLOW_IMAGE_WATERMARK && files.isNotEmpty()
        val isImageGridSplit = activeTool == ToolWorkspaceId.WORKFLOW_IMAGE_GRID && files.isNotEmpty()
        val isScanEnhance = activeTool == ToolWorkspaceId.WORKFLOW_DOC_SCAN_ENHANCE && files.isNotEmpty()
        val isA4Layout = activeTool == ToolWorkspaceId.WORKFLOW_A4_LAYOUT && files.isNotEmpty()
        val isPdfSign = activeTool == ToolWorkspaceId.WORKFLOW_PDF_SIGN && files.isNotEmpty()
        val isPrivacyRedact = activeTool == ToolWorkspaceId.WORKFLOW_PRIVACY_REDACT && files.isNotEmpty()
        val isMetadataScrub = activeTool == ToolWorkspaceId.WORKFLOW_STRIP_EXIF && files.isNotEmpty()
        val isStitchImage = activeTool == ToolWorkspaceId.WORKFLOW_STITCH_IMAGE && files.isNotEmpty()
        val isPdfSplit = activeTool == ToolWorkspaceId.WORKFLOW_PDF_SPLIT && files.isNotEmpty()
        val isPdfLongImage = activeTool == ToolWorkspaceId.WORKFLOW_PDF_LONG_IMAGE && files.isNotEmpty()
        val isPdfMerge = !isExtractArchive && !isScanEnhance && !isA4Layout && !isPdfSign && !isPrivacyRedact && !isMetadataScrub &&
            !isPdfOrganize && !isPdfProtect && !isPdfWatermark && !isPdfPageNumber && !isPdfSplit && !isPdfLongImage &&
            (activeTool == ToolWorkspaceId.WORKFLOW_PDF_MERGE ||
                (files.size > 1 && target == FileFormat.PDF && files.all { it.format == FileFormat.PDF }))
        val isOcrWorkspace = activeTool == ToolWorkspaceId.WORKFLOW_OCR && files.isNotEmpty()
        val isMultiImageToPdf = !isExtractArchive && !isOcrWorkspace && !isScanEnhance && !isA4Layout && !isStitchImage && !isPdfMerge &&
            files.size > 1 && target == FileFormat.PDF && files.all { it.format.category == MediaCategory.IMAGE }
        val hasFolderEntries = files.any { !it.relativePath.isNullOrBlank() }
        val isArchivePack = !isExtractArchive && !isLivePhotoExtract &&
            videoAction != VideoTaskAction.EXTRACT_FRAMES &&
            videoAction != VideoTaskAction.EXTRACT_SINGLE_FRAME &&
            videoAction != VideoTaskAction.SPLIT_SEGMENTS &&
            target.category == MediaCategory.ARCHIVE &&
            (files.size > 1 || hasFolderEntries ||
                (activeTool == ToolWorkspaceId.CATEGORY_ARCHIVE &&
                    files.firstOrNull()?.format?.category != MediaCategory.ARCHIVE))
        val isFolderBatchConvert = fromToolWorkspace &&
            activeTool != null &&
            activeTool.name.startsWith("CATEGORY_") &&
            activeTool != ToolWorkspaceId.CATEGORY_ARCHIVE &&
            !isExtractArchive &&
            !isArchivePack &&
            !isMultiImageToPdf &&
            !isPdfMerge &&
            hasFolderEntries &&
            target.category != MediaCategory.ARCHIVE

        val archivePassword = if (fromToolWorkspace) ws.toolArchivePassword else qi.homeArchivePassword
        val scannedPdfOcr = if (fromToolWorkspace) ws.toolEnableScannedPdfOcr else qi.homeEnableScannedPdfOcr
        val ocrScript = if (fromToolWorkspace) ws.toolOcrScript else qi.homeOcrScript
        val imageEditOptions = if (fromToolWorkspace) ws.toolImageEditOptions else qi.homeImageEditOptions
        val queuedLabel = strings.taskQueued

        fun baseTask(
            sourceName: String,
            sourceFormat: FileFormat,
            targetFormat: FileFormat,
            fileSizeText: String,
            sourcePaths: List<String>,
            outputBaseName: String,
            sourceSizeBytes: Long = 0L
        ) = ConversionTask(
            id = UUID.randomUUID().toString(),
            sourceName = sourceName,
            sourceFormat = sourceFormat,
            targetFormat = targetFormat,
            quality = quality,
            fileSizeText = fileSizeText,
            sourceSizeBytes = sourceSizeBytes,
            progress = 0f,
            status = TaskStatus.QUEUED,
            outputDisplayPath = "Download/$outputSubfolder/...",
            timestampText = queuedLabel,
            jobId = jobId,
            sourcePaths = sourcePaths,
            outputBaseName = outputBaseName
        )

        val batchDateStamp = OutputNameTemplate.todayDateStamp()

        fun resolveOutputBase(
            originalDisplayName: String,
            targetFmt: FileFormat,
            idx: Int,
            totalCount: Int,
            defaultBase: String,
            isExtract: Boolean = false
        ): String = if (hasCustomName) {
            val expanded = OutputNameTemplate.resolveBaseName(
                templateOrCustomName = rawCustomName,
                originalDisplayName = originalDisplayName,
                targetFormat = targetFmt,
                indexOneBased = idx + 1,
                totalCount = totalCount,
                isExtractArchive = isExtract,
                dateStamp = batchDateStamp
            )
            MediaStoreOutputWriter.sanitizeFileName(expanded)
                .ifBlank { MediaStoreOutputWriter.sanitizeFileName(defaultBase).ifBlank { "output" } }
        } else {
            MediaStoreOutputWriter.sanitizeFileName(defaultBase).ifBlank { "output" }
        }

        fun resolveBatchBase(
            file: ImportedFileItem,
            targetFmt: FileFormat,
            idx: Int,
            totalCount: Int,
            defaultBase: String
        ): String = resolveOutputBase(
            originalDisplayName = file.displayName,
            targetFmt = targetFmt,
            idx = idx,
            totalCount = totalCount,
            defaultBase = defaultBase
        )

        val totalSize = files.sumOf { it.sizeBytes }
        val firstFileName = files.firstOrNull()?.displayName ?: "output"
        val firstBase = firstFileName.substringBeforeLast('.')

        return when {
            isQrBarcode -> {
                val isDecode = ws.toolBarcodeDecodeMode || (files.isNotEmpty() && target == FileFormat.TXT)
                if (isDecode && files.isNotEmpty()) {
                    val file = files.first()
                    listOf(
                        baseTask(
                            file.displayName,
                            file.format,
                            FileFormat.TXT,
                            file.sizeFormatted,
                            listOfNotNull(file.cachedPath),
                            resolveOutputBase(file.displayName, FileFormat.TXT, 0, 1, "${file.displayName.substringBeforeLast('.')}_decoded"),
                            file.sizeBytes
                        ).copy(barcodeAction = BarcodeTaskAction.DECODE)
                    )
                } else {
                    val outFmt = if (target in setOf(FileFormat.PNG, FileFormat.SVG, FileFormat.PDF)) target else FileFormat.PNG
                    val codeLabel = ws.toolBarcodeFormat.name.lowercase()
                    listOf(
                        baseTask(
                            sourceName = "${ws.toolBarcodeFormat.name} (${ws.toolBarcodePayload.take(18)})",
                            sourceFormat = FileFormat.TXT,
                            targetFormat = outFmt,
                            fileSizeText = "${ws.toolBarcodeSizePx}px",
                            sourcePaths = emptyList(),
                            outputBaseName = resolveOutputBase("${codeLabel}_$batchDateStamp", outFmt, 0, 1, "${codeLabel}_$batchDateStamp")
                        ).copy(
                            barcodeAction = BarcodeTaskAction.GENERATE,
                            barcodeFormat = ws.toolBarcodeFormat,
                            barcodePayload = ws.toolBarcodePayload,
                            barcodeQrEcc = ws.toolBarcodeQrEcc,
                            barcodeSizePx = ws.toolBarcodeSizePx,
                            barcodeFgArgb = ws.toolBarcodeFgArgb,
                            barcodeBgArgb = ws.toolBarcodeBgArgb
                        )
                    )
                }
            }
            isOcrWorkspace -> {
                val sourceLabel = if (files.size == 1) files.first().displayName
                else strings.ocr.batchOcrSourceName(files.first().displayName, files.size)
                listOf(
                    baseTask(sourceLabel, files.first().format, target, UriCacheRepository.formatBytes(totalSize),
                        files.mapNotNull { it.cachedPath }, resolveOutputBase(firstFileName, target, 0, 1, "${firstBase}_ocr"))
                        .copy(isOcrTask = true, ocrScript = ocrScript)
                )
            }

            isVideoSubtitleMerge -> {
                val videoItem = files.first { it.format.category == MediaCategory.VIDEO }
                val subItem = files.first { it.format.category == MediaCategory.SUBTITLE }
                val videoBase = videoItem.displayName.substringBeforeLast('.')
                listOf(
                    baseTask("${videoItem.displayName} + ${subItem.displayName}", videoItem.format, target,
                        UriCacheRepository.formatBytes(videoItem.sizeBytes + subItem.sizeBytes),
                        listOfNotNull(videoItem.cachedPath, subItem.cachedPath),
                        resolveOutputBase(videoItem.displayName, target, 0, 1, "${videoBase}_sub"))
                        .copy(videoAction = VideoTaskAction.MERGE_SUBTITLE, videoSubtitleBurnIn = ws.toolVideoSubtitleBurnIn)
                )
            }

            isStitchImage -> listOf(
                baseTask(strings.batchStitchSourceName(files.first().displayName, files.size), files.first().format, target,
                    UriCacheRepository.formatBytes(totalSize), files.mapNotNull { it.cachedPath },
                    resolveOutputBase(firstFileName, target, 0, 1, "${firstBase}_stitch_${files.size}"))
                    .copy(isStitchImage = true, stitchOrientation = ws.toolStitchOrientation)
            )

            isPdfMerge -> listOf(
                baseTask(strings.batchPdfMergeSourceName(files.first().displayName, files.size), FileFormat.PDF, FileFormat.PDF,
                    UriCacheRepository.formatBytes(totalSize), files.mapNotNull { it.cachedPath },
                    resolveOutputBase(firstFileName, FileFormat.PDF, 0, 1, "${firstBase}_merged_${files.size}"))
                    .copy(pdfAction = PdfTaskAction.MERGE_PDFS)
            )

            isPdfSplit -> files.mapIndexed { idx, file ->
                val action = if (ws.toolPdfSplitByChunks) PdfTaskAction.SPLIT_CHUNKS else PdfTaskAction.SPLIT_RANGE
                val outFmt = if (ws.toolPdfSplitByChunks) FileFormat.ZIP else FileFormat.PDF
                baseTask(file.displayName, FileFormat.PDF, outFmt,
                    file.sizeFormatted, listOfNotNull(file.cachedPath),
                    resolveOutputBase(file.displayName, outFmt, idx, files.size, "${file.displayName.substringBeforeLast('.')}_split"))
                    .copy(pdfAction = action, pdfSplitSpec = ws.toolPdfSplitRange, pdfSplitChunkSize = ws.toolPdfSplitChunkSize)
            }

            isPdfLongImage -> files.mapIndexed { idx, file ->
                baseTask(file.displayName, FileFormat.PDF, target, file.sizeFormatted, listOfNotNull(file.cachedPath),
                    resolveOutputBase(file.displayName, target, idx, files.size, "${file.displayName.substringBeforeLast('.')}_long"))
                    .copy(pdfAction = PdfTaskAction.LONG_IMAGE)
            }

            isPdfOrganize -> {
                val first = files.first()
                val label = if (files.size == 1) first.displayName else "${first.displayName} (+${files.size - 1})"
                listOf(
                    baseTask(
                        label,
                        FileFormat.PDF,
                        FileFormat.PDF,
                        UriCacheRepository.formatBytes(totalSize),
                        files.mapNotNull { it.cachedPath },
                        resolveOutputBase(first.displayName, FileFormat.PDF, 0, 1, "${first.displayName.substringBeforeLast('.')}_organized")
                    ).copy(
                        pdfAction = PdfTaskAction.ORGANIZE_PAGES,
                        pdfPagePlanSpec = PdfToolbox.encodePagePlan(ws.toolPdfPagePlan),
                        pdfOutlineSpec = PdfToolbox.encodeOutlineSpec(ws.toolPdfOutlineBookmarks)
                    )
                )
            }

            isPdfProtect -> files.mapIndexed { idx, file ->
                val suffix = if (ws.toolPdfUnlockMode) "_unlocked" else "_locked"
                val action = if (ws.toolPdfUnlockMode) PdfTaskAction.UNLOCK_PDF else PdfTaskAction.ENCRYPT_PDF
                baseTask(file.displayName, FileFormat.PDF, FileFormat.PDF, file.sizeFormatted,
                    listOfNotNull(file.cachedPath),
                    resolveOutputBase(file.displayName, FileFormat.PDF, idx, files.size, "${file.displayName.substringBeforeLast('.')}$suffix"))
                    .copy(pdfAction = action, pdfProtectPassword = archivePassword)
            }

            isPdfWatermark -> files.mapIndexed { idx, file ->
                val wm = ws.toolPdfWatermarkOptions
                baseTask(file.displayName, FileFormat.PDF, FileFormat.PDF, file.sizeFormatted,
                    listOfNotNull(file.cachedPath),
                    resolveOutputBase(file.displayName, FileFormat.PDF, idx, files.size, "${file.displayName.substringBeforeLast('.')}_watermark"))
                    .copy(pdfAction = PdfTaskAction.WATERMARK_PDF,
                        pdfWatermarkText = wm.text.ifBlank { strings.track1.pdfWatermarkDefaultText },
                        pdfWatermarkOpacity = wm.opacity, pdfWatermarkAngle = wm.angleDegrees,
                        pdfWatermarkFontSize = wm.fontSizeSp, pdfWatermarkTiled = wm.tiled,
                        pdfWatermarkColorArgb = wm.colorArgb)
            }

            isImageWatermark -> {
                val wm = ws.toolPdfWatermarkOptions
                files.mapIndexed { idx, file ->
                    val defaultBase = "${file.displayName.substringBeforeLast('.')}_watermark"
                    baseTask(file.displayName, file.format, target, file.sizeFormatted, listOfNotNull(file.cachedPath),
                        resolveBatchBase(file, target, idx, files.size, defaultBase), file.sizeBytes)
                        .copy(isImageWatermark = true,
                            pdfWatermarkText = wm.text.ifBlank { strings.track1.pdfWatermarkDefaultText },
                            pdfWatermarkOpacity = wm.opacity, pdfWatermarkAngle = wm.angleDegrees,
                            pdfWatermarkFontSize = wm.fontSizeSp, pdfWatermarkTiled = wm.tiled,
                            pdfWatermarkColorArgb = wm.colorArgb)
                }
            }

            isPdfPageNumber -> files.mapIndexed { idx, file ->
                val defaultBase = "${file.displayName.substringBeforeLast('.')}_numbered"
                baseTask(file.displayName, FileFormat.PDF, FileFormat.PDF, file.sizeFormatted, listOfNotNull(file.cachedPath),
                    resolveBatchBase(file, FileFormat.PDF, idx, files.size, defaultBase), file.sizeBytes)
                    .copy(pdfAction = PdfTaskAction.ADD_PAGE_NUMBERS,
                        pdfPageNumberFormat = ws.toolPdfPageNumberFormat,
                        pdfPageNumberPosition = ws.toolPdfPageNumberPosition,
                        pdfPageNumberFontSize = ws.toolPdfPageNumberFontSize,
                        pdfPageNumberMarginPt = ws.toolPdfPageNumberMarginPt,
                        pdfPageNumberSkipFirst = ws.toolPdfPageNumberSkipFirst)
            }

            isImageGridSplit -> files.mapIndexed { idx, file ->
                val defaultBase = file.displayName.substringBeforeLast('.')
                baseTask(file.displayName, file.format, target, file.sizeFormatted, listOfNotNull(file.cachedPath),
                    resolveBatchBase(file, FileFormat.ZIP, idx, files.size, defaultBase), file.sizeBytes)
                    .copy(isImageGridSplit = true, imageGridMode = ws.toolImageGridMode)
            }

            isScanEnhance -> if (target == FileFormat.PDF) {
                val srcLabel = if (files.size == 1) files.first().displayName
                else strings.batchImagePdfSourceName(files.first().displayName, files.size)
                listOf(
                    baseTask(srcLabel, files.first().format, FileFormat.PDF, UriCacheRepository.formatBytes(totalSize),
                        files.mapNotNull { it.cachedPath }, resolveOutputBase(firstFileName, FileFormat.PDF, 0, 1, "${firstBase}_scan"), totalSize)
                        .copy(pdfAction = PdfTaskAction.SCAN_ENHANCE, scanEnhanceMode = ws.toolScanEnhanceMode,
                            scanContrastBoost = ws.toolScanContrastBoost,
                            scanPerspectiveQuadSpec = ws.toolScanPerspectiveQuad.encode(),
                            enableScannedPdfOcr = scannedPdfOcr, ocrScript = ocrScript)
                )
            } else {
                files.mapIndexed { idx, file ->
                    val defaultBase = "${file.displayName.substringBeforeLast('.')}_scan"
                    baseTask(file.displayName, file.format, target, file.sizeFormatted, listOfNotNull(file.cachedPath),
                        resolveBatchBase(file, target, idx, files.size, defaultBase), file.sizeBytes)
                        .copy(pdfAction = PdfTaskAction.SCAN_ENHANCE, scanEnhanceMode = ws.toolScanEnhanceMode,
                            scanContrastBoost = ws.toolScanContrastBoost,
                            scanPerspectiveQuadSpec = if (idx == 0) ws.toolScanPerspectiveQuad.encode() else "")
                }
            }

            isA4Layout -> {
                val srcLabel = if (files.size == 1) files.first().displayName
                else strings.batchImagePdfSourceName(files.first().displayName, files.size)
                listOf(
                    baseTask(srcLabel, files.first().format, target, UriCacheRepository.formatBytes(totalSize),
                        files.mapNotNull { it.cachedPath }, resolveOutputBase(firstFileName, target, 0, 1, "${firstBase}_a4"), totalSize)
                        .copy(pdfAction = PdfTaskAction.A4_LAYOUT, a4LayoutMode = ws.toolA4LayoutMode,
                            a4MarginPreset = ws.toolA4MarginPreset, a4ShowCutLines = ws.toolA4ShowCutLines,
                            a4WatermarkText = ws.toolA4WatermarkText.trim())
                )
            }

            isPdfSign -> {
                val file = files.first()
                listOf(
                    baseTask(file.displayName, FileFormat.PDF, FileFormat.PDF, file.sizeFormatted,
                        listOfNotNull(file.cachedPath),
                        resolveOutputBase(file.displayName, FileFormat.PDF, 0, 1, "${file.displayName.substringBeforeLast('.')}_signed"),
                        file.sizeBytes)
                        .copy(pdfAction = PdfTaskAction.SIGN_PDF, pdfSignImagePath = ws.toolPdfSignImagePath,
                            pdfSignPageIndex = ws.toolPdfSignPageIndex, pdfSignPageScope = ws.toolPdfSignPageScope,
                            pdfSignDateFormat = ws.toolPdfSignDateFormat, pdfSignCenterXRatio = ws.toolPdfSignCenterXRatio,
                            pdfSignCenterYRatio = ws.toolPdfSignCenterYRatio, pdfSignWidthRatio = ws.toolPdfSignWidthRatio)
                )
            }

            isPrivacyRedact -> {
                val file = files.first()
                val boxes = ws.toolRedactionOps.mapNotNull { (it as? RedactionOp.BoxOp)?.box }
                val strokes = ws.toolRedactionOps.mapNotNull { (it as? RedactionOp.StrokeOp)?.stroke }
                listOf(
                    baseTask(file.displayName, file.format, target, file.sizeFormatted,
                        listOfNotNull(file.cachedPath),
                        resolveOutputBase(file.displayName, target, 0, 1, "${file.displayName.substringBeforeLast('.')}_redacted"),
                        file.sizeBytes)
                        .copy(pdfAction = PdfTaskAction.PRIVACY_REDACT,
                            redactionSpec = RedactionBox.encodeList(boxes),
                            redactionStrokesSpec = RedactionStroke.encodeList(strokes))
                )
            }

            isMetadataScrub -> {
                val allImages = files.all { it.format.category == MediaCategory.IMAGE }
                files.mapIndexed { idx, file ->
                    val effectiveTarget = if (allImages && target.category == MediaCategory.IMAGE) target else file.format
                    val defaultBase = "${file.displayName.substringBeforeLast('.')}_clean"
                    baseTask(file.displayName, file.format, effectiveTarget, file.sizeFormatted, listOfNotNull(file.cachedPath),
                        resolveBatchBase(file, effectiveTarget, idx, files.size, defaultBase), file.sizeBytes)
                        .copy(isMetadataScrub = true)
                }
            }

            isMediaConcat -> listOf(
                baseTask(strings.track1.batchMediaConcatSourceName(files.first().displayName, files.size), files.first().format, target,
                    UriCacheRepository.formatBytes(totalSize), files.mapNotNull { it.cachedPath },
                    resolveOutputBase(firstFileName, target, 0, 1, "${firstBase}_concat_${files.size}"))
                    .copy(videoAction = VideoTaskAction.CONCAT_MEDIA)
            )

            isMultiImageToPdf -> listOf(
                baseTask(strings.batchImagePdfSourceName(files.first().displayName, files.size), files.first().format, FileFormat.PDF,
                    UriCacheRepository.formatBytes(totalSize), files.mapNotNull { it.cachedPath },
                    resolveOutputBase(firstFileName, FileFormat.PDF, 0, 1, "${firstBase}_merged_${files.size}p"))
                    .copy(isMergedPdf = true, imageEditOptions = imageEditOptions)
            )

            isArchivePack -> {
                val folderRoot = files.firstNotNullOfOrNull { it.relativePath?.substringBefore('/') }
                val packSourceLabel = if (!folderRoot.isNullOrBlank()) strings.batchFolderArchiveSourceName(folderRoot, files.size)
                else strings.batchFilesArchiveSourceName(files.first().displayName, files.size)
                listOf(
                    baseTask(packSourceLabel, files.first().format, target, UriCacheRepository.formatBytes(totalSize),
                        files.mapNotNull { it.cachedPath },
                        resolveOutputBase(firstFileName, target, 0, 1, folderRoot ?: "${firstBase}_pack_${files.size}"))
                        .copy(archiveEntryNames = files.map { it.relativePath ?: it.displayName },
                            isArchivePack = true, archivePassword = archivePassword)
                )
            }

            isFolderBatchConvert -> {
                val validFiles = files.filter { !it.cachedPath.isNullOrBlank() }.ifEmpty { files }
                val validSize = validFiles.sumOf { it.sizeBytes }
                val rootFolderName = validFiles.firstNotNullOfOrNull { it.relativePath?.substringBefore('/') }
                    ?.takeIf { it.isNotBlank() }
                    ?: firstBase
                val isAvTarget = target.category in setOf(MediaCategory.AUDIO, MediaCategory.VIDEO)
                val isAnimTarget = activeTool == ToolWorkspaceId.CATEGORY_VIDEO &&
                    target in setOf(FileFormat.GIF, FileFormat.APNG, FileFormat.WEBP)
                val isAvWorkspace = activeTool == ToolWorkspaceId.CATEGORY_AUDIO ||
                    activeTool == ToolWorkspaceId.CATEGORY_VIDEO
                val isAudioWorkspace = activeTool == ToolWorkspaceId.CATEGORY_AUDIO
                val isVideoWorkspace = activeTool == ToolWorkspaceId.CATEGORY_VIDEO
                listOf(
                    baseTask(
                        sourceName = "$rootFolderName (${validFiles.size})${strings.v131.folderBatchTitleSuffix}",
                        sourceFormat = validFiles.first().format,
                        targetFormat = target,
                        fileSizeText = UriCacheRepository.formatBytes(validSize),
                        sourcePaths = validFiles.mapNotNull { it.cachedPath },
                        outputBaseName = resolveOutputBase(firstFileName, target, 0, 1, rootFolderName),
                        sourceSizeBytes = validSize
                    ).copy(
                        archiveEntryNames = validFiles.map { it.relativePath ?: it.displayName },
                        isFolderBatchConvert = true,
                        enableScannedPdfOcr = target in PDF_OCR_ELIGIBLE_TARGETS && scannedPdfOcr,
                        ocrScript = ocrScript,
                        imageEditOptions = imageEditOptions,
                        animatedFps = if (isAnimTarget) ws.toolAnimatedFps else 0,
                        animatedMaxWidth = if (isAnimTarget) ws.toolAnimatedMaxWidth else 0,
                        mediaSpeed = if (isAvWorkspace && isAvTarget) ws.toolMediaSpeed else 1.0f,
                        mediaVolumePercent = if (isAvWorkspace && isAvTarget) ws.toolMediaVolumePercent else 100,
                        audioFadeInSec = if (isAudioWorkspace && isAvTarget) ws.toolAudioFadeInSec else 0f,
                        audioFadeOutSec = if (isAudioWorkspace && isAvTarget) ws.toolAudioFadeOutSec else 0f,
                        audioNormalizeLoudness = isAudioWorkspace && isAvTarget && ws.toolAudioNormalizeLoudness,
                        audioDenoise = isAudioWorkspace && isAvTarget && ws.toolAudioDenoise,
                        videoRotation = if (isVideoWorkspace && target.category == MediaCategory.VIDEO) {
                            ws.toolVideoRotation
                        } else {
                            VideoRotationOption.NONE
                        },
                        videoCropAspect = if (isVideoWorkspace && target.category == MediaCategory.VIDEO) {
                            ws.toolVideoCropAspect
                        } else {
                            VideoCropAspect.NONE
                        }
                    )
                )
            }

            else -> {
                val targetList = if (isVideoSubtitleExtract) files.filter { it.format.category == MediaCategory.VIDEO } else files
                val animTools = setOf(FileFormat.GIF, FileFormat.APNG, FileFormat.WEBP)
                val avSpeedTools = setOf(
                    ToolWorkspaceId.CATEGORY_AUDIO, ToolWorkspaceId.CATEGORY_VIDEO,
                    ToolWorkspaceId.WORKFLOW_EXTRACT_AUDIO, ToolWorkspaceId.WORKFLOW_MEDIA_TRIM
                )
                val audioTools = setOf(
                    ToolWorkspaceId.CATEGORY_AUDIO, ToolWorkspaceId.WORKFLOW_EXTRACT_AUDIO, ToolWorkspaceId.WORKFLOW_MEDIA_TRIM
                )
                val videoGeoTools = setOf(
                    ToolWorkspaceId.CATEGORY_VIDEO, ToolWorkspaceId.WORKFLOW_VIDEO_COMPRESS, ToolWorkspaceId.WORKFLOW_MEDIA_TRIM
                )
                targetList.mapIndexed { idx, file ->
                    val effectiveTarget = when {
                        isExtractArchive -> file.format
                        videoAction == VideoTaskAction.EXTRACT_SINGLE_FRAME ->
                            if (ws.toolVideoFrameOutputPng) FileFormat.PNG else FileFormat.JPG
                        videoAction == VideoTaskAction.EXTRACT_FRAMES -> FileFormat.ZIP
                        else -> target
                    }
                    val defaultFallback = if (isExtractArchive) {
                        "${OutputNameTemplate.stripKnownExtension(file.displayName)}_extracted"
                    } else {
                        OutputNameTemplate.stripKnownExtension(file.displayName)
                    }
                    val resolvedBaseName = resolveOutputBase(
                        originalDisplayName = file.displayName,
                        targetFmt = effectiveTarget,
                        idx = idx,
                        totalCount = targetList.size,
                        defaultBase = defaultFallback,
                        isExtract = isExtractArchive
                    )
                    val isAnim = fromToolWorkspace && effectiveTarget in animTools &&
                        (activeTool == ToolWorkspaceId.WORKFLOW_VIDEO_GIF || file.format.category == MediaCategory.VIDEO)
                    val isAvTarget = effectiveTarget.category in setOf(MediaCategory.AUDIO, MediaCategory.VIDEO)
                    val applyAvSpeed = fromToolWorkspace && activeTool in avSpeedTools && isAvTarget
                    val applyAudioFx = fromToolWorkspace && activeTool in audioTools && isAvTarget
                    val applyVideoGeo = fromToolWorkspace && activeTool in videoGeoTools &&
                        effectiveTarget.category == MediaCategory.VIDEO
                    baseTask(file.displayName, file.format, effectiveTarget, file.sizeFormatted,
                        listOfNotNull(file.cachedPath), resolvedBaseName, file.sizeBytes).copy(
                        isExtractArchive = isExtractArchive,
                        archiveSelectedEntries = if (isExtractArchive && targetList.size == 1 &&
                            ws.toolArchiveEntries.isNotEmpty() && ws.toolArchiveSelectedPaths.size < ws.toolArchiveEntries.size
                        ) ws.toolArchiveSelectedPaths.toList() else emptyList(),
                        isLivePhotoExtract = isLivePhotoExtract,
                        videoAction = videoAction,
                        videoTargetHeight = ws.toolVideoTargetHeight,
                        videoTargetSizeMb = if (activeTool == ToolWorkspaceId.WORKFLOW_VIDEO_COMPRESS) ws.toolVideoTargetSizeMb else 0f,
                        videoSubtitleBurnIn = ws.toolVideoSubtitleBurnIn,
                        mediaTrimStartMs = if (activeTool == ToolWorkspaceId.WORKFLOW_MEDIA_TRIM) ws.toolMediaTrimStartMs else 0L,
                        mediaTrimEndMs = if (activeTool == ToolWorkspaceId.WORKFLOW_MEDIA_TRIM) ws.toolMediaTrimEndMs else 0L,
                        mediaTrimAccurate = activeTool == ToolWorkspaceId.WORKFLOW_MEDIA_TRIM && ws.toolMediaTrimAccurate,
                        mediaSplitSegmentsSpec = if (videoAction == VideoTaskAction.SPLIT_SEGMENTS) {
                            VideoToolbox.encodeMediaSplitSegments(ws.toolMediaSplitSegments)
                        } else {
                            ""
                        },
                        videoFrameTimestampMs = if (videoAction == VideoTaskAction.EXTRACT_SINGLE_FRAME) {
                            ws.toolVideoFrameTimestampMs
                        } else {
                            0L
                        },
                        videoFrameIntervalSec = if (videoAction == VideoTaskAction.EXTRACT_FRAMES) {
                            ws.toolVideoFrameIntervalSec
                        } else {
                            0f
                        },
                        videoFrameOutputPng = activeTool == ToolWorkspaceId.WORKFLOW_VIDEO_FRAMES && ws.toolVideoFrameOutputPng,
                        animatedFps = if (isAnim) ws.toolAnimatedFps else 0,
                        animatedMaxWidth = if (isAnim) ws.toolAnimatedMaxWidth else 0,
                        mediaSpeed = if (applyAvSpeed) ws.toolMediaSpeed else 1.0f,
                        mediaVolumePercent = if (applyAvSpeed) ws.toolMediaVolumePercent else 100,
                        audioFadeInSec = if (applyAudioFx) ws.toolAudioFadeInSec else 0f,
                        audioFadeOutSec = if (applyAudioFx) ws.toolAudioFadeOutSec else 0f,
                        audioNormalizeLoudness = applyAudioFx && ws.toolAudioNormalizeLoudness,
                        audioDenoise = applyAvSpeed && ws.toolAudioDenoise,
                        videoRotation = if (applyVideoGeo) ws.toolVideoRotation else VideoRotationOption.NONE,
                        videoCropAspect = if (applyVideoGeo) ws.toolVideoCropAspect else VideoCropAspect.NONE,
                        archivePassword = archivePassword,
                        enableScannedPdfOcr = !isExtractArchive && file.format == FileFormat.PDF &&
                            target in PDF_OCR_ELIGIBLE_TARGETS && scannedPdfOcr,
                        ocrScript = ocrScript,
                        imageEditOptions = if (!isExtractArchive && file.format.category == MediaCategory.IMAGE) {
                            imageEditOptions
                        } else {
                            ImageEditOptions()
                        }
                    )
                }
            }
        }
    }
}
