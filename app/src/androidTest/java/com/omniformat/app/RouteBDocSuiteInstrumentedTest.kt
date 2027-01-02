package com.omniformat.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.omniformat.app.data.engine.DocumentConverter
import com.omniformat.app.data.engine.DocumentImageMath
import com.omniformat.app.data.engine.DocumentSuiteEngine
import com.omniformat.app.data.engine.ImageConverter
import com.omniformat.app.data.engine.OfficeDocumentEngine
import com.omniformat.app.data.engine.OfflineOcrEngine
import com.omniformat.app.data.engine.PdfToolbox
import com.omniformat.app.data.engine.SpecializedDocumentEngine
import com.omniformat.app.data.history.SavedSignatureRepository
import com.omniformat.app.domain.model.A4LayoutMode
import com.omniformat.app.domain.model.A4MarginPreset
import com.omniformat.app.domain.model.AppDistribution
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.OcrScript
import com.omniformat.app.domain.model.PdfSignDateFormat
import com.omniformat.app.domain.model.PdfSignPageScope
import com.omniformat.app.domain.model.PerspectiveQuad
import com.omniformat.app.domain.model.QualityPreset
import com.omniformat.app.domain.model.ScanEnhanceMode
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class RouteBDocSuiteInstrumentedTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var workDir: File
    private lateinit var suiteEngine: DocumentSuiteEngine
    private lateinit var pdfToolbox: PdfToolbox

    @Before
    fun setUp() {
        PDFBoxResourceLoader.init(context.applicationContext)
        workDir = File(context.cacheDir, "routeb_test_${UUID.randomUUID()}").apply { mkdirs() }
        val ocrEngine = OfflineOcrEngine(context, ImageConverter())
        val docConverter = DocumentConverter(context, ocrEngine)
        val office = OfficeDocumentEngine(docConverter)
        val specEngine = SpecializedDocumentEngine(docConverter, office)
        suiteEngine = DocumentSuiteEngine(context, specEngine, ocrEngine)
        pdfToolbox = PdfToolbox(context)
    }

    private fun createShadowedDocPhoto(name: String, textLines: List<String>, addRedStamp: Boolean = false): File {
        val bmp = Bitmap.createBitmap(1200, 820, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        // Heavy uneven shadow gradient simulating dim phone photo of paper
        val bgPaint = Paint().apply {
            shader = LinearGradient(
                0f, 0f, 1200f, 820f,
                Color.rgb(122, 124, 130),
                Color.rgb(208, 206, 200),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, 1200f, 820f, bgPaint)
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(24, 24, 28)
            textSize = 48f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        var y = 150f
        textLines.forEach { line ->
            canvas.drawText(line, 90f, y, textPaint)
            y += 120f
        }
        if (addRedStamp) {
            val stampPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(188, 28, 28)
                style = Paint.Style.STROKE
                strokeWidth = 12f
            }
            canvas.drawCircle(960f, 580f, 90f, stampPaint)
            stampPaint.style = Paint.Style.FILL
            canvas.drawCircle(960f, 580f, 34f, stampPaint)
        }
        val out = File(workDir, name)
        out.outputStream().buffered().use { bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        bmp.recycle()
        return out
    }

    private fun createSimplePdf(name: String, pageCount: Int, rotation: Int = 0): File {
        val out = File(workDir, name)
        PDDocument().use { doc ->
            for (i in 1..pageCount) {
                val page = PDPage(PDRectangle.A4)
                page.rotation = rotation
                doc.addPage(page)
                PDPageContentStream(doc, page).use { cs ->
                    cs.beginText()
                    cs.setFont(PDType1Font.HELVETICA_BOLD, 18f)
                    cs.newLineAtOffset(72f, 720f)
                    cs.showText("OmniFormat Route B Sample Page $i")
                    cs.endText()
                }
            }
            doc.save(out)
        }
        return out
    }

    @Test
    fun scanEnhance_removesShadowAndBuildsSearchableTwoLayerOcrPdf() = runBlocking {
        Assume.assumeTrue("Requires full flavor with offline OCR", AppDistribution.hasOfflineOcr)
        val shadowed = createShadowedDocPhoto(
            "shadow_contract.jpg",
            listOf("OmniFormat Scan Enhance", "Offline Document 2026", "Pure White Background")
        )
        val outPdf = File(workDir, "enhanced_searchable.pdf")

        suiteEngine.runScanEnhance(
            sources = listOf(shadowed to FileFormat.JPG),
            targetFormat = FileFormat.PDF,
            mode = ScanEnhanceMode.BW_DOCUMENT,
            contrastBoost = 1.0f,
            quality = QualityPreset.RECOMMENDED,
            enableSearchableOcr = true,
            ocrScript = OcrScript.CHINESE,
            outputFile = outPdf,
            onProgress = {}
        )

        assertTrue("Searchable scan PDF must exist", outPdf.exists() && outPdf.length() > 4000L)
        PDDocument.load(outPdf).use { doc ->
            assertEquals(1, doc.numberOfPages)
            val extracted = PDFTextStripper().getText(doc)
            assertTrue("Embedded OCR layer should contain recognized text, got: $extracted", extracted.contains("2026") || extracted.contains("Scan"))
        }
        // Verify rendered page top-left margin is now pure white (shadow removed!)
        ParcelFileDescriptor.open(outPdf, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            PdfRenderer(pfd).use { r ->
                r.openPage(0).use { p ->
                    val bmp = Bitmap.createBitmap(400, 300, Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(Color.WHITE)
                    p.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    val pixel = bmp.getPixel(30, 30)
                    val lum = (Color.red(pixel) + Color.green(pixel) + Color.blue(pixel)) / 3
                    bmp.recycle()
                    assertTrue("Shadowed top-left paper should be crisp white (>=240), got $lum", lum >= 240)
                }
            }
        }
    }

    @Test
    fun a4Layout_composesIdCard1To1And4UpMultiPageInvoices() = runBlocking {
        // 1. Portrait ID card front + back -> auto-rotated onto 1 portrait A4 sheet with watermark
        val portraitFront = Bitmap.createBitmap(360, 560, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(210, 232, 248)) }
        val portraitBack = Bitmap.createBitmap(360, 560, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(220, 240, 224)) }
        val frontFile = File(workDir, "id_front.jpg").apply { outputStream().use { portraitFront.compress(Bitmap.CompressFormat.JPEG, 90, it) } }
        val backFile = File(workDir, "id_back.jpg").apply { outputStream().use { portraitBack.compress(Bitmap.CompressFormat.JPEG, 90, it) } }
        portraitFront.recycle(); portraitBack.recycle()

        val idOut = File(workDir, "id_a4.pdf")
        suiteEngine.runA4Layout(
            sources = listOf(frontFile to FileFormat.JPG, backFile to FileFormat.JPG),
            targetFormat = FileFormat.PDF,
            mode = A4LayoutMode.ID_CARD_1TO1,
            showCutLines = true,
            watermarkText = "仅用于办理业务",
            quality = QualityPreset.RECOMMENDED,
            outputFile = idOut,
            onProgress = {}
        )
        assertTrue(idOut.exists() && idOut.length() > 3000L)
        PDDocument.load(idOut).use { doc ->
            assertEquals(1, doc.numberOfPages)
            val box = doc.getPage(0).mediaBox
            assertEquals(DocumentImageMath.A4_SHORT_PT, box.width, 0.5f)
            assertEquals(DocumentImageMath.A4_LONG_PT, box.height, 0.5f)
        }

        // 2. 5 PDF invoice pages -> 2 landscape A4 sheets under INVOICE_4UP
        val invoicesPdf = createSimplePdf("five_invoices.pdf", pageCount = 5)
        val invOut = File(workDir, "invoices_4up.pdf")
        suiteEngine.runA4Layout(
            sources = listOf(invoicesPdf to FileFormat.PDF),
            targetFormat = FileFormat.PDF,
            mode = A4LayoutMode.INVOICE_4UP,
            showCutLines = true,
            watermarkText = "",
            quality = QualityPreset.RECOMMENDED,
            outputFile = invOut,
            onProgress = {}
        )
        assertTrue(invOut.exists() && invOut.length() > 3000L)
        PDDocument.load(invOut).use { doc ->
            assertEquals(2, doc.numberOfPages)
            val box = doc.getPage(0).mediaBox
            assertEquals(DocumentImageMath.A4_LONG_PT, box.width, 0.5f)
            assertEquals(DocumentImageMath.A4_SHORT_PT, box.height, 0.5f)
        }
    }

    @Test
    fun pdfSign_photoCutoutAndLosslessVectorStampingAcrossRotatedPages() = runBlocking {
        // 1. Extract transparent signature from a shadowed photo with a red seal
        val rawPhoto = createShadowedDocPhoto("sig_photo.jpg", listOf("Zhang San"), addRedStamp = true)
        val rawBmp = suiteEngine.decodePreviewBitmap(rawPhoto, FileFormat.JPG, maxSidePx = 900)!!
        val cutoutBmp = suiteEngine.extractTransparentSignatureBitmap(rawBmp)!!
        rawBmp.recycle()

        val sigPng = File(workDir, "sig_cutout.png")
        sigPng.outputStream().buffered().use { cutoutBmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val topCornerAlpha = Color.alpha(cutoutBmp.getPixel(0, 0))
        cutoutBmp.recycle()
        assertEquals("Background corner of extracted signature must be transparent", 0, topCornerAlpha)

        // Verify SavedSignatureRepository save -> list -> delete roundtrip
        val sigRepo = SavedSignatureRepository(context)
        val savedItem = sigRepo.saveSignatureFromFile(sigPng)
        org.junit.Assert.assertNotNull("Saved signature should persist into filesDir/saved_signatures", savedItem)
        assertTrue("Persisted signature file must exist", File(savedItem!!.path).exists())
        assertTrue("Repository list should contain newly saved signature", sigRepo.signatures.value.any { it.id == savedItem.id })

        // 2. Stamp onto a 2-page PDF (page 1 upright 0°, page 2 rotated 90°) with CJK Date Stamp!
        val srcPdf = createSimplePdf("contract_rot90.pdf", pageCount = 2, rotation = 0)
        // Rotate only page 2 to 90° while keeping page 1 upright so we verify both orientations!
        PDDocument.load(srcPdf).use { doc ->
            doc.getPage(1).rotation = 90
            doc.save(srcPdf)
        }
        val signedPdf = File(workDir, "contract_signed.pdf")
        pdfToolbox.signPdf(
            sourceFile = srcPdf,
            signatureImageFile = File(savedItem.path),
            pageIndex = 1,
            scope = PdfSignPageScope.LAST_PAGE,
            centerXRatio = 0.75f,
            centerYRatio = 0.80f,
            widthRatio = 0.28f,
            dateText = "2026年12月19日",
            outputFile = signedPdf,
            onProgress = {}
        )
        sigRepo.deleteSignature(savedItem.id)
        org.junit.Assert.assertFalse("Deleted signature file should be removed", File(savedItem.path).exists())

        assertTrue(signedPdf.exists() && signedPdf.length() > srcPdf.length())
        PDDocument.load(signedPdf).use { doc ->
            assertEquals(2, doc.numberOfPages)
            // Original vector text must remain 100% extractable (lossless overlay!)
            val text = PDFTextStripper().getText(doc)
            val compactText = text.replace(Regex("\\s+"), "")
            assertTrue("Original PDF page 1 text must remain intact, got: $text", text.contains("Sample Page 1"))
            assertTrue("Original PDF page 2 text must remain intact, got: $text", compactText.contains("Page2") || compactText.contains("2egaP"))
            // Page 2 must have an embedded image XObject, Page 1 should not
            assertEquals(0, doc.getPage(0).resources.xObjectNames.count())
            assertTrue("Signed page 2 must contain signature XObject", doc.getPage(1).resources.xObjectNames.count() >= 1)
        }
    }

    @Test
    fun scanEnhance_perspectiveQuadFlattensAndEnhances() = runBlocking {
        val shadowed = createShadowedDocPhoto(
            "tilted_doc.jpg",
            listOf("Perspective Flattened 2026")
        )
        val outPng = File(workDir, "warped_scan.png")
        suiteEngine.runScanEnhance(
            sources = listOf(shadowed to FileFormat.JPG),
            targetFormat = FileFormat.PNG,
            mode = ScanEnhanceMode.COLOR_ENHANCED,
            contrastBoost = 1.05f,
            perspectiveQuad = PerspectiveQuad(
                tlX = 0.08f, tlY = 0.08f,
                trX = 0.92f, trY = 0.06f,
                brX = 0.94f, brY = 0.92f,
                blX = 0.06f, blY = 0.94f
            ),
            quality = QualityPreset.RECOMMENDED,
            enableSearchableOcr = false,
            ocrScript = OcrScript.CHINESE,
            outputFile = outPng,
            onProgress = {}
        )
        assertTrue("Perspective-flattened PNG must exist", outPng.exists() && outPng.length() > 3000L)
    }

    @Test
    fun routeBRecipe_jsonSerializationRoundtripPreservesAllSettings() {
        val recipe = com.omniformat.app.domain.model.ConversionRecipe(
            id = "custom_a4_id",
            name = "身份证复印件",
            toolId = com.omniformat.app.domain.model.ToolWorkspaceId.WORKFLOW_A4_LAYOUT,
            targetFormat = FileFormat.PDF,
            scanEnhanceMode = ScanEnhanceMode.COLOR_ENHANCED,
            scanContrastBoost = 1.15f,
            a4LayoutMode = A4LayoutMode.ID_CARD_1TO1,
            a4MarginPreset = A4MarginPreset.COMPACT,
            a4ShowCutLines = false,
            a4WatermarkText = "仅用于办理开户",
            pdfSignPageScope = PdfSignPageScope.LAST_PAGE,
            pdfSignDateFormat = PdfSignDateFormat.CJK,
            pdfSignWidthRatio = 0.34f
        )
        val restored = com.omniformat.app.data.history.RecipeRepository.fromJson(
            com.omniformat.app.data.history.RecipeRepository.toJson(recipe)
        )
        org.junit.Assert.assertNotNull(restored)
        assertEquals(ScanEnhanceMode.COLOR_ENHANCED, restored!!.scanEnhanceMode)
        assertEquals(1.15f, restored.scanContrastBoost, 0.001f)
        assertEquals(A4LayoutMode.ID_CARD_1TO1, restored.a4LayoutMode)
        assertEquals(A4MarginPreset.COMPACT, restored.a4MarginPreset)
        org.junit.Assert.assertFalse(restored.a4ShowCutLines)
        assertEquals("仅用于办理开户", restored.a4WatermarkText)
        assertEquals(PdfSignPageScope.LAST_PAGE, restored.pdfSignPageScope)
        assertEquals(PdfSignDateFormat.CJK, restored.pdfSignDateFormat)
        assertEquals(0.34f, restored.pdfSignWidthRatio, 0.001f)
    }
}
