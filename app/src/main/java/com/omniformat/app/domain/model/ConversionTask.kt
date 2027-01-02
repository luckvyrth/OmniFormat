package com.omniformat.app.domain.model

import androidx.compose.runtime.Immutable

enum class TaskStatus {
    QUEUED,
    CONVERTING,
    COMPLETED,
    FAILED;

    val isActive: Boolean get() = this == QUEUED || this == CONVERTING
}

enum class ImageRotationOption(val degrees: Float) {
    NONE(0f),
    ROTATE_90_LEFT(-90f),
    ROTATE_90_RIGHT(90f),
    ROTATE_180(180f)
}

enum class StitchOrientation {
    VERTICAL,
    HORIZONTAL
}

enum class ImageScaleMode {
    OVERALL,
    WIDTH,
    HEIGHT
}

enum class ImageCropAspect(val ratioWidth: Float, val ratioHeight: Float) {
    NONE(0f, 0f),
    SQUARE(1f, 1f),
    RATIO_4_3(4f, 3f),
    RATIO_16_9(16f, 9f),
    RATIO_3_4(3f, 4f)
}

enum class PdfTaskAction {
    NONE,
    MERGE_PDFS,
    COMPRESS_PDF,
    SPLIT_RANGE,
    SPLIT_CHUNKS,
    LONG_IMAGE,
    ORGANIZE_PAGES,
    ENCRYPT_PDF,
    UNLOCK_PDF,
    WATERMARK_PDF,
    SCAN_ENHANCE,
    A4_LAYOUT,
    SIGN_PDF,
    PRIVACY_REDACT,
    ADD_PAGE_NUMBERS
}

enum class PdfPageNumberFormat {
    PAGE_OF_TOTAL,
    PAGE_ONLY,
    CJK_PAGE
}

enum class PdfPageNumberPosition {
    BOTTOM_CENTER,
    BOTTOM_RIGHT,
    TOP_RIGHT
}

enum class ImageGridMode(val cols: Int, val rows: Int) {
    GRID_3X3(3, 3),
    GRID_3X2(3, 2),
    GRID_3X1(3, 1);

    val tileCount: Int get() = cols * rows
}

enum class RedactionStyle {
    MOSAIC,
    BLUR,
    SOLID_BLACK,
    SOLID_WHITE
}

enum class RedactionToolMode {
    RECTANGLE,
    BRUSH
}

@Immutable
data class RedactionStroke(
    val pageIndex: Int = 0,
    val points: List<Pair<Float, Float>>,
    val widthRatio: Float = 0.045f,
    val style: RedactionStyle = RedactionStyle.MOSAIC
) {
    val isMeaningful: Boolean get() = points.isNotEmpty()

    companion object {
        fun encodeList(strokes: List<RedactionStroke>): String {
            if (strokes.isEmpty()) return ""
            return strokes.mapNotNull { st ->
                if (st.points.isEmpty()) return@mapNotNull null
                val pts = st.points.take(180).joinToString("|") { (x, y) ->
                    String.format(java.util.Locale.ROOT, "%.4f:%.4f", x.coerceIn(0f, 1f), y.coerceIn(0f, 1f))
                }
                String.format(
                    java.util.Locale.ROOT,
                    "%d,%.4f,%s,%s",
                    st.pageIndex.coerceAtLeast(0),
                    st.widthRatio.coerceIn(0.015f, 0.16f),
                    st.style.name,
                    pts
                )
            }.joinToString(";")
        }

        fun decodeList(spec: String): List<RedactionStroke> {
            if (spec.isBlank()) return emptyList()
            return spec.split(';').mapNotNull { token ->
                val p = token.split(',', limit = 4)
                if (p.size < 4) return@mapNotNull null
                val page = p[0].trim().toIntOrNull()?.coerceAtLeast(0) ?: return@mapNotNull null
                val width = p[1].trim().toFloatOrNull()?.takeIf(Float::isFinite)?.coerceIn(0.015f, 0.16f)
                    ?: return@mapNotNull null
                val st = runCatching { RedactionStyle.valueOf(p[2].trim()) }.getOrDefault(RedactionStyle.MOSAIC)
                val pts = p[3].split('|').mapNotNull { pair ->
                    val xy = pair.split(':')
                    if (xy.size != 2) return@mapNotNull null
                    val x = xy[0].trim().toFloatOrNull()?.takeIf(Float::isFinite)?.coerceIn(0f, 1f) ?: return@mapNotNull null
                    val y = xy[1].trim().toFloatOrNull()?.takeIf(Float::isFinite)?.coerceIn(0f, 1f) ?: return@mapNotNull null
                    x to y
                }
                if (pts.isEmpty()) null else RedactionStroke(page, pts, width, st)
            }
        }
    }
}

