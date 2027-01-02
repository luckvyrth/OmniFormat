package com.omniformat.app

import android.content.ContextWrapper
import com.omniformat.app.data.engine.ArchiveConverter
import com.omniformat.app.data.engine.DocumentConverter
import com.omniformat.app.data.engine.DocumentSuiteEngine
import com.omniformat.app.data.engine.ImageConverter
import com.omniformat.app.data.engine.ImagePrivacyAndLivePhotoEngine
import com.omniformat.app.data.engine.MediaConverter
import com.omniformat.app.data.engine.OfficeDocumentEngine
import com.omniformat.app.data.engine.OfflineBackupEngine
import com.omniformat.app.data.engine.OfflineOcrEngine
import com.omniformat.app.data.engine.PrivacyRedactionMath
import com.omniformat.app.data.engine.PrivacySecurityEngine
import com.omniformat.app.data.engine.SpecializedDocumentEngine
import com.omniformat.app.data.engine.VideoToolbox
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.QualityPreset
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSString
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDMetadata
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationPopup
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationText
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationWidget
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDAcroForm
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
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
import java.io.FilterInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class V131EngineAndScrubTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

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

    private fun jpegSegment(marker: Int, payload: ByteArray): ByteArray {
        val len = payload.size + 2
        val out = ByteArrayOutputStream()
        out.write(0xFF)
        out.write(marker)
        out.write((len ushr 8) and 0xFF)
        out.write(len and 0xFF)
        out.write(payload)
        return out.toByteArray()
    }

    private fun buildTarHeader(name: String, sizeBytes: Long, typeFlag: Char, base256Size: ByteArray? = null): ByteArray {
        val hdr = ByteArray(512)
        val nameBytes = name.toByteArray(Charsets.UTF_8)
        nameBytes.copyInto(hdr, 0, 0, minOf(nameBytes.size, 100))
        "0000644\u0000".toByteArray(Charsets.US_ASCII).copyInto(hdr, 100)
        "0000000\u0000".toByteArray(Charsets.US_ASCII).copyInto(hdr, 108)
        "0000000\u0000".toByteArray(Charsets.US_ASCII).copyInto(hdr, 116)
        if (base256Size != null) {
            base256Size.copyInto(hdr, 124, 0, minOf(base256Size.size, 12))
        } else {
            val oct = sizeBytes.toString(8).padStart(11, '0') + "\u0000"
            oct.toByteArray(Charsets.US_ASCII).copyInto(hdr, 124)
        }
        "00000000000\u0000".toByteArray(Charsets.US_ASCII).copyInto(hdr, 136)
        hdr.fill(' '.code.toByte(), 148, 156)
        hdr[156] = typeFlag.code.toByte()
        "ustar\u000000".toByteArray(Charsets.US_ASCII).copyInto(hdr, 257)
        var sum = 0
        for (b in hdr) sum += (b.toInt() and 0xFF)
        val chk = String.format(java.util.Locale.ROOT, "%06o\u0000 ", sum).toByteArray(Charsets.US_ASCII)
        chk.copyInto(hdr, 148)
        return hdr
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

    private fun createZipWithForgedZeroSize(
        dest: File,
        forgedEntryName: String,
        realSizeBytes: Int
    ): File {
        ZipOutputStream(dest.outputStream().buffered()).use { zos ->
            zos.putNextEntry(ZipEntry(forgedEntryName))
            val block = ByteArray(64 * 1024)
            var rem = realSizeBytes
            while (rem > 0) {
                val n = minOf(block.size, rem)
                zos.write(block, 0, n)
                rem -= n
            }
            zos.closeEntry()
        }
        val raw = dest.readBytes()
        val nameBytes = forgedEntryName.toByteArray(Charsets.UTF_8)
        fun leShort(off: Int) = (raw[off].toInt() and 0xFF) or ((raw[off + 1].toInt() and 0xFF) shl 8)
        fun leInt(off: Int) = (raw[off].toInt() and 0xFF) or
            ((raw[off + 1].toInt() and 0xFF) shl 8) or
            ((raw[off + 2].toInt() and 0xFF) shl 16) or
            ((raw[off + 3].toInt() and 0xFF) shl 24)
        fun writeLeInt(off: Int, value: Int) {
            raw[off] = (value and 0xFF).toByte()
            raw[off + 1] = ((value ushr 8) and 0xFF).toByte()
            raw[off + 2] = ((value ushr 16) and 0xFF).toByte()
            raw[off + 3] = ((value ushr 24) and 0xFF).toByte()
        }
        fun matches(off: Int, len: Int): Boolean {
            if (len != nameBytes.size) return false
            for (k in nameBytes.indices) if (raw[off + k] != nameBytes[k]) return false
            return true
        }
        var i = 0
        while (i + 30 <= raw.size) {
            val sig = leInt(i)
            if (sig == 0x04034B50) {
                val nLen = leShort(i + 26)
                if (i + 30 + nLen <= raw.size && matches(i + 30, nLen)) writeLeInt(i + 22, 0)
            } else if (sig == 0x02014B50 && i + 46 <= raw.size) {
                val nLen = leShort(i + 28)
                if (i + 46 + nLen <= raw.size && matches(i + 46, nLen)) writeLeInt(i + 24, 0)
            }
            i++
        }
        dest.writeBytes(raw)
        return dest
    }

    @Test
    fun `streaming stripExifLossless drops APP1 APP12 0xEC APP13 COM and keeps image segments`() {
        val engine = ImagePrivacyAndLivePhotoEngine()
        val app0 = jpegSegment(0xE0, "JFIF\u0000\u0001\u0001\u0000\u0000\u0001\u0000\u0001\u0000\u0000".toByteArray(Charsets.ISO_8859_1))
        val app1 = jpegSegment(0xE1, "Exif\u0000\u0000SECRET_GPS_APP1".toByteArray(Charsets.ISO_8859_1))
        val app12 = jpegSegment(0xEC, "Ducky\u0000SECRET_APP12_0xEC".toByteArray(Charsets.ISO_8859_1))
        val app13 = jpegSegment(0xED, "Photoshop 3.0\u0000SECRET_IPTC".toByteArray(Charsets.ISO_8859_1))
        val com = jpegSegment(0xFE, "SECRET_COMMENT".toByteArray(Charsets.ISO_8859_1))
        val sof0 = jpegSegment(0xC0, byteArrayOf(8, 0, 1, 0, 1, 1, 1, 0x11, 0))
        val sos = jpegSegment(0xDA, byteArrayOf(1, 1, 0, 0, 63, 0))
        val entropy = ByteArray(72 * 1024) { (it % 251).toByte() } // spans > 64 KB buffer

        val dirtyBytes = ByteArrayOutputStream().apply {
            write(byteArrayOf(0xFF.toByte(), 0xD8.toByte())) // SOI
            write(app0)
            write(byteArrayOf(0xFF.toByte(), 0xFF.toByte())) // fill bytes
            write(app1)
            write(app12)
            write(byteArrayOf(0xFF.toByte(), 0x01)) // TEM standalone marker
            write(app13)
            write(com)
            write(byteArrayOf(0xFF.toByte(), 0xD0.toByte())) // RST0 standalone marker
            write(sof0)
            write(sos)
            write(entropy)
            write(byteArrayOf(0xFF.toByte(), 0xD9.toByte())) // EOI
        }.toByteArray()

        val src = tempFolder.newFile("dirty.jpg").apply { writeBytes(dirtyBytes) }
        val out = File(tempFolder.root, "clean.jpg")
        assertTrue(engine.stripExifLossless(src, out, FileFormat.JPG))
        val cleaned = out.readBytes()
        val cleanedLatin1 = String(cleaned, Charsets.ISO_8859_1)

        assertEquals(0xFF, cleaned[0].toInt() and 0xFF)
        assertEquals(0xD8, cleaned[1].toInt() and 0xFF)
        assertTrue(cleanedLatin1.contains("JFIF"))
        assertFalse("APP1 must be stripped", cleanedLatin1.contains("SECRET_GPS_APP1"))
        assertFalse("APP12 (0xEC) must be stripped", cleanedLatin1.contains("SECRET_APP12_0xEC"))
        assertFalse("APP13 must be stripped", cleanedLatin1.contains("SECRET_IPTC"))
        assertFalse("COM must be stripped", cleanedLatin1.contains("SECRET_COMMENT"))
        assertTrue("Entropy tail + EOI must survive intact", cleaned.size > entropy.size + 10)
        assertEquals(0xFF, cleaned[cleaned.size - 2].toInt() and 0xFF)
        assertEquals(0xD9, cleaned[cleaned.size - 1].toInt() and 0xFF)

        // Malformed JPEG without SOS must return false and not leave partial output
        val noSos = tempFolder.newFile("nosos.jpg").apply {
            writeBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte()) + app12 + byteArrayOf(0xFF.toByte(), 0xD9.toByte()))
        }
        val noSosOut = File(tempFolder.root, "nosos_out.jpg")
        assertFalse(engine.stripExifLossless(noSos, noSosOut, FileFormat.JPG))
        assertFalse("Partial output must be deleted when SOS missing", noSosOut.exists())

        // Same source/output path must be rejected without corrupting source
        assertFalse(engine.stripExifLossless(src, src, FileFormat.JPG))
        assertEquals(dirtyBytes.size.toLong(), src.length())
    }

    @Test
    fun `streaming motion photo separates mp4 jpg and zip across 64kb overlap boundary`() = runBlocking {
        val engine = ImagePrivacyAndLivePhotoEngine()
        // Place the real MP4 ftyp box straddling byte 65,536 to exercise the 64 KB overlapping window.
        val jpegPaddingLen = 65_530
        val app1Payload = ByteArray(jpegPaddingLen) { 0x42 }
        val validJpeg = ByteArrayOutputStream().apply {
            write(byteArrayOf(0xFF.toByte(), 0xD8.toByte()))
            val bigApp1 = jpegSegment(0xE1, app1Payload.copyOf(32_000))
            write(bigApp1)
            write(jpegSegment(0xE1, app1Payload.copyOf(32_000)))
            write(jpegSegment(0xE0, ByteArray(1_508)))
            write(byteArrayOf(0xFF.toByte(), 0xDA.toByte(), 0x00, 0x04, 0x00, 0x00))
            write(byteArrayOf(0x11, 0x22, 0x33))
            write(byteArrayOf(0xFF.toByte(), 0xD9.toByte()))
        }.toByteArray()
        assertEquals("Expected JPEG prefix to end at 65,533 so MP4 ftyp straddles 64 KB boundary", 65_533, validJpeg.size)

        val mp4Payload = ByteArray(48).apply {
            this[3] = 24
            "ftypmp42".toByteArray(Charsets.US_ASCII).copyInto(this, 4)
            "mdat".toByteArray(Charsets.US_ASCII).copyInto(this, 28)
        }
        val motionFile = tempFolder.newFile("boundary_motion.jpg").apply {
            writeBytes(validJpeg + mp4Payload)
        }

        assertEquals(
            validJpeg.size.toLong(),
            engine.findEmbeddedMp4OffsetStreaming(motionFile, motionFile.length(), isHeicSource = false)
        )

        val mp4Out = File(tempFolder.root, "out.mp4")
        engine.extractLivePhoto(motionFile, FileFormat.JPG, FileFormat.MP4, mp4Out) {}
        assertArrayEquals(mp4Payload, mp4Out.readBytes())

        val jpgOut = File(tempFolder.root, "out.jpg")
        engine.extractLivePhoto(motionFile, FileFormat.JPG, FileFormat.JPG, jpgOut) {}
        assertArrayEquals(validJpeg, jpgOut.readBytes())

        val zipOut = File(tempFolder.root, "out.zip")
        engine.extractLivePhoto(motionFile, FileFormat.JPG, FileFormat.ZIP, zipOut) {}
        ZipFile(zipOut).use { zf ->
            assertArrayEquals(validJpeg, zf.getInputStream(zf.getEntry("cover.jpg")).use { it.readBytes() })
            assertArrayEquals(mp4Payload, zf.getInputStream(zf.getEntry("motion.mp4")).use { it.readBytes() })
        }

        // Forged 0L ZipEntry.size LIVP cover bomb (> 32 MB) must be rejected by BoundedStreamReader
        val bombLivp = createZipWithForgedZeroSize(
            dest = tempFolder.newFile("bomb.livp"),
            forgedEntryName = "IMG_0001.JPG",
            realSizeBytes = 32 * 1024 * 1024 + 1024
        )
        val bombOut = File(tempFolder.root, "bomb_cover.jpg")
        try {
            engine.extractLivePhoto(bombLivp, FileFormat.LIVP, FileFormat.JPG, bombOut) {}
            fail("Expected IllegalArgumentException for forged oversized LIVP cover")
        } catch (_: IllegalArgumentException) {
            assertFalse("Partial output must be cleaned on LIVP bomb rejection", bombOut.exists())
        }
    }

    @Test
    fun `ooxml deep scrub cleans custom xml thumbnails rels and comment authors across docx xlsx pptx`() = runBlocking {
        val engine = newPrivacyEngine()
        val relsWithThumb = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>
              <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/package/2006/relationships/metadata/thumbnail" Target="docProps/thumbnail.jpeg"/>
            </Relationships>
        """.trimIndent().toByteArray(Charsets.UTF_8)
        val customXml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Properties xmlns="http://schemas.openxmlformats.org/officeDocument/2006/custom-properties" xmlns:vt="http://schemas.openxmlformats.org/officeDocument/2006/docPropsVTypes">
              <property fmtid="{D5CDD505-2E9C-101B-9397-08002B2CF9AE}" pid="2" name="Classification"><vt:lpwstr>TopSecret</vt:lpwstr></property>
            </Properties>
        """.trimIndent().toByteArray(Charsets.UTF_8)
        val wordComments = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <w:comments xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main" xmlns:mc="http://schemas.openxmlformats.org/markup-compatibility/2006" mc:Ignorable="w14 w15">
              <w:comment w:id="0" w:author="Alice Chen" w:date="2026-01-02T00:00:00Z" w:initials="AC">
                <w:p><w:r><w:t>Body mentions w:author="KEEP_TEXT"</w:t></w:r></w:p>
              </w:comment>
            </w:comments>
        """.trimIndent().toByteArray(Charsets.UTF_8)
        val wordPeople = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <w15:people xmlns:w15="http://schemas.microsoft.com/office/word/2012/wordml">
              <w15:person w15:author="Bob Lin"/>
            </w15:people>
        """.trimIndent().toByteArray(Charsets.UTF_8)
        val xlComments = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <comments xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
              <authors><author>Carol Wu</author></authors>
              <commentList><comment ref="A1" authorId="0"><text><r><t>Keep sheet comment</t></r></text></comment></commentList>
            </comments>
        """.trimIndent().toByteArray(Charsets.UTF_8)
        val pptAuthors = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <p:cmAuthorLst xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main">
              <p:cmAuthor id="0" name="Dave Kim" initials="DK" lastIdx="1" clrIdx="0"/>
            </p:cmAuthorLst>
        """.trimIndent().toByteArray(Charsets.UTF_8)

        val dirtyDocx = createZip(
            tempFolder.newFile("deep_dirty.docx"),
            mapOf(
                "[Content_Types].xml" to """<?xml version="1.0"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"/>""".toByteArray(Charsets.UTF_8),
                "_rels/.rels" to relsWithThumb,
                "docProps/custom.xml" to customXml,
                "docProps/thumbnail.jpeg" to byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2, 3),
                "word/comments.xml" to wordComments,
                "word/people.xml" to wordPeople,
                "xl/comments1.xml" to xlComments,
                "ppt/commentAuthors.xml" to pptAuthors
            )
        )

        val before = PrivacyRedactionMath.inspectOoxmlMetadata(dirtyDocx)
        assertTrue(before.any { it.key == "Custom:Classification" && it.valuePreview == "TopSecret" && it.isHighRisk })
        assertTrue(before.any { it.key == "Thumbnail" && it.valuePreview == "thumbnail.jpeg" && it.isHighRisk })
        assertTrue(before.any { it.key == "CommentAuthor" && it.valuePreview == "Alice Chen" && it.isHighRisk })
        assertTrue(before.any { it.key == "CommentAuthor" && it.valuePreview == "Bob Lin" && it.isHighRisk })
        assertTrue(before.any { it.key == "CommentAuthor" && it.valuePreview == "Carol Wu" && it.isHighRisk })
        assertTrue(before.any { it.key == "CommentAuthor" && it.valuePreview == "Dave Kim" && it.isHighRisk })
        assertTrue(before.any { it.key == "CommentInitials" && it.valuePreview == "AC" })
        assertTrue(before.any { it.key == "CommentInitials" && it.valuePreview == "DK" })

        val cleanDocx = tempFolder.newFile("deep_clean.docx")
        engine.stripOoxmlMetadataLossless(dirtyDocx, cleanDocx) {}

        ZipFile(cleanDocx).use { zf ->
            assertNull("docProps/thumbnail.jpeg must be removed", zf.getEntry("docProps/thumbnail.jpeg"))
            assertArrayEquals(
                PrivacyRedactionMath.CLEAN_OOXML_CUSTOM_XML,
                zf.getInputStream(zf.getEntry("docProps/custom.xml")).use { it.readBytes() }
            )
            val cleanRels = zf.getInputStream(zf.getEntry("_rels/.rels")).use { it.readBytes().toString(Charsets.UTF_8) }
            assertFalse("Thumbnail relationship must be removed", cleanRels.contains("docProps/thumbnail"))
            assertTrue("Document relationship must remain", cleanRels.contains("word/document.xml"))

            val cleanWordComments = zf.getInputStream(zf.getEntry("word/comments.xml")).use { it.readBytes().toString(Charsets.UTF_8) }
            assertTrue(cleanWordComments.contains("""w:author="""""))
            assertTrue(cleanWordComments.contains("""w:initials="""""))
            assertTrue("Comment body text must be preserved verbatim", cleanWordComments.contains("""Body mentions w:author="KEEP_TEXT""""))
            assertTrue("mc:Ignorable must be preserved", cleanWordComments.contains("""mc:Ignorable="w14 w15""""))
            assertFalse(cleanWordComments.contains("Alice Chen"))

            val cleanPeople = zf.getInputStream(zf.getEntry("word/people.xml")).use { it.readBytes().toString(Charsets.UTF_8) }
            assertTrue(cleanPeople.contains("""w15:author="""""))
            assertFalse(cleanPeople.contains("Bob Lin"))

            val cleanXlComments = zf.getInputStream(zf.getEntry("xl/comments1.xml")).use { it.readBytes().toString(Charsets.UTF_8) }
            assertTrue(cleanXlComments.contains("<author></author>"))
            assertTrue(cleanXlComments.contains("Keep sheet comment"))
            assertFalse(cleanXlComments.contains("Carol Wu"))

            val cleanPptAuthors = zf.getInputStream(zf.getEntry("ppt/commentAuthors.xml")).use { it.readBytes().toString(Charsets.UTF_8) }
            assertTrue(cleanPptAuthors.contains("""name="""""))
            assertTrue(cleanPptAuthors.contains("""initials="""""))
            assertFalse(cleanPptAuthors.contains("Dave Kim"))
        }

        val after = PrivacyRedactionMath.inspectOoxmlMetadata(cleanDocx)
        assertTrue("Expected zero findings after deep OOXML scrub, got $after", after.isEmpty())

        // Verify > 4 MB comment part bomb is rejected by bounded read
        val bombDocx = createZipWithForgedZeroSize(
            dest = tempFolder.newFile("comment_bomb.docx"),
            forgedEntryName = "word/comments.xml",
            realSizeBytes = PrivacyRedactionMath.MAX_OOXML_COMMENT_BYTES.toInt() + 1024
        )
        val bombOut = File(tempFolder.root, "comment_bomb_out.docx")
        try {
            engine.stripOoxmlMetadataLossless(bombDocx, bombOut) {}
            fail("Expected IllegalArgumentException for > 4 MB word/comments.xml")
        } catch (_: IllegalArgumentException) {
            assertFalse("Partial output must be deleted on comment bomb failure", bombOut.exists())
        }
    }

    @Test
    fun `clearPdfMetadataCompletely strips PieceInfo page metadata and annotation authors while keeping AcroForm`() {
        val pdfFile = tempFolder.newFile("deep_clean.pdf")
        val pieceInfoName = COSName.getPDFName("PieceInfo")
        val popupName = COSName.getPDFName("Popup")

        PDDocument(MemoryUsageSetting.setupTempFileOnly()).use { doc ->
            val page = PDPage(PDRectangle.A4)
            doc.addPage(page)

            doc.documentCatalog.cosObject.setItem(pieceInfoName, COSDictionary().apply {
                setItem(COSName.getPDFName("AppPrivate"), COSString("secret-catalog"))
            })
            page.metadata = PDMetadata(doc, ByteArrayInputStream("<x:xmpmeta/>".toByteArray(Charsets.UTF_8)))
            page.cosObject.setItem(pieceInfoName, COSDictionary().apply {
                setItem(COSName.getPDFName("AppPage"), COSString("secret-page"))
            })

            val popupAnnot = PDAnnotationPopup().apply {
                cosObject.setItem(COSName.T, COSString("PopupAuthor"))
            }
            val textAnnot = PDAnnotationText().apply {
                contents = "Visible review note"
                cosObject.setItem(COSName.T, COSString("AliceAuthor"))
                cosObject.setItem(COSName.SUBJ, COSString("SensitiveSubject"))
                cosObject.setItem(COSName.M, COSString("D:20260101120000Z"))
                setPopup(popupAnnot)
            }
            val widgetAnnot = PDAnnotationWidget().apply {
                cosObject.setItem(COSName.T, COSString("customer_email_field"))
                cosObject.setItem(COSName.SUBJ, COSString("WidgetSubj"))
                cosObject.setItem(COSName.M, COSString("D:20260101120000Z"))
            }
            page.annotations = listOf(textAnnot, popupAnnot, widgetAnnot)

            val form = PDAcroForm(doc)
            doc.documentCatalog.acroForm = form

            PrivacySecurityEngine.clearPdfMetadataCompletely(doc)

            // Verify in-memory COS structures directly on JVM (pdfbox-android's PDDocument.load
            // requires Android Context via PDFBoxResourceLoader; full save+load round-trip is tested in androidTest).
            assertNull(doc.documentCatalog.cosObject.getDictionaryObject(pieceInfoName))
            assertNotNull(
                "AcroForm must be preserved during lossless metadata scrub",
                doc.documentCatalog.cosObject.getDictionaryObject(COSName.ACRO_FORM)
            )

            val scrubbedPage = doc.getPage(0)
            assertNull(scrubbedPage.metadata)
            assertNull(scrubbedPage.cosObject.getDictionaryObject(pieceInfoName))

            val textDict = textAnnot.cosObject
            assertNull(textDict.getItem(COSName.T))
            assertNull(textDict.getItem(COSName.SUBJ))
            assertNull(textDict.getItem(COSName.M))
            assertEquals("Visible review note", textDict.getString(COSName.CONTENTS))
            val popupDict = textDict.getDictionaryObject(popupName) as? COSDictionary
            assertNotNull(popupDict)
            assertNull(popupDict?.getItem(COSName.T))

            assertNull(popupAnnot.cosObject.getItem(COSName.T))

            val widgetDict = widgetAnnot.cosObject
            assertEquals("Widget /T field name must stay intact", "customer_email_field", widgetDict.getString(COSName.T))
            assertNull(widgetDict.getItem(COSName.SUBJ))
            assertNull(widgetDict.getItem(COSName.M))
        }
    }

    @Test
    fun `tar stream rejects Long MAX_VALUE overflow and enforces 64 MB list scan limit`() = runBlocking {
        val archive = ArchiveConverter()

        // 1. Base-256 Long.MAX_VALUE header must be rejected cleanly (never overflow size + padBytes)
        val maxLongBase256 = byteArrayOf(
            0x80.toByte(), 0, 0, 0,
            0x7F, 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(),
            0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte()
        )
        val overflowTar = buildTarHeader("huge.bin", 0L, '0', base256Size = maxLongBase256) + ByteArray(1024)
        try {
            archive.readTarStream(ByteArrayInputStream(overflowTar)) { _, _, _ -> }
            fail("Expected IllegalArgumentException for Long.MAX_VALUE TAR entry")
        } catch (_: IllegalArgumentException) {
            // expected
        }

        // 2. PAX size=Long.MAX_VALUE must also be rejected cleanly
        val paxBody = "25 size=9223372036854775807\n".toByteArray(Charsets.UTF_8)
        val paxBodyPadded = paxBody + ByteArray((512 - paxBody.size % 512) % 512)
        val paxTar = buildTarHeader("PaxHeaders/x", paxBody.size.toLong(), 'x') +
            paxBodyPadded +
            buildTarHeader("evil.bin", 0L, '0') +
            ByteArray(1024)
        try {
            archive.readTarStream(ByteArrayInputStream(paxTar)) { _, _, _ -> }
            fail("Expected IllegalArgumentException for PAX Long.MAX_VALUE size")
        } catch (_: IllegalArgumentException) {
            // expected
        }

        // 3. listArchiveEntries stops scanning TAR payload beyond 64 MB cap (CPU DoS protection)
        val fortyMb = 40L * 1024L * 1024L
        val thirtyMb = 30L * 1024L * 1024L
        val tarBombHeaderStream = ByteArrayOutputStream().apply {
            write(buildTarHeader("part1.bin", fortyMb, '0'))
        }.toByteArray()
        // Provide a virtual TAR stream with part1 (40 MB zeros) + part2 (30 MB zeros) + part3 (unreachable)
        val secondHeader = buildTarHeader("part2.bin", thirtyMb, '0')
        val thirdHeader = buildTarHeader("part3_unreachable.bin", 512L, '0')
        val trailer = ByteArray(1024)
        var cursor = 0L
        val part1PayloadEnd = 512L + fortyMb
        val part2HeaderEnd = part1PayloadEnd + 512L
        val part2PayloadEnd = part2HeaderEnd + thirtyMb
        val part3HeaderEnd = part2PayloadEnd + 512L
        val totalLen = part3HeaderEnd + 512L + trailer.size

        val virtualTarStream = object : FilterInputStream(ByteArrayInputStream(ByteArray(0))) {
            override fun read(): Int {
                val b = ByteArray(1)
                val n = read(b, 0, 1)
                return if (n <= 0) -1 else (b[0].toInt() and 0xFF)
            }

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (cursor >= totalLen) return -1
                val src: ByteArray?
                val rel: Int
                val avail: Long
                when {
                    cursor < 512L -> {
                        src = tarBombHeaderStream; rel = cursor.toInt(); avail = 512L - cursor
                    }
                    cursor < part1PayloadEnd -> {
                        src = null; rel = 0; avail = part1PayloadEnd - cursor
                    }
                    cursor < part2HeaderEnd -> {
                        src = secondHeader; rel = (cursor - part1PayloadEnd).toInt(); avail = part2HeaderEnd - cursor
                    }
                    cursor < part2PayloadEnd -> {
                        src = null; rel = 0; avail = part2PayloadEnd - cursor
                    }
                    cursor < part3HeaderEnd -> {
                        src = thirdHeader; rel = (cursor - part2PayloadEnd).toInt(); avail = part3HeaderEnd - cursor
                    }
                    else -> {
                        src = null; rel = 0; avail = totalLen - cursor
                    }
                }
                val count = minOf(len.toLong(), avail).toInt()
                if (src != null) {
                    src.copyInto(b, off, rel, rel + count)
                } else {
                    b.fill(0, off, off + count)
                }
                cursor += count.toLong()
                return count
            }
        }

        val listed = ArrayList<String>()
        archive.readTarStream(
            input = virtualTarStream,
            maxTotalSkippedBytes = 64L * 1024L * 1024L
        ) { name, _, _ ->
            listed += name
        }
        assertEquals(listOf("part1.bin", "part2.bin"), listed)
        assertTrue("Stream must stop before reading part2/part3 payload, cursor=$cursor", cursor <= part2HeaderEnd + 1024L)
    }

    @Test
    fun `offline backup header validation rejects duplicate manifest and signature entries`() {
        // Valid manifest + unique signature
        OfflineBackupEngine.validateBackupHeaders(
            listOf("manifest.json" to 1024L, "signatures/sig_1.png" to 2048L)
        )

        // Exact duplicate manifest.json
        try {
            OfflineBackupEngine.validateBackupHeaders(
                listOf("manifest.json" to 100L, "manifest.json" to 200L)
            )
            fail("Expected IllegalArgumentException for duplicate manifest.json")
        } catch (_: IllegalArgumentException) {
            // expected
        }

        // Case-insensitive duplicate signature entry
        try {
            OfflineBackupEngine.validateBackupHeaders(
                listOf("manifest.json" to 100L, "signatures/Sig_1.png" to 500L, "signatures/sig_1.png" to 600L)
            )
            fail("Expected IllegalArgumentException for case-insensitive duplicate signature entry")
        } catch (_: IllegalArgumentException) {
            // expected
        }

        // Missing manifest.json
        try {
            OfflineBackupEngine.validateBackupHeaders(listOf("signatures/sig_1.png" to 500L))
            fail("Expected IllegalArgumentException when manifest.json missing")
        } catch (_: IllegalArgumentException) {
            // expected
        }

        // Excessive directory spam header count
        try {
            OfflineBackupEngine.validateBackupHeaders(
                entries = listOf("manifest.json" to 100L),
                rawHeaderCount = 30
            )
            fail("Expected IllegalArgumentException for oversized raw header count")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }

    @Test
    fun `escapeSubtitleFilterPath escapes commas and semicolons and webm plans use rotate zero`() {
        val converter = MediaConverter()
        val toolbox = VideoToolbox(converter)
        val escaped = toolbox.escapeSubtitleFilterPath("/tmp/dir,1;2/it's [sub]:a\\b.srt")
        assertEquals("/tmp/dir\\,1\\;2/it\\'s \\[sub\\]\\:a\\\\b.srt", escaped)

        val webmPlans = converter.buildPlans(
            source = File(tempFolder.root, "in.mp4"),
            sourceFormat = FileFormat.MP4,
            targetFormat = FileFormat.WEBM,
            quality = QualityPreset.RECOMMENDED,
            output = File(tempFolder.root, "out.webm")
        )
        assertTrue(webmPlans.isNotEmpty())
        for (plan in webmPlans) {
            val rotIdx = plan.args.indexOf("-metadata:s:v:0")
            assertTrue("Plan ${plan.label} must include -metadata:s:v:0 rotate=0", rotIdx >= 0 && rotIdx + 1 < plan.args.size)
            assertEquals("rotate=0", plan.args[rotIdx + 1])
        }
    }
}
