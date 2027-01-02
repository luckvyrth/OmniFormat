package com.omniformat.app.domain.model

import androidx.compose.runtime.Immutable
import org.json.JSONArray
import org.json.JSONObject

/**
 * Unambiguous input domain for a multi-step automation pipeline.
 * Splitting VIDEO and AUDIO plus adding DOCUMENT eliminates runtime format mismatches.
 */
enum class PipelineInputDomain {
    IMAGE,
    PDF,
    DOCUMENT,
    VIDEO,
    AUDIO;

    fun accepts(format: FileFormat): Boolean = when (this) {
        IMAGE -> format.category == MediaCategory.IMAGE && format != FileFormat.LIVP
        PDF -> format == FileFormat.PDF
        DOCUMENT -> format in DOCUMENT_TO_PDF_FORMATS
        VIDEO -> format.category == MediaCategory.VIDEO
        AUDIO -> format.category == MediaCategory.AUDIO
    }

    fun representativeFormat(): FileFormat = when (this) {
        IMAGE -> FileFormat.PNG
        PDF -> FileFormat.PDF
        DOCUMENT -> FileFormat.DOCX
        VIDEO -> FileFormat.MP4
        AUDIO -> FileFormat.MP3
    }

    fun pickerMimeTypes(): Array<String> = when (this) {
        IMAGE -> arrayOf("image/*")
        PDF -> arrayOf("application/pdf")
        DOCUMENT -> arrayOf("*/*")
        VIDEO -> arrayOf("video/*")
        AUDIO -> arrayOf("audio/*")
    }

    companion object {
        val DOCUMENT_TO_PDF_FORMATS: Set<FileFormat> = setOf(
            FileFormat.DOCX, FileFormat.DOC,
            FileFormat.XLSX, FileFormat.XLS,
            FileFormat.PPTX, FileFormat.PPT,
            FileFormat.MARKDOWN, FileFormat.TXT, FileFormat.HTML,
            FileFormat.OFD, FileFormat.RTF,
            FileFormat.ODT, FileFormat.ODS, FileFormat.ODP,
            FileFormat.EPUB, FileFormat.FB2, FileFormat.EML, FileFormat.MHTML
        )
    }
}

enum class PipelineStepGroup {
    IMAGE,
    DOCUMENT_PDF,
    MEDIA,
    PRIVACY_ARCHIVE
}

/**
 * 26 deterministic, unattended pipeline steps backed 100% by OmniFormat's verified offline engines.
 * Interactive-only canvases (hand signing, manual redaction) remain excluded so every pipeline
 * executes deterministically end-to-end with zero silent no-ops.
 */
enum class PipelineStepKind(val group: PipelineStepGroup) {
    // --- Image (8) ---
    IMAGE_CONVERT(PipelineStepGroup.IMAGE),
    IMAGE_TRANSFORM(PipelineStepGroup.IMAGE),
    IMAGE_WATERMARK(PipelineStepGroup.IMAGE),
    IMAGE_COMPRESS_KB(PipelineStepGroup.IMAGE),
    IMAGE_STITCH(PipelineStepGroup.IMAGE),
    IMAGE_GRID_SPLIT(PipelineStepGroup.IMAGE),
    IMAGE_TO_PDF(PipelineStepGroup.IMAGE),
    A4_LAYOUT(PipelineStepGroup.IMAGE),

    // --- Document & PDF (10) ---
    DOC_TO_PDF(PipelineStepGroup.DOCUMENT_PDF),
    DOC_SCAN_ENHANCE(PipelineStepGroup.DOCUMENT_PDF),
    OFFLINE_OCR(PipelineStepGroup.DOCUMENT_PDF),
    PDF_MERGE(PipelineStepGroup.DOCUMENT_PDF),
    PDF_PAGE_NUMBER(PipelineStepGroup.DOCUMENT_PDF),
    PDF_WATERMARK(PipelineStepGroup.DOCUMENT_PDF),
    PDF_COMPRESS(PipelineStepGroup.DOCUMENT_PDF),
    PDF_PROTECT(PipelineStepGroup.DOCUMENT_PDF),
    PDF_TO_IMAGES(PipelineStepGroup.DOCUMENT_PDF),
    PDF_TO_OFFICE(PipelineStepGroup.DOCUMENT_PDF),

