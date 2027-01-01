package com.omniformat.app.domain.model

import androidx.compose.runtime.Immutable

/**
 * A reusable one-tap conversion recipe (built-in or user-created) that opens a target
 * [ToolWorkspaceId] pre-populated with exact format, quality, image edit, OCR, video, or
 * PDF watermark settings.
 */
@Immutable
data class ConversionRecipe(
    val id: String,
    val name: String,
    val builtInKey: String? = null,
    val toolId: ToolWorkspaceId,
    val targetFormat: FileFormat,
    val quality: QualityPreset = QualityPreset.RECOMMENDED,
    val imageEditOptions: ImageEditOptions = ImageEditOptions(),
    val ocrScript: OcrScript = OcrScript.CHINESE,
    val videoTargetHeight: Int = 720,
    val videoTargetSizeMb: Float = 0f,
    val pdfWatermarkText: String = "",
    val pdfWatermarkOpacity: Float = 0.22f,
    val pdfWatermarkAngle: Float = -30f,
    val pdfWatermarkFontSize: Float = 26f,
    val pdfWatermarkTiled: Boolean = true,
    val pdfWatermarkColorArgb: Long = 0xFF1F2937L,
    val animatedFps: Int = 12,
    val animatedMaxWidth: Int = 480,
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
    val imageGridMode: ImageGridMode = ImageGridMode.GRID_3X3,
    val pdfSplitByChunks: Boolean = false,
    val pdfSplitChunkSize: Int = 2,
    val pdfSplitRange: String = "",
    val stitchOrientation: StitchOrientation = StitchOrientation.VERTICAL,
    val videoSubtitleBurnIn: Boolean = false,
    val mediaTrimAccurate: Boolean = false,
    val enableScannedPdfOcr: Boolean = false,
    val pdfUnlockMode: Boolean = false,
    val scanEnhanceMode: ScanEnhanceMode = ScanEnhanceMode.BW_DOCUMENT,
    val scanContrastBoost: Float = 1.0f,
    val a4LayoutMode: A4LayoutMode = A4LayoutMode.INVOICE_2UP,
    val a4MarginPreset: A4MarginPreset = A4MarginPreset.STANDARD,
    val a4ShowCutLines: Boolean = true,
    val a4WatermarkText: String = "",
    val pdfSignPageScope: PdfSignPageScope = PdfSignPageScope.CURRENT_PAGE,
    val pdfSignWidthRatio: Float = 0.28f,
    val pdfSignDateFormat: PdfSignDateFormat = PdfSignDateFormat.NONE
) {
    val isBuiltIn: Boolean get() = builtInKey != null

    companion object {
        const val KEY_WECHAT_IMAGE = "wechat_image"
        const val KEY_SCAN_OCR_PDF = "scan_ocr_pdf"
        const val KEY_VIDEO_720P = "video_720p"
        const val KEY_PDF_WATERMARK = "pdf_watermark"

        val BUILT_IN_PRESETS: List<ConversionRecipe> = listOf(
            ConversionRecipe(
                id = "builtin_$KEY_WECHAT_IMAGE",
                name = "",
                builtInKey = KEY_WECHAT_IMAGE,
                toolId = ToolWorkspaceId.CATEGORY_IMAGE,
                targetFormat = FileFormat.JPG,
                quality = QualityPreset.RECOMMENDED,
                imageEditOptions = ImageEditOptions(
                    imageQualityPercent = 85,
                    overallScalePercent = 85,
                    stripExif = true
                )
            ),
            ConversionRecipe(
                id = "builtin_$KEY_SCAN_OCR_PDF",
                name = "",
                builtInKey = KEY_SCAN_OCR_PDF,
                toolId = ToolWorkspaceId.WORKFLOW_OCR,
                targetFormat = FileFormat.PDF,
                quality = QualityPreset.RECOMMENDED,
                ocrScript = OcrScript.CHINESE
            ),
            ConversionRecipe(
                id = "builtin_$KEY_VIDEO_720P",
                name = "",
                builtInKey = KEY_VIDEO_720P,
                toolId = ToolWorkspaceId.WORKFLOW_VIDEO_COMPRESS,
                targetFormat = FileFormat.MP4,
                quality = QualityPreset.FAST_COMPRESS,
                videoTargetHeight = 720,
                videoTargetSizeMb = 0f
            ),
            ConversionRecipe(
                id = "builtin_$KEY_PDF_WATERMARK",
                name = "",
                builtInKey = KEY_PDF_WATERMARK,
                toolId = ToolWorkspaceId.WORKFLOW_PDF_WATERMARK,
                targetFormat = FileFormat.PDF,
                quality = QualityPreset.RECOMMENDED,
                pdfWatermarkOpacity = 0.22f,
                pdfWatermarkAngle = -30f,
                pdfWatermarkFontSize = 26f,
                pdfWatermarkTiled = true
            )
        )
    }
}
