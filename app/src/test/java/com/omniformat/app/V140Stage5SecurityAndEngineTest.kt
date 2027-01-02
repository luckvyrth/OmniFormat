package com.omniformat.app

import android.content.ContextWrapper
import com.omniformat.app.data.engine.ArchiveConverter
import com.omniformat.app.data.engine.DocumentConverter
import com.omniformat.app.data.engine.DocumentSuiteEngine
import com.omniformat.app.data.engine.DocxDocumentEngine
import com.omniformat.app.data.engine.EmailArchiveDocumentEngine
import com.omniformat.app.data.engine.EpubDocumentEngine
import com.omniformat.app.data.engine.FontConverter
import com.omniformat.app.data.engine.ImageConverter
import com.omniformat.app.data.engine.ImagePrivacyAndLivePhotoEngine
import com.omniformat.app.data.engine.MediaConverter
import com.omniformat.app.data.engine.MediaFileInspector
import com.omniformat.app.data.engine.OfdDocumentEngine
import com.omniformat.app.data.engine.OfficeDocumentEngine
import com.omniformat.app.data.engine.OfficeOoxmlSupport
import com.omniformat.app.data.engine.OfflineOcrEngine
import com.omniformat.app.data.engine.Ole2CompoundFile
import com.omniformat.app.data.engine.PdfBoxInitializer
import com.omniformat.app.data.engine.PrivacySecurityEngine
import com.omniformat.app.data.engine.SpecializedDocumentEngine
import com.omniformat.app.data.engine.VideoToolbox
import com.omniformat.app.data.engine.XlsxDocumentEngine
import com.omniformat.app.data.io.FormatSniffer
import com.omniformat.app.data.io.UriCacheRepository
import com.omniformat.app.domain.model.ConversionError
import com.omniformat.app.domain.model.ConversionException
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.QualityPreset
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Stage 5-1 engine security, boundary, DoS/OOM, and PdfBox initialization regression tests.
 */