    // --- Video & Audio (6) ---
    VIDEO_TRANSFORM(PipelineStepGroup.MEDIA),
    VIDEO_COMPRESS(PipelineStepGroup.MEDIA),
    VIDEO_MUTE(PipelineStepGroup.MEDIA),
    VIDEO_TO_ANIMATED(PipelineStepGroup.MEDIA),
    VIDEO_EXTRACT_AUDIO(PipelineStepGroup.MEDIA),
    AUDIO_ENHANCE(PipelineStepGroup.MEDIA),

    // --- Cross-domain Privacy & Archive (2) ---
    SCRUB_METADATA(PipelineStepGroup.PRIVACY_ARCHIVE),
    PACK_ARCHIVE(PipelineStepGroup.PRIVACY_ARCHIVE);

    val mergesMultipleIntoSingle: Boolean
        get() = this in setOf(
            IMAGE_STITCH, IMAGE_TO_PDF, A4_LAYOUT,
            OFFLINE_OCR, PDF_MERGE, PACK_ARCHIVE
        )

    fun acceptsInput(format: FileFormat, pdfLocked: Boolean = false): Boolean {
        if (pdfLocked) {
            // Once a PDF is encrypted, downstream PDF mutations cannot open it without password;
            // only archive packing is legally permitted afterward.
            return this == PACK_ARCHIVE
        }
        return when (this) {
            IMAGE_CONVERT, IMAGE_TRANSFORM, IMAGE_WATERMARK, IMAGE_COMPRESS_KB,
            IMAGE_STITCH, IMAGE_GRID_SPLIT, IMAGE_TO_PDF ->
                format.category == MediaCategory.IMAGE && format != FileFormat.LIVP
            A4_LAYOUT ->
                (format.category == MediaCategory.IMAGE && format != FileFormat.LIVP) ||
                    format == FileFormat.PDF || format == FileFormat.OFD
            DOC_TO_PDF ->
                format in PipelineInputDomain.DOCUMENT_TO_PDF_FORMATS
            DOC_SCAN_ENHANCE ->
                (format.category == MediaCategory.IMAGE && format != FileFormat.LIVP) || format == FileFormat.PDF
            OFFLINE_OCR ->
                format == FileFormat.PDF || format in OCR_IMAGE_FORMATS
            PDF_MERGE, PDF_PAGE_NUMBER, PDF_WATERMARK, PDF_COMPRESS,
            PDF_PROTECT, PDF_TO_IMAGES, PDF_TO_OFFICE ->
                format == FileFormat.PDF
            VIDEO_TRANSFORM, VIDEO_COMPRESS, VIDEO_MUTE, VIDEO_TO_ANIMATED, VIDEO_EXTRACT_AUDIO ->
                format.category == MediaCategory.VIDEO
            AUDIO_ENHANCE ->
                format.category == MediaCategory.AUDIO || format.category == MediaCategory.VIDEO
            SCRUB_METADATA ->
                format in SCRUBBABLE_FORMATS
            PACK_ARCHIVE ->
                format.category != MediaCategory.ARCHIVE
        }
    }

    fun defaultTargetFormat(inputFormat: FileFormat): FileFormat = when (this) {
        IMAGE_CONVERT -> FileFormat.JPG
        IMAGE_TRANSFORM -> if (inputFormat in listOf(FileFormat.JPG, FileFormat.PNG, FileFormat.WEBP)) inputFormat else FileFormat.PNG
        IMAGE_WATERMARK -> if (inputFormat == FileFormat.PNG || inputFormat == FileFormat.WEBP) inputFormat else FileFormat.JPG
        IMAGE_COMPRESS_KB -> FileFormat.JPG
        IMAGE_STITCH -> FileFormat.PNG
        IMAGE_GRID_SPLIT -> FileFormat.PNG
        IMAGE_TO_PDF -> FileFormat.PDF
        A4_LAYOUT -> FileFormat.PDF
        DOC_TO_PDF -> FileFormat.PDF
        DOC_SCAN_ENHANCE -> FileFormat.PNG
        OFFLINE_OCR -> FileFormat.PDF
        PDF_MERGE, PDF_PAGE_NUMBER, PDF_WATERMARK, PDF_COMPRESS, PDF_PROTECT -> FileFormat.PDF
        PDF_TO_IMAGES -> FileFormat.PNG
        PDF_TO_OFFICE -> FileFormat.DOCX
        VIDEO_TRANSFORM, VIDEO_COMPRESS, VIDEO_MUTE -> FileFormat.MP4
        VIDEO_TO_ANIMATED -> FileFormat.GIF
        VIDEO_EXTRACT_AUDIO -> FileFormat.MP3
        AUDIO_ENHANCE -> FileFormat.MP3
        SCRUB_METADATA -> inputFormat
        PACK_ARCHIVE -> FileFormat.ZIP
    }

