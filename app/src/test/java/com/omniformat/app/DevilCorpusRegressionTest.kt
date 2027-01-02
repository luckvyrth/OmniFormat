package com.omniformat.app

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.test.core.app.ApplicationProvider
import com.omniformat.app.data.engine.DocumentConverter
import com.omniformat.app.data.engine.DocxDocumentEngine
import com.omniformat.app.data.engine.EmailArchiveDocumentEngine
import com.omniformat.app.data.engine.LegacyPptParser
import com.omniformat.app.data.engine.OfficeDocumentEngine
import com.omniformat.app.data.engine.Ole2CompoundFile
import com.omniformat.app.data.engine.PptxDocumentEngine
import com.omniformat.app.data.engine.PrivacySecurityEngine
import com.omniformat.app.data.engine.SpecializedDocSupport
import com.omniformat.app.data.io.UriCacheRepository
import com.omniformat.app.domain.model.ConversionError
import com.omniformat.app.domain.model.ConversionException
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.OutputNameTemplate
import com.omniformat.app.domain.model.QualityPreset
import com.omniformat.app.domain.routing.FormatRouter
import com.omniformat.app.domain.routing.RoutePlanner
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.shadows.ShadowStatFs
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Stage 6B "Devil Corpus" regression suite covering OOM/DoS, media metadata scrub safety,
 * MIME/OOXML budgets, HTML sanitization bypasses, spoofed SAF sizes, routing, and templates.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@ConscryptMode(ConscryptMode.Mode.OFF)
class DevilCorpusRegressionTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun newNullContext() = object : ContextWrapper(null) {}

    private fun newDocumentConverter() = DocumentConverter(newNullContext())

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

    // --------------------------------------------------------- P0-1: OLE2 1 GiB chain OOM cap

    @Test
    fun p0_1_ole2ReadStreamCapsAllocationToFileSize() {
        val sectorSize = 4096
        val numFatSectors = 256
        val difatSectorId = 109
        val dirSectorId = 257
        val totalSectors = 258
        val oleBytes = ByteArray((totalSectors + 1) * sectorSize)
        val buf = ByteBuffer.wrap(oleBytes).order(ByteOrder.LITTLE_ENDIAN)

        // OLE2 magic
        val magic = byteArrayOf(
            0xD0.toByte(), 0xCF.toByte(), 0x11.toByte(), 0xE0.toByte(),
            0xA1.toByte(), 0xB1.toByte(), 0x1A.toByte(), 0xE1.toByte()
        )
        magic.copyInto(oleBytes, 0)
        buf.putShort(0x1E, 12) // sectorShift -> 4096
        buf.putShort(0x20, 6) // miniSectorShift -> 64
        buf.putInt(0x30, dirSectorId)
        buf.putInt(0x38, 4096) // miniStreamCutoff
        buf.putInt(0x3C, -2) // no miniFAT
        buf.putInt(0x44, difatSectorId)
        buf.putInt(0x48, 1) // 1 DIFAT sector

        val fatIds = ArrayList<Int>(numFatSectors)
        for (i in 0 until 109) {
            buf.putInt(0x4C + i * 4, i)
            fatIds += i
        }
        val difatOff = (difatSectorId + 1) * sectorSize
        val entriesPerDifat = (sectorSize / 4) - 1
        for (i in 0 until entriesPerDifat) {
            val sect = if (fatIds.size < numFatSectors) {
                val id = 110 + i
                fatIds += id
                id
            } else {
                -1
            }
            buf.putInt(difatOff + i * 4, sect)
        }
        buf.putInt(difatOff + entriesPerDifat * 4, -2)

        // Build a 262,144-sector FAT chain pointing mostly beyond EOF
        val perSect = sectorSize / 4
        var globalIdx = 0
        for (fatSectId in fatIds) {
            val off = (fatSectId + 1) * sectorSize
            for (j in 0 until perSect) {
                val next = if (globalIdx == dirSectorId) {
                    -2
                } else if (globalIdx + 1 < numFatSectors * perSect) {
                    globalIdx + 1
                } else {
                    -2
                }
                buf.putInt(off + j * 4, next)
                globalIdx++
            }
        }
        // Keep directory chain length to 1 sector
        val dirFatSect = fatIds[dirSectorId / perSect]
        val dirFatSlot = dirSectorId % perSect
        buf.putInt((dirFatSect + 1) * sectorSize + dirFatSlot * 4, -2)

        // Write Root Entry (index 0) and Evil stream (index 1) claiming 1 GiB
        val dirOff = (dirSectorId + 1) * sectorSize
        writeDirEntry(oleBytes, buf, dirOff, "Root Entry", type = 5, startSector = -2, size = 0L)
        writeDirEntry(oleBytes, buf, dirOff + 128, "Evil", type = 2, startSector = 0, size = 1_073_741_824L)

        val container = Ole2CompoundFile.open(oleBytes)
        assertNotNull("Expected valid OLE2 container handle", container)
        val evil = container!!.readStream("Evil")
        assertNotNull(evil)
        assertTrue(
            "Stream read must be capped to fileBytes.size (${oleBytes.size}), got ${evil!!.size}",
            evil.size <= oleBytes.size
        )
    }

    private fun writeDirEntry(
        bytes: ByteArray,
        buf: ByteBuffer,
        offset: Int,
        name: String,
        type: Int,
        startSector: Int,
        size: Long
    ) {
        val nameBytes = (name + "\u0000").toByteArray(Charsets.UTF_16LE)
        nameBytes.copyInto(bytes, offset)
        buf.putShort(offset + 0x40, nameBytes.size.toShort())
        bytes[offset + 0x42] = type.toByte()
        buf.putInt(offset + 0x74, startSector)
        buf.putInt(offset + 0x78, (size and 0xFFFF_FFFFL).toInt())
        buf.putInt(offset + 0x7C, ((size ushr 32) and 0xFFFF_FFFFL).toInt())
    }

    // --------------------------------------------------------- P0-2: PDF redaction render downsampling & 16 MP cap

    @Test
    fun p0_2_redactionRenderSizeAllowsDownsamplingAndCaps16Megapixels() {
        val (hugeW, hugeH) = PrivacySecurityEngine.computeSafeRedactionRenderSize(
            pageWidth = 100_000,
            pageHeight = 100_000,
            maxSide = 2200
        )
        assertTrue("Expected downsampled width < 100000, got $hugeW", hugeW <= 4000)
        assertTrue("Expected downsampled height < 100000, got $hugeH", hugeH <= 4000)
        assertTrue(
            "Expected total pixels <= 16M, got ${hugeW.toLong() * hugeH.toLong()}",
            hugeW.toLong() * hugeH.toLong() <= 16_000_000L
        )

        val (wideW, wideH) = PrivacySecurityEngine.computeSafeRedactionRenderSize(
            pageWidth = 500_000_000,
            pageHeight = 1,
            maxSide = 2200
        )
        assertTrue(
            "Extreme banner must still satisfy 16M pixel cap, got ${wideW.toLong() * wideH.toLong()}",
            wideW.toLong() * wideH.toLong() <= 16_000_000L
        )

        val (normW, normH) = PrivacySecurityEngine.computeSafeRedactionRenderSize(
            pageWidth = 600,
            pageHeight = 800,
            maxSide = 2200
        )
        assertEquals(1650, normW)
        assertEquals(2200, normH)
    }

    // --------------------------------------------------------- P0-3: PPT container depth guard

    @Test
    fun p0_3_legacyPptParserStopsDeeplyNestedContainersWithoutStackOverflow() {
        val depth = 20_000
        val stream = ByteArray(depth * 8 + 16)
        val buf = ByteBuffer.wrap(stream).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until depth) {
            val pos = i * 8
            val remaining = stream.size - (pos + 8)
            buf.putShort(pos, 0x000F) // version = 0xF => container
            buf.putShort(pos + 2, 0x03EE) // Slide container
            buf.putInt(pos + 4, remaining)
        }
        // Should return cleanly without StackOverflowError
        val slides = LegacyPptParser.parsePowerPointDocumentStream(stream)
        assertTrue("Expected empty or bounded slide extraction", slides.size <= 1)
    }

    // --------------------------------------------------------- P0-4: Video metadata scrub must never drop video track

    @Test
    fun p0_4_mediaMetadataScrubAudioOnlyFallbackRestrictedStrictlyToAudio() = runBlocking {
        val srcVideo = tempFolder.newFile("clip.mp4").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val dstVideo = tempFolder.newFile("clip_out.mp4")
        val videoCalls = mutableListOf<List<String>>()
        try {
            PrivacySecurityEngine.runMediaMetadataStripWithFallback(
                sourceFile = srcVideo,
                sourceFormat = FileFormat.MP4,
                outputFile = dstVideo,
                extraFlags = listOf("-movflags", "+faststart"),
                execute = { args ->
                    videoCalls += args
                    PrivacySecurityEngine.Companion.MetadataStripOutcome.FAILED
                }
            )
            fail("Expected ConversionException(CodecFailure) for failed video metadata strip")
        } catch (e: ConversionException) {
            assertTrue("Expected CodecFailure, got ${e.error}", e.error is ConversionError.CodecFailure)
        }
        assertEquals("Video failure must NOT invoke -vn -map 0:a fallback", 1, videoCalls.size)
        assertFalse(videoCalls.first().contains("-vn"))

        val srcAudio = tempFolder.newFile("track.mp3").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val dstAudio = tempFolder.newFile("track_out.mp3")
        val audioCalls = mutableListOf<List<String>>()
        PrivacySecurityEngine.runMediaMetadataStripWithFallback(
            sourceFile = srcAudio,
            sourceFormat = FileFormat.MP3,
            outputFile = dstAudio,
            extraFlags = listOf("-write_id3v1", "0", "-id3v2_version", "0"),
            execute = { args ->
                audioCalls += args
                if (audioCalls.size == 1) {
                    PrivacySecurityEngine.Companion.MetadataStripOutcome.FAILED
                } else {
                    PrivacySecurityEngine.Companion.MetadataStripOutcome.SUCCESS
                }
            }
        )
        assertEquals("Audio failure must retry with -vn -map 0:a fallback", 2, audioCalls.size)
        assertTrue(audioCalls[1].contains("-vn"))
        assertTrue(audioCalls[1].contains("0:a"))
    }

    // --------------------------------------------------------- P1: Email MIME depth, boundary & 32 MB inline cap

    @Test
    fun p1_emailArchiveEnforcesMimeDepthLimitAndInlineImage32MbBudget() = runBlocking {
        val docConverter = newDocumentConverter()
        val office = OfficeDocumentEngine(docConverter)
        val engine = EmailArchiveDocumentEngine(docConverter, office)

        // 1. Deeply nested multipart (200 levels) must not throw StackOverflowError
        val levels = 200
        val nested = buildString {
            for (i in 0 until levels) {
                append("""Content-Type: multipart/mixed; boundary="B$i"""").append('\r').append('\n').append('\r').append('\n').append("--B$i").append('\r').append('\n')
            }
            append("Content-Type: text/plain; charset=UTF-8\r\n\r\nDeepLeaf")
            for (i in levels - 1 downTo 0) {
                append("\r\n--B$i--")
            }
        }
        val nestedEml = tempFolder.newFile("deep.eml").apply { writeText(nested, Charsets.ISO_8859_1) }
        val txtOut = tempFolder.newFile("deep.txt")
        engine.convertMimeContainer(
            sourceFile = nestedEml,
            sourceFormat = FileFormat.EML,
            targetFormat = FileFormat.TXT,
            quality = QualityPreset.RECOMMENDED,
            outputFile = txtOut,
            baseTitle = "deep"
        ) {}
        assertTrue("Output file must be written without crashing", txtOut.exists())

        // 2. Three 11 MB inline PNG images (33 MB raw > 32 MB cap; ~44 MB base64 < 48 MB EML file cap)
        val elevenMbBytes = ByteArray(11 * 1024 * 1024) { 0x41 }
        elevenMbBytes[0] = 0x89.toByte()
        elevenMbBytes[1] = 0x50
        elevenMbBytes[2] = 0x4E
        elevenMbBytes[3] = 0x47
        val elevenMbB64 = Base64.getEncoder().encodeToString(elevenMbBytes)
        val multiInlineEml = tempFolder.newFile("multi_inline.eml").apply {
            bufferedWriter(Charsets.ISO_8859_1).use { w ->
                val crlf = "${'\r'}${'\n'}"
                w.write("""Subject: Big Inline${crlf}MIME-Version: 1.0${crlf}Content-Type: multipart/related; boundary="IMG"$crlf$crlf""")
                w.write("""--IMG${crlf}Content-Type: text/html; charset=UTF-8$crlf$crlf""")
                w.write("""<html><body><img src="cid:i1"/><img src="cid:i2"/><img src="cid:i3"/></body></html>$crlf""")
                for (n in 1..3) {
                    w.write("""--IMG${crlf}Content-Type: image/png${crlf}Content-ID: <i$n>${crlf}Content-Transfer-Encoding: base64$crlf$crlf""")
                    w.write(elevenMbB64)
                    w.write(crlf)
                }
                w.write("--IMG--$crlf")
            }
        }
        val htmlOut = tempFolder.newFile("multi_inline.html")
        engine.convertMimeContainer(
            sourceFile = multiInlineEml,
            sourceFormat = FileFormat.EML,
            targetFormat = FileFormat.HTML,
            quality = QualityPreset.RECOMMENDED,
            outputFile = htmlOut,
            baseTitle = "multi_inline"
        ) {}
        val htmlText = htmlOut.readText(Charsets.UTF_8)
        val inlinedCount = Regex("data:image/png;base64,").findAll(htmlText).count()
        assertEquals("Only 2 of 3 11 MB inline images (22 MB <= 32 MB) may be inlined", 2, inlinedCount)
        assertTrue("3rd cid reference must remain un-inlined", htmlText.contains("cid:i3"))
    }

    // --------------------------------------------------------- P1: CBZ sample size + DOCX/PPTX 48 MB budget

    @Test
    fun p1_cbzSampleSizeUsesBoundedDecoderAndDocxPptxEnforce48MbTotalImageBudget() {
        // 1. Extreme aspect-ratio CBZ page (30,000 x 1,100) must be downsampled, not left at sample=1
        val sample = SpecializedDocSupport.computeInSampleSize(30_000, 1_100, 1_200, 1_200)
        assertTrue("Expected downsampling >= 32 for 30000x1100, got $sample", sample >= 32)
        val scaledW = (30_000L + sample - 1L) / sample
        val scaledH = (1_100L + sample - 1L) / sample
        assertTrue(scaledW <= 1_200L && scaledH <= 1_200L)
        assertTrue(scaledW * scaledH <= 16_000_000L)

        val docConverter = newDocumentConverter()
        val imgBytes = ByteArray(12 * 1024 * 1024) { 0x11 }
        imgBytes[0] = 0x89.toByte()
        imgBytes[1] = 0x50
        imgBytes[2] = 0x4E
        imgBytes[3] = 0x47

        // 2. DOCX with 5 x 12 MB images (60 MB > 48 MB) must cap total retained image bytes <= 48 MB
        val docxEntries = linkedMapOf<String, ByteArray>()
        val docxBody = buildString {
            for (i in 1..5) {
                append("""<w:p><w:r><w:drawing><a:blip r:embed="rId$i"/></w:drawing></w:r></w:p>""")
            }
        }
        docxEntries["word/document.xml"] = (
            """<?xml version="1.0" encoding="UTF-8"?>""" +
                """<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main" """ +
                """xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" """ +
                """xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">""" +
                """<w:body>$docxBody</w:body></w:document>"""
            ).toByteArray(Charsets.UTF_8)
        val docxRels = buildString {
            append("""<?xml version="1.0" encoding="UTF-8"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">""")
            for (i in 1..5) {
                append("""<Relationship Id="rId$i" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/image" Target="media/img$i.png"/>""")
            }
            append("""</Relationships>""")
        }
        docxEntries["word/_rels/document.xml.rels"] = docxRels.toByteArray(Charsets.UTF_8)
        for (i in 1..5) {
            docxEntries["word/media/img$i.png"] = imgBytes
        }
        val docxFile = createZip(tempFolder.newFile("big_images.docx"), docxEntries)
        val docxBlocks = DocxDocumentEngine(docConverter).parseDocxBlocks(docxFile)
        val docxTotalImgBytes = docxBlocks.mapNotNull { it.imageBytes?.size?.toLong() }.sum()
        assertTrue(
            "DOCX total retained image bytes must be <= 48 MB, got $docxTotalImgBytes",
            docxTotalImgBytes <= 48L * 1024L * 1024L
        )
        assertEquals("Expected 4 of 5 12 MB DOCX images retained", 4, docxBlocks.count { it.imageBytes != null })

        // 3. PPTX with 5 x 12 MB images across 5 slides (60 MB > 48 MB) must cap total <= 48 MB
        val pptxEntries = linkedMapOf<String, ByteArray>()
        val presRels = buildString {
            append("""<?xml version="1.0" encoding="UTF-8"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">""")
            for (i in 1..5) {
                append("""<Relationship Id="rId$i" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide" Target="slides/slide$i.xml"/>""")
            }
            append("""</Relationships>""")
        }
        pptxEntries["ppt/_rels/presentation.xml.rels"] = presRels.toByteArray(Charsets.UTF_8)
        pptxEntries["ppt/presentation.xml"] = (
            """<?xml version="1.0" encoding="UTF-8"?>""" +
                """<p:presentation xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main" """ +
                """xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><p:sldIdLst>""" +
                (1..5).joinToString("") { """<p:sldId id="${255 + it}" r:id="rId$it"/>""" } +
                """</p:sldIdLst></p:presentation>"""
            ).toByteArray(Charsets.UTF_8)
        for (i in 1..5) {
            pptxEntries["ppt/slides/slide$i.xml"] = (
                """<?xml version="1.0" encoding="UTF-8"?>""" +
                    """<p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main" """ +
                    """xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" """ +
                    """xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">""" +
                    """<p:cSld><p:spTree><p:pic><p:blipFill><a:blip r:embed="rId1"/></p:blipFill></p:pic></p:spTree></p:cSld></p:sld>"""
                ).toByteArray(Charsets.UTF_8)
            pptxEntries["ppt/slides/_rels/slide$i.xml.rels"] = (
                """<?xml version="1.0" encoding="UTF-8"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">""" +
                    """<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/image" Target="../media/img$i.png"/>""" +
                    """</Relationships>"""
                ).toByteArray(Charsets.UTF_8)
            pptxEntries["ppt/media/img$i.png"] = imgBytes
        }
        val pptxFile = createZip(tempFolder.newFile("big_images.pptx"), pptxEntries)
        val docxEngine = DocxDocumentEngine(docConverter)
        val slides = PptxDocumentEngine(docConverter, docxEngine).parsePptxSlides(pptxFile, includeImages = true)
        val pptxTotalImgBytes = slides.flatMap { it.images }.sumOf { it.first.size.toLong() }
        assertTrue(
            "PPTX total retained image bytes must be <= 48 MB, got $pptxTotalImgBytes",
            pptxTotalImgBytes <= 48L * 1024L * 1024L
        )
        assertEquals("Expected 4 of 5 12 MB PPTX images retained", 4, slides.sumOf { it.images.size })
    }

    // --------------------------------------------------------- P1: HTML sanitizer bypasses

    @Test
    fun p1_sanitizeUntrustedHtmlBlocksNoSpaceEventAttrsDoubleEncodedEntitiesAndDeepNesting() {
        val noSpaceEvent = """<img title="x"onerror="alert(1)"><img title='x'onclick=alert(2)>"""
        val cleanNoSpace = DocumentConverter.sanitizeUntrustedHtml(noSpaceEvent)
        assertFalse("Must strip onerror without preceding whitespace: $cleanNoSpace", cleanNoSpace.contains("onerror", ignoreCase = true))
        assertFalse("Must strip onclick without preceding whitespace: $cleanNoSpace", cleanNoSpace.contains("onclick", ignoreCase = true))

        val doubleEncoded = """<a href="java&amp;Tab;script&amp;colon;alert(1)">a</a>""" +
            """<a href="java&amp;NewLine;script&amp;COLON;alert(2)">b</a>""" +
            """<a href="&#x0000006a;avascript&colon;alert(3)">c</a>""" +
            """<div style="background:url(java&amp;tab;script&amp;colon;alert(4))">d</div>"""
        val cleanEncoded = DocumentConverter.sanitizeUntrustedHtml(doubleEncoded)
        assertFalse("Must block double-encoded javascript URLs: $cleanEncoded", cleanEncoded.contains("alert(", ignoreCase = true))

        val nested = "<scr".repeat(10) + "<script>" + "ipt>".repeat(10) + "alert(9)</script>"
        val cleanNested = DocumentConverter.sanitizeUntrustedHtml(nested)
        assertFalse("Must strip deeply nested script tag: $cleanNested", cleanNested.contains("<script", ignoreCase = true))
    }

    // --------------------------------------------------------- P1: UriCacheRepository spoofed reportedSize

    @Test
    fun p1_uriCacheRepositoryUsesCopiedBytesInsteadOfSpoofedReportedSize() = runBlocking {
        val context: Context = ApplicationProvider.getApplicationContext()
        val stagingDir = File(context.cacheDir, "import_staging").apply { mkdirs() }
        // Register ample free space (512K * 512B = 256 MB) so StatFs storage check permits staging
        ShadowStatFs.registerStats(context.cacheDir.path, 512_000, 512_000, 512_000)
        ShadowStatFs.registerStats(stagingDir.path, 512_000, 512_000, 512_000)
        val authority = "com.omniformat.test.spoofedsaf"
        val realFile = tempFolder.newFile("real_payload.txt").apply {
            writeBytes(ByteArray(4096) { 'A'.code.toByte() })
        }
        val info = ProviderInfo().apply {
            this.authority = authority
            exported = false
        }
        SpoofedSizeTestProvider.payloadFile = realFile
        Robolectric.buildContentProvider(SpoofedSizeTestProvider::class.java).create(info)

        val repo = UriCacheRepository(context)
        val uri = Uri.parse("content://$authority/real_payload.txt")
        val result = repo.stageUris(listOf(uri))
        assertEquals("Expected 1 imported file, unsupported=${result.unsupportedNames}", 1, result.imported.size)
        val item = result.imported.first()
        assertEquals(
            "Imported sizeBytes must equal real copiedBytes (4096), not spoofed reportedSize (1)",
            4096L,
            item.sizeBytes
        )

        // Folder import budget must also accumulate real copiedBytes (4096), not spoofed reportedSize (1)
        val treeUri = DocumentsContract.buildTreeDocumentUri(authority, "root")
        val folderResult = repo.stageFolderTreeWithBudget(treeUri, maxFolderBytes = 5000L)
        assertEquals(
            "Second 4096-byte file must be rejected once real copiedBytes (4096) consumes budget (5000); imported=${folderResult.imported.size}",
            1,
            folderResult.imported.size
        )
        assertEquals(4096L, folderResult.imported.first().sizeBytes)
        assertEquals(1, folderResult.unsupportedNames.size)
    }

    class SpoofedSizeTestProvider : ContentProvider() {
        override fun onCreate(): Boolean = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?
        ): Cursor {
            val cols = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
            return MatrixCursor(cols).apply {
                val isChildrenQuery = uri.pathSegments.contains("children")
                val entries = if (isChildrenQuery) {
                    listOf("doc_1" to "a.txt", "doc_2" to "b.txt")
                } else {
                    listOf("doc_1" to "real_payload.txt")
                }
                for ((docId, name) in entries) {
                    val row = cols.map { col ->
                        when (col) {
                            OpenableColumns.DISPLAY_NAME,
                            DocumentsContract.Document.COLUMN_DISPLAY_NAME -> name
                            OpenableColumns.SIZE,
                            DocumentsContract.Document.COLUMN_SIZE -> 1L // spoofed tiny size
                            DocumentsContract.Document.COLUMN_DOCUMENT_ID -> docId
                            DocumentsContract.Document.COLUMN_MIME_TYPE -> "text/plain"
                            else -> null
                        }
                    }
                    addRow(row)
                }
            }
        }

        override fun getType(uri: Uri): String = "text/plain"

        override fun insert(uri: Uri, values: ContentValues?): Uri? = null

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

        override fun update(
            uri: Uri,
            values: ContentValues?,
            selection: String?,
            selectionArgs: Array<out String>?
        ): Int = 0

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            val file = payloadFile ?: throw FileNotFoundException("No payload")
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        }

        companion object {
            var payloadFile: File? = null
        }
    }

    // --------------------------------------------------------- P1: RoutePlanner & OutputNameTemplate

    @Test
    fun p1_routePlannerAndOutputNameTemplateFixes() {
        // 1. multiHopTargetsFor(source, maxHops <= 1) returns empty list
        assertTrue(RoutePlanner.multiHopTargetsFor(FileFormat.DOCX, maxHops = 1).isEmpty())
        assertTrue(RoutePlanner.multiHopTargetsFor(FileFormat.ODT, maxHops = 0).isEmpty())
        assertTrue(RoutePlanner.multiHopTargetsFor(FileFormat.VCF, maxHops = -1).isEmpty())

        // 2. Cross-domain XLSX/ODS/ICS -> CSV -> VCF must be blocked
        assertTrue(RoutePlanner.findRoute(FileFormat.XLSX, FileFormat.VCF).isEmpty())
        assertTrue(RoutePlanner.findRoute(FileFormat.ODS, FileFormat.VCF).isEmpty())
        assertTrue(RoutePlanner.findRoute(FileFormat.ICS, FileFormat.VCF).isEmpty())
        assertFalse(FileFormat.VCF in FormatRouter.targetsFor(FileFormat.XLSX))
        assertFalse(FileFormat.VCF in FormatRouter.targetsFor(FileFormat.ODS))
        assertFalse(FileFormat.VCF in FormatRouter.targetsFor(FileFormat.ICS))

        // Valid routes remain intact
        assertEquals(listOf(FileFormat.VCF, FileFormat.CSV, FileFormat.XLSX), RoutePlanner.findRoute(FileFormat.VCF, FileFormat.XLSX))
        assertEquals(listOf(FileFormat.ICS, FileFormat.CSV, FileFormat.XLSX), RoutePlanner.findRoute(FileFormat.ICS, FileFormat.XLSX))
        assertEquals(listOf(FileFormat.ODS, FileFormat.CSV, FileFormat.YAML), RoutePlanner.findRoute(FileFormat.ODS, FileFormat.YAML))

        // 3. OutputNameTemplate single-pass substitution prevents double injection when filename contains tokens
        val resolved = OutputNameTemplate.resolveBaseName(
            templateOrCustomName = "{name}_{index}_{date}_{ext}",
            originalDisplayName = "evil_{index}_{date}_{ext}.pdf",
            targetFormat = FileFormat.DOCX,
            indexOneBased = 3,
            totalCount = 10,
            dateStamp = "20270102"
        )
        assertEquals("evil_{index}_{date}_{ext}_03_20270102_docx", resolved)
    }
}
