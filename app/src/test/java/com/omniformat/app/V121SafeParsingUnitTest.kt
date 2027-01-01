package com.omniformat.app

import android.content.ContextWrapper
import com.omniformat.app.data.engine.ArchiveConverter
import com.omniformat.app.data.engine.ArchiveEntryPreview
import com.omniformat.app.data.engine.BoundedStreamReader
import com.omniformat.app.data.engine.DataCodecSupport
import com.omniformat.app.data.engine.DocumentConverter
import com.omniformat.app.data.engine.OfficeDocumentEngine
import com.omniformat.app.data.engine.SafeXmlGuards
import com.omniformat.app.data.engine.SpecializedDocumentEngine
import com.omniformat.app.data.engine.SubtitleConverter
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.QualityPreset
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.xml.sax.InputSource
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.StringReader
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class V121SafeParsingUnitTest {

    private val billionLaughsXml = """
        <?xml version="1.0" encoding="UTF-8"?>
        <!DOCTYPE lolz [
          <!ENTITY lol "lol">
          <!ENTITY lol2 "&lol;&lol;&lol;&lol;&lol;&lol;&lol;&lol;&lol;&lol;">
          <!ENTITY lol3 "&lol2;&lol2;&lol2;&lol2;&lol2;&lol2;&lol2;&lol2;&lol2;&lol2;">
        ]>
        <lolz>&lol3;</lolz>
    """.trimIndent()

    private val billionLaughsTtml = """
        <?xml version="1.0" encoding="UTF-8"?>
        <!DOCTYPE tt [
          <!ENTITY lol "boom">
          <!ENTITY lol2 "&lol;&lol;&lol;&lol;&lol;">
        ]>
        <tt xmlns="http://www.w3.org/ns/ttml">
          <body><div><p begin="00:00:01.000" end="00:00:03.000">&lol2;</p></div></body>
        </tt>
    """.trimIndent()

    private fun newEngines(): Pair<OfficeDocumentEngine, SpecializedDocumentEngine> {
        val docConverter = DocumentConverter(object : ContextWrapper(null) {})
        val office = OfficeDocumentEngine(docConverter)
        val specialized = SpecializedDocumentEngine(docConverter, office)
        return office to specialized
    }

    @Test
    fun `billion laughs entity payloads are rejected in XML TTML OOXML FB2 and EPUB`() = runBlocking {
        val dir = Files.createTempDirectory("v121_xxe_test").toFile()
        try {
            // 1. DataCodecSupport XML
            assertThrowsIllegalArg("DataCodecSupport.parseXml should reject <!ENTITY>") {
                DataCodecSupport.parseXml(billionLaughsXml)
            }

            // 2. SubtitleConverter TTML
            assertThrowsIllegalArg("SubtitleConverter TTML should reject <!ENTITY>") {
                SubtitleConverter().parse(billionLaughsTtml, FileFormat.TTML)
            }

            // 3. Case-insensitive, whitespace-obfuscated, parameter entity & UTF-16 byte payloads
            assertThrowsIllegalArg("Lowercase/tab entity decl") {
                SafeXmlGuards.rejectEntityDeclarations("<!\tentity\tlol \"x\">")
            }
            assertThrowsIllegalArg("Whitespace before ENTITY") {
                SafeXmlGuards.rejectEntityDeclarations("<! ENTITY % pe SYSTEM \"file:///etc/passwd\">")
            }
            val utf16LeBytes = billionLaughsXml.toByteArray(Charsets.UTF_16LE)
            assertThrowsIllegalArg("BOM-less UTF-16LE entity payload") {
                SafeXmlGuards.rejectEntityDeclarations(utf16LeBytes)
            }
            val utf16BeBomBytes = byteArrayOf(0xFE.toByte(), 0xFF.toByte()) +
                billionLaughsXml.toByteArray(Charsets.UTF_16BE)
            assertThrowsIllegalArg("BOM UTF-16BE entity payload") {
                SafeXmlGuards.rejectEntityDeclarations(utf16BeBomBytes)
            }

            // 4. OOXML DOCX document.xml and styles.xml
            val (office, specialized) = newEngines()
            val evilDocx = createZip(
                File(dir, "evil.docx"),
                mapOf("word/document.xml" to billionLaughsXml)
            )
            assertThrowsIllegalArg("OOXML document.xml should reject <!ENTITY>") {
                office.parseDocxBlocks(evilDocx)
            }

            val evilStylesDocx = createZip(
                File(dir, "evil_styles.docx"),
                mapOf(
                    "word/document.xml" to """<?xml version="1.0"?><w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body><w:p><w:r><w:t>ok</w:t></w:r></w:p></w:body></w:document>""",
                    "word/styles.xml" to billionLaughsXml
                )
            )
            assertThrowsIllegalArg("OOXML styles.xml should reject <!ENTITY> without swallowing") {
                office.parseDocxBlocks(evilStylesDocx)
            }

            // 5. OOXML rejects even entity-free DOCTYPE because disallowDoctype = true
            val doctypeDocx = createZip(
                File(dir, "doctype.docx"),
                mapOf(
                    "word/document.xml" to """<?xml version="1.0"?><!DOCTYPE w:document><w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body/></w:document>"""
                )
            )
            val doctypeFailed = runCatching { office.parseDocxBlocks(doctypeDocx) }.isFailure
            assertTrue("OOXML must reject <!DOCTYPE> declarations", doctypeFailed)

            // 6. SpecializedDocumentEngine FB2 & EPUB chapter XHTML
            val evilFb2 = File(dir, "evil.fb2").apply { writeText(billionLaughsXml) }
            assertThrowsIllegalArg("FB2 parser should reject <!ENTITY>") {
                runBlocking {
                    specialized.convert(
                        sourceFile = evilFb2,
                        sourceFormat = FileFormat.FB2,
                        targetFormat = FileFormat.TXT,
                        quality = QualityPreset.RECOMMENDED,
                        outputFile = File(dir, "evil_out.txt"),
                        baseTitle = "evil"
                    ) {}
                }
            }

            val evilEpub = createZip(
                File(dir, "evil.epub"),
                mapOf(
                    "META-INF/container.xml" to """<?xml version="1.0"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""",
                    "OEBPS/content.opf" to """<?xml version="1.0"?><package xmlns="http://www.idpf.org/2007/opf" version="2.0"><manifest><item id="c1" href="ch1.xhtml" media-type="application/xhtml+xml"/></manifest><spine><itemref idref="c1"/></spine></package>""",
                    "OEBPS/ch1.xhtml" to billionLaughsXml
                )
            )
            assertThrowsIllegalArg("EPUB chapter XHTML should reject <!ENTITY>") {
                runBlocking {
                    specialized.convert(
                        sourceFile = evilEpub,
                        sourceFormat = FileFormat.EPUB,
                        targetFormat = FileFormat.TXT,
                        quality = QualityPreset.RECOMMENDED,
                        outputFile = File(dir, "epub_out.txt"),
                        baseTitle = "evil"
                    ) {}
                }
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `harmless doctype without entity succeeds in XML TTML and safe builder`() {
        val harmlessXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <!DOCTYPE config [
              <!ELEMENT config (app)>
              <!ELEMENT app (#PCDATA)>
            ]>
            <config><app>OmniFormat</app></config>
        """.trimIndent()
        val parsed = DataCodecSupport.parseXml(harmlessXml) as Map<*, *>
        val config = parsed["config"] as Map<*, *>
        assertEquals("OmniFormat", config["app"])

        val harmlessTtml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <!DOCTYPE tt [
              <!ELEMENT tt ANY>
            ]>
            <tt xmlns="http://www.w3.org/ns/ttml">
              <body><div><p begin="00:00:01.000" end="00:00:03.500">Hello safe DOCTYPE</p></div></body>
            </tt>
        """.trimIndent()
        val cues = SubtitleConverter().parse(harmlessTtml, FileFormat.TTML)
        assertEquals(1, cues.size)
        assertEquals("Hello safe DOCTYPE", cues[0].text)

        val permissiveBuilder = SafeXmlGuards.newSafeDocumentBuilder(namespaceAware = true, disallowDoctype = false)
        val doc = permissiveBuilder.parse(InputSource(StringReader(harmlessXml)))
        assertEquals("config", doc.documentElement.tagName)

        val strictBuilder = SafeXmlGuards.newSafeDocumentBuilder(namespaceAware = true, disallowDoctype = true)
        assertTrue(
            "strict builder with disallowDoctype=true must reject DOCTYPE",
            runCatching { strictBuilder.parse(InputSource(StringReader(harmlessXml))) }.isFailure
        )
    }

    @Test
    fun `bounded stream reader stops forged oversized streams immediately`() {
        val exactPayload = ByteArray(40_000) { (it % 127).toByte() }
        val exactRead = BoundedStreamReader.readBoundedBytes(
            ByteArrayInputStream(exactPayload),
            exactPayload.size.toLong(),
            "exact-test"
        )
        assertArrayEquals(exactPayload, exactRead)

        // Simulate a stream claiming tiny header size while yielding unbounded bytes.
        val bombLimit = 40_000L
        var bytesPulled = 0L
        val endlessStream = object : InputStream() {
            override fun read(): Int {
                bytesPulled++
                return 'A'.code
            }

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                b.fill('A'.code.toByte(), off, off + len)
                bytesPulled += len.toLong()
                return len
            }
        }
        assertThrowsIllegalArg("Endless stream exceeding cap") {
            BoundedStreamReader.readBoundedBytes(endlessStream, bombLimit, "zip-bomb")
        }
        assertTrue(
            "Reader must stop immediately upon crossing limit+1 (pulled=$bytesPulled)",
            bytesPulled == bombLimit + 1L
        )

        // Verify zero-byte boundary
        assertEquals(0, BoundedStreamReader.readBoundedBytes(ByteArrayInputStream(ByteArray(0)), 0L, "zero").size)
        assertThrowsIllegalArg("Zero cap with 1 byte") {
            BoundedStreamReader.readBoundedBytes(ByteArrayInputStream(byteArrayOf(1)), 0L, "zero-fail")
        }

        // Verify negative cap
        assertThrowsIllegalArg("Negative cap") {
            BoundedStreamReader.readBoundedBytes(ByteArrayInputStream(ByteArray(0)), -1L, "neg")
        }

        // Verify copyBounded exact and overflow
        val copyOut = ByteArrayOutputStream()
        val copied = BoundedStreamReader.copyBounded(ByteArrayInputStream(exactPayload), copyOut, exactPayload.size.toLong(), "copy-exact")
        assertEquals(exactPayload.size.toLong(), copied)
        assertArrayEquals(exactPayload, copyOut.toByteArray())

        assertThrowsIllegalArg("copyBounded overflow") {
            BoundedStreamReader.copyBounded(ByteArrayInputStream(ByteArray(10)), ByteArrayOutputStream(), 9L, "copy-over")
        }

        // Verify real ZIP entry exceeding bound is aborted regardless of header metadata
        val dir = Files.createTempDirectory("v121_zip_bound").toFile()
        try {
            val zipFile = createZip(File(dir, "large.zip"), mapOf("big.bin" to "X".repeat(60_000)))
            ZipFile(zipFile).use { zip ->
                val entry = zip.getEntry("big.bin")
                assertThrowsIllegalArg("Real ZIP entry exceeding bound") {
                    zip.getInputStream(entry).use {
                        BoundedStreamReader.readBoundedBytes(it, 32_768L, "big.bin")
                    }
                }
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `archive converter parseTarSize guards base-256 overflow negative and bounds`() {
        val archive = ArchiveConverter()

        // Valid octal
        val octalBuf = "00000001444 ".toByteArray(Charsets.US_ASCII)
        assertEquals(804L, archive.parseTarSize(octalBuf, 0, octalBuf.size))

        // Valid empty / zero octal
        assertEquals(0L, archive.parseTarSize(ByteArray(12), 0, 12))

        // Invalid / negative octal
        val negOctal = "-0000000010 ".toByteArray(Charsets.US_ASCII)
        assertThrowsIllegalArg("Negative octal TAR size") {
            archive.parseTarSize(negOctal, 0, negOctal.size)
        }
        val badOctal = "00000999999 ".toByteArray(Charsets.US_ASCII)
        assertThrowsIllegalArg("Non-octal TAR size") {
            archive.parseTarSize(badOctal, 0, badOctal.size)
        }

        // Valid base-256: 0, 1024, 10 GiB, Long.MAX_VALUE
        assertEquals(0L, archive.parseTarSize(byteArrayOf(0x80.toByte(), 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0), 0, 12))
        assertEquals(1024L, archive.parseTarSize(byteArrayOf(0x80.toByte(), 0, 0, 0, 0, 0, 0, 0, 0, 0, 0x04, 0x00), 0, 12))
        val tenGiB = 10L * 1024L * 1024L * 1024L
        assertEquals(
            tenGiB,
            archive.parseTarSize(byteArrayOf(0x80.toByte(), 0, 0, 0, 0, 0, 0, 0x02, 0x80.toByte(), 0, 0, 0), 0, 12)
        )
        val maxLongBytes = byteArrayOf(
            0x80.toByte(), 0, 0, 0,
            0x7F, 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(),
            0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte()
        )
        assertEquals(Long.MAX_VALUE, archive.parseTarSize(maxLongBytes, 0, 12))

        // Overflow: Long.MAX_VALUE + 1 in lower 8 bytes
        val overflowLower = byteArrayOf(
            0x80.toByte(), 0, 0, 0,
            0x80.toByte(), 0, 0, 0, 0, 0, 0, 0
        )
        assertThrowsIllegalArg("base-256 Long.MAX_VALUE+1 overflow") {
            archive.parseTarSize(overflowLower, 0, 12)
        }

        // High-byte overflow: upper 4 bytes non-zero (previously silently truncated to 5L)
        val overflowUpper = byteArrayOf(
            0x80.toByte(), 0, 0, 0x01,
            0, 0, 0, 0, 0, 0, 0, 0x05
        )
        assertThrowsIllegalArg("base-256 high-byte overflow") {
            archive.parseTarSize(overflowUpper, 0, 12)
        }

        // Negative two's-complement base-256
        val negBase256 = ByteArray(12) { 0xFF.toByte() }
        assertThrowsIllegalArg("Negative base-256 size") {
            archive.parseTarSize(negBase256, 0, 12)
        }
        val negFlagBase256 = byteArrayOf(0xC0.toByte(), 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1)
        assertThrowsIllegalArg("base-256 negative sign bit 0x40") {
            archive.parseTarSize(negFlagBase256, 0, 12)
        }

        // Truncated buffer width
        assertThrowsIllegalArg("Truncated TAR size field") {
            archive.parseTarSize(ByteArray(8), 0, 12)
        }
    }

    @Test
    fun `archive converter preview finds target in large zip and caps oversized preview`() = runBlocking {
        val dir = Files.createTempDirectory("v121_zip_preview").toFile()
        try {
            val entries = linkedMapOf<String, String>()
            entries["000_target.txt"] = "hello-early-break"
            for (i in 1..200) {
                entries["filler_$i.txt"] = "filler-$i"
            }
            entries["huge.txt"] = "Z".repeat(90_000)
            val zip = createZip(File(dir, "many.zip"), entries)
            val archive = ArchiveConverter()

            val preview = archive.readEntryPreview(zip, FileFormat.ZIP, "many.zip", "000_target.txt")
            assertTrue("Expected TextPreview, got $preview", preview is ArchiveEntryPreview.TextPreview)
            assertEquals("hello-early-break", (preview as ArchiveEntryPreview.TextPreview).content)

            val hugePreview = archive.readEntryPreview(zip, FileFormat.ZIP, "many.zip", "huge.txt")
            assertTrue("Expected truncated TextPreview, got $hugePreview", hugePreview is ArchiveEntryPreview.TextPreview)
            val hugeText = hugePreview as ArchiveEntryPreview.TextPreview
            assertTrue(hugeText.truncated)
            assertEquals(64 * 1024, hugeText.content.length)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `chunked entity scan rejects entities crossing 64kb boundary in utf8 utf16le and utf32le`() {
        val chunkBoundary = 64 * 1024
        val entitySnippet = """<!ENTITY lol "boom">"""

        // 1. UTF-8: <!ENTITY straddles byte 65536 (<!EN before, TITY after)
        val utf8Payload = ("<root>" + "a".repeat(chunkBoundary - 6 - 4) + entitySnippet + "</root>")
            .toByteArray(Charsets.UTF_8)
        assertTrue(utf8Payload[chunkBoundary - 4] == '<'.code.toByte())
        assertThrowsIllegalArg("UTF-8 <!ENTITY crossing 64 KB boundary") {
            SafeXmlGuards.rejectEntityDeclarations(utf8Payload)
        }

        // 2. UTF-8: <! + >64-byte whitespace + ENTITY straddling chunk and overlap boundary
        val longWsEntity = "<!" + " ".repeat(120) + """ENTITY lol "boom">"""
        val utf8LongWs = ("<root>" + "a".repeat(chunkBoundary - 6 - 20) + longWsEntity + "</root>")
            .toByteArray(Charsets.UTF_8)
        assertThrowsIllegalArg("UTF-8 <! + 120 spaces + ENTITY crossing 64 KB boundary") {
            SafeXmlGuards.rejectEntityDeclarations(utf8LongWs)
        }

        // 3. UTF-8: '<' at cut - 1 (65471) and '!' at cut (65472), followed by 120 spaces + ENTITY
        val cutIndex = chunkBoundary - 64
        val splitBangPayload = (
            "a".repeat(cutIndex - 1) + "<!" + " ".repeat(120) + "ENTITY x \"y\">"
            ).toByteArray(Charsets.UTF_8)
        assertTrue(splitBangPayload[cutIndex - 1] == '<'.code.toByte() && splitBangPayload[cutIndex] == '!'.code.toByte())
        assertThrowsIllegalArg("UTF-8 '<' at non-overlap end with >64-byte whitespace") {
            SafeXmlGuards.rejectEntityDeclarations(splitBangPayload)
        }

        // 4. UTF-16LE without BOM: <!ENTITY straddles byte 65536
        val utf16CharsBefore = (chunkBoundary / 2) - 4
        val utf16LePayload = ("<r>" + "a".repeat(utf16CharsBefore - 3) + entitySnippet + "</r>")
            .toByteArray(Charsets.UTF_16LE)
        assertTrue(utf16LePayload[chunkBoundary - 8] == '<'.code.toByte())
        assertThrowsIllegalArg("BOM-less UTF-16LE <!ENTITY crossing 64 KB boundary") {
            SafeXmlGuards.rejectEntityDeclarations(utf16LePayload)
        }

        // 5. UTF-16LE with BOM: <!ENTITY straddles byte 65536 (accounting for 2-byte BOM)
        val utf16LeBom = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) +
            ("a".repeat((chunkBoundary - 2) / 2 - 4) + entitySnippet).toByteArray(Charsets.UTF_16LE)
        assertThrowsIllegalArg("BOM UTF-16LE <!ENTITY crossing 64 KB boundary") {
            SafeXmlGuards.rejectEntityDeclarations(utf16LeBom)
        }

        // 6. UTF-32LE with BOM + astral emoji before boundary: <!ENTITY straddles byte 65536
        val utf32Charset = java.nio.charset.Charset.forName("UTF-32LE")
        val utf32Bom = byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0x00, 0x00)
        val astral = "\uD83D\uDE00" // 1 UTF-32 code point (4 bytes), 2 UTF-16 chars
        val utf32Payload = utf32Bom +
            (astral + "a".repeat((chunkBoundary - 4) / 4 - 5) + entitySnippet).toByteArray(utf32Charset)
        assertThrowsIllegalArg("BOM UTF-32LE <!ENTITY crossing 64 KB boundary") {
            SafeXmlGuards.rejectEntityDeclarations(utf32Payload)
        }

        // 7. Benign multi-chunk XML (>140 KB) passes without false positives
        val cleanXml = ("<root>" + "x".repeat(150_000) + "</root>").toByteArray(Charsets.UTF_8)
        SafeXmlGuards.rejectEntityDeclarations(cleanXml)
    }

    @Test
    fun `forged zero zip entry size with oversized stream is rejected by bounded reader`() = runBlocking {
        val dir = Files.createTempDirectory("v121_forged_size").toFile()
        try {
            val (office, specialized) = newEngines()

            // 1. DOCX: word/media/bomb.png claims ZipEntry.size == 0L but decompresses to 24 MB + 1 KB
            val docxOversized = 24 * 1024 * 1024 + 1024
            val forgedDocx = createZipWithForgedZeroSize(
                dest = File(dir, "forged_bomb.docx"),
                textEntries = mapOf(
                    "word/_rels/document.xml.rels" to """<?xml version="1.0"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/image" Target="media/bomb.png"/></Relationships>""",
                    "word/document.xml" to """<?xml version="1.0"?><w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"><w:body><w:p><w:r><w:drawing><a:blip r:embed="rId1"/></w:drawing></w:r></w:p></w:body></w:document>"""
                ),
                forgedEntryName = "word/media/bomb.png",
                forgedEntryRealBytes = docxOversized
            )
            ZipFile(forgedDocx).use { z ->
                assertEquals("ZIP header must report forged 0L size", 0L, z.getEntry("word/media/bomb.png").size)
            }
            assertThrowsIllegalArg("DOCX forged 0L image exceeding 24 MB cap must throw") {
                office.parseDocxBlocks(forgedDocx)
            }

            // 2. DOCX: genuinely empty 0-byte image returns false cleanly (no image block emitted)
            val emptyImgDocx = createZipWithForgedZeroSize(
                dest = File(dir, "empty_img.docx"),
                textEntries = mapOf(
                    "word/_rels/document.xml.rels" to """<?xml version="1.0"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/image" Target="media/empty.png"/></Relationships>""",
                    "word/document.xml" to """<?xml version="1.0"?><w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"><w:body><w:p><w:r><w:drawing><a:blip r:embed="rId1"/></w:drawing></w:r></w:p><w:p><w:r><w:t>ok</w:t></w:r></w:p></w:body></w:document>"""
                ),
                forgedEntryName = "word/media/empty.png",
                forgedEntryRealBytes = 0
            )
            val emptyBlocks = office.parseDocxBlocks(emptyImgDocx)
            assertTrue(emptyBlocks.none { it.imageBytes != null })

            // 3. PPTX: ppt/media/bomb.png claims ZipEntry.size == 0L but decompresses to 16 MB + 1 KB
            val mediaOversized = 16 * 1024 * 1024 + 1024
            val forgedPptx = createZipWithForgedZeroSize(
                dest = File(dir, "forged_bomb.pptx"),
                textEntries = mapOf(
                    "ppt/presentation.xml" to """<?xml version="1.0"?><p:presentation xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><p:sldIdLst><p:sldId id="256" r:id="rId1"/></p:sldIdLst></p:presentation>""",
                    "ppt/_rels/presentation.xml.rels" to """<?xml version="1.0"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide" Target="slides/slide1.xml"/></Relationships>""",
                    "ppt/slides/_rels/slide1.xml.rels" to """<?xml version="1.0"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/image" Target="../media/bomb.png"/></Relationships>""",
                    "ppt/slides/slide1.xml" to """<?xml version="1.0"?><p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"><p:cSld><p:spTree><p:pic><p:blipFill><a:blip r:embed="rId1"/></p:blipFill></p:pic></p:spTree></p:cSld></p:sld>"""
                ),
                forgedEntryName = "ppt/media/bomb.png",
                forgedEntryRealBytes = mediaOversized
            )
            ZipFile(forgedPptx).use { z ->
                assertEquals("ZIP header must report forged 0L size", 0L, z.getEntry("ppt/media/bomb.png").size)
            }
            assertThrowsIllegalArg("PPTX forged 0L image exceeding 16 MB cap must throw") {
                office.parsePptxSlides(forgedPptx, includeImages = true)
            }

            // 4. EPUB: OEBPS/bomb.png claims ZipEntry.size == 0L but decompresses to 16 MB + 1 KB
            val forgedEpub = createZipWithForgedZeroSize(
                dest = File(dir, "forged_bomb.epub"),
                textEntries = mapOf(
                    "META-INF/container.xml" to """<?xml version="1.0"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""",
                    "OEBPS/content.opf" to """<?xml version="1.0"?><package xmlns="http://www.idpf.org/opf/2007" version="2.0"><manifest><item id="c1" href="ch1.xhtml" media-type="application/xhtml+xml"/></manifest><spine><itemref idref="c1"/></spine></package>""",
                    "OEBPS/ch1.xhtml" to """<html><body><p>hi</p><img src="bomb.png"/></body></html>"""
                ),
                forgedEntryName = "OEBPS/bomb.png",
                forgedEntryRealBytes = mediaOversized
            )
            ZipFile(forgedEpub).use { z ->
                assertEquals("ZIP header must report forged 0L size", 0L, z.getEntry("OEBPS/bomb.png").size)
            }
            assertThrowsIllegalArg("EPUB forged 0L image exceeding 16 MB cap must throw") {
                runBlocking {
                    specialized.convert(
                        sourceFile = forgedEpub,
                        sourceFormat = FileFormat.EPUB,
                        targetFormat = FileFormat.HTML,
                        quality = QualityPreset.RECOMMENDED,
                        outputFile = File(dir, "epub_forged.html"),
                        baseTitle = "forged"
                    ) {}
                }
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun assertThrowsIllegalArg(message: String, block: () -> Unit) {
        try {
            block()
            fail("$message: expected IllegalArgumentException")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }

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

    /**
     * Builds a ZIP whose target entry actually decompresses to [forgedEntryRealBytes] bytes
     * while patching both Local File Header and Central Directory uncompressed-size fields to 0.
     */
    private fun createZipWithForgedZeroSize(
        dest: File,
        textEntries: Map<String, String>,
        forgedEntryName: String,
        forgedEntryRealBytes: Int
    ): File {
        ZipOutputStream(dest.outputStream().buffered()).use { zos ->
            textEntries.forEach { (name, content) ->
                zos.putNextEntry(ZipEntry(name))
                zos.write(content.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
            zos.putNextEntry(ZipEntry(forgedEntryName))
            val block = ByteArray(64 * 1024)
            var remaining = forgedEntryRealBytes
            while (remaining > 0) {
                val n = minOf(block.size, remaining)
                zos.write(block, 0, n)
                remaining -= n
            }
            zos.closeEntry()
        }
        val raw = dest.readBytes()
        val targetBytes = forgedEntryName.toByteArray(Charsets.UTF_8)
        // Patch Local File Header (0x04034B50): nameLen at +26, extraLen at +28, uncompressedSize at +22, name at +30
        // Patch Central Directory Header (0x02014B50): nameLen at +28, uncompressedSize at +24, name at +46
        var i = 0
        while (i + 30 <= raw.size) {
            val sig = readLeInt(raw, i)
            if (sig == 0x04034B50) {
                val nameLen = readLeShort(raw, i + 26)
                if (i + 30 + nameLen <= raw.size && matchesName(raw, i + 30, nameLen, targetBytes)) {
                    writeLeInt(raw, i + 22, 0)
                }
            } else if (sig == 0x02014B50 && i + 46 <= raw.size) {
                val nameLen = readLeShort(raw, i + 28)
                if (i + 46 + nameLen <= raw.size && matchesName(raw, i + 46, nameLen, targetBytes)) {
                    writeLeInt(raw, i + 24, 0)
                }
            }
            i++
        }
        dest.writeBytes(raw)
        return dest
    }

    private fun readLeShort(buf: ByteArray, off: Int): Int =
        (buf[off].toInt() and 0xFF) or ((buf[off + 1].toInt() and 0xFF) shl 8)

    private fun readLeInt(buf: ByteArray, off: Int): Int =
        (buf[off].toInt() and 0xFF) or
            ((buf[off + 1].toInt() and 0xFF) shl 8) or
            ((buf[off + 2].toInt() and 0xFF) shl 16) or
            ((buf[off + 3].toInt() and 0xFF) shl 24)

    private fun writeLeInt(buf: ByteArray, off: Int, value: Int) {
        buf[off] = (value and 0xFF).toByte()
        buf[off + 1] = ((value ushr 8) and 0xFF).toByte()
        buf[off + 2] = ((value ushr 16) and 0xFF).toByte()
        buf[off + 3] = ((value ushr 24) and 0xFF).toByte()
    }

    private fun matchesName(buf: ByteArray, off: Int, len: Int, target: ByteArray): Boolean {
        if (len != target.size) return false
        for (k in target.indices) {
            if (buf[off + k] != target[k]) return false
        }
        return true
    }
}
