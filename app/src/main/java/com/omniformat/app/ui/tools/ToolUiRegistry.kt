package com.omniformat.app.ui.tools

import androidx.compose.ui.graphics.vector.ImageVector
import com.omniformat.app.domain.model.AppDistribution
import com.omniformat.app.domain.model.MediaCategory
import com.omniformat.app.domain.model.ToolWorkspaceId
import com.omniformat.app.ui.components.OmniBrandIcons
import com.omniformat.app.ui.theme.OmniStrings

/**
 * Top-level Toolbox grouping used by [ToolsTabContent] and [ToolUiRegistry].
 */
enum class ToolboxGroupId {
    FORMATS,
    MEDIA,
    IMAGE,
    PDF_DOC,
    UTILITY
}

/**
 * Dedicated Level-2 options panel slot rendered by `ToolWorkspaceScreen` for each tool.
 */
enum class ToolOptionsSlot {
    NONE,
    ARCHIVE_EXTRACT,
    IMAGE_EDIT,
    STITCH_IMAGE,
    IMAGE_WATERMARK,
    IMAGE_GRID,
    PDF_SPLIT,
    PDF_ORGANIZE,
    PDF_PROTECT,
    PDF_WATERMARK,
    PDF_PAGE_NUMBER,
    PDF_SIGN,
    OCR,
    SCAN_ENHANCE,
    A4_LAYOUT,
    PRIVACY_REDACT,
    METADATA_SCRUB,
    MEDIA_TRIM,
    MEDIA_CONCAT,
    VIDEO_COMPRESS,
    VIDEO_SUBTITLE,
    ANIMATED_EXPORT,
    VIDEO_FRAMES,
    QR_BARCODE
}

/**
 * Declarative UI descriptor binding a [ToolWorkspaceId] to its Toolbox group, brand icon,
 * accent domain category, localized strings, search keywords, dedicated options slot, and
 * whether the tool is inherently lossless (suppressing output quality controls).
 */
data class ToolUiDescriptor(
    val id: ToolWorkspaceId,
    val group: ToolboxGroupId,
    val icon: ImageVector,
    val domainCategory: MediaCategory,
    val searchKeywords: String = "",
    val titleProvider: (OmniStrings) -> String,
    val descriptionProvider: (OmniStrings) -> String,
    val optionsSlot: ToolOptionsSlot = ToolOptionsSlot.NONE,
    val isInherentlyLossless: Boolean = false
)

/**
 * Single source of truth for UI metadata of all 38 [ToolWorkspaceId] entries.
 *
 * Wave 1 intentionally omits top-level `ToolWorkspaceId.icon()` / `ToolWorkspaceId.domainCategory()`
 * extension functions here to avoid overload ambiguity while `ToolWorkspaceScreen.kt` still defines
 * them; Wave 2B will consolidate callers onto this registry.
 */
object ToolUiRegistry {

    val workflowGroups: List<ToolboxGroupId> = listOf(
        ToolboxGroupId.MEDIA,
        ToolboxGroupId.IMAGE,
        ToolboxGroupId.PDF_DOC,
        ToolboxGroupId.UTILITY
    )

