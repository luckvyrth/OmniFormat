package com.omniformat.app

import com.omniformat.app.data.engine.PdfToolbox
import com.omniformat.app.domain.model.PdfOutlineBookmark
import com.omniformat.app.domain.model.PdfPagePlanItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class V140Stage4FeatureAPdfEditTest {

    private fun resolveProjectFile(relativePath: String): File {
        val candidates = listOf(
            File(relativePath),
            File("app/$relativePath"),
            File("../$relativePath")
        )
        return candidates.firstOrNull { it.exists() }
            ?: error("Could not locate project file '$relativePath' from ${File("").absolutePath}")
    }

    @Test
    fun pagePlan_backwardCompatibleWithLegacySpec() {
        val parsed = PdfToolbox.parsePagePlan("2:90,0:0", totalPages = 3)
        assertEquals(
            listOf(
                PdfPagePlanItem(originalPageIndex = 2, rotationDegrees = 90, sourceDocIndex = 0, isBlank = false),
                PdfPagePlanItem(originalPageIndex = 0, rotationDegrees = 0, sourceDocIndex = 0, isBlank = false)
            ),
            parsed
        )
        assertEquals("2:90,0:0", PdfToolbox.encodePagePlan(parsed))

        val identity = PdfToolbox.parsePagePlan("", totalPages = 3)
        assertEquals(
            listOf(
                PdfPagePlanItem(0, 0, 0, false),
                PdfPagePlanItem(1, 0, 0, false),
                PdfPagePlanItem(2, 0, 0, false)
            ),
            identity
        )
    }

    @Test
    fun pagePlan_blankPagesRoundTripAndNormalizeRotation() {
        val parsed = PdfToolbox.parsePagePlan("B:0,B:90,b:450,B:-90", totalPages = 2)
        assertEquals(
            listOf(
                PdfPagePlanItem(originalPageIndex = -1, rotationDegrees = 0, sourceDocIndex = 0, isBlank = true),
                PdfPagePlanItem(originalPageIndex = -1, rotationDegrees = 90, sourceDocIndex = 0, isBlank = true),
                PdfPagePlanItem(originalPageIndex = -1, rotationDegrees = 90, sourceDocIndex = 0, isBlank = true),
                PdfPagePlanItem(originalPageIndex = -1, rotationDegrees = 270, sourceDocIndex = 0, isBlank = true)
            ),
            parsed
        )
        assertEquals("B:0,B:90,B:90,B:270", PdfToolbox.encodePagePlan(parsed))
    }

    @Test
    fun pagePlan_crossDocumentRoundTripAndMixedSequence() {
        val plan = listOf(
            PdfPagePlanItem(originalPageIndex = 0, rotationDegrees = 0, sourceDocIndex = 0, isBlank = false),
            PdfPagePlanItem(originalPageIndex = -1, rotationDegrees = 90, sourceDocIndex = 0, isBlank = true),
            PdfPagePlanItem(originalPageIndex = 2, rotationDegrees = 180, sourceDocIndex = 1, isBlank = false),
            PdfPagePlanItem(originalPageIndex = 1, rotationDegrees = 270, sourceDocIndex = 2, isBlank = false)
        )
        val encoded = PdfToolbox.encodePagePlan(plan)
        assertEquals("0:0,B:90,D1:2:180,D2:1:270", encoded)

        val decoded = PdfToolbox.parsePagePlan(encoded, docPageCounts = listOf(2, 4, 2))
        assertEquals(plan, decoded)

        // D1:2:180 alone round-trips cleanly
        val singleCrossDoc = PdfToolbox.parsePagePlan("D1:2:180", docPageCounts = listOf(1, 3))
        assertEquals(
            listOf(PdfPagePlanItem(originalPageIndex = 2, rotationDegrees = 180, sourceDocIndex = 1, isBlank = false)),
            singleCrossDoc
        )
        assertEquals("D1:2:180", PdfToolbox.encodePagePlan(singleCrossDoc))

        // D0:1:90 normalizes to legacy 1:90 on re-encode
        val explicitDoc0 = PdfToolbox.parsePagePlan("D0:1:90", totalPages = 3)
        assertEquals(
            listOf(PdfPagePlanItem(originalPageIndex = 1, rotationDegrees = 90, sourceDocIndex = 0, isBlank = false)),
            explicitDoc0
        )
        assertEquals("1:90", PdfToolbox.encodePagePlan(explicitDoc0))
    }

    @Test
    fun pagePlan_malformedAndOutOfBoundsTokensAreSafelyFiltered() {
        val spec = " , :90, B:0:extra, DX:0:0, D-1:0:0, D2:0:0, D1:99:0, D1, -1:0, 99:0, abc:def, D1:1:180, B:0, 0:90"
        val parsed = PdfToolbox.parsePagePlan(spec, docPageCounts = listOf(2, 2))
        assertEquals(
            listOf(
                PdfPagePlanItem(originalPageIndex = 1, rotationDegrees = 180, sourceDocIndex = 1, isBlank = false),
                PdfPagePlanItem(originalPageIndex = -1, rotationDegrees = 0, sourceDocIndex = 0, isBlank = true),
                PdfPagePlanItem(originalPageIndex = 0, rotationDegrees = 90, sourceDocIndex = 0, isBlank = false)
            ),
            parsed
        )
        // Cross-doc token must be dropped when only 1 document exists
        assertTrue(PdfToolbox.parsePagePlan("D1:2:180", totalPages = 5).isEmpty())
        assertTrue(PdfToolbox.parsePagePlan("0:0,B:0", totalPages = 0).isEmpty())
        assertTrue(PdfToolbox.parsePagePlan("0:0", docPageCounts = emptyList()).isEmpty())
    }

    @Test
    fun outlineSpec_roundTripPreservesUnicodeAndSpecialCharacters() {
        val bookmarks = listOf(
            PdfOutlineBookmark(title = "第 1 章 概述", pageIndex = 0),
            PdfOutlineBookmark(title = "Section A | B; C \\ D\\", pageIndex = 2),
            PdfOutlineBookmark(title = "Appendix\nNotes", pageIndex = 4)
        )
        val encoded = PdfToolbox.encodeOutlineSpec(bookmarks)
        val decoded = PdfToolbox.decodeOutlineSpec(encoded, maxPages = 10)
        assertEquals(
            listOf(
                PdfOutlineBookmark(title = "第 1 章 概述", pageIndex = 0),
                PdfOutlineBookmark(title = "Section A | B; C \\ D\\", pageIndex = 2),
                PdfOutlineBookmark(title = "Appendix Notes", pageIndex = 4)
            ),
            decoded
        )
    }

    @Test
    fun outlineSpec_filtersInvalidBlankAndOutOfBoundsEntries() {
        val rawBookmarks = listOf(
            PdfOutlineBookmark(title = "Valid Start", pageIndex = 0),
            PdfOutlineBookmark(title = "   ", pageIndex = 1),
            PdfOutlineBookmark(title = "Negative Page", pageIndex = -1),
            PdfOutlineBookmark(title = "Boundary Last", pageIndex = 2),
            PdfOutlineBookmark(title = "Out Of Bounds", pageIndex = 3)
        )
        val encoded = PdfToolbox.encodeOutlineSpec(rawBookmarks)
        val decodedUnbounded = PdfToolbox.decodeOutlineSpec(encoded)
        assertEquals(
            listOf(
                PdfOutlineBookmark("Valid Start", 0),
                PdfOutlineBookmark("Boundary Last", 2),
                PdfOutlineBookmark("Out Of Bounds", 3)
            ),
            decodedUnbounded
        )
        val decodedBounded = PdfToolbox.decodeOutlineSpec(encoded, maxPages = 3)
        assertEquals(
            listOf(
                PdfOutlineBookmark("Valid Start", 0),
                PdfOutlineBookmark("Boundary Last", 2)
            ),
            decodedBounded
        )
        assertTrue(PdfToolbox.decodeOutlineSpec("", maxPages = 5).isEmpty())
        assertTrue(PdfToolbox.decodeOutlineSpec("0|Hello", maxPages = 0).isEmpty())
        assertTrue(PdfToolbox.decodeOutlineSpec("bad|Title; -2|Neg; 1|   ; noPipe; |EmptyIdx").isEmpty())
    }

    @Test
    fun pdfAdvancedEditPanel_respectsUiCornerIconAndA11yGuards() {
        val src = resolveProjectFile("src/main/java/com/omniformat/app/ui/components/PdfAdvancedEditPanel.kt")
            .readText(Charsets.UTF_8)
        assertFalse(
            "PdfAdvancedEditPanel.kt must not use RoundedCornerShape(",
            src.contains("RoundedCornerShape(")
        )
        assertFalse(
            "PdfAdvancedEditPanel.kt must not use material.icons",
            src.contains("material.icons")
        )
        assertTrue("Expected squircleShape usage", src.contains("squircleShape("))
        assertTrue("Expected omniMinTouchTarget usage", src.contains("omniMinTouchTarget()"))
        assertTrue("Expected omniHeading usage", src.contains("omniHeading()"))
        assertTrue("Expected LocalOmniColors usage", src.contains("LocalOmniColors.current"))
    }
}
