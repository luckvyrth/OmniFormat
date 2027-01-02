package com.omniformat.app.domain.model

import com.omniformat.app.domain.routing.FormatRouter

/**
 * Identifiers for the 37 dedicated Level-2 tool workspaces launched from the Tools tab.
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
    WORKFLOW_EXTRACT_ARCHIVE,
    WORKFLOW_QR_BARCODE
}

/**
 * Composable behavioral capability flags replacing the legacy 22 boolean constructor parameters
 * on [ToolWorkspaceSpec].
 */
enum class ToolCapability {
    IMAGE_REORDERING,
    IMAGE_THUMBNAILS,
    IMAGE_EDIT_OPTIONS,
    STITCH_IMAGE,
    IMAGE_WATERMARK,
    IMAGE_GRID,
    PDF_SPLIT,
    PDF_ORGANIZE,
    PDF_PROTECT,
    PDF_WATERMARK,
    PDF_PAGE_NUMBER,
    MEDIA_TRIM,
    MEDIA_CONCAT,
    ARCHIVE_PACK,
    ARCHIVE_EXTRACT,
    VIDEO_SUBTITLE,
    OCR,
    SCAN_ENHANCE,
    A4_LAYOUT,
    PDF_SIGN,
    PRIVACY_REDACT,
    METADATA_SCRUB,
    FOLDER_IMPORT,
    VIDEO_FRAMES,
    QR_BARCODE
}