    fun allowedTargetFormats(inputFormat: FileFormat): List<FileFormat> = when (this) {
        IMAGE_CONVERT -> listOf(FileFormat.JPG, FileFormat.PNG, FileFormat.WEBP, FileFormat.HEIC)
        IMAGE_TRANSFORM -> listOf(FileFormat.JPG, FileFormat.PNG, FileFormat.WEBP)
        IMAGE_WATERMARK -> listOf(FileFormat.JPG, FileFormat.PNG, FileFormat.WEBP)
        IMAGE_COMPRESS_KB -> listOf(FileFormat.JPG, FileFormat.WEBP, FileFormat.HEIC)
        IMAGE_STITCH -> listOf(FileFormat.PNG, FileFormat.JPG)
        IMAGE_GRID_SPLIT -> listOf(FileFormat.PNG, FileFormat.JPG, FileFormat.WEBP)
        IMAGE_TO_PDF -> listOf(FileFormat.PDF)
        A4_LAYOUT -> listOf(FileFormat.PDF, FileFormat.PNG)
        DOC_TO_PDF -> listOf(FileFormat.PDF)
        DOC_SCAN_ENHANCE -> listOf(FileFormat.PNG, FileFormat.PDF, FileFormat.JPG)
        OFFLINE_OCR -> listOf(FileFormat.PDF, FileFormat.DOCX, FileFormat.TXT, FileFormat.MARKDOWN)
        PDF_MERGE, PDF_PAGE_NUMBER, PDF_WATERMARK, PDF_COMPRESS, PDF_PROTECT -> listOf(FileFormat.PDF)
        PDF_TO_IMAGES -> listOf(FileFormat.PNG, FileFormat.JPG)
        PDF_TO_OFFICE -> listOf(FileFormat.DOCX, FileFormat.XLSX, FileFormat.TXT, FileFormat.MARKDOWN)
        VIDEO_TRANSFORM -> listOf(FileFormat.MP4, FileFormat.MOV)
        VIDEO_COMPRESS -> listOf(FileFormat.MP4, FileFormat.MKV, FileFormat.MOV)
        VIDEO_MUTE -> listOf(FileFormat.MP4, FileFormat.MOV)
        VIDEO_TO_ANIMATED -> listOf(FileFormat.GIF, FileFormat.WEBP, FileFormat.APNG)
        VIDEO_EXTRACT_AUDIO -> listOf(FileFormat.MP3, FileFormat.M4A, FileFormat.FLAC, FileFormat.WAV)
        AUDIO_ENHANCE -> listOf(FileFormat.MP3, FileFormat.M4A, FileFormat.WAV, FileFormat.FLAC)
        SCRUB_METADATA -> listOf(inputFormat)
        PACK_ARCHIVE -> listOf(FileFormat.ZIP, FileFormat.TGZ)
    }

    companion object {
        val OCR_IMAGE_FORMATS: Set<FileFormat> = setOf(
            FileFormat.JPG, FileFormat.PNG, FileFormat.WEBP, FileFormat.HEIC,
            FileFormat.AVIF, FileFormat.BMP, FileFormat.TIFF
        )
        val SCRUBBABLE_FORMATS: Set<FileFormat> = setOf(
            FileFormat.JPG, FileFormat.PNG, FileFormat.WEBP, FileFormat.HEIC,
            FileFormat.PDF, FileFormat.MP4, FileFormat.MKV, FileFormat.MOV,
            FileFormat.MP3, FileFormat.M4A, FileFormat.FLAC, FileFormat.WAV
        )
    }
}

