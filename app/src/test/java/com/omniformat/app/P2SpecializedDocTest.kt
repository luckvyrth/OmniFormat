package com.omniformat.app

import com.omniformat.app.data.engine.DocumentConverter
import com.omniformat.app.data.engine.SpecializedDocumentEngine
import com.omniformat.app.data.io.FormatSniffer
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.routing.FormatRouter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.charset.Charset
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class P2SpecializedDocTest {

    @Test
    fun `sniffer and router detect OFD EPUB FB2 CBZ RTF ODT ODS ODP EML and MHTML`() {
        val dir = Files.createTempDirectory("p2_spec_sniff").toFile()
        try {
            val ofd = createZip(File(dir, "invoice.ofd"), mapOf("OFD.xml" to "<ofd:OFD xmlns:ofd=\"http://www.ofdspec.org/2016\"/>"))
            assertEquals(FileFormat.OFD, FormatSniffer.detect(ofd, "invoice.ofd", "application/zip"))

            val odt = createZip(File(dir, "doc.odt"), mapOf("mimetype" to "application/vnd.oasis.opendocument.text", "content.xml" to "<office:document-content/>"))
            assertEquals(FileFormat.ODT, FormatSniffer.detect(odt, "doc.odt", "application/zip"))

            val ods = createZip(File(dir, "sheet.ods"), mapOf("mimetype" to "application/vnd.oasis.opendocument.spreadsheet", "content.xml" to "<office:document-content/>"))
            assertEquals(FileFormat.ODS, FormatSniffer.detect(ods, "sheet.ods", "application/zip"))

            val odp = createZip(File(dir, "deck.odp"), mapOf("mimetype" to "application/vnd.oasis.opendocument.presentation", "content.xml" to "<office:document-content/>"))
            assertEquals(FileFormat.ODP, FormatSniffer.detect(odp, "deck.odp", "application/zip"))

            val epub = createZip(File(dir, "book.epub"), mapOf("mimetype" to "application/epub+zip", "META-INF/container.xml" to "<container/>"))
            assertEquals(FileFormat.EPUB, FormatSniffer.detect(epub, "book.epub", "application/zip"))

            val cbz = createZip(File(dir, "comic.cbz"), mapOf("001.png" to "pngbytes"))
            assertEquals(FileFormat.CBZ, FormatSniffer.detect(cbz, "comic.cbz", "application/zip"))

            val rtf = File(dir, "note.rtf").apply { writeText("{\\rtf1\\ansi{\\fonttbl{\\f0 Arial;}}Hello}") }
            assertEquals(FileFormat.RTF, FormatSniffer.detect(rtf, "note.rtf", "text/plain"))

            val fb2 = File(dir, "story.fb2").apply { writeText("<?xml version=\"1.0\"?><FictionBook><body><p>Hi</p></body></FictionBook>") }
            assertEquals(FileFormat.FB2, FormatSniffer.detect(fb2, "story.fb2", "application/xml"))

            val eml = File(dir, "mail.eml").apply { writeText("MIME-Version: 1.0\r\nFrom: a@b.com\r\nSubject: Hello\r\n\r\nBody") }
            assertEquals(FileFormat.EML, FormatSniffer.detect(eml, "mail.eml", "message/rfc822"))

            val mhtml = File(dir, "page.mht").apply { writeText("MIME-Version: 1.0\r\nContent-Type: multipart/related; boundary=\"B\"\r\n\r\n--B--") }
            assertEquals(FileFormat.MHTML, FormatSniffer.detect(mhtml, "page.mht", "multipart/related"))

            assertTrue(FileFormat.PDF in FormatRouter.targetsFor(FileFormat.OFD))
            assertTrue(FileFormat.PNG in FormatRouter.targetsFor(FileFormat.OFD))
            assertTrue(FileFormat.EPUB in FormatRouter.targetsFor(FileFormat.MARKDOWN))
            assertTrue(FileFormat.EPUB in FormatRouter.targetsFor(FileFormat.FB2))
            assertTrue(FileFormat.CBZ in FormatRouter.targetsFor(FileFormat.PDF))
            assertTrue(FileFormat.XLSX in FormatRouter.targetsFor(FileFormat.ODS))
            assertTrue(FileFormat.DOCX in FormatRouter.targetsFor(FileFormat.RTF))
            assertTrue(FileFormat.ZIP in FormatRouter.targetsFor(FileFormat.EML))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `charset fallback xml sanitization entities rtf gbk and pdf cjk recovery work cleanly`() {
        // 1. BOM-less UTF-16LE Chinese + ASCII
        val utf16NoBom = "OmniFormat 测试章节\n第一段正文".toByteArray(Charsets.UTF_16LE)
        assertEquals(
            "OmniFormat 测试章节\n第一段正文",
            DocumentConverter.decodeBytesWithCharsetFallback(utf16NoBom)
        )

        // 2. GBK HTML with meta charset
        val gbHtmlBytes = "<html><head><meta charset=\"gb2312\"></head><body>中文网页内容</body></html>"
            .toByteArray(Charset.forName("GB18030"))
        assertTrue(
            DocumentConverter.decodeBytesWithCharsetFallback(gbHtmlBytes, preferHtmlMetaCharset = true)
                .contains("中文网页内容")
        )

        // 3. XML 1.0 illegal control chars sanitized cleanly
        val dirty = "正文\u0000\u000B\u000C&<标签>".escapeCheck()
        assertFalse(dirty.contains('\u0000'))
        assertFalse(dirty.contains('\u000B'))
        assertFalse(dirty.contains('\u000C'))
        assertEquals("正文&amp;&lt;标签&gt;", dirty)

        // 4. Full HTML entity decoding including numeric & typographic references
        assertEquals(
            "“你好”—测试…",
            DocumentConverter.unescapeHtmlEntitiesFull("&ldquo;&#20320;&#x597D;&rdquo;&mdash;测试&hellip;")
        )

        // 5. RTF hex GBK bytes without \u escape
        val gbkHexRtf = "{\\rtf1\\ansi\\ansicpg936 \\'d6\\'d0\\'ce\\'c4\\par \\'b2\\'e2\\'ca\\'d4}"
            .toByteArray(Charsets.ISO_8859_1)
        assertEquals("中文\n测试", SpecializedDocumentEngine.parseRtfBytesToPlainText(gbkHexRtf))

        // 6. PDF CJK wrapped lines join without inserting spaces between Chinese characters
        val recovered = DocumentConverter.recoverMarkdownFromPdfText("中文折\n行测试\nhello\nworld")
        assertTrue(recovered.contains("中文折行测试"))
        assertTrue(recovered.contains("hello world"))
    }

    private fun String.escapeCheck(): String = DocumentConverter.escapeXmlSafe(this)

    private fun createZip(dest: File, entries: Map<String, String>): File {
        ZipOutputStream(dest.outputStream().buffered()).use { zos ->
            entries.forEach { (name, content) ->
                zos.putNextEntry(ZipEntry(name))
                zos.write(content.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
        }
        return dest
    }
}
