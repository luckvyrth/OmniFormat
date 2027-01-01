package com.omniformat.app.domain.model

import com.omniformat.app.domain.routing.FormatRouter
import com.omniformat.app.ui.theme.OmniStrings

/**
 * Identifiers for the 9 dedicated Level-2 tool workspaces launched from the Tools tab.
 */
enum class ToolWorkspaceId {
    CATEGORY_AUDIO,
    CATEGORY_VIDEO,
    CATEGORY_IMAGE,
    CATEGORY_DOCUMENT,
    CATEGORY_SUBTITLE,
    CATEGORY_DATA,
    CATEGORY_ARCHIVE,
    CATEGORY_FONT,
    WORKFLOW_EXTRACT_AUDIO,
    WORKFLOW_VIDEO_GIF,
    WORKFLOW_VIDEO_MUTE,
    WORKFLOW_VIDEO_COMPRESS,
    WORKFLOW_VIDEO_FRAMES,
    WORKFLOW_VIDEO_SUBTITLE,
    WORKFLOW_MEDIA_TRIM,
    WORKFLOW_MEDIA_CONCAT,
    WORKFLOW_MERGE_PDF,
    WORKFLOW_STITCH_IMAGE,
    WORKFLOW_IMAGE_WATERMARK,
    WORKFLOW_IMAGE_GRID,
    WORKFLOW_STRIP_EXIF,
    WORKFLOW_LIVE_PHOTO,
    WORKFLOW_PDF_MERGE,
    WORKFLOW_PDF_SPLIT,
    WORKFLOW_PDF_ORGANIZE,
    WORKFLOW_PDF_PROTECT,
    WORKFLOW_PDF_WATERMARK,
    WORKFLOW_PDF_PAGE_NUMBER,
    WORKFLOW_PDF_LONG_IMAGE,
    WORKFLOW_PDF_IMAGES,
    WORKFLOW_PDF_TEXT,
    WORKFLOW_OCR,
    WORKFLOW_DOC_SCAN_ENHANCE,
    WORKFLOW_A4_LAYOUT,
    WORKFLOW_PDF_SIGN,
    WORKFLOW_PRIVACY_REDACT,
    WORKFLOW_EXTRACT_ARCHIVE
}