@Immutable
data class PipelineStep(
    val kind: PipelineStepKind,
    val targetFormat: FileFormat? = null,
    val targetSizeKb: Int = 200,
    val stripExif: Boolean = true,
    val imageScalePercent: Int = 100,
    val imageRotationDegrees: Int = 0,
    val imageGrayscale: Boolean = false,
    val stitchOrientation: StitchOrientation = StitchOrientation.VERTICAL,
    val imageGridMode: ImageGridMode = ImageGridMode.GRID_3X3,
    val splitLongImageToA4: Boolean = true,
    val a4LayoutMode: A4LayoutMode = A4LayoutMode.INVOICE_2UP,
    val watermarkText: String = "",
    val watermarkOpacity: Float = 0.22f,
    val watermarkTiled: Boolean = true,
    val scanEnhanceMode: ScanEnhanceMode = ScanEnhanceMode.BW_DOCUMENT,
    val ocrScript: OcrScript = OcrScript.CHINESE,
    val pdfPageNumberFormat: PdfPageNumberFormat = PdfPageNumberFormat.PAGE_OF_TOTAL,
    val pdfPageNumberPosition: PdfPageNumberPosition = PdfPageNumberPosition.BOTTOM_CENTER,
    val pdfPageNumberSkipFirst: Boolean = false,
    val videoTargetHeight: Int = 720,
    val videoTargetSizeMb: Float = 0f,
    val videoRotation: VideoRotationOption = VideoRotationOption.NONE,
    val videoCropAspect: VideoCropAspect = VideoCropAspect.NONE,
    val animatedFps: Int = 12,
    val animatedMaxWidth: Int = 480,
    val audioDenoise: Boolean = true,
    val audioNormalizeLoudness: Boolean = true,
    val audioFadeEnabled: Boolean = false
) {
    fun resolvedOutputFormat(inputFormat: FileFormat): FileFormat {
        if (kind == PipelineStepKind.SCRUB_METADATA) return inputFormat
        val allowed = kind.allowedTargetFormats(inputFormat)
        return targetFormat?.takeIf { it in allowed } ?: kind.defaultTargetFormat(inputFormat)
    }
}

