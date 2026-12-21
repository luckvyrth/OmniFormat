package com.omniformat.app

import android.graphics.Typeface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.omniformat.app.data.engine.FontConverter
import com.omniformat.app.data.engine.PdfToolbox
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.QualityPreset
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Track 3 Android 16 instrumented tests:
 * 1. Real system font (`/system/fonts/Roboto-Regular.ttf`) -> WOFF2 -> TTF round-trip + Android `Typeface.createFromFile` validation
 * 2. PDF AES-128 encryption & decryption regression test confirming BouncyCastle PQC resource exclusion preserves full crypto support
 */
@RunWith(AndroidJUnit4::class)
class Track3Woff2AndCryptoInstrumentedTest {

    private val context by lazy { InstrumentationRegistry.getInstrumentation().targetContext }

    @Test
    fun t1_realAndroidSystemFontTtfToWoff2ToTtfRoundTripLoadsInSkia(): Unit = runBlocking {
        val workDir = File(context.cacheDir, "track3_woff2_test").apply {
            deleteRecursively()
            mkdirs()
        }
        val candidates = listOf(
            File("/system/fonts/Roboto-Regular.ttf"),
            File("/system/fonts/DroidSans.ttf"),
            File("/system/fonts/NotoSerif-Regular.ttf")
        )
        val systemTtf = candidates.firstOrNull { it.exists() && it.canRead() && it.length() > 10_000L }
            ?: error("No readable system TTF font found on emulator")

        val srcCopy = File(workDir, "src.ttf").also { systemTtf.copyTo(it, overwrite = true) }
        val outWoff2 = File(workDir, "out.woff2")
        val backTtf = File(workDir, "roundtrip.ttf")

        val converter = FontConverter()
        converter.convert(srcCopy, FileFormat.TTF, FileFormat.WOFF2, QualityPreset.RECOMMENDED, outWoff2) {}

        assertTrue("WOFF2 output must exist", outWoff2.exists() && outWoff2.length() > 48L)
        val woff2Header = outWoff2.inputStream().use { it.readNBytes(4) }
        assertEquals("wOF2", String(woff2Header, Charsets.ISO_8859_1))
        assertTrue(
            "Real Roboto TTF->WOFF2 must compress smaller than source (${outWoff2.length()} vs ${srcCopy.length()})",
            outWoff2.length() < srcCopy.length()
        )

        converter.convert(outWoff2, FileFormat.WOFF2, FileFormat.TTF, QualityPreset.LOSSLESS, backTtf) {}
        assertTrue("Round-tripped TTF must exist", backTtf.exists() && backTtf.length() > 10_000L)

        // Verify Android Skia/FreeType can parse and load the round-tripped TTF cleanly
        val loadedTypeface = Typeface.createFromFile(backTtf)
        assertNotNull("Android Typeface.createFromFile failed on round-tripped TTF", loadedTypeface)

        workDir.deleteRecursively()
        Unit
    }

    @Test
    fun t2_pdfAes128CryptoWorksAfterStrippingBouncyCastlePqcTables(): Unit = runBlocking {
        PDFBoxResourceLoader.init(context)
        val workDir = File(context.cacheDir, "track3_crypto_test").apply {
            deleteRecursively()
            mkdirs()
        }

        val plainPdf = File(workDir, "plain.pdf")
        PDDocument().use { doc ->
            val page = PDPage()
            doc.addPage(page)
            PDPageContentStream(doc, page).use { cs ->
                cs.beginText()
                cs.setFont(PDType1Font.HELVETICA_BOLD, 16f)
                cs.newLineAtOffset(72f, 700f)
                cs.showText("OmniFormat Track 3 Crypto Verified")
                cs.endText()
            }
            doc.save(plainPdf)
        }

        val lockedPdf = File(workDir, "locked.pdf")
        val unlockedPdf = File(workDir, "unlocked.pdf")
        val toolbox = PdfToolbox(context)

        toolbox.encryptPdf(plainPdf, password = "omni-2026", outputFile = lockedPdf) {}
        assertTrue("Encrypted PDF must exist", lockedPdf.exists() && lockedPdf.length() > 500L)

        // Confirm it is genuinely encrypted
        PDDocument.load(lockedPdf, "omni-2026").use { encDoc ->
            assertTrue("Document should report isEncrypted=true", encDoc.isEncrypted)
        }

        // Unlock back to plaintext and verify readable text
        toolbox.unlockPdf(lockedPdf, password = "omni-2026", outputFile = unlockedPdf) {}
        PDDocument.load(unlockedPdf).use { doc ->
            assertFalse("Unlocked PDF should no longer be encrypted", doc.isEncrypted)
            val text = PDFTextStripper().getText(doc).trim()
            assertTrue("Expected marker text in unlocked PDF, got: $text", text.contains("Track 3 Crypto Verified"))
        }

        workDir.deleteRecursively()
        Unit
    }
}