@Immutable
sealed interface RedactionOp {
    val pageIndex: Int

    @Immutable
    data class BoxOp(val box: RedactionBox) : RedactionOp {
        override val pageIndex: Int get() = box.pageIndex
    }

    @Immutable
    data class StrokeOp(val stroke: RedactionStroke) : RedactionOp {
        override val pageIndex: Int get() = stroke.pageIndex
    }
}

@Immutable
data class RedactionBox(
    val pageIndex: Int = 0,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val style: RedactionStyle = RedactionStyle.MOSAIC
) {
    fun normalized(): RedactionBox {
        val l = minOf(left, right).coerceIn(0f, 1f)
        val r = maxOf(left, right).coerceIn(0f, 1f)
        val t = minOf(top, bottom).coerceIn(0f, 1f)
        val b = maxOf(top, bottom).coerceIn(0f, 1f)
        return copy(pageIndex = pageIndex.coerceAtLeast(0), left = l, top = t, right = r, bottom = b)
    }

    val isMeaningful: Boolean
        get() = kotlin.math.abs(right - left) >= 0.012f && kotlin.math.abs(bottom - top) >= 0.012f

    companion object {
        fun encodeList(boxes: List<RedactionBox>): String {
            if (boxes.isEmpty()) return ""
            return boxes.joinToString(";") { raw ->
                val b = raw.normalized()
                String.format(
                    java.util.Locale.ROOT,
                    "%d,%.4f,%.4f,%.4f,%.4f,%s",
                    b.pageIndex, b.left, b.top, b.right, b.bottom, b.style.name
                )
            }
        }

        fun decodeList(spec: String): List<RedactionBox> {
            if (spec.isBlank()) return emptyList()
            return spec.split(';').mapNotNull { token ->
                val p = token.split(',')
                if (p.size < 6) return@mapNotNull null
                val page = p[0].trim().toIntOrNull()?.coerceAtLeast(0) ?: return@mapNotNull null
                val l = p[1].trim().toFloatOrNull()?.takeIf(Float::isFinite) ?: return@mapNotNull null
                val t = p[2].trim().toFloatOrNull()?.takeIf(Float::isFinite) ?: return@mapNotNull null
                val r = p[3].trim().toFloatOrNull()?.takeIf(Float::isFinite) ?: return@mapNotNull null
                val b = p[4].trim().toFloatOrNull()?.takeIf(Float::isFinite) ?: return@mapNotNull null
                val st = runCatching { RedactionStyle.valueOf(p[5].trim()) }.getOrDefault(RedactionStyle.MOSAIC)
                RedactionBox(page, l, t, r, b, st).normalized().takeIf { it.isMeaningful }
            }
        }
    }
}

enum class ScanEnhanceMode {
    BW_DOCUMENT,
    COLOR_ENHANCED,
    GRAYSCALE_CLEAN
}

enum class A4LayoutMode {
    ID_CARD_1TO1,
    INVOICE_2UP,
    INVOICE_4UP,
    PHOTO_GRID_2X2
}

enum class A4MarginPreset(val outerPt: Float, val gapPt: Float) {
    COMPACT(12f, 12f),
    STANDARD(24f, 20f),
    WIDE(38f, 28f)
}

enum class PdfSignPageScope {
    CURRENT_PAGE,
    LAST_PAGE,
    ALL_PAGES
}

enum class PdfSignDateFormat {
    NONE,
    ISO_DASH,
    SLASH,
    CJK;

