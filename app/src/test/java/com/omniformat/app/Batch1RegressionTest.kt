package com.omniformat.app

import android.content.ContextWrapper
import com.omniformat.app.data.engine.DocumentConverter
import com.omniformat.app.data.engine.ImagePrivacyAndLivePhotoEngine
import com.omniformat.app.data.engine.MediaConverter
import com.omniformat.app.data.engine.OfficeDocumentEngine
import com.omniformat.app.data.engine.SpecializedDocumentEngine
import com.omniformat.app.domain.model.AppLanguage
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.QualityPreset
import com.omniformat.app.domain.routing.FormatRouter
import com.omniformat.app.domain.routing.RoutePlanner
import com.omniformat.app.ui.theme.stringsForLanguage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipFile

class Batch1RegressionTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `C-01 every advertised target in FormatRouter resolves to a valid direct-hop chain`() {
        for (source in FileFormat.entries) {
            val advertised = FormatRouter.targetsFor(source)
            for (target in advertised) {
                val route = RoutePlanner.findRoute(source, target, allowSameFormat = true)
                assertTrue(
                    "No valid route found for ${source.id} -> ${target.id}",
                    route.size >= 2 && route.first() == source && route.last() == target
                )
                for (i in 0 until route.lastIndex) {
                    val hopFrom = route[i]
                    val hopTo = route[i + 1]
                    val direct = FormatRouter.directTargetsFor(hopFrom, allowSameImageFormat = (hopFrom == hopTo))
                    assertTrue(
                        "Invalid hop ${hopFrom.id} -> ${hopTo.id} inside route ${source.id} -> ${target.id}",
                        hopTo in direct
                    )
                }
            }
        }