data class ToolWorkspaceSpec(
    val id: ToolWorkspaceId,
    val mimeTypes: Array<String>,
    val supportedInputs: List<String>,
    val previewTargets: List<FileFormat>,
    val fixedTargets: List<FileFormat>?,
    val defaultTarget: FileFormat?,
    val capabilities: Set<ToolCapability> = emptySet(),
    val acceptedCategories: Set<MediaCategory>? = null,
    val acceptedFormats: Set<FileFormat>? = null,
    val excludedFormats: Set<FileFormat> = emptySet(),
    val minFileCount: Int = 1
) {
    fun has(capability: ToolCapability): Boolean = capability in capabilities

    val supportsImageReordering: Boolean get() = ToolCapability.IMAGE_REORDERING in capabilities
    val showImageThumbnails: Boolean get() = ToolCapability.IMAGE_THUMBNAILS in capabilities
    val supportsImageEditOptions: Boolean get() = ToolCapability.IMAGE_EDIT_OPTIONS in capabilities
    val isStitchImageWorkspace: Boolean get() = ToolCapability.STITCH_IMAGE in capabilities
    val isImageWatermarkWorkspace: Boolean get() = ToolCapability.IMAGE_WATERMARK in capabilities
    val isImageGridWorkspace: Boolean get() = ToolCapability.IMAGE_GRID in capabilities
    val isPdfSplitWorkspace: Boolean get() = ToolCapability.PDF_SPLIT in capabilities
    val isPdfOrganizeWorkspace: Boolean get() = ToolCapability.PDF_ORGANIZE in capabilities
    val isPdfProtectWorkspace: Boolean get() = ToolCapability.PDF_PROTECT in capabilities
    val isPdfWatermarkWorkspace: Boolean get() = ToolCapability.PDF_WATERMARK in capabilities
    val isPdfPageNumberWorkspace: Boolean get() = ToolCapability.PDF_PAGE_NUMBER in capabilities
    val isMediaTrimWorkspace: Boolean get() = ToolCapability.MEDIA_TRIM in capabilities
    val isMediaConcatWorkspace: Boolean get() = ToolCapability.MEDIA_CONCAT in capabilities
    val isArchivePackWorkspace: Boolean get() = ToolCapability.ARCHIVE_PACK in capabilities
    val isArchiveExtractWorkspace: Boolean get() = ToolCapability.ARCHIVE_EXTRACT in capabilities
    val isVideoSubtitleWorkspace: Boolean get() = ToolCapability.VIDEO_SUBTITLE in capabilities
    val isOcrWorkspace: Boolean get() = ToolCapability.OCR in capabilities
    val isScanEnhanceWorkspace: Boolean get() = ToolCapability.SCAN_ENHANCE in capabilities
    val isA4LayoutWorkspace: Boolean get() = ToolCapability.A4_LAYOUT in capabilities
    val isPdfSignWorkspace: Boolean get() = ToolCapability.PDF_SIGN in capabilities
    val isPrivacyRedactWorkspace: Boolean get() = ToolCapability.PRIVACY_REDACT in capabilities
    val isMetadataScrubWorkspace: Boolean get() = ToolCapability.METADATA_SCRUB in capabilities
    val supportsFolderImport: Boolean get() = ToolCapability.FOLDER_IMPORT in capabilities
    val isVideoFramesWorkspace: Boolean get() = ToolCapability.VIDEO_FRAMES in capabilities
    val isQrBarcodeWorkspace: Boolean get() = ToolCapability.QR_BARCODE in capabilities

    fun accepts(format: FileFormat): Boolean {
        if (format == FileFormat.RAR && !AppDistribution.hasRarSupport) return false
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
        mimeTypes = arrayOf("audio/*", "*/*"),
        supportedInputs = listOf("MP3", "M4A", "WAV", "FLAC", "AAC", "OGG", "OPUS", "AIFF", "AMR", "AC3", "WMA", "APE", "WV", "TTA"),
        previewTargets = listOf(
            FileFormat.MP3, FileFormat.M4A, FileFormat.WAV, FileFormat.FLAC,
            FileFormat.AAC, FileFormat.OGG, FileFormat.OPUS, FileFormat.AIFF,
            FileFormat.AMR, FileFormat.AC3, FileFormat.WMA
        ),
        fixedTargets = null,
        defaultTarget = FileFormat.MP3,
        capabilities = setOf(ToolCapability.FOLDER_IMPORT),
        acceptedCategories = setOf(MediaCategory.AUDIO)
    )
    ToolWorkspaceId.CATEGORY_VIDEO -> ToolWorkspaceSpec(
        id = this,
        mimeTypes = arrayOf("video/*", "*/*"),
        supportedInputs = listOf("MP4", "MKV", "MOV", "AVI", "WebM", "TS", "FLV", "WMV", "3GP", "OGV", "VOB"),
        previewTargets = listOf(
            FileFormat.MP4, FileFormat.MKV, FileFormat.MOV, FileFormat.AVI,
            FileFormat.TS, FileFormat.FLV, FileFormat.WMV, FileFormat.THREE_GP,
            FileFormat.WEBM, FileFormat.GIF, FileFormat.APNG, FileFormat.WEBP, FileFormat.MP3, FileFormat.SRT
        ),
        fixedTargets = null,
        defaultTarget = FileFormat.MP4,
        capabilities = setOf(ToolCapability.FOLDER_IMPORT),
        acceptedCategories = setOf(MediaCategory.VIDEO)
    )
    ToolWorkspaceId.CATEGORY_IMAGE -> ToolWorkspaceSpec(
        id = this,
        mimeTypes = arrayOf("image/*"),
        supportedInputs = listOf("JPG", "PNG", "WebP", "HEIC", "AVIF", "BMP", "GIF", "APNG", "SVG", "ICO", "TIFF", "PSD", "TGA", "PPM", "LIVP"),
        previewTargets = listOf(FileFormat.JPG, FileFormat.PNG, FileFormat.WEBP, FileFormat.HEIC, FileFormat.BMP, FileFormat.ICO, FileFormat.TIFF, FileFormat.PDF),
        fixedTargets = null,
        defaultTarget = FileFormat.PNG,
        capabilities = setOf(ToolCapability.IMAGE_EDIT_OPTIONS, ToolCapability.FOLDER_IMPORT),
        acceptedCategories = setOf(MediaCategory.IMAGE)
    )
    ToolWorkspaceId.CATEGORY_DOCUMENT -> ToolWorkspaceSpec(
        id = this,
        mimeTypes = arrayOf("*/*"),
        supportedInputs = listOf("Markdown", "TXT", "HTML", "PDF", "DOC", "DOCX", "XLS", "XLSX", "PPT", "PPTX", "OFD", "EPUB", "FB2", "CBZ", "RTF", "ODT", "ODS", "ODP", "EML", "MHTML"),
        previewTargets = listOf(FileFormat.PDF, FileFormat.HTML, FileFormat.MARKDOWN, FileFormat.TXT, FileFormat.DOCX, FileFormat.XLSX, FileFormat.EPUB, FileFormat.CBZ),
        fixedTargets = null,
        defaultTarget = FileFormat.PDF,
        capabilities = setOf(ToolCapability.FOLDER_IMPORT),
        acceptedCategories = setOf(MediaCategory.DOCUMENT)
    )
    ToolWorkspaceId.CATEGORY_SUBTITLE -> ToolWorkspaceSpec(
        id = this,
        mimeTypes = arrayOf("*/*"),
        supportedInputs = listOf("SRT", "VTT", "ASS", "SSA", "LRC", "SBV", "TTML"),
        previewTargets = listOf(FileFormat.SRT, FileFormat.VTT, FileFormat.ASS, FileFormat.SSA, FileFormat.LRC, FileFormat.SBV, FileFormat.TTML, FileFormat.TXT),
        fixedTargets = null,
        defaultTarget = FileFormat.SRT,
        capabilities = setOf(ToolCapability.FOLDER_IMPORT),
        acceptedCategories = setOf(MediaCategory.SUBTITLE)
    )
    ToolWorkspaceId.CATEGORY_DATA -> ToolWorkspaceSpec(
        id = this,
        mimeTypes = arrayOf("*/*"),
        supportedInputs = listOf("JSON", "JSONL", "YAML", "TOML", "XML", "CSV", "TSV", "INI", "Properties", "VCF", "ICS"),
        previewTargets = listOf(FileFormat.JSON, FileFormat.YAML, FileFormat.TOML, FileFormat.XML, FileFormat.CSV, FileFormat.TSV, FileFormat.HTML, FileFormat.PDF, FileFormat.TXT),
        fixedTargets = null,
        defaultTarget = FileFormat.JSON,
        capabilities = setOf(ToolCapability.FOLDER_IMPORT),
        acceptedCategories = setOf(MediaCategory.DATA)
    )
    ToolWorkspaceId.CATEGORY_ARCHIVE -> ToolWorkspaceSpec(
        id = this,
        mimeTypes = arrayOf("*/*"),
        supportedInputs = buildList {
            add("ZIP")
            add("7Z")
            if (AppDistribution.hasRarSupport) add("RAR")
            addAll(listOf("TAR", "GZ", "TAR.GZ", "BZ2", "TAR.BZ2", "XZ", "TAR.XZ", "* Any file"))
        },
        previewTargets = listOf(FileFormat.ZIP, FileFormat.SEVEN_Z, FileFormat.TGZ, FileFormat.TBZ2, FileFormat.TXZ, FileFormat.TAR, FileFormat.GZ),
        fixedTargets = null,
        defaultTarget = FileFormat.ZIP,
        capabilities = setOf(ToolCapability.ARCHIVE_PACK, ToolCapability.FOLDER_IMPORT),
        acceptedCategories = null
    )
    ToolWorkspaceId.CATEGORY_FONT -> ToolWorkspaceSpec(
        id = this,
        mimeTypes = arrayOf("*/*"),
        supportedInputs = listOf("TTF", "OTF", "WOFF", "WOFF2", "TTC"),
        previewTargets = listOf(FileFormat.WOFF2, FileFormat.WOFF, FileFormat.TTF, FileFormat.OTF),
        fixedTargets = null,
        defaultTarget = FileFormat.WOFF2,
        capabilities = setOf(ToolCapability.FOLDER_IMPORT),
        acceptedCategories = setOf(MediaCategory.FONT)
    )
    ToolWorkspaceId.WORKFLOW_EXTRACT_AUDIO -> ToolWorkspaceSpec(
        id = this,
        mimeTypes = arrayOf("video/*"),
        supportedInputs = listOf("MP4", "MKV", "MOV", "AVI", "WebM", "TS", "FLV", "WMV", "3GP"),
        previewTargets = listOf(FileFormat.MP3, FileFormat.M4A, FileFormat.WAV, FileFormat.FLAC, FileFormat.AAC, FileFormat.OPUS),
        fixedTargets = listOf(FileFormat.MP3, FileFormat.M4A, FileFormat.WAV, FileFormat.FLAC, FileFormat.AAC, FileFormat.OPUS),
        defaultTarget = FileFormat.MP3,
        acceptedCategories = setOf(MediaCategory.VIDEO)
    )
    ToolWorkspaceId.WORKFLOW_VIDEO_GIF -> ToolWorkspaceSpec(
        id = this,
        mimeTypes = arrayOf("video/*"),
        supportedInputs = listOf("MP4", "MKV", "MOV", "AVI", "WebM", "TS", "FLV", "WMV", "3GP", "OGV", "VOB"),
        previewTargets = listOf(FileFormat.GIF, FileFormat.APNG, FileFormat.WEBP),
        fixedTargets = listOf(FileFormat.GIF, FileFormat.APNG, FileFormat.WEBP),
        defaultTarget = FileFormat.GIF,
        acceptedCategories = setOf(MediaCategory.VIDEO)
    )
    ToolWorkspaceId.WORKFLOW_MERGE_PDF -> ToolWorkspaceSpec(
        id = this,
        mimeTypes = arrayOf("image/*"),
        supportedInputs = listOf("JPG", "PNG", "WebP", "HEIC", "AVIF", "BMP", "SVG", "ICO", "TIFF", "PSD"),
        previewTargets = listOf(FileFormat.PDF),
        fixedTargets = listOf(FileFormat.PDF),
        defaultTarget = FileFormat.PDF,
        capabilities = setOf(ToolCapability.IMAGE_REORDERING, ToolCapability.IMAGE_THUMBNAILS),
        acceptedCategories = setOf(MediaCategory.IMAGE),
        excludedFormats = setOf(FileFormat.LIVP)
    )
    ToolWorkspaceId.WORKFLOW_STITCH_IMAGE -> ToolWorkspaceSpec(
        id = this,
        mimeTypes = arrayOf("image/*"),
        supportedInputs = listOf("JPG", "PNG", "WebP", "HEIC", "AVIF", "BMP", "SVG", "ICO", "TIFF", "PSD"),
        previewTargets = listOf(FileFormat.PNG, FileFormat.JPG, FileFormat.WEBP),
        fixedTargets = listOf(FileFormat.PNG, FileFormat.JPG, FileFormat.WEBP),
        defaultTarget = FileFormat.PNG,
        capabilities = setOf(
            ToolCapability.IMAGE_REORDERING,
            ToolCapability.IMAGE_THUMBNAILS,
            ToolCapability.STITCH_IMAGE
        ),
        acceptedCategories = setOf(MediaCategory.IMAGE),
        excludedFormats = setOf(FileFormat.LIVP)
    )
    ToolWorkspaceId.WORKFLOW_IMAGE_WATERMARK -> ToolWorkspaceSpec(
        id = this,
        mimeTypes = arrayOf("image/*"),
        supportedInputs = listOf("JPG", "PNG", "WebP", "HEIC", "AVIF", "BMP", "SVG", "ICO", "TIFF", "PSD"),
        previewTargets = listOf(FileFormat.JPG, FileFormat.PNG, FileFormat.WEBP),
        fixedTargets = listOf(FileFormat.JPG, FileFormat.PNG, FileFormat.WEBP),
        defaultTarget = FileFormat.JPG,
        capabilities = setOf(ToolCapability.IMAGE_THUMBNAILS, ToolCapability.IMAGE_WATERMARK),
        acceptedCategories = setOf(MediaCategory.IMAGE),
        excludedFormats = setOf(FileFormat.LIVP)
    )
    ToolWorkspaceId.WORKFLOW_IMAGE_GRID -> ToolWorkspaceSpec(
        id = this,
        mimeTypes = arrayOf("image/*"),
        supportedInputs = listOf("JPG", "PNG", "WebP", "HEIC", "AVIF", "BMP", "TIFF", "SVG"),
        previewTargets = listOf(FileFormat.JPG, FileFormat.PNG, FileFormat.WEBP),
        fixedTargets = listOf(FileFormat.JPG, FileFormat.PNG, FileFormat.WEBP),
        defaultTarget = FileFormat.JPG,
        capabilities = setOf(ToolCapability.IMAGE_THUMBNAILS, ToolCapability.IMAGE_GRID),
        acceptedCategories = setOf(MediaCategory.IMAGE),
        excludedFormats = setOf(FileFormat.LIVP)
    )
    ToolWorkspaceId.WORKFLOW_PDF_MERGE -> ToolWorkspaceSpec(
        id = this,
        mimeTypes = arrayOf("application/pdf"),
        supportedInputs = listOf("PDF"),
        previewTargets = listOf(FileFormat.PDF),
        fixedTargets = listOf(FileFormat.PDF),
        defaultTarget = FileFormat.PDF,
        capabilities = setOf(ToolCapability.IMAGE_REORDERING),
        acceptedFormats = setOf(FileFormat.PDF),
        minFileCount = 2
    )
    ToolWorkspaceId.WORKFLOW_PDF_SPLIT -> ToolWorkspaceSpec(
        id = this,
        mimeTypes = arrayOf("application/pdf"),
        supportedInputs = listOf("PDF"),
        previewTargets = listOf(FileFormat.PDF, FileFormat.ZIP),
        fixedTargets = listOf(FileFormat.PDF, FileFormat.ZIP),
        defaultTarget = FileFormat.PDF,
        capabilities = setOf(ToolCapability.PDF_SPLIT),
        acceptedFormats = setOf(FileFormat.PDF)
    )
    ToolWorkspaceId.WORKFLOW_PDF_ORGANIZE -> ToolWorkspaceSpec(
        id = this,
        mimeTypes = arrayOf("application/pdf"),
        supportedInputs = listOf("PDF"),
        previewTargets = listOf(FileFormat.PDF),
        fixedTargets = listOf(FileFormat.PDF),
        defaultTarget = FileFormat.PDF,
        capabilities = setOf(ToolCapability.PDF_ORGANIZE),
        acceptedFormats = setOf(FileFormat.PDF)
    )
    ToolWorkspaceId.WORKFLOW_PDF_PROTECT -> ToolWorkspaceSpec(
        id = this,
        mimeTypes = arrayOf("application/pdf"),
        supportedInputs = listOf("PDF"),
        previewTargets = listOf(FileFormat.PDF),
        fixedTargets = listOf(FileFormat.PDF),
        defaultTarget = FileFormat.PDF,
        capabilities = setOf(ToolCapability.PDF_PROTECT),
        acceptedFormats = setOf(FileFormat.PDF)
    )
    ToolWorkspaceId.WORKFLOW_PDF_WATERMARK -> ToolWorkspaceSpec(
        id = this,
        mimeTypes = arrayOf("application/pdf"),
        supportedInputs = listOf("PDF"),
        previewTargets = listOf(FileFormat.PDF),
        fixedTargets = listOf(FileFormat.PDF),
        defaultTarget = FileFormat.PDF,
        capabilities = setOf(ToolCapability.PDF_WATERMARK),
        acceptedFormats = setOf(FileFormat.PDF)
    )
    ToolWorkspaceId.WORKFLOW_PDF_PAGE_NUMBER -> ToolWorkspaceSpec(
        id = this,
        mimeTypes = arrayOf("application/pdf"),
        supportedInputs = listOf("PDF"),
        previewTargets = listOf(FileFormat.PDF),
        fixedTargets = listOf(FileFormat.PDF),
        defaultTarget = FileFormat.PDF,
        capabilities = setOf(ToolCapability.PDF_PAGE_NUMBER),
        acceptedFormats = setOf(FileFormat.PDF)
    )
    ToolWorkspaceId.WORKFLOW_MEDIA_TRIM -> ToolWorkspaceSpec(
        id = this,
        mimeTypes = arrayOf("video/*", "audio/*", "*/*"),
        supportedInputs = listOf("MP4", "MKV", "MOV", "AVI", "WebM", "MP3", "M4A", "WAV", "FLAC", "AAC", "OGG", "OPUS"),
        previewTargets = listOf(FileFormat.MP4, FileFormat.MKV, FileFormat.MOV, FileFormat.MP3, FileFormat.M4A, FileFormat.WAV, FileFormat.FLAC),
        fixedTargets = null,
        defaultTarget = null,
        capabilities = setOf(ToolCapability.MEDIA_TRIM),
        acceptedCategories = setOf(MediaCategory.VIDEO, MediaCategory.AUDIO)
    )
    ToolWorkspaceId.WORKFLOW_MEDIA_CONCAT -> ToolWorkspaceSpec(
        id = this,
        mimeTypes = arrayOf("video/*", "audio/*", "*/*"),
        supportedInputs = listOf("MP4", "MKV", "MOV", "AVI", "WebM", "MP3", "M4A", "WAV", "FLAC", "AAC", "OGG", "OPUS"),
        previewTargets = listOf(FileFormat.MP4, FileFormat.MKV, FileFormat.MOV, FileFormat.MP3, FileFormat.M4A, FileFormat.WAV, FileFormat.FLAC),
        fixedTargets = null,
        defaultTarget = null,
        capabilities = setOf(ToolCapability.IMAGE_REORDERING, ToolCapability.MEDIA_CONCAT),
        acceptedCategories = setOf(MediaCategory.VIDEO, MediaCategory.AUDIO),
        minFileCount = 2
    )
    ToolWorkspaceId.WORKFLOW_PDF_LONG_IMAGE -> ToolWorkspaceSpec(
        id = this,
        mimeTypes = arrayOf("application/pdf"),
        supportedInputs = listOf("PDF"),
        previewTargets = listOf(FileFormat.PNG, FileFormat.JPG, FileFormat.WEBP),
        fixedTargets = listOf(FileFormat.PNG, FileFormat.JPG, FileFormat.WEBP),
        defaultTarget = FileFormat.PNG,
        acceptedFormats = setOf(FileFormat.PDF)
    )
    ToolWorkspaceId.WORKFLOW_PDF_IMAGES -> ToolWorkspaceSpec(
        id = this,
        mimeTypes = arrayOf("application/pdf"),
        supportedInputs = listOf("PDF"),
        previewTargets = listOf(FileFormat.PNG, FileFormat.JPG, FileFormat.WEBP, FileFormat.BMP, FileFormat.ICO, FileFormat.TIFF),
        fixedTargets = listOf(FileFormat.PNG, FileFormat.JPG, FileFormat.WEBP, FileFormat.BMP, FileFormat.ICO, FileFormat.TIFF),
        defaultTarget = FileFormat.PNG,
        acceptedFormats = setOf(FileFormat.PDF)
    )
    ToolWorkspaceId.WORKFLOW_PDF_TEXT -> ToolWorkspaceSpec(
        id = this,
        mimeTypes = arrayOf("application/pdf"),
        supportedInputs = listOf("PDF"),
        previewTargets = listOf(FileFormat.TXT, FileFormat.MARKDOWN, FileFormat.HTML),
        fixedTargets = listOf(FileFormat.TXT, FileFormat.MARKDOWN, FileFormat.HTML),
        defaultTarget = FileFormat.TXT,
        acceptedFormats = setOf(FileFormat.PDF)
    )
    ToolWorkspaceId.WORKFLOW_OCR -> ToolWorkspaceSpec(
        id = this,
        mimeTypes = arrayOf("image/*", "application/pdf", "*/*"),
        supportedInputs = listOf("PDF", "JPG", "PNG", "WebP", "HEIC", "AVIF", "BMP", "TIFF"),
        previewTargets = listOf(FileFormat.TXT, FileFormat.MARKDOWN, FileFormat.DOCX, FileFormat.PDF),
        fixedTargets = listOf(FileFormat.TXT, FileFormat.MARKDOWN, FileFormat.DOCX, FileFormat.PDF),
        defaultTarget = FileFormat.TXT,
        capabilities = setOf(
            ToolCapability.IMAGE_REORDERING,
            ToolCapability.IMAGE_THUMBNAILS,
            ToolCapability.OCR
        ),
        acceptedFormats = setOf(
            FileFormat.JPG, FileFormat.PNG, FileFormat.WEBP, FileFormat.HEIC, FileFormat.AVIF,
            FileFormat.BMP, FileFormat.GIF, FileFormat.APNG, FileFormat.TIFF, FileFormat.TGA,
            FileFormat.PPM, FileFormat.PDF
        )
    )
    ToolWorkspaceId.WORKFLOW_DOC_SCAN_ENHANCE -> ToolWorkspaceSpec(
        id = this,
        mimeTypes = arrayOf("image/*", "application/pdf", "*/*"),
        supportedInputs = listOf("JPG", "PNG", "WebP", "HEIC", "AVIF", "BMP", "TIFF", "PDF"),
        previewTargets = listOf(FileFormat.PDF, FileFormat.JPG, FileFormat.PNG, FileFormat.WEBP),
        fixedTargets = listOf(FileFormat.PDF, FileFormat.JPG, FileFormat.PNG, FileFormat.WEBP),
        defaultTarget = FileFormat.PDF,
        capabilities = setOf(
            ToolCapability.IMAGE_REORDERING,
            ToolCapability.IMAGE_THUMBNAILS,
            ToolCapability.SCAN_ENHANCE
        ),
        acceptedFormats = setOf(
            FileFormat.JPG, FileFormat.PNG, FileFormat.WEBP, FileFormat.HEIC, FileFormat.AVIF,
            FileFormat.BMP, FileFormat.TIFF, FileFormat.PDF
        )
    )
    ToolWorkspaceId.WORKFLOW_A4_LAYOUT -> ToolWorkspaceSpec(
        id = this,
        mimeTypes = arrayOf("application/pdf", "image/*", "*/*"),
        supportedInputs = listOf("PDF", "OFD", "JPG", "PNG", "WebP", "HEIC", "BMP", "TIFF"),
        previewTargets = listOf(FileFormat.PDF, FileFormat.PNG),
        fixedTargets = listOf(FileFormat.PDF, FileFormat.PNG),
        defaultTarget = FileFormat.PDF,
        capabilities = setOf(
            ToolCapability.IMAGE_REORDERING,
            ToolCapability.IMAGE_THUMBNAILS,
            ToolCapability.A4_LAYOUT
        ),
        acceptedFormats = setOf(
            FileFormat.PDF, FileFormat.OFD,
            FileFormat.JPG, FileFormat.PNG, FileFormat.WEBP, FileFormat.HEIC,
            FileFormat.AVIF, FileFormat.BMP, FileFormat.TIFF
        )
    )
    ToolWorkspaceId.WORKFLOW_PDF_SIGN -> ToolWorkspaceSpec(
        id = this,
        mimeTypes = arrayOf("application/pdf"),
        supportedInputs = listOf("PDF"),
        previewTargets = listOf(FileFormat.PDF),
        fixedTargets = listOf(FileFormat.PDF),
        defaultTarget = FileFormat.PDF,
        capabilities = setOf(ToolCapability.PDF_SIGN),
        acceptedFormats = setOf(FileFormat.PDF)
    )
    ToolWorkspaceId.WORKFLOW_PRIVACY_REDACT -> ToolWorkspaceSpec(
        id = this,
        mimeTypes = arrayOf("image/*", "application/pdf", "*/*"),
        supportedInputs = listOf("JPG", "PNG", "WebP", "HEIC", "BMP", "TIFF", "PDF"),
        previewTargets = listOf(FileFormat.PNG, FileFormat.JPG, FileFormat.PDF),
        fixedTargets = null,
        defaultTarget = FileFormat.PNG,
        capabilities = setOf(ToolCapability.PRIVACY_REDACT),
        acceptedFormats = setOf(
            FileFormat.JPG, FileFormat.PNG, FileFormat.WEBP, FileFormat.HEIC,
            FileFormat.AVIF, FileFormat.BMP, FileFormat.TIFF, FileFormat.PDF
        )
    )
    ToolWorkspaceId.WORKFLOW_EXTRACT_ARCHIVE -> ToolWorkspaceSpec(
        id = this,
        mimeTypes = buildList {
            add("application/zip")
            add("application/x-7z-compressed")
            if (AppDistribution.hasRarSupport) add("application/vnd.rar")
            addAll(listOf("application/x-tar", "application/gzip", "application/x-bzip2", "application/x-xz", "*/*"))
        }.toTypedArray(),
        supportedInputs = buildList {
            add("ZIP")
            add("7Z")
            if (AppDistribution.hasRarSupport) add("RAR")
            addAll(listOf("TAR", "GZ", "TAR.GZ", "BZ2", "TAR.BZ2", "XZ", "TAR.XZ"))
        },
        previewTargets = listOf(FileFormat.ZIP),
        fixedTargets = listOf(FileFormat.ZIP),
        defaultTarget = FileFormat.ZIP,
        capabilities = setOf(ToolCapability.ARCHIVE_EXTRACT),
        acceptedCategories = setOf(MediaCategory.ARCHIVE)
    )
    ToolWorkspaceId.WORKFLOW_STRIP_EXIF -> ToolWorkspaceSpec(
        id = this,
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
        capabilities = setOf(ToolCapability.METADATA_SCRUB),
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
        mimeTypes = arrayOf("image/*", "*/*"),
        supportedInputs = listOf("JPG (Motion Photo)", "HEIC", "LIVP"),
        previewTargets = listOf(FileFormat.MP4, FileFormat.ZIP, FileFormat.JPG, FileFormat.PNG),
        fixedTargets = listOf(FileFormat.MP4, FileFormat.ZIP, FileFormat.JPG, FileFormat.PNG),
        defaultTarget = FileFormat.MP4,
        acceptedFormats = setOf(FileFormat.JPG, FileFormat.HEIC, FileFormat.LIVP)
    )
    ToolWorkspaceId.WORKFLOW_VIDEO_MUTE -> ToolWorkspaceSpec(
        id = this,
        mimeTypes = arrayOf("video/*"),
        supportedInputs = listOf("MP4", "MKV", "MOV", "AVI", "WebM", "TS", "FLV", "WMV", "3GP"),
        previewTargets = listOf(FileFormat.MP4, FileFormat.MOV, FileFormat.MKV),
        fixedTargets = listOf(FileFormat.MP4, FileFormat.MOV, FileFormat.MKV),
        defaultTarget = FileFormat.MP4,
        acceptedCategories = setOf(MediaCategory.VIDEO)
    )
    ToolWorkspaceId.WORKFLOW_VIDEO_COMPRESS -> ToolWorkspaceSpec(
        id = this,
        mimeTypes = arrayOf("video/*"),
        supportedInputs = listOf("MP4", "MKV", "MOV", "AVI", "WebM", "TS", "FLV", "WMV", "3GP"),
        previewTargets = listOf(FileFormat.MP4, FileFormat.MOV, FileFormat.MKV),
        fixedTargets = listOf(FileFormat.MP4, FileFormat.MOV, FileFormat.MKV),
        defaultTarget = FileFormat.MP4,
        acceptedCategories = setOf(MediaCategory.VIDEO)
    )
    ToolWorkspaceId.WORKFLOW_VIDEO_FRAMES -> ToolWorkspaceSpec(
        id = this,
        mimeTypes = arrayOf("video/*"),
        supportedInputs = listOf("MP4", "MKV", "MOV", "AVI", "WebM", "TS", "FLV", "WMV", "3GP", "OGV", "VOB"),
        previewTargets = listOf(FileFormat.ZIP, FileFormat.PNG, FileFormat.JPG),
        fixedTargets = listOf(FileFormat.ZIP, FileFormat.PNG, FileFormat.JPG),
        defaultTarget = FileFormat.ZIP,
        capabilities = setOf(ToolCapability.VIDEO_FRAMES),
        acceptedCategories = setOf(MediaCategory.VIDEO)
    )
    ToolWorkspaceId.WORKFLOW_QR_BARCODE -> ToolWorkspaceSpec(
        id = this,
        mimeTypes = arrayOf("image/*", "application/pdf"),
        supportedInputs = listOf("Text / URL", "JPG", "PNG", "WebP", "PDF"),
        previewTargets = listOf(FileFormat.PNG, FileFormat.SVG, FileFormat.PDF, FileFormat.TXT),
        fixedTargets = listOf(FileFormat.PNG, FileFormat.SVG, FileFormat.PDF, FileFormat.TXT),
        defaultTarget = FileFormat.PNG,
        capabilities = setOf(ToolCapability.QR_BARCODE),
        acceptedFormats = setOf(
            FileFormat.JPG, FileFormat.PNG, FileFormat.WEBP,
            FileFormat.BMP, FileFormat.HEIC, FileFormat.GIF, FileFormat.PDF
        ),
        minFileCount = 0
    )
    ToolWorkspaceId.WORKFLOW_VIDEO_SUBTITLE -> ToolWorkspaceSpec(
        id = this,
        mimeTypes = arrayOf("*/*"),
        supportedInputs = listOf("MP4", "MKV", "MOV", "WebM", "TS", "OGV", "VOB", "+ SRT/VTT/ASS"),
        previewTargets = listOf(FileFormat.SRT, FileFormat.VTT, FileFormat.ASS, FileFormat.MP4, FileFormat.MKV),
        fixedTargets = null,
        defaultTarget = FileFormat.SRT,
        capabilities = setOf(ToolCapability.VIDEO_SUBTITLE),
        acceptedCategories = setOf(MediaCategory.VIDEO, MediaCategory.SUBTITLE)
    )
}