data class ToolWorkspaceSpec(
    val id: ToolWorkspaceId,
    val titleProvider: (OmniStrings) -> String,
    val descriptionProvider: (OmniStrings) -> String,
    val mimeTypes: Array<String>,
    val supportedInputs: List<String>,
    val previewTargets: List<FileFormat>,
    val fixedTargets: List<FileFormat>?,
    val defaultTarget: FileFormat?,
    val supportsImageReordering: Boolean = false,
    val showImageThumbnails: Boolean = false,
    val supportsImageEditOptions: Boolean = false,
    val isStitchImageWorkspace: Boolean = false,
    val isImageWatermarkWorkspace: Boolean = false,
    val isImageGridWorkspace: Boolean = false,
    val isPdfSplitWorkspace: Boolean = false,
    val isPdfOrganizeWorkspace: Boolean = false,
    val isPdfProtectWorkspace: Boolean = false,
    val isPdfWatermarkWorkspace: Boolean = false,
    val isPdfPageNumberWorkspace: Boolean = false,
    val isMediaTrimWorkspace: Boolean = false,
    val isMediaConcatWorkspace: Boolean = false,
    val isArchivePackWorkspace: Boolean = false,
    val isArchiveExtractWorkspace: Boolean = false,
    val isVideoSubtitleWorkspace: Boolean = false,
    val isOcrWorkspace: Boolean = false,
    val isScanEnhanceWorkspace: Boolean = false,
    val isA4LayoutWorkspace: Boolean = false,
    val isPdfSignWorkspace: Boolean = false,
    val isPrivacyRedactWorkspace: Boolean = false,
    val isMetadataScrubWorkspace: Boolean = false,
    val acceptedCategories: Set<MediaCategory>? = null,
    val acceptedFormats: Set<FileFormat>? = null,
    val excludedFormats: Set<FileFormat> = emptySet(),
    val minFileCount: Int = 1
) {
    fun accepts(format: FileFormat): Boolean {
        if (format in excludedFormats) return false
        if (acceptedFormats != null) return format in acceptedFormats
        if (acceptedCategories != null) return format.category in acceptedCategories
        return true
    }

    fun resolveTargets(
        stagedFiles: List<ImportedFileItem>,
        allowSameImageFormat: Boolean = false
    ): List<FileFormat> {
        if (isMediaTrimWorkspace || isMediaConcatWorkspace) {
            val videoTargets = listOf(FileFormat.MP4, FileFormat.MKV, FileFormat.MOV)
            val audioTargets = listOf(FileFormat.MP3, FileFormat.M4A, FileFormat.WAV, FileFormat.FLAC, FileFormat.AAC, FileFormat.OGG, FileFormat.OPUS)
            if (stagedFiles.isEmpty()) return videoTargets + audioTargets.take(4)
            val hasVideo = stagedFiles.any { it.format.category == MediaCategory.VIDEO }
            val hasAudio = stagedFiles.any { it.format.category == MediaCategory.AUDIO }
            if (isMediaConcatWorkspace && hasVideo && hasAudio) return emptyList()
            return if (hasVideo) {
                val firstFmt = stagedFiles.first().format
                (listOfNotNull(firstFmt.takeIf { it in videoTargets }) + videoTargets).distinct()
            } else {
                val firstFmt = stagedFiles.first().format
                (listOfNotNull(firstFmt.takeIf { it in audioTargets }) + audioTargets).distinct()
            }
        }
        if (isVideoSubtitleWorkspace) {
            val hasVideo = stagedFiles.any { it.format.category == MediaCategory.VIDEO }
            val hasSub = stagedFiles.any { it.format.category == MediaCategory.SUBTITLE }
            return when {
                hasVideo && hasSub -> listOf(FileFormat.MP4, FileFormat.MKV, FileFormat.MOV)
                hasVideo -> listOf(FileFormat.SRT, FileFormat.VTT, FileFormat.ASS)
                else -> previewTargets
            }
        }
        if (isPrivacyRedactWorkspace) {
            val first = stagedFiles.firstOrNull()
            return when {
                first == null -> listOf(FileFormat.PNG, FileFormat.JPG, FileFormat.PDF)
                first.format == FileFormat.PDF -> listOf(FileFormat.PDF, FileFormat.PNG, FileFormat.JPG)
                else -> listOf(FileFormat.PNG, FileFormat.JPG, FileFormat.PDF)
            }
        }
        if (isMetadataScrubWorkspace) {
            if (stagedFiles.isEmpty()) return listOf(FileFormat.JPG, FileFormat.PNG, FileFormat.PDF, FileFormat.MP4, FileFormat.MP3)
            val allImages = stagedFiles.all { it.format.category == MediaCategory.IMAGE }
            if (allImages) {
                val firstImg = stagedFiles.first().format
                val imgTargets = listOf(FileFormat.JPG, FileFormat.PNG, FileFormat.WEBP, FileFormat.HEIC)
                return (listOfNotNull(firstImg.takeIf { it in imgTargets || it == FileFormat.TIFF || it == FileFormat.GIF }) + imgTargets).distinct()
            }
            return listOf(stagedFiles.first().format)
        }
        if (fixedTargets != null) return fixedTargets
        if (isArchivePackWorkspace) {
            return when {
                stagedFiles.isEmpty() -> previewTargets
                stagedFiles.size == 1 && stagedFiles.first().format.category == MediaCategory.ARCHIVE ->
                    FormatRouter.targetsFor(stagedFiles.first().format)
                stagedFiles.size == 1 -> listOf(
                    FileFormat.ZIP, FileFormat.SEVEN_Z, FileFormat.TGZ, FileFormat.TBZ2, FileFormat.TXZ,
                    FileFormat.TAR, FileFormat.GZ, FileFormat.BZ2, FileFormat.XZ
                )
                else -> listOf(
                    FileFormat.ZIP, FileFormat.SEVEN_Z, FileFormat.TGZ, FileFormat.TBZ2, FileFormat.TXZ, FileFormat.TAR
                )
            }
        }
        if (stagedFiles.isEmpty()) return previewTargets
        return FormatRouter.commonTargetsFor(
            sources = stagedFiles.map { it.format },
            allowSameImageFormat = allowSameImageFormat && id == ToolWorkspaceId.CATEGORY_IMAGE
        )
    }
}

