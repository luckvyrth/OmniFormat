package com.omniformat.app.data.engine

import android.content.Context
import com.omniformat.app.data.io.FormatSniffer
import com.omniformat.app.data.io.MediaStoreOutputWriter
import com.omniformat.app.data.io.OutputFileResult
import com.omniformat.app.domain.model.ConversionError
import com.omniformat.app.domain.model.ConversionException
import com.omniformat.app.domain.model.ConversionTask
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.MediaCategory
import com.omniformat.app.domain.model.PdfTaskAction
import com.omniformat.app.domain.model.VideoTaskAction
import com.omniformat.app.domain.routing.RoutePlanner
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Picks the engine for a [ConversionTask], runs it into a temp file and publishes the result
 * to Download/OmniFormat/. Inspired by Filee's JobQueue: intermediate files live in a private
 * work folder and are always removed, the source is never overwritten.
 */
@Singleton
class ConversionCoordinator @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val imageConverter: ImageConverter,
    private val documentConverter: DocumentConverter,
    private val mediaConverter: MediaConverter,
    private val subtitleConverter: SubtitleConverter,
    private val dataConverter: DataConverter,
    private val archiveConverter: ArchiveConverter,
    private val pdfToolbox: PdfToolbox,
    private val videoToolbox: VideoToolbox,
    private val officeDocumentEngine: OfficeDocumentEngine,
    private val specializedDocumentEngine: SpecializedDocumentEngine,
    private val imagePrivacyAndLivePhotoEngine: ImagePrivacyAndLivePhotoEngine,
    private val offlineOcrEngine: OfflineOcrEngine,
    private val fontConverter: FontConverter,
    private val documentSuiteEngine: DocumentSuiteEngine,
    private val privacySecurityEngine: PrivacySecurityEngine,
    private val pipelineExecutor: PipelineExecutor,
    private val outputWriter: MediaStoreOutputWriter
) {
    /**
     * Serialises heavy conversions across all batches so two large videos or images are never
     * decoded at the same time (OOM protection).
     */
    val engineLock = Mutex()

    private val exportTempDir: File
        get() = File(context.cacheDir, "export_temp").apply { mkdirs() }

    suspend fun execute(
        task: ConversionTask,
        onStatusDetail: ((String?) -> Unit)? = null,
        onProgress: (Float) -> Unit
    ): OutputFileResult = withContext(Dispatchers.IO) {
        val sources = task.sourcePaths.map(::File)
        if (sources.isEmpty() || sources.any { !it.exists() || !it.isFile || !it.canRead() }) {
            throw ConversionException(ConversionError.SourceMissing)
        }

        val target = task.targetFormat
        val tempOut = File(exportTempDir, "${UUID.randomUUID()}.${target.extension}")
        var exportFile: File = tempOut
        var extensionOverride: String? = null
        var mimeTypeOverride: String? = null
        var finalBaseName = task.outputBaseName.ifBlank { task.sourceName.substringBeforeLast('.') }
        val progress = throttle(onProgress)
        val intermediateFiles = mutableListOf<File>()

        try {
            val isStandardSingle = task.pipelineSpecJson.isBlank() &&
                task.pdfAction == PdfTaskAction.NONE &&
                task.videoAction == VideoTaskAction.NONE &&
                !task.isOcrTask &&
                !task.isMetadataScrub &&
                !task.isMergedPdf &&
                !task.isStitchImage &&
                !task.isImageWatermark &&
                !task.isImageGridSplit &&
                !task.isLivePhotoExtract &&
                !task.isExtractArchive &&
                !task.isArchivePack &&
                task.sourceFormat != FileFormat.LIVP &&
                sources.size == 1 &&
                target.category != MediaCategory.ARCHIVE
            val plannedRoute = if (isStandardSingle) {
                RoutePlanner.findRoute(task.sourceFormat, target, allowSameFormat = true)
            } else {
                emptyList()
            }

            if (task.pipelineSpecJson.isNotBlank()) {
                val pipelineJson = try {
                    org.json.JSONObject(task.pipelineSpecJson)
                } catch (e: org.json.JSONException) {
                    throw ConversionException(ConversionError.InvalidPipelineConfig, e)
                }
                val parsedPipeline = com.omniformat.app.domain.model.ConversionPipeline.fromJson(pipelineJson)
                    ?: throw ConversionException(ConversionError.InvalidPipelineConfig)
                val outcome = pipelineExecutor.execute(
                    sources = sources.map { it to detectFormat(it) },
                    pipeline = parsedPipeline,
                    quality = task.quality,
                    outputFile = tempOut,
                    archivePassword = task.archivePassword,
                    pdfPassword = task.pdfProtectPassword,
                    defaultWatermarkText = task.pdfWatermarkText.ifBlank { "OmniFormat" },
                    onStatusDetail = onStatusDetail,
                    onProgress = progress
                )
                exportFile = outcome.outputFile
                extensionOverride = outcome.extensionOverride
                mimeTypeOverride = outcome.mimeTypeOverride
            } else if (plannedRoute.size > 2) {
                var currentFile = sources.first()
                var imageEditsApplied = false
                val hopCount = plannedRoute.size - 1
                for (i in 0 until hopCount) {
                    val hopFrom = plannedRoute[i]
                    val hopTo = plannedRoute[i + 1]
                    val isFinalHop = i == hopCount - 1
                    val hopOut = if (isFinalHop) {
                        tempOut
                    } else {
                        File(exportTempDir, "${UUID.randomUUID()}.${hopTo.extension}").also {
                            intermediateFiles += it
                        }
                    }
                    val hopBase = i.toFloat() / hopCount * 0.94f
                    val hopSpan = 0.94f / hopCount
                    val applyEditsThisHop = !imageEditsApplied
                    val outcome = runSingleStandardHop(
                        sourceFile = currentFile,
                        sourceFormat = hopFrom,
                        targetFormat = hopTo,
                        task = task,
                        outputFile = hopOut,
                        baseTitle = finalBaseName,
                        applyImageEdits = applyEditsThisHop,
                        onProgress = { p -> progress(hopBase + hopSpan * p) }
                    )
                    if (outcome != null) {
                        imageEditsApplied = true
                    }
                    if (!isFinalHop && outcome?.extensionOverride != null) {
                        throw ConversionException(
                            ConversionError.UnsupportedConversion(
                                sourceLabel = ".${outcome.extensionOverride}",
                                targetLabel = target.label
                            )
                        )
                    }
                    if (isFinalHop && outcome != null) {
                        exportFile = outcome.outputFile
                        extensionOverride = outcome.extensionOverride
                        mimeTypeOverride = outcome.mimeTypeOverride
                        if (outcome.baseNameSuffix.isNotEmpty()) {
                            finalBaseName += outcome.baseNameSuffix
                        }
                    }
                    currentFile = outcome?.outputFile ?: hopOut
                }
            } else {
                when (engineFor(task)) {
                Engine.OCR -> {
                    val ocrSources = sources.map { it to detectFormat(it) }
                    val pageCallback: ((Int, Int) -> Unit)? = onStatusDetail?.let { cb ->
                        { cur, tot -> cb("OCR $cur / $tot") }
                    }
                    when (target) {
                        FileFormat.PDF -> offlineOcrEngine.runOcrToSearchablePdf(
                            sources = ocrSources,
                            quality = task.quality,
                            outputFile = tempOut,
                            script = task.ocrScript,
                            onPageProgress = pageCallback,
                            onProgress = progress
                        )
                        FileFormat.DOCX -> {
                            val blocks = offlineOcrEngine.runOcrToDocxBlocks(
                                sources = ocrSources,
                                script = task.ocrScript,
                                onPageProgress = pageCallback,
                                onProgress = { p -> progress(p * 0.88f) }
                            )
                            officeDocumentEngine.writeDocxBlocks(blocks, tempOut)
                            progress(0.95f)
                        }
                        FileFormat.TXT, FileFormat.MARKDOWN -> offlineOcrEngine.runOcrToTextOrMarkdown(
                            sources = ocrSources,
                            targetFormat = target,
                            outputFile = tempOut,
                            script = task.ocrScript,
                            onPageProgress = pageCallback,
                            onProgress = progress
                        )
                        else -> throw ConversionException(
                            ConversionError.UnsupportedConversion(
                                sourceLabel = "OCR",
                                targetLabel = target.label
                            )
                        )
                    }
                }

                Engine.MERGE_PDF -> imageConverter.mergeImagesToPdf(
                    sources = sources.map { it to detectFormat(it) },
                    quality = task.quality,
                    outputFile = tempOut,
                    splitLongImages = task.imageEditOptions.splitLongImageToA4Pages,
                    onProgress = progress
                )

                Engine.STITCH_IMAGE -> imageConverter.stitchImages(
                    sources = sources.map { it to detectFormat(it) },
                    orientation = task.stitchOrientation,
                    targetFormat = target,
                    quality = task.quality,
                    outputFile = tempOut,
                    onProgress = progress
                )

                Engine.IMAGE_WATERMARK -> imageConverter.watermarkImage(
                    sourceFile = sources.first(),
                    sourceFormat = task.sourceFormat,
                    targetFormat = target,
                    text = task.pdfWatermarkText,
                    opacity = task.pdfWatermarkOpacity,
                    angleDegrees = task.pdfWatermarkAngle,
                    fontSizeSp = task.pdfWatermarkFontSize,
                    tiled = task.pdfWatermarkTiled,
                    colorArgb = task.pdfWatermarkColorArgb,
                    quality = task.quality,
                    outputFile = tempOut,
                    onProgress = progress
                )

                Engine.IMAGE_GRID -> {
                    val outcome = imageConverter.splitImageToGridZip(
                        sourceFile = sources.first(),
                        sourceFormat = task.sourceFormat,
                        targetFormat = target,
                        gridMode = task.imageGridMode,
                        quality = task.quality,
                        outputFile = tempOut,
                        onProgress = progress
                    )
                    exportFile = outcome.outputFile
                    extensionOverride = outcome.extensionOverride
                    mimeTypeOverride = outcome.mimeTypeOverride
                    if (outcome.baseNameSuffix.isNotEmpty()) {
                        finalBaseName += outcome.baseNameSuffix
                    }
                }

                Engine.PDF_TOOLBOX -> {
                    val action = when {
                        task.pdfAction != PdfTaskAction.NONE -> task.pdfAction
                        sources.size > 1 -> PdfTaskAction.MERGE_PDFS
                        else -> PdfTaskAction.COMPRESS_PDF
                    }
                    when (action) {
                        PdfTaskAction.MERGE_PDFS -> pdfToolbox.mergePdfs(sources, tempOut, progress)
                        PdfTaskAction.COMPRESS_PDF -> pdfToolbox.compressPdf(sources.first(), task.quality, tempOut, progress)
                        PdfTaskAction.SPLIT_RANGE -> pdfToolbox.splitPdfByRanges(sources.first(), task.pdfSplitSpec, tempOut, progress)
                        PdfTaskAction.SPLIT_CHUNKS -> {
                            pdfToolbox.splitPdfByChunkSize(
                                sourceFile = sources.first(),
                                pagesPerChunk = task.pdfSplitChunkSize,
                                baseName = finalBaseName,
                                outputZipFile = tempOut,
                                onProgress = progress
                            )
                            extensionOverride = "zip"
                            mimeTypeOverride = "application/zip"
                        }
                        PdfTaskAction.LONG_IMAGE -> imageConverter.renderPdfToLongImage(
                            pdfFile = sources.first(),
                            targetFormat = target,
                            quality = task.quality,
                            outputFile = tempOut,
                            onProgress = progress
                        )
                        PdfTaskAction.ORGANIZE_PAGES -> pdfToolbox.organizePdf(
                            sourceFile = sources.first(),
                            pagePlanSpec = task.pdfPagePlanSpec,
                            outputFile = tempOut,
                            onProgress = progress
                        )
                        PdfTaskAction.ENCRYPT_PDF -> pdfToolbox.encryptPdf(
                            sourceFile = sources.first(),
                            password = task.archivePassword,
                            outputFile = tempOut,
                            onProgress = progress
                        )
                        PdfTaskAction.UNLOCK_PDF -> pdfToolbox.unlockPdf(
                            sourceFile = sources.first(),
                            password = task.archivePassword,
                            outputFile = tempOut,
                            onProgress = progress
                        )
                        PdfTaskAction.WATERMARK_PDF -> pdfToolbox.watermarkPdf(
                            sourceFile = sources.first(),
                            text = task.pdfWatermarkText,
                            opacity = task.pdfWatermarkOpacity,
                            angleDegrees = task.pdfWatermarkAngle,
                            fontSizeSp = task.pdfWatermarkFontSize,
                            tiled = task.pdfWatermarkTiled,
                            outputFile = tempOut,
                            onProgress = progress
                        )
                        PdfTaskAction.SCAN_ENHANCE -> {
                            val pairs = sources.map { it to detectFormat(it) }
                            val extOverride = documentSuiteEngine.runScanEnhance(
                                sources = pairs,
                                targetFormat = target,
                                mode = task.scanEnhanceMode,
                                contrastBoost = task.scanContrastBoost,
                                quality = task.quality,
                                enableSearchableOcr = task.enableScannedPdfOcr,
                                ocrScript = task.ocrScript,
                                outputFile = tempOut,
                                perspectiveQuad = com.omniformat.app.domain.model.PerspectiveQuad.decode(task.scanPerspectiveQuadSpec),
                                onStatusDetail = onStatusDetail,
                                onProgress = progress
                            )
                            if (extOverride != null) {
                                extensionOverride = extOverride
                                mimeTypeOverride = "application/zip"
                            }
                        }
                        PdfTaskAction.A4_LAYOUT -> {
                            val pairs = sources.map { it to detectFormat(it) }
                            val extOverride = documentSuiteEngine.runA4Layout(
                                sources = pairs,
                                targetFormat = target,
                                mode = task.a4LayoutMode,
                                showCutLines = task.a4ShowCutLines,
                                watermarkText = task.a4WatermarkText,
                                quality = task.quality,
                                outputFile = tempOut,
                                marginPreset = task.a4MarginPreset,
                                onStatusDetail = onStatusDetail,
                                onProgress = progress
                            )
                            if (extOverride != null) {
                                extensionOverride = extOverride
                                mimeTypeOverride = "application/zip"
                            }
                        }
                        PdfTaskAction.SIGN_PDF -> {
                            if (task.pdfSignImagePath.isBlank() || !File(task.pdfSignImagePath).isFile) {
                                throw ConversionException(ConversionError.SourceMissing)
                            }
                            pdfToolbox.signPdf(
                                sourceFile = sources.first(),
                                signatureImageFile = File(task.pdfSignImagePath),
                                pageIndex = task.pdfSignPageIndex,
                                scope = task.pdfSignPageScope,
                                centerXRatio = task.pdfSignCenterXRatio,
                                centerYRatio = task.pdfSignCenterYRatio,
                                widthRatio = task.pdfSignWidthRatio,
                                outputFile = tempOut,
                                dateText = task.pdfSignDateFormat.formatDate(),
                                onProgress = progress
                            )
                        }
                        PdfTaskAction.PRIVACY_REDACT -> privacySecurityEngine.runPrivacyRedaction(
                            sourceFile = sources.first(),
                            sourceFormat = task.sourceFormat,
                            targetFormat = target,
                            boxes = com.omniformat.app.domain.model.RedactionBox.decodeList(task.redactionSpec),
                            strokes = com.omniformat.app.domain.model.RedactionStroke.decodeList(task.redactionStrokesSpec),
                            quality = task.quality,
                            outputFile = tempOut,
                            onProgress = progress
                        )
                        PdfTaskAction.ADD_PAGE_NUMBERS -> pdfToolbox.addPageNumbers(
                            sourceFile = sources.first(),
                            format = task.pdfPageNumberFormat,
                            position = task.pdfPageNumberPosition,
                            fontSizePt = task.pdfPageNumberFontSize,
                            marginPt = task.pdfPageNumberMarginPt,
                            skipFirstPage = task.pdfPageNumberSkipFirst,
                            outputFile = tempOut,
                            onProgress = progress
                        )
                        PdfTaskAction.NONE -> Unit
                    }
                }

                Engine.PRIVACY_SECURITY -> privacySecurityEngine.scrubMetadata(
                    sourceFile = sources.first(),
                    sourceFormat = task.sourceFormat,
                    targetFormat = target,
                    quality = task.quality,
                    outputFile = tempOut,
                    onProgress = progress
                )

                Engine.VIDEO_TOOLBOX -> {
                    when (task.videoAction) {
                        VideoTaskAction.MUTE -> videoToolbox.muteVideo(
                            sourceFile = sources.first(),
                            targetFormat = target,
                            quality = task.quality,
                            outputFile = tempOut,
                            onProgress = progress
                        )
                        VideoTaskAction.EXTRACT_FRAMES -> {
                            videoToolbox.extractFramesToZip(
                                sourceFile = sources.first(),
                                quality = task.quality,
                                outputZip = tempOut,
                                onProgress = progress
                            )
                            extensionOverride = "zip"
                            mimeTypeOverride = "application/zip"
                        }
                        VideoTaskAction.COMPRESS -> videoToolbox.compressVideo(
                            sourceFile = sources.first(),
                            targetFormat = target,
                            quality = task.quality,
                            targetMaxHeight = task.videoTargetHeight,
                            outputFile = tempOut,
                            targetSizeMb = task.videoTargetSizeMb,
                            videoRotation = task.videoRotation,
                            videoCropAspect = task.videoCropAspect,
                            audioDenoise = task.audioDenoise,
                            onProgress = progress
                        )
                        VideoTaskAction.MERGE_SUBTITLE -> {
                            val videoSrc = sources.firstOrNull { detectFormat(it).category == MediaCategory.VIDEO }
                                ?: sources.first()
                            val subSrc = sources.firstOrNull { detectFormat(it).category == MediaCategory.SUBTITLE }
                                ?: sources.getOrNull(1)
                                ?: throw ConversionException(ConversionError.MissingSubtitleFile)
                            videoToolbox.mergeSubtitleIntoVideo(
                                videoFile = videoSrc,
                                subtitleFile = subSrc,
                                targetFormat = target,
                                quality = task.quality,
                                burnIn = task.videoSubtitleBurnIn,
                                outputFile = tempOut,
                                onProgress = progress
                            )
                        }
                        VideoTaskAction.TRIM_MEDIA -> videoToolbox.trimMedia(
                            sourceFile = sources.first(),
                            sourceFormat = task.sourceFormat,
                            targetFormat = target,
                            startMs = task.mediaTrimStartMs,
                            endMs = task.mediaTrimEndMs,
                            accurateReencode = task.mediaTrimAccurate,
                            quality = task.quality,
                            outputFile = tempOut,
                            mediaSpeed = task.mediaSpeed,
                            mediaVolumePercent = task.mediaVolumePercent,
                            audioFadeInSec = task.audioFadeInSec,
                            audioFadeOutSec = task.audioFadeOutSec,
                            audioNormalizeLoudness = task.audioNormalizeLoudness,
                            audioDenoise = task.audioDenoise,
                            videoRotation = task.videoRotation,
                            videoCropAspect = task.videoCropAspect,
                            onProgress = progress
                        )
                        VideoTaskAction.CONCAT_MEDIA -> videoToolbox.concatMedia(
                            sources = sources,
                            targetFormat = target,
                            quality = task.quality,
                            outputFile = tempOut,
                            onProgress = progress
                        )
                        VideoTaskAction.NONE -> Unit
                    }
                }

                Engine.PACK_ARCHIVE -> {
                    val namedSources = sources.mapIndexed { idx, file ->
                        val entryName = task.archiveEntryNames.getOrNull(idx)
                            ?.takeIf { it.isNotBlank() }
                            ?: if (sources.size == 1) task.sourceName else file.name
                        file to entryName.ifBlank { "file_${idx + 1}" }
                    }
                    archiveConverter.packFiles(
                        sources = namedSources,
                        targetFormat = target,
                        quality = task.quality,
                        outputFile = tempOut,
                        password = task.archivePassword,
                        onProgress = progress
                    )
                }

                Engine.EXTRACT_ARCHIVE -> {
                    val extracted = archiveConverter.extractArchive(
                        sourceFile = sources.first(),
                        sourceFormat = task.sourceFormat,
                        sourceDisplayName = task.sourceName,
                        archiveBaseName = finalBaseName,
                        outputWriter = outputWriter,
                        password = task.archivePassword,
                        selectedEntries = task.archiveSelectedEntries.toSet(),
                        onProgress = progress
                    )
                    onProgress(1f)
                    return@withContext extracted
                }

                Engine.REPACK_ARCHIVE -> archiveConverter.repackArchive(
                    sourceFile = sources.first(),
                    sourceFormat = task.sourceFormat,
                    targetFormat = target,
                    quality = task.quality,
                    outputFile = tempOut,
                    sourceDisplayName = task.sourceName,
                    password = task.archivePassword,
                    onProgress = progress
                )

                Engine.MEDIA -> mediaConverter.convert(
                    source = sources.first(),
                    sourceFormat = task.sourceFormat,
                    targetFormat = target,
                    quality = task.quality,
                    output = tempOut,
                    animatedFps = task.animatedFps,
                    animatedMaxWidth = task.animatedMaxWidth,
                    mediaSpeed = task.mediaSpeed,
                    mediaVolumePercent = task.mediaVolumePercent,
                    audioFadeInSec = task.audioFadeInSec,
                    audioFadeOutSec = task.audioFadeOutSec,
                    audioNormalizeLoudness = task.audioNormalizeLoudness,
                    audioDenoise = task.audioDenoise,
                    videoRotation = task.videoRotation,
                    videoCropAspect = task.videoCropAspect,
                    onProgress = progress
                )

                Engine.LIVE_PHOTO -> {
                    imagePrivacyAndLivePhotoEngine.extractLivePhoto(
                        sourceFile = sources.first(),
                        sourceFormat = task.sourceFormat,
                        targetFormat = target,
                        outputFile = tempOut,
                        onProgress = progress
                    )
                    if (target == FileFormat.ZIP) {
                        extensionOverride = "zip"
                        mimeTypeOverride = "application/zip"
                    }
                }

                Engine.IMAGE -> {
                    val outcome = imageConverter.convertSingleImage(
                        sourceFile = sources.first(),
                        sourceFormat = task.sourceFormat,
                        targetFormat = target,
                        quality = task.quality,
                        outputFile = tempOut,
                        editOptions = task.imageEditOptions,
                        onProgress = progress
                    )
                    exportFile = outcome.outputFile
                    extensionOverride = outcome.extensionOverride
                    mimeTypeOverride = outcome.mimeTypeOverride
                    if (outcome.baseNameSuffix.isNotEmpty()) {
                        finalBaseName += outcome.baseNameSuffix
                    }
                }

                Engine.OFFICE -> {
                    officeDocumentEngine.convertOffice(
                        sourceFile = sources.first(),
                        sourceFormat = task.sourceFormat,
                        targetFormat = target,
                        quality = task.quality,
                        outputFile = tempOut,
                        baseTitle = finalBaseName,
                        enableScannedPdfOcr = task.enableScannedPdfOcr,
                        ocrScript = task.ocrScript,
                        onProgress = progress
                    )
                    if (target == FileFormat.ZIP) {
                        extensionOverride = "zip"
                        mimeTypeOverride = "application/zip"
                    }
                }

                Engine.SPECIALIZED_DOC -> {
                    specializedDocumentEngine.convert(
                        sourceFile = sources.first(),
                        sourceFormat = task.sourceFormat,
                        targetFormat = target,
                        quality = task.quality,
                        outputFile = tempOut,
                        baseTitle = finalBaseName,
                        onProgress = progress
                    )
                    if (target == FileFormat.ZIP) {
                        extensionOverride = "zip"
                        mimeTypeOverride = "application/zip"
                    }
                }

                Engine.DOCUMENT -> documentConverter.convertDocument(
                    sourceFile = sources.first(),
                    sourceFormat = task.sourceFormat,
                    targetFormat = target,
                    quality = task.quality,
                    outputFile = tempOut,
                    baseTitle = finalBaseName,
                    enableScannedPdfOcr = task.enableScannedPdfOcr,
                    ocrScript = task.ocrScript,
                    onProgress = progress
                )

                Engine.FONT -> fontConverter.convert(
                    sourceFile = sources.first(),
                    sourceFormat = task.sourceFormat,
                    targetFormat = target,
                    quality = task.quality,
                    outputFile = tempOut,
                    onProgress = progress
                )

                Engine.SUBTITLE -> subtitleConverter.convert(
                    sourceFile = sources.first(),
                    sourceFormat = task.sourceFormat,
                    targetFormat = target,
                    outputFile = tempOut,
                    onProgress = progress
                )

                Engine.DATA -> dataConverter.convert(
                    sourceFile = sources.first(),
                    sourceFormat = task.sourceFormat,
                    targetFormat = target,
                    quality = task.quality,
                    outputFile = tempOut,
                    baseTitle = finalBaseName,
                    onProgress = progress
                )
            }
            }

            onProgress(0.97f)
            val saved = outputWriter.saveToPublicDownloads(
                sourceTempFile = exportFile,
                baseName = finalBaseName,
                targetFormat = target,
                extensionOverride = extensionOverride,
                mimeTypeOverride = mimeTypeOverride
            )
            onProgress(1f)
            saved
        } finally {
            tempOut.delete()
            if (exportFile != tempOut) {
                exportFile.delete()
            }
            intermediateFiles.forEach { it.delete() }
        }
    }

    private suspend fun runSingleStandardHop(
        sourceFile: File,
        sourceFormat: FileFormat,
        targetFormat: FileFormat,
        task: ConversionTask,
        outputFile: File,
        baseTitle: String,
        applyImageEdits: Boolean,
        onProgress: (Float) -> Unit
    ): ImageExportResult? {
        val engine = engineForFormats(sourceFormat, targetFormat)
        when (engine) {
            Engine.MEDIA -> mediaConverter.convert(
                source = sourceFile,
                sourceFormat = sourceFormat,
                targetFormat = targetFormat,
                quality = task.quality,
                output = outputFile,
                animatedFps = task.animatedFps,
                animatedMaxWidth = task.animatedMaxWidth,
                mediaSpeed = task.mediaSpeed,
                mediaVolumePercent = task.mediaVolumePercent,
                audioFadeInSec = task.audioFadeInSec,
                audioFadeOutSec = task.audioFadeOutSec,
                audioNormalizeLoudness = task.audioNormalizeLoudness,
                audioDenoise = task.audioDenoise,
                videoRotation = task.videoRotation,
                videoCropAspect = task.videoCropAspect,
                onProgress = onProgress
            )
            Engine.IMAGE -> return imageConverter.convertSingleImage(
                sourceFile = sourceFile,
                sourceFormat = sourceFormat,
                targetFormat = targetFormat,
                quality = task.quality,
                outputFile = outputFile,
                editOptions = if (applyImageEdits) task.imageEditOptions else com.omniformat.app.domain.model.ImageEditOptions(),
                onProgress = onProgress
            )
            Engine.OFFICE -> officeDocumentEngine.convertOffice(
                sourceFile = sourceFile,
                sourceFormat = sourceFormat,
                targetFormat = targetFormat,
                quality = task.quality,
                outputFile = outputFile,
                baseTitle = baseTitle,
                enableScannedPdfOcr = task.enableScannedPdfOcr,
                ocrScript = task.ocrScript,
                onProgress = onProgress
            )
            Engine.SPECIALIZED_DOC -> specializedDocumentEngine.convert(
                sourceFile = sourceFile,
                sourceFormat = sourceFormat,
                targetFormat = targetFormat,
                quality = task.quality,
                outputFile = outputFile,
                baseTitle = baseTitle,
                onProgress = onProgress
            )
            Engine.SUBTITLE -> subtitleConverter.convert(
                sourceFile = sourceFile,
                sourceFormat = sourceFormat,
                targetFormat = targetFormat,
                outputFile = outputFile,
                onProgress = onProgress
            )
            Engine.DATA -> dataConverter.convert(
                sourceFile = sourceFile,
                sourceFormat = sourceFormat,
                targetFormat = targetFormat,
                quality = task.quality,
                outputFile = outputFile,
                baseTitle = baseTitle,
                onProgress = onProgress
            )
            Engine.DOCUMENT -> documentConverter.convertDocument(
                sourceFile = sourceFile,
                sourceFormat = sourceFormat,
                targetFormat = targetFormat,
                quality = task.quality,
                outputFile = outputFile,
                baseTitle = baseTitle,
                enableScannedPdfOcr = task.enableScannedPdfOcr,
                ocrScript = task.ocrScript,
                onProgress = onProgress
            )
            Engine.FONT -> fontConverter.convert(
                sourceFile = sourceFile,
                sourceFormat = sourceFormat,
                targetFormat = targetFormat,
                quality = task.quality,
                outputFile = outputFile,
                onProgress = onProgress
            )
            else -> throw ConversionException(
                ConversionError.UnsupportedConversion(
                    sourceLabel = sourceFormat.label,
                    targetLabel = targetFormat.label
                )
            )
        }
        return null
    }

    private fun engineForFormats(source: FileFormat, target: FileFormat): Engine = when {
        source == FileFormat.PDF && target == FileFormat.PDF -> Engine.PDF_TOOLBOX
        source in SPECIALIZED_FORMATS || target in SPECIALIZED_TARGET_FORMATS -> Engine.SPECIALIZED_DOC
        source in OFFICE_FORMATS || target in OFFICE_TARGET_FORMATS -> Engine.OFFICE
        source.category == MediaCategory.AUDIO || source.category == MediaCategory.VIDEO -> Engine.MEDIA
        source.category == MediaCategory.IMAGE &&
            (target == FileFormat.MP4 || target == FileFormat.GIF || target == FileFormat.APNG) -> Engine.MEDIA
        source.category == MediaCategory.IMAGE -> Engine.IMAGE
        source == FileFormat.PDF && target.category == MediaCategory.IMAGE -> Engine.IMAGE
        source.category == MediaCategory.SUBTITLE -> Engine.SUBTITLE
        source.category == MediaCategory.DATA -> Engine.DATA
        source.category == MediaCategory.DOCUMENT -> Engine.DOCUMENT
        source.category == MediaCategory.FONT -> Engine.FONT
        else -> throw ConversionException(
            ConversionError.UnsupportedConversion(
                sourceLabel = source.label,
                targetLabel = target.label
            )
        )
    }

    private enum class Engine {
        OCR, MERGE_PDF, STITCH_IMAGE, IMAGE_WATERMARK, IMAGE_GRID, LIVE_PHOTO, PDF_TOOLBOX, PRIVACY_SECURITY, VIDEO_TOOLBOX, PACK_ARCHIVE, EXTRACT_ARCHIVE, REPACK_ARCHIVE, MEDIA, IMAGE, OFFICE, SPECIALIZED_DOC, DOCUMENT, SUBTITLE, DATA, FONT
    }

    private fun engineFor(task: ConversionTask): Engine {
        val source = task.sourceFormat
        val target = task.targetFormat
        return when {
            task.isOcrTask -> Engine.OCR
            task.isMetadataScrub -> Engine.PRIVACY_SECURITY
            task.pdfAction != PdfTaskAction.NONE -> Engine.PDF_TOOLBOX
            task.videoAction != VideoTaskAction.NONE -> Engine.VIDEO_TOOLBOX
            task.isMergedPdf -> Engine.MERGE_PDF
            task.isStitchImage -> Engine.STITCH_IMAGE
            task.isImageWatermark -> Engine.IMAGE_WATERMARK
            task.isImageGridSplit -> Engine.IMAGE_GRID
            task.isLivePhotoExtract || source == FileFormat.LIVP -> Engine.LIVE_PHOTO
            task.isExtractArchive -> Engine.EXTRACT_ARCHIVE
            task.isArchivePack -> Engine.PACK_ARCHIVE
            source == FileFormat.PDF && target == FileFormat.PDF -> Engine.PDF_TOOLBOX
            source in SPECIALIZED_FORMATS || target in SPECIALIZED_TARGET_FORMATS -> Engine.SPECIALIZED_DOC
            source in OFFICE_FORMATS || target in OFFICE_TARGET_FORMATS -> Engine.OFFICE
            source.category == MediaCategory.ARCHIVE && target.category == MediaCategory.ARCHIVE -> Engine.REPACK_ARCHIVE
            target.category == MediaCategory.ARCHIVE -> Engine.PACK_ARCHIVE
            source.category == MediaCategory.AUDIO || source.category == MediaCategory.VIDEO -> Engine.MEDIA
            source.category == MediaCategory.IMAGE &&
                (target == FileFormat.MP4 || target == FileFormat.GIF || target == FileFormat.APNG) -> Engine.MEDIA
            source.category == MediaCategory.IMAGE -> Engine.IMAGE
            source == FileFormat.PDF && target.category == MediaCategory.IMAGE -> Engine.IMAGE
            source.category == MediaCategory.SUBTITLE -> Engine.SUBTITLE
            source.category == MediaCategory.DATA -> Engine.DATA
            source.category == MediaCategory.DOCUMENT -> Engine.DOCUMENT
            source.category == MediaCategory.FONT -> Engine.FONT
            else -> throw ConversionException(
                ConversionError.UnsupportedConversion(
                    sourceLabel = source.label,
                    targetLabel = target.label
                )
            )
        }
    }

    private fun detectFormat(file: File): FileFormat =
        FormatSniffer.detect(file, file.name, null) ?: FileFormat.JPG

    /** At most one progress emission every 100 ms (PRD §5.1), always letting the final value through. */
    private fun throttle(downstream: (Float) -> Unit): (Float) -> Unit {
        var lastEmitMs = 0L
        return { value ->
            val now = System.currentTimeMillis()
            if (value >= 0.99f || now - lastEmitMs >= 100L) {
                lastEmitMs = now
                downstream(value.coerceIn(0f, 1f))
            }
        }
    }

    companion object {
        private val OFFICE_FORMATS = setOf(
            FileFormat.DOC, FileFormat.DOCX,
            FileFormat.XLS, FileFormat.XLSX,
            FileFormat.PPT, FileFormat.PPTX
        )
        private val OFFICE_TARGET_FORMATS = setOf(FileFormat.DOCX, FileFormat.XLSX)
        private val SPECIALIZED_FORMATS = setOf(
            FileFormat.OFD, FileFormat.EPUB, FileFormat.FB2, FileFormat.CBZ,
            FileFormat.RTF, FileFormat.ODT, FileFormat.ODS, FileFormat.ODP,
            FileFormat.EML, FileFormat.MHTML
        )
        private val SPECIALIZED_TARGET_FORMATS = setOf(FileFormat.EPUB, FileFormat.CBZ)
    }
}