    fun formatDate(nowMillis: Long = System.currentTimeMillis()): String {
        if (this == NONE) return ""
        val pattern = when (this) {
            NONE -> ""
            ISO_DASH -> "yyyy-MM-dd"
            SLASH -> "yyyy/MM/dd"
            CJK -> "yyyy年MM月dd日"
        }
        return java.text.SimpleDateFormat(pattern, java.util.Locale.ROOT).format(java.util.Date(nowMillis))
    }
}

@Immutable
data class PerspectiveQuad(
    val tlX: Float = 0f,
    val tlY: Float = 0f,
    val trX: Float = 1f,
    val trY: Float = 0f,
    val brX: Float = 1f,
    val brY: Float = 1f,
    val blX: Float = 0f,
    val blY: Float = 1f
) {
    val isIdentity: Boolean
        get() = kotlin.math.abs(tlX) < 0.004f && kotlin.math.abs(tlY) < 0.004f &&
            kotlin.math.abs(trX - 1f) < 0.004f && kotlin.math.abs(trY) < 0.004f &&
            kotlin.math.abs(brX - 1f) < 0.004f && kotlin.math.abs(brY - 1f) < 0.004f &&
            kotlin.math.abs(blX) < 0.004f && kotlin.math.abs(blY - 1f) < 0.004f

    fun encode(): String {
        if (isIdentity) return ""
        return listOf(tlX, tlY, trX, trY, brX, brY, blX, blY)
            .joinToString(",") { String.format(java.util.Locale.ROOT, "%.4f", it.coerceIn(0f, 1f)) }
    }

    companion object {
        val FULL = PerspectiveQuad()

        fun decode(spec: String): PerspectiveQuad {
            if (spec.isBlank()) return FULL
            val parts = spec.split(',').mapNotNull { it.trim().toFloatOrNull()?.takeIf(Float::isFinite) }
            if (parts.size != 8) return FULL
            return PerspectiveQuad(
                tlX = parts[0].coerceIn(0f, 1f),
                tlY = parts[1].coerceIn(0f, 1f),
                trX = parts[2].coerceIn(0f, 1f),
                trY = parts[3].coerceIn(0f, 1f),
                brX = parts[4].coerceIn(0f, 1f),
                brY = parts[5].coerceIn(0f, 1f),
                blX = parts[6].coerceIn(0f, 1f),
                blY = parts[7].coerceIn(0f, 1f)
            )
        }
    }
}

enum class VideoTaskAction {
    NONE,
    MUTE,
    EXTRACT_FRAMES,
    EXTRACT_SINGLE_FRAME,
    COMPRESS,
    MERGE_SUBTITLE,
    TRIM_MEDIA,
    SPLIT_SEGMENTS,
    CONCAT_MEDIA
}

enum class BarcodeTaskAction {
    NONE,
    GENERATE,
    DECODE
}

enum class BarcodeFormatOption {
    QR_CODE,
    CODE_128,
    EAN_13,
    PDF_417
}

enum class QrEccLevel {
    L,
    M,
    Q,
    H
}

enum class VideoRotationOption(val degrees: Int) {
    NONE(0),
    ROTATE_90_CW(90),
    ROTATE_90_CCW(270),
    ROTATE_180(180)
}

enum class VideoCropAspect(val ratioWidth: Int, val ratioHeight: Int) {
    NONE(0, 0),
    RATIO_16_9(16, 9),
    RATIO_9_16(9, 16),
    RATIO_4_3(4, 3),
    SQUARE(1, 1)
}

@Immutable
data class PdfPagePlanItem(
    val originalPageIndex: Int,
    val rotationDegrees: Int = 0,
    val sourceDocIndex: Int = 0,
    val isBlank: Boolean = false
)

@Immutable
data class PdfOutlineBookmark(
    val title: String,
    val pageIndex: Int
)

@Immutable
data class PdfWatermarkOptions(
    val text: String = "",
    val opacity: Float = 0.22f,
    val angleDegrees: Float = -30f,
    val fontSizeSp: Float = 26f,
    val tiled: Boolean = true,
    val colorArgb: Long = 0xFF1F2937L
)

