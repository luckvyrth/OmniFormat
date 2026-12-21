package com.omniformat.app

import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.ReturnCode
import com.omniformat.app.data.engine.DocumentConverter
import com.omniformat.app.data.engine.ImageConverter
import com.omniformat.app.data.engine.MediaConverter
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.QualityPreset
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.zip.ZipFile

@RunWith(AndroidJUnit4::class)
class ConversionEngineInstrumentedTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun txtToPdf_paginatesLongSingleParagraphAcrossMultiplePages() = runBlocking {
        val dir = File(context.cacheDir, "engine_test_pagination").apply { mkdirs() }
        try {
            val longLine = buildString {
                repeat(160) { index ->
                    append("Paragraph line number ${index + 1}: OmniFormat multi-page PDF pagination verification text.\n")
                }
            }
            val src = File(dir, "long_story.txt").apply { writeText(longLine, Charsets.UTF_8) }
            val outPdf = File(dir, "long_story.pdf")

            DocumentConverter(context).convertDocument(
                sourceFile = src,
                sourceFormat = FileFormat.TXT,
                targetFormat = FileFormat.PDF,
                quality = QualityPreset.FAST_COMPRESS,
                outputFile = outPdf,
                baseTitle = "long_story",
                onProgress = {}
            )

            assertTrue(outPdf.exists() && outPdf.length() > 500L)
            ParcelFileDescriptor.open(outPdf, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    assertTrue("Expected multi-page PDF, got ${renderer.pageCount}", renderer.pageCount >= 2)
                }
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun pdfToTxt_extractsMultiPageTextAccurately() = runBlocking {
        val dir = File(context.cacheDir, "engine_test_pdftotxt").apply { mkdirs() }
        try {
            PDFBoxResourceLoader.init(context.applicationContext)
            val srcPdf = File(dir, "sample.pdf")
            PDDocument().use { doc ->
                val page1 = PDPage()
                doc.addPage(page1)
                PDPageContentStream(doc, page1).use { cs ->
                    cs.beginText()
                    cs.setFont(PDType1Font.HELVETICA, 14f)
                    cs.newLineAtOffset(60f, 700f)
                    cs.showText("Hello OmniFormat Page One")
                    cs.endText()
                }
                val page2 = PDPage()
                doc.addPage(page2)
                PDPageContentStream(doc, page2).use { cs ->
                    cs.beginText()
                    cs.setFont(PDType1Font.HELVETICA, 14f)
                    cs.newLineAtOffset(60f, 700f)
                    cs.showText("Second Page Extraction OK")
                    cs.endText()
                }
                doc.save(srcPdf)
            }

            val outTxt = File(dir, "sample.txt")
            DocumentConverter(context).convertDocument(
                sourceFile = srcPdf,
                sourceFormat = FileFormat.PDF,
                targetFormat = FileFormat.TXT,
                quality = QualityPreset.RECOMMENDED,
                outputFile = outTxt,
                baseTitle = "sample",
                onProgress = {}
            )

            val extracted = outTxt.readText(Charsets.UTF_8)
            assertTrue("Missing page 1 text: $extracted", extracted.contains("Hello OmniFormat Page One"))
            assertTrue("Missing page 2 text: $extracted", extracted.contains("Second Page Extraction OK"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun pdfToImages_exportsSinglePngAndMultiPageZip() = runBlocking {
        val dir = File(context.cacheDir, "engine_test_pdfimg").apply { mkdirs() }
        try {
            val singlePdf = createSamplePdf(File(dir, "one.pdf"), pages = 1)
            val singleOut = File(dir, "one.png")
            val singleResult = ImageConverter().convertSingleImage(
                sourceFile = singlePdf,
                sourceFormat = FileFormat.PDF,
                targetFormat = FileFormat.PNG,
                quality = QualityPreset.FAST_COMPRESS,
                outputFile = singleOut,
                onProgress = {}
            )
            assertEquals(null, singleResult.extensionOverride)
            assertTrue(singleResult.outputFile.exists() && singleResult.outputFile.length() > 100L)

            val multiPdf = createSamplePdf(File(dir, "two.pdf"), pages = 2)
            val multiPlaceholder = File(dir, "two.png")
            val multiResult = ImageConverter().convertSingleImage(
                sourceFile = multiPdf,
                sourceFormat = FileFormat.PDF,
                targetFormat = FileFormat.PNG,
                quality = QualityPreset.FAST_COMPRESS,
                outputFile = multiPlaceholder,
                onProgress = {}
            )
            assertEquals("zip", multiResult.extensionOverride)
            assertEquals("application/zip", multiResult.mimeTypeOverride)
            assertTrue(multiResult.outputFile.exists() && multiResult.outputFile.length() > 200L)

            ZipFile(multiResult.outputFile).use { zip ->
                val entries = zip.entries().toList().map { it.name }.sorted()
                assertEquals(listOf("page_001.png", "page_002.png"), entries)
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun audioConverter_convertsAllExpandedAudioFormats() = runBlocking {
        val dir = File(context.cacheDir, "engine_test_audio_all").apply { mkdirs() }
        try {
            val srcWav = createTinyWav(File(dir, "tone.wav"))
            val targets = listOf(
                FileFormat.MP3, FileFormat.M4A, FileFormat.AAC, FileFormat.OGG,
                FileFormat.FLAC, FileFormat.OPUS, FileFormat.AMR, FileFormat.AIFF,
                FileFormat.AC3, FileFormat.WMA
            )
            val converter = MediaConverter()
            targets.forEach { target ->
                val outFile = File(dir, "out.${target.extension}")
                val plan = converter.convert(
                    source = srcWav,
                    sourceFormat = FileFormat.WAV,
                    targetFormat = target,
                    quality = QualityPreset.RECOMMENDED,
                    output = outFile,
                    onProgress = {}
                )
                assertTrue(
                    "Audio target ${target.id} failed (plan=$plan, size=${outFile.length()})",
                    outFile.exists() && outFile.length() > 100L
                )
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun mediaConverter_convertsVideoContainersAndApngWithFfmpegKit() = runBlocking {
        val dir = File(context.cacheDir, "engine_test_video_all").apply { mkdirs() }
        try {
            val videoOnlyMp4 = createTinyAvcMp4(File(dir, "tiny_vid.mp4"))
            val audioWav = createTinyWav(File(dir, "tiny_aud.wav"))
            val srcMp4 = File(dir, "muxed_src.mp4")
            val muxSession = FFmpegKit.executeWithArguments(
                arrayOf(
                    "-hide_banner", "-y",
                    "-i", videoOnlyMp4.absolutePath,
                    "-i", audioWav.absolutePath,
                    "-c:v", "copy", "-c:a", "aac", "-shortest",
                    srcMp4.absolutePath
                )
            )
            assertTrue("Mux failed: ${muxSession.output}", ReturnCode.isSuccess(muxSession.returnCode) && srcMp4.exists())

            val converter = MediaConverter()
            val videoTargets = listOf(
                FileFormat.MKV, FileFormat.MOV, FileFormat.AVI, FileFormat.TS,
                FileFormat.FLV, FileFormat.WMV, FileFormat.THREE_GP, FileFormat.WEBM,
                FileFormat.APNG, FileFormat.OPUS
            )
            videoTargets.forEach { target ->
                val outFile = File(dir, "vid_out.${target.extension}")
                val plan = converter.convert(
                    source = srcMp4,
                    sourceFormat = FileFormat.MP4,
                    targetFormat = target,
                    quality = QualityPreset.RECOMMENDED,
                    output = outFile,
                    onProgress = {}
                )
                assertTrue(
                    "Video target ${target.id} failed (plan=$plan, size=${outFile.length()})",
                    outFile.exists() && outFile.length() > 200L
                )
                assertEquals(
                    "Sniffer mismatch for ${target.id}",
                    target,
                    com.omniformat.app.data.io.FormatSniffer.detect(outFile, outFile.name, null)
                )
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun imageConverter_supportsBmpIcoTiffAndPsdConversions() = runBlocking {
        val dir = File(context.cacheDir, "engine_test_img_all").apply { mkdirs() }
        try {
            val srcPng = createSamplePng(File(dir, "sample.png"))
            val converter = ImageConverter()

            // PNG -> BMP -> JPG
            val outBmp = File(dir, "sample.bmp")
            converter.convertSingleImage(srcPng, FileFormat.PNG, FileFormat.BMP, QualityPreset.RECOMMENDED, outBmp) {}
            assertTrue("BMP missing", outBmp.exists() && outBmp.length() > 100L)
            val bmpToJpg = File(dir, "from_bmp.jpg")
            converter.convertSingleImage(outBmp, FileFormat.BMP, FileFormat.JPG, QualityPreset.RECOMMENDED, bmpToJpg) {}
            assertTrue("BMP->JPG missing", bmpToJpg.exists() && bmpToJpg.length() > 100L)

            // PNG -> ICO -> PNG
            val outIco = File(dir, "sample.ico")
            converter.convertSingleImage(srcPng, FileFormat.PNG, FileFormat.ICO, QualityPreset.RECOMMENDED, outIco) {}
            assertTrue("ICO missing", outIco.exists() && outIco.length() > 100L)
            val icoToPng = File(dir, "from_ico.png")
            converter.convertSingleImage(outIco, FileFormat.ICO, FileFormat.PNG, QualityPreset.RECOMMENDED, icoToPng) {}
            assertTrue("ICO->PNG missing", icoToPng.exists() && icoToPng.length() > 100L)

            // PNG -> TIFF -> PNG
            val outTiff = File(dir, "sample.tiff")
            converter.convertSingleImage(srcPng, FileFormat.PNG, FileFormat.TIFF, QualityPreset.RECOMMENDED, outTiff) {}
            assertTrue("TIFF missing", outTiff.exists() && outTiff.length() > 100L)
            val tiffToPng = File(dir, "from_tiff.png")
            converter.convertSingleImage(outTiff, FileFormat.TIFF, FileFormat.PNG, QualityPreset.RECOMMENDED, tiffToPng) {}
            assertTrue("TIFF->PNG missing", tiffToPng.exists() && tiffToPng.length() > 100L)

            // Synthetic uncompressed RGB PSD -> PNG
            val srcPsd = createTinyUncompressedPsd(File(dir, "sample.psd"), 16, 16)
            val psdToPng = File(dir, "from_psd.png")
            converter.convertSingleImage(srcPsd, FileFormat.PSD, FileFormat.PNG, QualityPreset.RECOMMENDED, psdToPng) {}
            assertTrue("PSD->PNG missing", psdToPng.exists() && psdToPng.length() > 100L)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun imageConverter_supportsAll10ImageOperationsAndStitchOnDevice() = runBlocking {
        val dir = File(context.cacheDir, "engine_test_img_ops").apply { mkdirs() }
        try {
            val converter = ImageConverter()
            // 80x80 PNG with 20px transparent border around a 40x40 colored square
            val borderedPng = File(dir, "bordered.png")
            val bmp = android.graphics.Bitmap.createBitmap(80, 80, android.graphics.Bitmap.Config.ARGB_8888)
            try {
                val canvas = android.graphics.Canvas(bmp)
                canvas.drawColor(Color.TRANSPARENT)
                val paint = Paint().apply { color = Color.rgb(220, 60, 30) }
                canvas.drawRect(20f, 20f, 60f, 60f, paint)
                borderedPng.outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            } finally {
                bmp.recycle()
            }

            // 1. Trim alpha (80x80 -> 40x40) + 50% scale (40x40 -> 20x20) + grayscale + rotate 90 + flip H/V
            val editedOut = File(dir, "edited.png")
            converter.convertSingleImage(
                sourceFile = borderedPng,
                sourceFormat = FileFormat.PNG,
                targetFormat = FileFormat.PNG,
                quality = QualityPreset.RECOMMENDED,
                outputFile = editedOut,
                editOptions = com.omniformat.app.domain.model.ImageEditOptions(
                    trimTransparent = true,
                    overallScalePercent = 50,
                    grayscale = true,
                    rotation = com.omniformat.app.domain.model.ImageRotationOption.ROTATE_90_RIGHT,
                    flipHorizontal = true,
                    flipVertical = true
                ),
                onProgress = {}
            )
            val decodedEdited = android.graphics.BitmapFactory.decodeFile(editedOut.absolutePath)
            try {
                assertEquals(20, decodedEdited.width)
                assertEquals(20, decodedEdited.height)
                val centerPixel = decodedEdited.getPixel(10, 10)
                val r = Color.red(centerPixel)
                val g = Color.green(centerPixel)
                val b = Color.blue(centerPixel)
                assertTrue("Expected grayscale pixel, got ($r,$g,$b)", kotlin.math.abs(r - g) <= 2 && kotlin.math.abs(g - b) <= 2)
            } finally {
                decodedEdited.recycle()
            }

            // 2. Compress JPG -> JPG via imageQualityPercent=55 + coexisting width=150% and height=50%
            val srcJpg = File(dir, "photo.jpg")
            val outJpg = File(dir, "photo_compressed.jpg")
            converter.convertSingleImage(borderedPng, FileFormat.PNG, FileFormat.JPG, QualityPreset.LOSSLESS, srcJpg) {}
            converter.convertSingleImage(
                sourceFile = srcJpg,
                sourceFormat = FileFormat.JPG,
                targetFormat = FileFormat.JPG,
                quality = QualityPreset.FAST_COMPRESS,
                outputFile = outJpg,
                editOptions = com.omniformat.app.domain.model.ImageEditOptions(
                    imageQualityPercent = 55,
                    widthScalePercent = 150,
                    heightScalePercent = 50
                ),
                onProgress = {}
            )
            assertTrue("Compressed JPG missing", outJpg.exists() && outJpg.length() > 100L)
            val scaledJpg = android.graphics.BitmapFactory.decodeFile(outJpg.absolutePath)
            try {
                assertEquals(120, scaledJpg.width)
                assertEquals(40, scaledJpg.height)
            } finally {
                scaledJpg.recycle()
            }

            // 3. Stitch vertical & horizontal long images
            val tileA = createSamplePng(File(dir, "tile_a.png")) // 64x64
            val tileB = createSamplePng(File(dir, "tile_b.png")) // 64x64
            val stitchV = File(dir, "stitch_v.png")
            converter.stitchImages(
                sources = listOf(tileA to FileFormat.PNG, tileB to FileFormat.PNG),
                orientation = com.omniformat.app.domain.model.StitchOrientation.VERTICAL,
                targetFormat = FileFormat.PNG,
                quality = QualityPreset.RECOMMENDED,
                outputFile = stitchV,
                onProgress = {}
            )
            val bmpV = android.graphics.BitmapFactory.decodeFile(stitchV.absolutePath)
            try {
                assertEquals(64, bmpV.width)
                assertEquals(128, bmpV.height)
            } finally {
                bmpV.recycle()
            }

            val stitchH = File(dir, "stitch_h.jpg")
            converter.stitchImages(
                sources = listOf(tileA to FileFormat.PNG, tileB to FileFormat.PNG),
                orientation = com.omniformat.app.domain.model.StitchOrientation.HORIZONTAL,
                targetFormat = FileFormat.JPG,
                quality = QualityPreset.RECOMMENDED,
                outputFile = stitchH,
                onProgress = {}
            )
            val bmpH = android.graphics.BitmapFactory.decodeFile(stitchH.absolutePath)
            try {
                assertEquals(128, bmpH.width)
                assertEquals(64, bmpH.height)
            } finally {
                bmpH.recycle()
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun pdfToolbox_mergeSplitCompressLongImageAndMarkdown_workOnDevice() = runBlocking {
        val dir = File(context.cacheDir, "engine_test_p2_pdf").apply { mkdirs() }
        try {
            val pdfA = createSampleMultiPagePdf(File(dir, "a.pdf"), pageCount = 2, withBitmap = true)
            val pdfB = createSampleMultiPagePdf(File(dir, "b.pdf"), pageCount = 2, withBitmap = false)
            val toolbox = com.omniformat.app.data.engine.PdfToolbox(context)

            assertEquals(2, toolbox.probePageCount(pdfA))

            // 1. Merge 2 + 2 = 4 pages
            val merged = File(dir, "merged.pdf")
            toolbox.mergePdfs(listOf(pdfA, pdfB), merged) {}
            assertEquals(4, toolbox.probePageCount(merged))

            // 2. Split by range "1, 3-4" -> 3 pages
            val splitRange = File(dir, "split_range.pdf")
            toolbox.splitPdfByRanges(merged, "1, 3-4", splitRange) {}
            assertEquals(3, toolbox.probePageCount(splitRange))

            // 3. Split by chunk size 2 -> ZIP with 2 PDF entries
            val splitZip = File(dir, "split_chunks.zip")
            toolbox.splitPdfByChunkSize(merged, 2, "doc", splitZip) {}
            java.util.zip.ZipFile(splitZip).use { zip ->
                val names = zip.entries().toList().map { it.name }.sorted()
                assertEquals(listOf("doc_p1-2.pdf", "doc_p3-4.pdf"), names)
            }

            // 4. Compress PDF
            val compressed = File(dir, "compressed.pdf")
            toolbox.compressPdf(pdfA, QualityPreset.FAST_COMPRESS, compressed) {}
            assertEquals(2, toolbox.probePageCount(compressed))
            assertTrue(compressed.length() > 100L)

            // 5. PDF -> Long Image (2 pages stacked vertically)
            val longImg = File(dir, "long.png")
            ImageConverter().renderPdfToLongImage(pdfA, FileFormat.PNG, QualityPreset.FAST_COMPRESS, longImg) {}
            val longBmp = android.graphics.BitmapFactory.decodeFile(longImg.absolutePath)
            try {
                assertTrue("Expected tall stitched PDF image, got ${longBmp.width}x${longBmp.height}", longBmp.height > longBmp.width * 2)
            } finally {
                longBmp.recycle()
            }

            // 6. PDF -> Markdown & HTML
            val docConverter = com.omniformat.app.data.engine.DocumentConverter(context)
            val mdOut = File(dir, "out.md")
            val htmlOut = File(dir, "out.html")
            docConverter.convertDocument(pdfB, FileFormat.PDF, FileFormat.MARKDOWN, QualityPreset.RECOMMENDED, mdOut, "b") {}
            docConverter.convertDocument(pdfB, FileFormat.PDF, FileFormat.HTML, QualityPreset.RECOMMENDED, htmlOut, "b") {}
            assertTrue(mdOut.readText().contains("OmniFormat"))
            assertTrue(htmlOut.readText().contains("<!DOCTYPE html>"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun officeEngine_docxXlsxPptxRoundTrips_workOnDevice() = runBlocking {
        val dir = File(context.cacheDir, "engine_test_p2_office").apply { mkdirs() }
        try {
            val docConverter = com.omniformat.app.data.engine.DocumentConverter(context)
            val office = com.omniformat.app.data.engine.OfficeDocumentEngine(docConverter)

            // 1. Markdown -> DOCX -> Markdown & PDF
            val srcMd = File(dir, "spec.md").apply {
                writeText("# 项目计划\n\n## 第一阶段\n\n完成本地办公引擎验证。", Charsets.UTF_8)
            }
            val outDocx = File(dir, "spec.docx")
            office.convertOffice(srcMd, FileFormat.MARKDOWN, FileFormat.DOCX, QualityPreset.RECOMMENDED, outDocx, "spec") {}
            assertEquals(FileFormat.DOCX, com.omniformat.app.data.io.FormatSniffer.detect(outDocx, outDocx.name, null))

            val docxToMd = File(dir, "back.md")
            val docxToPdf = File(dir, "back.pdf")
            office.convertOffice(outDocx, FileFormat.DOCX, FileFormat.MARKDOWN, QualityPreset.RECOMMENDED, docxToMd, "spec") {}
            office.convertOffice(outDocx, FileFormat.DOCX, FileFormat.PDF, QualityPreset.RECOMMENDED, docxToPdf, "spec") {}
            val backMdText = docxToMd.readText()
            assertTrue(backMdText.contains("# 项目计划"))
            assertTrue(backMdText.contains("完成本地办公引擎验证"))
            assertTrue(docxToPdf.exists() && docxToPdf.length() > 500L)

            // 2. CSV -> XLSX -> CSV & JSON & ZIP
            val srcCsv = File(dir, "sales.csv").apply {
                writeText("姓名,销量\n张三,128\n李四,256\n", Charsets.UTF_8)
            }
            val outXlsx = File(dir, "sales.xlsx")
            office.convertOffice(srcCsv, FileFormat.CSV, FileFormat.XLSX, QualityPreset.RECOMMENDED, outXlsx, "sales") {}
            assertEquals(FileFormat.XLSX, com.omniformat.app.data.io.FormatSniffer.detect(outXlsx, outXlsx.name, null))

            val xlsxToCsv = File(dir, "back.csv")
            val xlsxToJson = File(dir, "back.json")
            office.convertOffice(outXlsx, FileFormat.XLSX, FileFormat.CSV, QualityPreset.RECOMMENDED, xlsxToCsv, "sales") {}
            office.convertOffice(outXlsx, FileFormat.XLSX, FileFormat.JSON, QualityPreset.RECOMMENDED, xlsxToJson, "sales") {}
            assertTrue(xlsxToCsv.readText().contains("张三,128"))
            assertTrue(xlsxToJson.readText().contains("256"))

            // 3. Synthetic PPTX -> TXT & ZIP (embedded media)
            val srcPptx = File(dir, "deck.pptx")
            java.util.zip.ZipOutputStream(srcPptx.outputStream()).use { zos ->
                zos.putNextEntry(java.util.zip.ZipEntry("ppt/presentation.xml"))
                zos.write("<p:presentation xmlns:p=\"http://schemas.openxmlformats.org/presentationml/2006/main\"/>".toByteArray())
                zos.closeEntry()
                zos.putNextEntry(java.util.zip.ZipEntry("ppt/slides/slide1.xml"))
                zos.write("""<p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main" xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"><p:cSld><p:spTree><p:sp><p:txBody><a:p><a:r><a:t>OmniFormat PPTX 演示</a:t></a:r></a:p></p:txBody></p:sp></p:spTree></p:cSld></p:sld>""".toByteArray())
                zos.closeEntry()
                zos.putNextEntry(java.util.zip.ZipEntry("ppt/notesSlides/notesSlide1.xml"))
                zos.write("""<p:notes xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main" xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"><p:cSld><p:spTree><p:sp><p:txBody><a:p><a:r><a:t>演讲者备注内容</a:t></a:r></a:p></p:txBody></p:sp></p:spTree></p:cSld></p:notes>""".toByteArray())
                zos.closeEntry()
                zos.putNextEntry(java.util.zip.ZipEntry("ppt/media/image1.png"))
                zos.write(byteArrayOf(1, 2, 3, 4))
                zos.closeEntry()
            }
            val pptxToTxt = File(dir, "deck.txt")
            val pptxToZip = File(dir, "deck_media.zip")
            office.convertOffice(srcPptx, FileFormat.PPTX, FileFormat.TXT, QualityPreset.RECOMMENDED, pptxToTxt, "deck") {}
            office.convertOffice(srcPptx, FileFormat.PPTX, FileFormat.ZIP, QualityPreset.RECOMMENDED, pptxToZip, "deck") {}
            val slideTxt = pptxToTxt.readText()
            assertTrue(slideTxt.contains("OmniFormat PPTX 演示"))
            assertTrue(slideTxt.contains("演讲者备注内容"))
            java.util.zip.ZipFile(pptxToZip).use { z ->
                assertTrue(z.getEntry("image1.png") != null)
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun createSampleMultiPagePdf(target: File, pageCount: Int, withBitmap: Boolean): File {
        val doc = android.graphics.pdf.PdfDocument()
        try {
            val paint = Paint().apply {
                color = Color.BLACK
                textSize = 18f
            }
            for (i in 1..pageCount) {
                val page = doc.startPage(android.graphics.pdf.PdfDocument.PageInfo.Builder(300, 400, i).create())
                page.canvas.drawColor(Color.WHITE)
                page.canvas.drawText("OmniFormat PDF Page $i", 24f, 60f, paint)
                if (withBitmap) {
                    val bmp = android.graphics.Bitmap.createBitmap(160, 120, android.graphics.Bitmap.Config.ARGB_8888)
                    try {
                        bmp.eraseColor(Color.BLUE)
                        page.canvas.drawBitmap(bmp, 40f, 100f, null)
                    } finally {
                        bmp.recycle()
                    }
                }
                doc.finishPage(page)
            }
            target.outputStream().use { doc.writeTo(it) }
        } finally {
            doc.close()
        }
        return target
    }

    @Test
    fun subtitleDataAndArchiveEngines_runCleanlyOnDevice() = runBlocking {
        val dir = File(context.cacheDir, "engine_test_step1_2").apply { mkdirs() }
        try {
            // 1. Subtitle (GB18030 Chinese -> TTML XML on Android DOM parser)
            val srtFile = File(dir, "cn.srt").apply {
                writeBytes("1\n00:00:01,000 --> 00:00:03,000\n真机中文字幕测试\n".toByteArray(java.nio.charset.Charset.forName("GB18030")))
            }
            val ttmlOut = File(dir, "cn.ttml")
            com.omniformat.app.data.engine.SubtitleConverter().convert(
                sourceFile = srtFile,
                sourceFormat = FileFormat.SRT,
                targetFormat = FileFormat.TTML,
                outputFile = ttmlOut,
                onProgress = {}
            )
            val ttmlText = ttmlOut.readText(Charsets.UTF_8)
            assertTrue("Missing UTF-8 Chinese subtitle in TTML: $ttmlText", ttmlText.contains("真机中文字幕测试"))

            // 2. Data (CSV -> PDF via DocumentConverter + VCF -> HTML)
            val csvFile = File(dir, "table.csv").apply {
                writeText("name,score\nAlice,95\nBob,88\n", Charsets.UTF_8)
            }
            val pdfOut = File(dir, "table.pdf")
            val docConverter = DocumentConverter(context)
            com.omniformat.app.data.engine.DataConverter(docConverter).convert(
                sourceFile = csvFile,
                sourceFormat = FileFormat.CSV,
                targetFormat = FileFormat.PDF,
                quality = QualityPreset.RECOMMENDED,
                outputFile = pdfOut,
                baseTitle = "table",
                onProgress = {}
            )
            assertTrue("CSV->PDF missing", pdfOut.exists() && pdfOut.length() > 400L)
            ParcelFileDescriptor.open(pdfOut, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { assertTrue(it.pageCount >= 1) }
            }

            // 3. Archive (Pack -> TGZ -> ZIP repack)
            val archiveConverter = com.omniformat.app.data.engine.ArchiveConverter()
            val tgzOut = File(dir, "pack.tar.gz")
            archiveConverter.packFiles(
                sources = listOf(srtFile to "sub/测试字幕.srt", csvFile to "data/table.csv"),
                targetFormat = FileFormat.TGZ,
                quality = QualityPreset.RECOMMENDED,
                outputFile = tgzOut,
                onProgress = {}
            )
            val zipOut = File(dir, "repack.zip")
            archiveConverter.repackArchive(
                sourceFile = tgzOut,
                sourceFormat = FileFormat.TGZ,
                targetFormat = FileFormat.ZIP,
                quality = QualityPreset.RECOMMENDED,
                outputFile = zipOut,
                sourceDisplayName = "pack.tar.gz",
                onProgress = {}
            )
            ZipFile(zipOut).use { zip ->
                val names = zip.entries().toList().map { it.name }.sorted()
                assertEquals(listOf("data/table.csv", "sub/测试字幕.srt"), names)
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun mediaStore_renameAndExtractArchive_workAndCleanUp() = runBlocking {
        val dir = File(context.cacheDir, "engine_test_p15").apply { mkdirs() }
        val createdUris = mutableListOf<android.net.Uri>()
        try {
            val prefs = com.omniformat.app.data.preferences.UserPreferencesRepository(context)
            val writer = com.omniformat.app.data.io.MediaStoreOutputWriter(context, prefs)
            val sampleTxt = File(dir, "note.txt").apply { writeText("OmniFormat P1.5 Rename Test", Charsets.UTF_8) }
            val saved = writer.saveToPublicDownloads(
                sourceTempFile = sampleTxt,
                baseName = "p15_initial_name",
                targetFormat = FileFormat.TXT
            )
            createdUris.add(android.net.Uri.parse(saved.contentUriString))

            val renamed = writer.renameSavedOutput(
                uriString = saved.contentUriString,
                newBaseName = "p15_renamed_result.txt",
                displayPath = saved.displayPath,
                targetFormat = FileFormat.TXT
            )
            assertTrue("Expected renamed filename without double ext, got ${renamed.finalFileName}", renamed.finalFileName.startsWith("p15_renamed_result") && renamed.finalFileName.endsWith(".txt") && !renamed.finalFileName.endsWith(".txt.txt"))

            // Verify ArchiveConverter.extractArchive writes entries via MediaStoreOutputWriter cleanly
            val archiveConverter = com.omniformat.app.data.engine.ArchiveConverter()
            val zipFile = File(dir, "extract_probe.zip")
            archiveConverter.packFiles(
                sources = listOf(sampleTxt to "folder/inner.txt"),
                targetFormat = FileFormat.ZIP,
                quality = QualityPreset.RECOMMENDED,
                outputFile = zipFile,
                onProgress = {}
            )
            val extracted = archiveConverter.extractArchive(
                sourceFile = zipFile,
                sourceDisplayName = "extract_probe.zip",
                sourceFormat = FileFormat.ZIP,
                archiveBaseName = "extract_probe",
                outputWriter = writer,
                onProgress = {}
            )
            createdUris.add(android.net.Uri.parse(extracted.contentUriString))
            assertEquals("extract_probe (1)", extracted.finalFileName)
            assertTrue("Expected displayPath to mention extract_probe, got ${extracted.displayPath}", extracted.displayPath.contains("extract_probe"))
            val extractedContent = context.contentResolver.openInputStream(android.net.Uri.parse(extracted.contentUriString))?.bufferedReader()?.readText()
            assertEquals("OmniFormat P1.5 Rename Test", extractedContent)
        } finally {
            createdUris.forEach { uri ->
                runCatching { context.contentResolver.delete(uri, null, null) }
            }
            dir.deleteRecursively()
        }
    }

    @Test
    fun mediaConverter_supportsVideoToMp4AndVideoToGifWithFfmpegKit() = runBlocking {
        val dir = File(context.cacheDir, "engine_test_media").apply { mkdirs() }
        try {
            val probeSession = FFmpegKit.execute("-hide_banner -encoders")
            assertTrue("FFmpegKit failed to list encoders: ${probeSession.output}", ReturnCode.isSuccess(probeSession.returnCode))
            val encodersOut = probeSession.output.orEmpty()

            val srcMp4 = createTinyAvcMp4(File(dir, "tiny_src.mp4"))
            assertTrue("Synthetic MP4 must exist", srcMp4.exists() && srcMp4.length() > 500L)

            val outMp4 = File(dir, "converted.mp4")
            val usedVideoPlan = MediaConverter().convert(
                source = srcMp4,
                sourceFormat = FileFormat.MP4,
                targetFormat = FileFormat.MP4,
                quality = QualityPreset.FAST_COMPRESS,
                output = outMp4,
                onProgress = {}
            )
            assertTrue(
                "Converted MP4 missing (encoders had gif=${encodersOut.contains(" gif ")}, h264_mc=${encodersOut.contains("h264_mediacodec")})",
                outMp4.exists() && outMp4.length() > 500L && usedVideoPlan.isNotBlank()
            )

            val outGif = File(dir, "converted.gif")
            val usedGifPlan = MediaConverter().convert(
                source = srcMp4,
                sourceFormat = FileFormat.MP4,
                targetFormat = FileFormat.GIF,
                quality = QualityPreset.FAST_COMPRESS,
                output = outGif,
                onProgress = {}
            )
            assertTrue(
                "Converted GIF missing (plan=$usedGifPlan)",
                outGif.exists() && outGif.length() > 200L
            )
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun createSamplePdf(target: File, pages: Int): File {
        val doc = PdfDocument()
        try {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLUE
                textSize = 24f
            }
            for (i in 1..pages) {
                val page = doc.startPage(PdfDocument.PageInfo.Builder(300, 400, i).create())
                page.canvas.drawColor(Color.WHITE)
                page.canvas.drawText("Page $i", 40f, 100f, paint)
                doc.finishPage(page)
            }
            target.outputStream().use { doc.writeTo(it) }
        } finally {
            doc.close()
        }
        return target
    }

    private fun createTinyAvcMp4(target: File): File {
        val width = 160
        val height = 128
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            setInteger(MediaFormat.KEY_BIT_RATE, 200_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, 10)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        val muxer = MediaMuxer(target.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var trackIndex = -1
        var muxerStarted = false

        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()

            val frameSizeY = width * height
            val frameBytes = ByteArray(frameSizeY * 3 / 2).apply {
                java.util.Arrays.fill(this, 0, frameSizeY, 80.toByte())
                java.util.Arrays.fill(this, frameSizeY, size, 128.toByte())
            }

            val totalFrames = 6
            var submitted = 0
            var eosSent = false
            val info = MediaCodec.BufferInfo()

            while (true) {
                if (!eosSent) {
                    val inIdx = codec.dequeueInputBuffer(10_000L)
                    if (inIdx >= 0) {
                        if (submitted >= totalFrames) {
                            codec.queueInputBuffer(inIdx, 0, 0, submitted * 100_000L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            eosSent = true
                        } else {
                            val buf = codec.getInputBuffer(inIdx)!!
                            buf.clear()
                            val putLen = minOf(buf.remaining(), frameBytes.size)
                            buf.put(frameBytes, 0, putLen)
                            codec.queueInputBuffer(inIdx, 0, putLen, submitted * 100_000L, 0)
                            submitted++
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(info, 10_000L)
                if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    trackIndex = muxer.addTrack(codec.outputFormat)
                    muxer.start()
                    muxerStarted = true
                } else if (outIdx >= 0) {
                    val outBuf = codec.getOutputBuffer(outIdx)!!
                    if ((info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && info.size > 0 && muxerStarted) {
                        outBuf.position(info.offset)
                        outBuf.limit(info.offset + info.size)
                        muxer.writeSampleData(trackIndex, outBuf, info)
                    }
                    codec.releaseOutputBuffer(outIdx, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                }
            }
        } finally {
            runCatching { codec.stop() }
            runCatching { codec.release() }
            if (muxerStarted) runCatching { muxer.stop() }
            runCatching { muxer.release() }
        }
        return target
    }

    private fun createTinyWav(target: File): File {
        val sampleRate = 16000
        val samples = sampleRate / 2 // 0.5 sec mono 16-bit PCM
        val dataSize = samples * 2
        val totalSize = 36 + dataSize
        val out = java.io.ByteArrayOutputStream(44 + dataSize)
        fun writeLeInt(v: Int) {
            out.write(v and 0xFF); out.write((v ushr 8) and 0xFF)
            out.write((v ushr 16) and 0xFF); out.write((v ushr 24) and 0xFF)
        }
        fun writeLeShort(v: Int) {
            out.write(v and 0xFF); out.write((v ushr 8) and 0xFF)
        }
        out.write("RIFF".toByteArray(Charsets.US_ASCII))
        writeLeInt(totalSize)
        out.write("WAVEfmt ".toByteArray(Charsets.US_ASCII))
        writeLeInt(16)
        writeLeShort(1) // PCM
        writeLeShort(1) // mono
        writeLeInt(sampleRate)
        writeLeInt(sampleRate * 2)
        writeLeShort(2)
        writeLeShort(16)
        out.write("data".toByteArray(Charsets.US_ASCII))
        writeLeInt(dataSize)
        for (i in 0 until samples) {
            val s = (kotlin.math.sin(2.0 * Math.PI * 440.0 * i / sampleRate) * 12000.0).toInt().toShort()
            writeLeShort(s.toInt())
        }
        target.writeBytes(out.toByteArray())
        return target
    }

    @Test
    fun specializedEngine_ofdCbzEmlMhtmlAndEpub_workOnDevice() = runBlocking {
        val dir = File(context.cacheDir, "engine_test_p2_spec").apply { mkdirs() }
        try {
            val docConv = com.omniformat.app.data.engine.DocumentConverter(context)
            val office = com.omniformat.app.data.engine.OfficeDocumentEngine(docConv)
            val engine = com.omniformat.app.data.engine.SpecializedDocumentEngine(docConv, office)

            // 1. OFD -> PDF & PNG
            val ofdFile = File(dir, "invoice.ofd")
            java.util.zip.ZipOutputStream(ofdFile.outputStream().buffered()).use { zos ->
                fun put(name: String, text: String) {
                    zos.putNextEntry(java.util.zip.ZipEntry(name))
                    zos.write(text.toByteArray(Charsets.UTF_8))
                    zos.closeEntry()
                }
                put("OFD.xml", """<ofd:OFD xmlns:ofd="http://www.ofdspec.org/2016"><ofd:DocBody><ofd:DocRoot>Doc_0/Document.xml</ofd:DocRoot></ofd:DocBody></ofd:OFD>""")
                put("Doc_0/Document.xml", """<ofd:Document xmlns:ofd="http://www.ofdspec.org/2016"><ofd:CommonData><ofd:PageArea><ofd:PhysicalBox>0 0 210 140</ofd:PhysicalBox></ofd:PageArea></ofd:CommonData><ofd:Pages><ofd:Page ID="1" BaseLoc="Pages/Page_0/Content.xml"/></ofd:Pages></ofd:Document>""")
                put("Doc_0/Pages/Page_0/Content.xml", """<ofd:Page xmlns:ofd="http://www.ofdspec.org/2016"><ofd:Content><ofd:Layer ID="1"><ofd:PathObject ID="1" Boundary="10 10 190 120" LineWidth="0.5"><ofd:AbbreviatedData>M 0 0 L 190 0 L 190 120 L 0 120 C</ofd:AbbreviatedData></ofd:PathObject><ofd:TextObject ID="2" Boundary="20 20 120 12" Size="5"><ofd:TextCode X="0" Y="5">增值税电子普通发票</ofd:TextCode></ofd:TextObject></ofd:Layer></ofd:Content></ofd:Page>""")
            }
            val ofdPdf = File(dir, "invoice.pdf")
            engine.convert(ofdFile, FileFormat.OFD, FileFormat.PDF, QualityPreset.RECOMMENDED, ofdPdf, "invoice") {}
            assertTrue(ofdPdf.exists() && ofdPdf.length() > 300)
            android.os.ParcelFileDescriptor.open(ofdPdf, android.os.ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                android.graphics.pdf.PdfRenderer(pfd).use { assertEquals(1, it.pageCount) }
            }

            val ofdPng = File(dir, "invoice.png")
            engine.convert(ofdFile, FileFormat.OFD, FileFormat.PNG, QualityPreset.RECOMMENDED, ofdPng, "invoice") {}
            val ofdBmp = android.graphics.BitmapFactory.decodeFile(ofdPng.absolutePath)
            try {
                assertTrue(ofdBmp.width > 500 && ofdBmp.height > 300)
            } finally {
                ofdBmp.recycle()
            }

            // 2. CBZ -> PDF -> CBZ
            val p1 = createSamplePng(File(dir, "p1.png"))
            val p2 = createSamplePng(File(dir, "p2.png"))
            val cbzFile = File(dir, "comic.cbz")
            java.util.zip.ZipOutputStream(cbzFile.outputStream().buffered()).use { zos ->
                listOf("001.png" to p1, "002.png" to p2).forEach { (name, f) ->
                    zos.putNextEntry(java.util.zip.ZipEntry(name))
                    f.inputStream().use { it.copyTo(zos) }
                    zos.closeEntry()
                }
            }
            val cbzPdf = File(dir, "comic.pdf")
            engine.convert(cbzFile, FileFormat.CBZ, FileFormat.PDF, QualityPreset.FAST_COMPRESS, cbzPdf, "comic") {}
            android.os.ParcelFileDescriptor.open(cbzPdf, android.os.ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                android.graphics.pdf.PdfRenderer(pfd).use { assertEquals(2, it.pageCount) }
            }
            val cbzBack = File(dir, "comic_back.cbz")
            engine.convert(cbzPdf, FileFormat.PDF, FileFormat.CBZ, QualityPreset.FAST_COMPRESS, cbzBack, "comic") {}
            java.util.zip.ZipFile(cbzBack).use { zip ->
                assertEquals(2, zip.entries().toList().size)
            }

            // 3. EML -> HTML & ZIP (attachment extraction)
            val pngB64 = android.util.Base64.encodeToString(p1.readBytes(), android.util.Base64.NO_WRAP)
            val emlFile = File(dir, "mail.eml").apply {
                writeText(
                    "MIME-Version: 1.0\r\n" +
                        "From: sender@example.com\r\n" +
                        "Subject: =?UTF-8?B?5rWL6K+V6YKu5Lu2?=\r\n" +
                        "Content-Type: multipart/mixed; boundary=\"BOUND123\"\r\n\r\n" +
                        "--BOUND123\r\n" +
                        "Content-Type: text/html; charset=UTF-8\r\n\r\n" +
                        "<html><body><h1>邮件正文</h1><p>你好 OmniFormat</p></body></html>\r\n" +
                        "--BOUND123\r\n" +
                        "Content-Type: image/png; name=\"logo.png\"\r\n" +
                        "Content-Transfer-Encoding: base64\r\n" +
                        "Content-Disposition: attachment; filename=\"logo.png\"\r\n\r\n" +
                        "$pngB64\r\n" +
                        "--BOUND123--\r\n"
                )
            }
            val emlHtml = File(dir, "mail.html")
            engine.convert(emlFile, FileFormat.EML, FileFormat.HTML, QualityPreset.RECOMMENDED, emlHtml, "mail") {}
            assertTrue(emlHtml.readText().contains("邮件正文"))

            val emlZip = File(dir, "mail_att.zip")
            engine.convert(emlFile, FileFormat.EML, FileFormat.ZIP, QualityPreset.RECOMMENDED, emlZip, "mail") {}
            java.util.zip.ZipFile(emlZip).use { zip ->
                assertTrue(zip.getEntry("logo.png") != null)
            }

            // 4. MHTML -> PDF
            val mhtmlFile = File(dir, "page.mhtml").apply {
                writeText(
                    "MIME-Version: 1.0\r\n" +
                        "Content-Type: multipart/related; boundary=\"MHT_BOUND\"\r\n\r\n" +
                        "--MHT_BOUND\r\n" +
                        "Content-Type: text/html; charset=UTF-8\r\n\r\n" +
                        "<html><body><h2>离线网页存档</h2><p>Content saved.</p></body></html>\r\n" +
                        "--MHT_BOUND--\r\n"
                )
            }
            val mhtmlPdf = File(dir, "page.pdf")
            engine.convert(mhtmlFile, FileFormat.MHTML, FileFormat.PDF, QualityPreset.RECOMMENDED, mhtmlPdf, "page") {}
            android.os.ParcelFileDescriptor.open(mhtmlPdf, android.os.ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                android.graphics.pdf.PdfRenderer(pfd).use { assertTrue(it.pageCount >= 1) }
            }

            // 5. RTF -> TXT & DOCX
            val rtfFile = File(dir, "sample.rtf").apply {
                writeText("{\\rtf1\\ansi\\ansicpg936{\\fonttbl{\\f0 SimSun;}}Hello \\u20013?\\u25991?\\par Second line}")
            }
            val rtfTxt = File(dir, "sample_rtf.txt")
            engine.convert(rtfFile, FileFormat.RTF, FileFormat.TXT, QualityPreset.RECOMMENDED, rtfTxt, "sample") {}
            assertEquals("Hello 中文\nSecond line", rtfTxt.readText().trim())

            val rtfDocx = File(dir, "sample_rtf.docx")
            engine.convert(rtfFile, FileFormat.RTF, FileFormat.DOCX, QualityPreset.RECOMMENDED, rtfDocx, "sample") {}
            java.util.zip.ZipFile(rtfDocx).use { assertTrue(it.getEntry("word/document.xml") != null) }

            // 6. Markdown -> EPUB -> TXT & FB2 -> EPUB
            val mdFile = File(dir, "novel.md").apply {
                writeText("# 第一章 相遇\n\n这是第一章正文。\n\n## 第二章 启程\n\n这是第二章正文。")
            }
            val epubOut = File(dir, "novel.epub")
            engine.convert(mdFile, FileFormat.MARKDOWN, FileFormat.EPUB, QualityPreset.RECOMMENDED, epubOut, "novel") {}
            java.util.zip.ZipFile(epubOut).use { zip ->
                assertEquals(java.util.zip.ZipEntry.STORED, zip.getEntry("mimetype")!!.method)
                assertTrue(zip.getEntry("OEBPS/content.opf") != null)
            }
            val epubTxt = File(dir, "novel_out.txt")
            engine.convert(epubOut, FileFormat.EPUB, FileFormat.TXT, QualityPreset.RECOMMENDED, epubTxt, "novel") {}
            assertTrue(epubTxt.readText().contains("这是第一章正文"))

            val fb2File = File(dir, "tale.fb2").apply {
                writeText(
                    "<?xml version=\"1.0\" encoding=\"utf-8\"?><FictionBook><description><title-info><book-title>测试小说</book-title></title-info></description><body><section><title><p>序章</p></title><p>星辰大海</p></section></body></FictionBook>"
                )
            }
            val fb2Epub = File(dir, "tale.epub")
            engine.convert(fb2File, FileFormat.FB2, FileFormat.EPUB, QualityPreset.RECOMMENDED, fb2Epub, "tale") {}
            java.util.zip.ZipFile(fb2Epub).use { assertTrue(it.getEntry("OEBPS/chapter_001.xhtml") != null) }

            // 7. ODS -> CSV
            val odsFile = File(dir, "table.ods")
            java.util.zip.ZipOutputStream(odsFile.outputStream().buffered()).use { zos ->
                fun put(name: String, text: String) {
                    zos.putNextEntry(java.util.zip.ZipEntry(name))
                    zos.write(text.toByteArray(Charsets.UTF_8))
                    zos.closeEntry()
                }
                put("mimetype", "application/vnd.oasis.opendocument.spreadsheet")
                put("content.xml", """<?xml version="1.0" encoding="UTF-8"?><office:document-content xmlns:office="urn:oasis:names:tc:opendocument:xmlns:office:1.0" xmlns:table="urn:oasis:names:tc:opendocument:xmlns:table:1.0" xmlns:text="urn:oasis:names:tc:opendocument:xmlns:text:1.0"><office:body><office:spreadsheet><table:table table:name="Sales"><table:table-row><table:table-cell><text:p>Item</text:p></table:table-cell><table:table-cell><text:p>Price</text:p></table:table-cell></table:table-row><table:table-row><table:table-cell><text:p>Pen</text:p></table:table-cell><table:table-cell><text:p>12</text:p></table:table-cell></table:table-row></table:table></office:spreadsheet></office:body></office:document-content>""")
            }
            val odsCsv = File(dir, "table.csv")
            engine.convert(odsFile, FileFormat.ODS, FileFormat.CSV, QualityPreset.RECOMMENDED, odsCsv, "table") {}
            assertTrue(odsCsv.readText().contains("Item,Price") && odsCsv.readText().contains("Pen,12"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun imagePrivacy_exifStripAspectCropLivePhotoAndTgaPpm_workOnDevice() = runBlocking {
        val dir = File(context.cacheDir, "engine_test_p3_img").apply { mkdirs() }
        try {
            val privacyEngine = com.omniformat.app.data.engine.ImagePrivacyAndLivePhotoEngine()
            val converter = com.omniformat.app.data.engine.ImageConverter(
                com.omniformat.app.data.engine.MediaConverter(),
                privacyEngine
            )

            // 1. Lossless EXIF strip (JPG -> JPG)
            val srcJpg = File(dir, "gps_photo.jpg")
            val rectBmp = android.graphics.Bitmap.createBitmap(120, 60, android.graphics.Bitmap.Config.ARGB_8888)
            try {
                android.graphics.Canvas(rectBmp).drawColor(Color.rgb(30, 120, 210))
                srcJpg.outputStream().use { rectBmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 92, it) }
            } finally {
                rectBmp.recycle()
            }
            val srcExif = androidx.exifinterface.media.ExifInterface(srcJpg.absolutePath)
            srcExif.setAttribute(androidx.exifinterface.media.ExifInterface.TAG_MAKE, "TestBrand")
            srcExif.setAttribute(androidx.exifinterface.media.ExifInterface.TAG_MODEL, "TestPhone X")
            srcExif.setGpsInfo(android.location.Location("test").apply {
                latitude = 30.2741
                longitude = 120.1551
            })
            srcExif.saveAttributes()

            val cleanJpg = File(dir, "clean_photo.jpg")
            converter.convertSingleImage(
                sourceFile = srcJpg,
                sourceFormat = FileFormat.JPG,
                targetFormat = FileFormat.JPG,
                quality = QualityPreset.RECOMMENDED,
                outputFile = cleanJpg,
                editOptions = com.omniformat.app.domain.model.ImageEditOptions(stripExif = true),
                onProgress = {}
            )
            val cleanExif = androidx.exifinterface.media.ExifInterface(cleanJpg.absolutePath)
            assertEquals(null, cleanExif.getAttribute(androidx.exifinterface.media.ExifInterface.TAG_MAKE))
            assertEquals(null, cleanExif.getAttribute(androidx.exifinterface.media.ExifInterface.TAG_GPS_LATITUDE))

            // 2. Square 1:1 center crop (120x60 -> 60x60)
            val croppedPng = File(dir, "cropped_square.png")
            converter.convertSingleImage(
                sourceFile = srcJpg,
                sourceFormat = FileFormat.JPG,
                targetFormat = FileFormat.PNG,
                quality = QualityPreset.RECOMMENDED,
                outputFile = croppedPng,
                editOptions = com.omniformat.app.domain.model.ImageEditOptions(
                    cropAspect = com.omniformat.app.domain.model.ImageCropAspect.SQUARE
                ),
                onProgress = {}
            )
            val cropBmp = android.graphics.BitmapFactory.decodeFile(croppedPng.absolutePath)
            try {
                assertEquals(60, cropBmp.width)
                assertEquals(60, cropBmp.height)
            } finally {
                cropBmp.recycle()
            }

            // 3. Motion Photo JPG -> MP4 & ZIP, plus LIVP -> MP4 & JPG
            val fakeMp4 = byteArrayOf(
                0x00, 0x00, 0x00, 0x18,
                'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(),
                'm'.code.toByte(), 'p'.code.toByte(), '4'.code.toByte(), '2'.code.toByte(),
                0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0
            )
            val motionJpg = File(dir, "motion.jpg").apply {
                writeBytes(srcJpg.readBytes() + fakeMp4)
            }
            val extractedMp4 = File(dir, "motion.mp4")
            privacyEngine.extractLivePhoto(motionJpg, FileFormat.JPG, FileFormat.MP4, extractedMp4) {}
            assertEquals(fakeMp4.size.toLong(), extractedMp4.length())

            val livpFile = File(dir, "iphone.livp")
            java.util.zip.ZipOutputStream(livpFile.outputStream().buffered()).use { zos ->
                zos.putNextEntry(java.util.zip.ZipEntry("cover.jpg"))
                zos.write(srcJpg.readBytes())
                zos.closeEntry()
                zos.putNextEntry(java.util.zip.ZipEntry("live.mov"))
                zos.write(fakeMp4)
                zos.closeEntry()
            }
            val livpCover = File(dir, "livp_cover.png")
            privacyEngine.extractLivePhoto(livpFile, FileFormat.LIVP, FileFormat.PNG, livpCover) {}
            assertTrue(livpCover.exists() && livpCover.length() > 100)

            // 4. TGA & PPM decode -> PNG
            val tgaHeader = ByteArray(18).apply {
                this[2] = 2 // uncompressed true-color
                this[12] = 2; this[13] = 0 // w = 2
                this[14] = 2; this[15] = 0 // h = 2
                this[16] = 24 // 24bpp
            }
            val tgaPixels = ByteArray(12) { 100 }
            val tgaFile = File(dir, "tiny.tga").apply { writeBytes(tgaHeader + tgaPixels) }
            val tgaPng = File(dir, "tiny_tga.png")
            converter.convertSingleImage(tgaFile, FileFormat.TGA, FileFormat.PNG, QualityPreset.RECOMMENDED, tgaPng, onProgress = {})
            val tgaBmp = android.graphics.BitmapFactory.decodeFile(tgaPng.absolutePath)
            try {
                assertEquals(2, tgaBmp.width)
                assertEquals(2, tgaBmp.height)
            } finally {
                tgaBmp.recycle()
            }

            val ppmFile = File(dir, "tiny.ppm").apply { writeText("P3\n2 2\n255\n255 0 0 0 255 0 0 0 255 255 255 255\n") }
            val ppmPng = File(dir, "tiny_ppm.png")
            converter.convertSingleImage(ppmFile, FileFormat.PPM, FileFormat.PNG, QualityPreset.RECOMMENDED, ppmPng, onProgress = {})
            val ppmBmp = android.graphics.BitmapFactory.decodeFile(ppmPng.absolutePath)
            try {
                assertEquals(2, ppmBmp.width)
                assertEquals(2, ppmBmp.height)
            } finally {
                ppmBmp.recycle()
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun archiveExpansion_sevenZipTbz2TxzAndEncryptedZip_workOnDevice() = runBlocking {
        val dir = File(context.cacheDir, "engine_test_p3_arch").apply { mkdirs() }
        try {
            val archiveConverter = com.omniformat.app.data.engine.ArchiveConverter()
            val src = File(dir, "hello.txt").apply { writeText("OmniFormat 7Z + AES-ZIP 真机验证") }

            val out7z = File(dir, "bundle.7z")
            archiveConverter.packFiles(listOf(src to "hello.txt"), FileFormat.SEVEN_Z, QualityPreset.RECOMMENDED, out7z) {}
            assertTrue(out7z.exists() && out7z.length() > 16)

            val encZip = File(dir, "locked.zip")
            archiveConverter.packFiles(
                sources = listOf(src to "hello.txt"),
                targetFormat = FileFormat.ZIP,
                quality = QualityPreset.RECOMMENDED,
                outputFile = encZip,
                password = "device-pw"
            ) {}

            val outTxz = File(dir, "unlocked.tar.xz")
            archiveConverter.repackArchive(
                sourceFile = encZip,
                sourceFormat = FileFormat.ZIP,
                targetFormat = FileFormat.TXZ,
                quality = QualityPreset.RECOMMENDED,
                outputFile = outTxz,
                sourceDisplayName = "locked.zip",
                password = "device-pw"
            ) {}

            val restoredZip = File(dir, "restored.zip")
            archiveConverter.repackArchive(outTxz, FileFormat.TXZ, FileFormat.ZIP, QualityPreset.RECOMMENDED, restoredZip, "unlocked.tar.xz") {}
            java.util.zip.ZipFile(restoredZip).use { zip ->
                assertEquals("OmniFormat 7Z + AES-ZIP 真机验证", zip.getInputStream(zip.getEntry("hello.txt")).bufferedReader().readText())
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun routePlanner_multiHopExecutesEndToEnd_onDevice() = runBlocking {
        val dir = File(context.cacheDir, "engine_test_p3_route").apply { mkdirs() }
        try {
            val docConv = com.omniformat.app.data.engine.DocumentConverter(context)
            val office = com.omniformat.app.data.engine.OfficeDocumentEngine(docConv)
            val spec = com.omniformat.app.data.engine.SpecializedDocumentEngine(docConv, office)
            val dataConv = com.omniformat.app.data.engine.DataConverter(docConv)

            // Verify 2-hop ICS -> CSV -> XLSX
            val route1 = com.omniformat.app.domain.routing.RoutePlanner.findRoute(FileFormat.ICS, FileFormat.XLSX)
            assertEquals(listOf(FileFormat.ICS, FileFormat.CSV, FileFormat.XLSX), route1)
            val icsFile = File(dir, "events.ics").apply {
                writeText("BEGIN:VCALENDAR\r\nVERSION:2.0\r\nBEGIN:VEVENT\r\nSUMMARY:OmniFormat Sync\r\nDTSTART:20261117T100000Z\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n")
            }
            val csvMid = File(dir, "mid.csv")
            val xlsxOut = File(dir, "events.xlsx")
            dataConv.convert(icsFile, FileFormat.ICS, FileFormat.CSV, QualityPreset.RECOMMENDED, csvMid, "events") {}
            office.convertOffice(csvMid, FileFormat.CSV, FileFormat.XLSX, QualityPreset.RECOMMENDED, xlsxOut, "events") {}
            assertTrue(java.util.zip.ZipFile(xlsxOut).use { it.getEntry("xl/worksheets/sheet1.xml") != null })

            // Verify 2-hop OFD -> PDF -> CBZ
            val route2 = com.omniformat.app.domain.routing.RoutePlanner.findRoute(FileFormat.OFD, FileFormat.CBZ)
            assertEquals(listOf(FileFormat.OFD, FileFormat.PDF, FileFormat.CBZ), route2)
            val ofdFile = File(dir, "inv.ofd")
            java.util.zip.ZipOutputStream(ofdFile.outputStream().buffered()).use { zos ->
                fun put(name: String, text: String) {
                    zos.putNextEntry(java.util.zip.ZipEntry(name))
                    zos.write(text.toByteArray(Charsets.UTF_8))
                    zos.closeEntry()
                }
                put("OFD.xml", """<ofd:OFD xmlns:ofd="http://www.ofdspec.org/2016"><ofd:DocBody><ofd:DocRoot>Doc_0/Document.xml</ofd:DocRoot></ofd:DocBody></ofd:OFD>""")
                put("Doc_0/Document.xml", """<ofd:Document xmlns:ofd="http://www.ofdspec.org/2016"><ofd:CommonData><ofd:PageArea><ofd:PhysicalBox>0 0 210 140</ofd:PhysicalBox></ofd:PageArea></ofd:CommonData><ofd:Pages><ofd:Page ID="1" BaseLoc="Pages/Page_0/Content.xml"/></ofd:Pages></ofd:Document>""")
                put("Doc_0/Pages/Page_0/Content.xml", """<ofd:Page xmlns:ofd="http://www.ofdspec.org/2016"><ofd:Content><ofd:Layer ID="1"><ofd:TextObject ID="2" Boundary="20 20 120 12" Size="5"><ofd:TextCode X="0" Y="5">Multi-Hop OFD Invoice</ofd:TextCode></ofd:TextObject></ofd:Layer></ofd:Content></ofd:Page>""")
            }
            val pdfMid = File(dir, "mid.pdf")
            val cbzOut = File(dir, "inv.cbz")
            spec.convert(ofdFile, FileFormat.OFD, FileFormat.PDF, QualityPreset.RECOMMENDED, pdfMid, "inv") {}
            spec.convert(pdfMid, FileFormat.PDF, FileFormat.CBZ, QualityPreset.FAST_COMPRESS, cbzOut, "inv") {}
            assertTrue(java.util.zip.ZipFile(cbzOut).use { it.entries().toList().isNotEmpty() })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun videoToolbox_muteExtractFramesAndCompress_workOnDevice() = runBlocking {
        val dir = File(context.cacheDir, "engine_test_p3_video_tb").apply { mkdirs() }
        try {
            val videoOnlyMp4 = createTinyAvcMp4(File(dir, "tiny_vid.mp4"))
            val audioWav = createTinyWav(File(dir, "tiny_aud.wav"))
            val srcMp4 = File(dir, "muxed_src.mp4")
            val muxSession = FFmpegKit.executeWithArguments(
                arrayOf(
                    "-hide_banner", "-y",
                    "-i", videoOnlyMp4.absolutePath,
                    "-i", audioWav.absolutePath,
                    "-c:v", "copy", "-c:a", "aac", "-shortest",
                    srcMp4.absolutePath
                )
            )
            assertTrue("Mux failed: ${muxSession.output}", ReturnCode.isSuccess(muxSession.returnCode) && srcMp4.exists())

            val toolbox = com.omniformat.app.data.engine.VideoToolbox(MediaConverter())

            // 1. Native zero-reencode mute
            val mutedMp4 = File(dir, "muted.mp4")
            val muteLabel = toolbox.muteVideo(srcMp4, FileFormat.MP4, QualityPreset.RECOMMENDED, mutedMp4) {}
            assertEquals("native-mediamuxer-mute", muteLabel)
            val extractor = android.media.MediaExtractor()
            try {
                extractor.setDataSource(mutedMp4.absolutePath)
                var hasAudio = false
                var hasVideo = false
                for (i in 0 until extractor.trackCount) {
                    val mime = extractor.getTrackFormat(i).getString(android.media.MediaFormat.KEY_MIME).orEmpty()
                    if (mime.startsWith("audio/")) hasAudio = true
                    if (mime.startsWith("video/")) hasVideo = true
                }
                assertTrue(hasVideo)
                assertTrue(!hasAudio)
            } finally {
                extractor.release()
            }

            // 2. Extract keyframes -> ZIP
            val framesZip = File(dir, "frames.zip")
            val frameCount = toolbox.extractFramesToZip(srcMp4, QualityPreset.RECOMMENDED, framesZip) {}
            assertTrue(frameCount >= 1)
            java.util.zip.ZipFile(framesZip).use { zip ->
                val entries = zip.entries().toList()
                assertEquals(frameCount, entries.size)
                val bmp = zip.getInputStream(entries.first()).use { android.graphics.BitmapFactory.decodeStream(it) }
                try {
                    assertTrue(bmp != null && bmp.width > 0 && bmp.height > 0)
                } finally {
                    bmp?.recycle()
                }
            }

            // 3. Compress 480p
            val compressedMp4 = File(dir, "compressed_480p.mp4")
            toolbox.compressVideo(srcMp4, FileFormat.MP4, QualityPreset.FAST_COMPRESS, 480, compressedMp4) {}
            assertTrue(compressedMp4.exists() && compressedMp4.length() > 500L)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun officeEngine_legacyDocToDocxPdfAndText_workOnDevice() = runBlocking {
        val dir = File(context.cacheDir, "it_legacy_doc_${System.nanoTime()}").apply { mkdirs() }
        try {
            val docConverter = DocumentConverter(context)
            val officeEngine = com.omniformat.app.data.engine.OfficeDocumentEngine(docConverter)

            val docFile = File(dir, "sample_legacy.doc").apply {
                writeBytes(createMinimalOle2WordDoc("Legacy Word Heading\r中文旧版 Word 正文测试\rSecond paragraph here"))
            }
            assertEquals(FileFormat.DOC, com.omniformat.app.data.io.FormatSniffer.detect(docFile, "sample_legacy.doc", "application/msword"))

            val outDocx = File(dir, "converted.docx")
            officeEngine.convertOffice(docFile, FileFormat.DOC, FileFormat.DOCX, QualityPreset.RECOMMENDED, outDocx, "sample_legacy") {}
            assertTrue(outDocx.exists() && outDocx.length() > 200L)
            ZipFile(outDocx).use { z ->
                val xml = z.getInputStream(z.getEntry("word/document.xml")).bufferedReader().readText()
                assertTrue(xml.contains("Legacy Word Heading"))
                assertTrue(xml.contains("中文旧版 Word 正文测试"))
            }

            val outTxt = File(dir, "converted.txt")
            officeEngine.convertOffice(docFile, FileFormat.DOC, FileFormat.TXT, QualityPreset.RECOMMENDED, outTxt, "sample_legacy") {}
            assertTrue(outTxt.readText().contains("Legacy Word Heading"))
            assertTrue(outTxt.readText().contains("Second paragraph here"))

            val outPdf = File(dir, "converted.pdf")
            officeEngine.convertOffice(docFile, FileFormat.DOC, FileFormat.PDF, QualityPreset.RECOMMENDED, outPdf, "sample_legacy") {}
            assertTrue(outPdf.exists() && outPdf.length() > 500L)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun txtNovelGbkAndDocxSdtTableFixes_workEndToEndOnDevice() = runBlocking {
        val dir = File(context.cacheDir, "it_doc_fixes_${System.nanoTime()}").apply { mkdirs() }
        try {
            val docConverter = DocumentConverter(context)
            val officeEngine = com.omniformat.app.data.engine.OfficeDocumentEngine(docConverter)
            val specialized = com.omniformat.app.data.engine.SpecializedDocumentEngine(docConverter, officeEngine)

            // 1. Single-newline GBK TXT novel with full-width indent, chapter titles & illegal control chars -> EPUB
            val novelText = "楔子\n\u3000\u3000夜色微凉，风起云涌。\u000B\n" +
                "第一章 启程\n\u3000\u3000清晨第一缕阳光照在青石路上。\n\u3000\u3000“走吧。”少年轻声道。\u000C\n" +
                "第二章 风起\n\u3000\u3000山雨欲来风满楼。\n"
            val novelTxtFile = File(dir, "novel_gbk.txt").apply {
                writeBytes(novelText.toByteArray(java.nio.charset.Charset.forName("GB18030")))
            }
            val outEpub = File(dir, "novel.epub")
            specialized.convert(novelTxtFile, FileFormat.TXT, FileFormat.EPUB, QualityPreset.RECOMMENDED, outEpub, "测试小说") {}
            assertTrue(outEpub.exists() && outEpub.length() > 800L)

            ZipFile(outEpub).use { zip ->
                val ncx = zip.getInputStream(zip.getEntry("OEBPS/toc.ncx")).bufferedReader().readText()
                assertTrue(ncx.contains("楔子"))
                assertTrue(ncx.contains("第一章 启程"))
                assertTrue(ncx.contains("第二章 风起"))

                val ch2Xml = zip.getInputStream(zip.getEntry("OEBPS/chapter_002.xhtml")).bufferedReader().readText()
                // Each paragraph wrapped cleanly in its own <p> and valid XML parses without error
                assertTrue(ch2Xml.contains("<p>清晨第一缕阳光照在青石路上。</p>"))
                assertTrue(ch2Xml.contains("<p>“走吧。”少年轻声道。</p>"))
                javax.xml.parsers.DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
                    .newDocumentBuilder()
                    .parse(ch2Xml.byteInputStream(Charsets.UTF_8))
            }

            // 2. DOCX with <w:sdt> wrapped content + table -> DOCX preserves table & styles.xml
            val sdtDocx = File(dir, "sdt_table.docx")
            java.util.zip.ZipOutputStream(sdtDocx.outputStream()).use { zos ->
                zos.putNextEntry(java.util.zip.ZipEntry("word/document.xml"))
                zos.write(
                    """<?xml version="1.0" encoding="UTF-8"?>
                    <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
                      <w:body>
                        <w:sdt><w:sdtContent><w:p><w:pPr><w:pStyle w:val="Heading1"/></w:pPr><w:r><w:t>目录标题</w:t></w:r></w:p></w:sdtContent></w:sdt>
                        <w:tbl><w:tr><w:tc><w:p><w:r><w:t>列A</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>列B</w:t></w:r></w:p></w:tc></w:tr></w:tbl>
                      </w:body>
                    </w:document>""".toByteArray(Charsets.UTF_8)
                )
                zos.closeEntry()
            }
            val parsedBlocks = officeEngine.parseDocxBlocks(sdtDocx)
            assertEquals(2, parsedBlocks.size)
            assertEquals("目录标题", parsedBlocks[0].text)
            assertEquals(1, parsedBlocks[0].headingLevel)
            assertEquals(listOf(listOf("列A", "列B")), parsedBlocks[1].tableRows)

            val roundTripDocx = File(dir, "roundtrip.docx")
            officeEngine.writeDocxBlocks(parsedBlocks, roundTripDocx)
            ZipFile(roundTripDocx).use { z ->
                assertTrue(z.getEntry("word/styles.xml") != null)
                val xml = z.getInputStream(z.getEntry("word/document.xml")).bufferedReader().readText()
                assertTrue(xml.contains("<w:tbl>"))
                assertTrue(xml.contains("列A"))
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun createMinimalOle2WordDoc(text: String): ByteArray {
        val sectorSize = 512
        val textOffset = 0x0200
        val textBytes = text.toByteArray(Charsets.UTF_16LE)
        val wordStream = ByteArray(maxOf(4096, ((textOffset + textBytes.size + 511) / 512) * 512))
        System.arraycopy(textBytes, 0, wordStream, textOffset, textBytes.size)
        val wBuf = java.nio.ByteBuffer.wrap(wordStream).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        wBuf.putShort(0x00, 0xA5EC.toShort())
        wBuf.putShort(0x02, 0x00C1.toShort())
        wBuf.putShort(0x0A, 0x0200.toShort())
        wBuf.putInt(0x18, textOffset)
        wBuf.putInt(0x1C, textOffset + textBytes.size)
        wBuf.putInt(0x4C, text.length)

        val tableOut = java.io.ByteArrayOutputStream()
        tableOut.write(0x02)
        tableOut.write(java.nio.ByteBuffer.allocate(4).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(16).array())
        val pieceMeta = java.nio.ByteBuffer.allocate(16).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        pieceMeta.putInt(0)
        pieceMeta.putInt(text.length)
        pieceMeta.putShort(0)
        pieceMeta.putInt(textOffset)
        pieceMeta.putShort(0)
        tableOut.write(pieceMeta.array())
        val tableRaw = tableOut.toByteArray()
        val paddedTable = tableRaw.copyOf(4096)

        wBuf.putInt(0x01A2, 0)
        wBuf.putInt(0x01A6, tableRaw.size)

        val wordSects = wordStream.size / sectorSize
        val tableSects = paddedTable.size / sectorSize
        val wordStart = 2
        val tableStart = wordStart + wordSects

        val fat = ByteArray(sectorSize) { 0xFF.toByte() }
        val fatBuf = java.nio.ByteBuffer.wrap(fat).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        fatBuf.putInt(0, -3)
        fatBuf.putInt(4, -2)
        for (i in 0 until wordSects) {
            fatBuf.putInt((wordStart + i) * 4, if (i == wordSects - 1) -2 else wordStart + i + 1)
        }
        for (i in 0 until tableSects) {
            fatBuf.putInt((tableStart + i) * 4, if (i == tableSects - 1) -2 else tableStart + i + 1)
        }

        val dir = ByteArray(sectorSize)
        fun writeDirEntry(slot: Int, name: String, type: Int, startSect: Int, size: Int) {
            val base = slot * 128
            val nameBytes = name.toByteArray(Charsets.UTF_16LE)
            System.arraycopy(nameBytes, 0, dir, base, nameBytes.size)
            val dBuf = java.nio.ByteBuffer.wrap(dir).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            dBuf.putShort(base + 0x40, (nameBytes.size + 2).toShort())
            dir[base + 0x42] = type.toByte()
            dBuf.putInt(base + 0x74, startSect)
            dBuf.putInt(base + 0x78, size)
        }
        writeDirEntry(0, "Root Entry", 5, -2, 0)
        writeDirEntry(1, "WordDocument", 2, wordStart, wordStream.size)
        writeDirEntry(2, "1Table", 2, tableStart, paddedTable.size)

        val header = ByteArray(sectorSize)
        val magic = byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11.toByte(), 0xE0.toByte(), 0xA1.toByte(), 0xB1.toByte(), 0x1A.toByte(), 0xE1.toByte())
        System.arraycopy(magic, 0, header, 0, magic.size)
        val hBuf = java.nio.ByteBuffer.wrap(header).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        hBuf.putShort(0x18, 0x003E)
        hBuf.putShort(0x1A, 0x0003)
        hBuf.putShort(0x1C, 0xFFFE.toShort())
        hBuf.putShort(0x1E, 9)
        hBuf.putShort(0x20, 6)
        hBuf.putInt(0x2C, 1)
        hBuf.putInt(0x30, 1)
        hBuf.putInt(0x38, 4096)
        hBuf.putInt(0x3C, -2)
        hBuf.putInt(0x44, -2)
        for (i in 0 until 109) {
            hBuf.putInt(0x4C + i * 4, if (i == 0) 0 else -1)
        }

        return java.io.ByteArrayOutputStream().apply {
            write(header)
            write(fat)
            write(dir)
            write(wordStream)
            write(paddedTable)
        }.toByteArray()
    }

    @Test
    fun richDocumentEngine_bidirectionalPdfDocxWithEmbeddedImagesAndTables_worksOnDevice() = runBlocking {
        val dir = File(context.cacheDir, "test_rich_pdf_docx").apply {
            deleteRecursively()
            mkdirs()
        }
        val docConverter = DocumentConverter(context)
        val officeEngine = com.omniformat.app.data.engine.OfficeDocumentEngine(docConverter)

        try {
            val pngFile = createSamplePng(File(dir, "embed.png"))
            val pngBytes = pngFile.readBytes()

            // 1. Create a DOCX with Heading + Paragraph + Embedded Image + Table
            val sourceDocx = File(dir, "rich_source.docx")
            val sourceBlocks = listOf(
                com.omniformat.app.data.engine.OfficeDocumentEngine.DocxBlock(text = "年度图文报告", headingLevel = 1),
                com.omniformat.app.data.engine.OfficeDocumentEngine.DocxBlock(text = "这是一段包含内嵌图片的中文正文段落。"),
                com.omniformat.app.data.engine.OfficeDocumentEngine.DocxBlock(
                    imageBytes = pngBytes,
                    imageMime = "image/png",
                    imageName = "embed.png"
                ),
                com.omniformat.app.data.engine.OfficeDocumentEngine.DocxBlock(
                    tableRows = listOf(
                        listOf("模块", "状态"),
                        listOf("图文引擎", "已通过")
                    )
                )
            )
            officeEngine.writeDocxBlocks(sourceBlocks, sourceDocx)

            // 2. Convert DOCX -> PDF and verify PDF renders cleanly and contains text
            val exportedPdf = File(dir, "from_docx.pdf")
            officeEngine.convertOffice(
                sourceFile = sourceDocx,
                sourceFormat = FileFormat.DOCX,
                targetFormat = FileFormat.PDF,
                quality = QualityPreset.RECOMMENDED,
                outputFile = exportedPdf,
                baseTitle = "rich_source",
                onProgress = {}
            )
            assertTrue(exportedPdf.exists() && exportedPdf.length() > 1000L)

            // 3. Convert a PDF with embedded PDImageXObject + text -> DOCX and verify both text & image exist in output DOCX
            val pdfWithEmbeddedImg = createSampleMultiPagePdf(File(dir, "pdf_with_img.pdf"), pageCount = 1, withBitmap = true)
            val roundTripDocx = File(dir, "from_pdf.docx")
            officeEngine.convertOffice(
                sourceFile = pdfWithEmbeddedImg,
                sourceFormat = FileFormat.PDF,
                targetFormat = FileFormat.DOCX,
                quality = QualityPreset.RECOMMENDED,
                outputFile = roundTripDocx,
                baseTitle = "pdf_with_img",
                onProgress = {}
            )
            assertTrue(roundTripDocx.exists() && roundTripDocx.length() > 1000L)
            val parsedFromPdfDocx = officeEngine.parseDocxBlocks(roundTripDocx)
            assertTrue("PDF -> DOCX should preserve embedded image", parsedFromPdfDocx.any { it.imageBytes != null && it.imageBytes!!.isNotEmpty() })

            // 4. Scanned / graphic-only PDF (zero text stream) -> DOCX should fallback to page rendering so DOCX is never blank
            val scannedPdf = File(dir, "scanned_only.pdf")
            val pdfDoc = PdfDocument()
            try {
                val page = pdfDoc.startPage(PdfDocument.PageInfo.Builder(300, 400, 1).create())
                page.canvas.drawColor(Color.WHITE)
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLUE }
                page.canvas.drawCircle(150f, 200f, 80f, p)
                pdfDoc.finishPage(page)
                scannedPdf.outputStream().use { pdfDoc.writeTo(it) }
            } finally {
                pdfDoc.close()
            }
            val scannedDocx = File(dir, "scanned_out.docx")
            officeEngine.convertOffice(
                sourceFile = scannedPdf,
                sourceFormat = FileFormat.PDF,
                targetFormat = FileFormat.DOCX,
                quality = QualityPreset.RECOMMENDED,
                outputFile = scannedDocx,
                baseTitle = "scanned_only",
                onProgress = {}
            )
            val scannedBlocks = officeEngine.parseDocxBlocks(scannedDocx)
            assertTrue("Scanned PDF -> DOCX should embed rendered page image", scannedBlocks.any { it.imageBytes != null && it.imageBytes!!.isNotEmpty() })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun batch1Fixes_singleImageEditToPdf_multiSheetXlsx_tgaFlip_16bitPpm_and_libx264_workOnDevice() = runBlocking {
        val dir = File(context.cacheDir, "engine_test_batch1").apply {
            deleteRecursively()
            mkdirs()
        }
        try {
            // 1. C-06: Single image -> PDF honors ImageEditOptions (grayscale + 90 deg rotation -> landscape page)
            val portraitPng = File(dir, "portrait_red.png")
            val bmp = android.graphics.Bitmap.createBitmap(60, 120, android.graphics.Bitmap.Config.ARGB_8888)
            try {
                bmp.eraseColor(Color.rgb(220, 40, 30))
                portraitPng.outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            } finally {
                bmp.recycle()
            }

            val editedPdf = File(dir, "edited_landscape.pdf")
            ImageConverter().convertSingleImage(
                sourceFile = portraitPng,
                sourceFormat = FileFormat.PNG,
                targetFormat = FileFormat.PDF,
                quality = QualityPreset.RECOMMENDED,
                outputFile = editedPdf,
                editOptions = com.omniformat.app.domain.model.ImageEditOptions(
                    grayscale = true,
                    rotation = com.omniformat.app.domain.model.ImageRotationOption.ROTATE_90_RIGHT
                ),
                onProgress = {}
            )
            assertTrue(editedPdf.exists() && editedPdf.length() > 500L)
            ParcelFileDescriptor.open(editedPdf, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    assertEquals(1, renderer.pageCount)
                    renderer.openPage(0).use { page ->
                        assertTrue(
                            "Rotated 60x120 -> 120x60 image should produce landscape PDF page, got ${page.width}x${page.height}",
                            page.width > page.height
                        )
                        val rendered = android.graphics.Bitmap.createBitmap(page.width, page.height, android.graphics.Bitmap.Config.ARGB_8888)
                        try {
                            rendered.eraseColor(Color.WHITE)
                            page.render(rendered, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            val center = rendered.getPixel(page.width / 2, page.height / 2)
                            val r = Color.red(center)
                            val g = Color.green(center)
                            val b = Color.blue(center)
                            assertTrue(
                                "Single image -> PDF with grayscale=true must render grayscale, got ($r,$g,$b)",
                                kotlin.math.abs(r - g) <= 3 && kotlin.math.abs(g - b) <= 3 && r < 220
                            )
                        } finally {
                            rendered.recycle()
                        }
                    }
                }
            }

            // 2. C-04 & C-05: Multi-sheet XLS (HTML multi-table) -> XLSX preserves all sheets and safe literals
            val docConverter = DocumentConverter(context)
            val office = com.omniformat.app.data.engine.OfficeDocumentEngine(docConverter)
            val multiHtmlXls = File(dir, "multi.xls").apply {
                writeText(
                    """
                    <html><body>
                      <table><tr><th>Key</th><th>Val</th></tr><tr><td>Ratio</td><td>0.5</td></tr><tr><td>ZipCode</td><td>00123</td></tr></table>
                      <table><tr><th>Dept</th><th>Count</th></tr><tr><td>QA</td><td>7</td></tr></table>
                    </body></html>
                    """.trimIndent(),
                    Charsets.UTF_8
                )
            }
            val multiXlsx = File(dir, "multi_out.xlsx")
            office.convertOffice(multiHtmlXls, FileFormat.XLS, FileFormat.XLSX, QualityPreset.RECOMMENDED, multiXlsx, "multi") {}
            val parsedSheets = office.parseXlsxSheets(multiXlsx)
            assertEquals("Multi-sheet XLS -> XLSX must preserve both sheets", 2, parsedSheets.size)
            assertEquals("00123", parsedSheets[0].rows[2][1])
            assertEquals("7", parsedSheets[1].rows[1][1])

            // 3. C-08: TGA horizontal rightOrigin (0x10) flips pixels correctly + 16-bit P6 PPM decodes cleanly
            val tgaBytes = ByteArray(18 + 2 * 1 * 3).apply {
                this[2] = 2 // uncompressed RGB
                this[12] = 2 // width = 2
                this[14] = 1 // height = 1
                this[16] = 24 // 24 bpp
                this[17] = (0x20 or 0x10).toByte() // topOrigin + rightOrigin
                // First pixel in file (stored right-to-left => should land at x=1): Blue (BGR: 255,0,0)
                this[18] = 255.toByte(); this[19] = 0; this[20] = 0
                // Second pixel in file (should land at x=0): Red (BGR: 0,0,255)
                this[21] = 0; this[22] = 0; this[23] = 255.toByte()
            }
            val decodedTga = com.omniformat.app.data.engine.ImagePrivacyAndLivePhotoEngine.decodeTga(tgaBytes)!!
            try {
                assertEquals(2, decodedTga.width)
                assertEquals(Color.RED, decodedTga.getPixel(0, 0))
                assertEquals(Color.BLUE, decodedTga.getPixel(1, 0))
            } finally {
                decodedTga.recycle()
            }

            val ppm16Header = "P6\n2 1\n65535\n".toByteArray(Charsets.US_ASCII)
            val ppm16Pixels = byteArrayOf(
                0xFF.toByte(), 0xFF.toByte(), 0x00, 0x00, 0x00, 0x00, // pixel 0: pure red
                0x00, 0x00, 0xFF.toByte(), 0xFF.toByte(), 0x00, 0x00  // pixel 1: pure green
            )
            val decodedPpm16 = com.omniformat.app.data.engine.ImagePrivacyAndLivePhotoEngine.decodePpm(ppm16Header + ppm16Pixels)!!
            try {
                assertEquals(2, decodedPpm16.width)
                assertTrue(Color.red(decodedPpm16.getPixel(0, 0)) >= 250 && Color.green(decodedPpm16.getPixel(0, 0)) <= 5)
                assertTrue(Color.green(decodedPpm16.getPixel(1, 0)) >= 250 && Color.red(decodedPpm16.getPixel(1, 0)) <= 5)
            } finally {
                decodedPpm16.recycle()
            }

            // 4. C-07: HEIC Motion Photo -> MP4 extraction works on device
            val heicPrefix = ByteArray(48).apply {
                this[3] = 24
                "ftypheic".toByteArray(Charsets.US_ASCII).copyInto(this, 4)
            }
            val realMp4Bytes = createTinyAvcMp4(File(dir, "embedded_clip.mp4")).readBytes()
            val heicMotionFile = File(dir, "live.heic").apply { writeBytes(heicPrefix + realMp4Bytes) }
            val extractedMp4 = File(dir, "live_out.mp4")
            com.omniformat.app.data.engine.ImagePrivacyAndLivePhotoEngine().extractLivePhoto(
                sourceFile = heicMotionFile,
                sourceFormat = FileFormat.HEIC,
                targetFormat = FileFormat.MP4,
                outputFile = extractedMp4,
                onProgress = {}
            )
            assertEquals(realMp4Bytes.size.toLong(), extractedMp4.length())

            // 5. C-03: FFmpegKit full-gpl libx264 + libvpx real encoders verified on emulator
            val encoders = FFmpegKit.execute("-hide_banner -encoders").output.orEmpty()
            assertTrue("Expected libx264 in ffmpeg-kit-full-gpl", encoders.contains("libx264"))
            assertTrue("Expected libvpx in ffmpeg-kit-full-gpl", encoders.contains("libvpx"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun batch2Fixes_ofdVectorRender_longPdfTable_svgBmpIcoExifPdfCompress_mkvFrames_and_gbkEncryptedZip_workOnDevice() = runBlocking {
        val dir = File(context.cacheDir, "engine_test_batch2").apply {
            deleteRecursively()
            mkdirs()
        }
        try {
            val docConverter = DocumentConverter(context)
            val office = com.omniformat.app.data.engine.OfficeDocumentEngine(docConverter)
            val specialized = com.omniformat.app.data.engine.SpecializedDocumentEngine(docConverter, office)

            // 1. C-10: OFD with FillColor + CTM + elliptical arc A renders colored vector pixels
            val ofdFile = File(dir, "vector_stamp.ofd")
            java.util.zip.ZipOutputStream(ofdFile.outputStream()).use { zos ->
                zos.putNextEntry(java.util.zip.ZipEntry("ofd.xml"))
                zos.write(
                    """<?xml version="1.0" encoding="UTF-8"?>
                    <ofd:OFD xmlns:ofd="http://www.ofdspec.org/2016">
                      <ofd:DocBody><ofd:DocRoot>Doc_0/Document.xml</ofd:DocRoot></ofd:DocBody>
                    </ofd:OFD>""".toByteArray(Charsets.UTF_8)
                )
                zos.closeEntry()
                zos.putNextEntry(java.util.zip.ZipEntry("Doc_0/Document.xml"))
                zos.write(
                    """<?xml version="1.0" encoding="UTF-8"?>
                    <ofd:Document xmlns:ofd="http://www.ofdspec.org/2016">
                      <ofd:CommonData><ofd:PageArea><ofd:PhysicalBox>0 0 60 60</ofd:PhysicalBox></ofd:PageArea></ofd:CommonData>
                      <ofd:Pages><ofd:Page ID="1" BaseLoc="Pages/Page_0/Content.xml"/></ofd:Pages>
                    </ofd:Document>""".toByteArray(Charsets.UTF_8)
                )
                zos.closeEntry()
                zos.putNextEntry(java.util.zip.ZipEntry("Doc_0/Pages/Page_0/Content.xml"))
                zos.write(
                    """<?xml version="1.0" encoding="UTF-8"?>
                    <ofd:Page xmlns:ofd="http://www.ofdspec.org/2016">
                      <ofd:Content><ofd:Layer ID="1">
                        <ofd:PathObject ID="10" Boundary="10 10 40 40" Fill="true" Stroke="false" CTM="1 0 0 1 0 0">
                          <ofd:FillColor Value="220 30 30"/>
                          <ofd:AbbreviatedData>M 20 5 A 15 15 0 1 1 20 35 A 15 15 0 1 1 20 5 C</ofd:AbbreviatedData>
                        </ofd:PathObject>
                      </ofd:Layer></ofd:Content>
                    </ofd:Page>""".toByteArray(Charsets.UTF_8)
                )
                zos.closeEntry()
            }
            val ofdPng = File(dir, "vector_stamp.png")
            specialized.convert(ofdFile, FileFormat.OFD, FileFormat.PNG, QualityPreset.RECOMMENDED, ofdPng, "stamp") {}
            val ofdBmp = android.graphics.BitmapFactory.decodeFile(ofdPng.absolutePath)!!
            try {
                val centerPixel = ofdBmp.getPixel(ofdBmp.width / 2, ofdBmp.height / 2)
                assertTrue(
                    "OFD filled arc path should render red center pixel, got (${Color.red(centerPixel)},${Color.green(centerPixel)},${Color.blue(centerPixel)})",
                    Color.red(centerPixel) > 180 && Color.green(centerPixel) < 80
                )
            } finally {
                ofdBmp.recycle()
            }

            // 2. C-14: Long multi-row CJK table spans multiple PDF pages cleanly
            val longRows = buildList {
                add(listOf("编号", "商品名称", "备注信息"))
                repeat(45) { idx ->
                    add(listOf("${idx + 1}", "中文测试商品条目 #$idx", "表格自动分页并重复表头验证"))
                }
            }
            val tablePdf = File(dir, "long_table.pdf")
            docConverter.renderRichBlocksToPdf(
                blocks = listOf(com.omniformat.app.data.engine.OfficeDocumentEngine.DocxBlock(tableRows = longRows)),
                quality = QualityPreset.RECOMMENDED,
                outputFile = tablePdf,
                landscape = false,
                onProgress = {}
            )
            ParcelFileDescriptor.open(tablePdf, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    assertTrue("45-row CJK table should paginate to >= 2 PDF pages, got ${renderer.pageCount}", renderer.pageCount >= 2)
                }
            }

            // 3. C-15: SVG without viewBox fills canvas cleanly
            val noViewBoxSvg = File(dir, "noviewbox.svg").apply {
                writeText("""<svg xmlns="http://www.w3.org/2000/svg" width="80" height="80"><rect width="80" height="80" fill="#1E88E5"/></svg>""")
            }
            val svgOutPng = File(dir, "noviewbox.png")
            ImageConverter().convertSingleImage(noViewBoxSvg, FileFormat.SVG, FileFormat.PNG, QualityPreset.RECOMMENDED, svgOutPng) {}
            val svgBmp = android.graphics.BitmapFactory.decodeFile(svgOutPng.absolutePath)!!
            try {
                val p = svgBmp.getPixel(svgBmp.width / 2, svgBmp.height / 2)
                assertTrue("SVG without viewBox must render blue center, got (${Color.red(p)},${Color.green(p)},${Color.blue(p)})", Color.blue(p) > 180 && Color.red(p) < 80)
            } finally {
                svgBmp.recycle()
            }

            // 4. C-15: 32-bit BMP uses BITMAPV4HEADER (108B) + BI_BITFIELDS preserving alpha
            val alphaBmp = android.graphics.Bitmap.createBitmap(16, 16, android.graphics.Bitmap.Config.ARGB_8888)
            val bmpOut = File(dir, "alpha32.bmp")
            try {
                alphaBmp.eraseColor(Color.argb(0, 0, 0, 0))
                alphaBmp.setPixel(8, 8, Color.argb(128, 200, 50, 40))
                bmpOut.outputStream().use { com.omniformat.app.data.engine.ImageCodecSupport.writeBmp(alphaBmp, it) }
            } finally {
                alphaBmp.recycle()
            }
            val bmpHdr = bmpOut.readBytes()
            val dibSize = (bmpHdr[14].toInt() and 0xFF) or ((bmpHdr[15].toInt() and 0xFF) shl 8)
            val compression = (bmpHdr[30].toInt() and 0xFF) or ((bmpHdr[31].toInt() and 0xFF) shl 8)
            assertEquals("32-bit alpha BMP must write BITMAPV4HEADER (108B)", 108, dibSize)
            assertEquals("32-bit alpha BMP must use BI_BITFIELDS (3)", 3, compression)
            val decodedBmp = android.graphics.BitmapFactory.decodeFile(bmpOut.absolutePath)!!
            try {
                assertEquals(0, Color.alpha(decodedBmp.getPixel(0, 0)))
                assertTrue(Color.alpha(decodedBmp.getPixel(8, 8)) in 110..145)
            } finally {
                decodedBmp.recycle()
            }

            // 5. C-15: 24-bit DIB ICO applies 1-bit AND transparency mask
            val icoFile = File(dir, "masked24.ico")
            val dibOut = java.io.ByteArrayOutputStream().apply {
                val hdr = ByteArray(40)
                val bb = java.nio.ByteBuffer.wrap(hdr).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                bb.putInt(0, 40) // BITMAPINFOHEADER
                bb.putInt(4, 2)  // width = 2
                bb.putInt(8, 4)  // height * 2 = 4 (XOR + AND)
                bb.putShort(12, 1)
                bb.putShort(14, 24) // 24-bit RGB
                write(hdr)
                // XOR image (2 rows bottom-up, row stride 8 bytes: 2*3=6 + 2 pad)
                // Bottom row (y=1): red, red
                write(byteArrayOf(0, 0, 255.toByte(), 0, 0, 255.toByte(), 0, 0))
                // Top row (y=0): red, red
                write(byteArrayOf(0, 0, 255.toByte(), 0, 0, 255.toByte(), 0, 0))
                // AND mask (2 rows bottom-up, row stride 4 bytes, MSB first: bit=1 => transparent)
                // Bottom row (y=1): x=0 opaque (0), x=1 opaque (0) -> 0x00
                write(byteArrayOf(0x00, 0, 0, 0))
                // Top row (y=0): x=0 transparent (1), x=1 opaque (0) -> 0x80
                write(byteArrayOf(0x80.toByte(), 0, 0, 0))
            }.toByteArray()
            val icoHeader = ByteArray(22).apply {
                val bb = java.nio.ByteBuffer.wrap(this).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                bb.putShort(2, 1) // type=1
                bb.putShort(4, 1) // count=1
                this[6] = 2 // w
                this[7] = 2 // h
                bb.putShort(10, 1)
                bb.putShort(12, 24)
                bb.putInt(14, dibOut.size)
                bb.putInt(18, 22)
            }
            icoFile.writeBytes(icoHeader + dibOut)
            val decodedIco = com.omniformat.app.data.engine.ImageCodecSupport.decodeIco(icoFile, 256)!!
            try {
                assertEquals("Masked top-left ICO pixel must be transparent", 0, Color.alpha(decodedIco.getPixel(0, 0)))
                assertEquals("Unmasked top-right ICO pixel must be opaque", 255, Color.alpha(decodedIco.getPixel(1, 0)))
            } finally {
                decodedIco.recycle()
            }

            // 6. C-15: Lossless JPEG EXIF strip removes GPS/Make/COM while keeping Orientation=6
            val rawJpg = File(dir, "with_exif.jpg")
            val jBmp = android.graphics.Bitmap.createBitmap(32, 32, android.graphics.Bitmap.Config.ARGB_8888)
            try {
                jBmp.eraseColor(Color.GREEN)
                rawJpg.outputStream().use { jBmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, it) }
            } finally {
                jBmp.recycle()
            }
            val exif = androidx.exifinterface.media.ExifInterface(rawJpg.absolutePath)
            exif.setAttribute(androidx.exifinterface.media.ExifInterface.TAG_MAKE, "SecretCamera")
            exif.setAttribute(androidx.exifinterface.media.ExifInterface.TAG_ORIENTATION, androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_90.toString())
            exif.saveAttributes()

            val strippedJpg = File(dir, "stripped.jpg")
            val strippedOk = com.omniformat.app.data.engine.ImagePrivacyAndLivePhotoEngine().stripExifLossless(rawJpg, strippedJpg, FileFormat.JPG)
            assertTrue("stripExifLossless must succeed on valid JPEG", strippedOk)
            val cleanExif = androidx.exifinterface.media.ExifInterface(strippedJpg.absolutePath)
            assertNull("Make tag must be stripped", cleanExif.getAttribute(androidx.exifinterface.media.ExifInterface.TAG_MAKE))
            assertEquals(
                "Orientation=6 must be preserved",
                androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_90,
                cleanExif.getAttributeInt(androidx.exifinterface.media.ExifInterface.TAG_ORIENTATION, -1)
            )

            // 7. C-16: VideoToolbox.extractFramesToZip extracts frames from MKV (FFmpeg fallback capable)
            val sampleMp4 = createTinyAvcMp4(File(dir, "clip_src.mp4"))
            val sampleMkv = File(dir, "clip_src.mkv")
            val mkvSession = FFmpegKit.executeWithArguments(
                arrayOf("-hide_banner", "-y", "-i", sampleMp4.absolutePath, "-c", "copy", sampleMkv.absolutePath)
            )
            assertTrue("Muxing test MKV failed", com.arthenica.ffmpegkit.ReturnCode.isSuccess(mkvSession.returnCode))
            val framesZip = File(dir, "mkv_frames.zip")
            val frameCount = com.omniformat.app.data.engine.VideoToolbox(MediaConverter()).extractFramesToZip(
                sourceFile = sampleMkv,
                quality = QualityPreset.FAST_COMPRESS,
                outputZip = framesZip,
                onProgress = {}
            )
            assertTrue("Expected >= 1 frame from MKV, got $frameCount", frameCount >= 1)

            // 8. C-17: Encrypted GBK-filename ZIP extracts with exact Chinese filename via zip4j
            val plainCnFile = File(dir, "cn_payload.txt").apply { writeText("GBK encrypted zip content") }
            val gbkZip = File(dir, "encrypted_gbk.zip")
            net.lingala.zip4j.ZipFile(gbkZip, "pass123".toCharArray()).apply {
                charset = java.nio.charset.Charset.forName("GB18030")
                val params = net.lingala.zip4j.model.ZipParameters().apply {
                    isEncryptFiles = true
                    encryptionMethod = net.lingala.zip4j.model.enums.EncryptionMethod.ZIP_STANDARD
                    fileNameInZip = "测试中文文档.txt"
                }
                addFile(plainCnFile, params)
            }
            val repackedTar = File(dir, "repacked_gbk.tar")
            com.omniformat.app.data.engine.ArchiveConverter().repackArchive(
                sourceFile = gbkZip,
                sourceFormat = FileFormat.ZIP,
                targetFormat = FileFormat.TAR,
                quality = QualityPreset.RECOMMENDED,
                outputFile = repackedTar,
                sourceDisplayName = gbkZip.name,
                password = "pass123",
                onProgress = {}
            )
            val tarText = String(repackedTar.readBytes(), Charsets.UTF_8)
            assertTrue("Repacked TAR from encrypted GBK ZIP must preserve Chinese filename", tarText.contains("测试中文文档.txt"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun phaseA_pdfDocxRoundTripVisualVerification() = runBlocking {
        val dir = File(context.cacheDir, "engine_test_phaseA_visual").apply { deleteRecursively(); mkdirs() }
        val proofDir = File(context.externalCacheDir ?: context.cacheDir, "visual_proof").apply {
            deleteRecursively()
            mkdirs()
        }
        try {
            val docConv = com.omniformat.app.data.engine.DocumentConverter(context)
            val office = com.omniformat.app.data.engine.OfficeDocumentEngine(docConv)

            fun makeLabeledDiagramPng(w: Int, h: Int, bgColor: Int, borderColor: Int, label: String): ByteArray {
                val bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
                try {
                    val c = android.graphics.Canvas(bmp)
                    c.drawColor(bgColor)
                    val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = borderColor
                        style = Paint.Style.STROKE
                        strokeWidth = 8f
                    }
                    c.drawRect(8f, 8f, w - 8f, h - 8f, border)
                    val circlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = borderColor }
                    c.drawCircle(52f, h / 2f, 24f, circlePaint)
                    val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = Color.WHITE
                        textSize = 21f
                        typeface = android.graphics.Typeface.DEFAULT_BOLD
                    }
                    c.drawText(label, 84f, h / 2f + 8f, textPaint)
                    val baos = java.io.ByteArrayOutputStream()
                    bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, baos)
                    return baos.toByteArray()
                } finally {
                    bmp.recycle()
                }
            }

            val fig1Bytes = makeLabeledDiagramPng(440, 200, Color.parseColor("#2563EB"), Color.parseColor("#93C5FD"), "FIG 1: TOP-LEFT")
            val fig2Bytes = makeLabeledDiagramPng(600, 220, Color.parseColor("#059669"), Color.parseColor("#6EE7B7"), "FIG 2: MID-CENTER")
            val fig3Bytes = makeLabeledDiagramPng(360, 180, Color.parseColor("#D97706"), Color.parseColor("#FDE68A"), "FIG 3: BOTTOM-RIGHT")

            val sourceBlocks = listOf(
                com.omniformat.app.data.engine.OfficeDocumentEngine.DocxBlock(
                    text = "OmniFormat 图文排版保真测试报告",
                    headingLevel = 1,
                    isBold = true,
                    fontSizePt = 18f,
                    textColorHex = "1D4ED8",
                    alignment = 1,
                    pageWidthPt = 595.3f,
                    pageHeightPt = 841.9f,
                    pageMarginH = 48f,
                    pageMarginV = 48f
                ),
                com.omniformat.app.data.engine.OfficeDocumentEngine.DocxBlock(
                    text = "2026-12-08 · 离线文档引擎验证",
                    isItalic = true,
                    fontSizePt = 10f,
                    textColorHex = "64748B",
                    alignment = 2
                ),
                com.omniformat.app.data.engine.OfficeDocumentEngine.DocxBlock(
                    text = "本段落包含中文首行缩进，并混排了加粗重点与红色警示文字，以及 English Mixed Typography 用于核验中英文混排断行与字体样式还原效果。",
                    runs = listOf(
                        com.omniformat.app.data.engine.OfficeDocumentEngine.TextRun("本段落包含中文首行缩进，并混排了"),
                        com.omniformat.app.data.engine.OfficeDocumentEngine.TextRun("加粗重点", isBold = true),
                        com.omniformat.app.data.engine.OfficeDocumentEngine.TextRun("与"),
                        com.omniformat.app.data.engine.OfficeDocumentEngine.TextRun("红色警示文字", isBold = true, colorHex = "DC2626"),
                        com.omniformat.app.data.engine.OfficeDocumentEngine.TextRun("，以及 "),
                        com.omniformat.app.data.engine.OfficeDocumentEngine.TextRun("English Mixed Typography", isItalic = true),
                        com.omniformat.app.data.engine.OfficeDocumentEngine.TextRun(" 用于核验中英文混排断行与字体样式还原效果。")
                    ),
                    fontSizePt = 11f,
                    firstLineIndentPt = 22f
                ),
                com.omniformat.app.data.engine.OfficeDocumentEngine.DocxBlock(
                    imageBytes = fig1Bytes,
                    imageMime = "image/png",
                    imageName = "fig1_left.png",
                    imageWidthPt = 220f,
                    imageHeightPt = 100f,
                    imageAlignment = 0
                ),
                com.omniformat.app.data.engine.OfficeDocumentEngine.DocxBlock(
                    text = "一、数据表格与结构保真验证",
                    headingLevel = 2,
                    isBold = true,
                    fontSizePt = 14.5f
                ),
                com.omniformat.app.data.engine.OfficeDocumentEngine.DocxBlock(
                    tableRows = listOf(
                        listOf("模块", "核心优化项说明", "验证状态"),
                        listOf("PDF解析", "按 CTM 与 Y 坐标精准交错插图与文本", "通过"),
                        listOf("DOCX渲染", "支持真实 A4 点数与混排 Run 样式", "通过")
                    ),
                    tableColWidthFractions = listOf(0.22f, 0.56f, 0.22f)
                ),
                com.omniformat.app.data.engine.OfficeDocumentEngine.DocxBlock(
                    imageBytes = fig2Bytes,
                    imageMime = "image/png",
                    imageName = "fig2_center.png",
                    imageWidthPt = 300f,
                    imageHeightPt = 110f,
                    imageAlignment = 1
                ),
                com.omniformat.app.data.engine.OfficeDocumentEngine.DocxBlock(
                    text = "二、右对齐插图与尾段位置校验",
                    headingLevel = 3,
                    isBold = true,
                    fontSizePt = 12.5f
                ),
                com.omniformat.app.data.engine.OfficeDocumentEngine.DocxBlock(
                    text = "第一条列表项验证有序编号保留",
                    isBullet = true,
                    listMarker = "1.",
                    fontSizePt = 11f
                ),
                com.omniformat.app.data.engine.OfficeDocumentEngine.DocxBlock(
                    imageBytes = fig3Bytes,
                    imageMime = "image/png",
                    imageName = "fig3_right.png",
                    imageWidthPt = 180f,
                    imageHeightPt = 90f,
                    imageAlignment = 2
                ),
                com.omniformat.app.data.engine.OfficeDocumentEngine.DocxBlock(
                    text = "尾段正文：该段文字必须稳稳位于图三下方，证明 PDF 转 DOCX 不会把中间图片全部堆到页尾。",
                    fontSizePt = 11f
                )
            )

            // Step 0: Write source DOCX
            val srcDocx = File(dir, "source_rich.docx")
            office.writeDocxBlocks(sourceBlocks, srcDocx)

            // Step 1: DOCX -> PDF
            val pdf1 = File(dir, "step1_docx_to_pdf.pdf")
            office.convertOffice(srcDocx, FileFormat.DOCX, FileFormat.PDF, QualityPreset.RECOMMENDED, pdf1, "rich") {}
            android.os.ParcelFileDescriptor.open(pdf1, android.os.ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                android.graphics.pdf.PdfRenderer(pfd).use { renderer ->
                    assertTrue("DOCX->PDF must produce >=1 page", renderer.pageCount >= 1)
                    renderer.openPage(0).use { p0 ->
                        assertEquals("PDF page width must be standard A4 (~595pt), not inflated", 595f, p0.width.toFloat(), 5f)
                        assertEquals("PDF page height must be standard A4 (~842pt), not inflated", 842f, p0.height.toFloat(), 5f)
                    }
                    renderAllPdfPagesToPng(renderer, proofDir, "step1_docx_to_pdf")
                }
            }

            // Step 2: PDF -> DOCX (coordinate-aware layout + image interleaving + font/color/table recovery)
            val docx2 = File(dir, "step2_pdf_to_docx.docx")
            office.convertOffice(pdf1, FileFormat.PDF, FileFormat.DOCX, QualityPreset.RECOMMENDED, docx2, "rich") {}
            val recovered = office.parseDocxBlocks(docx2)

            // Step 3: Always render Round-trip DOCX -> PDF first so visual comparison PNGs are always captured
            val pdf3 = File(dir, "step3_roundtrip.pdf")
            office.convertOffice(docx2, FileFormat.DOCX, FileFormat.PDF, QualityPreset.RECOMMENDED, pdf3, "rich_rt") {}
            android.os.ParcelFileDescriptor.open(pdf3, android.os.ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                android.graphics.pdf.PdfRenderer(pfd).use { renderer ->
                    assertTrue("Round-trip DOCX->PDF must produce >=1 page", renderer.pageCount >= 1)
                    renderAllPdfPagesToPng(renderer, proofDir, "step3_roundtrip_pdf")
                }
            }

            val debugSummary = recovered.mapIndexed { i, b ->
                when {
                    b.imageBytes != null -> "[$i:IMG align=${b.imageAlignment} w=${b.imageWidthPt?.toInt()} h=${b.imageHeightPt?.toInt()}]"
                    b.tableRows.isNotEmpty() -> "[$i:TBL ${b.tableRows.size}x${b.tableRows.firstOrNull()?.size} ${b.tableRows.firstOrNull()}]"
                    else -> "[$i:H${b.headingLevel} a=${b.alignment} sz=${b.fontSizePt} c=${b.textColorHex} '${b.text.take(36)}']"
                }
            }.joinToString(" | ")

            val imgIndices = recovered.mapIndexedNotNull { i, b -> if (b.imageBytes != null) i else null }
            assertEquals("PDF->DOCX must recover all 3 embedded figures. Recovered: $debugSummary", 3, imgIndices.size)

            val titleIdx = recovered.indexOfFirst { it.text.contains("图文排版保真测试报告") || it.text.contains("OmniFormat") }
            val sec1Idx = recovered.indexOfFirst { it.text.contains("数据表格") }
            val sec2Idx = recovered.indexOfFirst { it.text.contains("右对齐插图") }
            val closingIdx = recovered.indexOfFirst { it.text.contains("尾段正文") }
            assertTrue("Expected title block. Recovered: $debugSummary", titleIdx >= 0)
            assertTrue("Expected section 1 heading. Recovered: $debugSummary", sec1Idx >= 0)
            assertTrue("Expected section 2 heading. Recovered: $debugSummary", sec2Idx >= 0)
            assertTrue("Expected closing paragraph. Recovered: $debugSummary", closingIdx >= 0)

            // CRITICAL: Assert exact interleaving order (no images dumped to bottom of page!)
            assertTrue("FIG 1 (${imgIndices[0]}) must appear after title ($titleIdx) and BEFORE Section 1 ($sec1Idx). Recovered: $debugSummary", imgIndices[0] in (titleIdx + 1) until sec1Idx)
            assertTrue("FIG 2 (${imgIndices[1]}) must appear after Section 1 ($sec1Idx) and BEFORE Section 2 ($sec2Idx). Recovered: $debugSummary", imgIndices[1] in (sec1Idx + 1) until sec2Idx)
            assertTrue("FIG 3 (${imgIndices[2]}) must appear after Section 2 ($sec2Idx) and BEFORE Closing Para ($closingIdx). Recovered: $debugSummary", imgIndices[2] in (sec2Idx + 1) until closingIdx)

            // Assert image alignments & display widths preserved from PDF CTM
            assertEquals("FIG 1 must remain LEFT aligned. Recovered: $debugSummary", 0, recovered[imgIndices[0]].imageAlignment)
            assertEquals("FIG 2 must remain CENTER aligned. Recovered: $debugSummary", 1, recovered[imgIndices[1]].imageAlignment)
            assertEquals("FIG 3 must remain RIGHT aligned. Recovered: $debugSummary", 2, recovered[imgIndices[2]].imageAlignment)
            assertEquals(220f, recovered[imgIndices[0]].imageWidthPt ?: 0f, 14f)
            assertEquals(300f, recovered[imgIndices[1]].imageWidthPt ?: 0f, 14f)
            assertEquals(180f, recovered[imgIndices[2]].imageWidthPt ?: 0f, 14f)

            // Assert typography: centered H1 title + heading hierarchy + table
            assertEquals("Title must stay centered. Recovered: $debugSummary", 1, recovered[titleIdx].alignment)
            assertEquals("Title must stay H1. Recovered: $debugSummary", 1, recovered[titleIdx].headingLevel)
            assertTrue("Section 1 must remain heading. Recovered: $debugSummary", recovered[sec1Idx].headingLevel in 1..3)
            assertTrue("Table must be recovered in PDF->DOCX. Recovered: $debugSummary", recovered.any { it.tableRows.size >= 2 })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun packageB_mediaAndImageFeatures_workOnDevice() = runBlocking {
        val dir = File(context.cacheDir, "engine_test_package_b").apply { mkdirs() }
        try {
            val mediaConverter = MediaConverter()
            val imageConverter = ImageConverter()
            val videoToolbox = com.omniformat.app.data.engine.VideoToolbox(mediaConverter)

            // 1. Transparent PNG -> JPG with custom background matte color (black & royal blue)
            val alphaPng = File(dir, "transparent_logo.png")
            val alphaBmp = android.graphics.Bitmap.createBitmap(128, 128, android.graphics.Bitmap.Config.ARGB_8888)
            try {
                alphaBmp.eraseColor(Color.TRANSPARENT)
                val c = android.graphics.Canvas(alphaBmp)
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.RED }
                c.drawCircle(64f, 64f, 24f, p)
                alphaPng.outputStream().use { alphaBmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            } finally {
                alphaBmp.recycle()
            }

            val matteBlueJpg = File(dir, "matte_blue.jpg")
            imageConverter.convertSingleImage(
                sourceFile = alphaPng,
                sourceFormat = FileFormat.PNG,
                targetFormat = FileFormat.JPG,
                quality = QualityPreset.LOSSLESS,
                outputFile = matteBlueJpg,
                editOptions = com.omniformat.app.domain.model.ImageEditOptions(
                    matteBackgroundArgb = 0xFF1E40AFL
                ),
                onProgress = {}
            )
            assertTrue("Matte JPG must exist", matteBlueJpg.exists() && matteBlueJpg.length() > 300L)
            val decodedMatte = android.graphics.BitmapFactory.decodeFile(matteBlueJpg.absolutePath)
            try {
                val corner = decodedMatte.getPixel(4, 4)
                assertTrue("Corner R should be near 0x1E (30), got ${Color.red(corner)}", Color.red(corner) in 10..60)
                assertTrue("Corner G should be near 0x40 (64), got ${Color.green(corner)}", Color.green(corner) in 40..95)
                assertTrue("Corner B should be near 0xAF (175), got ${Color.blue(corner)}", Color.blue(corner) in 145..210)
            } finally {
                decodedMatte.recycle()
            }

            // 2. Multi-size ICO packaging (16/32/48/256)
            val hiResPng = File(dir, "icon_256.png")
            val iconBmp = android.graphics.Bitmap.createBitmap(256, 256, android.graphics.Bitmap.Config.ARGB_8888)
            try {
                iconBmp.eraseColor(Color.TRANSPARENT)
                val c = android.graphics.Canvas(iconBmp)
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(10, 132, 255) }
                c.drawRoundRect(16f, 16f, 240f, 240f, 48f, 48f, p)
                hiResPng.outputStream().use { iconBmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            } finally {
                iconBmp.recycle()
            }
            val multiIco = File(dir, "app_icon.ico")
            imageConverter.convertSingleImage(
                sourceFile = hiResPng,
                sourceFormat = FileFormat.PNG,
                targetFormat = FileFormat.ICO,
                quality = QualityPreset.RECOMMENDED,
                outputFile = multiIco,
                editOptions = com.omniformat.app.domain.model.ImageEditOptions(multiSizeIco = true),
                onProgress = {}
            )
            val icoBytes = multiIco.readBytes()
            val icoCount = (icoBytes[4].toInt() and 0xFF) or ((icoBytes[5].toInt() and 0xFF) shl 8)
            assertEquals("Multi-size ICO for 256x256 input must contain 4 entries (16/32/48/256)", 4, icoCount)
            val decodedIco = com.omniformat.app.data.engine.ImageCodecSupport.decodeIco(multiIco, maxSide = 512)
            try {
                assertTrue("Decoded ICO must pick largest 256x256 entry", decodedIco != null && decodedIco.width == 256)
            } finally {
                decodedIco?.recycle()
            }

            // 3. Hardware HEIC export (PNG -> HEIC via androidx.heifwriter.HeifWriter)
            val outHeic = File(dir, "export_photo.heic")
            imageConverter.convertSingleImage(
                sourceFile = hiResPng,
                sourceFormat = FileFormat.PNG,
                targetFormat = FileFormat.HEIC,
                quality = QualityPreset.RECOMMENDED,
                outputFile = outHeic,
                editOptions = com.omniformat.app.domain.model.ImageEditOptions(matteBackgroundArgb = 0xFFFFFFFFL),
                onProgress = {}
            )
            assertTrue("HEIC file must exist and be non-empty", outHeic.exists() && outHeic.length() > 300L)
            val heicHead = outHeic.readBytes().take(16).toByteArray()
            assertEquals("ftyp", String(heicHead, 4, 4, Charsets.US_ASCII))
            val decodedHeic = android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(outHeic))
            try {
                assertEquals(256, decodedHeic.width)
                assertEquals(256, decodedHeic.height)
            } finally {
                decodedHeic.recycle()
            }

            // 4. Animated WebP: Video (MP4) -> Animated WebP AND Animated GIF -> Animated WebP
            val srcMp4 = createTinyAvcMp4(File(dir, "clip_src.mp4"))
            val outMp4Webp = File(dir, "clip_anim.webp")
            mediaConverter.convert(
                source = srcMp4,
                sourceFormat = FileFormat.MP4,
                targetFormat = FileFormat.WEBP,
                quality = QualityPreset.FAST_COMPRESS,
                output = outMp4Webp,
                onProgress = {}
            )
            assertTrue("MP4->Animated WebP must exist", outMp4Webp.exists() && outMp4Webp.length() > 200L)
            val mp4WebpBytes = outMp4Webp.readBytes()
            assertEquals("RIFF", String(mp4WebpBytes, 0, 4, Charsets.US_ASCII))
            assertEquals("WEBP", String(mp4WebpBytes, 8, 4, Charsets.US_ASCII))
            assertEquals("VP8X", String(mp4WebpBytes, 12, 4, Charsets.US_ASCII))
            assertTrue("VP8X animation bit (0x02) must be set", (mp4WebpBytes[20].toInt() and 0x02) != 0)
            val drawableMp4Webp = android.graphics.ImageDecoder.decodeDrawable(android.graphics.ImageDecoder.createSource(outMp4Webp))
            assertTrue(
                "Android ImageDecoder must recognize Animated WebP as AnimatedImageDrawable, got ${drawableMp4Webp::class.java.simpleName}",
                drawableMp4Webp is android.graphics.drawable.AnimatedImageDrawable
            )

            val srcGif = File(dir, "clip_src.gif")
            mediaConverter.convert(srcMp4, FileFormat.MP4, FileFormat.GIF, QualityPreset.FAST_COMPRESS, srcGif) {}
            val outGifWebp = File(dir, "gif_anim.webp")
            imageConverter.convertSingleImage(
                sourceFile = srcGif,
                sourceFormat = FileFormat.GIF,
                targetFormat = FileFormat.WEBP,
                quality = QualityPreset.FAST_COMPRESS,
                outputFile = outGifWebp,
                onProgress = {}
            )
            val drawableGifWebp = android.graphics.ImageDecoder.decodeDrawable(android.graphics.ImageDecoder.createSource(outGifWebp))
            assertTrue(
                "GIF->WebP must decode as AnimatedImageDrawable",
                drawableGifWebp is android.graphics.drawable.AnimatedImageDrawable
            )

            // 5. Video Target File Size (MB) compression
            val targetMbMp4 = File(dir, "compressed_target_mb.mp4")
            videoToolbox.compressVideo(
                sourceFile = srcMp4,
                targetFormat = FileFormat.MP4,
                quality = QualityPreset.FAST_COMPRESS,
                targetMaxHeight = 720,
                outputFile = targetMbMp4,
                targetSizeMb = 0.5f,
                onProgress = {}
            )
            assertTrue("Target-MB compressed MP4 must exist", targetMbMp4.exists() && targetMbMp4.length() > 300L)
            assertTrue("Target-MB compressed MP4 must stay bounded (< 2 MB)", targetMbMp4.length() < 2L * 1024L * 1024L)

            // 6. Subtitle Soft-Mux -> Extract Round-Trip (MP4+SRT -> MP4 -> SRT) + Hard Burn-In
            val sampleSrt = File(dir, "bilingual.srt").apply {
                writeText(
                    "1\n00:00:00,000 --> 00:00:00,600\nOmniFormat 字幕测试 Hello\n",
                    Charsets.UTF_8
                )
            }
            val softMuxMp4 = File(dir, "softmux_sub.mp4")
            videoToolbox.mergeSubtitleIntoVideo(
                videoFile = srcMp4,
                subtitleFile = sampleSrt,
                targetFormat = FileFormat.MP4,
                quality = QualityPreset.FAST_COMPRESS,
                burnIn = false,
                outputFile = softMuxMp4,
                onProgress = {}
            )
            assertTrue("Soft-muxed MP4 must exist", softMuxMp4.exists() && softMuxMp4.length() > 500L)

            val extractedSrt = File(dir, "extracted.srt")
            mediaConverter.convert(
                source = softMuxMp4,
                sourceFormat = FileFormat.MP4,
                targetFormat = FileFormat.SRT,
                quality = QualityPreset.RECOMMENDED,
                output = extractedSrt,
                onProgress = {}
            )
            val srtContent = extractedSrt.readText(Charsets.UTF_8)
            assertTrue("Extracted SRT must preserve Chinese+English text, got: $srtContent", srtContent.contains("OmniFormat 字幕测试 Hello"))

            val burnInMp4 = File(dir, "burnin_sub.mp4")
            videoToolbox.mergeSubtitleIntoVideo(
                videoFile = srcMp4,
                subtitleFile = sampleSrt,
                targetFormat = FileFormat.MP4,
                quality = QualityPreset.FAST_COMPRESS,
                burnIn = true,
                outputFile = burnInMp4,
                onProgress = {}
            )
            assertTrue("Burn-in MP4 must exist", burnInMp4.exists() && burnInMp4.length() > 500L)

            // 7. Rare formats end-to-end: WavPack (.wv) -> MP3 & DVD MPEG-2 (.vob) -> MP4
            val srcWav = createTinyWav(File(dir, "tone.wav"))
            val srcWv = File(dir, "tone.wv")
            val wvGen = FFmpegKit.executeWithArguments(
                arrayOf("-hide_banner", "-y", "-i", srcWav.absolutePath, "-c:a", "wavpack", srcWv.absolutePath)
            )
            assertTrue("FFmpeg must generate test .wv: ${wvGen.output}", ReturnCode.isSuccess(wvGen.returnCode) && srcWv.exists())
            assertEquals(FileFormat.WV, com.omniformat.app.data.io.FormatSniffer.detect(srcWv, "tone.wv", null))
            val outWvMp3 = File(dir, "tone_from_wv.mp3")
            mediaConverter.convert(srcWv, FileFormat.WV, FileFormat.MP3, QualityPreset.FAST_COMPRESS, outWvMp3) {}
            assertTrue("WV->MP3 must produce valid audio", outWvMp3.exists() && outWvMp3.length() > 300L)

            val srcVob = File(dir, "clip.vob")
            val vobGen = FFmpegKit.executeWithArguments(
                arrayOf("-hide_banner", "-y", "-i", srcMp4.absolutePath, "-f", "vob", "-c:v", "mpeg2video", "-an", srcVob.absolutePath)
            )
            assertTrue("FFmpeg must generate test .vob: ${vobGen.output}", ReturnCode.isSuccess(vobGen.returnCode) && srcVob.exists())
            assertEquals(FileFormat.VOB, com.omniformat.app.data.io.FormatSniffer.detect(srcVob, "clip.vob", null))
            val outVobMp4 = File(dir, "clip_from_vob.mp4")
            mediaConverter.convert(srcVob, FileFormat.VOB, FileFormat.MP4, QualityPreset.FAST_COMPRESS, outVobMp4) {}
            assertTrue("VOB->MP4 must produce valid video", outVobMp4.exists() && outVobMp4.length() > 500L)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun pdfToDocx_vectorDiagramSyntheticBoldAndTabStops_preservedOnDevice() = runBlocking {
        val dir = File(context.cacheDir, "engine_test_pdf_vec_bold").apply { mkdirs() }
        try {
            PDFBoxResourceLoader.init(context.applicationContext)
            val srcPdf = File(dir, "plc_lab_synthetic.pdf")
            PDDocument().use { doc ->
                val page = PDPage(com.tom_roush.pdfbox.pdmodel.common.PDRectangle.A4)
                doc.addPage(page)
                PDPageContentStream(doc, page).use { cs ->
                    // 1. Centered synthetic bold title via `2 Tr` (RenderingMode.FILL_STROKE)
                    cs.setRenderingMode(com.tom_roush.pdfbox.pdmodel.graphics.state.RenderingMode.FILL_STROKE)
                    cs.setLineWidth(0.34f)
                    cs.beginText()
                    cs.setFont(PDType1Font.TIMES_ROMAN, 14f)
                    cs.newLineAtOffset(242f, 770f)
                    cs.showText("Lab 2 Step Control")
                    cs.endText()
                    cs.setRenderingMode(com.tom_roush.pdfbox.pdmodel.graphics.state.RenderingMode.FILL)

                    // 2. Section label + 2 tab-aligned equipment rows
                    cs.beginText()
                    cs.setFont(PDType1Font.TIMES_ROMAN, 12f)
                    cs.newLineAtOffset(56f, 730f)
                    cs.showText("Section 1 Equipment")
                    cs.endText()

                    fun drawTabRow(y: Float, left: String, right: String) {
                        cs.beginText()
                        cs.setFont(PDType1Font.TIMES_ROMAN, 12f)
                        cs.newLineAtOffset(80f, y)
                        cs.showText(left)
                        cs.endText()
                        cs.beginText()
                        cs.setFont(PDType1Font.TIMES_ROMAN, 12f)
                        cs.newLineAtOffset(360f, y)
                        cs.showText(right)
                        cs.endText()
                    }
                    drawTabRow(708f, "1. FX5U-64MT PLC", "1 unit")
                    drawTabRow(688f, "2. GX Work3 Software", "1 set")

                    // 3. Vector timing waveform diagram (10 strokes) + floating labels
                    cs.setLineWidth(0.6f)
                    val strokes = listOf(
                        floatArrayOf(110f, 620f, 140f, 620f),
                        floatArrayOf(140f, 620f, 140f, 635f),
                        floatArrayOf(140f, 635f, 380f, 635f),
                        floatArrayOf(110f, 590f, 140f, 590f),
                        floatArrayOf(140f, 590f, 140f, 605f),
                        floatArrayOf(140f, 605f, 220f, 605f),
                        floatArrayOf(220f, 605f, 220f, 590f),
                        floatArrayOf(220f, 590f, 260f, 590f),
                        floatArrayOf(260f, 590f, 260f, 605f),
                        floatArrayOf(260f, 605f, 380f, 605f)
                    )
                    for (seg in strokes) {
                        cs.moveTo(seg[0], seg[1])
                        cs.lineTo(seg[2], seg[3])
                        cs.stroke()
                    }
                    cs.beginText()
                    cs.setFont(PDType1Font.TIMES_ROMAN, 11f)
                    cs.newLineAtOffset(64f, 622f)
                    cs.showText("START")
                    cs.endText()
                    cs.beginText()
                    cs.setFont(PDType1Font.TIMES_ROMAN, 11f)
                    cs.newLineAtOffset(170f, 580f)
                    cs.showText("20s")
                    cs.endText()

                    // 4. Closing indented numbered line (must NOT be misclassified as centered!)
                    cs.beginText()
                    cs.setFont(PDType1Font.TIMES_ROMAN, 12f)
                    cs.newLineAtOffset(80f, 520f)
                    cs.showText("3. Summarize design and debugging steps for the full ladder diagram.")
                    cs.endText()
                }
                doc.save(srcPdf)
            }

            val docConv = DocumentConverter(context)
            val office = com.omniformat.app.data.engine.OfficeDocumentEngine(docConv)
            val outDocx = File(dir, "plc_lab_out.docx")
            office.convertOffice(srcPdf, FileFormat.PDF, FileFormat.DOCX, QualityPreset.RECOMMENDED, outDocx, "plc_lab") {}
            assertTrue("DOCX must be generated", outDocx.exists() && outDocx.length() > 2000L)

            val parsed = office.parseDocxBlocks(outDocx)
            val summary = parsed.mapIndexed { i, b -> "[$i] img=${b.imageBytes != null} tbl=${b.tableRows.size} align=${b.alignment} bold=${b.isBold} tabs=${b.tabStopsPt} '${b.text}'" }.joinToString("\n")

            // Title must be centered & bold (via `2 Tr` detection!)
            val titleBlock = parsed.firstOrNull { it.text.contains("Lab 2 Step Control") }
            assertTrue("Missing title block:\n$summary", titleBlock != null)
            assertEquals("Title must be centered:\n$summary", 1, titleBlock!!.alignment)
            assertTrue("Title must detect 2 Tr synthetic bold:\n$summary", titleBlock.isBold || titleBlock.headingLevel > 0)

            // Vector diagram must be extracted as a crisp PNG image AND floating labels absorbed
            val imgIdx = parsed.indexOfFirst { it.imageBytes != null && it.imageBytes.isNotEmpty() }
            assertTrue("Vector waveform diagram must be cropped & embedded as image:\n$summary", imgIdx >= 0)
            assertTrue("Floating diagram label '20s' must be absorbed into diagram, not leaked as prose:\n$summary", parsed.none { it.text.trim() == "20s" })

            // Equipment rows must be borderless tab-aligned paragraphs (not bordered table, not merged!)
            val eq1 = parsed.firstOrNull { it.text.contains("FX5U-64MT PLC") }
            val eq2 = parsed.firstOrNull { it.text.contains("GX Work3 Software") }
            assertTrue("Equipment rows must remain separate tab-aligned paragraphs:\n$summary", eq1 != null && eq2 != null && eq1 !== eq2)
            assertTrue("Equipment row 1 must carry <w:tabs>:\n$summary", eq1!!.tabStopsPt.isNotEmpty() && eq1.text.contains("\t1 unit"))
            assertTrue("Equipment row 2 must carry <w:tabs>:\n$summary", eq2!!.tabStopsPt.isNotEmpty() && eq2.text.contains("\t1 set"))

            // Closing indented numbered line must stay left-aligned (alignment == 0) below the diagram
            val closingIdx = parsed.indexOfFirst { it.text.contains("Summarize design") }
            assertTrue("Closing line must appear AFTER vector diagram:\n$summary", closingIdx > imgIdx)
            assertEquals("Indented numbered line must stay left-aligned:\n$summary", 0, parsed[closingIdx].alignment)
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun renderAllPdfPagesToPng(
        renderer: android.graphics.pdf.PdfRenderer,
        outDir: File,
        prefix: String
    ) {
        for (i in 0 until renderer.pageCount) {
            renderer.openPage(i).use { page ->
                val w = (page.width * 2).coerceIn(400, 1400)
                val h = (page.height * 2).coerceIn(400, 2000)
                val bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
                try {
                    bmp.eraseColor(Color.WHITE)
                    page.render(bmp, null, null, android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    File(outDir, "${prefix}_p${i + 1}.png").outputStream().use { out ->
                        bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
                    }
                } finally {
                    bmp.recycle()
                }
            }
        }
    }

    private fun createSamplePng(target: File): File {
        val bmp = android.graphics.Bitmap.createBitmap(64, 64, android.graphics.Bitmap.Config.ARGB_8888)
        try {
            val canvas = android.graphics.Canvas(bmp)
            canvas.drawColor(Color.argb(220, 40, 140, 230))
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
            canvas.drawCircle(32f, 32f, 18f, paint)
            target.outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        } finally {
            bmp.recycle()
        }
        return target
    }

    private fun createTinyUncompressedPsd(target: File, w: Int, h: Int): File {
        val out = java.io.DataOutputStream(target.outputStream())
        out.use {
            it.write("8BPS".toByteArray(Charsets.US_ASCII))
            it.writeShort(1) // version
            it.write(ByteArray(6)) // reserved
            it.writeShort(3) // RGB channels
            it.writeInt(h)
            it.writeInt(w)
            it.writeShort(8) // depth
            it.writeShort(3) // RGB mode
            it.writeInt(0) // ColorModeData len
            it.writeInt(0) // ImageResources len
            it.writeInt(0) // LayerAndMask len
            it.writeShort(0) // RAW compression
            repeat(3) { ch ->
                val value = when (ch) {
                    0 -> 200
                    1 -> 80
                    else -> 40
                }
                repeat(w * h) { _ -> it.writeByte(value) }
            }
        }
        return target
    }
}