fun ToolWorkspaceId.spec(): ToolWorkspaceSpec = when (this) {
    ToolWorkspaceId.CATEGORY_AUDIO -> ToolWorkspaceSpec(
        id = this,
        titleProvider = { it.toolsAudioTitle },
        descriptionProvider = { it.toolWsAudioDesc },
        mimeTypes = arrayOf("audio/*", "*/*"),
        supportedInputs = listOf("MP3", "M4A", "WAV", "FLAC", "AAC", "OGG", "OPUS", "AIFF", "AMR", "AC3", "WMA", "APE", "WV", "TTA"),
        previewTargets = listOf(
            FileFormat.MP3, FileFormat.M4A, FileFormat.WAV, FileFormat.FLAC,
            FileFormat.AAC, FileFormat.OGG, FileFormat.OPUS, FileFormat.AIFF,
            FileFormat.AMR, FileFormat.AC3, FileFormat.WMA
        ),
        fixedTargets = null,
        defaultTarget = FileFormat.MP3,
        acceptedCategories = setOf(MediaCategory.AUDIO)
    )
    ToolWorkspaceId.CATEGORY_VIDEO -> ToolWorkspaceSpec(
        id = this,
        titleProvider = { it.toolsVideoTitle },
        descriptionProvider = { it.toolWsVideoDesc },
        mimeTypes = arrayOf("video/*", "*/*"),
        supportedInputs = listOf("MP4", "MKV", "MOV", "AVI", "WebM", "TS", "FLV", "WMV", "3GP", "OGV", "VOB"),
        previewTargets = listOf(
            FileFormat.MP4, FileFormat.MKV, FileFormat.MOV, FileFormat.AVI,
            FileFormat.TS, FileFormat.FLV, FileFormat.WMV, FileFormat.THREE_GP,
            FileFormat.WEBM, FileFormat.GIF, FileFormat.APNG, FileFormat.WEBP, FileFormat.MP3, FileFormat.SRT
        ),
        fixedTargets = null,
        defaultTarget = FileFormat.MP4,
        acceptedCategories = setOf(MediaCategory.VIDEO)
    )
    ToolWorkspaceId.CATEGORY_IMAGE -> ToolWorkspaceSpec(
        id = this,
        titleProvider = { it.toolsImageTitle },
        descriptionProvider = { it.toolWsImageDesc },
        mimeTypes = arrayOf("image/*"),
        supportedInputs = listOf("JPG", "PNG", "WebP", "HEIC", "AVIF", "BMP", "GIF", "APNG", "SVG", "ICO", "TIFF", "PSD", "TGA", "PPM", "LIVP"),
        previewTargets = listOf(FileFormat.JPG, FileFormat.PNG, FileFormat.WEBP, FileFormat.HEIC, FileFormat.BMP, FileFormat.ICO, FileFormat.TIFF, FileFormat.PDF),
        fixedTargets = null,
        defaultTarget = FileFormat.PNG,
        supportsImageEditOptions = true,
        acceptedCategories = setOf(MediaCategory.IMAGE)
    )
    ToolWorkspaceId.CATEGORY_DOCUMENT -> ToolWorkspaceSpec(
        id = this,
        titleProvider = { it.toolsDocTitle },
        descriptionProvider = { it.toolWsDocDesc },
        mimeTypes = arrayOf("*/*"),
        supportedInputs = listOf("Markdown", "TXT", "HTML", "PDF", "DOC", "DOCX", "XLS", "XLSX", "PPT", "PPTX", "OFD", "EPUB", "FB2", "CBZ", "RTF", "ODT", "ODS", "ODP", "EML", "MHTML"),
        previewTargets = listOf(FileFormat.PDF, FileFormat.HTML, FileFormat.MARKDOWN, FileFormat.TXT, FileFormat.DOCX, FileFormat.XLSX, FileFormat.EPUB, FileFormat.CBZ),
        fixedTargets = null,
        defaultTarget = FileFormat.PDF,
        acceptedCategories = setOf(MediaCategory.DOCUMENT)
    )
    ToolWorkspaceId.CATEGORY_SUBTITLE -> ToolWorkspaceSpec(
        id = this,
        titleProvider = { it.toolsSubtitleTitle },
        descriptionProvider = { it.toolWsSubtitleDesc },
        mimeTypes = arrayOf("*/*"),
        supportedInputs = listOf("SRT", "VTT", "ASS", "SSA", "LRC", "SBV", "TTML"),
        previewTargets = listOf(FileFormat.SRT, FileFormat.VTT, FileFormat.ASS, FileFormat.SSA, FileFormat.LRC, FileFormat.SBV, FileFormat.TTML, FileFormat.TXT),
        fixedTargets = null,
        defaultTarget = FileFormat.SRT,
        acceptedCategories = setOf(MediaCategory.SUBTITLE)
    )
    ToolWorkspaceId.CATEGORY_DATA -> ToolWorkspaceSpec(
        id = this,
        titleProvider = { it.toolsDataTitle },
        descriptionProvider = { it.toolWsDataDesc },
        mimeTypes = arrayOf("*/*"),
        supportedInputs = listOf("JSON", "JSONL", "YAML", "TOML", "XML", "CSV", "TSV", "INI", "Properties", "VCF", "ICS"),
        previewTargets = listOf(FileFormat.JSON, FileFormat.YAML, FileFormat.TOML, FileFormat.XML, FileFormat.CSV, FileFormat.TSV, FileFormat.HTML, FileFormat.PDF, FileFormat.TXT),
        fixedTargets = null,
        defaultTarget = FileFormat.JSON,
        acceptedCategories = setOf(MediaCategory.DATA)
    )
    ToolWorkspaceId.CATEGORY_ARCHIVE -> ToolWorkspaceSpec(
        id = this,
        titleProvider = { it.toolsArchiveTitle },
        descriptionProvider = { it.toolWsArchiveDesc },
        mimeTypes = arrayOf("*/*"),
        supportedInputs = listOf("ZIP", "7Z", "RAR", "TAR", "GZ", "TAR.GZ", "BZ2", "TAR.BZ2", "XZ", "TAR.XZ", "* 任意文件打包"),
        previewTargets = listOf(FileFormat.ZIP, FileFormat.SEVEN_Z, FileFormat.TGZ, FileFormat.TBZ2, FileFormat.TXZ, FileFormat.TAR, FileFormat.GZ),
        fixedTargets = null,
        defaultTarget = FileFormat.ZIP,
        isArchivePackWorkspace = true,
        acceptedCategories = null
    )
    ToolWorkspaceId.CATEGORY_FONT -> ToolWorkspaceSpec(
        id = this,
        titleProvider = { it.workflowExtras.toolsFontTitle },
        descriptionProvider = { it.workflowExtras.toolWsFontDesc },
        mimeTypes = arrayOf("*/*"),
        supportedInputs = listOf("TTF", "OTF", "WOFF", "WOFF2", "TTC"),
        previewTargets = listOf(FileFormat.WOFF2, FileFormat.WOFF, FileFormat.TTF, FileFormat.OTF),
        fixedTargets = null,
        defaultTarget = FileFormat.WOFF2,
        acceptedCategories = setOf(MediaCategory.FONT)
    )
    ToolWorkspaceId.WORKFLOW_EXTRACT_AUDIO -> ToolWorkspaceSpec(
        id = this,
        titleProvider = { it.toolsWfExtractTitle },
        descriptionProvider = { it.toolsWfExtractSub },
        mimeTypes = arrayOf("video/*"),
        supportedInputs = listOf("MP4", "MKV", "MOV", "AVI", "WebM", "TS", "FLV", "WMV", "3GP"),
        previewTargets = listOf(FileFormat.MP3, FileFormat.M4A, FileFormat.WAV, FileFormat.FLAC, FileFormat.AAC, FileFormat.OPUS),
        fixedTargets = listOf(FileFormat.MP3, FileFormat.M4A, FileFormat.WAV, FileFormat.FLAC, FileFormat.AAC, FileFormat.OPUS),
        defaultTarget = FileFormat.MP3,
        acceptedCategories = setOf(MediaCategory.VIDEO)
    )
    ToolWorkspaceId.WORKFLOW_VIDEO_GIF -> ToolWorkspaceSpec(
        id = this,
        titleProvider = { it.toolsWfGifTitle },
        descriptionProvider = { it.toolsWfGifSub },
        mimeTypes = arrayOf("video/*"),
        supportedInputs = listOf("MP4", "MKV", "MOV", "AVI", "WebM", "TS", "FLV", "WMV", "3GP", "OGV", "VOB"),
        previewTargets = listOf(FileFormat.GIF, FileFormat.APNG, FileFormat.WEBP),
        fixedTargets = listOf(FileFormat.GIF, FileFormat.APNG, FileFormat.WEBP),
        defaultTarget = FileFormat.GIF,
        acceptedCategories = setOf(MediaCategory.VIDEO)
    )
    ToolWorkspaceId.WORKFLOW_MERGE_PDF -> ToolWorkspaceSpec(
        id = this,
        titleProvider = { it.toolsWfMergePdfTitle },
        descriptionProvider = { it.toolsWfMergePdfSub },
        mimeTypes = arrayOf("image/*"),
        supportedInputs = listOf("JPG", "PNG", "WebP", "HEIC", "AVIF", "BMP", "SVG", "ICO", "TIFF", "PSD"),
        previewTargets = listOf(FileFormat.PDF),
        fixedTargets = listOf(FileFormat.PDF),
        defaultTarget = FileFormat.PDF,
        supportsImageReordering = true,
        showImageThumbnails = true,
        acceptedCategories = setOf(MediaCategory.IMAGE),
        excludedFormats = setOf(FileFormat.LIVP)
    )
    ToolWorkspaceId.WORKFLOW_STITCH_IMAGE -> ToolWorkspaceSpec(
        id = this,
        titleProvider = { it.toolsWfStitchTitle },
        descriptionProvider = { it.toolsWfStitchSub },
        mimeTypes = arrayOf("image/*"),
        supportedInputs = listOf("JPG", "PNG", "WebP", "HEIC", "AVIF", "BMP", "SVG", "ICO", "TIFF", "PSD"),
        previewTargets = listOf(FileFormat.PNG, FileFormat.JPG, FileFormat.WEBP),
        fixedTargets = listOf(FileFormat.PNG, FileFormat.JPG, FileFormat.WEBP),
        defaultTarget = FileFormat.PNG,
        supportsImageReordering = true,
        showImageThumbnails = true,
        isStitchImageWorkspace = true,
        acceptedCategories = setOf(MediaCategory.IMAGE),
        excludedFormats = setOf(FileFormat.LIVP)
    )
    ToolWorkspaceId.WORKFLOW_IMAGE_WATERMARK -> ToolWorkspaceSpec(
        id = this,
        titleProvider = { it.mediaExtras.toolWsImageWatermarkTitle },
        descriptionProvider = { it.mediaExtras.toolWsImageWatermarkDesc },
        mimeTypes = arrayOf("image/*"),
        supportedInputs = listOf("JPG", "PNG", "WebP", "HEIC", "AVIF", "BMP", "SVG", "ICO", "TIFF", "PSD"),
        previewTargets = listOf(FileFormat.JPG, FileFormat.PNG, FileFormat.WEBP),
        fixedTargets = listOf(FileFormat.JPG, FileFormat.PNG, FileFormat.WEBP),
        defaultTarget = FileFormat.JPG,
        showImageThumbnails = true,
        isImageWatermarkWorkspace = true,
        acceptedCategories = setOf(MediaCategory.IMAGE),
        excludedFormats = setOf(FileFormat.LIVP)
    )
    ToolWorkspaceId.WORKFLOW_IMAGE_GRID -> ToolWorkspaceSpec(
        id = this,
        titleProvider = { it.mediaExtras.toolWsImageGridTitle },
        descriptionProvider = { it.mediaExtras.toolWsImageGridDesc },
        mimeTypes = arrayOf("image/*"),
        supportedInputs = listOf("JPG", "PNG", "WebP", "HEIC", "AVIF", "BMP", "TIFF", "SVG"),
        previewTargets = listOf(FileFormat.JPG, FileFormat.PNG, FileFormat.WEBP),
        fixedTargets = listOf(FileFormat.JPG, FileFormat.PNG, FileFormat.WEBP),
        defaultTarget = FileFormat.JPG,
        showImageThumbnails = true,
        isImageGridWorkspace = true,
        acceptedCategories = setOf(MediaCategory.IMAGE),
        excludedFormats = setOf(FileFormat.LIVP)
    )
    ToolWorkspaceId.WORKFLOW_PDF_MERGE -> ToolWorkspaceSpec(
        id = this,
        titleProvider = { it.toolsWfPdfMergeTitle },
        descriptionProvider = { it.toolsWfPdfMergeSub },
        mimeTypes = arrayOf("application/pdf"),
        supportedInputs = listOf("PDF"),
        previewTargets = listOf(FileFormat.PDF),
        fixedTargets = listOf(FileFormat.PDF),
        defaultTarget = FileFormat.PDF,
        supportsImageReordering = true,
        acceptedFormats = setOf(FileFormat.PDF),
        minFileCount = 2
    )
    ToolWorkspaceId.WORKFLOW_PDF_SPLIT -> ToolWorkspaceSpec(
        id = this,
        titleProvider = { it.toolsWfPdfSplitTitle },
        descriptionProvider = { it.toolsWfPdfSplitSub },
        mimeTypes = arrayOf("application/pdf"),
        supportedInputs = listOf("PDF"),
        previewTargets = listOf(FileFormat.PDF, FileFormat.ZIP),
        fixedTargets = listOf(FileFormat.PDF, FileFormat.ZIP),
        defaultTarget = FileFormat.PDF,
        isPdfSplitWorkspace = true,
        acceptedFormats = setOf(FileFormat.PDF)
    )
    ToolWorkspaceId.WORKFLOW_PDF_ORGANIZE -> ToolWorkspaceSpec(
        id = this,
        titleProvider = { it.track1.toolWsPdfOrganizeTitle },
        descriptionProvider = { it.track1.toolWsPdfOrganizeDesc },
        mimeTypes = arrayOf("application/pdf"),
        supportedInputs = listOf("PDF"),
        previewTargets = listOf(FileFormat.PDF),
        fixedTargets = listOf(FileFormat.PDF),
        defaultTarget = FileFormat.PDF,
        isPdfOrganizeWorkspace = true,
        acceptedFormats = setOf(FileFormat.PDF)
    )
    ToolWorkspaceId.WORKFLOW_PDF_PROTECT -> ToolWorkspaceSpec(
        id = this,
        titleProvider = { it.track1.toolWsPdfProtectTitle },
        descriptionProvider = { it.track1.toolWsPdfProtectDesc },
        mimeTypes = arrayOf("application/pdf"),
        supportedInputs = listOf("PDF"),
        previewTargets = listOf(FileFormat.PDF),
        fixedTargets = listOf(FileFormat.PDF),
        defaultTarget = FileFormat.PDF,
        isPdfProtectWorkspace = true,
        acceptedFormats = setOf(FileFormat.PDF)
    )
    ToolWorkspaceId.WORKFLOW_PDF_WATERMARK -> ToolWorkspaceSpec(
        id = this,
        titleProvider = { it.track1.toolWsPdfWatermarkTitle },
        descriptionProvider = { it.track1.toolWsPdfWatermarkDesc },
        mimeTypes = arrayOf("application/pdf"),
        supportedInputs = listOf("PDF"),
        previewTargets = listOf(FileFormat.PDF),
        fixedTargets = listOf(FileFormat.PDF),
        defaultTarget = FileFormat.PDF,
        isPdfWatermarkWorkspace = true,
        acceptedFormats = setOf(FileFormat.PDF)
    )
    ToolWorkspaceId.WORKFLOW_PDF_PAGE_NUMBER -> ToolWorkspaceSpec(
        id = this,
        titleProvider = { it.mediaExtras.toolWsPdfPageNumTitle },
        descriptionProvider = { it.mediaExtras.toolWsPdfPageNumDesc },
        mimeTypes = arrayOf("application/pdf"),
        supportedInputs = listOf("PDF"),
        previewTargets = listOf(FileFormat.PDF),
        fixedTargets = listOf(FileFormat.PDF),
        defaultTarget = FileFormat.PDF,
        isPdfPageNumberWorkspace = true,
        acceptedFormats = setOf(FileFormat.PDF)
    )
    ToolWorkspaceId.WORKFLOW_MEDIA_TRIM -> ToolWorkspaceSpec(
        id = this,
        titleProvider = { it.track1.toolWsMediaTrimTitle },
        descriptionProvider = { it.track1.toolWsMediaTrimDesc },
        mimeTypes = arrayOf("video/*", "audio/*", "*/*"),
        supportedInputs = listOf("MP4", "MKV", "MOV", "AVI", "WebM", "MP3", "M4A", "WAV", "FLAC", "AAC", "OGG", "OPUS"),
        previewTargets = listOf(FileFormat.MP4, FileFormat.MKV, FileFormat.MOV, FileFormat.MP3, FileFormat.M4A, FileFormat.WAV, FileFormat.FLAC),
        fixedTargets = null,
        defaultTarget = null,
        isMediaTrimWorkspace = true,
        acceptedCategories = setOf(MediaCategory.VIDEO, MediaCategory.AUDIO)
    )
    ToolWorkspaceId.WORKFLOW_MEDIA_CONCAT -> ToolWorkspaceSpec(
        id = this,
        titleProvider = { it.track1.toolWsMediaConcatTitle },
        descriptionProvider = { it.track1.toolWsMediaConcatDesc },
        mimeTypes = arrayOf("video/*", "audio/*", "*/*"),
        supportedInputs = listOf("MP4", "MKV", "MOV", "AVI", "WebM", "MP3", "M4A", "WAV", "FLAC", "AAC", "OGG", "OPUS"),
        previewTargets = listOf(FileFormat.MP4, FileFormat.MKV, FileFormat.MOV, FileFormat.MP3, FileFormat.M4A, FileFormat.WAV, FileFormat.FLAC),
        fixedTargets = null,
        defaultTarget = null,
        supportsImageReordering = true,
        isMediaConcatWorkspace = true,
        acceptedCategories = setOf(MediaCategory.VIDEO, MediaCategory.AUDIO),
        minFileCount = 2
    )
    ToolWorkspaceId.WORKFLOW_PDF_LONG_IMAGE -> ToolWorkspaceSpec(
        id = this,
        titleProvider = { it.toolsWfPdfLongImgTitle },
        descriptionProvider = { it.toolsWfPdfLongImgSub },
        mimeTypes = arrayOf("application/pdf"),
        supportedInputs = listOf("PDF"),
        previewTargets = listOf(FileFormat.PNG, FileFormat.JPG, FileFormat.WEBP),
        fixedTargets = listOf(FileFormat.PNG, FileFormat.JPG, FileFormat.WEBP),
        defaultTarget = FileFormat.PNG,
        acceptedFormats = setOf(FileFormat.PDF)
    )
    ToolWorkspaceId.WORKFLOW_PDF_IMAGES -> ToolWorkspaceSpec(
        id = this,
        titleProvider = { it.toolsWfPdfImgTitle },
        descriptionProvider = { it.toolsWfPdfImgSub },
        mimeTypes = arrayOf("application/pdf"),
        supportedInputs = listOf("PDF"),
        previewTargets = listOf(FileFormat.PNG, FileFormat.JPG, FileFormat.WEBP, FileFormat.BMP, FileFormat.ICO, FileFormat.TIFF),
        fixedTargets = listOf(FileFormat.PNG, FileFormat.JPG, FileFormat.WEBP, FileFormat.BMP, FileFormat.ICO, FileFormat.TIFF),
        defaultTarget = FileFormat.PNG,
        acceptedFormats = setOf(FileFormat.PDF)
    )
    ToolWorkspaceId.WORKFLOW_PDF_TEXT -> ToolWorkspaceSpec(
        id = this,
        titleProvider = { it.toolsWfPdfTxtTitle },
        descriptionProvider = { it.toolsWfPdfTxtSub },
        mimeTypes = arrayOf("application/pdf"),
        supportedInputs = listOf("PDF"),
        previewTargets = listOf(FileFormat.TXT, FileFormat.MARKDOWN, FileFormat.HTML),
        fixedTargets = listOf(FileFormat.TXT, FileFormat.MARKDOWN, FileFormat.HTML),
        defaultTarget = FileFormat.TXT,
        acceptedFormats = setOf(FileFormat.PDF)
    )
    ToolWorkspaceId.WORKFLOW_OCR -> ToolWorkspaceSpec(
        id = this,
        titleProvider = { it.ocr.toolWsOcrTitle },
        descriptionProvider = { it.ocr.toolWsOcrDesc },
        mimeTypes = arrayOf("image/*", "application/pdf", "*/*"),
        supportedInputs = listOf("PDF", "JPG", "PNG", "WebP", "HEIC", "AVIF", "BMP", "TIFF"),
        previewTargets = listOf(FileFormat.TXT, FileFormat.MARKDOWN, FileFormat.DOCX, FileFormat.PDF),
        fixedTargets = listOf(FileFormat.TXT, FileFormat.MARKDOWN, FileFormat.DOCX, FileFormat.PDF),
        defaultTarget = FileFormat.TXT,
        supportsImageReordering = true,
        showImageThumbnails = true,
        isOcrWorkspace = true,
        acceptedFormats = setOf(
            FileFormat.JPG, FileFormat.PNG, FileFormat.WEBP, FileFormat.HEIC, FileFormat.AVIF,
            FileFormat.BMP, FileFormat.GIF, FileFormat.APNG, FileFormat.TIFF, FileFormat.TGA,
            FileFormat.PPM, FileFormat.PDF
        )
    )
    ToolWorkspaceId.WORKFLOW_DOC_SCAN_ENHANCE -> ToolWorkspaceSpec(
        id = this,
        titleProvider = { it.routeB.toolWsScanTitle },
        descriptionProvider = { it.routeB.toolWsScanDesc },
        mimeTypes = arrayOf("image/*", "application/pdf", "*/*"),
        supportedInputs = listOf("JPG", "PNG", "WebP", "HEIC", "AVIF", "BMP", "TIFF", "PDF"),
        previewTargets = listOf(FileFormat.PDF, FileFormat.JPG, FileFormat.PNG, FileFormat.WEBP),
        fixedTargets = listOf(FileFormat.PDF, FileFormat.JPG, FileFormat.PNG, FileFormat.WEBP),
        defaultTarget = FileFormat.PDF,
        supportsImageReordering = true,
        showImageThumbnails = true,
        isScanEnhanceWorkspace = true,
        acceptedFormats = setOf(
            FileFormat.JPG, FileFormat.PNG, FileFormat.WEBP, FileFormat.HEIC, FileFormat.AVIF,
            FileFormat.BMP, FileFormat.TIFF, FileFormat.PDF
        )
    )
    ToolWorkspaceId.WORKFLOW_A4_LAYOUT -> ToolWorkspaceSpec(
        id = this,
        titleProvider = { it.routeB.toolWsA4Title },
        descriptionProvider = { it.routeB.toolWsA4Desc },
        mimeTypes = arrayOf("application/pdf", "image/*", "*/*"),
        supportedInputs = listOf("PDF", "OFD", "JPG", "PNG", "WebP", "HEIC", "BMP", "TIFF"),
        previewTargets = listOf(FileFormat.PDF, FileFormat.PNG),
        fixedTargets = listOf(FileFormat.PDF, FileFormat.PNG),
        defaultTarget = FileFormat.PDF,
        supportsImageReordering = true,
        showImageThumbnails = true,
        isA4LayoutWorkspace = true,
        acceptedFormats = setOf(
            FileFormat.PDF, FileFormat.OFD,
            FileFormat.JPG, FileFormat.PNG, FileFormat.WEBP, FileFormat.HEIC,
            FileFormat.AVIF, FileFormat.BMP, FileFormat.TIFF
        )
    )
    ToolWorkspaceId.WORKFLOW_PDF_SIGN -> ToolWorkspaceSpec(
        id = this,
        titleProvider = { it.routeB.toolWsSignTitle },
        descriptionProvider = { it.routeB.toolWsSignDesc },
        mimeTypes = arrayOf("application/pdf"),
        supportedInputs = listOf("PDF"),
        previewTargets = listOf(FileFormat.PDF),
        fixedTargets = listOf(FileFormat.PDF),
        defaultTarget = FileFormat.PDF,
        isPdfSignWorkspace = true,
        acceptedFormats = setOf(FileFormat.PDF)
    )
    ToolWorkspaceId.WORKFLOW_PRIVACY_REDACT -> ToolWorkspaceSpec(
        id = this,
        titleProvider = { it.routeC.toolWsRedactTitle },
        descriptionProvider = { it.routeC.toolWsRedactDesc },
        mimeTypes = arrayOf("image/*", "application/pdf", "*/*"),
        supportedInputs = listOf("JPG", "PNG", "WebP", "HEIC", "BMP", "TIFF", "PDF"),
        previewTargets = listOf(FileFormat.PNG, FileFormat.JPG, FileFormat.PDF),
        fixedTargets = null,
        defaultTarget = FileFormat.PNG,
        isPrivacyRedactWorkspace = true,
        acceptedFormats = setOf(
            FileFormat.JPG, FileFormat.PNG, FileFormat.WEBP, FileFormat.HEIC,
            FileFormat.AVIF, FileFormat.BMP, FileFormat.TIFF, FileFormat.PDF
        )
    )
    ToolWorkspaceId.WORKFLOW_EXTRACT_ARCHIVE -> ToolWorkspaceSpec(
        id = this,
        titleProvider = { it.toolsWfExtractArchiveTitle },
        descriptionProvider = { it.toolsWfExtractArchiveSub },
        mimeTypes = arrayOf("application/zip", "application/x-7z-compressed", "application/vnd.rar", "application/x-tar", "application/gzip", "application/x-bzip2", "application/x-xz", "*/*"),
        supportedInputs = listOf("ZIP", "7Z", "RAR", "TAR", "GZ", "TAR.GZ", "BZ2", "TAR.BZ2", "XZ", "TAR.XZ"),
        previewTargets = listOf(FileFormat.ZIP),
        fixedTargets = listOf(FileFormat.ZIP),
        defaultTarget = FileFormat.ZIP,
        isArchiveExtractWorkspace = true,
        acceptedCategories = setOf(MediaCategory.ARCHIVE)
    )
    ToolWorkspaceId.WORKFLOW_STRIP_EXIF -> ToolWorkspaceSpec(
        id = this,
        titleProvider = { it.routeC.toolWsScrubTitle },
        descriptionProvider = { it.routeC.toolWsScrubDesc },
        mimeTypes = arrayOf(
            "image/*",
            "application/pdf",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "application/vnd.openxmlformats-officedocument.presentationml.presentation",
            "video/*",
            "audio/*",
            "*/*"
        ),
        supportedInputs = listOf(
            "JPG", "PNG", "WebP", "HEIC", "TIFF", "GIF",
            "PDF", "DOCX", "XLSX", "PPTX",
            "MP4", "MKV", "MOV", "MP3", "M4A", "FLAC", "WAV"
        ),
        previewTargets = listOf(FileFormat.JPG, FileFormat.PNG, FileFormat.PDF, FileFormat.MP4, FileFormat.MP3),
        fixedTargets = null,
        defaultTarget = FileFormat.JPG,
        isMetadataScrubWorkspace = true,
        acceptedFormats = setOf(
            FileFormat.JPG, FileFormat.PNG, FileFormat.WEBP, FileFormat.HEIC,
            FileFormat.TIFF, FileFormat.GIF,
            FileFormat.PDF,
            FileFormat.DOCX, FileFormat.XLSX, FileFormat.PPTX,
            FileFormat.MP4, FileFormat.MKV, FileFormat.MOV,
            FileFormat.MP3, FileFormat.M4A, FileFormat.FLAC, FileFormat.WAV
        )
    )
    ToolWorkspaceId.WORKFLOW_LIVE_PHOTO -> ToolWorkspaceSpec(
        id = this,
        titleProvider = { it.toolWsLivePhotoTitle },
        descriptionProvider = { it.toolWsLivePhotoDesc },
        mimeTypes = arrayOf("image/*", "*/*"),
        supportedInputs = listOf("JPG (动态照片)", "HEIC", "LIVP"),
        previewTargets = listOf(FileFormat.MP4, FileFormat.ZIP, FileFormat.JPG, FileFormat.PNG),
        fixedTargets = listOf(FileFormat.MP4, FileFormat.ZIP, FileFormat.JPG, FileFormat.PNG),
        defaultTarget = FileFormat.MP4,
        acceptedFormats = setOf(FileFormat.JPG, FileFormat.HEIC, FileFormat.LIVP)
    )
    ToolWorkspaceId.WORKFLOW_VIDEO_MUTE -> ToolWorkspaceSpec(
        id = this,
        titleProvider = { it.toolWsVideoMuteTitle },
        descriptionProvider = { it.toolWsVideoMuteDesc },
        mimeTypes = arrayOf("video/*"),
        supportedInputs = listOf("MP4", "MKV", "MOV", "AVI", "WebM", "TS", "FLV", "WMV", "3GP"),
        previewTargets = listOf(FileFormat.MP4, FileFormat.MOV, FileFormat.MKV),
        fixedTargets = listOf(FileFormat.MP4, FileFormat.MOV, FileFormat.MKV),
        defaultTarget = FileFormat.MP4,
        acceptedCategories = setOf(MediaCategory.VIDEO)
    )
    ToolWorkspaceId.WORKFLOW_VIDEO_COMPRESS -> ToolWorkspaceSpec(
        id = this,
        titleProvider = { it.toolWsVideoCompressTitle },
        descriptionProvider = { it.toolWsVideoCompressDesc },
        mimeTypes = arrayOf("video/*"),
        supportedInputs = listOf("MP4", "MKV", "MOV", "AVI", "WebM", "TS", "FLV", "WMV", "3GP"),
        previewTargets = listOf(FileFormat.MP4, FileFormat.MOV, FileFormat.MKV),
        fixedTargets = listOf(FileFormat.MP4, FileFormat.MOV, FileFormat.MKV),
        defaultTarget = FileFormat.MP4,
        acceptedCategories = setOf(MediaCategory.VIDEO)
    )
    ToolWorkspaceId.WORKFLOW_VIDEO_FRAMES -> ToolWorkspaceSpec(
        id = this,
        titleProvider = { it.toolWsVideoFramesTitle },
        descriptionProvider = { it.toolWsVideoFramesDesc },
        mimeTypes = arrayOf("video/*"),
        supportedInputs = listOf("MP4", "MKV", "MOV", "AVI", "WebM", "TS", "FLV", "WMV", "3GP", "OGV", "VOB"),
        previewTargets = listOf(FileFormat.ZIP),
        fixedTargets = listOf(FileFormat.ZIP),
        defaultTarget = FileFormat.ZIP,
        acceptedCategories = setOf(MediaCategory.VIDEO)
    )
    ToolWorkspaceId.WORKFLOW_VIDEO_SUBTITLE -> ToolWorkspaceSpec(
        id = this,
        titleProvider = { it.toolWsVideoSubtitleTitle },
        descriptionProvider = { it.toolWsVideoSubtitleDesc },
        mimeTypes = arrayOf("*/*"),
        supportedInputs = listOf("MP4", "MKV", "MOV", "WebM", "TS", "OGV", "VOB", "+ SRT/VTT/ASS"),
        previewTargets = listOf(FileFormat.SRT, FileFormat.VTT, FileFormat.ASS, FileFormat.MP4, FileFormat.MKV),
        fixedTargets = null,
        defaultTarget = FileFormat.SRT,
        isVideoSubtitleWorkspace = true,
        acceptedCategories = setOf(MediaCategory.VIDEO, MediaCategory.SUBTITLE)
    )
}