    val all: List<ToolUiDescriptor> = listOf(
        // ── FORMATS (8 category hubs) ───────────────────────────────────────────
        ToolUiDescriptor(
            id = ToolWorkspaceId.CATEGORY_AUDIO,
            group = ToolboxGroupId.FORMATS,
            icon = OmniBrandIcons.AudioWave,
            domainCategory = MediaCategory.AUDIO,
            searchKeywords = "MP3 FLAC WAV M4A APE WV TTA",
            titleProvider = { it.toolsAudioTitle },
            descriptionProvider = { it.toolWsAudioDesc }
        ),
        ToolUiDescriptor(
            id = ToolWorkspaceId.CATEGORY_VIDEO,
            group = ToolboxGroupId.FORMATS,
            icon = OmniBrandIcons.VideoFilm,
            domainCategory = MediaCategory.VIDEO,
            searchKeywords = "MP4 MKV MOV AVI WEBM OGV VOB",
            titleProvider = { it.toolsVideoTitle },
            descriptionProvider = { it.toolWsVideoDesc }
        ),
        ToolUiDescriptor(
            id = ToolWorkspaceId.CATEGORY_IMAGE,
            group = ToolboxGroupId.FORMATS,
            icon = OmniBrandIcons.ImageFocus,
            domainCategory = MediaCategory.IMAGE,
            searchKeywords = "JPG PNG WEBP HEIC AVIF ICO SVG",
            titleProvider = { it.toolsImageTitle },
            descriptionProvider = { it.toolWsImageDesc },
            optionsSlot = ToolOptionsSlot.IMAGE_EDIT
        ),
        ToolUiDescriptor(
            id = ToolWorkspaceId.CATEGORY_DOCUMENT,
            group = ToolboxGroupId.FORMATS,
            icon = OmniBrandIcons.DocumentSheet,
            domainCategory = MediaCategory.DOCUMENT,
            searchKeywords = "PDF DOCX DOC XLSX PPTX MD TXT OFD EPUB",
            titleProvider = { it.toolsDocTitle },
            descriptionProvider = { it.toolWsDocDesc }
        ),
        ToolUiDescriptor(
            id = ToolWorkspaceId.CATEGORY_SUBTITLE,
            group = ToolboxGroupId.FORMATS,
            icon = OmniBrandIcons.SubtitleBubble,
            domainCategory = MediaCategory.SUBTITLE,
            searchKeywords = "SRT VTT ASS SSA LRC TTML",
            titleProvider = { it.toolsSubtitleTitle },
            descriptionProvider = { it.toolWsSubtitleDesc }
        ),
        ToolUiDescriptor(
            id = ToolWorkspaceId.CATEGORY_DATA,
            group = ToolboxGroupId.FORMATS,
            icon = OmniBrandIcons.DataNodes,
            domainCategory = MediaCategory.DATA,
            searchKeywords = "JSON YAML TOML XML CSV TSV VCF ICS",
            titleProvider = { it.toolsDataTitle },
            descriptionProvider = { it.toolWsDataDesc }
        ),
        ToolUiDescriptor(
            id = ToolWorkspaceId.CATEGORY_ARCHIVE,
            group = ToolboxGroupId.FORMATS,
            icon = OmniBrandIcons.ArchiveCube,
            domainCategory = MediaCategory.ARCHIVE,
            searchKeywords = if (AppDistribution.hasRarSupport) {
                "ZIP 7Z RAR TAR GZ TGZ TBZ2 TXZ"
            } else {
                "ZIP 7Z TAR GZ TGZ TBZ2 TXZ"
            },
            titleProvider = { it.toolsArchiveTitle },
            descriptionProvider = { it.toolWsArchiveDesc }
        ),
        ToolUiDescriptor(
            id = ToolWorkspaceId.CATEGORY_FONT,
            group = ToolboxGroupId.FORMATS,
            icon = OmniBrandIcons.FontSpecimen,
            domainCategory = MediaCategory.FONT,
            searchKeywords = "TTF OTF WOFF WOFF2 TTC",
            titleProvider = { it.workflowExtras.toolsFontTitle },
            descriptionProvider = { it.workflowExtras.toolWsFontDesc }
        ),

        // ── MEDIA (8 workflows) ─────────────────────────────────────────────────
        ToolUiDescriptor(
            id = ToolWorkspaceId.WORKFLOW_EXTRACT_AUDIO,
            group = ToolboxGroupId.MEDIA,
            icon = OmniBrandIcons.WfExtractAudio,
            domainCategory = MediaCategory.AUDIO,
            titleProvider = { it.toolsWfExtractTitle },
            descriptionProvider = { it.toolsWfExtractSub }
        ),
        ToolUiDescriptor(
            id = ToolWorkspaceId.WORKFLOW_VIDEO_GIF,
            group = ToolboxGroupId.MEDIA,
            icon = OmniBrandIcons.WfVideoGif,
            domainCategory = MediaCategory.VIDEO,
            titleProvider = { it.toolsWfGifTitle },
            descriptionProvider = { it.toolsWfGifSub },
            optionsSlot = ToolOptionsSlot.ANIMATED_EXPORT
        ),
        ToolUiDescriptor(
            id = ToolWorkspaceId.WORKFLOW_VIDEO_MUTE,
            group = ToolboxGroupId.MEDIA,
            icon = OmniBrandIcons.WfVideoMute,
            domainCategory = MediaCategory.VIDEO,
            titleProvider = { it.toolWsVideoMuteTitle },
            descriptionProvider = { it.toolWsVideoMuteDesc },
            isInherentlyLossless = true
        ),
        ToolUiDescriptor(
            id = ToolWorkspaceId.WORKFLOW_VIDEO_COMPRESS,
            group = ToolboxGroupId.MEDIA,
            icon = OmniBrandIcons.WfVideoCompress,
            domainCategory = MediaCategory.VIDEO,
            titleProvider = { it.toolWsVideoCompressTitle },
            descriptionProvider = { it.toolWsVideoCompressDesc },
            optionsSlot = ToolOptionsSlot.VIDEO_COMPRESS
        ),
        ToolUiDescriptor(
            id = ToolWorkspaceId.WORKFLOW_VIDEO_FRAMES,
            group = ToolboxGroupId.MEDIA,
            icon = OmniBrandIcons.WfVideoFrames,
            domainCategory = MediaCategory.VIDEO,
            titleProvider = { it.toolWsVideoFramesTitle },
            descriptionProvider = { it.toolWsVideoFramesDesc },
            optionsSlot = ToolOptionsSlot.VIDEO_FRAMES
        ),
        ToolUiDescriptor(
            id = ToolWorkspaceId.WORKFLOW_VIDEO_SUBTITLE,
            group = ToolboxGroupId.MEDIA,
            icon = OmniBrandIcons.WfVideoSubtitle,
            domainCategory = MediaCategory.VIDEO,
            titleProvider = { it.toolWsVideoSubtitleTitle },
            descriptionProvider = { it.toolWsVideoSubtitleDesc },
            optionsSlot = ToolOptionsSlot.VIDEO_SUBTITLE
        ),
        ToolUiDescriptor(
            id = ToolWorkspaceId.WORKFLOW_MEDIA_TRIM,
            group = ToolboxGroupId.MEDIA,
            icon = OmniBrandIcons.WfMediaTrim,
            domainCategory = MediaCategory.VIDEO,
            titleProvider = { it.track1.toolWsMediaTrimTitle },
            descriptionProvider = { it.track1.toolWsMediaTrimDesc },
            optionsSlot = ToolOptionsSlot.MEDIA_TRIM
        ),
        ToolUiDescriptor(
            id = ToolWorkspaceId.WORKFLOW_MEDIA_CONCAT,
            group = ToolboxGroupId.MEDIA,
            icon = OmniBrandIcons.WfMediaConcat,
            domainCategory = MediaCategory.VIDEO,
            titleProvider = { it.track1.toolWsMediaConcatTitle },
            descriptionProvider = { it.track1.toolWsMediaConcatDesc },
            optionsSlot = ToolOptionsSlot.MEDIA_CONCAT
        ),

        // ── IMAGE (7 workflows) ─────────────────────────────────────────────────
        ToolUiDescriptor(
            id = ToolWorkspaceId.WORKFLOW_MERGE_PDF,
            group = ToolboxGroupId.IMAGE,
            icon = OmniBrandIcons.WfMergePdf,
            domainCategory = MediaCategory.DOCUMENT,
            titleProvider = { it.toolsWfMergePdfTitle },
            descriptionProvider = { it.toolsWfMergePdfSub }
        ),
        ToolUiDescriptor(
            id = ToolWorkspaceId.WORKFLOW_STITCH_IMAGE,
            group = ToolboxGroupId.IMAGE,
            icon = OmniBrandIcons.WfStitchImage,
            domainCategory = MediaCategory.IMAGE,
            titleProvider = { it.toolsWfStitchTitle },
            descriptionProvider = { it.toolsWfStitchSub },
            optionsSlot = ToolOptionsSlot.STITCH_IMAGE
        ),
        ToolUiDescriptor(
            id = ToolWorkspaceId.WORKFLOW_IMAGE_WATERMARK,
            group = ToolboxGroupId.IMAGE,
            icon = OmniBrandIcons.WfImageWatermark,
            domainCategory = MediaCategory.IMAGE,
            titleProvider = { it.mediaExtras.toolWsImageWatermarkTitle },
            descriptionProvider = { it.mediaExtras.toolWsImageWatermarkDesc },
            optionsSlot = ToolOptionsSlot.IMAGE_WATERMARK
        ),
        ToolUiDescriptor(
            id = ToolWorkspaceId.WORKFLOW_IMAGE_GRID,
            group = ToolboxGroupId.IMAGE,
            icon = OmniBrandIcons.WfImageGrid,
            domainCategory = MediaCategory.IMAGE,
            titleProvider = { it.mediaExtras.toolWsImageGridTitle },
            descriptionProvider = { it.mediaExtras.toolWsImageGridDesc },
            optionsSlot = ToolOptionsSlot.IMAGE_GRID
        ),
        ToolUiDescriptor(
            id = ToolWorkspaceId.WORKFLOW_PRIVACY_REDACT,
            group = ToolboxGroupId.IMAGE,
            icon = OmniBrandIcons.WfPrivacyRedact,
            domainCategory = MediaCategory.IMAGE,
            titleProvider = { it.routeC.toolWsRedactTitle },
            descriptionProvider = { it.routeC.toolWsRedactDesc },
            optionsSlot = ToolOptionsSlot.PRIVACY_REDACT
        ),
        ToolUiDescriptor(
            id = ToolWorkspaceId.WORKFLOW_STRIP_EXIF,
            group = ToolboxGroupId.IMAGE,
            icon = OmniBrandIcons.WfStripExif,
            domainCategory = MediaCategory.IMAGE,
            titleProvider = { it.routeC.toolWsScrubTitle },
            descriptionProvider = { it.routeC.toolWsScrubDesc },
            optionsSlot = ToolOptionsSlot.METADATA_SCRUB,
            isInherentlyLossless = true
        ),
        ToolUiDescriptor(
            id = ToolWorkspaceId.WORKFLOW_LIVE_PHOTO,
            group = ToolboxGroupId.IMAGE,
            icon = OmniBrandIcons.WfLivePhoto,
            domainCategory = MediaCategory.IMAGE,
            titleProvider = { it.toolWsLivePhotoTitle },
            descriptionProvider = { it.toolWsLivePhotoDesc },
            isInherentlyLossless = true
        ),

        // ── PDF & DOC (9 pure PDF workflows) ────────────────────────────────────
        ToolUiDescriptor(
            id = ToolWorkspaceId.WORKFLOW_PDF_MERGE,
            group = ToolboxGroupId.PDF_DOC,
            icon = OmniBrandIcons.WfPdfMerge,
            domainCategory = MediaCategory.DOCUMENT,
            titleProvider = { it.toolsWfPdfMergeTitle },
            descriptionProvider = { it.toolsWfPdfMergeSub },
            isInherentlyLossless = true
        ),
        ToolUiDescriptor(
            id = ToolWorkspaceId.WORKFLOW_PDF_SPLIT,
            group = ToolboxGroupId.PDF_DOC,
            icon = OmniBrandIcons.WfPdfSplit,
            domainCategory = MediaCategory.DOCUMENT,
            titleProvider = { it.toolsWfPdfSplitTitle },
            descriptionProvider = { it.toolsWfPdfSplitSub },
            optionsSlot = ToolOptionsSlot.PDF_SPLIT,
            isInherentlyLossless = true
        ),
        ToolUiDescriptor(
            id = ToolWorkspaceId.WORKFLOW_PDF_ORGANIZE,
            group = ToolboxGroupId.PDF_DOC,
            icon = OmniBrandIcons.WfPdfOrganize,
            domainCategory = MediaCategory.DOCUMENT,
            titleProvider = { it.track1.toolWsPdfOrganizeTitle },
            descriptionProvider = { it.track1.toolWsPdfOrganizeDesc },
            optionsSlot = ToolOptionsSlot.PDF_ORGANIZE,
            isInherentlyLossless = true
        ),
        ToolUiDescriptor(
            id = ToolWorkspaceId.WORKFLOW_PDF_PROTECT,
            group = ToolboxGroupId.PDF_DOC,
            icon = OmniBrandIcons.WfPdfProtect,
            domainCategory = MediaCategory.DOCUMENT,
            titleProvider = { it.track1.toolWsPdfProtectTitle },
            descriptionProvider = { it.track1.toolWsPdfProtectDesc },
            optionsSlot = ToolOptionsSlot.PDF_PROTECT,
            isInherentlyLossless = true
        ),
        ToolUiDescriptor(
            id = ToolWorkspaceId.WORKFLOW_PDF_WATERMARK,
            group = ToolboxGroupId.PDF_DOC,
            icon = OmniBrandIcons.WfPdfWatermark,
            domainCategory = MediaCategory.DOCUMENT,
            titleProvider = { it.track1.toolWsPdfWatermarkTitle },
            descriptionProvider = { it.track1.toolWsPdfWatermarkDesc },
            optionsSlot = ToolOptionsSlot.PDF_WATERMARK,
            isInherentlyLossless = true
        ),
        ToolUiDescriptor(
            id = ToolWorkspaceId.WORKFLOW_PDF_PAGE_NUMBER,
            group = ToolboxGroupId.PDF_DOC,
            icon = OmniBrandIcons.WfPdfPageNumber,
            domainCategory = MediaCategory.DOCUMENT,
            titleProvider = { it.mediaExtras.toolWsPdfPageNumTitle },
            descriptionProvider = { it.mediaExtras.toolWsPdfPageNumDesc },
            optionsSlot = ToolOptionsSlot.PDF_PAGE_NUMBER,
            isInherentlyLossless = true
        ),
        ToolUiDescriptor(
            id = ToolWorkspaceId.WORKFLOW_PDF_LONG_IMAGE,
            group = ToolboxGroupId.PDF_DOC,
            icon = OmniBrandIcons.WfPdfLongImage,
            domainCategory = MediaCategory.DOCUMENT,
            titleProvider = { it.toolsWfPdfLongImgTitle },
            descriptionProvider = { it.toolsWfPdfLongImgSub }
        ),
        ToolUiDescriptor(
            id = ToolWorkspaceId.WORKFLOW_PDF_IMAGES,
            group = ToolboxGroupId.PDF_DOC,
            icon = OmniBrandIcons.WfPdfImages,
            domainCategory = MediaCategory.DOCUMENT,
            titleProvider = { it.toolsWfPdfImgTitle },
            descriptionProvider = { it.toolsWfPdfImgSub }
        ),
        ToolUiDescriptor(
            id = ToolWorkspaceId.WORKFLOW_PDF_TEXT,
            group = ToolboxGroupId.PDF_DOC,
            icon = OmniBrandIcons.WfPdfText,
            domainCategory = MediaCategory.DOCUMENT,
            titleProvider = { it.toolsWfPdfTxtTitle },
            descriptionProvider = { it.toolsWfPdfTxtSub }
        ),

        // ── UTILITY (6 workflows) ───────────────────────────────────────────────
        ToolUiDescriptor(
            id = ToolWorkspaceId.WORKFLOW_DOC_SCAN_ENHANCE,
            group = ToolboxGroupId.UTILITY,
            icon = OmniBrandIcons.WfDocScan,
            domainCategory = MediaCategory.DOCUMENT,
            titleProvider = { it.routeB.toolWsScanTitle },
            descriptionProvider = { it.routeB.toolWsScanDesc },
            optionsSlot = ToolOptionsSlot.SCAN_ENHANCE
        ),
        ToolUiDescriptor(
            id = ToolWorkspaceId.WORKFLOW_A4_LAYOUT,
            group = ToolboxGroupId.UTILITY,
            icon = OmniBrandIcons.WfA4Layout,
            domainCategory = MediaCategory.DOCUMENT,
            titleProvider = { it.routeB.toolWsA4Title },
            descriptionProvider = { it.routeB.toolWsA4Desc },
            optionsSlot = ToolOptionsSlot.A4_LAYOUT
        ),
        ToolUiDescriptor(
            id = ToolWorkspaceId.WORKFLOW_PDF_SIGN,
            group = ToolboxGroupId.UTILITY,
            icon = OmniBrandIcons.WfPdfSign,
            domainCategory = MediaCategory.DOCUMENT,
            titleProvider = { it.routeB.toolWsSignTitle },
            descriptionProvider = { it.routeB.toolWsSignDesc },
            optionsSlot = ToolOptionsSlot.PDF_SIGN,
            isInherentlyLossless = true
        ),
        ToolUiDescriptor(
            id = ToolWorkspaceId.WORKFLOW_OCR,
            group = ToolboxGroupId.UTILITY,
            icon = OmniBrandIcons.WfOcr,
            domainCategory = MediaCategory.DOCUMENT,
            titleProvider = { it.ocr.toolWsOcrTitle },
            descriptionProvider = { it.ocr.toolWsOcrDesc },
            optionsSlot = ToolOptionsSlot.OCR
        ),
        ToolUiDescriptor(
            id = ToolWorkspaceId.WORKFLOW_EXTRACT_ARCHIVE,
            group = ToolboxGroupId.UTILITY,
            icon = OmniBrandIcons.WfExtractArchive,
            domainCategory = MediaCategory.ARCHIVE,
            titleProvider = { it.toolsWfExtractArchiveTitle },
            descriptionProvider = { it.toolsWfExtractArchiveSub },
            optionsSlot = ToolOptionsSlot.ARCHIVE_EXTRACT
        ),
        ToolUiDescriptor(
            id = ToolWorkspaceId.WORKFLOW_QR_BARCODE,
            group = ToolboxGroupId.UTILITY,
            icon = OmniBrandIcons.WfQrBarcode,
            domainCategory = MediaCategory.DATA,
            searchKeywords = "QR BARCODE EAN13 CODE128 PDF417 SCAN",
            titleProvider = { it.v140.toolWsQrBarcodeTitle },
            descriptionProvider = { it.v140.toolWsQrBarcodeDesc },
            optionsSlot = ToolOptionsSlot.QR_BARCODE,
            isInherentlyLossless = true
        )
    )

