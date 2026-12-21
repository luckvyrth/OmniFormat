package com.omniformat.app

import com.omniformat.app.data.engine.DocumentImageMath
import com.omniformat.app.data.history.RecipeRepository
import com.omniformat.app.domain.model.A4LayoutMode
import com.omniformat.app.domain.model.A4MarginPreset
import com.omniformat.app.domain.model.AppLanguage
import com.omniformat.app.domain.model.ConversionRecipe
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.PdfSignDateFormat
import com.omniformat.app.domain.model.PdfSignPageScope
import com.omniformat.app.domain.model.PerspectiveQuad
import com.omniformat.app.domain.model.ScanEnhanceMode
import com.omniformat.app.domain.model.ToolWorkspaceId
import com.omniformat.app.domain.model.spec
import com.omniformat.app.ui.theme.stringsForLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class RouteBDocSuiteUnitTest {

    private fun rgb(r: Int, g: Int, b: Int): Int =
        (0xFF shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)

    @Test
    fun scanEnhanceBw_removesShadowGradientAndKeepsDarkInkCrisp() {
        val w = 160
        val h = 100
        val pixels = IntArray(w * h)
        // Simulate phone photo with heavy shadow on left (luma ~115) brightening to right (luma ~210)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val bg = 115 + (95 * x) / (w - 1)
                pixels[y * w + x] = rgb(bg, bg, bg)
            }
        }
        // Draw dark text bar inside the heavily shadowed left region
        for (y in 42..50) {
            for (x in 24..64) {
                pixels[y * w + x] = rgb(24, 24, 26)
            }
        }

        DocumentImageMath.enhancePixelsInPlace(
            pixels = pixels,
            width = w,
            height = h,
            mode = ScanEnhanceMode.BW_DOCUMENT,
            contrastBoost = 1.0f
        )

        val shadowBgAfter = pixels[15 * w + 20] and 0xFF
        val brightBgAfter = pixels[15 * w + 140] and 0xFF
        val inkAfter = pixels[46 * w + 40] and 0xFF

        assertTrue("Shadowed paper should lift to crisp white (>=245), got $shadowBgAfter", shadowBgAfter >= 245)
        assertTrue("Bright paper should lift to pure white (>=250), got $brightBgAfter", brightBgAfter >= 250)
        assertTrue("Dark ink inside shadow should remain dark (<=45), got $inkAfter", inkAfter <= 45)
    }

    @Test
    fun scanEnhanceColor_preservesRedStampWhileWhiteningGrayPaper() {
        val w = 140
        val h = 90
        val pixels = IntArray(w * h) { rgb(152, 154, 158) } // dingy gray phone paper
        // Red official stamp patch
        for (y in 34..56) {
            for (x in 55..85) {
                pixels[y * w + x] = rgb(165, 28, 28)
            }
        }

        DocumentImageMath.enhancePixelsInPlace(
            pixels = pixels,
            width = w,
            height = h,
            mode = ScanEnhanceMode.COLOR_ENHANCED,
            contrastBoost = 1.0f
        )

        val paper = pixels[10 * w + 10]
        val pr = (paper ushr 16) and 0xFF
        val pg = (paper ushr 8) and 0xFF
        val pb = paper and 0xFF
        assertTrue("Gray paper should turn pure white, got ($pr,$pg,$pb)", pr >= 248 && pg >= 248 && pb >= 248)

        val stamp = pixels[45 * w + 70]
        val sr = (stamp ushr 16) and 0xFF
        val sg = (stamp ushr 8) and 0xFF
        val sb = stamp and 0xFF
        assertTrue("Red stamp should keep strong red channel & chroma, got ($sr,$sg,$sb)", sr >= 180 && (sr - sg) >= 120 && (sr - sb) >= 120)
    }

    @Test
    fun signatureCutout_stripsShadowedPaperAndCropsTightlyKeepingInkAndRedSeal() {
        val w = 200
        val h = 120
        val pixels = IntArray(w * h) { idx ->
            val x = idx % w
            val bg = 170 + (60 * x) / (w - 1)
            rgb(bg, bg, bg)
        }
        // Dark ink stroke in center-left + red seal mark in center-right
        for (y in 50..56) {
            for (x in 60..105) {
                pixels[y * w + x] = rgb(22, 22, 24)
            }
        }
        for (y in 45..68) {
            for (x in 118..136) {
                pixels[y * w + x] = rgb(190, 30, 30)
            }
        }

        val cutout = DocumentImageMath.cutoutSignaturePixels(pixels, w, h)
        assertNotNull("Valid ink + seal signature should produce cutout", cutout)
        val result = cutout!!
        assertTrue("Cutout width should be tightly cropped (<130), got ${result.width}", result.width in 75..120)
        assertTrue("Cutout height should be tightly cropped (<70), got ${result.height}", result.height in 25..60)

        val cornerAlpha = (result.pixels[0] ushr 24) and 0xFF
        assertEquals("Paper background corner must be fully transparent", 0, cornerAlpha)

        val opaqueCount = result.pixels.count { ((it ushr 24) and 0xFF) >= 200 }
        assertTrue("Ink + red seal pixels must remain opaque, count=$opaqueCount", opaqueCount >= 400)
    }

    @Test
    fun signatureCutout_blankWhitePaperReturnsNull() {
        val w = 120
        val h = 80
        val blankPaper = IntArray(w * h) { rgb(246, 246, 248) }
        val cutout = DocumentImageMath.cutoutSignaturePixels(blankPaper, w, h)
        assertNull("Blank white paper without ink must return null", cutout)
    }

    @Test
    fun perspectiveWarp_flattensTiltedTrapezoidAndMapsQuadAccurately() {
        val w = 200
        val h = 200
        // Dark table background with a bright white paper trapezoid inside (tl=0.2,0.15; tr=0.8,0.15; br=0.9,0.85; bl=0.1,0.85)
        val quad = PerspectiveQuad(
            tlX = 0.20f, tlY = 0.15f,
            trX = 0.80f, trY = 0.15f,
            brX = 0.90f, brY = 0.85f,
            blX = 0.10f, blY = 0.85f
        )
        assertFalse(quad.isIdentity)
        val encoded = quad.encode()
        val decoded = PerspectiveQuad.decode(encoded)
        assertEquals(quad.tlX, decoded.tlX, 0.001f)
        assertEquals(quad.brY, decoded.brY, 0.001f)
        assertEquals(PerspectiveQuad.FULL, PerspectiveQuad.decode(""))

        val src = IntArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            val ny = y.toFloat() / h
            if (ny in 0.15f..0.85f) {
                val t = (ny - 0.15f) / 0.70f
                val leftX = (0.20f + (0.10f - 0.20f) * t) * w
                val rightX = (0.80f + (0.90f - 0.80f) * t) * w
                if (x >= leftX && x <= rightX) rgb(245, 245, 245) else rgb(30, 30, 30)
            } else {
                rgb(30, 30, 30)
            }
        }

        val warped = DocumentImageMath.warpPerspectivePixels(src, w, h, quad, maxOutputSide = 200)
        assertTrue("Warped output width should be >= 60, got ${warped.width}", warped.width >= 60)
        assertTrue("Warped output height should be >= 60, got ${warped.height}", warped.height >= 60)
        // All 4 interior corners (offset slightly inside) should now be bright white paper, not dark table!
        val pad = 4
        val sampleCoords = listOf(
            pad to pad,
            (warped.width - 1 - pad) to pad,
            pad to (warped.height - 1 - pad),
            (warped.width - 1 - pad) to (warped.height - 1 - pad),
            (warped.width / 2) to (warped.height / 2)
        )
        sampleCoords.forEach { (sx, sy) ->
            val lum = warped.pixels[sy * warped.width + sx] and 0xFF
            assertTrue("Warped interior pixel ($sx,$sy) should be paper white (>=220), got $lum", lum >= 220)
        }
    }

    @Test
    fun a4MarginPresetsAndDateFormats_workCorrectly() {
        val compact = DocumentImageMath.computeA4PageLayout(A4LayoutMode.INVOICE_2UP, A4MarginPreset.COMPACT)
        val standard = DocumentImageMath.computeA4PageLayout(A4LayoutMode.INVOICE_2UP, A4MarginPreset.STANDARD)
        val wide = DocumentImageMath.computeA4PageLayout(A4LayoutMode.INVOICE_2UP, A4MarginPreset.WIDE)
        assertTrue("Compact slots must be wider than standard", compact.slots[0].width > standard.slots[0].width)
        assertTrue("Standard slots must be wider than wide", standard.slots[0].width > wide.slots[0].width)

        // ID Card 1:1 must ALWAYS stay exact physical ISO size regardless of margin preset
        val idWide = DocumentImageMath.computeA4PageLayout(A4LayoutMode.ID_CARD_1TO1, A4MarginPreset.WIDE)
        assertEquals(242.65f, idWide.slots[0].width, 0.05f)
        assertEquals(153.07f, idWide.slots[0].height, 0.05f)

        assertEquals("", PdfSignDateFormat.NONE.formatDate(1766102400000L))
        assertTrue(PdfSignDateFormat.ISO_DASH.formatDate(1766102400000L).matches(Regex("\\d{4}-\\d{2}-\\d{2}")))
        assertTrue(PdfSignDateFormat.SLASH.formatDate(1766102400000L).matches(Regex("\\d{4}/\\d{2}/\\d{2}")))
        assertTrue(PdfSignDateFormat.CJK.formatDate(1766102400000L).contains("年"))
    }

    @Test
    fun a4LayoutGeometry_matchesExactIsoPaperAndIdCardMillimeters() {
        // 1. ID Card 1:1 -> Portrait A4, exact ISO/IEC 7810 ID-1 (85.6 × 54.0 mm)
        val idSpec = DocumentImageMath.computeA4PageLayout(A4LayoutMode.ID_CARD_1TO1)
        assertEquals(595.28f, idSpec.pageWidthPt, 0.05f)
        assertEquals(841.89f, idSpec.pageHeightPt, 0.05f)
        assertEquals(2, idSpec.slotsPerPage)
        assertTrue(idSpec.autoRotatePortraitToLandscape)
        idSpec.slots.forEach { slot ->
            assertEquals(242.65f, slot.width, 0.05f)
            assertEquals(153.07f, slot.height, 0.05f)
            // Centered horizontally
            assertEquals((idSpec.pageWidthPt - slot.width) * 0.5f, slot.left, 0.05f)
        }
        // Top slot strictly above bottom slot
        assertTrue(idSpec.slots[0].bottom > idSpec.slots[1].bottom + idSpec.slots[1].height)

        // 2. Invoice 2-up -> Portrait A4, 2 non-overlapping halves + horizontal midpoint cut line
        val inv2 = DocumentImageMath.computeA4PageLayout(A4LayoutMode.INVOICE_2UP)
        assertEquals(2, inv2.slotsPerPage)
        assertEquals(1, inv2.cutLines.size)
        assertTrue(abs(inv2.cutLines.first().y1 - inv2.pageHeightPt * 0.5f) < 0.1f)

        // 3. Invoice 4-up -> Landscape A4, 4 non-overlapping 2×2 slots + cross cut lines
        val inv4 = DocumentImageMath.computeA4PageLayout(A4LayoutMode.INVOICE_4UP)
        assertEquals(841.89f, inv4.pageWidthPt, 0.05f)
        assertEquals(595.28f, inv4.pageHeightPt, 0.05f)
        assertEquals(4, inv4.slotsPerPage)
        assertEquals(2, inv4.cutLines.size)

        // 4. Photo 2×2 -> Portrait A4, 4 slots
        val grid = DocumentImageMath.computeA4PageLayout(A4LayoutMode.PHOTO_GRID_2X2)
        assertEquals(595.28f, grid.pageWidthPt, 0.05f)
        assertEquals(841.89f, grid.pageHeightPt, 0.05f)
        assertEquals(4, grid.slotsPerPage)
    }

    @Test
    fun routeBWorkspaceSpecs_andAll5Languages_areComplete() {
        val scanSpec = ToolWorkspaceId.WORKFLOW_DOC_SCAN_ENHANCE.spec()
        assertTrue(scanSpec.isScanEnhanceWorkspace)
        assertTrue(scanSpec.accepts(FileFormat.JPG))
        assertTrue(scanSpec.accepts(FileFormat.PDF))

        val a4Spec = ToolWorkspaceId.WORKFLOW_A4_LAYOUT.spec()
        assertTrue(a4Spec.isA4LayoutWorkspace)
        assertTrue(a4Spec.accepts(FileFormat.PDF))
        assertTrue(a4Spec.accepts(FileFormat.OFD))
        assertTrue(a4Spec.accepts(FileFormat.PNG))

        val signSpec = ToolWorkspaceId.WORKFLOW_PDF_SIGN.spec()
        assertTrue(signSpec.isPdfSignWorkspace)
        assertTrue(signSpec.accepts(FileFormat.PDF))
        assertFalse(signSpec.accepts(FileFormat.JPG))

        val recipe = ConversionRecipe(
            id = "custom_a4_id",
            name = "身份证复印件",
            toolId = ToolWorkspaceId.WORKFLOW_A4_LAYOUT,
            targetFormat = FileFormat.PDF,
            scanEnhanceMode = ScanEnhanceMode.COLOR_ENHANCED,
            scanContrastBoost = 1.15f,
            a4LayoutMode = A4LayoutMode.ID_CARD_1TO1,
            a4ShowCutLines = false,
            a4WatermarkText = "仅用于办理开户",
            pdfSignPageScope = PdfSignPageScope.LAST_PAGE,
            pdfSignWidthRatio = 0.34f
        )
        assertEquals(A4LayoutMode.ID_CARD_1TO1, recipe.a4LayoutMode)
        assertEquals(ScanEnhanceMode.COLOR_ENHANCED, recipe.scanEnhanceMode)
        assertEquals(PdfSignPageScope.LAST_PAGE, recipe.pdfSignPageScope)

        AppLanguage.entries.forEach { lang ->
            val rb = stringsForLanguage(lang).routeB
            assertTrue("Scan title blank for $lang", rb.toolWsScanTitle.isNotBlank())
            assertTrue("A4 title blank for $lang", rb.toolWsA4Title.isNotBlank())
            assertTrue("Sign title blank for $lang", rb.toolWsSignTitle.isNotBlank())
            assertTrue(rb.scanAction("PDF", 2).isNotBlank())
            assertTrue(rb.a4Action("PDF", 4).isNotBlank())
            assertTrue(rb.signPageIndicator(1, 3).isNotBlank())
            assertTrue(rb.scanPreviewPerspective.isNotBlank())
            assertTrue(rb.a4MarginCompact.isNotBlank())
            assertTrue(rb.a4PreviewPageBadge(1, 2).isNotBlank())
            assertTrue(rb.signSavedLibraryLabel.isNotBlank())
            assertTrue(rb.signDateStampLabel.isNotBlank())
        }
    }
}