@Immutable
data class ConversionPipeline(
    val id: String,
    val name: String,
    val builtInKey: String? = null,
    val inputDomain: PipelineInputDomain,
    val steps: List<PipelineStep>
) {
    val isBuiltIn: Boolean get() = builtInKey != null

    val requiresPdfProtectPassword: Boolean
        get() = steps.any { it.kind == PipelineStepKind.PDF_PROTECT }

    val supportsZipPassword: Boolean
        get() = steps.any { it.kind == PipelineStepKind.PACK_ARCHIVE && (it.targetFormat == null || it.targetFormat == FileFormat.ZIP) }

    val hasWatermarkStep: Boolean
        get() = steps.any { it.kind == PipelineStepKind.IMAGE_WATERMARK || it.kind == PipelineStepKind.PDF_WATERMARK }

    fun acceptsInitialFormat(format: FileFormat): Boolean =
        inputDomain.accepts(format) && (steps.firstOrNull()?.kind?.acceptsInput(format) == true)

    fun effectivePickerMimeTypes(): Array<String> = inputDomain.pickerMimeTypes()

    fun resolvedFinalOutputFormat(initialFormat: FileFormat = inputDomain.representativeFormat()): FileFormat {
        var current = initialFormat
        steps.forEach { step ->
            current = step.resolvedOutputFormat(current)
        }
        return current
    }

    companion object {
        const val MIN_STEPS = 2
        const val MAX_STEPS = 5

        const val KEY_SCAN_OCR_WATERMARK = "pipe_scan_ocr_watermark"
        const val KEY_GOV_IMAGE_PACK = "pipe_gov_image_pack"
        const val KEY_MEETING_VOICE_CLEAN = "pipe_meeting_voice_clean"
        const val KEY_PDF_CONTRACT_POLISH = "pipe_pdf_contract_polish"

        val BUILT_IN_PIPELINES: List<ConversionPipeline> = listOf(
            // Lossless PNG intermediate from scan enhance -> sharp single-pass searchable OCR PDF -> watermark
            ConversionPipeline(
                id = "builtin_$KEY_SCAN_OCR_WATERMARK",
                name = "",
                builtInKey = KEY_SCAN_OCR_WATERMARK,
                inputDomain = PipelineInputDomain.IMAGE,
                steps = listOf(
                    PipelineStep(
                        kind = PipelineStepKind.DOC_SCAN_ENHANCE,
                        targetFormat = FileFormat.PNG,
                        scanEnhanceMode = ScanEnhanceMode.BW_DOCUMENT
                    ),
                    PipelineStep(
                        kind = PipelineStepKind.OFFLINE_OCR,
                        targetFormat = FileFormat.PDF,
                        ocrScript = OcrScript.CHINESE
                    ),
                    PipelineStep(
                        kind = PipelineStepKind.PDF_WATERMARK,
                        targetFormat = FileFormat.PDF,
                        watermarkText = "",
                        watermarkOpacity = 0.22f,
                        watermarkTiled = true
                    )
                )
            ),
            // FIXED logical order: Watermark FIRST -> Compress <= 200 KB & strip EXIF -> Pack ZIP
            ConversionPipeline(
                id = "builtin_$KEY_GOV_IMAGE_PACK",
                name = "",
                builtInKey = KEY_GOV_IMAGE_PACK,
                inputDomain = PipelineInputDomain.IMAGE,
                steps = listOf(
                    PipelineStep(
                        kind = PipelineStepKind.IMAGE_WATERMARK,
                        targetFormat = FileFormat.JPG,
                        watermarkText = "",
                        watermarkOpacity = 0.22f,
                        watermarkTiled = true
                    ),
                    PipelineStep(
                        kind = PipelineStepKind.IMAGE_COMPRESS_KB,
                        targetFormat = FileFormat.JPG,
                        targetSizeKb = 200,
                        stripExif = true
                    ),
                    PipelineStep(
                        kind = PipelineStepKind.PACK_ARCHIVE,
                        targetFormat = FileFormat.ZIP
                    )
                )
            ),
            ConversionPipeline(
                id = "builtin_$KEY_MEETING_VOICE_CLEAN",
                name = "",
                builtInKey = KEY_MEETING_VOICE_CLEAN,
                inputDomain = PipelineInputDomain.AUDIO,
                steps = listOf(
                    PipelineStep(
                        kind = PipelineStepKind.AUDIO_ENHANCE,
                        targetFormat = FileFormat.MP3,
                        audioDenoise = true,
                        audioNormalizeLoudness = true
                    ),
                    PipelineStep(
                        kind = PipelineStepKind.SCRUB_METADATA
                    )
                )
            ),
            ConversionPipeline(
                id = "builtin_$KEY_PDF_CONTRACT_POLISH",
                name = "",
                builtInKey = KEY_PDF_CONTRACT_POLISH,
                inputDomain = PipelineInputDomain.PDF,
                steps = listOf(
                    PipelineStep(
                        kind = PipelineStepKind.PDF_PAGE_NUMBER,
                        targetFormat = FileFormat.PDF,
                        pdfPageNumberFormat = PdfPageNumberFormat.PAGE_OF_TOTAL,
                        pdfPageNumberPosition = PdfPageNumberPosition.BOTTOM_CENTER
                    ),
                    PipelineStep(
                        kind = PipelineStepKind.PDF_WATERMARK,
                        targetFormat = FileFormat.PDF,
                        watermarkText = "",
                        watermarkOpacity = 0.22f,
                        watermarkTiled = true
                    ),
                    PipelineStep(
                        kind = PipelineStepKind.PDF_COMPRESS,
                        targetFormat = FileFormat.PDF
                    )
                )
            )
        )

        fun toJson(pipeline: ConversionPipeline): JSONObject = JSONObject().apply {
            put("id", pipeline.id)
            put("name", pipeline.name.trim().take(32))
            put("builtInKey", pipeline.builtInKey ?: "")
            put("inputDomain", pipeline.inputDomain.name)
            val arr = JSONArray()
            pipeline.steps.take(MAX_STEPS).forEach { step ->
                arr.put(
                    JSONObject().apply {
                        put("kind", step.kind.name)
                        put("targetFormat", step.targetFormat?.name ?: "")
                        put("targetSizeKb", step.targetSizeKb.coerceIn(10, 20_480))
                        put("stripExif", step.stripExif)
                        put("imageScalePercent", step.imageScalePercent.coerceIn(25, 200))
                        put("imageRotationDegrees", step.imageRotationDegrees)
                        put("imageGrayscale", step.imageGrayscale)
                        put("stitchOrientation", step.stitchOrientation.name)
                        put("imageGridMode", step.imageGridMode.name)
                        put("splitLongImageToA4", step.splitLongImageToA4)
                        put("a4LayoutMode", step.a4LayoutMode.name)
                        put("watermarkText", step.watermarkText.take(48))
                        put("watermarkOpacity", step.watermarkOpacity.takeIf { it.isFinite() }?.toDouble() ?: 0.22)
                        put("watermarkTiled", step.watermarkTiled)
                        put("scanEnhanceMode", step.scanEnhanceMode.name)
                        put("ocrScript", step.ocrScript.name)
                        put("pdfPageNumberFormat", step.pdfPageNumberFormat.name)
                        put("pdfPageNumberPosition", step.pdfPageNumberPosition.name)
                        put("pdfPageNumberSkipFirst", step.pdfPageNumberSkipFirst)
                        put("videoTargetHeight", step.videoTargetHeight.coerceIn(360, 2160))
                        put("videoTargetSizeMb", step.videoTargetSizeMb.takeIf { it.isFinite() }?.toDouble() ?: 0.0)
                        put("videoRotation", step.videoRotation.name)
                        put("videoCropAspect", step.videoCropAspect.name)
                        put("animatedFps", step.animatedFps.coerceIn(5, 24))
                        put("animatedMaxWidth", step.animatedMaxWidth.coerceIn(240, 1080))
                        put("audioDenoise", step.audioDenoise)
                        put("audioNormalizeLoudness", step.audioNormalizeLoudness)
                        put("audioFadeEnabled", step.audioFadeEnabled)
                    }
                )
            }
            put("steps", arr)
        }

        fun fromJson(obj: JSONObject): ConversionPipeline? {
            val id = obj.optString("id").trim().takeIf { it.isNotBlank() } ?: return null
            val builtInKey = obj.optString("builtInKey").trim().takeIf { it.isNotBlank() }
            val name = obj.optString("name").trim().take(32)
            if (builtInKey == null && name.isBlank()) return null

            val arr = obj.optJSONArray("steps") ?: return null
            val steps = buildList {
                for (i in 0 until arr.length().coerceAtMost(MAX_STEPS)) {
                    val sObj = arr.optJSONObject(i) ?: continue
                    val kind = runCatching { PipelineStepKind.valueOf(sObj.optString("kind")) }.getOrNull()
                        ?: return null
                    val fmt = sObj.optString("targetFormat").takeIf { it.isNotBlank() }?.let { raw ->
                        runCatching { FileFormat.valueOf(raw) }.getOrNull()
                    }
                    val rawOp = sObj.optDouble("watermarkOpacity", 0.22).toFloat()
                    val rawMb = sObj.optDouble("videoTargetSizeMb", 0.0).toFloat()
                    add(
                        PipelineStep(
                            kind = kind,
                            targetFormat = fmt,
                            targetSizeKb = sObj.optInt("targetSizeKb", 200).coerceIn(10, 20_480),
                            stripExif = sObj.optBoolean("stripExif", true),
                            imageScalePercent = sObj.optInt("imageScalePercent", 100).coerceIn(25, 200),
                            imageRotationDegrees = sObj.optInt("imageRotationDegrees", 0).let {
                                if (it in setOf(0, 90, 180, 270)) it else 0
                            },
                            imageGrayscale = sObj.optBoolean("imageGrayscale", false),
                            stitchOrientation = runCatching {
                                StitchOrientation.valueOf(sObj.optString("stitchOrientation", "VERTICAL"))
                            }.getOrDefault(StitchOrientation.VERTICAL),
                            imageGridMode = runCatching {
                                ImageGridMode.valueOf(sObj.optString("imageGridMode", "GRID_3X3"))
                            }.getOrDefault(ImageGridMode.GRID_3X3),
                            splitLongImageToA4 = sObj.optBoolean("splitLongImageToA4", true),
                            a4LayoutMode = runCatching {
                                A4LayoutMode.valueOf(sObj.optString("a4LayoutMode", "INVOICE_2UP"))
                            }.getOrDefault(A4LayoutMode.INVOICE_2UP),
                            watermarkText = sObj.optString("watermarkText").take(48),
                            watermarkOpacity = (if (rawOp.isFinite()) rawOp else 0.22f).coerceIn(0.05f, 0.80f),
                            watermarkTiled = sObj.optBoolean("watermarkTiled", true),
                            scanEnhanceMode = runCatching {
                                ScanEnhanceMode.valueOf(sObj.optString("scanEnhanceMode", "BW_DOCUMENT"))
                            }.getOrDefault(ScanEnhanceMode.BW_DOCUMENT),
                            ocrScript = runCatching {
                                OcrScript.valueOf(sObj.optString("ocrScript", "CHINESE"))
                            }.getOrDefault(OcrScript.CHINESE),
                            pdfPageNumberFormat = runCatching {
                                PdfPageNumberFormat.valueOf(sObj.optString("pdfPageNumberFormat", "PAGE_OF_TOTAL"))
                            }.getOrDefault(PdfPageNumberFormat.PAGE_OF_TOTAL),
                            pdfPageNumberPosition = runCatching {
                                PdfPageNumberPosition.valueOf(sObj.optString("pdfPageNumberPosition", "BOTTOM_CENTER"))
                            }.getOrDefault(PdfPageNumberPosition.BOTTOM_CENTER),
                            pdfPageNumberSkipFirst = sObj.optBoolean("pdfPageNumberSkipFirst", false),
                            videoTargetHeight = sObj.optInt("videoTargetHeight", 720).coerceIn(360, 2160),
                            videoTargetSizeMb = (if (rawMb.isFinite()) rawMb else 0f).coerceIn(0f, 4096f),
                            videoRotation = runCatching {
                                VideoRotationOption.valueOf(sObj.optString("videoRotation", "NONE"))
                            }.getOrDefault(VideoRotationOption.NONE),
                            videoCropAspect = runCatching {
                                VideoCropAspect.valueOf(sObj.optString("videoCropAspect", "NONE"))
                            }.getOrDefault(VideoCropAspect.NONE),
                            animatedFps = sObj.optInt("animatedFps", 12).coerceIn(5, 24),
                            animatedMaxWidth = sObj.optInt("animatedMaxWidth", 480).coerceIn(240, 1080),
                            audioDenoise = sObj.optBoolean("audioDenoise", true),
                            audioNormalizeLoudness = sObj.optBoolean("audioNormalizeLoudness", true),
                            audioFadeEnabled = sObj.optBoolean("audioFadeEnabled", false)
                        )
                    )
                }
            }

            // Backward-compatible migration for legacy "MEDIA" domain from early v1.2.0 backups
            val rawDomain = obj.optString("inputDomain")
            val domain = if (rawDomain == "MEDIA") {
                val firstKind = steps.firstOrNull()?.kind
                if (firstKind in setOf(
                        PipelineStepKind.VIDEO_COMPRESS,
                        PipelineStepKind.VIDEO_TRANSFORM,
                        PipelineStepKind.VIDEO_MUTE,
                        PipelineStepKind.VIDEO_TO_ANIMATED,
                        PipelineStepKind.VIDEO_EXTRACT_AUDIO
                    )
                ) {
                    PipelineInputDomain.VIDEO
                } else {
                    PipelineInputDomain.AUDIO
                }
            } else {
                runCatching { PipelineInputDomain.valueOf(rawDomain) }.getOrNull() ?: return null
            }

            val candidate = ConversionPipeline(
                id = id,
                name = name,
                builtInKey = builtInKey,
                inputDomain = domain,
                steps = steps
            )
            return if (PipelineValidator.validate(candidate).isValid) candidate else null
        }
    }
}

