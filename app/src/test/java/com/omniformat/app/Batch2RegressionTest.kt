package com.omniformat.app

import android.content.ContextWrapper
import com.omniformat.app.data.engine.ArchiveConverter
import com.omniformat.app.data.engine.DataCodecSupport
import com.omniformat.app.data.engine.DataConverter
import com.omniformat.app.data.engine.DocumentConverter
import com.omniformat.app.data.engine.LegacyDocParser
import com.omniformat.app.data.engine.LegacyPptParser
import com.omniformat.app.data.engine.LegacyXlsParser
import com.omniformat.app.data.engine.OfficeDocumentEngine
import com.omniformat.app.data.engine.SpecializedDocumentEngine
import com.omniformat.app.data.engine.SubtitleConverter
import com.omniformat.app.data.io.FormatSniffer
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.ImportedFileItem
import com.omniformat.app.domain.model.QualityPreset
import com.omniformat.app.domain.model.ToolWorkspaceId
import com.omniformat.app.domain.model.spec
import com.omniformat.app.domain.routing.RoutePlanner
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.Charset
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class Batch2RegressionTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `C-09 rich document to EPUB routes via HTML hub instead of Markdown`() {
        assertEquals(
            listOf(FileFormat.PDF, FileFormat.HTML, FileFormat.EPUB),
            RoutePlanner.findRoute(FileFormat.PDF, FileFormat.EPUB)
        )
        assertEquals(
            listOf(FileFormat.ODT, FileFormat.HTML, FileFormat.EPUB),
            RoutePlanner.findRoute(FileFormat.ODT, FileFormat.EPUB)
        )
        assertEquals(
            listOf(FileFormat.PPTX, FileFormat.HTML, FileFormat.EPUB),
            RoutePlanner.findRoute(FileFormat.PPTX, FileFormat.EPUB)
        )
    }

    @Test
    fun `C-10 OFD case-insensitive entry lookup and CJK spacing without extra spaces`() = runBlocking {
        val docConverter = DocumentConverter(object : ContextWrapper(null) {})
        val office = OfficeDocumentEngine(docConverter)
        val specialized = SpecializedDocumentEngine(docConverter, office)

        val ofdFile = File(tmp.root, "invoice.ofd")
        ZipOutputStream(ofdFile.outputStream()).use { zos ->
            // Lowercase ofd.xml + mixed case Doc_0/Document.xml
            zos.putNextEntry(ZipEntry("ofd.xml"))
            zos.write(
                """<?xml version="1.0" encoding="UTF-8"?>
                <ofd:OFD xmlns:ofd="http://www.ofdspec.org/2016">
                  <ofd:DocBody><ofd:DocRoot>Doc_0/document.xml</ofd:DocRoot></ofd:DocBody>
                </ofd:OFD>""".toByteArray(Charsets.UTF_8)
            )
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("Doc_0/Document.xml"))
            zos.write(
                """<?xml version="1.0" encoding="UTF-8"?>
                <ofd:Document xmlns:ofd="http://www.ofdspec.org/2016">
                  <ofd:CommonData><ofd:PageArea><ofd:PhysicalBox>0 0 210 297</ofd:PhysicalBox></ofd:PageArea></ofd:CommonData>
                  <ofd:Pages><ofd:Page ID="1" BaseLoc="Pages/Page_0/content.xml"/></ofd:Pages>
                </ofd:Document>""".toByteArray(Charsets.UTF_8)
            )
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("Doc_0/Pages/Page_0/Content.xml"))
            zos.write(
                """<?xml version="1.0" encoding="UTF-8"?>
                <ofd:Page xmlns:ofd="http://www.ofdspec.org/2016">
                  <ofd:Content><ofd:Layer ID="1">
                    <ofd:TextObject ID="2" Boundary="10 10 80 10" Size="4">
                      <ofd:TextCode X="0" Y="4" DeltaX="4 4 4">发票代码</ofd:TextCode>
                    </ofd:TextObject>
                  </ofd:Layer></ofd:Content>
                </ofd:Page>""".toByteArray(Charsets.UTF_8)
            )
            zos.closeEntry()
        }

        assertEquals(FileFormat.OFD, FormatSniffer.detect(ofdFile, "invoice.ofd", null))
        val outTxt = File(tmp.root, "invoice.txt")
        specialized.convert(ofdFile, FileFormat.OFD, FileFormat.TXT, QualityPreset.RECOMMENDED, outTxt, "invoice") {}
        val text = outTxt.readText(Charsets.UTF_8)
        assertTrue("Expected joined CJK '发票代码' without extra spaces, got: $text", text.contains("发票代码"))
        assertFalse("Should not split CJK into '发 票 代 码'", text.contains("发 票"))
    }

    @Test
    fun `C-11 URL-encoded EPUB paths and GBK declared XML FB2 TTML parse cleanly`() = runBlocking {
        val docConverter = DocumentConverter(object : ContextWrapper(null) {})
        val office = OfficeDocumentEngine(docConverter)
        val specialized = SpecializedDocumentEngine(docConverter, office)

        // 1. EPUB with %20 URL-encoded chapter href
        val epubFile = File(tmp.root, "book.epub")
        ZipOutputStream(epubFile.outputStream()).use { zos ->
            zos.putNextEntry(ZipEntry("mimetype"))
            zos.write("application/epub+zip".toByteArray(Charsets.US_ASCII))
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("META-INF/container.xml"))
            zos.write(
                """<?xml version="1.0"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
                <rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles>
                </container>""".toByteArray(Charsets.UTF_8)
            )
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("OEBPS/content.opf"))
            zos.write(
                """<?xml version="1.0"?><package xmlns="http://www.idpf.org/2007/opf" version="2.0">
                <manifest><item id="c1" href="Text/chapter%201.xhtml" media-type="application/xhtml+xml"/></manifest>
                <spine><itemref idref="c1"/></spine>
                </package>""".toByteArray(Charsets.UTF_8)
            )
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("OEBPS/Text/chapter 1.xhtml"))
            zos.write("<html><body><h1>Chapter One</h1><p>Decoded URL path works.</p></body></html>".toByteArray(Charsets.UTF_8))
            zos.closeEntry()
        }
        val epubTxt = File(tmp.root, "book.txt")
        specialized.convert(epubFile, FileFormat.EPUB, FileFormat.TXT, QualityPreset.RECOMMENDED, epubTxt, "book") {}
        assertTrue(epubTxt.readText().contains("Decoded URL path works."))

        // 2. GBK-declared FB2 with DOCTYPE
        val gbk = Charset.forName("GBK")
        val fb2File = File(tmp.root, "novel.fb2").apply {
            writeBytes(
                """<?xml version="1.0" encoding="GBK"?>
                <!DOCTYPE FictionBook>
                <FictionBook xmlns="http://www.gribuser.ru/xml/fictionbook/2.0">
                  <body><section><title><p>第一章</p></title><p>中文小说正文测试</p></section></body>
                </FictionBook>""".trimIndent().toByteArray(gbk)
            )
        }
        val fb2Txt = File(tmp.root, "novel.txt")
        specialized.convert(fb2File, FileFormat.FB2, FileFormat.TXT, QualityPreset.RECOMMENDED, fb2Txt, "novel") {}
        assertTrue(fb2Txt.readText().contains("中文小说正文测试"))

        // 3. GBK-declared XML via DataConverter
        val xmlFile = File(tmp.root, "cfg.xml").apply {
            writeBytes(
                """<?xml version="1.0" encoding="GBK"?><config><city>北京</city></config>""".toByteArray(gbk)
            )
        }
        val jsonOut = File(tmp.root, "cfg.json")
        DataConverter(docConverter).convert(xmlFile, FileFormat.XML, FileFormat.JSON, QualityPreset.RECOMMENDED, jsonOut, "cfg") {}
        assertTrue(jsonOut.readText().contains("北京"))

        // 4. GBK-declared TTML with h/m/s/f/t time units
        val ttmlFile = File(tmp.root, "sub.ttml").apply {
            writeBytes(
                """<?xml version="1.0" encoding="GBK"?>
                <tt xmlns="http://www.w3.org/ns/ttml" xmlns:ttp="http://www.w3.org/ns/ttml#parameter" ttp:frameRate="25" ttp:tickRate="1000">
                  <body><div>
                    <p begin="1.5m" end="95s">分钟与秒测试</p>
                    <p begin="50f" end="2500t">帧与滴答测试</p>
                  </div></body>
                </tt>""".trimIndent().toByteArray(gbk)
            )
        }
        val cues = SubtitleConverter().parse(DocumentConverter.decodeBytesWithCharsetFallback(ttmlFile.readBytes()), FileFormat.TTML)
        assertEquals(2, cues.size)
        assertEquals(90_000L, cues[0].startMs)
        assertEquals(95_000L, cues[0].endMs)
        assertEquals(2_000L, cues[1].startMs)
        assertEquals(2_500L, cues[1].endMs)
    }

    @Test
    fun `C-12 DOCX styles fallback bold ratio, XLSX rels rPh dates, PPTX sldIdLst tables, ODF covered cells`() = runBlocking {
        val docConverter = DocumentConverter(object : ContextWrapper(null) {})
        val office = OfficeDocumentEngine(docConverter)
        val specialized = SpecializedDocumentEngine(docConverter, office)

        // 1. DOCX
        val docxFile = File(tmp.root, "styled.docx")
        ZipOutputStream(docxFile.outputStream()).use { zos ->
            zos.putNextEntry(ZipEntry("word/styles.xml"))
            zos.write(
                """<?xml version="1.0" encoding="UTF-8"?>
                <w:styles xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
                  <w:style w:type="paragraph" w:styleId="CustomTitle">
                    <w:name w:val="CustomTitle"/>
                    <w:pPr><w:outlineLvl w:val="0"/></w:pPr>
                  </w:style>
                </w:styles>""".toByteArray(Charsets.UTF_8)
            )
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("word/document.xml"))
            zos.write(
                """<?xml version="1.0" encoding="UTF-8"?>
                <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"
                            xmlns:mc="http://schemas.openxmlformats.org/markup-compatibility/2006">
                  <w:body>
                    <w:p><w:pPr><w:pStyle w:val="CustomTitle"/></w:pPr><w:r><w:t>Outline Heading</w:t></w:r></w:p>
                    <w:p>
                      <w:r><w:rPr><w:b/></w:rPr><w:t>Note:</w:t></w:r>
                      <w:r><w:t> this regular paragraph should not become fully bold.</w:t></w:r>
                    </w:p>
                    <w:p>
                      <mc:AlternateContent>
                        <mc:Choice><w:r><w:t>PrimaryChoice</w:t></w:r></mc:Choice>
                        <mc:Fallback><w:r><w:t>DuplicateFallback</w:t></w:r></mc:Fallback>
                      </mc:AlternateContent>
                    </w:p>
                  </w:body>
                </w:document>""".toByteArray(Charsets.UTF_8)
            )
            zos.closeEntry()
        }
        val docxBlocks = office.parseDocxBlocks(docxFile)
        assertEquals(1, docxBlocks[0].headingLevel)
        assertEquals("Outline Heading", docxBlocks[0].text)
        assertFalse("Single bold prefix word must not bold whole paragraph", docxBlocks[1].isBold)
        assertTrue(docxBlocks[2].text.contains("PrimaryChoice"))
        assertFalse("mc:Fallback must be skipped", docxBlocks[2].text.contains("DuplicateFallback"))

        // 2. XLSX (workbook rels order + rPh skip + date format)
        val xlsxFile = File(tmp.root, "ordered.xlsx")
        ZipOutputStream(xlsxFile.outputStream()).use { zos ->
            zos.putNextEntry(ZipEntry("xl/workbook.xml"))
            zos.write(
                """<?xml version="1.0" encoding="UTF-8"?>
                <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
                          xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
                  <sheets>
                    <sheet name="FirstTab" sheetId="1" r:id="rId2"/>
                    <sheet name="SecondTab" sheetId="2" r:id="rId1"/>
                  </sheets>
                </workbook>""".toByteArray(Charsets.UTF_8)
            )
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("xl/_rels/workbook.xml.rels"))
            zos.write(
                """<?xml version="1.0" encoding="UTF-8"?>
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                  <Relationship Id="rId1" Target="worksheets/sheet1.xml"/>
                  <Relationship Id="rId2" Target="worksheets/sheet2.xml"/>
                </Relationships>""".toByteArray(Charsets.UTF_8)
            )
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("xl/sharedStrings.xml"))
            zos.write(
                """<?xml version="1.0" encoding="UTF-8"?>
                <sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                  <si><t>東京</t><rPh sb="0" eb="2"><t>トウキョウ</t></rPh></si>
                </sst>""".toByteArray(Charsets.UTF_8)
            )
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("xl/styles.xml"))
            zos.write(
                """<?xml version="1.0" encoding="UTF-8"?>
                <styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                  <cellXfs count="2">
                    <xf numFmtId="0"/>
                    <xf numFmtId="14"/>
                  </cellXfs>
                </styleSheet>""".toByteArray(Charsets.UTF_8)
            )
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("xl/worksheets/sheet2.xml"))
            zos.write(
                """<?xml version="1.0" encoding="UTF-8"?>
                <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                  <sheetData><row r="1">
                    <c r="A1" t="s"><v>0</v></c>
                    <c r="B1" s="1"><v>45292</v></c>
                  </row></sheetData>
                </worksheet>""".toByteArray(Charsets.UTF_8)
            )
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("xl/worksheets/sheet1.xml"))
            zos.write(
                """<?xml version="1.0" encoding="UTF-8"?>
                <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                  <sheetData><row r="1"><c r="A1" t="inlineStr"><is><t>SecondSheetCell</t></is></c></row></sheetData>
                </worksheet>""".toByteArray(Charsets.UTF_8)
            )
            zos.closeEntry()
        }
        val sheets = office.parseXlsxSheets(xlsxFile)
        assertEquals(listOf("FirstTab", "SecondTab"), sheets.map { it.name })
        assertEquals("東京", sheets[0].rows[0][0])
        assertEquals("2024-01-01", sheets[0].rows[0][1])
        assertEquals("SecondSheetCell", sheets[1].rows[0][0])

        // 3. PPTX (sldIdLst order + native <a:tbl>)
        val pptxFile = File(tmp.root, "deck.pptx")
        ZipOutputStream(pptxFile.outputStream()).use { zos ->
            zos.putNextEntry(ZipEntry("ppt/presentation.xml"))
            zos.write(
                """<?xml version="1.0" encoding="UTF-8"?>
                <p:presentation xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                                xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
                  <p:sldIdLst>
                    <p:sldId id="256" r:id="rId2"/>
                    <p:sldId id="257" r:id="rId1"/>
                  </p:sldIdLst>
                </p:presentation>""".toByteArray(Charsets.UTF_8)
            )
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("ppt/_rels/presentation.xml.rels"))
            zos.write(
                """<?xml version="1.0" encoding="UTF-8"?>
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                  <Relationship Id="rId1" Target="slides/slide1.xml"/>
                  <Relationship Id="rId2" Target="slides/slide2.xml"/>
                </Relationships>""".toByteArray(Charsets.UTF_8)
            )
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("ppt/slides/slide2.xml"))
            zos.write(
                """<?xml version="1.0" encoding="UTF-8"?>
                <p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                       xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
                  <p:cSld><p:spTree>
                    <p:sp><p:txBody><a:p><a:r><a:t>Intro Slide First</a:t></a:r></a:p></p:txBody></p:sp>
                    <p:graphicFrame><a:graphic><a:graphicData><a:tbl>
                      <a:tr><a:tc><a:txBody><a:p><a:r><a:t>ColA</a:t></a:r></a:p></a:txBody></a:tc>
                            <a:tc><a:txBody><a:p><a:r><a:t>ColB</a:t></a:r></a:p></a:txBody></a:tc></a:tr>
                      <a:tr><a:tc><a:txBody><a:p><a:r><a:t>Val1</a:t></a:r></a:p></a:txBody></a:tc>
                            <a:tc><a:txBody><a:p><a:r><a:t>Val2</a:t></a:r></a:p></a:txBody></a:tc></a:tr>
                    </a:tbl></a:graphicData></a:graphic></p:graphicFrame>
                  </p:spTree></p:cSld>
                </p:sld>""".toByteArray(Charsets.UTF_8)
            )
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("ppt/slides/slide1.xml"))
            zos.write(
                """<?xml version="1.0" encoding="UTF-8"?>
                <p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                       xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
                  <p:cSld><p:spTree>
                    <p:sp><p:txBody><a:p><a:r><a:t>Closing Slide Second</a:t></a:r></a:p></p:txBody></p:sp>
                  </p:spTree></p:cSld>
                </p:sld>""".toByteArray(Charsets.UTF_8)
            )
            zos.closeEntry()
        }
        val slides = office.parsePptxSlides(pptxFile)
        assertEquals(2, slides.size)
        assertEquals(listOf("Intro Slide First"), slides[0].lines)
        assertEquals(1, slides[0].tables.size)
        assertEquals(listOf(listOf("ColA", "ColB"), listOf("Val1", "Val2")), slides[0].tables[0])
        assertEquals(listOf("Closing Slide Second"), slides[1].lines)

        // 4. ODS leading empty cell & covered-table-cell preservation
        val odsFile = File(tmp.root, "grid.ods")
        ZipOutputStream(odsFile.outputStream()).use { zos ->
            zos.putNextEntry(ZipEntry("mimetype"))
            zos.write("application/vnd.oasis.opendocument.spreadsheet".toByteArray(Charsets.US_ASCII))
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("content.xml"))
            zos.write(
                """<?xml version="1.0" encoding="UTF-8"?>
                <office:document-content xmlns:office="urn:oasis:names:tc:opendocument:xmlns:office:1.0"
                                         xmlns:table="urn:oasis:names:tc:opendocument:xmlns:table:1.0"
                                         xmlns:text="urn:oasis:names:tc:opendocument:xmlns:text:1.0">
                  <office:body><office:spreadsheet>
                    <table:table table:name="Data">
                      <table:table-row>
                        <table:table-cell table:number-columns-repeated="2"/>
                        <table:table-cell><text:p>ColC</text:p></table:table-cell>
                      </table:table-row>
                      <table:table-row>
                        <table:table-cell><text:p>Merged</text:p></table:table-cell>
                        <table:covered-table-cell/>
                        <table:table-cell><text:p>Right</text:p></table:table-cell>
                      </table:table-row>
                    </table:table>
                  </office:spreadsheet></office:body>
                </office:document-content>""".toByteArray(Charsets.UTF_8)
            )
            zos.closeEntry()
        }
        val odsCsv = File(tmp.root, "grid.csv")
        specialized.convert(odsFile, FileFormat.ODS, FileFormat.CSV, QualityPreset.RECOMMENDED, odsCsv, "grid") {}
        val csvLines = odsCsv.readLines(Charsets.UTF_8)
        assertEquals(",,ColC", csvLines[0])
        assertEquals("Merged,,Right", csvLines[1])
    }

    @Test
    fun `C-13 legacy XLS SST+CONTINUE+CODEPAGE+FORMULA, PPT SlidePersistAtom split, DOC nested fields`() {
        // 1. BIFF8 XLS with CODEPAGE 936 + SST + CONTINUE + BOUNDSHEET + FORMULA bool
        val biff = ByteArrayOutputStream()
        fun writeRec(id: Int, payload: ByteArray) {
            val h = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)
            h.putShort(id.toShort())
            h.putShort(payload.size.toShort())
            biff.write(h.array())
            biff.write(payload)
        }
        val gbk = Charset.forName("GB18030")
        val s1Bytes = "中文".toByteArray(gbk)
        val s2Bytes = "表格".toByteArray(gbk)

        // BOF workbook
        writeRec(0x0809, ByteArray(16))
        // CODEPAGE = 936
        writeRec(0x0042, ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort(936).array())

        // Compute sheet BOF offset after BOUNDSHEET + SST + CONTINUE + EOF
        val sheetNamePayload = ByteArrayOutputStream().apply {
            write(ByteArray(4)) // placeholder offset
            write(0); write(0) // flags
            write(2) // len=2
            write(0) // 8-bit
            write("S1".toByteArray(Charsets.US_ASCII))
        }.toByteArray()
        val sstPayload = ByteArrayOutputStream().apply {
            val hdr = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putInt(2).putInt(2).array()
            write(hdr)
            // String 0: "中文" (4 GBK bytes => 4 chars? Wait: BIFF8 cch is byte count for 8-bit strings)
            val s1Hdr = ByteBuffer.allocate(3).order(ByteOrder.LITTLE_ENDIAN)
                .putShort(s1Bytes.size.toShort()).put(0).array()
            write(s1Hdr)
            write(s1Bytes)
        }.toByteArray()
        val contPayload = ByteArrayOutputStream().apply {
            val s2Hdr = ByteBuffer.allocate(3).order(ByteOrder.LITTLE_ENDIAN)
                .putShort(s2Bytes.size.toShort()).put(0).array()
            write(s2Hdr)
            write(s2Bytes)
        }.toByteArray()

        val headerPrefixSize = biff.size()
        val sheetOffset = headerPrefixSize + (4 + sheetNamePayload.size) + (4 + sstPayload.size) + (4 + contPayload.size) + 4
        ByteBuffer.wrap(sheetNamePayload).order(ByteOrder.LITTLE_ENDIAN).putInt(0, sheetOffset)
        writeRec(0x0085, sheetNamePayload)
        writeRec(0x00FC, sstPayload)
        writeRec(0x003C, contPayload)
        writeRec(0x000A, ByteArray(0)) // EOF globals

        // Sheet 1 substream
        writeRec(0x0809, ByteArray(16))
        // LABELSST (0,0) -> sst[0]
        writeRec(0x00FD, ByteBuffer.allocate(10).order(ByteOrder.LITTLE_ENDIAN).putShort(0).putShort(0).putShort(0).putInt(0).array())
        // LABELSST (0,1) -> sst[1]
        writeRec(0x00FD, ByteBuffer.allocate(10).order(ByteOrder.LITTLE_ENDIAN).putShort(0).putShort(1).putShort(0).putInt(1).array())
        // FORMULA (1,0) -> boolean TRUE (bytes 6..13: type=1, 0, val=1, 0, 0, 0, 0xFF, 0xFF)
        val formulaPayload = ByteArray(20).apply {
            val fb = ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN)
            fb.putShort(0, 1) // row 1
            fb.putShort(2, 0) // col 0
            this[6] = 0x01 // boolean result
            this[8] = 0x01 // TRUE
            this[12] = 0xFF.toByte()
            this[13] = 0xFF.toByte()
        }
        writeRec(0x0006, formulaPayload)
        writeRec(0x000A, ByteArray(0))

        val xlsSheets = LegacyXlsParser.parseBiff8Workbook(biff.toByteArray())
        assertEquals(1, xlsSheets.size)
        assertEquals("中文", xlsSheets[0].rows[0][0])
        assertEquals("表格", xlsSheets[0].rows[0][1])
        assertEquals("true", xlsSheets[0].rows[1][0])

        // 2. Legacy PPT SlideListWithText split per SlidePersistAtom (0x03F3)
        fun pptRec(verInst: Int, type: Int, payload: ByteArray): ByteArray {
            val out = ByteArray(8 + payload.size)
            val bb = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
            bb.putShort(0, verInst.toShort())
            bb.putShort(2, type.toShort())
            bb.putInt(4, payload.size)
            payload.copyInto(out, 8)
            return out
        }
        val slwtPayload = pptRec(0, 0x03F3, ByteArray(4)) +
            pptRec(0, 0x0FA0, "Slide One".toByteArray(Charsets.UTF_16LE)) +
            pptRec(0, 0x03F3, ByteArray(4)) +
            pptRec(0, 0x0FA0, "Slide Two".toByteArray(Charsets.UTF_16LE))
        val docContainer = pptRec(0x0F, 0x03E8, pptRec(0x0F, 0x0FF0, slwtPayload))
        val pptSlides = LegacyPptParser.parsePowerPointDocumentStream(docContainer)
        assertEquals(2, pptSlides.size)
        assertEquals(listOf("Slide One"), pptSlides[0].lines)
        assertEquals(listOf("Slide Two"), pptSlides[1].lines)

        // 3. Legacy DOC nested field stack
        val nestedWordText = "Before \u0013HYPERLINK \u0013REF target\u0014inner\u0015 \"url\"\u0014ClickHere\u0015 After"
        val cleanedDoc = LegacyDocParser.cleanWordControlCharacters(nestedWordText)
        assertEquals("Before ClickHere After", cleanedDoc)
    }

    @Test
    fun `C-14 GFM tables with alignment and escaped pipes, nested HTML tables, and Shift_JIS plus EUC-KR decoding`() = runBlocking {
        val docConverter = DocumentConverter(object : ContextWrapper(null) {})

        // 1. GFM table + inline MD stripping
        val md = """
            | Name | Expression |
            |:---|---:|
            | **Alpha** | `a \| b` |
        """.trimIndent()
        val blocks = docConverter.markdownToRichBlocks(md)
        val tableBlock = blocks.firstOrNull { it.tableRows.isNotEmpty() }
        assertNotNull("Expected parsed GFM table block", tableBlock)
        assertEquals("Alpha", tableBlock!!.tableRows[1][0])
        assertEquals("a | b", tableBlock.tableRows[1][1])

        // 2. Nested HTML table (layout wrapper around data table)
        val nestedHtml = File(tmp.root, "nested.html").apply {
            writeText(
                """<html><body>
                <table><tr><td>
                  <table><tr><th>K</th><th>V</th></tr><tr><td>X</td><td>1</td></tr></table>
                  <p>AfterInnerTable</p>
                </td></tr></table>
                </body></html>""",
                Charsets.UTF_8
            )
        }
        val outMd = File(tmp.root, "nested.md")
        docConverter.convertDocument(nestedHtml, FileFormat.HTML, FileFormat.MARKDOWN, QualityPreset.RECOMMENDED, outMd, "nested") {}
        val mdText = outMd.readText(Charsets.UTF_8)
        assertTrue("Nested HTML table content must not be truncated: $mdText", mdText.contains("AfterInnerTable"))

        // 3. Shift_JIS & EUC-KR charset fallback
        val jpText = "日本語のテスト文字列です"
        val jpBytes = jpText.toByteArray(Charset.forName("Shift_JIS"))
        assertEquals(jpText, DocumentConverter.decodeBytesWithCharsetFallback(jpBytes))

        val krText = "한국어 인코딩 테스트 문서입니다"
        val krBytes = krText.toByteArray(Charset.forName("EUC-KR"))
        assertEquals(krText, DocumentConverter.decodeBytesWithCharsetFallback(krBytes))
    }

    @Test
    fun `C-17 JSON NaN guard, TOML nested array table, YAML block scalars, single-pass unescape, vCard GBK, Subtitle, Archive 7Z password`() = runBlocking {
        // 1. JSON NaN / Infinity -> null
        val jsonStr = DataCodecSupport.writeJson(mapOf("a" to Double.NaN, "b" to Double.POSITIVE_INFINITY, "c" to 1.5), pretty = false)
        assertEquals("""{"a":null,"b":null,"c":1.5}""", jsonStr)

        // 2. TOML [[items]] with nested sub-table
        val original = mapOf(
            "items" to listOf(
                mapOf("name" to "first", "meta" to mapOf("tag" to "v1")),
                mapOf("name" to "second", "meta" to mapOf("tag" to "v2"))
            )
        )
        val toml = DataCodecSupport.writeToml(original)
        assertTrue("Expected nested [[items]] sub-table header [items.meta], got:\n$toml", toml.contains("[items.meta]"))
        val reparsed = DataCodecSupport.parseToml(toml)
        val items = reparsed["items"] as List<*>
        assertEquals("v1", ((items[0] as Map<*, *>)["meta"] as Map<*, *>)["tag"])
        assertEquals("v2", ((items[1] as Map<*, *>)["meta"] as Map<*, *>)["tag"])

        // 3. YAML block scalars + # inside URL/quoted hex color/mid-token + single-pass \\n
        val yamlInput = """
            color: "#FF00AA" # real comment
            tag: foo#bar # trailing comment
            url: https://example.com#section
            escaped: "line1\\nliteral"
            notes: |
              First line
              Second line
            stripped: |-
              No trailing newline
            summary: >-
              Folded
              sentence
        """.trimIndent()
        val parsedYaml = DataCodecSupport.parseYaml(yamlInput) as Map<*, *>
        assertEquals("#FF00AA", parsedYaml["color"])
        assertEquals("foo#bar", parsedYaml["tag"])
        assertEquals("https://example.com#section", parsedYaml["url"])
        assertEquals("line1\\nliteral", parsedYaml["escaped"])
        assertEquals("First line\nSecond line\n", parsedYaml["notes"])
        assertEquals("No trailing newline", parsedYaml["stripped"])
        assertEquals("Folded sentence", parsedYaml["summary"])

        // 4. vCard GBK QUOTED-PRINTABLE
        val gbkHex = "张三".toByteArray(Charset.forName("GBK")).joinToString("") { "=%02X".format(it) }
        val vcf = "BEGIN:VCARD\nVERSION:2.1\nFN;CHARSET=GBK;ENCODING=QUOTED-PRINTABLE:$gbkHex\nEND:VCARD"
        val contacts = DataCodecSupport.parseVCard(vcf)
        assertEquals("张三", contacts[0]["name"])

        // 5. Subtitle preserves <笑声> and merges identical-timestamp bilingual LRC
        val sub = SubtitleConverter()
        val srtCues = sub.parse("1\n00:00:01,000 --> 00:00:03,000\n<i>Hello</i> <笑声> a < b > c", FileFormat.SRT)
        assertEquals("Hello <笑声> a < b > c", srtCues[0].text)

        val lrcCues = sub.parse("[00:10.00]Hello world\n[00:10.00]你好世界\n[00:15.00]Next line", FileFormat.LRC)
        assertEquals(2, lrcCues.size)
        assertEquals("Hello world\n你好世界", lrcCues[0].text)

        // 6. ArchiveConverter rejects password on 7Z pack
        val sampleFile = File(tmp.root, "secret.txt").apply { writeText("top secret") }
        val out7z = File(tmp.root, "secret.7z")
        var threwFor7zPwd = false
        try {
            ArchiveConverter().packFiles(
                sources = listOf(sampleFile to "secret.txt"),
                targetFormat = FileFormat.SEVEN_Z,
                quality = QualityPreset.RECOMMENDED,
                outputFile = out7z,
                password = "123",
                onProgress = {}
            )
        } catch (e: Exception) {
            threwFor7zPwd = e is IllegalArgumentException || e is UnsupportedOperationException
        }
        assertTrue("7Z pack with password must throw clear rejection error", threwFor7zPwd)
    }

    @Test
    fun `C-18 C-19 C-20 FormatSniffer accuracy, TGZ MIME fix, and ToolWorkspace alignment`() = runBlocking {
        // C-18: ftyp mif1 + compat avif => AVIF; mif1 + heic => HEIC
        val avifMif1 = byteArrayOf(
            0, 0, 0, 28,
            'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(),
            'm'.code.toByte(), 'i'.code.toByte(), 'f'.code.toByte(), '1'.code.toByte(),
            0, 0, 0, 0,
            'm'.code.toByte(), 'i'.code.toByte(), 'a'.code.toByte(), 'f'.code.toByte(),
            'a'.code.toByte(), 'v'.code.toByte(), 'i'.code.toByte(), 'f'.code.toByte(),
            'm'.code.toByte(), 'i'.code.toByte(), 'f'.code.toByte(), '1'.code.toByte()
        )
        assertEquals(FileFormat.AVIF, FormatSniffer.detectFromMagic(avifMif1))

        val heicMif1 = byteArrayOf(
            0, 0, 0, 24,
            'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(),
            'm'.code.toByte(), 'i'.code.toByte(), 'f'.code.toByte(), '1'.code.toByte(),
            0, 0, 0, 0,
            'h'.code.toByte(), 'e'.code.toByte(), 'i'.code.toByte(), 'c'.code.toByte(),
            'm'.code.toByte(), 'i'.code.toByte(), 'f'.code.toByte(), '1'.code.toByte()
        )
        assertEquals(FileFormat.HEIC, FormatSniffer.detectFromMagic(heicMif1))

        // C-18: <tts> XML is XML, not TTML
        assertEquals(
            FileFormat.XML,
            FormatSniffer.detectFromMagic("""<?xml version="1.0"?><tts><voice>a</voice></tts>""".toByteArray())
        )
        assertEquals(
            FileFormat.TTML,
            FormatSniffer.detectFromMagic("""<?xml version="1.0"?><tt xmlns="http://www.w3.org/ns/ttml"></tt>""".toByteArray())
        )

        // C-18: Fake .epub files are NOT blindly trusted
        val fakePlainEpub = File(tmp.root, "fake_plain.epub").apply { writeText("just plain text") }
        assertNull(FormatSniffer.detect(fakePlainEpub, "fake_plain.epub", null))
        val fakeHtmlEpub = File(tmp.root, "fake_html.epub").apply { writeText("<!DOCTYPE html><html><body>404</body></html>") }
        assertEquals(FileFormat.HTML, FormatSniffer.detect(fakeHtmlEpub, "fake_html.epub", null))

        // C-18: Extensionless .tar.bz2 / .tar.xz sniffed via inner ustar
        val txtSrc = File(tmp.root, "hello.txt").apply { writeText("hello tar") }
        val tbz2NoExt = File(tmp.root, "archive_bz2_blob")
        val txzNoExt = File(tmp.root, "archive_xz_blob")
        ArchiveConverter().packFiles(listOf(txtSrc to "hello.txt"), FileFormat.TBZ2, QualityPreset.RECOMMENDED, tbz2NoExt) {}
        ArchiveConverter().packFiles(listOf(txtSrc to "hello.txt"), FileFormat.TXZ, QualityPreset.RECOMMENDED, txzNoExt) {}
        assertEquals(FileFormat.TBZ2, FormatSniffer.detect(tbz2NoExt, "archive_bz2_blob", null))
        assertEquals(FileFormat.TXZ, FormatSniffer.detect(txzNoExt, "archive_xz_blob", null))

        // C-18: APNG with acTL after > 512 bytes of tEXt chunk detected even with .png filename
        val apngFile = File(tmp.root, "animated.png")
        ByteArrayOutputStream().apply {
            write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
            fun writeChunk(type: String, data: ByteArray) {
                write(ByteBuffer.allocate(4).putInt(data.size).array())
                write(type.toByteArray(Charsets.US_ASCII))
                write(data)
                write(ByteArray(4)) // dummy CRC
            }
            writeChunk("IHDR", ByteArray(13))
            writeChunk("tEXt", ByteArray(700) { 'A'.code.toByte() })
            writeChunk("acTL", ByteArray(8))
            writeChunk("IDAT", ByteArray(4))
            writeChunk("IEND", ByteArray(0))
            apngFile.writeBytes(toByteArray())
        }
        assertEquals(FileFormat.APNG, FormatSniffer.detect(apngFile, "animated.png", "image/png"))

        // C-19: TGZ primary MIME is application/gzip without breaking GZ lookup
        assertEquals("application/gzip", FileFormat.TGZ.mimeTypes.first())
        assertEquals(FileFormat.GZ, FileFormat.fromMimeType("application/gzip"))
        assertEquals(FileFormat.TGZ, FileFormat.fromMimeType("application/x-gtar"))

        // C-20: ToolWorkspace alignment
        val gifWs = ToolWorkspaceId.WORKFLOW_VIDEO_GIF.spec()
        assertFalse("WORKFLOW_VIDEO_GIF must not include image/gif in picker MIME", "image/gif" in gifWs.mimeTypes)
        assertEquals(2, ToolWorkspaceId.WORKFLOW_PDF_MERGE.spec().minFileCount)
        val archiveWs = ToolWorkspaceId.CATEGORY_ARCHIVE.spec()
        val sample1 = ImportedFileItem("1", "a.txt", FileFormat.TXT, 10, "10 B")
        val sample2 = ImportedFileItem("2", "b.txt", FileFormat.TXT, 10, "10 B")
        assertTrue(FileFormat.SEVEN_Z in archiveWs.resolveTargets(listOf(sample1)))
        assertTrue(FileFormat.TBZ2 in archiveWs.resolveTargets(listOf(sample1, sample2)))
        assertTrue(FileFormat.TXZ in archiveWs.resolveTargets(listOf(sample1, sample2)))
    }

    @Test
    fun `C-21 EML Content-Location replaces only markup attrs, RFC 2047 joins adjacent words, multipart boundary clean`() = runBlocking {
        val docConverter = DocumentConverter(object : ContextWrapper(null) {})
        val office = OfficeDocumentEngine(docConverter)
        val specialized = SpecializedDocumentEngine(docConverter, office)

        val pngTiny = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII="
        val emlFile = File(tmp.root, "mail.eml").apply {
            writeText(
                buildString {
                    append("From: sender@example.com\r\n")
                    append("Subject: =?UTF-8?B?5L2g5aW9?= =?UTF-8?B?5LiW55WM?=\r\n")
                    append("MIME-Version: 1.0\r\n")
                    append("Content-Type: multipart/related; boundary=\"b123\"\r\n\r\n")
                    append("--b123\r\n")
                    append("Content-Type: text/html; charset=UTF-8\r\n\r\n")
                    append("<html><body><p>See logo.png in prose</p><img src=\"logo.png\"/></body></html>\r\n")
                    append("--b123\r\n")
                    append("Content-Type: image/png\r\n")
                    append("Content-Transfer-Encoding: base64\r\n")
                    append("Content-Location: logo.png\r\n\r\n")
                    append("$pngTiny\r\n")
                    append("--b123--\r\n")
                },
                Charsets.UTF_8
            )
        }
        val outHtml = File(tmp.root, "mail.html")
        specialized.convert(emlFile, FileFormat.EML, FileFormat.HTML, QualityPreset.RECOMMENDED, outHtml, "mail") {}
        val html = outHtml.readText(Charsets.UTF_8)
        assertTrue("Prose mention of logo.png must not be corrupted: $html", html.contains("See logo.png in prose"))
        assertTrue("img src must resolve to data URI: $html", html.contains("src=\"data:image/png;base64,"))

        val outTxt = File(tmp.root, "mail.txt")
        specialized.convert(emlFile, FileFormat.EML, FileFormat.TXT, QualityPreset.RECOMMENDED, outTxt, "mail") {}
        val txt = outTxt.readText(Charsets.UTF_8)
        assertTrue("RFC 2047 adjacent words should join without space: $txt", txt.contains("你好世界"))
        assertFalse("RFC 2047 adjacent words should not leave a space between words: $txt", txt.contains("你好 世界"))
    }
}
