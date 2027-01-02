package com.omniformat.app.data.engine

import com.omniformat.app.domain.model.ConversionError
import com.omniformat.app.domain.model.ConversionException
import com.omniformat.app.domain.model.ConversionPipeline
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.ImageEditOptions
import com.omniformat.app.domain.model.ImageScaleMode
import com.omniformat.app.domain.model.PipelineStep
import com.omniformat.app.domain.model.PipelineStepKind
import com.omniformat.app.domain.model.PipelineValidator
import com.omniformat.app.domain.model.QualityPreset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

data class PipelineExecutionOutcome(
    val outputFile: File,
    val finalFormat: FileFormat,
    val extensionOverride: String? = null,
    val mimeTypeOverride: String? = null
)

/**
 * Executes a validated 2-5 step [ConversionPipeline] across all 26 deterministic steps by chaining
 * OmniFormat's existing verified offline engines inside an isolated temporary work directory.
 *
 * Guarantees:
 * - Full pre-flight validation of EVERY input file (never only the first file)
 * - Separate PDF protection password & optional ZIP password
 * - Per-step `ensureActive()` cancellation checks & eager previous-step temp folder deletion
 * - Unconditional `try/finally { workDir.deleteRecursively() }` zero-leak cleanup
 */
@Singleton
class PipelineExecutor @Inject constructor(
    private val imageConverter: ImageConverter,
    private val documentConverter: DocumentConverter,
    private val officeDocumentEngine: OfficeDocumentEngine,
    private val specializedDocumentEngine: SpecializedDocumentEngine,
    private val documentSuiteEngine: DocumentSuiteEngine,
    private val offlineOcrEngine: OfflineOcrEngine,
    private val pdfToolbox: PdfToolbox,
    private val mediaConverter: MediaConverter,
    private val videoToolbox: VideoToolbox,
    private val privacySecurityEngine: PrivacySecurityEngine,
    private val archiveConverter: ArchiveConverter
) {

    suspend fun execute(
        sources: List<Pair<File, FileFormat>>,
        pipeline: ConversionPipeline,
        quality: QualityPreset,
        outputFile: File,
        archivePassword: String = "",
        pdfPassword: String = "",
        defaultWatermarkText: String = "OmniFormat",
        onStatusDetail: ((String?) -> Unit)? = null,
        onProgress: (Float) -> Unit
    ): PipelineExecutionOutcome = withContext(Dispatchers.IO) {
        if (sources.isEmpty()) {
            throw ConversionException(ConversionError.NotEnoughInputs)
        }
        // Validate EVERY input file against the pipeline contract before burning CPU
        sources.forEach { (file, fmt) ->
            val check = PipelineValidator.validate(pipeline, fmt)
            if (!check.isValid) {
                throw ConversionException(ConversionError.InvalidPipelineConfig)
            }
        }
        val effectivePdfPassword = pdfPassword.ifBlank { archivePassword }.trim()
        if (pipeline.requiresPdfProtectPassword) {
            if (effectivePdfPassword.isEmpty()) {
                throw ConversionException(ConversionError.InvalidParameters("PDF password required"))
            }
        }

        val workDir = File(
            outputFile.parentFile ?: sources.first().first.parentFile,
            "pipeline_${UUID.randomUUID()}"
        ).apply { mkdirs() }

        try {
            var currentItems: List<Pair<File, FileFormat>> = sources
            val stepCount = pipeline.steps.size

            pipeline.steps.forEachIndexed { stepIdx, step ->
                currentCoroutineContext().ensureActive()
                val stepStart = stepIdx.toFloat() / stepCount * 0.94f
                val stepSpan = 0.94f / stepCount
                onStatusDetail?.invoke("Step ${stepIdx + 1}/$stepCount")

                val isLastStep = stepIdx == stepCount - 1
                val stepOutFormat = step.resolvedOutputFormat(currentItems.first().second)
                val stepDir = File(workDir, "s$stepIdx").apply { mkdirs() }

                val nextItems = try {
                    executeStep(
                        step = step,
                        stepIndex = stepIdx,
                        stepTotal = stepCount,
                        inputs = currentItems,
                        stepOutFormat = stepOutFormat,
                        quality = quality,
                        archivePassword = archivePassword,
                        pdfPassword = effectivePdfPassword,
                        defaultWatermarkText = defaultWatermarkText,
                        stepDir = stepDir,
                        finalOutputTarget = if (isLastStep) outputFile else null,
                        onStatusDetail = onStatusDetail,
                        onProgress = { p -> onProgress(stepStart + stepSpan * p.coerceIn(0f, 1f)) }
                    )
                } catch (cancel: kotlinx.coroutines.CancellationException) {
                    throw cancel
                } catch (t: Throwable) {
                    val causeErr = when (t) {
                        is ConversionException -> t.error
                        else -> ConversionError.Unknown(t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName)
                    }
                    throw ConversionException(ConversionError.PipelineStepFailed(stepIdx + 1, causeErr), t)
                }

                if (stepIdx > 0) {
                    runCatching { File(workDir, "s${stepIdx - 1}").deleteRecursively() }
                }
                currentItems = nextItems
            }

            if (currentItems.size > 1) {
                val used = HashSet<String>()
                val named = currentItems.mapIndexed { idx, (file, fmt) ->
                    val rawBase = file.nameWithoutExtension.ifBlank { "item_${idx + 1}" }
                    var candidate = "$rawBase.${fmt.extension}"
                    var seq = 2
                    while (!used.add(candidate.lowercase())) {
                        candidate = "${rawBase}_$seq.${fmt.extension}"
                        seq++
                    }
                    file to candidate
                }
                archiveConverter.packFiles(
                    sources = named,
                    targetFormat = FileFormat.ZIP,
                    quality = quality,
                    outputFile = outputFile,
                    password = archivePassword,
                    onProgress = { p -> onProgress(0.94f + 0.04f * p) }
                )
                return@withContext PipelineExecutionOutcome(
                    outputFile = outputFile,
                    finalFormat = FileFormat.ZIP,
                    extensionOverride = "zip",
                    mimeTypeOverride = "application/zip"
                )
            }

            val finalPair = currentItems.single()
            if (finalPair.first.canonicalPath != outputFile.canonicalPath) {
                finalPair.first.copyTo(outputFile, overwrite = true)
            }
            val finalFmt = finalPair.second
            PipelineExecutionOutcome(
                outputFile = outputFile,
                finalFormat = finalFmt,
                extensionOverride = finalFmt.extension,
                mimeTypeOverride = finalFmt.mimeTypes.firstOrNull()
            )
        } finally {
            runCatching { workDir.deleteRecursively() }
        }
    }

    private suspend fun executeStep(
        step: PipelineStep,
        stepIndex: Int,
        stepTotal: Int,
        inputs: List<Pair<File, FileFormat>>,
        stepOutFormat: FileFormat,
        quality: QualityPreset,
        archivePassword: String,
        pdfPassword: String,
        defaultWatermarkText: String,
        stepDir: File,
        finalOutputTarget: File?,
        onStatusDetail: ((String?) -> Unit)?,
        onProgress: (Float) -> Unit
    ): List<Pair<File, FileFormat>> {
        val wmText = step.watermarkText.trim().ifBlank { defaultWatermarkText }

        // --- Many-to-One (N -> 1) and Batch-Aware Fan-In Steps ---
        when (step.kind) {
            PipelineStepKind.PACK_ARCHIVE -> {
                val outFmt = if (stepOutFormat == FileFormat.TGZ) FileFormat.TGZ else FileFormat.ZIP
                val out = finalOutputTarget ?: File(stepDir, "packed.${outFmt.extension}")
                val usedNames = HashSet<String>()
                val named = inputs.mapIndexed { idx, (file, fmt) ->
                    val rawBase = file.nameWithoutExtension.ifBlank { "file_${idx + 1}" }
                    var candidate = "$rawBase.${fmt.extension}"
                    var seq = 2
                    while (!usedNames.add(candidate.lowercase())) {
                        candidate = "${rawBase}_$seq.${fmt.extension}"
                        seq++
                    }
                    file to candidate
                }
                archiveConverter.packFiles(
                    sources = named,
                    targetFormat = outFmt,
                    quality = quality,
                    outputFile = out,
                    password = if (outFmt == FileFormat.ZIP) archivePassword else "",
                    onProgress = onProgress
                )
                return listOf(out to outFmt)
            }

            PipelineStepKind.IMAGE_STITCH -> {
                val out = finalOutputTarget ?: File(stepDir, "stitched.${stepOutFormat.extension}")
                imageConverter.stitchImages(
                    sources = inputs,
                    orientation = step.stitchOrientation,
                    targetFormat = stepOutFormat,
                    quality = quality,
                    outputFile = out,
                    onProgress = onProgress
                )
                return listOf(out to stepOutFormat)
            }

            PipelineStepKind.IMAGE_TO_PDF -> {
                val out = finalOutputTarget ?: File(stepDir, "merged.pdf")
                imageConverter.mergeImagesToPdf(
                    sources = inputs,
                    quality = quality,
                    outputFile = out,
                    splitLongImages = step.splitLongImageToA4,
                    onProgress = onProgress
                )
                return listOf(out to FileFormat.PDF)
            }

            PipelineStepKind.A4_LAYOUT -> {
                val out = finalOutputTarget ?: File(stepDir, "a4_layout.${stepOutFormat.extension}")
                val extOverride = documentSuiteEngine.runA4Layout(
                    sources = inputs,
                    targetFormat = stepOutFormat,
                    mode = step.a4LayoutMode,
                    showCutLines = true,
                    watermarkText = step.watermarkText,
                    quality = quality,
                    outputFile = out,
                    onStatusDetail = onStatusDetail,
                    onProgress = onProgress
                )
                val resolvedFmt = if (extOverride == "zip") FileFormat.ZIP else stepOutFormat
                return listOf(out to resolvedFmt)
            }

            PipelineStepKind.PDF_MERGE -> {
                val out = finalOutputTarget ?: File(stepDir, "merged.pdf")
                if (inputs.size == 1) {
                    val src = inputs.single().first
                    if (src.canonicalPath != out.canonicalPath) src.copyTo(out, overwrite = true)
                    onProgress(1f)
                } else {
                    pdfToolbox.mergePdfs(
                        sources = inputs.map { it.first },
                        outputFile = out,
                        onProgress = onProgress
                    )
                }
                return listOf(out to FileFormat.PDF)
            }

            PipelineStepKind.DOC_SCAN_ENHANCE -> {
                if (stepOutFormat == FileFormat.PDF || inputs.size == 1) {
                    val out = finalOutputTarget ?: File(stepDir, "scan.${stepOutFormat.extension}")
                    val extOverride = documentSuiteEngine.runScanEnhance(
                        sources = inputs,
                        targetFormat = stepOutFormat,
                        mode = step.scanEnhanceMode,
                        contrastBoost = 1.0f,
                        quality = quality,
                        enableSearchableOcr = false,
                        ocrScript = step.ocrScript,
                        outputFile = out,
                        onStatusDetail = onStatusDetail,
                        onProgress = onProgress
                    )
                    val resolvedFmt = if (extOverride == "zip") FileFormat.ZIP else stepOutFormat
                    return listOf(out to resolvedFmt)
                }
                val outs = mutableListOf<Pair<File, FileFormat>>()
                inputs.forEachIndexed { idx, pair ->
                    currentCoroutineContext().ensureActive()
                    val out = File(stepDir, "scan_${idx + 1}.${stepOutFormat.extension}")
                    documentSuiteEngine.runScanEnhance(
                        sources = listOf(pair),
                        targetFormat = stepOutFormat,
                        mode = step.scanEnhanceMode,
                        contrastBoost = 1.0f,
                        quality = quality,
                        enableSearchableOcr = false,
                        ocrScript = step.ocrScript,
                        outputFile = out,
                        onStatusDetail = onStatusDetail,
                        onProgress = { p -> onProgress((idx + p) / inputs.size) }
                    )
                    outs += out to stepOutFormat
                }
                return outs
            }

            PipelineStepKind.OFFLINE_OCR -> {
                val out = finalOutputTarget ?: File(stepDir, "ocr.${stepOutFormat.extension}")
                val pageCb: ((Int, Int) -> Unit)? = onStatusDetail?.let { cb ->
                    { cur, tot -> cb("Step ${stepIndex + 1}/$stepTotal · OCR $cur/$tot") }
                }
                when (stepOutFormat) {
                    FileFormat.PDF -> offlineOcrEngine.runOcrToSearchablePdf(
                        sources = inputs,
                        quality = quality,
                        outputFile = out,
                        script = step.ocrScript,
                        onPageProgress = pageCb,
                        onProgress = onProgress
                    )
                    FileFormat.DOCX -> {
                        val blocks = offlineOcrEngine.runOcrToDocxBlocks(
                            sources = inputs,
                            script = step.ocrScript,
                            onPageProgress = pageCb,
                            onProgress = { p -> onProgress(p * 0.88f) }
                        )
                        officeDocumentEngine.writeDocxBlocks(blocks, out)
                        onProgress(0.96f)
                    }
                    FileFormat.TXT, FileFormat.MARKDOWN -> offlineOcrEngine.runOcrToTextOrMarkdown(
                        sources = inputs,
                        targetFormat = stepOutFormat,
                        outputFile = out,
                        script = step.ocrScript,
                        onPageProgress = pageCb,
                        onProgress = onProgress
                    )
                    else -> throw ConversionException(
                        ConversionError.UnsupportedConversion(sourceLabel = "OCR", targetLabel = stepOutFormat.label)
                    )
                }
                return listOf(out to stepOutFormat)
            }

            // --- One-to-Many (1 -> N) Fan-Out Steps ---
            PipelineStepKind.IMAGE_GRID_SPLIT -> {
                val outs = mutableListOf<Pair<File, FileFormat>>()
                inputs.forEachIndexed { idx, (srcFile, srcFmt) ->
                    currentCoroutineContext().ensureActive()
                    val base = srcFile.nameWithoutExtension.ifBlank { "img_${idx + 1}" }
                    val tiles = imageConverter.splitImageToGridFiles(
                        sourceFile = srcFile,
                        sourceFormat = srcFmt,
                        targetFormat = stepOutFormat,
                        gridMode = step.imageGridMode,
                        quality = quality,
                        outputDir = stepDir,
                        baseNamePrefix = if (inputs.size == 1) "grid" else "${base}_grid",
                        onProgress = { p -> onProgress((idx + p) / inputs.size.coerceAtLeast(1)) }
                    )
                    outs += tiles
                }
                return outs
            }

            PipelineStepKind.PDF_TO_IMAGES -> {
                val outs = mutableListOf<Pair<File, FileFormat>>()
                inputs.forEachIndexed { idx, (srcFile, _) ->
                    currentCoroutineContext().ensureActive()
                    val base = srcFile.nameWithoutExtension.ifBlank { "doc_${idx + 1}" }
                    val pages = imageConverter.renderPdfToImageFiles(
                        pdfFile = srcFile,
                        targetFormat = stepOutFormat,
                        quality = quality,
                        outputDir = stepDir,
                        baseNamePrefix = if (inputs.size == 1) "page" else "${base}_p",
                        onProgress = { p -> onProgress((idx + p) / inputs.size.coerceAtLeast(1)) }
                    )
                    outs += pages
                }
                return outs
            }

            else -> Unit
        }

        // --- Per-File Transform Steps (1 -> 1) ---
        val results = mutableListOf<Pair<File, FileFormat>>()
        val total = inputs.size.coerceAtLeast(1)
        inputs.forEachIndexed { idx, (srcFile, srcFmt) ->
            currentCoroutineContext().ensureActive()
            val itemFmt = step.resolvedOutputFormat(srcFmt)
            val base = srcFile.nameWithoutExtension.ifBlank { "item_${idx + 1}" }
            val out = if (inputs.size == 1 && finalOutputTarget != null) {
                finalOutputTarget
            } else {
                File(stepDir, "${base}_s${stepIndex}.${itemFmt.extension}")
            }
            val itemProgress: (Float) -> Unit = { p -> onProgress((idx + p) / total) }

            when (step.kind) {
                PipelineStepKind.IMAGE_CONVERT -> {
                    imageConverter.convertSingleImage(
                        sourceFile = srcFile,
                        sourceFormat = srcFmt,
                        targetFormat = itemFmt,
                        quality = quality,
                        outputFile = out,
                        editOptions = ImageEditOptions(stripExif = step.stripExif),
                        onProgress = itemProgress
                    )
                }

                PipelineStepKind.IMAGE_TRANSFORM -> {
                    val rot = when (step.imageRotationDegrees) {
                        90 -> com.omniformat.app.domain.model.ImageRotationOption.ROTATE_90_RIGHT
                        180 -> com.omniformat.app.domain.model.ImageRotationOption.ROTATE_180
                        270 -> com.omniformat.app.domain.model.ImageRotationOption.ROTATE_90_LEFT
                        else -> com.omniformat.app.domain.model.ImageRotationOption.NONE
                    }
                    imageConverter.convertSingleImage(
                        sourceFile = srcFile,
                        sourceFormat = srcFmt,
                        targetFormat = itemFmt,
                        quality = quality,
                        outputFile = out,
                        editOptions = ImageEditOptions(
                            rotation = rot,
                            grayscale = step.imageGrayscale,
                            scaleMode = ImageScaleMode.OVERALL,
                            overallScalePercent = step.imageScalePercent.coerceIn(25, 200),
                            stripExif = step.stripExif
                        ),
                        onProgress = itemProgress
                    )
                }

                PipelineStepKind.IMAGE_COMPRESS_KB -> {
                    imageConverter.convertSingleImage(
                        sourceFile = srcFile,
                        sourceFormat = srcFmt,
                        targetFormat = itemFmt,
                        quality = quality,
                        outputFile = out,
                        editOptions = ImageEditOptions(
                            stripExif = step.stripExif,
                            targetSizeKb = step.targetSizeKb.coerceIn(10, 20_480)
                        ),
                        onProgress = itemProgress
                    )
                }

                PipelineStepKind.IMAGE_WATERMARK -> {
                    imageConverter.watermarkImage(
                        sourceFile = srcFile,
                        sourceFormat = srcFmt,
                        targetFormat = itemFmt,
                        text = wmText,
                        opacity = step.watermarkOpacity,
                        angleDegrees = -30f,
                        fontSizeSp = 26f,
                        tiled = step.watermarkTiled,
                        colorArgb = 0xFF1F2937L,
                        quality = quality,
                        outputFile = out,
                        onProgress = itemProgress
                    )
                }

                PipelineStepKind.DOC_TO_PDF -> {
                    convertDocumentToPdf(srcFile, srcFmt, quality, out, base, itemProgress)
                }

                PipelineStepKind.PDF_WATERMARK -> {
                    pdfToolbox.watermarkPdf(
                        sourceFile = srcFile,
                        text = wmText,
                        opacity = step.watermarkOpacity,
                        angleDegrees = -30f,
                        fontSizeSp = 26f,
                        tiled = step.watermarkTiled,
                        outputFile = out,
                        onProgress = itemProgress
                    )
                }

                PipelineStepKind.PDF_PAGE_NUMBER -> {
                    pdfToolbox.addPageNumbers(
                        sourceFile = srcFile,
                        format = step.pdfPageNumberFormat,
                        position = step.pdfPageNumberPosition,
                        fontSizePt = 11f,
                        marginPt = 24f,
                        skipFirstPage = step.pdfPageNumberSkipFirst,
                        outputFile = out,
                        onProgress = itemProgress
                    )
                }

                PipelineStepKind.PDF_COMPRESS -> {
                    pdfToolbox.compressPdf(
                        sourceFile = srcFile,
                        quality = quality,
                        outputFile = out,
                        onProgress = itemProgress
                    )
                }

                PipelineStepKind.PDF_PROTECT -> {
                    pdfToolbox.encryptPdf(
                        sourceFile = srcFile,
                        password = pdfPassword,
                        outputFile = out,
                        onProgress = itemProgress
                    )
                }

                PipelineStepKind.PDF_TO_OFFICE -> {
                    when (itemFmt) {
                        FileFormat.DOCX, FileFormat.XLSX -> officeDocumentEngine.convertOffice(
                            sourceFile = srcFile,
                            sourceFormat = FileFormat.PDF,
                            targetFormat = itemFmt,
                            quality = quality,
                            outputFile = out,
                            baseTitle = base,
                            enableScannedPdfOcr = true,
                            ocrScript = step.ocrScript,
                            onProgress = itemProgress
                        )
                        FileFormat.TXT, FileFormat.MARKDOWN -> documentConverter.convertDocument(
                            sourceFile = srcFile,
                            sourceFormat = FileFormat.PDF,
                            targetFormat = itemFmt,
                            quality = quality,
                            outputFile = out,
                            baseTitle = base,
                            enableScannedPdfOcr = true,
                            ocrScript = step.ocrScript,
                            onProgress = itemProgress
                        )
                        else -> throw ConversionException(
                            ConversionError.UnsupportedConversion(sourceLabel = "PDF", targetLabel = itemFmt.label)
                        )
                    }
                }

                PipelineStepKind.VIDEO_TRANSFORM -> {
                    mediaConverter.convert(
                        source = srcFile,
                        sourceFormat = srcFmt,
                        targetFormat = itemFmt,
                        quality = quality,
                        output = out,
                        videoRotation = step.videoRotation,
                        videoCropAspect = step.videoCropAspect,
                        onProgress = itemProgress
                    )
                }

                PipelineStepKind.VIDEO_COMPRESS -> {
                    videoToolbox.compressVideo(
                        sourceFile = srcFile,
                        targetFormat = itemFmt,
                        quality = quality,
                        targetMaxHeight = step.videoTargetHeight,
                        outputFile = out,
                        targetSizeMb = step.videoTargetSizeMb,
                        videoRotation = step.videoRotation,
                        videoCropAspect = step.videoCropAspect,
                        onProgress = itemProgress
                    )
                }

                PipelineStepKind.VIDEO_MUTE -> {
                    videoToolbox.muteVideo(
                        sourceFile = srcFile,
                        targetFormat = itemFmt,
                        quality = quality,
                        outputFile = out,
                        onProgress = itemProgress
                    )
                }

                PipelineStepKind.VIDEO_TO_ANIMATED -> {
                    mediaConverter.convert(
                        source = srcFile,
                        sourceFormat = srcFmt,
                        targetFormat = itemFmt,
                        quality = quality,
                        output = out,
                        animatedFps = step.animatedFps,
                        animatedMaxWidth = step.animatedMaxWidth,
                        onProgress = itemProgress
                    )
                }

                PipelineStepKind.VIDEO_EXTRACT_AUDIO -> {
                    mediaConverter.convert(
                        source = srcFile,
                        sourceFormat = srcFmt,
                        targetFormat = itemFmt,
                        quality = quality,
                        output = out,
                        onProgress = itemProgress
                    )
                }

                PipelineStepKind.AUDIO_ENHANCE -> {
                    mediaConverter.convert(
                        source = srcFile,
                        sourceFormat = srcFmt,
                        targetFormat = itemFmt,
                        quality = quality,
                        output = out,
                        audioFadeInSec = if (step.audioFadeEnabled) 1.5f else 0f,
                        audioFadeOutSec = if (step.audioFadeEnabled) 1.5f else 0f,
                        audioNormalizeLoudness = step.audioNormalizeLoudness,
                        audioDenoise = step.audioDenoise,
                        onProgress = itemProgress
                    )
                }

                PipelineStepKind.SCRUB_METADATA -> {
                    privacySecurityEngine.scrubMetadata(
                        sourceFile = srcFile,
                        sourceFormat = srcFmt,
                        targetFormat = itemFmt,
                        quality = quality,
                        outputFile = out,
                        onProgress = itemProgress
                    )
                }

                PipelineStepKind.PACK_ARCHIVE,
                PipelineStepKind.IMAGE_STITCH,
                PipelineStepKind.IMAGE_TO_PDF,
                PipelineStepKind.A4_LAYOUT,
                PipelineStepKind.PDF_MERGE,
                PipelineStepKind.DOC_SCAN_ENHANCE,
                PipelineStepKind.OFFLINE_OCR,
                PipelineStepKind.IMAGE_GRID_SPLIT,
                PipelineStepKind.PDF_TO_IMAGES -> Unit
            }
            results += out to itemFmt
        }
        return results
    }

    private suspend fun convertDocumentToPdf(
        srcFile: File,
        srcFmt: FileFormat,
        quality: QualityPreset,
        outputFile: File,
        baseTitle: String,
        onProgress: (Float) -> Unit
    ) {
        when (srcFmt) {
            FileFormat.DOC, FileFormat.DOCX, FileFormat.XLS, FileFormat.XLSX, FileFormat.PPT, FileFormat.PPTX ->
                officeDocumentEngine.convertOffice(
                    sourceFile = srcFile,
                    sourceFormat = srcFmt,
                    targetFormat = FileFormat.PDF,
                    quality = quality,
                    outputFile = outputFile,
                    baseTitle = baseTitle,
                    onProgress = onProgress
                )
            FileFormat.OFD, FileFormat.EPUB, FileFormat.FB2, FileFormat.RTF,
            FileFormat.ODT, FileFormat.ODS, FileFormat.ODP, FileFormat.EML, FileFormat.MHTML ->
                specializedDocumentEngine.convert(
                    sourceFile = srcFile,
                    sourceFormat = srcFmt,
                    targetFormat = FileFormat.PDF,
                    quality = quality,
                    outputFile = outputFile,
                    baseTitle = baseTitle,
                    onProgress = onProgress
                )
            else ->
                documentConverter.convertDocument(
                    sourceFile = srcFile,
                    sourceFormat = srcFmt,
                    targetFormat = FileFormat.PDF,
                    quality = quality,
                    outputFile = outputFile,
                    baseTitle = baseTitle,
                    onProgress = onProgress
                )
        }
    }
}
