package com.omniformat.app

import android.content.ContextWrapper
import com.omniformat.app.data.engine.DocumentConverter
import com.omniformat.app.data.engine.LegacyDocParser
import com.omniformat.app.data.engine.OfficeDocumentEngine
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.QualityPreset
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipFile

class PhaseADocFidelityTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `DOCX preserves exact run-order image positions, display dimensions, alignments, rich runs, page geometry and table grid`() {
        val docConverter = DocumentConverter(object : ContextWrapper(null) {})
        val office = OfficeDocumentEngine(docConverter)

        val pngBytes = minimalValidPng(240, 120)
        val inputBlocks = listOf(
            OfficeDocumentEngine.DocxBlock(
                text = "年度产品架构报告",
                headingLevel = 1,
                isBold = true,
                fontSizePt = 18f,
                textColorHex = "1D4ED8",
                alignment = 1,
                pageWidthPt = 595.3f,
                pageHeightPt = 841.9f,
                pageMarginH = 54f,
                pageMarginV = 56f
            ),
            OfficeDocumentEngine.DocxBlock(
                text = "第一段正文包含加粗与红色高亮。",
                runs = listOf(
                    OfficeDocumentEngine.TextRun("第一段正文包含"),
                    OfficeDocumentEngine.TextRun("加粗", isBold = true),
                    OfficeDocumentEngine.TextRun("与"),
                    OfficeDocumentEngine.TextRun("红色高亮", isBold = true, colorHex = "DC2626"),
                    OfficeDocumentEngine.TextRun("。")
                ),
                firstLineIndentPt = 22f
            ),
            OfficeDocumentEngine.DocxBlock(
                imageBytes = pngBytes,
                imageMime = "image/png",
                imageName = "fig1_left.png",
                imageWidthPt = 220f,
                imageHeightPt = 110f,
                imageAlignment = 0
            ),
            OfficeDocumentEngine.DocxBlock(
                text = "中间说明段落必须出现在图一之后、表格之前。"
            ),
            OfficeDocumentEngine.DocxBlock(
                tableRows = listOf(
                    listOf("编号", "项目名称", "状态"),
                    listOf("01", "PDF 布局重构", "已完成")
                ),
                tableColWidthFractions = listOf(0.20f, 0.55f, 0.25f)
            ),
            OfficeDocumentEngine.DocxBlock(
                imageBytes = pngBytes,
                imageMime = "image/png",
                imageName = "fig2_right.png",
                imageWidthPt = 160f,
                imageHeightPt = 80f,
                imageAlignment = 2
            ),
            OfficeDocumentEngine.DocxBlock(
                text = "尾段必须位于图二之后。"
            )
        )

        val outDocx = File(tmp.root, "rich_roundtrip.docx")
        office.writeDocxBlocks(inputBlocks, outDocx)

        // Verify styles.xml uses real Office font names (no CSS "sans-serif") and document.xml has pgMar + tblGrid
        ZipFile(outDocx).use { zf ->
            val stylesXml = zf.getInputStream(zf.getEntry("word/styles.xml")).bufferedReader().readText()
            assertFalse("styles.xml must not use CSS 'sans-serif'", stylesXml.contains("sans-serif"))
            assertTrue(stylesXml.contains("Calibri"))
            assertTrue(stylesXml.contains("Microsoft YaHei"))
            val docXml = zf.getInputStream(zf.getEntry("word/document.xml")).bufferedReader().readText()
            assertTrue("document.xml must contain w:pgMar", docXml.contains("<w:pgMar"))
            assertTrue("document.xml must contain w:tblGrid", docXml.contains("<w:tblGrid>"))
        }

        val parsed = office.parseDocxBlocks(outDocx)
        assertEquals(7, parsed.size)

        // Check page geometry preserved
        assertEquals(595.3f, parsed[0].pageWidthPt ?: 0f, 1.5f)
        assertEquals(54f, parsed[0].pageMarginH ?: 0f, 1.5f)
        assertEquals(1, parsed[0].headingLevel)
        assertEquals(1, parsed[0].alignment)
        assertEquals("1D4ED8", parsed[0].textColorHex)