sealed interface PipelineValidationError {
    data class TooFewSteps(val minSteps: Int) : PipelineValidationError
    data class TooManySteps(val maxSteps: Int) : PipelineValidationError
    data class InputDomainMismatch(val formatLabel: String) : PipelineValidationError
    data class StepAfterPdfProtect(val stepNumber: Int) : PipelineValidationError
    data class StepInputIncompatible(val stepNumber: Int, val formatLabel: String) : PipelineValidationError
    data object ArchiveMustBeLast : PipelineValidationError
    data object DuplicateAdjacentStep : PipelineValidationError
    data class InvalidTargetFormat(val stepNumber: Int, val formatLabel: String) : PipelineValidationError
}

sealed interface PipelineValidationWarning {
    data class CompressBeforeReencode(val targetSizeKb: Int) : PipelineValidationWarning
    data object ScrubBeforeReencode : PipelineValidationWarning
    data object ScanPdfBeforeOcr : PipelineValidationWarning
}

data class PipelineValidationResult(
    val isValid: Boolean,
    val errorReason: String? = null,
    val warningReason: String? = null,
    val finalOutputFormat: FileFormat? = null,
    val finalPdfLocked: Boolean = false,
    val errorCode: PipelineValidationError? = null,
    val warningCode: PipelineValidationWarning? = null
)

