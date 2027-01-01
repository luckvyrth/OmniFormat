package com.omniformat.app

import android.content.ContextWrapper
import com.omniformat.app.data.engine.DocumentConverter
import com.omniformat.app.data.engine.DocumentSuiteEngine
import com.omniformat.app.data.engine.FileInspectionField
import com.omniformat.app.data.engine.FileInspectionReport
import com.omniformat.app.data.engine.ImageConverter
import com.omniformat.app.data.engine.ImagePrivacyAndLivePhotoEngine
import com.omniformat.app.data.engine.MediaFileInspector
import com.omniformat.app.data.engine.OfficeDocumentEngine
import com.omniformat.app.data.engine.OfflineOcrEngine
import com.omniformat.app.data.engine.PrivacyRedactionMath
import com.omniformat.app.data.engine.PrivacySecurityEngine
import com.omniformat.app.data.engine.SpecializedDocumentEngine
import com.omniformat.app.domain.model.AppLanguage
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.ImportedFileItem
import com.omniformat.app.domain.model.QualityPreset
import com.omniformat.app.domain.model.ToolWorkspaceId
import com.omniformat.app.domain.model.spec
import com.omniformat.app.ui.components.formatInspectionSummary
import com.omniformat.app.ui.components.inspectionDialogCopy
import com.omniformat.app.ui.components.inspectionFieldLabel
import com.omniformat.app.ui.components.inspectionFieldValue
import com.omniformat.app.ui.components.resolveInspectionAppLanguage
import com.omniformat.app.ui.theme.stringsForLanguage
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDDocumentInformation
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FilterInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class V130InspectorAndOoxmlPrivacyUnitTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun newInspector(): MediaFileInspector {
        val ctx = object : ContextWrapper(null) {}
        return MediaFileInspector(ctx)
    }

    private fun newPrivacyEngine(): PrivacySecurityEngine {
        val ctx = object : ContextWrapper(null) {}
        val imageConverter = ImageConverter()
        val docConverter = DocumentConverter(ctx)
        val office = OfficeDocumentEngine(docConverter)
        val specialized = SpecializedDocumentEngine(docConverter, office)
        val ocr = OfflineOcrEngine(ctx, imageConverter)
        val suite = DocumentSuiteEngine(ctx, specialized, ocr)
        return PrivacySecurityEngine(ctx, suite, ImagePrivacyAndLivePhotoEngine(), imageConverter)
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

    private fun sampleCoreXml(): String = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <cp:coreProperties
            xmlns:cp="http://schemas.openxmlformats.org/package/2006/metadata/core-properties"
            xmlns:dc="http://purl.org/dc/elements/1.1/"
            xmlns:dcterms="http://purl.org/dc/terms/"
            xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance">
          <dc:title>Quarterly Roadmap</dc:title>
          <dc:subject>Internal Strategy</dc:subject>
          <dc:creator>Alice Chen</dc:creator>
          <cp:keywords>confidential,q4</cp:keywords>
          <cp:lastModifiedBy>Bob Lin</cp:lastModifiedBy>
          <dcterms:created xsi:type="dcterms:W3CDTF">2026-01-10T08:00:00Z</dcterms:created>
          <dcterms:modified xsi:type="dcterms:W3CDTF">2026-03-22T17:30:00Z</dcterms:modified>
        </cp:coreProperties>
    """.trimIndent()

    private fun sampleAppXml(): String = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <Properties xmlns="http://schemas.openxmlformats.org/officeDocument/2006/extended-properties">
          <Application>Microsoft Office Word</Application>
          <Pages>7</Pages>
          <Words>1420</Words>
          <Company>Acme Corp</Company>
          <Manager>Carol Wu</Manager>
        </Properties>
    """.trimIndent()

    private val evilEntityCoreXml = """
        <?xml version="1.0" encoding="UTF-8"?>
        <!DOCTYPE cp:coreProperties [
          <!ENTITY lol "SECRET_EXPANDED">
          <!ENTITY lol2 "&lol;&lol;&lol;&lol;">
        ]>
        <cp:coreProperties
            xmlns:cp="http://schemas.openxmlformats.org/package/2006/metadata/core-properties"
            xmlns:dc="http://purl.org/dc/elements/1.1/">
          <dc:creator>&lol2;</dc:creator>
        </cp:coreProperties>
    """.trimIndent()

    private fun buildGif89a(
        comments: List<String>,
        withGct: Boolean = true,
        paddingBeforeCommentBytes: Int = 0
    ): ByteArray {
        val out = ByteArrayOutputStream()
        // Header: GIF89a
        out.write("GIF89a".toByteArray(Charsets.US_ASCII))
        // Logical Screen Descriptor (1x1)
        out.write(byteArrayOf(1, 0, 1, 0, if (withGct) 0x80.toByte() else 0x00, 0, 0))
        // Optional 2-color GCT (6 bytes)
        if (withGct) {
            out.write(byteArrayOf(0, 0, 0, 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte()))
        }
        // Optional filler Application Extension sub-blocks to push comment past scan cap
        if (paddingBeforeCommentBytes > 0) {
            out.write(byteArrayOf(0x21, 0xFF.toByte()))
            var rem = paddingBeforeCommentBytes
            while (rem > 0) {
                val chunk = minOf(rem, 255)
                out.write(chunk)
                out.write(ByteArray(chunk) { 'X'.code.toByte() })
                rem -= chunk
            }
            out.write(0)
        }
        // Comment Extensions (0x21 0xFE) split into sub-blocks <= 255 bytes
        for (comment in comments) {
            out.write(byteArrayOf(0x21, 0xFE.toByte()))
            val raw = comment.toByteArray(Charsets.UTF_8)
            var off = 0
            while (off < raw.size) {
                val chunk = minOf(raw.size - off, 255)
                out.write(chunk)
                out.write(raw, off, chunk)
                off += chunk
            }
            out.write(0) // Block terminator
        }
        // Graphic Control Extension (0x21 0xF9)
        out.write(byteArrayOf(0x21, 0xF9.toByte(), 4, 0, 10, 0, 0, 0))
        // Minimal Image Descriptor + LZW payload
        out.write(byteArrayOf(0x2C, 0, 0, 0, 0, 1, 0, 1, 0, 0, 2, 2, 0x44, 0x01, 0))
        // Trailer
        out.write(0x3B)
        return out.toByteArray()
    }

    @Test
    fun `docx inspection and ooxml privacy metadata detect all core and app fields`() = runBlocking {
        val docx = createZip(
            tempFolder.newFile("report.docx"),
            mapOf(
                "docProps/core.xml" to sampleCoreXml().toByteArray(Charsets.UTF_8),
                "docProps/app.xml" to sampleAppXml().toByteArray(Charsets.UTF_8),
                "word/document.xml" to """<?xml version="1.0"?><w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body/></w:document>""".toByteArray(Charsets.UTF_8),
                "word/media/image1.png" to byteArrayOf(1, 2, 3),
                "word/media/image2.jpg" to byteArrayOf(4, 5, 6)
            )
        )

        val inspector = newInspector()
        val inspectReport = inspector.inspect(docx, "report.docx", FileFormat.DOCX)
        val fieldMap = inspectReport.fields.associate { it.labelKey to it.value }
        assertEquals("2", fieldMap["embedded_media"])
        assertEquals("7", fieldMap["pages"])
        assertEquals("1420", fieldMap["words"])
        assertEquals("Alice Chen", fieldMap["author"])
        assertEquals("Quarterly Roadmap", fieldMap["title"])
        assertEquals("5", fieldMap["entry_count"])

        val engine = newPrivacyEngine()
        val privacy = engine.inspectMetadata(docx, FileFormat.DOCX, "id-1", "report.docx")
        val byKey = privacy.findings.associateBy { it.key }
        assertEquals(10, byKey.size)
        assertEquals("Alice Chen", byKey.getValue("Author").valuePreview)
        assertTrue(byKey.getValue("Author").isHighRisk)
        assertEquals("Bob Lin", byKey.getValue("LastModifiedBy").valuePreview)
        assertTrue(byKey.getValue("LastModifiedBy").isHighRisk)
        assertEquals("Acme Corp", byKey.getValue("Company").valuePreview)
        assertTrue(byKey.getValue("Company").isHighRisk)
        assertEquals("Carol Wu", byKey.getValue("Manager").valuePreview)
        assertTrue(byKey.getValue("Manager").isHighRisk)

        assertEquals("Quarterly Roadmap", byKey.getValue("Title").valuePreview)
        assertFalse(byKey.getValue("Title").isHighRisk)
        assertEquals("Internal Strategy", byKey.getValue("Subject").valuePreview)
        assertFalse(byKey.getValue("Subject").isHighRisk)
        assertEquals("confidential,q4", byKey.getValue("Keywords").valuePreview)
        assertFalse(byKey.getValue("Keywords").isHighRisk)
        assertTrue(byKey.getValue("Created").valuePreview.startsWith("2026-01-10"))
        assertFalse(byKey.getValue("Created").isHighRisk)
        assertTrue(byKey.getValue("Modified").valuePreview.startsWith("2026-03-22"))
        assertFalse(byKey.getValue("Modified").isHighRisk)
        assertEquals("Microsoft Office Word", byKey.getValue("Application").valuePreview)
        assertFalse(byKey.getValue("Application").isHighRisk)
    }

    @Test
    fun `xlsx and pptx inspection count sheets slides and embedded media accurately`() = runBlocking {
        val xlsx = createZip(
            tempFolder.newFile("metrics.xlsx"),
            mapOf(
                "docProps/core.xml" to sampleCoreXml().toByteArray(Charsets.UTF_8),
                "docProps/app.xml" to sampleAppXml().toByteArray(Charsets.UTF_8),
                "xl/workbook.xml" to """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                      <sheets>
                        <sheet name="Summary" sheetId="1"/>
                        <sheet name="Q3" sheetId="2"/>
                        <sheet name="Q4" sheetId="3"/>
                      </sheets>
                    </workbook>
                """.trimIndent().toByteArray(Charsets.UTF_8),
                "xl/media/chart.png" to byteArrayOf(10, 20)
            )
        )
        val pptx = createZip(
            tempFolder.newFile("deck.pptx"),
            mapOf(
                "ppt/presentation.xml" to """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <p:presentation xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main">
                      <p:sldIdLst>
                        <p:sldId id="256"/>
                        <p:sldId id="257"/>
                      </p:sldIdLst>
                    </p:presentation>
                """.trimIndent().toByteArray(Charsets.UTF_8),
                "ppt/media/bg.jpg" to byteArrayOf(7, 8, 9)
            )
        )

        val inspector = newInspector()
        val xlsxFields = inspector.inspect(xlsx, "metrics.xlsx", FileFormat.XLSX).fields.associate { it.labelKey to it.value }
        assertEquals("3", xlsxFields["sheet_count"])
        assertEquals("1", xlsxFields["embedded_media"])

        val pptxFields = inspector.inspect(pptx, "deck.pptx", FileFormat.PPTX).fields.associate { it.labelKey to it.value }
        assertEquals("2", pptxFields["slide_count"])
        assertEquals("1", pptxFields["embedded_media"])

        val privacy = newPrivacyEngine().inspectMetadata(xlsx, FileFormat.XLSX, "id-2", "metrics.xlsx")
        assertTrue(privacy.hasHighRisk)
        assertTrue(privacy.findings.any { it.key == "Company" && it.valuePreview == "Acme Corp" && it.isHighRisk })
    }

    @Test
    fun `malicious entity core xml is blocked by both pure guard and inspectMetadata`() = runBlocking {
        // 1. Direct parser throws IllegalArgumentException
        try {
            PrivacyRedactionMath.inspectOoxmlCoreXmlBytes(evilEntityCoreXml.toByteArray(Charsets.UTF_8))
            fail("Expected IllegalArgumentException for <!ENTITY> core.xml")
        } catch (_: IllegalArgumentException) {
            // expected
        }

        // 2. PrivacySecurityEngine.inspectMetadata isolates and blocks core.xml without leaking or crashing,
        //    while still safely inspecting benign app.xml in the same DOCX container.
        val evilDocx = createZip(
            tempFolder.newFile("evil_meta.docx"),
            mapOf(
                "docProps/core.xml" to evilEntityCoreXml.toByteArray(Charsets.UTF_8),
                "docProps/app.xml" to sampleAppXml().toByteArray(Charsets.UTF_8)
            )
        )
        val report = newPrivacyEngine().inspectMetadata(evilDocx, FileFormat.DOCX, "evil-1", "evil_meta.docx")
        assertTrue("Malicious core.xml must produce high-risk security finding", report.hasHighRisk)
        assertTrue(
            report.findings.any {
                it.key == "XML:Security" &&
                    it.isHighRisk &&
                    it.valuePreview == "Blocked unsafe XML entity/DOCTYPE (core.xml)"
            }
        )
        assertFalse(
            "Security finding preview must not leak localized Guard text",
            report.findings.any { it.valuePreview.contains("检测") || it.valuePreview.contains("拦截") }
        )
        assertFalse(
            "Entity payload must never expand into findings",
            report.findings.any { it.valuePreview.contains("SECRET_EXPANDED") }
        )
        assertTrue(
            "Benign app.xml should still be parsed safely",
            report.findings.any { it.key == "Company" && it.valuePreview == "Acme Corp" && it.isHighRisk }
        )

        // 3. MediaFileInspector blocks malicious workbook.xml safely without crashing
        val evilXlsx = createZip(
            tempFolder.newFile("evil_wb.xlsx"),
            mapOf(
                "xl/workbook.xml" to evilEntityCoreXml.toByteArray(Charsets.UTF_8),
                "xl/media/a.png" to byteArrayOf(1)
            )
        )
        val inspectFields = newInspector().inspect(evilXlsx, "evil_wb.xlsx", FileFormat.XLSX)
            .fields.associate { it.labelKey to it.value }
        assertTrue(inspectFields.containsKey("security_warning"))
        assertEquals("1", inspectFields["embedded_media"])
    }

    @Test
    fun `gif comment extension 0x21 0xFE is parsed safely and stops at 1 MB scan cap`() = runBlocking {
        val longComment = "Created by OmniFormat Privacy Lab - " + "A".repeat(260)
        val gifBytes = buildGif89a(comments = listOf("Camera=SecretGIF", longComment))
        val gifFile = tempFolder.newFile("sample.gif").apply { writeBytes(gifBytes) }

        val report = newPrivacyEngine().inspectMetadata(gifFile, FileFormat.GIF, "gif-1", "sample.gif")
        assertTrue(report.hasHighRisk)
        assertTrue(report.findings.any { it.key == "GIF:Comment" && it.valuePreview == "Camera=SecretGIF" && it.isHighRisk })
        assertTrue(report.findings.any { it.key == "GIF:Comment" && it.valuePreview.startsWith("Created by OmniFormat") })

        // Verify strict 1 MB scan cap: comment positioned past 1 MB must NOT be read
        val hugeGifBytes = buildGif89a(
            comments = listOf("BEYOND_ONE_MEGABYTE_SECRET"),
            paddingBeforeCommentBytes = 1024 * 1024 + 4096
        )
        var bytesReadFromStream = 0L
        val countingStream = object : FilterInputStream(hugeGifBytes.inputStream()) {
            override fun read(): Int {
                val v = super.read()
                if (v >= 0) bytesReadFromStream++
                return v
            }

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                val n = super.read(b, off, len)
                if (n > 0) bytesReadFromStream += n
                return n
            }
        }
        val cappedFindings = PrivacyRedactionMath.inspectGifCommentsStream(countingStream)
        assertTrue("Comment beyond 1 MB must not be reported", cappedFindings.isEmpty())
        assertTrue(
            "GIF scanner must not read beyond 1 MB (read=$bytesReadFromStream)",
            bytesReadFromStream <= PrivacyRedactionMath.MAX_GIF_SCAN_BYTES
        )
    }

    @Test
    fun `pdf inspection reports pages physical size rotation encryption author and creator`() = runBlocking {
        val inspector = newInspector()

        // 1. Standard 2-page A4 PDF
        val a4Pdf = tempFolder.newFile("doc.pdf")
        PDDocument(MemoryUsageSetting.setupTempFileOnly()).use { doc ->
            doc.addPage(PDPage(PDRectangle.A4))
            doc.addPage(PDPage(PDRectangle.A4))
            doc.documentInformation = PDDocumentInformation().apply {
                author = "Alice Smith"
                creator = "OmniUnitTest PDF Maker"
                producer = "Apache PDFBox Test"
            }
            doc.save(a4Pdf)
        }
        val a4Fields = inspector.inspect(a4Pdf, "doc.pdf", FileFormat.PDF).fields.associate { it.labelKey to it.value }
        assertEquals("2", a4Fields["pages"])
        assertEquals("No", a4Fields["encrypted"])
        assertEquals("210.0 × 297.0 mm (595 × 842 pt)", a4Fields["page_size"])
        assertEquals("Alice Smith", a4Fields["author"])
        assertEquals("OmniUnitTest PDF Maker", a4Fields["creator"])
        assertEquals("Apache PDFBox Test", a4Fields["producer"])

        // 2. Rotated 90° page swaps physical width/height
        val rotPdf = tempFolder.newFile("rot.pdf")
        PDDocument(MemoryUsageSetting.setupTempFileOnly()).use { doc ->
            doc.addPage(PDPage(PDRectangle.A4).apply { rotation = 90 })
            doc.save(rotPdf)
        }
        val rotFields = inspector.inspect(rotPdf, "rot.pdf", FileFormat.PDF).fields.associate { it.labelKey to it.value }
        assertEquals("297.0 × 210.0 mm (842 × 595 pt)", rotFields["page_size"])

        // 3. Password-protected PDF reports encrypted = Yes cleanly
        val encPdf = tempFolder.newFile("enc.pdf")
        PDDocument(MemoryUsageSetting.setupTempFileOnly()).use { doc ->
            doc.addPage(PDPage(PDRectangle.A4))
            val policy = StandardProtectionPolicy("owner123", "user123", AccessPermission()).apply {
                encryptionKeyLength = 128
            }
            doc.protect(policy)
            doc.save(encPdf)
        }
        val encFields = inspector.inspect(encPdf, "enc.pdf", FileFormat.PDF).fields.associate { it.labelKey to it.value }
        assertEquals("Yes", encFields["encrypted"])
    }

    @Test
    fun `archive scan caps at 5000 entries and font detection parses sfnt magic headers`() = runBlocking {
        val inspector = newInspector()

        // 1. ZIP with 5,010 entries caps cleanly at "5000+"
        val bigZip = tempFolder.newFile("many.zip")
        ZipOutputStream(bigZip.outputStream().buffered()).use { zos ->
            val payload = "hi".toByteArray(Charsets.US_ASCII)
            for (i in 0 until 5_010) {
                zos.putNextEntry(ZipEntry("f_$i.txt"))
                zos.write(payload)
                zos.closeEntry()
            }
        }
        val zipFields = inspector.inspect(bigZip, "many.zip", FileFormat.ZIP).fields.associate { it.labelKey to it.value }
        assertEquals("5000+", zipFields["entry_count"])
        assertEquals("10 KB", zipFields["uncompressed_size"])

        // 2. Minimal TrueType font header (0x00010000 + 12 tables)
        val ttfFile = tempFolder.newFile("sample.ttf").apply {
            writeBytes(byteArrayOf(0x00, 0x01, 0x00, 0x00, 0x00, 0x0C, 0, 0, 0, 0, 0, 0))
        }
        val ttfFields = inspector.inspect(ttfFile, "sample.ttf", FileFormat.TTF).fields.associate { it.labelKey to it.value }
        assertEquals("TrueType (TTF)", ttfFields["font_format"])
        assertEquals("12", ttfFields["sfnt_tables"])
        assertEquals("12 B", ttfFields["file_size"])
    }

    @Test
    fun `inspector formatting helpers and 5-language dialog labels stay complete with zero material icon imports`() {
        assertEquals("01:30", MediaFileInspector.formatDurationMs(90_400L))
        assertEquals("1:01:01", MediaFileInspector.formatDurationMs(3_661_000L))
        assertEquals("01:30", MediaFileInspector.formatDurationSeconds("90.4"))
        assertNull(MediaFileInspector.formatDurationSeconds("NaN"))
        assertNull(MediaFileInspector.formatDurationSeconds("Infinity"))
        assertNull(MediaFileInspector.formatDurationSeconds("-5"))
        assertEquals("1.50 Mbps", MediaFileInspector.formatBitrateBps(1_500_000L))
        assertEquals("128 kbps", MediaFileInspector.formatBitrateBps(128_000L))
        assertEquals("29.97 fps", MediaFileInspector.formatFrameRate("30000/1001"))
        assertEquals("30 fps", MediaFileInspector.formatFrameRate("30/1"))
        assertEquals("44.1 kHz", MediaFileInspector.formatSampleRate("44100"))
        assertEquals("48 kHz", MediaFileInspector.formatSampleRate("48000"))
        assertEquals("2 ch (Stereo)", MediaFileInspector.formatChannels(2, null))

        val keys = listOf(
            "resolution", "orientation", "camera", "capture_time", "gps",
            "pages", "page_size", "encrypted", "author", "title", "creator", "producer",
            "duration", "bitrate", "video_codec", "frame_rate",
            "audio_codec", "sample_rate", "channels",
            "embedded_media", "sheet_count", "slide_count", "words",
            "entry_count", "uncompressed_size", "encrypted_entries",
            "font_format", "sfnt_tables", "file_size", "security_warning"
        )
        val sampleReport = FileInspectionReport(
            fileName = "demo.pdf",
            format = FileFormat.PDF,
            fileSizeBytes = 4096L,
            fields = listOf(
                FileInspectionField("pages", "3"),
                FileInspectionField("encrypted", "Yes"),
                FileInspectionField("gps", "None"),
                FileInspectionField("orientation", "90° CW"),
                FileInspectionField("security_warning", "Blocked unsafe workbook.xml")
            )
        )
        for (lang in AppLanguage.entries) {
            assertEquals(lang, resolveInspectionAppLanguage(stringsForLanguage(lang)))
            val copy = inspectionDialogCopy(lang)
            assertTrue(copy.title.isNotBlank())
            assertTrue(copy.copySummary.isNotBlank())
            assertTrue(copy.copied.isNotBlank())
            assertTrue(copy.close.isNotBlank())
            keys.forEach { k ->
                assertTrue("Blank label for $lang / $k", inspectionFieldLabel(k, lang).isNotBlank())
            }
            val yes = inspectionFieldValue(FileInspectionField("encrypted", "Yes"), lang)
            val no = inspectionFieldValue(FileInspectionField("encrypted", "No"), lang)
            val present = inspectionFieldValue(FileInspectionField("gps", "Present"), lang)
            val none = inspectionFieldValue(FileInspectionField("gps", "None"), lang)
            val blocked = inspectionFieldValue(FileInspectionField("security_warning", "Blocked unsafe workbook.xml"), lang)
            val rot90 = inspectionFieldValue(FileInspectionField("orientation", "90° CW"), lang)
            val mono = inspectionFieldValue(FileInspectionField("channels", "1 ch (Mono)"), lang)
            val stereo = inspectionFieldValue(FileInspectionField("channels", "2 ch (Stereo)"), lang)
            assertTrue(blocked.contains("workbook.xml"))
            if (lang == AppLanguage.EN) {
                assertEquals("Yes", yes)
                assertEquals("No", no)
                assertEquals("Present", present)
                assertEquals("None", none)
                assertEquals("Blocked unsafe workbook.xml", blocked)
                assertEquals("90° CW", rot90)
                assertEquals("1 ch (Mono)", mono)
                assertEquals("2 ch (Stereo)", stereo)
            } else {
                assertNotEquals("Yes", yes)
                assertNotEquals("No", no)
                assertNotEquals("Present", present)
                assertNotEquals("None", none)
                assertNotEquals("Blocked unsafe workbook.xml", blocked)
                assertNotEquals("90° CW", rot90)
                assertNotEquals("1 ch (Mono)", mono)
                assertNotEquals("2 ch (Stereo)", stereo)
            }
            for (token in listOf("Normal (0°)", "180°", "270° CW", "Flip H", "Flip V", "Transpose", "Transverse")) {
                assertTrue(inspectionFieldValue(FileInspectionField("orientation", token), lang).isNotBlank())
            }
            val summary = formatInspectionSummary(sampleReport, lang)
            assertTrue(summary.contains("demo.pdf"))
            assertTrue(summary.contains("PDF"))
            assertTrue(summary.contains("3"))
            assertTrue(summary.contains(yes))
            assertTrue(summary.contains(none))
            assertTrue(summary.contains(rot90))
            assertTrue(summary.contains(blocked))
        }

        // Verify FileInspectionDialog.kt strictly forbids androidx.compose.material.icons imports
        val candidates = listOf(
            File("src/main/java/com/omniformat/app/ui/components/FileInspectionDialog.kt"),
            File("app/src/main/java/com/omniformat/app/ui/components/FileInspectionDialog.kt")
        )
        val dialogFile = candidates.first { it.exists() }
        val src = dialogFile.readText(Charsets.UTF_8)
        assertFalse(
            "FileInspectionDialog.kt must not import androidx.compose.material.icons",
            src.contains("androidx.compose.material.icons")
        )
        assertTrue(src.contains("OmniBrandIcons"))
        assertTrue(src.contains("squircleShape"))
        assertTrue(src.contains("isDuotoneTheme"))
        assertTrue(src.contains("tnum"))
    }

    @Test
    fun `ooxml scrubMetadata round-trip removes core and app findings and preserves payload bytes`() = runBlocking {
        val engine = newPrivacyEngine()
        val contentTypes = """<?xml version="1.0"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"/>""".toByteArray(Charsets.UTF_8)
        val rels = """<?xml version="1.0"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"/>""".toByteArray(Charsets.UTF_8)
        val wordDocXml = """<?xml version="1.0"?><w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body><w:p><w:r><w:t>Hello</w:t></w:r></w:p></w:body></w:document>""".toByteArray(Charsets.UTF_8)
        val wordMedia = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 1, 2, 3, 4, 5)
        val xlWorkbook = """<?xml version="1.0"?><workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheets><sheet name="S1" sheetId="1"/></sheets></workbook>""".toByteArray(Charsets.UTF_8)
        val xlMedia = byteArrayOf(10, 20, 30, 40)
        val pptPres = """<?xml version="1.0"?><p:presentation xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"><p:sldIdLst><p:sldId id="256"/></p:sldIdLst></p:presentation>""".toByteArray(Charsets.UTF_8)
        val pptMedia = byteArrayOf(99, 88, 77)

        val cases = listOf(
            Triple(
                FileFormat.DOCX,
                mapOf(
                    "[Content_Types].xml" to contentTypes,
                    "_rels/.rels" to rels,
                    "docProps/core.xml" to sampleCoreXml().toByteArray(Charsets.UTF_8),
                    "docProps/app.xml" to sampleAppXml().toByteArray(Charsets.UTF_8),
                    "word/document.xml" to wordDocXml,
                    "word/media/image1.png" to wordMedia
                ),
                listOf("word/document.xml", "word/media/image1.png", "[Content_Types].xml", "_rels/.rels")
            ),
            Triple(
                FileFormat.XLSX,
                mapOf(
                    "[Content_Types].xml" to contentTypes,
                    "_rels/.rels" to rels,
                    "docProps/core.xml" to sampleCoreXml().toByteArray(Charsets.UTF_8),
                    "docProps/app.xml" to sampleAppXml().toByteArray(Charsets.UTF_8),
                    "xl/workbook.xml" to xlWorkbook,
                    "xl/media/chart.png" to xlMedia
                ),
                listOf("xl/workbook.xml", "xl/media/chart.png")
            ),
            Triple(
                FileFormat.PPTX,
                mapOf(
                    "[Content_Types].xml" to contentTypes,
                    "_rels/.rels" to rels,
                    "docProps/core.xml" to sampleCoreXml().toByteArray(Charsets.UTF_8),
                    "docProps/app.xml" to sampleAppXml().toByteArray(Charsets.UTF_8),
                    "ppt/presentation.xml" to pptPres,
                    "ppt/media/bg.jpg" to pptMedia
                ),
                listOf("ppt/presentation.xml", "ppt/media/bg.jpg")
            )
        )

        for ((fmt, entries, preservedKeys) in cases) {
            val src = createZip(tempFolder.newFile("dirty.${fmt.extension}"), entries)
            val clean = tempFolder.newFile("clean.${fmt.extension}")

            val before = engine.inspectMetadata(src, fmt, "b-${fmt.name}", src.name)
            val beforeKeys = before.findings.map { it.key }.toSet()
            assertTrue("Expected Author before scrub for $fmt", "Author" in beforeKeys)
            assertTrue("Expected Company before scrub for $fmt", "Company" in beforeKeys)
            assertTrue("Expected Manager before scrub for $fmt", "Manager" in beforeKeys)

            engine.scrubMetadata(src, fmt, fmt, QualityPreset.LOSSLESS, clean) {}

            ZipFile(clean).use { zip ->
                for (key in preservedKeys) {
                    val outBytes = zip.getInputStream(zip.getEntry(key)).use { it.readBytes() }
                    assertArrayEquals("Entry $key must match byte-for-byte for $fmt", entries.getValue(key), outBytes)
                }
            }

            val after = engine.inspectMetadata(clean, fmt, "a-${fmt.name}", clean.name)
            assertTrue("Expected 0 findings after scrub for $fmt, got ${after.findings}", after.findings.isEmpty())
        }

        // Zip-Slip path must be rejected and must not leave partial output behind
        val slipSrc = createZip(
            tempFolder.newFile("slip.docx"),
            mapOf("../escape.txt" to "boom".toByteArray(Charsets.UTF_8))
        )
        val slipOut = File(tempFolder.root, "slip_out.docx")
        try {
            engine.stripOoxmlMetadataLossless(slipSrc, slipOut) {}
            fail("Expected IllegalArgumentException for Zip-Slip entry")
        } catch (_: IllegalArgumentException) {
            assertFalse("Partial output must be deleted on Zip-Slip failure", slipOut.exists())
        }
    }

    @Test
    fun `stripGifCommentsStream strips all comments while preserving animated GIF89a frames`() {
        fun buildAnimatedGif(includeComments: Boolean): ByteArray {
            val out = ByteArrayOutputStream()
            out.write("GIF89a".toByteArray(Charsets.US_ASCII))
            // LSD: 2x2 with 2-color GCT
            out.write(byteArrayOf(2, 0, 2, 0, 0x80.toByte(), 0, 0))
            out.write(byteArrayOf(0, 0, 0, 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte()))
            // NETSCAPE2.0 looping Application Extension
            out.write(byteArrayOf(0x21, 0xFF.toByte(), 11))
            out.write("NETSCAPE2.0".toByteArray(Charsets.US_ASCII))
            out.write(byteArrayOf(3, 1, 0, 0, 0))
            if (includeComments) {
                out.write(byteArrayOf(0x21, 0xFE.toByte(), 10))
                out.write("SecretOne!".toByteArray(Charsets.UTF_8))
                out.write(0)
            }
            // Frame 1: GCE + Image Descriptor + LZW
            out.write(byteArrayOf(0x21, 0xF9.toByte(), 4, 0x04, 10, 0, 0, 0))
            out.write(byteArrayOf(0x2C, 0, 0, 0, 0, 2, 0, 2, 0, 0, 2, 2, 0x44, 0x01, 0))
            if (includeComments) {
                out.write(byteArrayOf(0x21, 0xFE.toByte(), 10))
                out.write("SecretTwo!".toByteArray(Charsets.UTF_8))
                out.write(0)
            }
            // Frame 2: GCE + Image Descriptor with 2-color LCT + LZW
            out.write(byteArrayOf(0x21, 0xF9.toByte(), 4, 0x04, 20, 0, 0, 0))
            out.write(byteArrayOf(0x2C, 0, 0, 0, 0, 2, 0, 2, 0, 0x80.toByte()))
            out.write(byteArrayOf(0x10, 0x20, 0x30, 0x40, 0x50, 0x60))
            out.write(byteArrayOf(2, 2, 0x4C, 0x01, 0))
            out.write(0x3B)
            return out.toByteArray()
        }

        val dirty = buildAnimatedGif(includeComments = true)
        val expectedClean = buildAnimatedGif(includeComments = false)
        val before = PrivacyRedactionMath.inspectGifCommentsStream(dirty.inputStream())
        assertEquals(2, before.size)

        val out = ByteArrayOutputStream()
        assertTrue(PrivacyRedactionMath.stripGifCommentsStream(dirty.inputStream(), out))
        val cleaned = out.toByteArray()
        assertEquals("GIF89a", String(cleaned, 0, 6, Charsets.US_ASCII))
        assertEquals(0x3B.toByte(), cleaned.last())
        assertArrayEquals(expectedClean, cleaned)
        assertTrue(PrivacyRedactionMath.inspectGifCommentsStream(cleaned.inputStream()).isEmpty())
    }

    @Test
    fun `WORKFLOW_STRIP_EXIF accepts ooxml tiff and gif and image fallback reports file_size`() = runBlocking {
        val spec = ToolWorkspaceId.WORKFLOW_STRIP_EXIF.spec()
        for (fmt in listOf(FileFormat.DOCX, FileFormat.XLSX, FileFormat.PPTX, FileFormat.TIFF, FileFormat.GIF)) {
            assertTrue("WORKFLOW_STRIP_EXIF must accept $fmt", fmt in spec.acceptedFormats.orEmpty())
            assertTrue("WORKFLOW_STRIP_EXIF supportedInputs must include ${fmt.label}", spec.supportedInputs.contains(fmt.label))
        }
        assertTrue(spec.mimeTypes.contains("application/vnd.openxmlformats-officedocument.wordprocessingml.document"))
        assertTrue(spec.mimeTypes.contains("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
        assertTrue(spec.mimeTypes.contains("application/vnd.openxmlformats-officedocument.presentationml.presentation"))
        assertEquals(
            FileFormat.GIF,
            spec.resolveTargets(listOf(ImportedFileItem("g", "anim.gif", FileFormat.GIF, 128L, "128 B"))).first()
        )
        assertEquals(
            FileFormat.TIFF,
            spec.resolveTargets(listOf(ImportedFileItem("t", "scan.tiff", FileFormat.TIFF, 128L, "128 B"))).first()
        )

        val svg = tempFolder.newFile("icon.svg").apply {
            writeText("""<svg xmlns="http://www.w3.org/2000/svg" width="16" height="16"/>""")
        }
        val svgFields = newInspector().inspect(svg, "icon.svg", FileFormat.SVG).fields.associate { it.labelKey to it.value }
        assertTrue("Expected file_size fallback for SVG when bounds/EXIF empty", svgFields.containsKey("file_size"))
    }
}
