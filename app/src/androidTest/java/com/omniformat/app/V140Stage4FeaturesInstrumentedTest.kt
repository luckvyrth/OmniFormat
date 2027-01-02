package com.omniformat.app

import android.content.Context
import android.graphics.BitmapFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.ReturnCode
import com.omniformat.app.data.engine.BarcodeCodecEngine
import com.omniformat.app.data.engine.MediaConverter
import com.omniformat.app.data.engine.PdfToolbox
import com.omniformat.app.data.engine.VideoToolbox
import com.omniformat.app.domain.model.BarcodeFormatOption
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.PdfOutlineBookmark
import com.omniformat.app.domain.model.QrEccLevel
import com.omniformat.app.domain.model.QualityPreset
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.zip.ZipFile

@RunWith(AndroidJUnit4::class)
class V140Stage4FeaturesInstrumentedTest {

    private fun appContext(): Context =
        InstrumentationRegistry.getInstrumentation().targetContext

    private fun createTempDir(tag: String): File =
        File(appContext().cacheDir, "s44_test_${tag}_${System.nanoTime()}").apply { mkdirs() }

    private fun createMinimalPdf(file: File, pageCount: Int) {
        PDFBoxResourceLoader.init(appContext().applicationContext)
        PDDocument().use { doc ->
            repeat(pageCount) {
                doc.addPage(PDPage(PDRectangle.A4))
            }
            doc.save(file)
        }
    }

    @Test
    fun featureA_pdfOrganize_insertsBlankPageCrossDocAndWritesReadableOutlineBookmarks() = runBlocking {
        val dir = createTempDir("pdf_adv")
        try {
            val pdf1 = File(dir, "doc1.pdf")
            val pdf2 = File(dir, "doc2.pdf")
            val out = File(dir, "organized.pdf")
            createMinimalPdf(pdf1, 1)
            createMinimalPdf(pdf2, 1)

            val toolbox = PdfToolbox(appContext())
            val outlineSpec = PdfToolbox.encodeOutlineSpec(
                listOf(
                    PdfOutlineBookmark("Cover", 0),
                    PdfOutlineBookmark("Appendix", 2)
                )
            )
            toolbox.organizePdf(
                sourceFile = pdf1,
                pagePlanSpec = "0:0,B:0,D1:0:90",
                outputFile = out,
                extraSourceFiles = listOf(pdf2),
                outlineSpec = outlineSpec
            ) {}

            assertTrue("Organized PDF must exist", out.exists() && out.length() > 0L)
            assertEquals(3, toolbox.probePageCount(out))
            PDDocument.load(out).use { doc ->
                assertEquals(90, doc.getPage(2).rotation)
            }
            val readBookmarks = toolbox.readOutlineBookmarks(out)
            assertEquals(
                listOf(PdfOutlineBookmark("Cover", 0), PdfOutlineBookmark("Appendix", 2)),
                readBookmarks
            )
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun featureC_barcodeCodec_generatesPngSvgPdfAndDecodesRoundTrip() = runBlocking {
        val dir = createTempDir("barcode")
        try {
            val engine = BarcodeCodecEngine(appContext())
            val payload = "https://github.com/luckvyrth/OmniFormat"
            val pngOut = File(dir, "qr.png")
            val svgOut = File(dir, "qr.svg")
            val pdfOut = File(dir, "qr.pdf")

            engine.generateToFile(
                payload = payload,
                format = BarcodeFormatOption.QR_CODE,
                qrEcc = QrEccLevel.M,
                sizePx = 512,
                fgArgb = 0xFF000000L,
                bgArgb = 0xFFFFFFFFL,
                targetFormat = FileFormat.PNG,
                outputFile = pngOut
            )
            engine.generateToFile(
                payload = payload,
                format = BarcodeFormatOption.QR_CODE,
                qrEcc = QrEccLevel.M,
                sizePx = 512,
                fgArgb = 0xFF000000L,
                bgArgb = 0xFFFFFFFFL,
                targetFormat = FileFormat.SVG,
                outputFile = svgOut
            )
            engine.generateToFile(
                payload = payload,
                format = BarcodeFormatOption.QR_CODE,
                qrEcc = QrEccLevel.M,
                sizePx = 512,
                fgArgb = 0xFF000000L,
                bgArgb = 0xFFFFFFFFL,
                targetFormat = FileFormat.PDF,
                outputFile = pdfOut
            )

            assertTrue("PNG must exist", pngOut.exists() && pngOut.length() > 0L)
            assertTrue("SVG must contain <svg", svgOut.readText(Charsets.UTF_8).contains("<svg"))
            assertTrue("PDF must exist", pdfOut.exists() && pdfOut.length() > 0L)

            val decodedFromPng = engine.decodeFromFile(pngOut)
            assertEquals(payload, decodedFromPng.text)

            val decodedFromPdf = engine.decodeFromFile(pdfOut)
            assertEquals(payload, decodedFromPdf.text)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun featureB_videoToolbox_singleFrameAndMultiSegmentSplit() = runBlocking {
        val dir = createTempDir("video_s44")
        try {
            val srcVideo = File(dir, "sample.mp4")
            val session = FFmpegKit.executeWithArguments(
                arrayOf(
                    "-y", "-f", "lavfi", "-i", "testsrc=duration=2:size=160x120:rate=10",
                    "-c:v", "mpeg4", "-pix_fmt", "yuv420p", srcVideo.absolutePath
                )
            )
            assertTrue("Synthetic MP4 generation must succeed", ReturnCode.isSuccess(session.returnCode))
            assertTrue(srcVideo.exists() && srcVideo.length() > 0L)

            val videoToolbox = VideoToolbox(MediaConverter())
            val framePng = File(dir, "frame.png")
            videoToolbox.extractSingleFrame(
                sourceFile = srcVideo,
                timestampMs = 500L,
                outputPng = true,
                quality = QualityPreset.RECOMMENDED,
                outputFile = framePng
            ) {}
            assertTrue("Single extracted PNG must exist", framePng.exists() && framePng.length() > 0L)
            val decodedBmp = BitmapFactory.decodeFile(framePng.absolutePath)
            assertNotNull("Extracted PNG must decode to a valid Bitmap", decodedBmp)
            decodedBmp?.recycle()

            val splitZip = File(dir, "segments.zip")
            val count = videoToolbox.splitMediaSegmentsToZip(
                sourceFile = srcVideo,
                targetFormat = FileFormat.MP4,
                segmentsSpec = "0-900;900-1800",
                accurate = true,
                quality = QualityPreset.RECOMMENDED,
                outputZip = splitZip
            ) {}
            assertEquals(2, count)
            assertTrue("Split ZIP must exist", splitZip.exists() && splitZip.length() > 0L)
            ZipFile(splitZip).use { zf ->
                val entries = zf.entries().toList().map { it.name }
                assertEquals(2, entries.size)
                assertTrue(entries.all { it.endsWith(".mp4") })
            }
        } finally {
            dir.deleteRecursively()
        }
    }
}