enum class OcrScript {
    CHINESE,
    JAPANESE,
    KOREAN
}

@Immutable
data class ImageEditOptions(
    val grayscale: Boolean = false,
    val trimTransparent: Boolean = false,
    val imageQualityPercent: Int = 100,
    val scaleMode: ImageScaleMode = ImageScaleMode.OVERALL,
    val overallScalePercent: Int = 100,
    val widthScalePercent: Int = 100,
    val heightScalePercent: Int = 100,
    val rotation: ImageRotationOption = ImageRotationOption.NONE,
    val flipHorizontal: Boolean = false,
    val flipVertical: Boolean = false,
    val cropAspect: ImageCropAspect = ImageCropAspect.NONE,
    val stripExif: Boolean = false,
    val matteBackgroundArgb: Long = 0xFFFFFFFFL,
    val multiSizeIco: Boolean = true,
    val watermarkText: String = "",
    val watermarkOpacity: Float = 0.25f,
    val watermarkColorArgb: Long = 0xFF1F2937L,
    val watermarkTiled: Boolean = true,
    val targetSizeKb: Int = 0,
    val splitLongImageToA4Pages: Boolean = false
) {
    val activeScalePercent: Int
        get() = when (scaleMode) {
            ImageScaleMode.OVERALL -> overallScalePercent
            ImageScaleMode.WIDTH -> widthScalePercent
            ImageScaleMode.HEIGHT -> heightScalePercent
        }

    val hasScaleChange: Boolean
        get() = overallScalePercent != 100 || widthScalePercent != 100 || heightScalePercent != 100

    val hasAnyTransform: Boolean
        get() = grayscale ||
            trimTransparent ||
            imageQualityPercent < 100 ||
            targetSizeKb > 0 ||
            splitLongImageToA4Pages ||
            hasScaleChange ||
            rotation != ImageRotationOption.NONE ||
            flipHorizontal ||
            flipVertical ||
            cropAspect != ImageCropAspect.NONE ||
            stripExif ||
            watermarkText.isNotBlank()
}

@Immutable
data class ImportedFileItem(
    val id: String,
    val displayName: String,
    val format: FileFormat,
    val sizeBytes: Long,
    val sizeFormatted: String,
    val uriString: String? = null,
    val cachedPath: String? = null,
    val relativePath: String? = null
)

/**
 * One unit of conversion work. Persisted to disk so a batch survives process death and
 * can be resumed by WorkManager.
 *
 * @param jobId the WorkManager request id of the batch this task belongs to.
 * @param sourcePaths staged copies in the app cache (several only for an image → PDF merge).
 * @param outputBaseName file name (without extension) the result is saved under.
 */