        // Check mixed inline runs preserved
        assertTrue(parsed[1].runs.any { it.text == "加粗" && it.isBold })
        assertTrue(parsed[1].runs.any { it.text == "红色高亮" && it.colorHex == "DC2626" })
        assertEquals(22f, parsed[1].firstLineIndentPt, 1.0f)

        // Check image 1 stays at index 2 with exact display dimensions & left alignment
        assertNotNull(parsed[2].imageBytes)
        assertEquals(220f, parsed[2].imageWidthPt ?: 0f, 2f)
        assertEquals(110f, parsed[2].imageHeightPt ?: 0f, 2f)
        assertEquals(0, parsed[2].imageAlignment)

        // Check middle text stays between image 1 and table
        assertTrue(parsed[3].text.contains("中间说明段落"))
        assertEquals(2, parsed[4].tableRows.size)
        assertEquals(3, parsed[4].tableColWidthFractions.size)
        assertEquals(0.55f, parsed[4].tableColWidthFractions[1], 0.03f)

        // Check image 2 stays at index 5 with right alignment & closing text at index 6
        assertNotNull(parsed[5].imageBytes)
        assertEquals(160f, parsed[5].imageWidthPt ?: 0f, 2f)
        assertEquals(2, parsed[5].imageAlignment)
        assertTrue(parsed[6].text.contains("尾段必须位于图二之后"))
    }

    @Test
    fun `HTML rich parser and disguised HTML DOC preserve headings, inline styles, alignment, tables and images`() = runBlocking {
        val docConverter = DocumentConverter(object : ContextWrapper(null) {})
        val office = OfficeDocumentEngine(docConverter)

        val pngB64 = java.util.Base64.getEncoder().encodeToString(minimalValidPng(120, 60))
        val htmlDoc = File(tmp.root, "wps_export.doc").apply {
            writeText(
                """
                <!DOCTYPE html>
                <html><body>
                  <h1 style="text-align:center;">合同摘要</h1>
                  <p>请注意<strong>甲方责任</strong>与<span style="color:#E11D48;">违约条款</span>。</p>
                  <img src="data:image/png;base64,$pngB64" width="180" height="90"/>
                  <table><tr><th>项目</th><th>金额</th></tr><tr><td>研发费</td><td>50000</td></tr></table>
                </body></html>
                """.trimIndent(),
                Charsets.UTF_8
            )
        }

        val blocks = LegacyDocParser.extractBlocks(htmlDoc, docConverter, office::parseDocxBlocks)
        assertTrue("Expected heading block", blocks.any { it.headingLevel == 1 && it.alignment == 1 && it.text == "合同摘要" })
        val styledPara = blocks.firstOrNull { it.text.contains("甲方责任") }
        assertNotNull(styledPara)
        assertTrue(styledPara!!.runs.any { it.text.contains("甲方责任") && it.isBold })
        assertTrue(styledPara.runs.any { it.text.contains("违约条款") && it.colorHex == "E11D48" })
        val imgBlock = blocks.firstOrNull { it.imageBytes != null }
        assertNotNull("Expected embedded image preserved in HTML-disguised .doc", imgBlock)
        assertEquals(135f, imgBlock!!.imageWidthPt ?: 0f, 2f) // 180px * 0.75 = 135pt
        assertTrue("Expected table preserved", blocks.any { it.tableRows.size == 2 })

        // Verify HTML rendering preserves inline runs and alignment
        val renderedHtml = docConverter.renderRichBlocksToHtml(blocks, "合同摘要")
        assertTrue(renderedHtml.contains("text-align:center"))
        assertTrue(renderedHtml.contains("<strong>甲方责任</strong>"))
        assertTrue(renderedHtml.contains("#E11D48"))
    }

    @Test
    fun `Binary OLE2 DOC extracts embedded PNG image from Data stream alongside text`() {
        val docConverter = DocumentConverter(object : ContextWrapper(null) {})
        val office = OfficeDocumentEngine(docConverter)

        val png = minimalValidPng(64, 64)
        // Minimal Word 6.0/95 WordDocument stream (text at fcMin..fcMac) + Data stream containing PNG
        val wordStream = ByteArray(0x200).apply {
            val buf = ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN)
            buf.putShort(0x02, 0x0065) // nFib < 0x00C1 -> fcMin..fcMac path
            buf.putInt(0x18, 0x180)
            val txt = "Hello Legacy Doc\rSecond Paragraph\r".toByteArray(Charsets.US_ASCII)
            txt.copyInto(this, 0x180)
            buf.putInt(0x1C, 0x180 + txt.size)
        }
        val dataStream = ByteArray(16 + png.size + 16).apply {
            png.copyInto(this, 16)
        }
        val oleBytes = buildOle2WithTwoStreams("WordDocument", wordStream, "Data", dataStream)
        val docFile = File(tmp.root, "legacy_with_img.doc").apply { writeBytes(oleBytes) }

        val blocks = LegacyDocParser.extractBlocks(docFile, docConverter, office::parseDocxBlocks)
        assertTrue("Expected extracted DOC text", blocks.any { it.text.contains("Hello Legacy Doc") })
        assertTrue("Expected embedded PNG extracted from Data stream", blocks.any { it.imageBytes != null && it.imageMime == "image/png" })
    }

    @Test
    fun `PdfLayoutExtractor normalizes Kangxi CJK radicals while preserving fullwidth punctuation`() {
        val raw = "⼀、右对⻬图⽂（测试），　正⽂。"
        val normalized = com.omniformat.app.data.engine.PdfLayoutExtractor.normalizePdfCjkRadicals(raw)
        assertEquals("一、右对齐图文（测试），　正文。", normalized)
    }

    private fun minimalValidPng(width: Int, height: Int): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
        fun writeChunk(type: String, data: ByteArray) {
            out.write(ByteBuffer.allocate(4).putInt(data.size).array())
            out.write(type.toByteArray(Charsets.US_ASCII))
            out.write(data)
            out.write(ByteArray(4)) // dummy CRC (sufficient for header & IEND boundary detection)
        }
        val ihdr = ByteBuffer.allocate(13)
            .putInt(width).putInt(height).put(8).put(2).put(0).put(0).put(0).array()
        writeChunk("IHDR", ihdr)
        writeChunk("IDAT", ByteArray(48) { it.toByte() })
        writeChunk("IEND", ByteArray(0))
        return out.toByteArray()
    }

    private fun buildOle2WithTwoStreams(name1: String, data1: ByteArray, name2: String, data2: ByteArray): ByteArray {
        // Use 512-byte sectors with miniStreamCutoff = 0 so both streams live in normal FAT sectors
        val s1Sectors = (data1.size + 511) / 512
        val s2Sectors = (data2.size + 511) / 512
        val totalSectors = 2 + s1Sectors + s2Sectors // 0=FAT, 1=DIR, 2..=s1, ...=s2
        val bytes = ByteArray(512 * (1 + totalSectors))
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)

        byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte(), 0xA1.toByte(), 0xB1.toByte(), 0x1A, 0xE1.toByte())
            .copyInto(bytes, 0)
        buf.putShort(0x1E, 9) // 512B
        buf.putShort(0x20, 6)
        buf.putInt(0x30, 1) // firstDirSector
        buf.putInt(0x38, 0) // miniStreamCutoff = 0
        buf.putInt(0x3C, -2)
        buf.putInt(0x44, -2)
        buf.putInt(0x48, 0)
        for (i in 0 until 109) buf.putInt(0x4C + i * 4, -1)
        buf.putInt(0x4C, 0)

        // Sector 0: FAT
        val fatOff = 512
        for (i in 0 until 128) buf.putInt(fatOff + i * 4, -1)
        buf.putInt(fatOff + 0 * 4, -3)
        buf.putInt(fatOff + 1 * 4, -2)
        val s1Start = 2
        for (k in 0 until s1Sectors) {
            buf.putInt(fatOff + (s1Start + k) * 4, if (k + 1 < s1Sectors) s1Start + k + 1 else -2)
        }
        val s2Start = s1Start + s1Sectors
        for (k in 0 until s2Sectors) {
            buf.putInt(fatOff + (s2Start + k) * 4, if (k + 1 < s2Sectors) s2Start + k + 1 else -2)
        }

        // Sector 1: Directory
        fun writeDir(slot: Int, name: String, type: Int, startSect: Int, len: Int) {
            val off = 1024 + slot * 128
            val utf16 = (name + "\u0000").toByteArray(Charsets.UTF_16LE)
            utf16.copyInto(bytes, off, 0, minOf(utf16.size, 64))
            buf.putShort(off + 64, minOf(utf16.size, 64).toShort())
            bytes[off + 66] = type.toByte()
            buf.putInt(off + 116, startSect)
            buf.putInt(off + 120, len)
        }
        writeDir(0, "Root Entry", 5, -2, 0)
        writeDir(1, name1, 2, s1Start, data1.size)
        writeDir(2, name2, 2, s2Start, data2.size)

        data1.copyInto(bytes, (s1Start + 1) * 512)
        data2.copyInto(bytes, (s2Start + 1) * 512)
        return bytes
    }

    @Test
    fun `DOCX tab stops, keepNext, and Chinese fullwidth numbered list parsing round-trip cleanly`() {
        val docConverter = DocumentConverter(object : ContextWrapper(null) {})
        val office = OfficeDocumentEngine(docConverter)

        // 1. Chinese & English numbered list prefixes vs decimals
        assertEquals("1. " to "1.", com.omniformat.app.data.engine.PdfLayoutExtractor.parseListPrefix("1. 熟悉时序控制"))
        assertEquals("2．" to "2．", com.omniformat.app.data.engine.PdfLayoutExtractor.parseListPrefix("2．进一步掌握功能表图"))
        assertEquals("2．" to "2．", com.omniformat.app.data.engine.PdfLayoutExtractor.parseListPrefix("2．8 盏信号灯显示控制"))
        assertEquals("3." to "3.", com.omniformat.app.data.engine.PdfLayoutExtractor.parseListPrefix("3.可编程序控制器教学实验设备"))
        assertEquals(null, com.omniformat.app.data.engine.PdfLayoutExtractor.parseListPrefix("3.14159 是圆周率"))

        // 2. Tab stops & keepNext survive DOCX write -> parse round-trip
        val blocks = listOf(
            OfficeDocumentEngine.DocxBlock(
                text = "二，实验装置",
                fontSizePt = 12f,
                fontFamily = "serif",
                keepNext = true
            ),
            OfficeDocumentEngine.DocxBlock(
                text = "FX5U-64MT 型 PLC\t1 台",
                isBullet = true,
                listMarker = "1.",
                firstLineIndentPt = 24f,
                tabStopsPt = listOf(314f),
                fontSizePt = 12f,
                fontFamily = "serif"
            ),
            OfficeDocumentEngine.DocxBlock(
                text = "进一步掌握功能表图",
                isBullet = true,
                listMarker = "2．",
                firstLineIndentPt = 24f,
                fontSizePt = 12f,
                fontFamily = "serif"
            )
        )
        val outDocx = File(tmp.root, "tabs_and_lists.docx")
        office.writeDocxBlocks(blocks, outDocx)

        ZipFile(outDocx).use { zf ->
            val xml = zf.getInputStream(zf.getEntry("word/document.xml")).bufferedReader().readText()
            assertTrue("Expected <w:tabs> in document.xml", xml.contains("<w:tabs><w:tab w:val=\"left\" w:pos=\"6280\"/></w:tabs>"))
            assertTrue("Expected <w:tab/> in document.xml", xml.contains("<w:tab/>"))
            assertTrue("Expected <w:keepNext/> on section label", xml.contains("<w:keepNext/>"))
            assertTrue("Fullwidth 2． must not inject extra ASCII space", xml.contains(">2．进一步掌握功能表图<"))
        }

        val parsed = office.parseDocxBlocks(outDocx)
        assertEquals(3, parsed.size)
        assertTrue(parsed[0].keepNext)
        assertEquals(listOf(314f), parsed[1].tabStopsPt)
        assertTrue(parsed[1].text.contains("\t1 台"))
        assertEquals(24f, parsed[1].firstLineIndentPt, 0.5f)
    }
}