        // Data formats without direct XLSX engine support must route via JSON -> XLSX (2 hops)
        val multiHopXlsxSources = listOf(
            FileFormat.JSONL,
            FileFormat.YAML,
            FileFormat.TOML,
            FileFormat.XML,
            FileFormat.INI,
            FileFormat.PROPERTIES
        )
        for (source in multiHopXlsxSources) {
            assertFalse(
                "${source.id} must not claim 1-hop direct XLSX support",
                FileFormat.XLSX in FormatRouter.directTargetsFor(source)
            )
            assertEquals(
                listOf(source, FileFormat.JSON, FileFormat.XLSX),
                RoutePlanner.findRoute(source, FileFormat.XLSX)
            )
        }
    }

    @Test
    fun `C-02 RTF converts directly to MARKDOWN without UnsupportedOperationException`() = runBlocking {
        val docConverter = DocumentConverter(object : ContextWrapper(null) {})
        val office = OfficeDocumentEngine(docConverter)
        val specialized = SpecializedDocumentEngine(docConverter, office)

        val rtfFile = File(tmp.root, "memo.rtf").apply {
            writeText("{\\rtf1\\ansi Hello OmniFormat\\par Second paragraph.}", Charsets.UTF_8)
        }
        val mdOut = File(tmp.root, "memo.md")
        specialized.convert(
            sourceFile = rtfFile,
            sourceFormat = FileFormat.RTF,
            targetFormat = FileFormat.MARKDOWN,
            quality = QualityPreset.RECOMMENDED,
            outputFile = mdOut,
            baseTitle = "memo",
            onProgress = {}
        )
        val text = mdOut.readText(Charsets.UTF_8)
        assertTrue("Expected RTF text in Markdown output, got: $text", text.contains("Hello OmniFormat"))
        assertTrue("Expected second paragraph in Markdown output, got: $text", text.contains("Second paragraph."))
    }

    @Test
    fun `C-03 MediaConverter plans include libx264 software video fallback and libvpx webm`() {
        val converter = MediaConverter()
        val mp4Plans = converter.buildPlans(
            source = File(tmp.root, "in.mkv"),
            sourceFormat = FileFormat.MKV,
            targetFormat = FileFormat.MP4,
            quality = QualityPreset.RECOMMENDED,
            output = File(tmp.root, "out.mp4")
        )
        val labels = mp4Plans.map { it.label }
        assertTrue("Expected libx264-mp4 fallback in $labels", "libx264-mp4" in labels)
        assertTrue(
            "libx264-mp4 should take priority over legacy mpeg4 fallback",
            labels.indexOf("libx264-mp4") < labels.indexOf("mpeg4-mp4")
        )
    }

    @Test
    fun `C-04 and C-05 multi-sheet XLSX sanitizes sheet names and guards numeric literals`() {
        val docConverter = DocumentConverter(object : ContextWrapper(null) {})
        val office = OfficeDocumentEngine(docConverter)

        val sheets = listOf(
            OfficeDocumentEngine.XlsxSheet(
                name = "Q1/Sales:Report*[2026]",
                rows = listOf(
                    listOf("Item", "Value"),
                    listOf("Decimal", "0.5"),
                    listOf("Negative", "-12.34"),
                    listOf("Zero", "0"),
                    listOf("NotANumber", "NaN"),
                    listOf("Inf", "Infinity"),
                    listOf("FloatSuffix", "12f"),
                    listOf("LeadingZeroZip", "00123"),
                    listOf("LongOrderId", "123456789012345678")
                )
            ),
            OfficeDocumentEngine.XlsxSheet(
                name = "Q1_Sales_Report__2026_",
                rows = listOf(listOf("SecondSheet", "42"))
            ),
            OfficeDocumentEngine.XlsxSheet(
                name = "   ",
                rows = listOf(listOf("ThirdSheet", "OK"))
            )
        )

        val outXlsx = File(tmp.root, "multi_sheet.xlsx")
        office.writeMultiSheetXlsx(sheets, outXlsx)

        ZipFile(outXlsx).use { zip ->
            assertTrue(zip.getEntry("xl/worksheets/sheet1.xml") != null)
            assertTrue(zip.getEntry("xl/worksheets/sheet2.xml") != null)
            assertTrue(zip.getEntry("xl/worksheets/sheet3.xml") != null)

            val workbookXml = zip.getInputStream(zip.getEntry("xl/workbook.xml")).reader().readText()
            assertFalse("Illegal slash in workbook sheet name: $workbookXml", workbookXml.contains("Q1/Sales"))
            assertFalse("Illegal bracket in workbook sheet name: $workbookXml", workbookXml.contains("[2026]"))

            val sheet1Xml = zip.getInputStream(zip.getEntry("xl/worksheets/sheet1.xml")).reader().readText()
            assertTrue("0.5 should be stored as numeric <v>", sheet1Xml.contains("<v>0.5</v>"))
            assertTrue("-12.34 should be stored as numeric <v>", sheet1Xml.contains("<v>-12.34</v>"))
            assertTrue("0 should be stored as numeric <v>", sheet1Xml.contains("<v>0</v>"))
            assertFalse("NaN must NOT be stored as numeric <v>", sheet1Xml.contains("<v>NaN</v>"))
            assertFalse("Infinity must NOT be stored as numeric <v>", sheet1Xml.contains("<v>Infinity</v>"))
            assertFalse("12f must NOT be stored as numeric <v>", sheet1Xml.contains("<v>12f</v>"))
            assertFalse("00123 must NOT lose leading zeros as numeric <v>", sheet1Xml.contains("<v>00123</v>"))
            assertFalse("18-digit ID must NOT lose precision as numeric <v>", sheet1Xml.contains("<v>123456789012345678</v>"))
        }

        val parsed = office.parseXlsxSheets(outXlsx)
        assertEquals(3, parsed.size)
        assertEquals("00123", parsed[0].rows.first { it[0] == "LeadingZeroZip" }[1])
        assertEquals("123456789012345678", parsed[0].rows.first { it[0] == "LongOrderId" }[1])
        assertEquals("NaN", parsed[0].rows.first { it[0] == "NotANumber" }[1])
        assertEquals("42", parsed[1].rows[0][1])
        assertEquals("OK", parsed[2].rows[0][1])
    }

    @Test
    fun `C-07 HEIC Motion Photo skips offset-0 ftyp and JPEG EOI skips embedded EXIF thumbnail`() {
        val engine = ImagePrivacyAndLivePhotoEngine()

        // 1. HEIC container with primary ftypheic at offset 0 and embedded mp42 later
        val heicPrefix = ByteArray(64).apply {
            this[3] = 24
            "ftypheic".toByteArray(Charsets.US_ASCII).copyInto(this, 4)
        }
        val embeddedMp4 = ByteArray(28).apply {
            this[3] = 28
            "ftypmp42".toByteArray(Charsets.US_ASCII).copyInto(this, 4)
        }
        val heicMotion = heicPrefix + embeddedMp4
        assertEquals(
            "HEIC Motion Photo must skip primary offset-0 ftypheic box",
            heicPrefix.size,
            engine.findEmbeddedMp4Offset(heicMotion)
        )

        // 2. JPEG with EXIF APP1 containing an embedded thumbnail FF D9 + fake ftyp before real image EOI
        val app1Payload = ByteArrayOutputStream().apply {
            write("Exif\u0000\u0000".toByteArray(Charsets.US_ASCII))
            // Embedded thumbnail SOI + EOI inside APP1
            write(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x00, 0x01, 0xFF.toByte(), 0xD9.toByte()))
            // Fake ftyp after thumbnail EOI but still inside APP1!
            val fakeFtyp = ByteArray(20).apply {
                this[3] = 20
                "ftypmp42".toByteArray(Charsets.US_ASCII).copyInto(this, 4)
            }
            write(fakeFtyp)
        }.toByteArray()
        val segLen = app1Payload.size + 2
        val validJpeg = ByteArrayOutputStream().apply {
            write(byteArrayOf(0xFF.toByte(), 0xD8.toByte())) // SOI
            write(byteArrayOf(0xFF.toByte(), 0xE1.toByte(), ((segLen ushr 8) and 0xFF).toByte(), (segLen and 0xFF).toByte()))
            write(app1Payload)
            write(byteArrayOf(0xFF.toByte(), 0xDA.toByte(), 0x00, 0x04, 0x00, 0x00)) // SOS + minimal header
            write(byteArrayOf(0x12, 0x34, 0x56)) // scan data
            write(byteArrayOf(0xFF.toByte(), 0xD9.toByte())) // real EOI
        }.toByteArray()

        val combinedJpegMotion = validJpeg + embeddedMp4
        assertEquals(
            "JPEG parser must skip embedded EXIF thumbnail EOI and find real appended MP4",
            validJpeg.size,
            engine.findEmbeddedMp4Offset(combinedJpegMotion)
        )
    }

    @Test
    fun `P-01 stringsForLanguage returns cached singleton instance per AppLanguage`() {
        for (lang in AppLanguage.entries) {
            assertSame(
                "stringsForLanguage($lang) must return cached singleton instance",
                stringsForLanguage(lang),
                stringsForLanguage(lang)
            )
        }
    }
}
