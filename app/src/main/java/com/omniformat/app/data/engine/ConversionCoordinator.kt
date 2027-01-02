package com.omniformat.app.data.engine

import android.content.Context
import com.omniformat.app.data.io.FormatSniffer
import com.omniformat.app.data.io.MediaStoreOutputWriter
import com.omniformat.app.data.io.OutputFileResult
import com.omniformat.app.domain.model.BarcodeTaskAction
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
    private val barcodeCodecEngine: BarcodeCodecEngine,
    private val pipelineExecutor: PipelineExecutor,
    private val outputWriter: MediaStoreOutputWriter,
    private val folderBatchConvertEngine: FolderBatchConvertEngine = FolderBatchConvertEngine()
) {
    /**
     * Serialises heavy conversions across all batches so two large videos or images are never
     * decoded at the same time (OOM protection).
     */
    val engineLock = Mutex()

    private val exportTempDir: File
        get() = File(context.cacheDir, "export_temp").apply { mkdirs() }

    private data class ExecutionOutcome(
        val exportFile: File,
        val extensionOverride: String? = null,
        val mimeTypeOverride: String? = null,
        val finalBaseName: String
    )

    private sealed interface ArchiveOrFolderResult {
        data class TempOutput(val outcome: ExecutionOutcome) : ArchiveOrFolderResult
        data class AlreadySaved(val result: OutputFileResult) : ArchiveOrFolderResult
    }

    suspend fun execute(
        task: ConversionTask,
        onStatusDetail: ((String?) -> Unit)? = null,
        onProgress: (Float) -> Unit
    ): OutputFileResult = withContext(Dispatchers.IO) {
        val sources = task.sourcePaths.map(::File)
        val allowEmptySources = task.barcodeAction == BarcodeTaskAction.GENERATE
        if (!allowEmptySources && (sources.isEmpty() || sources.any { !it.exists() || !it.isFile || !it.canRead() })) {
            throw ConversionException(ConversionError.SourceMissing)
        }

        val target = task.targetFormat
        val tempOut = File(exportTempDir, "${UUID.randomUUID()}.${target.extension}")
        var exportFile: File = tempOut
        val initialBaseName = task.outputBaseName.ifBlank { task.sourceName.substringBeforeLast('.') }
        val progress = throttle(onProgress)
        val intermediateFiles = mutableListOf<File>()

        try {
            val isStandardSingle = task.pipelineSpecJson.isBlank() &&
                task.pdfAction == PdfTaskAction.NONE &&
                task.videoAction == VideoTaskAction.NONE &&
                task.barcodeAction == BarcodeTaskAction.NONE &&
                !task.isOcrTask &&
                !task.isMetadataScrub &&
                !task.isMergedPdf &&
                !task.isStitchImage &&
                !task.isImageWatermark &&
                !task.isImageGridSplit &&
                !task.isLivePhotoExtract &&
                !task.isExtractArchive &&
                !task.isArchivePack &&
                !task.isFolderBatchConvert &&
                task.sourceFormat != FileFormat.LIVP &&
                sources.size == 1 &&
                target.category != MediaCategory.ARCHIVE
            val plannedRoute = if (isStandardSingle) {
                RoutePlanner.findRoute(task.sourceFormat, target, allowSameFormat = true)
            } else {
                emptyList()
            }

            val outcome = when {
                task.pipelineSpecJson.isNotBlank() -> executePipelineTask(
                    task = task,
                    sources = sources,
                    tempOut = tempOut,
                    finalBaseName = initialBaseName,
                    onStatusDetail = onStatusDetail,
                    progress = progress
                )
                task.isFolderBatchConvert -> when (
                    val res = executeArchiveOrFolderTask(
                        engine = null,
                        task = task,
                        sources = sources,
                        target = target,
                        tempOut = tempOut,
                        finalBaseName = initialBaseName,
                        progress = progress
                    )
                ) {
                    is ArchiveOrFolderResult.AlreadySaved -> {
                        onProgress(1f)
                        return@withContext res.result
                    }
                    is ArchiveOrFolderResult.TempOutput -> res.outcome
                }
                plannedRoute.size > 2 -> executeStandardRouteTask(
                    engine = null,
                    plannedRoute = plannedRoute,
                    task = task,
                    sources = sources,
                    target = target,
                    tempOut = tempOut,
                    finalBaseName = initialBaseName,
                    intermediateFiles = intermediateFiles,
                    progress = progress
                )
                else -> when (val engine = engineFor(task)) {
                    Engine.PDF_TOOLBOX -> executePdfActionTask(
                        task = task,
                        sources = sources,
                        target = target,
                        tempOut = tempOut,
                        finalBaseName = initialBaseName,
                        onStatusDetail = onStatusDetail,
                        progress = progress
                    )
                    Engine.VIDEO_TOOLBOX -> executeVideoActionTask(
                        task = task,
                        sources = sources,
                        target = target,
                        tempOut = tempOut,
                        finalBaseName = initialBaseName,
                        progress = progress
                    )
                    Engine.PACK_ARCHIVE, Engine.EXTRACT_ARCHIVE, Engine.REPACK_ARCHIVE -> when (
                        val res = executeArchiveOrFolderTask(
                            engine = engine,
                            task = task,
                            sources = sources,
                            target = target,
                            tempOut = tempOut,
                            finalBaseName = initialBaseName,
                            progress = progress
                        )
                    ) {
                        is ArchiveOrFolderResult.AlreadySaved -> {
                            onProgress(1f)
                            return@withContext res.result
                        }
                        is ArchiveOrFolderResult.TempOutput -> res.outcome
                    }
                    Engine.OCR, Engine.BARCODE, Engine.MERGE_PDF, Engine.STITCH_IMAGE, Engine.IMAGE_WATERMARK,
                    Engine.IMAGE_GRID, Engine.PRIVACY_SECURITY, Engine.LIVE_PHOTO,
                    Engine.SPECIALIZED_DOC -> executeSpecializedTask(
                        engine = engine,
                        task = task,
                        sources = sources,
                        target = target,
                        tempOut = tempOut,
                        finalBaseName = initialBaseName,
                        onStatusDetail = onStatusDetail,
                        progress = progress
                    )
                    Engine.MEDIA, Engine.IMAGE, Engine.OFFICE, Engine.DOCUMENT,
                    Engine.FONT, Engine.SUBTITLE, Engine.DATA -> executeStandardRouteTask(
                        engine = engine,
                        plannedRoute = plannedRoute,
                        task = task,
                        sources = sources,
                        target = target,
                        tempOut = tempOut,
                        finalBaseName = initialBaseName,
                        intermediateFiles = intermediateFiles,
                        progress = progress
                    )
                }
            }

            exportFile = outcome.exportFile
            onProgress(0.97f)
            val saved = outputWriter.saveToPublicDownloads(
                sourceTempFile = exportFile,
                baseName = outcome.finalBaseName,
                targetFormat = target,
                extensionOverride = outcome.extensionOverride,
                mimeTypeOverride = outcome.mimeTypeOverride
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

    private suspend fun executePipelineTask(
        task: ConversionTask,
        sources: List<File>,
        tempOut: File,
        finalBaseName: String,
        onStatusDetail: ((String?) -> Unit)?,
        progress: (Float) -> Unit
    ): ExecutionOutcome {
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
        return ExecutionOutcome(
            exportFile = outcome.outputFile,
            extensionOverride = outcome.extensionOverride,
            mimeTypeOverride = outcome.mimeTypeOverride,
            finalBaseName = finalBaseName
        )
    }

    private suspend fun executePdfActionTask(
        task: ConversionTask,
        sources: List<File>,
        target: FileFormat,
        tempOut: File,
        finalBaseName: String,
        onStatusDetail: ((String?) -> Unit)?,
        progress: (Float) -> Unit
    ): ExecutionOutcome {
        var extensionOverride: String? = null
        var mimeTypeOverride: String? = null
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
                onProgress = progress,
                extraSourceFiles = sources.drop(1),
                outlineSpec = task.pdfOutlineSpec
            )
            PdfTaskAction.ENCRYPT_PDF -> pdfToolbox.encryptPdf(
                sourceFile = sources.first(),
                password = task.pdfProtectPassword.ifBlank { task.archivePassword },
                outputFile = tempOut,
                onProgress = progress
            )
            PdfTaskAction.UNLOCK_PDF -> pdfToolbox.unlockPdf(
                sourceFile = sources.first(),
                password = task.pdfProtectPassword.ifBlank { task.archivePassword },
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
                colorArgb = (0xFF000000L or (task.pdfWatermarkColorArgb and 0xFFFFFFL)).toInt(),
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
        return ExecutionOutcome(
            exportFile = tempOut,
            extensionOverride = extensionOverride,
            mimeTypeOverride = mimeTypeOverride,
            finalBaseName = finalBaseName
        )
    }

    private suspend fun executeVideoActionTask(
        task: ConversionTask,
        sources: List<File>,
        target: FileFormat,
        tempOut: File,
        finalBaseName: String,
        progress: (Float) -> Unit
    ): ExecutionOutcome {
        var extensionOverride: String? = null
        var mimeTypeOverride: String? = null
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
                    onProgress = progress,
                    intervalSec = task.videoFrameIntervalSec,
                    outputPng = task.videoFrameOutputPng
                )
                extensionOverride = "zip"
                mimeTypeOverride = "application/zip"
            }
            VideoTaskAction.EXTRACT_SINGLE_FRAME -> {
                videoToolbox.extractSingleFrame(
                    sourceFile = sources.first(),
                    timestampMs = task.videoFrameTimestampMs,
                    outputPng = task.videoFrameOutputPng,
                    quality = task.quality,
                    outputFile = tempOut,
                    onProgress = progress
                )
            }
            VideoTaskAction.SPLIT_SEGMENTS -> {
                videoToolbox.splitMediaSegmentsToZip(
                    sourceFile = sources.first(),
                    targetFormat = target,
                    segmentsSpec = task.mediaSplitSegmentsSpec,
                    accurate = task.mediaTrimAccurate,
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
        return ExecutionOutcome(
            exportFile = tempOut,
            extensionOverride = extensionOverride,
            mimeTypeOverride = mimeTypeOverride,
            finalBaseName = finalBaseName
        )
    }

    private suspend fun executeSpecializedTask(
        engine: Engine,
        task: ConversionTask,
        sources: List<File>,
        target: FileFormat,
        tempOut: File,
        finalBaseName: String,
        onStatusDetail: ((String?) -> Unit)?,
        progress: (Float) -> Unit
    ): ExecutionOutcome {
        var exportFile: File = tempOut
        var extensionOverride: String? = null
        var mimeTypeOverride: String? = null
        var resolvedBaseName = finalBaseName
        when (engine) {
            Engine.BARCODE -> {
                when (task.barcodeAction) {
                    BarcodeTaskAction.GENERATE -> barcodeCodecEngine.generateToFile(
                        payload = task.barcodePayload,
                        format = task.barcodeFormat,
                        qrEcc = task.barcodeQrEcc,
                        sizePx = task.barcodeSizePx,
                        fgArgb = task.barcodeFgArgb,
                        bgArgb = task.barcodeBgArgb,
                        targetFormat = target,
                        outputFile = tempOut,
                        onProgress = progress
                    )
                    BarcodeTaskAction.DECODE -> {
                        val decoded = barcodeCodecEngine.decodeFromFile(
                            sourceFile = sources.first(),
                            onProgress = progress
                        )
                        tempOut.writeText(decoded.text, Charsets.UTF_8)
                    }
                    BarcodeTaskAction.NONE -> Unit
                }
            }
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
                    resolvedBaseName += outcome.baseNameSuffix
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
            Engine.SPECIALIZED_DOC -> {
                specializedDocumentEngine.convert(
                    sourceFile = sources.first(),
                    sourceFormat = task.sourceFormat,
                    targetFormat = target,
                    quality = task.quality,
                    outputFile = tempOut,
                    baseTitle = resolvedBaseName,
                    onProgress = progress
                )
                if (target == FileFormat.ZIP) {
                    extensionOverride = "zip"
                    mimeTypeOverride = "application/zip"
                }
            }
            else -> throw ConversionException(
                ConversionError.UnsupportedConversion(
                    sourceLabel = task.sourceFormat.label,
                    targetLabel = target.label
                )
            )
        }
        return ExecutionOutcome(
            exportFile = exportFile,
            extensionOverride = extensionOverride,
            mimeTypeOverride = mimeTypeOverride,
            finalBaseName = resolvedBaseName
        )
    }

    private suspend fun executeArchiveOrFolderTask(
        engine: Engine?,
        task: ConversionTask,
        sources: List<File>,
        target: FileFormat,
        tempOut: File,
        finalBaseName: String,
        progress: (Float) -> Unit
    ): ArchiveOrFolderResult {
        if (task.isFolderBatchConvert) {
            val folderInputs = sources.mapIndexed { idx, file ->
                val relPath = task.archiveEntryNames.getOrNull(idx)
                    ?.takeIf { it.isNotBlank() }
                    ?: file.name
                FolderBatchInput(
                    sourceFile = file,
                    sourceFormat = detectFormat(file),
                    relativePath = relPath
                )
            }
            val zipOut = File(exportTempDir, "${UUID.randomUUID()}.zip")
            val folderWorkDir = File(exportTempDir, "folder_work_${UUID.randomUUID().toString().take(8)}")
            try {
                folderBatchConvertEngine.convertFolderToZip(
                    entries = folderInputs,
                    targetFormat = target,
                    outputZip = zipOut,
                    tempWorkDir = folderWorkDir,
                    onProgress = { p -> progress(p * 0.94f) },
                    convertSingle = convertSingle@{ srcFile, srcFmt, targetFmt, itemOutFile ->
                        val route = RoutePlanner.findRoute(srcFmt, targetFmt, allowSameFormat = true)
                        if (route.isEmpty() && srcFmt != targetFmt) {
                            throw UnsupportedOperationException(
                                "Unsupported folder batch route: ${srcFmt.label} -> ${targetFmt.label}"
                            )
                        }
                        if (route.size < 2) {
                            return@convertSingle srcFile
                        }
                        val itemTask = task.copy(
                            sourcePaths = listOf(srcFile.absolutePath),
                            sourceName = srcFile.name,
                            sourceFormat = srcFmt,
                            targetFormat = targetFmt,
                            isFolderBatchConvert = false
                        )
                        val itemIntermediates = mutableListOf<File>()
                        var currentFile = srcFile
                        var imageEditsApplied = false
                        var finalItemFile = itemOutFile
                        try {
                            val hopCount = route.size - 1
                            for (hopIdx in 0 until hopCount) {
                                val hopFrom = route[hopIdx]
                                val hopTo = route[hopIdx + 1]
                                val isFinalHop = hopIdx == hopCount - 1
                                val hopOut = if (isFinalHop) {
                                    itemOutFile
                                } else {
                                    File(
                                        folderWorkDir,
                                        "hop_${UUID.randomUUID().toString().take(8)}.${hopTo.extension}"
                                    ).also { itemIntermediates += it }
                                }
                                val outcome = runSingleStandardHop(
                                    sourceFile = currentFile,
                                    sourceFormat = hopFrom,
                                    targetFormat = hopTo,
                                    task = itemTask,
                                    outputFile = hopOut,
                                    baseTitle = srcFile.name.substringBeforeLast('.').ifBlank { "item" },
                                    applyImageEdits = !imageEditsApplied,
                                    onProgress = {}
                                )
                                if (outcome != null) {
                                    imageEditsApplied = true
                                }
                                if (!isFinalHop && outcome?.extensionOverride != null) {
                                    throw UnsupportedOperationException(
                                        "Intermediate hop produced .${outcome.extensionOverride}"
                                    )
                                }
                                if (isFinalHop && outcome != null) {
                                    finalItemFile = if (outcome.extensionOverride != null &&
                                        outcome.outputFile.exists() &&
                                        outcome.outputFile.length() > 0L
                                    ) {
                                        val ext = outcome.extensionOverride.trim().removePrefix(".")
                                        if (ext.isNotBlank() &&
                                            !outcome.outputFile.extension.equals(ext, ignoreCase = true)
                                        ) {
                                            val renamed = File(
                                                folderWorkDir,
                                                "${itemOutFile.nameWithoutExtension}.$ext"
                                            )
                                            if (outcome.outputFile.renameTo(renamed)) renamed else outcome.outputFile
                                        } else {
                                            outcome.outputFile
                                        }
                                    } else {
                                        outcome.outputFile
                                    }
                                }
                                currentFile = outcome?.outputFile ?: hopOut
                            }
                            finalItemFile
                        } finally {
                            itemIntermediates.forEach { runCatching { it.delete() } }
                        }
                    }
                )
            } catch (t: Throwable) {
                zipOut.delete()
                throw t
            } finally {
                runCatching { folderWorkDir.deleteRecursively() }
            }
            val base = finalBaseName.trim().ifBlank { "batch" }
            val resolvedBaseName = if (base.endsWith("_folder", ignoreCase = true)) base else "${base}_folder"
            return ArchiveOrFolderResult.TempOutput(
                ExecutionOutcome(
                    exportFile = zipOut,
                    extensionOverride = "zip",
                    mimeTypeOverride = "application/zip",
                    finalBaseName = resolvedBaseName
                )
            )
        }

        return when (engine) {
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
                ArchiveOrFolderResult.TempOutput(ExecutionOutcome(exportFile = tempOut, finalBaseName = finalBaseName))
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
                ArchiveOrFolderResult.AlreadySaved(extracted)
            }
            Engine.REPACK_ARCHIVE -> {
                archiveConverter.repackArchive(
                    sourceFile = sources.first(),
                    sourceFormat = task.sourceFormat,
                    targetFormat = target,
                    quality = task.quality,
                    outputFile = tempOut,
                    sourceDisplayName = task.sourceName,
                    password = task.archivePassword,
                    onProgress = progress
                )
                ArchiveOrFolderResult.TempOutput(ExecutionOutcome(exportFile = tempOut, finalBaseName = finalBaseName))
            }
            else -> throw ConversionException(
                ConversionError.UnsupportedConversion(
                    sourceLabel = task.sourceFormat.label,
                    targetLabel = target.label
                )
            )
        }
    }

    private suspend fun executeStandardRouteTask(
        engine: Engine?,
        plannedRoute: List<FileFormat>,
        task: ConversionTask,
        sources: List<File>,
        target: FileFormat,
        tempOut: File,
        finalBaseName: String,
        intermediateFiles: MutableList<File>,
        progress: (Float) -> Unit
    ): ExecutionOutcome {
        var exportFile: File = tempOut
        var extensionOverride: String? = null
        var mimeTypeOverride: String? = null
        var resolvedBaseName = finalBaseName

        if (plannedRoute.size > 2) {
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
                    baseTitle = resolvedBaseName,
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
                        resolvedBaseName += outcome.baseNameSuffix
                    }
                }
                currentFile = outcome?.outputFile ?: hopOut
            }
            return ExecutionOutcome(
                exportFile = exportFile,
                extensionOverride = extensionOverride,
                mimeTypeOverride = mimeTypeOverride,
                finalBaseName = resolvedBaseName
            )
        }

        when (engine) {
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
                    resolvedBaseName += outcome.baseNameSuffix
                }
            }
            Engine.OFFICE -> {
                officeDocumentEngine.convertOffice(
                    sourceFile = sources.first(),
                    sourceFormat = task.sourceFormat,
                    targetFormat = target,
                    quality = task.quality,
                    outputFile = tempOut,
                    baseTitle = resolvedBaseName,
                    enableScannedPdfOcr = task.enableScannedPdfOcr,
                    ocrScript = task.ocrScript,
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
                baseTitle = resolvedBaseName,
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
                baseTitle = resolvedBaseName,
                onProgress = progress
            )
            else -> throw ConversionException(
                ConversionError.UnsupportedConversion(
                    sourceLabel = task.sourceFormat.label,
                    targetLabel = target.label
                )
            )
        }
        return ExecutionOutcome(
            exportFile = exportFile,
            extensionOverride = extensionOverride,
            mimeTypeOverride = mimeTypeOverride,
            finalBaseName = resolvedBaseName
        )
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
        OCR, BARCODE, MERGE_PDF, STITCH_IMAGE, IMAGE_WATERMARK, IMAGE_GRID, LIVE_PHOTO, PDF_TOOLBOX, PRIVACY_SECURITY, VIDEO_TOOLBOX, PACK_ARCHIVE, EXTRACT_ARCHIVE, REPACK_ARCHIVE, MEDIA, IMAGE, OFFICE, SPECIALIZED_DOC, DOCUMENT, SUBTITLE, DATA, FONT
    }

    private fun engineFor(task: ConversionTask): Engine {
        val source = task.sourceFormat
        val target = task.targetFormat
        return when {
            task.isOcrTask -> Engine.OCR
            task.barcodeAction != BarcodeTaskAction.NONE -> Engine.BARCODE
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