class V140Stage5SecurityAndEngineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun resolveProjectFile(relativePath: String): File {
        val candidates = listOf(
            File(relativePath),
            File("app/$relativePath"),
            File("../$relativePath")
        )
        return candidates.firstOrNull { it.exists() }
            ?: error("Could not locate project file '$relativePath' from ${File("").absolutePath}")
    }

    private fun newNullContext() = object : ContextWrapper(null) {}

    private fun newDocumentConverter() = DocumentConverter(newNullContext())

    private fun newPrivacyEngine(): PrivacySecurityEngine {
        val ctx = newNullContext()
        val img = ImageConverter()
        val doc = DocumentConverter(ctx)
        val office = OfficeDocumentEngine(doc)
        val specialized = SpecializedDocumentEngine(doc, office)
        val ocr = OfflineOcrEngine(ctx, img)
        val suite = DocumentSuiteEngine(ctx, specialized, ocr)
        return PrivacySecurityEngine(ctx, suite, ImagePrivacyAndLivePhotoEngine(), img)
    }

    private fun createZip(dest: File, entries: Map<String, ByteArray>): File {
        ZipOutputStream(dest.outputStream().buffered()).use { zos ->
            entries.forEach { (name, bytes) ->
                zos.putNextEntry(ZipEntry(name))
                zos.write(bytes)
                zos.closeEntry()
            }
        }
        return dest
    }

    private val entityXmlBytes = """
        <?xml version="1.0" encoding="UTF-8"?>
        <!DOCTYPE root [
          <!ENTITY xxe "SECRET">
        ]>
        <root>&xxe;</root>
    """.trimIndent().toByteArray(Charsets.UTF_8)

    private fun buildTarHeader(name: String, size: Long, typeFlag: Char): ByteArray {
        val hdr = ByteArray(512)
        val nameBytes = name.toByteArray(Charsets.UTF_8)
        nameBytes.copyInto(hdr, 0, 0, minOf(nameBytes.size, 100))
        "000644\u0000 ".toByteArray(Charsets.US_ASCII).copyInto(hdr, 100)
        "000000\u0000 ".toByteArray(Charsets.US_ASCII).copyInto(hdr, 108)
        "000000\u0000 ".toByteArray(Charsets.US_ASCII).copyInto(hdr, 116)
        val sizeOctal = size.toString(8).padStart(11, '0') + "\u0000"
        sizeOctal.toByteArray(Charsets.US_ASCII).copyInto(hdr, 124)
        "00000000000\u0000".toByteArray(Charsets.US_ASCII).copyInto(hdr, 136)
        for (i in 148 until 156) hdr[i] = ' '.code.toByte()
        hdr[156] = typeFlag.code.toByte()
        "ustar\u000000".toByteArray(Charsets.US_ASCII).copyInto(hdr, 257)
        val sum = hdr.sumOf { it.toInt() and 0xFF }
        String.format("%06o\u0000 ", sum).toByteArray(Charsets.US_ASCII).copyInto(hdr, 148)
        return hdr
    }

    // --------------------------------------------------------- Task 1: ConversionException handling

    @Test
    fun mediaFileInspectorAndPrivacyEngine_reportSpecificSecurityWarningsForConversionExceptions() = runBlocking {
        val oversizedXml = ByteArray(2 * 1024 * 1024 + 128) { ' '.code.toByte() }
        val xlsxOversized = createZip(
            tempFolder.newFile("oversized_wb.xlsx"),
            mapOf("xl/workbook.xml" to oversizedXml)
        )
        val inspector = MediaFileInspector(newNullContext())
        val inspectFields = inspector.inspect(xlsxOversized, "oversized_wb.xlsx", FileFormat.XLSX)
            .fields.associate { it.labelKey to it.value }
        assertEquals("Blocked oversized workbook.xml", inspectFields["security_warning"])

        val pptxEntity = createZip(
            tempFolder.newFile("evil_pres.pptx"),
            mapOf("ppt/presentation.xml" to entityXmlBytes)
        )
        val pptxFields = inspector.inspect(pptxEntity, "evil_pres.pptx", FileFormat.PPTX)
            .fields.associate { it.labelKey to it.value }
        assertEquals("Blocked unsafe presentation.xml", pptxFields["security_warning"])

        val docxOversizedCore = createZip(
            tempFolder.newFile("oversized_core.docx"),
            mapOf("docProps/core.xml" to ByteArray(2 * 1024 * 1024 + 128) { 'a'.code.toByte() })
        )
        val privacyReport = newPrivacyEngine().inspectMetadata(
            docxOversizedCore,
            FileFormat.DOCX,
            "p-1",
            "oversized_core.docx"
        )
        assertTrue(privacyReport.hasHighRisk)
        assertTrue(
            privacyReport.findings.any {
                it.key == "XML:Security" &&
                    it.isHighRisk &&
                    it.valuePreview == "Blocked oversized XML (core.xml)"
            }
        )
    }

    @Test
    fun documentEngines_propagateConversionExceptionInsteadOfSwallowing() {
        val docConverter = newDocumentConverter()
        val office = OfficeDocumentEngine(docConverter)

        // DOCX styles.xml entity
        val evilDocx = createZip(
            tempFolder.newFile("evil_styles.docx"),
            mapOf(
                "word/document.xml" to """<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body/></w:document>""".toByteArray(),
                "word/styles.xml" to entityXmlBytes
            )
        )
        try {
            office.parseDocxBlocks(evilDocx)
            fail("Expected ConversionException for unsafe word/styles.xml")
        } catch (e: ConversionException) {
            assertEquals(ConversionError.UnsafeContentBlocked, e.error)
        }

        // XLSX styles.xml entity
        val evilXlsx = createZip(
            tempFolder.newFile("evil_styles.xlsx"),
            mapOf(
                "xl/styles.xml" to entityXmlBytes,
                "xl/worksheets/sheet1.xml" to """<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData/></worksheet>""".toByteArray()
            )
        )
        try {
            office.parseXlsxSheets(evilXlsx)
            fail("Expected ConversionException for unsafe xl/styles.xml")
        } catch (e: ConversionException) {
            assertEquals(ConversionError.UnsafeContentBlocked, e.error)
        }

        // PPTX presentation.xml entity
        val evilPptx = createZip(
            tempFolder.newFile("evil_pres_parse.pptx"),
            mapOf("ppt/presentation.xml" to entityXmlBytes)
        )
        try {
            office.parsePptxSlides(evilPptx, includeImages = false)
            fail("Expected ConversionException for unsafe ppt/presentation.xml")
        } catch (e: ConversionException) {
            assertEquals(ConversionError.UnsafeContentBlocked, e.error)
        }

        // OOXML rels entity
        val evilRelsZip = createZip(
            tempFolder.newFile("evil_rels.docx"),
            mapOf("word/_rels/document.xml.rels" to entityXmlBytes)
        )
        ZipFile(evilRelsZip).use { zip ->
            try {
                OfficeOoxmlSupport.parseOoxmlRels(zip, "word/_rels/document.xml.rels", "word")
                fail("Expected ConversionException for unsafe rels XML")
            } catch (e: ConversionException) {
                assertEquals(ConversionError.UnsafeContentBlocked, e.error)
            }
        }
    }

    // --------------------------------------------------------- Task 2: HTML / XSS / Path traversal / Injection

    @Test
    fun documentConverter_sanitizesMarkdownUrlsUntrustedHtmlDataUrisAndPaths() = runBlocking {
        val converter = newDocumentConverter()

        // 1. CommonMark sanitizeUrls(true) blocks javascript: and vbscript: links
        val outHtml = tempFolder.newFile("md_out.html")
        converter.convertTextContent(
            rawText = "[bad](javascript:alert(1)) [vb](vbscript:msgbox(1)) [ok](https://example.com)",
            sourceFormat = FileFormat.MARKDOWN,
            targetFormat = FileFormat.HTML,
            quality = QualityPreset.RECOMMENDED,
            outputFile = outHtml,
            baseTitle = "Test"
        ) {}
        val rendered = outHtml.readText(Charsets.UTF_8).lowercase()
        assertFalse("javascript: URL must be sanitized", rendered.contains("javascript:"))
        assertFalse("vbscript: URL must be sanitized", rendered.contains("vbscript:"))
        assertTrue("Safe https URL must be kept", rendered.contains("https://example.com"))

        // 2. sanitizeUntrustedHtml strips scripts, iframes, objects, event handlers, obfuscated URIs & SVG data URIs
        val dirtyHtml = """
            <div>
              <scr<script>ipt>alert(1)</script>
              <iframe src="https://evil.example"></iframe>
              <object data="evil.swf"></object>
              <p onclick="alert(2)" style="color:red;background:url(javascript:alert(3))">Hello</p>
              <a href="java&#x09;script:alert(4)">Click</a>
              <img src="data:image/svg+xml;base64,PHN2Zz48L3N2Zz4=" onerror="alert(5)"/>
              <img src="data:image/png;base64,iVBORw0KGgo="/>
            </div>
        """.trimIndent()
        val cleanHtml = DocumentConverter.sanitizeUntrustedHtml(dirtyHtml)
        val lower = cleanHtml.lowercase()
        assertFalse(lower.contains("<script"))
        assertFalse(lower.contains("<iframe"))
        assertFalse(lower.contains("<object"))
        assertFalse(lower.contains("onclick="))
        assertFalse(lower.contains("onerror="))
        assertFalse(lower.contains("javascript:"))
        assertFalse(lower.contains("image/svg+xml"))
        assertTrue(cleanHtml.contains("Hello"))
        assertTrue(cleanHtml.contains("data:image/png;base64,iVBORw0KGgo="))

        // 3. decodeSafeDataImageUri whitelist and byte limit
        assertEquals(16 * 1024 * 1024, DocumentConverter.MAX_INLINE_DATA_IMAGE_BYTES)
        val tinyPngB64 = Base64.getEncoder().encodeToString(byteArrayOf(1, 2, 3, 4))
        assertEquals("image/png", DocumentConverter.decodeSafeDataImageUri("data:image/png;base64,$tinyPngB64")?.second)
        assertEquals("image/jpeg", DocumentConverter.decodeSafeDataImageUri("data:image/jpg;base64,$tinyPngB64")?.second)
        assertEquals("image/gif", DocumentConverter.decodeSafeDataImageUri("data:image/gif;base64,$tinyPngB64")?.second)
        assertEquals("image/webp", DocumentConverter.decodeSafeDataImageUri("data:image/webp;base64,$tinyPngB64")?.second)
        assertNull(DocumentConverter.decodeSafeDataImageUri("data:image/svg+xml;base64,$tinyPngB64"))
        assertNull(DocumentConverter.decodeSafeDataImageUri("data:image/bmp;base64,$tinyPngB64"))
        assertNull(DocumentConverter.decodeSafeDataImageUri("data:text/html;base64,$tinyPngB64"))
        assertNull(DocumentConverter.decodeSafeDataImageUri("data:image/png,raw_not_base64"))
        assertNull(DocumentConverter.decodeSafeDataImageUri("data:image/png;base64,$tinyPngB64", maxBytes = 2))

        // 4. resolveImageSrcBytes blocks sibling-prefix path traversal
        val baseDir = tempFolder.newFolder("base")
        val siblingDir = tempFolder.newFolder("base_evil")
        File(siblingDir, "secret.png").writeBytes(byteArrayOf(1, 2, 3))
        val validChild = File(baseDir, "ok.png").apply { writeBytes(byteArrayOf(4, 5, 6)) }

        assertNull(converter.resolveImageSrcBytes("../base_evil/secret.png", baseDir, emptyMap()))
        val resolvedOk = converter.resolveImageSrcBytes("ok.png", baseDir, emptyMap())
        assertNotNull(resolvedOk)
        assertEquals(validChild.length().toInt(), resolvedOk!!.first.size)

        // 5. Extreme aspect ratio inSampleSize guard
        val sampleWide = DocumentConverter.computePdfBitmapSampleSize(65000, 10, targetMaxSide = 2400)
        assertTrue("Expected downsampling >= 32 for 65000x10, got $sampleWide", sampleWide >= 32)
        val sampleSquare = DocumentConverter.computePdfBitmapSampleSize(20000, 20000, targetMaxSide = 2400)
        assertTrue("Expected scaled pixels <= 8M for 20000x20000", (20000L / sampleSquare) * (20000L / sampleSquare) <= 8_000_000L)
    }

    @Test
    fun emailDocxEpubOfdVideoAndXlsx_enforceInjectionAndPathGuards() = runBlocking {
        val docConverter = newDocumentConverter()
        val office = OfficeDocumentEngine(docConverter)

        // 1. EML -> HTML sanitizes untrusted tags, JS URLs, and blocks inline SVG cid images
        val pngB64 = Base64.getEncoder().encodeToString(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47))
        val svgB64 = Base64.getEncoder().encodeToString("<svg><script>alert(1)</script></svg>".toByteArray())
        val emlText = """
            Subject: Test Email
            MIME-Version: 1.0
            Content-Type: multipart/related; boundary="B1"

            --B1
            Content-Type: text/html; charset=UTF-8

            <html><body><script>evil()</script><iframe src="x"></iframe><object></object><a href="javascript:alert(1)">Link</a><img src="cid:bad" onerror="boom()"/><img src="cid:good"/></body></html>
            --B1
            Content-Type: image/svg+xml
            Content-ID: <bad>
            Content-Transfer-Encoding: base64

            $svgB64
            --B1
            Content-Type: image/png
            Content-ID: <good>
            Content-Transfer-Encoding: base64

            $pngB64
            --B1--
        """.trimIndent().replace("\n", "\r\n")
        val emlFile = tempFolder.newFile("mail.eml").apply { writeText(emlText, Charsets.UTF_8) }
        val emlHtmlOut = tempFolder.newFile("mail.html")
        EmailArchiveDocumentEngine(docConverter, office).convertMimeContainer(
            sourceFile = emlFile,
            sourceFormat = FileFormat.EML,
            targetFormat = FileFormat.HTML,
            quality = QualityPreset.RECOMMENDED,
            outputFile = emlHtmlOut,
            baseTitle = "mail"
        ) {}
        val emlOutText = emlHtmlOut.readText(Charsets.UTF_8)
        assertFalse(emlOutText.contains("<script", ignoreCase = true))
        assertFalse(emlOutText.contains("<iframe", ignoreCase = true))
        assertFalse(emlOutText.contains("<object", ignoreCase = true))
        assertFalse(emlOutText.contains("onerror=", ignoreCase = true))
        assertFalse(emlOutText.contains("javascript:", ignoreCase = true))
        assertFalse(emlOutText.contains("data:image/svg+xml", ignoreCase = true))
        assertTrue(emlOutText.contains("data:image/png;base64,$pngB64"))

        // 2. DocxDocumentEngine.docxBlocksToMarkdown filters non-whitelisted MIME
        val docxEngine = DocxDocumentEngine(docConverter)
        val mdOut = docxEngine.docxBlocksToMarkdown(
            listOf(
                OfficeDocumentEngine.DocxBlock(imageBytes = byteArrayOf(1, 2, 3), imageMime = "image/svg+xml", imageName = "bad.svg"),
                OfficeDocumentEngine.DocxBlock(imageBytes = byteArrayOf(1, 2, 3), imageMime = "image/png", imageName = "ok.png")
            )
        )
        assertFalse(mdOut.contains("image/svg+xml"))
        assertTrue(mdOut.contains("data:image/png;base64,"))

        // 3. EpubDocumentEngine.writeEpubFile strips disallowed data:image/svg+xml URIs
        val epubOut = tempFolder.newFile("safe.epub")
        EpubDocumentEngine(docConverter, office).writeEpubFile(
            bookTitle = "SafeBook",
            author = "Tester",
            chapters = listOf(
                SpecializedDocumentEngine.EpubChapter(
                    title = "Ch1",
                    markdown = "",
                    plainText = "Hi",
                    bodyHtml = """<img src="data:image/svg+xml;base64,$svgB64"/><img src="data:image/png;base64,$pngB64"/>"""
                )
            ),
            outputFile = epubOut
        )
        ZipFile(epubOut).use { zip ->
            val chHtml = zip.getInputStream(zip.getEntry("OEBPS/chapter_001.xhtml")).bufferedReader().readText()
            assertFalse("SVG data URI must be stripped from EPUB XHTML", chHtml.contains("image/svg+xml"))
            assertTrue("PNG must be extracted as local EPUB asset", chHtml.contains("images/img_001.png"))
            assertNotNull(zip.getEntry("OEBPS/images/img_001.png"))
        }

        // 4. OfdDocumentEngine.convertOfd -> ZIP sanitizes ZipEntry paths and deduplicates
        val dirtyOfd = createZip(
            tempFolder.newFile("dirty.ofd"),
            mapOf(
                "../evil.xml" to "a".toByteArray(),
                "Doc_0/../../evil.xml" to "b".toByteArray(),
                "dir\\..\\sub/ok.txt" to "c".toByteArray()
            )
        )
        val ofdZipOut = tempFolder.newFile("sanitized_ofd.zip")
        OfdDocumentEngine(docConverter).convertOfd(dirtyOfd, FileFormat.ZIP, QualityPreset.RECOMMENDED, ofdZipOut) {}
        ZipFile(ofdZipOut).use { zip ->
            val names = zip.entries().toList().map { it.name }
            assertEquals(3, names.size)
            for (n in names) {
                assertFalse("Entry must not contain '..': $n", n.contains(".."))
                assertFalse("Entry must not contain backslash: $n", n.contains('\\'))
                assertFalse("Entry must not start with '/': $n", n.startsWith('/'))
            }
        }

        // 5. VideoToolbox.escapeConcatFilePath rejects CR, LF, NUL
        assertEquals("/tmp/it'\\''s.mp4", VideoToolbox.escapeConcatFilePath("/tmp/it's.mp4"))
        for (bad in listOf("/tmp/a\nb.mp4", "/tmp/a\rb.mp4", "/tmp/a\r\nb.mp4", "/tmp/a\u0000b.mp4")) {
            try {
                VideoToolbox.escapeConcatFilePath(bad)
                fail("Expected ConversionException for concat path containing control char")
            } catch (e: ConversionException) {
                assertTrue(e.error is ConversionError.InvalidParameters)
            }
        }

        // 6. XlsxDocumentEngine column limit and CSV formula neutralization
        val xlsxEngine = XlsxDocumentEngine(docConverter)
        assertEquals(0, xlsxEngine.cellRefToColIndex("A1"))
        assertEquals(25, xlsxEngine.cellRefToColIndex("Z1"))
        assertEquals(16_383, xlsxEngine.cellRefToColIndex("XFD1"))
        for (badRef in listOf("XFE1", "ZZZZZZ1")) {
            try {
                xlsxEngine.cellRefToColIndex(badRef)
                fail("Expected ConversionException for oversized column ref $badRef")
            } catch (e: ConversionException) {
                assertTrue(e.error is ConversionError.FileSizeLimitExceeded)
            }
        }
        val csv = xlsxEngine.rowsToDelimited(
            listOf(listOf("=1+1", "+SUM(A1)", "-2", "@cmd", "\tfoo", "\rbar", "Normal", "")),
            ','
        )
        assertEquals("'=1+1,'+SUM(A1),'-2,'@cmd,'\tfoo,\"'\rbar\",Normal,\n", csv)
    }

    // --------------------------------------------------------- Task 3: DoS / OOM / Resource limits

    @Test
    fun dosAndResourceGuards_blockCyclesTruncatedPpmTarSkipGlyfAndUnboundedStaging() {
        // 1. FormatSniffer XZ memory limit constant is 64 MB (65,536 KiB)
        assertEquals(65_536, FormatSniffer.MAX_XZ_MEMORY_LIMIT_KB)

        // 2. Ole2CompoundFile.collectFatSectorIds handles cyclic DIFAT & Int.MAX_VALUE numDifatSectors
        val sectorSize = 512
        val oleBytes = ByteArray(sectorSize * 2)
        val buf = ByteBuffer.wrap(oleBytes).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until 109) buf.putInt(0x4C + i * 4, -1)
        // Sector 0 (offset 512): points to FAT sector 7, next DIFAT sector = 0 (self-cycle!)
        buf.putInt(sectorSize, 7)
        for (i in 1 until 127) buf.putInt(sectorSize + i * 4, -1)
        buf.putInt(sectorSize + 127 * 4, 0)
        val collected = Ole2CompoundFile.collectFatSectorIds(
            fileBytes = oleBytes,
            buf = buf,
            sectorSize = sectorSize,
            firstDifatSector = 0,
            numDifatSectors = Int.MAX_VALUE
        )
        assertEquals(listOf(7), collected)

        // 3. ASCII PPM exits cleanly on EOF and honors cancelled CoroutineContext
        val truncatedP3 = "P3\n1000 1000\n255\n255 0 0\n".toByteArray(Charsets.US_ASCII)
        val cancelledJob = Job().apply { cancel() }
        try {
            ImagePrivacyAndLivePhotoEngine.decodePpm(truncatedP3, maxSide = 64, coroutineContext = cancelledJob)
            fail("Expected CancellationException for cancelled decodePpm")
        } catch (_: CancellationException) {
            // expected
        }
        // Without cancellation, truncated P3 must terminate fast (note Bitmap.createBitmap may return null/stub on JVM)
        runCatching { ImagePrivacyAndLivePhotoEngine.decodePpm(truncatedP3, maxSide = 64) }

        // 4. ArchiveConverter.readTarStream enforces skip budget incl. padding and handles EOF + cancellation
        val archive = ArchiveConverter()
        val entry1 = buildTarHeader("a.bin", 10L, '0') + ByteArray(512) // 10B payload + 502B pad = 512B skip
        val entry2 = buildTarHeader("b.bin", 10L, '0') + ByteArray(512)
        val listed = mutableListOf<String>()
        archive.readTarStream(
            input = ByteArrayInputStream(entry1 + entry2),
            maxTotalSkippedBytes = 511L
        ) { name, _, _ -> listed += name }
        assertEquals("Padding must count toward skip budget", listOf("a.bin"), listed)

        try {
            archive.readTarStream(
                input = ByteArrayInputStream(entry1),
                coroutineContext = cancelledJob
            ) { _, _, _ -> }
            fail("Expected CancellationException for cancelled readTarStream")
        } catch (_: CancellationException) {
            // expected
        }

        // Truncated payload stream hits EOF cleanly without hanging
        val truncatedTar = buildTarHeader("trunc.bin", 4096L, '0') + ByteArray(100)
        val truncListed = mutableListOf<String>()
        archive.readTarStream(input = ByteArrayInputStream(truncatedTar)) { name, _, _ -> truncListed += name }
        assertEquals(listOf("trunc.bin"), truncListed)

        // 5. FontConverter.reconstructGlyfAndLoca enforces maxGlyfBytes cap
        assertEquals(64L * 1024L * 1024L, FontConverter.MAX_GLYF_OUTPUT_BYTES)
        val glyfData = ByteArrayOutputStream().apply {
            val hdr = ByteBuffer.allocate(36).order(ByteOrder.BIG_ENDIAN).apply {
                putShort(0) // version
                putShort(0) // optionFlags
                putShort(1) // numGlyphs = 1
                putShort(0) // indexFormat
                putInt(2)   // nContourSize
                putInt(1)   // nPointsSize
                putInt(1)   // flagSize
                putInt(2)   // glyphSize
                putInt(0)   // compositeSize
                putInt(4)   // bboxSize
                putInt(0)   // instructionSize
            }.array()
            write(hdr)
            write(byteArrayOf(0x00, 0x01)) // nContours = 1
            write(byteArrayOf(0x01))       // nPoints = 1
            write(byteArrayOf(0x00))       // flag = 0 (triplet 0 => 1 byte delta)
            write(byteArrayOf(0x00, 0x00)) // dy=0, instrLen=0
            write(byteArrayOf(0x00, 0x00, 0x00, 0x00)) // bboxBitmap (0 -> compute bbox)
        }.toByteArray()
        try {
            FontConverter().reconstructGlyfAndLoca(glyfData, maxGlyfBytes = 8L)
            fail("Expected ConversionException when glyf output exceeds cap")
        } catch (e: ConversionException) {
            assertTrue(e.error is ConversionError.FileSizeLimitExceeded)
        }

        // 6. UriCacheRepository stageUris uses bounded 2 GB limit & periodic StatFs re-check
        assertEquals(2L * 1024L * 1024L * 1024L, UriCacheRepository.MAX_SINGLE_IMPORT_BYTES)
        val uriRepoSrc = resolveProjectFile("src/main/java/com/omniformat/app/data/io/UriCacheRepository.kt")
            .readText(Charsets.UTF_8)
        assertFalse("stageUris must not pass Long.MAX_VALUE", uriRepoSrc.contains("maxBytes = Long.MAX_VALUE"))
        assertTrue(uriRepoSrc.contains("maxBytes = MAX_SINGLE_IMPORT_BYTES"))
        assertTrue(uriRepoSrc.contains("bytesSinceSpaceCheck >= STORAGE_RECHECK_INTERVAL_BYTES"))
        assertTrue(uriRepoSrc.contains("catch (storage: InsufficientStorageException)"))
    }

    // --------------------------------------------------------- Task 4: PdfBoxInitializer & cleanup contracts

    @Test
    fun pdfBoxInitializer_retriesAfterFailureAndReplacesNonSingletonFlags() {
        PdfBoxInitializer.resetForTesting()
        assertFalse(PdfBoxInitializer.isReadyForTesting())
        assertFalse(PdfBoxInitializer.ensureReady(newNullContext()))
        assertFalse("Failed initialization must not latch ready=true", PdfBoxInitializer.isReadyForTesting())

        val engineDir = resolveProjectFile("src/main/java/com/omniformat/app/data/engine")
        for (name in listOf(
            "DocumentConverter.kt",
            "PdfToolbox.kt",
            "BarcodeCodecEngine.kt",
            "DocumentSuiteEngine.kt",
            "OfflineOcrEngine.kt"
        )) {
            val src = File(engineDir, name).readText(Charsets.UTF_8)
            assertFalse("$name must not contain AtomicBoolean pdfBoxReady", src.contains("pdfBoxReady = AtomicBoolean"))
            assertTrue("$name must delegate to PdfBoxInitializer.ensureReady", src.contains("PdfBoxInitializer.ensureReady(context)"))
        }

        val privacySrc = File(engineDir, "PrivacySecurityEngine.kt").readText(Charsets.UTF_8)
        assertFalse(
            "PrivacySecurityEngine.kt must not import Compose @Immutable",
            privacySrc.contains("androidx.compose.runtime.Immutable")
        )
    }
}
