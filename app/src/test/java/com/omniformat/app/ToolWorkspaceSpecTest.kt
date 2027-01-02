package com.omniformat.app

import com.omniformat.app.domain.model.AppLanguage
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.ImportedFileItem
import com.omniformat.app.domain.model.ToolCapability
import com.omniformat.app.domain.model.ToolWorkspaceId
import com.omniformat.app.domain.model.spec
import com.omniformat.app.ui.theme.stringsForLanguage
import com.omniformat.app.ui.tools.ToolUiRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolWorkspaceSpecTest {

    @Test
    fun allToolWorkspacesHaveLocalizedTitlesAndValidDefaults() {
        val languages = AppLanguage.entries
        for (tool in ToolWorkspaceId.entries) {
            val spec = tool.spec()
            assertTrue(spec.mimeTypes.isNotEmpty())
            assertTrue(spec.supportedInputs.isNotEmpty())
            val emptyTargets = spec.resolveTargets(emptyList())
            assertTrue(emptyTargets.isNotEmpty())
            spec.defaultTarget?.let { def ->
                assertTrue(def in emptyTargets)
            }
            for (lang in languages) {
                val strings = stringsForLanguage(lang)
                val title = ToolUiRegistry.title(tool, strings)
                val desc = ToolUiRegistry.description(tool, strings)
                assertTrue(title.isNotBlank())
                assertTrue(desc.isNotBlank())
            }
        }
    }

    @Test
    fun toolCapabilityEnumCoversAll23CapabilitiesAndMatchesComputedGetters() {
        assertEquals(25, ToolCapability.entries.size)
        val usedCapabilities = mutableSetOf<ToolCapability>()

        for (tool in ToolWorkspaceId.entries) {
            val spec = tool.spec()
            usedCapabilities.addAll(spec.capabilities)

            assertEquals(spec.has(ToolCapability.IMAGE_REORDERING), spec.supportsImageReordering)
            assertEquals(spec.has(ToolCapability.IMAGE_THUMBNAILS), spec.showImageThumbnails)
            assertEquals(spec.has(ToolCapability.IMAGE_EDIT_OPTIONS), spec.supportsImageEditOptions)
            assertEquals(spec.has(ToolCapability.STITCH_IMAGE), spec.isStitchImageWorkspace)
            assertEquals(spec.has(ToolCapability.IMAGE_WATERMARK), spec.isImageWatermarkWorkspace)
            assertEquals(spec.has(ToolCapability.IMAGE_GRID), spec.isImageGridWorkspace)
            assertEquals(spec.has(ToolCapability.PDF_SPLIT), spec.isPdfSplitWorkspace)
            assertEquals(spec.has(ToolCapability.PDF_ORGANIZE), spec.isPdfOrganizeWorkspace)
            assertEquals(spec.has(ToolCapability.PDF_PROTECT), spec.isPdfProtectWorkspace)
            assertEquals(spec.has(ToolCapability.PDF_WATERMARK), spec.isPdfWatermarkWorkspace)
            assertEquals(spec.has(ToolCapability.PDF_PAGE_NUMBER), spec.isPdfPageNumberWorkspace)
            assertEquals(spec.has(ToolCapability.MEDIA_TRIM), spec.isMediaTrimWorkspace)
            assertEquals(spec.has(ToolCapability.MEDIA_CONCAT), spec.isMediaConcatWorkspace)
            assertEquals(spec.has(ToolCapability.ARCHIVE_PACK), spec.isArchivePackWorkspace)
            assertEquals(spec.has(ToolCapability.ARCHIVE_EXTRACT), spec.isArchiveExtractWorkspace)
            assertEquals(spec.has(ToolCapability.VIDEO_SUBTITLE), spec.isVideoSubtitleWorkspace)
            assertEquals(spec.has(ToolCapability.OCR), spec.isOcrWorkspace)
            assertEquals(spec.has(ToolCapability.SCAN_ENHANCE), spec.isScanEnhanceWorkspace)
            assertEquals(spec.has(ToolCapability.A4_LAYOUT), spec.isA4LayoutWorkspace)
            assertEquals(spec.has(ToolCapability.PDF_SIGN), spec.isPdfSignWorkspace)
            assertEquals(spec.has(ToolCapability.PRIVACY_REDACT), spec.isPrivacyRedactWorkspace)
            assertEquals(spec.has(ToolCapability.METADATA_SCRUB), spec.isMetadataScrubWorkspace)
            assertEquals(spec.has(ToolCapability.FOLDER_IMPORT), spec.supportsFolderImport)
            assertEquals(spec.has(ToolCapability.VIDEO_FRAMES), spec.isVideoFramesWorkspace)
            assertEquals(spec.has(ToolCapability.QR_BARCODE), spec.isQrBarcodeWorkspace)

            assertEquals(tool.name.startsWith("CATEGORY_"), spec.supportsFolderImport)
        }

        assertEquals(
            "Every ToolCapability entry should be assigned to at least one workspace",
            ToolCapability.entries.toSet(),
            usedCapabilities
        )
    }

    @Test
    fun pdfWorkflowsAcceptOnlyPdfAndPreserveFixedTargets() {
        val pdfImages = ToolWorkspaceId.WORKFLOW_PDF_IMAGES.spec()
        assertTrue(pdfImages.accepts(FileFormat.PDF))
        assertFalse(pdfImages.accepts(FileFormat.JPG))
        assertEquals(
            listOf(FileFormat.PNG, FileFormat.JPG, FileFormat.WEBP, FileFormat.BMP, FileFormat.ICO, FileFormat.TIFF),
            pdfImages.resolveTargets(emptyList())
        )

        val pdfText = ToolWorkspaceId.WORKFLOW_PDF_TEXT.spec()
        assertTrue(pdfText.accepts(FileFormat.PDF))
        assertFalse(pdfText.accepts(FileFormat.MARKDOWN))
        assertEquals(listOf(FileFormat.TXT, FileFormat.MARKDOWN, FileFormat.HTML), pdfText.resolveTargets(emptyList()))
    }

    @Test
    fun multiImageWorkflowsEnableImageReorderingOnly() {
        val expectedReordering = setOf(
            ToolWorkspaceId.WORKFLOW_MERGE_PDF,
            ToolWorkspaceId.WORKFLOW_STITCH_IMAGE,
            ToolWorkspaceId.WORKFLOW_PDF_MERGE,
            ToolWorkspaceId.WORKFLOW_OCR,
            ToolWorkspaceId.WORKFLOW_DOC_SCAN_ENHANCE,
            ToolWorkspaceId.WORKFLOW_A4_LAYOUT,
            ToolWorkspaceId.WORKFLOW_MEDIA_CONCAT
        )
        expectedReordering.forEach { assertTrue(it.spec().supportsImageReordering) }
        for (tool in ToolWorkspaceId.entries) {
            if (tool !in expectedReordering) {
                assertFalse(tool.spec().supportsImageReordering)
            }
        }
    }

    @Test
    fun documentCategoryWorkspaceComputesDynamicIntersection() {
        val docSpec = ToolWorkspaceId.CATEGORY_DOCUMENT.spec()
        val mdItem = ImportedFileItem("1", "a.md", FileFormat.MARKDOWN, 100L, "100 B")
        val txtItem = ImportedFileItem("2", "b.txt", FileFormat.TXT, 100L, "100 B")
        val pdfItem = ImportedFileItem("3", "c.pdf", FileFormat.PDF, 100L, "100 B")

        assertEquals(
            listOf(
                FileFormat.HTML, FileFormat.PDF, FileFormat.TXT, FileFormat.DOCX, FileFormat.EPUB,
                FileFormat.CBZ, FileFormat.PNG, FileFormat.JPG, FileFormat.WEBP, FileFormat.BMP, FileFormat.ICO, FileFormat.TIFF
            ),
            docSpec.resolveTargets(listOf(mdItem))
        )
        assertEquals(
            listOf(
                FileFormat.HTML, FileFormat.PDF, FileFormat.DOCX, FileFormat.EPUB,
                FileFormat.CBZ, FileFormat.PNG, FileFormat.JPG, FileFormat.WEBP, FileFormat.BMP, FileFormat.ICO, FileFormat.TIFF
            ),
            docSpec.resolveTargets(listOf(mdItem, txtItem))
        )
        // Markdown + PDF share HTML, PDF, TXT and multi-hop DOCX, EPUB, CBZ, image targets
        assertEquals(
            listOf(
                FileFormat.HTML, FileFormat.PDF, FileFormat.TXT, FileFormat.DOCX, FileFormat.EPUB,
                FileFormat.CBZ, FileFormat.PNG, FileFormat.JPG, FileFormat.WEBP, FileFormat.BMP, FileFormat.ICO, FileFormat.TIFF
            ),
            docSpec.resolveTargets(listOf(mdItem, pdfItem))
        )
        // TXT + PDF share HTML, PDF and multi-hop DOCX, EPUB, CBZ, image targets
        assertEquals(
            listOf(
                FileFormat.HTML, FileFormat.PDF, FileFormat.DOCX, FileFormat.EPUB,
                FileFormat.CBZ, FileFormat.PNG, FileFormat.JPG, FileFormat.WEBP, FileFormat.BMP, FileFormat.ICO, FileFormat.TIFF
            ),
            docSpec.resolveTargets(listOf(txtItem, pdfItem))
        )
    }
}
