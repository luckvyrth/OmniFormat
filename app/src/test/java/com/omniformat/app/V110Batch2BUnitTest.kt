package com.omniformat.app

import com.omniformat.app.domain.model.ConversionRecipe
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.ToolWorkspaceId
import com.omniformat.app.domain.model.spec
import com.omniformat.app.domain.routing.FormatRouter
import com.omniformat.app.ui.components.resolveQuickShareRecipes
import com.omniformat.app.ui.components.resolveQuickShareTargets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class V110Batch2BUnitTest {

    @Test
    fun quickShareTargets_ranksPracticalTargetsFirstAndNeverInventsInvalidTargets() {
        // 1. PNG image -> JPG / WEBP / PDF prioritized at the top
        val pngAvail = FormatRouter.targetsFor(FileFormat.PNG)
        val pngQuick = resolveQuickShareTargets(listOf(FileFormat.PNG), pngAvail, maxCount = 8)
        assertTrue(pngQuick.size in 4..8)
        assertEquals(FileFormat.JPG, pngQuick.first())
        assertTrue(pngQuick.all { it in pngAvail })

        // 2. PDF document -> DOCX prioritized first
        val pdfAvail = FormatRouter.targetsFor(FileFormat.PDF)
        val pdfQuick = resolveQuickShareTargets(listOf(FileFormat.PDF), pdfAvail, maxCount = 8)
        assertEquals(FileFormat.DOCX, pdfQuick.first())
        assertTrue(pdfQuick.all { it in pdfAvail })

        // 3. MP4 video -> MP3 / GIF / WEBP prioritized near the top (never includes unavailable formats)
        val mp4Avail = FormatRouter.targetsFor(FileFormat.MP4)
        val mp4Quick = resolveQuickShareTargets(listOf(FileFormat.MP4), mp4Avail, maxCount = 8)
        assertEquals(FileFormat.MP3, mp4Quick.first())
        assertTrue(mp4Quick.contains(FileFormat.GIF))
        assertTrue(mp4Quick.all { it in mp4Avail })

        // 4. Exhaustive guardrail across ALL 93 formats: zero duplicates, strictly subset of availableTargets
        for (fmt in FileFormat.entries) {
            val avail = FormatRouter.targetsFor(fmt)
            val quick = resolveQuickShareTargets(listOf(fmt), avail, maxCount = 8)
            assertEquals("Duplicate target for $fmt", quick.size, quick.toSet().size)
            assertTrue("Invalid target leaked for $fmt", quick.all { it in avail })
            assertTrue("Exceeded maxCount for $fmt", quick.size <= 8)
        }
    }

    @Test
    fun quickShareRecipes_filtersStrictlyByCompatibilityMinCountAndPrioritizesCustom() {
        val customImgRecipe = ConversionRecipe(
            id = "custom_gov_200kb",
            name = "Gov 200KB",
            builtInKey = null,
            toolId = ToolWorkspaceId.CATEGORY_IMAGE,
            targetFormat = FileFormat.JPG
        )
        val mergePdfRecipe = ConversionRecipe(
            id = "custom_pdf_merge",
            name = "Merge PDFs",
            builtInKey = null,
            toolId = ToolWorkspaceId.WORKFLOW_PDF_MERGE, // requires minFileCount = 2
            targetFormat = FileFormat.PDF
        )
        val allRecipes = ConversionRecipe.BUILT_IN_PRESETS + listOf(customImgRecipe, mergePdfRecipe)

        // Single PNG -> custom image recipe comes first, plus built-in WeChat & OCR; excludes video/PDF-only recipes
        val forPng = resolveQuickShareRecipes(listOf(FileFormat.PNG), allRecipes, maxCount = 4)
        assertEquals("custom_gov_200kb", forPng.first().id)
        assertTrue(forPng.all { it.toolId.spec().accepts(FileFormat.PNG) })
        assertTrue(forPng.none { it.toolId == ToolWorkspaceId.WORKFLOW_VIDEO_COMPRESS })
        assertTrue(forPng.none { it.toolId == ToolWorkspaceId.WORKFLOW_PDF_WATERMARK })

        // Single PDF -> excludes WORKFLOW_PDF_MERGE (minFileCount=2), includes OCR & Watermark
        val forOnePdf = resolveQuickShareRecipes(listOf(FileFormat.PDF), allRecipes, maxCount = 4)
        assertTrue(forOnePdf.none { it.id == "custom_pdf_merge" })
        assertTrue(forOnePdf.any { it.toolId == ToolWorkspaceId.WORKFLOW_PDF_WATERMARK })

        // Two PDFs -> WORKFLOW_PDF_MERGE is now eligible and prioritized as custom recipe
        val forTwoPdfs = resolveQuickShareRecipes(listOf(FileFormat.PDF, FileFormat.PDF), allRecipes, maxCount = 4)
        assertEquals("custom_pdf_merge", forTwoPdfs.first().id)
    }
}
