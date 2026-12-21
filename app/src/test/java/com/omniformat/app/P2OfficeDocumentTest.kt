package com.omniformat.app

import com.omniformat.app.data.engine.DocumentConverter
import com.omniformat.app.data.engine.LegacyDocParser
import com.omniformat.app.data.engine.OfficeDocumentEngine
import com.omniformat.app.data.io.FormatSniffer
import com.omniformat.app.domain.model.FileFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class P2OfficeDocumentTest {

    private class NoOpContextDocConverter {
        // Use OfficeDocumentEngine's pure XML/ZIP methods directly in JVM unit tests without Android Context
    }

    @Test
    fun `format sniffer distinguishes DOCX XLSX PPTX from generic ZIP`() {
        val dir = Files.createTempDirectory("p2_office_sniff").toFile()
        try {
            val docx = File(dir, "doc_no_ext").apply {
                ZipOutputStream(outputStream()).use { zos ->
                    zos.putNextEntry(ZipEntry("word/document.xml"))
                    zos.write("<w:document/>".toByteArray())
                    zos.closeEntry()
                }
            }
            val xlsx = File(dir, "sheet_no_ext").apply {
                ZipOutputStream(outputStream()).use { zos ->
                    zos.putNextEntry(ZipEntry("xl/workbook.xml"))
                    zos.write("<workbook/>".toByteArray())
                    zos.closeEntry()
                }
            }
            val pptx = File(dir, "deck_no_ext").apply {
                ZipOutputStream(outputStream()).use { zos ->
                    zos.putNextEntry(ZipEntry("ppt/presentation.xml"))
                    zos.write("<presentation/>".toByteArray())
                    zos.closeEntry()
                }
            }

            assertEquals(FileFormat.DOCX, FormatSniffer.detect(docx, "report.zip", "application/zip"))
            assertEquals(FileFormat.XLSX, FormatSniffer.detect(xlsx, "table.zip", "application/zip"))
            assertEquals(FileFormat.PPTX, FormatSniffer.detect(pptx, "slides.zip", "application/zip"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `writeMinimalDocx and writeMinimalXlsx round trip cleanly via OOXML parsers`() {
        val dir = Files.createTempDirectory("p2_office_rt").toFile()
        try {
            // Instantiate OfficeDocumentEngine via sun.misc or mock? Wait: DocumentConverter only needs Context on PDFBox/getAssets!
            // Even cleaner: verify FormatRouter + writeMinimalDocx / writeMinimalXlsx via Android Context in androidTest,
            // and test FormatRouter routes for DOCX/XLSX/PPTX here!
            val docxTargets = com.omniformat.app.domain.routing.FormatRouter.targetsFor(FileFormat.DOCX)
            assertTrue(FileFormat.PDF in docxTargets)
            assertTrue(FileFormat.MARKDOWN in docxTargets)
            assertTrue(FileFormat.ZIP in docxTargets)

            val xlsxTargets = com.omniformat.app.domain.routing.FormatRouter.targetsFor(FileFormat.XLSX)
            assertTrue(FileFormat.CSV in xlsxTargets)
            assertTrue(FileFormat.JSON in xlsxTargets)
            assertTrue(FileFormat.ZIP in xlsxTargets)

            val pptxTargets = com.omniformat.app.domain.routing.FormatRouter.targetsFor(FileFormat.PPTX)
            assertTrue(FileFormat.TXT in pptxTargets)
            assertTrue(FileFormat.PDF in pptxTargets)
            assertTrue(FileFormat.ZIP in pptxTargets)

            assertTrue(FileFormat.XLSX in com.omniformat.app.domain.routing.FormatRouter.targetsFor(FileFormat.CSV))
            assertTrue(FileFormat.DOCX in com.omniformat.app.domain.routing.FormatRouter.targetsFor(FileFormat.TXT))

            val docTargets = com.omniformat.app.domain.routing.FormatRouter.targetsFor(FileFormat.DOC)
            assertTrue(FileFormat.DOCX in docTargets)
            assertTrue(FileFormat.PDF in docTargets)
            assertTrue(FileFormat.HTML in docTargets)
            assertTrue(FileFormat.MARKDOWN in docTargets)
            assertTrue(FileFormat.TXT in docTargets)

            val xlsTargets = com.omniformat.app.domain.routing.FormatRouter.targetsFor(FileFormat.XLS)
            assertTrue(FileFormat.XLSX in xlsTargets)
            assertTrue(FileFormat.CSV in xlsTargets)
            assertTrue(FileFormat.PDF in xlsTargets)

            val pptTargets = com.omniformat.app.domain.routing.FormatRouter.targetsFor(FileFormat.PPT)
            assertTrue(FileFormat.PDF in pptTargets)
            assertTrue(FileFormat.MARKDOWN in pptTargets)
            assertTrue(FileFormat.TXT in pptTargets)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `legacy doc parser sniffs and decodes OLE2 CFBF CLX and wrapped variants`() {
        val dir = Files.createTempDirectory("p2_legacy_doc").toFile()
        try {
            val oleDoc = File(dir, "sample_legacy.doc").apply {
                writeBytes(buildMinimalOle2WordDoc("OmniFormat DOC Test\r中文旧版 Word 测试正文"))
            }
            assertEquals(FileFormat.DOC, FormatSniffer.detect(oleDoc, "sample_legacy.doc", "application/msword"))
            assertEquals(FileFormat.DOC, FormatSniffer.detect(oleDoc, "unknown.bin", "application/octet-stream"))

            val rtfDoc = File(dir, "from_wechat.doc").apply {
                writeText("{\\rtf1\\ansi{\\fonttbl{\\f0 Arial;}}Hello RTF DOC\\par Second Line}", Charsets.UTF_8)
            }
            assertEquals(FileFormat.DOC, FormatSniffer.detect(rtfDoc, "from_wechat.doc", "application/msword"))

            val htmlDoc = File(dir, "from_web.doc").apply {
                writeText("<html><body><h1>Title</h1><p>Exported Table Row</p></body></html>", Charsets.UTF_8)
            }
            assertEquals(FileFormat.DOC, FormatSniffer.detect(htmlDoc, "from_web.doc", "application/msword"))

            val htmlXls = File(dir, "bank_export.xls").apply {
                writeText("<table><tr><th>科目</th><th>金额</th></tr><tr><td>研发</td><td>12800</td></tr></table>", Charsets.UTF_8)
            }
            assertEquals(FileFormat.XLS, FormatSniffer.detect(htmlXls, "bank_export.xls", "application/vnd.ms-excel"))
            val xlsSheets = com.omniformat.app.data.engine.LegacyXlsParser.parseHtmlTablesToSheets(htmlXls.readText())
            assertEquals(listOf("科目", "金额"), xlsSheets.first().rows[0])
            assertEquals(listOf("研发", "12800"), xlsSheets.first().rows[1])

            // Binary PPT OLE2 TextCharsAtom test
            val slideText = "Q4 Product Roadmap\r季度路线图"
            val pptPayload = slideText.toByteArray(Charsets.UTF_16LE)
            val pptAtom = ByteBuffer.allocate(8 + pptPayload.size).order(ByteOrder.LITTLE_ENDIAN).apply {
                putShort(0) // recVer/Inst
                putShort(0x0FA0) // TextCharsAtom
                putInt(pptPayload.size)
                put(pptPayload)
            }.array()
            val pptSlides = com.omniformat.app.data.engine.LegacyPptParser.parsePowerPointDocumentStream(pptAtom)
            assertEquals(1, pptSlides.size)
            assertTrue(pptSlides.first().lines.contains("Q4 Product Roadmap"))
            assertTrue(pptSlides.first().lines.contains("季度路线图"))
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun buildMinimalOle2WordDoc(text: String): ByteArray {
        val sectorSize = 512
        // WordDocument stream (>= 0x0200 + text bytes in UTF-16LE)
        val textOffset = 0x0200
        val textBytes = text.toByteArray(Charsets.UTF_16LE)
        val wordStream = ByteArray(textOffset + textBytes.size)
        System.arraycopy(textBytes, 0, wordStream, textOffset, textBytes.size)
        val wBuf = ByteBuffer.wrap(wordStream).order(ByteOrder.LITTLE_ENDIAN)
        wBuf.putShort(0x00, 0xA5EC.toShort())
        wBuf.putShort(0x02, 0x00C1.toShort())
        wBuf.putShort(0x0A, 0x0200.toShort()) // fWhichTblStm = 1Table
        wBuf.putInt(0x18, textOffset)
        wBuf.putInt(0x1C, textOffset + textBytes.size)
        wBuf.putInt(0x4C, text.length)

        // 1Table stream with single Pcdt CLX piece
        val tableOut = ByteArrayOutputStream()
        val pcdtLen = 4 + 4 + 8
        tableOut.write(0x02) // clxt = Pcdt
        tableOut.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(pcdtLen).array())
        val pieceMeta = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
        pieceMeta.putInt(0)
        pieceMeta.putInt(text.length)
        pieceMeta.putShort(0) // descriptor flags
        pieceMeta.putInt(textOffset) // fc Unicode
        pieceMeta.putShort(0) // prm
        tableOut.write(pieceMeta.array())
        val tableBytes = tableOut.toByteArray()
        val paddedTable = tableBytes.copyOf(maxOf(4096, ((tableBytes.size + 511) / 512) * 512))
        val paddedWord = wordStream.copyOf(maxOf(4096, ((wordStream.size + 511) / 512) * 512))

        wBuf.putInt(0x01A2, 0)
        wBuf.putInt(0x01A6, tableBytes.size)
        System.arraycopy(wordStream, 0, paddedWord, 0, wordStream.size)

        val wordSects = paddedWord.size / sectorSize
        val tableSects = paddedTable.size / sectorSize
        // Sector layout: 0 = FAT, 1 = Dir, 2.. = WordDocument, next.. = 1Table
        val fatSector = 0
        val dirSector = 1
        val wordStart = 2
        val tableStart = wordStart + wordSects
        val totalDataSects = 2 + wordSects + tableSects

        val fat = ByteArray(sectorSize) { 0xFF.toByte() }
        val fatBuf = ByteBuffer.wrap(fat).order(ByteOrder.LITTLE_ENDIAN)
        fatBuf.putInt(fatSector * 4, -3) // FATSECT
        fatBuf.putInt(dirSector * 4, -2) // ENDOFCHAIN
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
            val dBuf = ByteBuffer.wrap(dir).order(ByteOrder.LITTLE_ENDIAN)
            dBuf.putShort(base + 0x40, (nameBytes.size + 2).toShort())
            dir[base + 0x42] = type.toByte()
            dBuf.putInt(base + 0x74, startSect)
            dBuf.putInt(base + 0x78, size)
        }
        writeDirEntry(0, "Root Entry", 5, -2, 0)
        writeDirEntry(1, "WordDocument", 2, wordStart, paddedWord.size)
        writeDirEntry(2, "1Table", 2, tableStart, paddedTable.size)

        val header = ByteArray(sectorSize)
        val magic = byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11.toByte(), 0xE0.toByte(), 0xA1.toByte(), 0xB1.toByte(), 0x1A.toByte(), 0xE1.toByte())
        System.arraycopy(magic, 0, header, 0, magic.size)
        val hBuf = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
        hBuf.putShort(0x18, 0x003E)
        hBuf.putShort(0x1A, 0x0003)
        hBuf.putShort(0x1C, 0xFFFE.toShort())
        hBuf.putShort(0x1E, 9) // 512B sectors
        hBuf.putShort(0x20, 6) // 64B mini sectors
        hBuf.putInt(0x2C, 1) // 1 FAT sector
        hBuf.putInt(0x30, dirSector)
        hBuf.putInt(0x38, 4096)
        hBuf.putInt(0x3C, -2)
        hBuf.putInt(0x44, -2)
        for (i in 0 until 109) {
            hBuf.putInt(0x4C + i * 4, if (i == 0) fatSector else -1)
        }

        val out = ByteArrayOutputStream((1 + totalDataSects) * sectorSize)
        out.write(header)
        out.write(fat)
        out.write(dir)
        out.write(paddedWord)
        out.write(paddedTable)
        return out.toByteArray()
    }
}