@Immutable
data class ConversionTask(
    val id: String,
    val sourceName: String,
    val sourceFormat: FileFormat,
    val targetFormat: FileFormat,
    val quality: QualityPreset,
    val fileSizeText: String,
    val outputSizeText: String? = null,
    val sourceSizeBytes: Long = 0L,
    val outputSizeBytes: Long = 0L,
    val beforePreviewPath: String? = null,
    val progress: Float,
    val status: TaskStatus,
    val outputDisplayPath: String,
    val outputUriString: String? = null,
    val timestampText: String,
    val errorMessage: String? = null,
    val jobId: String = "",
    val sourcePaths: List<String> = emptyList(),
    val archiveEntryNames: List<String> = emptyList(),
    val outputBaseName: String = "",
    val isMergedPdf: Boolean = false,
    val isArchivePack: Boolean = false,
    val isExtractArchive: Boolean = false,
    val isStitchImage: Boolean = false,
    val isImageWatermark: Boolean = false,
    val isImageGridSplit: Boolean = false,
    val imageGridMode: ImageGridMode = ImageGridMode.GRID_3X3,
    val isLivePhotoExtract: Boolean = false,
    val stitchOrientation: StitchOrientation = StitchOrientation.VERTICAL,
    val imageEditOptions: ImageEditOptions = ImageEditOptions(),
    val pdfAction: PdfTaskAction = PdfTaskAction.NONE,
    val pdfSplitSpec: String = "",
    val pdfSplitChunkSize: Int = 1,
    val pdfPagePlanSpec: String = "",
    val pdfWatermarkText: String = "",
    val pdfWatermarkOpacity: Float = 0.22f,
    val pdfWatermarkAngle: Float = -30f,
    val pdfWatermarkFontSize: Float = 26f,
    val pdfWatermarkTiled: Boolean = true,
    val pdfWatermarkColorArgb: Long = 0xFF1F2937L,
    val animatedFps: Int = 0,
    val animatedMaxWidth: Int = 0,
    val mediaSpeed: Float = 1.0f,
    val mediaVolumePercent: Int = 100,
    val audioFadeInSec: Float = 0f,
    val audioFadeOutSec: Float = 0f,
    val audioNormalizeLoudness: Boolean = false,
    val audioDenoise: Boolean = false,
    val videoRotation: VideoRotationOption = VideoRotationOption.NONE,
    val videoCropAspect: VideoCropAspect = VideoCropAspect.NONE,
    val pdfPageNumberFormat: PdfPageNumberFormat = PdfPageNumberFormat.PAGE_OF_TOTAL,
    val pdfPageNumberPosition: PdfPageNumberPosition = PdfPageNumberPosition.BOTTOM_CENTER,
    val pdfPageNumberFontSize: Float = 11f,
    val pdfPageNumberMarginPt: Float = 24f,
    val pdfPageNumberSkipFirst: Boolean = false,
    val videoAction: VideoTaskAction = VideoTaskAction.NONE,
    val videoTargetHeight: Int = 720,
    val videoTargetSizeMb: Float = 0f,
    val videoSubtitleBurnIn: Boolean = false,
    val mediaTrimStartMs: Long = 0L,
    val mediaTrimEndMs: Long = 0L,
    val mediaTrimAccurate: Boolean = false,
    val archivePassword: String = "",
    val pdfProtectPassword: String = "",
    val isOcrTask: Boolean = false,
    val enableScannedPdfOcr: Boolean = false,
    val ocrScript: OcrScript = OcrScript.CHINESE,
    val scanEnhanceMode: ScanEnhanceMode = ScanEnhanceMode.BW_DOCUMENT,
    val scanContrastBoost: Float = 1.0f,
    val scanPerspectiveQuadSpec: String = "",
    val a4LayoutMode: A4LayoutMode = A4LayoutMode.INVOICE_2UP,
    val a4MarginPreset: A4MarginPreset = A4MarginPreset.STANDARD,
    val a4ShowCutLines: Boolean = true,
    val a4WatermarkText: String = "",
    val pdfSignImagePath: String = "",
    val pdfSignPageIndex: Int = 0,
    val pdfSignPageScope: PdfSignPageScope = PdfSignPageScope.CURRENT_PAGE,
    val pdfSignCenterXRatio: Float = 0.72f,
    val pdfSignCenterYRatio: Float = 0.82f,
    val pdfSignWidthRatio: Float = 0.28f,
    val pdfSignDateFormat: PdfSignDateFormat = PdfSignDateFormat.NONE,
    val isMetadataScrub: Boolean = false,
    val redactionSpec: String = "",
    val redactionStrokesSpec: String = "",
    val archiveSelectedEntries: List<String> = emptyList(),
    val pipelineSpecJson: String = "",
    val statusDetail: String? = null,
    val requiresPassword: Boolean = false,
    val isFolderBatchConvert: Boolean = false,
    val pdfOutlineSpec: String = "",
    val mediaSplitSegmentsSpec: String = "",
    val videoFrameTimestampMs: Long = 0L,
    val videoFrameIntervalSec: Float = 0f,
    val videoFrameOutputPng: Boolean = false,
    val barcodeAction: BarcodeTaskAction = BarcodeTaskAction.NONE,
    val barcodeFormat: BarcodeFormatOption = BarcodeFormatOption.QR_CODE,
    val barcodePayload: String = "",
    val barcodeQrEcc: QrEccLevel = QrEccLevel.M,
    val barcodeSizePx: Int = 1024,
    val barcodeFgArgb: Long = 0xFF000000L,
    val barcodeBgArgb: Long = 0xFFFFFFFFL
)