    private val byId: Map<ToolWorkspaceId, ToolUiDescriptor> = all.associateBy { it.id }

    private val byGroup: Map<ToolboxGroupId, List<ToolUiDescriptor>> = all.groupBy { it.group }

    init {
        check(byId.size == all.size) { "Duplicate ToolWorkspaceId detected in ToolUiRegistry" }
    }

    fun descriptorFor(id: ToolWorkspaceId): ToolUiDescriptor = byId.getValue(id)

    fun title(id: ToolWorkspaceId, strings: OmniStrings): String =
        descriptorFor(id).titleProvider(strings)

    fun description(id: ToolWorkspaceId, strings: OmniStrings): String =
        descriptorFor(id).descriptionProvider(strings)

    fun iconFor(id: ToolWorkspaceId): ImageVector = descriptorFor(id).icon

    fun domainCategoryFor(id: ToolWorkspaceId): MediaCategory = descriptorFor(id).domainCategory

    fun categoryDescriptors(): List<ToolUiDescriptor> = byGroup[ToolboxGroupId.FORMATS].orEmpty()

    fun workflowDescriptors(group: ToolboxGroupId): List<ToolUiDescriptor> = byGroup[group].orEmpty()

    fun visibleWorkflowDescriptors(group: ToolboxGroupId): List<ToolUiDescriptor> =
        workflowDescriptors(group).filter { descriptor ->
            AppDistribution.hasOfflineOcr || descriptor.id != ToolWorkspaceId.WORKFLOW_OCR
        }

    fun groupFor(id: ToolWorkspaceId): ToolboxGroupId = descriptorFor(id).group

    /**
     * Resolves the Toolbox workflow tab where pinned recipes for [id] should appear.
     */
    fun recipeGroupFor(id: ToolWorkspaceId): ToolboxGroupId {
        val own = groupFor(id)
        if (own != ToolboxGroupId.FORMATS) return own
        return when (id) {
            ToolWorkspaceId.CATEGORY_AUDIO,
            ToolWorkspaceId.CATEGORY_VIDEO,
            ToolWorkspaceId.CATEGORY_SUBTITLE -> ToolboxGroupId.MEDIA
            ToolWorkspaceId.CATEGORY_IMAGE -> ToolboxGroupId.IMAGE
            ToolWorkspaceId.CATEGORY_ARCHIVE -> ToolboxGroupId.UTILITY
            else -> ToolboxGroupId.PDF_DOC
        }
    }
}
