package com.omniformat.app

import com.omniformat.app.data.engine.ArchiveConverter
import com.omniformat.app.data.engine.ImageConverter
import com.omniformat.app.data.engine.ImagePrivacyAndLivePhotoEngine
import com.omniformat.app.data.engine.MediaConverter
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.QualityPreset
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.Charset
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class AuditFixesRegressionTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun gbkChineseZipRepacksCleanlyWithoutMalformedCrash() = runBlocking {
        val gbk = Charset.forName("GB18030")
        val gbkZip = File(tmp.root, "windows_gbk.zip")
        ZipOutputStream(gbkZip.outputStream(), gbk).use { zos ->
            zos.putNextEntry(ZipEntry("中文目录/测试报告.txt"))
            zos.write("你好，这是 GBK 编码压缩包内容。".toByteArray(Charsets.UTF_8))
            zos.closeEntry()
        }

        val repackedZip = File(tmp.root, "repacked_utf8.zip")
        ArchiveConverter().repackArchive(
            sourceFile = gbkZip,
            sourceFormat = FileFormat.ZIP,
            targetFormat = FileFormat.ZIP,
            quality = QualityPreset.RECOMMENDED,
            outputFile = repackedZip,
            sourceDisplayName = "windows_gbk.zip",
            onProgress = {}
        )

        ZipFile(repackedZip).use { zf ->
            val names = zf.entries().toList().map { it.name }
            assertEquals(listOf("中文目录/测试报告.txt"), names)
            val content = zf.getInputStream(zf.getEntry("中文目录/测试报告.txt")).reader(Charsets.UTF_8).readText()
            assertEquals("你好，这是 GBK 编码压缩包内容。", content)
        }
    }

    @Test
    fun singleFileBz2AndXzPackAndUppercaseSuffixRepack() = runBlocking {
        val archive = ArchiveConverter()
        val src = File(tmp.root, "sample.txt").apply { writeText("Hello BZ2 and XZ!") }

        val bz2Out = File(tmp.root, "SAMPLE.TXT.BZ2")
        archive.packFiles(
            sources = listOf(src to "SAMPLE.TXT"),
            targetFormat = FileFormat.BZ2,
            quality = QualityPreset.RECOMMENDED,
            outputFile = bz2Out,
            onProgress = {}
        )
        assertTrue(bz2Out.length() > 10L)

        val zipFromBz2 = File(tmp.root, "from_bz2.zip")
        archive.repackArchive(
            sourceFile = bz2Out,
            sourceFormat = FileFormat.BZ2,
            targetFormat = FileFormat.ZIP,
            quality = QualityPreset.RECOMMENDED,
            outputFile = zipFromBz2,
            sourceDisplayName = "SAMPLE.TXT.BZ2",
            onProgress = {}
        )
        ZipFile(zipFromBz2).use { zf ->
            val names = zf.entries().toList().map { it.name }
            assertEquals(listOf("SAMPLE.TXT"), names)
        }

        val xzOut = File(tmp.root, "SAMPLE.TXT.XZ")
        archive.packFiles(
            sources = listOf(src to "SAMPLE.TXT"),
            targetFormat = FileFormat.XZ,
            quality = QualityPreset.RECOMMENDED,
            outputFile = xzOut,
            onProgress = {}
        )
        assertTrue(xzOut.length() > 10L)

        val zipFromXz = File(tmp.root, "from_xz.zip")
        archive.repackArchive(
            sourceFile = xzOut,
            sourceFormat = FileFormat.XZ,
            targetFormat = FileFormat.ZIP,
            quality = QualityPreset.RECOMMENDED,
            outputFile = zipFromXz,
            sourceDisplayName = "SAMPLE.TXT.XZ",
            onProgress = {}
        )
        ZipFile(zipFromXz).use { zf ->
            val names = zf.entries().toList().map { it.name }
            assertEquals(listOf("SAMPLE.TXT"), names)
        }
    }

    @Test
    fun motionPhotoV2AndJpgCoverExtractionWork() = runBlocking {
        val engine = ImagePrivacyAndLivePhotoEngine()
        val mp4Box = ByteArray(28).apply {
            this[3] = 28 // ftyp box size = 28
            "ftypmp42".toByteArray(Charsets.US_ASCII).copyInto(this, 4)
        }
        val xmp = """<Container:Item Item:Mime="video/mp4" Item:Semantic="MotionPhoto" Item:Length="${mp4Box.size}"/>"""
        val fakeJpeg = ByteArrayOutputStream().apply {
            write(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE1.toByte()))
            write(xmp.toByteArray(Charsets.US_ASCII))
            write(byteArrayOf(0xFF.toByte(), 0xD9.toByte()))
        }.toByteArray()
        val combined = fakeJpeg + mp4Box

        val offset = engine.findEmbeddedMp4Offset(combined)
        assertEquals(fakeJpeg.size, offset)

        val motionFile = File(tmp.root, "motion_v2.jpg").apply { writeBytes(combined) }
        val coverOut = File(tmp.root, "cover.jpg")
        engine.extractLivePhoto(
            sourceFile = motionFile,
            sourceFormat = FileFormat.JPG,
            targetFormat = FileFormat.JPG,
            outputFile = coverOut,
            onProgress = {}
        )
        assertEquals(fakeJpeg.size.toLong(), coverOut.length())
    }

    @Test
    fun motionPhotoFallbackScanIgnoresFakeFtypBeforeJpegEoi() {
        val engine = ImagePrivacyAndLivePhotoEngine()
        val fakeFtypInXmp = ByteArray(20).apply {
            this[3] = 20
            "ftypfake".toByteArray(Charsets.US_ASCII).copyInto(this, 4)
        }
        val realMp4 = ByteArray(24).apply {
            this[3] = 24
            "ftypisom".toByteArray(Charsets.US_ASCII).copyInto(this, 4)
        }
        val jpegPrefix = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE1.toByte()) +
            fakeFtypInXmp +
            byteArrayOf(0xFF.toByte(), 0xD9.toByte())
        val combined = jpegPrefix + realMp4

        val offset = engine.findEmbeddedMp4Offset(combined)
        assertEquals(jpegPrefix.size, offset)
    }

    @Test
    fun stripExifLosslessReturnsFalseForNonJpegFormats() {
        val engine = ImagePrivacyAndLivePhotoEngine()
        val src = File(tmp.root, "photo.png").apply { writeBytes(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)) }
        val out = File(tmp.root, "out.png")
        assertFalse(engine.stripExifLossless(src, out, FileFormat.PNG))
        assertFalse(engine.stripExifLossless(src, out, FileFormat.HEIC))
        assertFalse(engine.stripExifLossless(src, out, FileFormat.WEBP))
    }

    @Test
    fun tgaAndPpmRejectExcessiveTotalPixelsWithoutOom() {
        // 10000 x 10000 = 100M pixels > 36M pixel cap
        val tgaHeader = ByteArray(18).apply {
            this[2] = 2 // uncompressed RGB
            this[12] = (10000 and 0xFF).toByte()
            this[13] = ((10000 ushr 8) and 0xFF).toByte()
            this[14] = (10000 and 0xFF).toByte()
            this[15] = ((10000 ushr 8) and 0xFF).toByte()
            this[16] = 24
        }
        assertNull(ImagePrivacyAndLivePhotoEngine.decodeTga(tgaHeader))

        val ppmHeader = "P6\n10000 10000\n255\n".toByteArray(Charsets.US_ASCII)
        assertNull(ImagePrivacyAndLivePhotoEngine.decodePpm(ppmHeader))
    }

    @Test
    fun pdfPageRenderDimensionsAreClampedSafely() {
        val (w, h) = ImageConverter.computeSafePdfPageSize(pageWidth = 3000, pageHeight = 4000, scale = 2.8f)
        assertTrue("Width $w should be <= 4096", w <= 4096)
        assertTrue("Height $h should be <= 4096", h <= 4096)
        assertTrue("Total pixels ${w.toLong() * h.toLong()} should be <= 16M", w.toLong() * h.toLong() <= 16_000_000L)
    }

    @Test
    fun webmPlansIncludeSoftwareFallbacks() {
        val converter = MediaConverter()
        val plans = converter.buildPlans(
            source = File(tmp.root, "in.mp4"),
            sourceFormat = FileFormat.MP4,
            targetFormat = FileFormat.WEBM,
            quality = QualityPreset.RECOMMENDED,
            output = File(tmp.root, "out.webm")
        )
        val labels = plans.map { it.label }
        assertTrue(labels.contains("libvpx-webm"))
        assertTrue(labels.contains("libvpx-vp9-webm"))
    }

    @Test
    fun docxWriteAndParsePreservesEmbeddedImagesTablesAndStyles() {
        val fakeDocConverter = com.omniformat.app.data.engine.DocumentConverter(
            object : android.content.ContextWrapper(null) {}
        )
        val office = com.omniformat.app.data.engine.OfficeDocumentEngine(fakeDocConverter)
        // Minimal valid 24x16 PNG header + payload
        val samplePng = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
            0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52,
            0x00, 0x00, 0x00, 24, 0x00, 0x00, 0x00, 16,
            8, 6, 0, 0, 0
        )
        assertEquals(24 to 16, office.probeImagePixelDimensions(samplePng))

        val inputBlocks = listOf(
            com.omniformat.app.data.engine.OfficeDocumentEngine.DocxBlock(
                text = "图文混排主标题",
                headingLevel = 1
            ),
            com.omniformat.app.data.engine.OfficeDocumentEngine.DocxBlock(
                text = "居中加粗段落",
                isBold = true,
                alignment = 1
            ),
            com.omniformat.app.data.engine.OfficeDocumentEngine.DocxBlock(
                imageBytes = samplePng,
                imageMime = "image/png",
                imageName = "diagram.png"
            ),
            com.omniformat.app.data.engine.OfficeDocumentEngine.DocxBlock(
                tableRows = listOf(
                    listOf("指标", "数值"),
                    listOf("转换保真度", "100%")
                )
            )
        )
        val docxFile = File(tmp.root, "rich_with_image.docx")
        office.writeDocxBlocks(inputBlocks, docxFile)

        ZipFile(docxFile).use { zip ->
            assertTrue(zip.getEntry("word/media/image1.png") != null)
            val relsXml = zip.getInputStream(zip.getEntry("word/_rels/document.xml.rels")).reader().readText()
            assertTrue(relsXml.contains("rIdImg1"))
            assertTrue(relsXml.contains("media/image1.png"))
            val docXml = zip.getInputStream(zip.getEntry("word/document.xml")).reader().readText()
            assertTrue(docXml.contains("r:embed=\"rIdImg1\""))
        }

        val parsed = office.parseDocxBlocks(docxFile)
        assertEquals(4, parsed.size)
        assertEquals("图文混排主标题", parsed[0].text)
        assertEquals(1, parsed[0].headingLevel)
        assertEquals("居中加粗段落", parsed[1].text)
        assertTrue(parsed[1].isBold)
        assertEquals(1, parsed[1].alignment)
        assertTrue(parsed[2].imageBytes != null)
        assertTrue(samplePng.contentEquals(parsed[2].imageBytes!!))
        assertEquals(2, parsed[3].tableRows.size)
        assertEquals("100%", parsed[3].tableRows[1][1])
    }

    @Test
    fun epubWriteAndParsePreservesEmbeddedImages() {
        val fakeDocConverter = com.omniformat.app.data.engine.DocumentConverter(
            object : android.content.ContextWrapper(null) {}
        )
        val office = com.omniformat.app.data.engine.OfficeDocumentEngine(fakeDocConverter)
        val spec = com.omniformat.app.data.engine.SpecializedDocumentEngine(fakeDocConverter, office)

        val pngBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3, 4)
        val b64 = java.util.Base64.getEncoder().encodeToString(pngBytes)
        val chapterHtml = """<p>第一段文字</p><img src="data:image/png;base64,$b64" alt="插图"/><p>第二段文字</p>"""
        val epubFile = File(tmp.root, "illustrated.epub")
        spec.writeEpubFile(
            bookTitle = "插图电子书",
            author = "OmniFormat",
            chapters = listOf(
                com.omniformat.app.data.engine.SpecializedDocumentEngine.EpubChapter(
                    title = "第一章 带图章节",
                    markdown = "第一段文字\n\n第二段文字",
                    plainText = "第一段文字\n\n第二段文字",
                    bodyHtml = chapterHtml
                )
            ),
            outputFile = epubFile
        )

        ZipFile(epubFile).use { zip ->
            assertTrue(zip.getEntry("OEBPS/images/img_001.png") != null)
            val opf = zip.getInputStream(zip.getEntry("OEBPS/content.opf")).reader().readText()
            assertTrue(opf.contains("images/img_001.png"))
        }

        val htmlBlocks = fakeDocConverter.parseHtmlToRichBlocks(
            """<h1>标题</h1><table><tr><th>A</th><th>B</th></tr><tr><td>1</td><td>2</td></tr></table><img src="data:image/png;base64,$b64"/>"""
        )
        assertTrue(htmlBlocks.any { it.headingLevel == 1 && it.text == "标题" })
        assertTrue(htmlBlocks.any { it.tableRows.size == 2 })
        assertTrue(htmlBlocks.any { it.imageBytes?.contentEquals(pngBytes) == true })
    }

    @Test
    fun pdfToDocxAndEpubToDocxAreDirectOneHopTargets() {
        val pdfDirect = com.omniformat.app.domain.routing.FormatRouter.directTargetsFor(FileFormat.PDF)
        assertTrue(FileFormat.DOCX in pdfDirect)
        assertEquals(
            listOf(FileFormat.PDF, FileFormat.DOCX),
            com.omniformat.app.domain.routing.RoutePlanner.findRoute(FileFormat.PDF, FileFormat.DOCX)
        )
        assertTrue(FileFormat.DOCX in com.omniformat.app.domain.routing.FormatRouter.directTargetsFor(FileFormat.EPUB))
        assertTrue(FileFormat.EPUB in com.omniformat.app.domain.routing.FormatRouter.directTargetsFor(FileFormat.DOCX))
    }
}