/**
 * Compile-time / pre-execution strong contract validator for multi-step pipelines.
 * Enforces exact format compatibility, PDF encryption terminal lock (`PDF_LOCKED`),
 * archive-last rule, and non-intrusive order tips.
 */
object PipelineValidator {

    fun validate(
        pipeline: ConversionPipeline,
        initialFormat: FileFormat = pipeline.inputDomain.representativeFormat()
    ): PipelineValidationResult {
        if (pipeline.steps.size < ConversionPipeline.MIN_STEPS) {
            return PipelineValidationResult(
                isValid = false,
                errorReason = "流程至少需要 ${ConversionPipeline.MIN_STEPS} 个步骤",
                errorCode = PipelineValidationError.TooFewSteps(ConversionPipeline.MIN_STEPS)
            )
        }
        if (pipeline.steps.size > ConversionPipeline.MAX_STEPS) {
            return PipelineValidationResult(
                isValid = false,
                errorReason = "流程最多支持 ${ConversionPipeline.MAX_STEPS} 个步骤",
                errorCode = PipelineValidationError.TooManySteps(ConversionPipeline.MAX_STEPS)
            )
        }
        if (!pipeline.inputDomain.accepts(initialFormat)) {
            return PipelineValidationResult(
                isValid = false,
                errorReason = "输入格式 ${initialFormat.label} 不匹配该流程的输入类型",
                errorCode = PipelineValidationError.InputDomainMismatch(initialFormat.label)
            )
        }
        var currentFormat = initialFormat
        var pdfLocked = false
        var warning: String? = null
        var warningCode: PipelineValidationWarning? = null

        pipeline.steps.forEachIndexed { idx, step ->
            if (!step.kind.acceptsInput(currentFormat, pdfLocked)) {
                val reason = if (pdfLocked) {
                    "第 ${idx + 1} 步不可接在「PDF 密码加密」之后（加密后仅支持打包归档）"
                } else {
                    "第 ${idx + 1} 步无法接受上一步产物格式 ${currentFormat.label}"
                }
                val code = if (pdfLocked) {
                    PipelineValidationError.StepAfterPdfProtect(idx + 1)
                } else {
                    PipelineValidationError.StepInputIncompatible(idx + 1, currentFormat.label)
                }
                return PipelineValidationResult(isValid = false, errorReason = reason, errorCode = code)
            }
            if (step.kind == PipelineStepKind.PACK_ARCHIVE && idx != pipeline.steps.lastIndex) {
                return PipelineValidationResult(
                    isValid = false,
                    errorReason = "打包归档仅可作为流程的最后一步",
                    errorCode = PipelineValidationError.ArchiveMustBeLast
                )
            }
            if (idx > 0 && pipeline.steps[idx - 1].kind == step.kind) {
                return PipelineValidationResult(
                    isValid = false,
                    errorReason = "请勿连续重复添加相同步骤",
                    errorCode = PipelineValidationError.DuplicateAdjacentStep
                )
            }
            if (warning == null && idx > 0) {
                val prev = pipeline.steps[idx - 1]
                when {
                    prev.kind == PipelineStepKind.IMAGE_COMPRESS_KB && step.kind in setOf(
                        PipelineStepKind.IMAGE_WATERMARK,
                        PipelineStepKind.IMAGE_CONVERT,
                        PipelineStepKind.IMAGE_TRANSFORM
                    ) -> {
                        warning = "提示：按 KB 压图后再做图像重编码可能超出 ${prev.targetSizeKb} KB 限额，建议先处理再压图"
                        warningCode = PipelineValidationWarning.CompressBeforeReencode(prev.targetSizeKb)
                    }
                    prev.kind == PipelineStepKind.SCRUB_METADATA && step.kind != PipelineStepKind.PACK_ARCHIVE -> {
                        warning = "提示：元数据清零后继续编码可能重新写入软件标签，建议放在打包前最后一步"
                        warningCode = PipelineValidationWarning.ScrubBeforeReencode
                    }
                    prev.kind == PipelineStepKind.DOC_SCAN_ENHANCE &&
                        prev.resolvedOutputFormat(FileFormat.PNG) == FileFormat.PDF &&
                        step.kind == PipelineStepKind.OFFLINE_OCR -> {
                        warning = "提示：扫描增强选择输出 PNG 再接 OCR，可避免二次有损压缩"
                        warningCode = PipelineValidationWarning.ScanPdfBeforeOcr
                    }
                }
            }
            val outFmt = step.resolvedOutputFormat(currentFormat)
            val allowed = step.kind.allowedTargetFormats(currentFormat)
            if (outFmt !in allowed) {
                return PipelineValidationResult(
                    isValid = false,
                    errorReason = "第 ${idx + 1} 步目标格式 ${outFmt.label} 不在合法输出范围内",
                    errorCode = PipelineValidationError.InvalidTargetFormat(idx + 1, outFmt.label)
                )
            }
            if (step.kind == PipelineStepKind.PDF_PROTECT) {
                pdfLocked = true
            }
            currentFormat = outFmt
        }
        return PipelineValidationResult(
            isValid = true,
            warningReason = warning,
            finalOutputFormat = currentFormat,
            finalPdfLocked = pdfLocked,
            warningCode = warningCode
        )
    }

    fun nextAllowedKinds(
        currentFormat: FileFormat,
        previousKind: PipelineStepKind? = null,
        pdfLocked: Boolean = false
    ): List<PipelineStepKind> {
        if (previousKind == PipelineStepKind.PACK_ARCHIVE) return emptyList()
        return PipelineStepKind.entries.filter { kind ->
            kind.acceptsInput(currentFormat, pdfLocked) && kind != previousKind
        }
    }
}
