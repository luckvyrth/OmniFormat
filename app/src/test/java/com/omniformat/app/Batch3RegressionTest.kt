package com.omniformat.app

import android.content.ContextWrapper
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.omniformat.app.data.engine.DataCodecSupport
import com.omniformat.app.data.engine.DocumentConverter
import com.omniformat.app.data.engine.ImagePrivacyAndLivePhotoEngine
import com.omniformat.app.data.engine.OfficeDocumentEngine
import com.omniformat.app.data.engine.Ole2CompoundFile
import com.omniformat.app.data.engine.SpecializedDocumentEngine
import com.omniformat.app.data.io.FormatSniffer
import com.omniformat.app.data.preferences.UserPreferencesRepository
import com.omniformat.app.domain.model.AppLanguage
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.QualityPreset
import com.omniformat.app.domain.model.ToolWorkspaceId
import com.omniformat.app.domain.model.spec
import com.omniformat.app.ui.theme.ensureAccessiblePrimary
import com.omniformat.app.ui.theme.stringsForLanguage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class Batch3RegressionTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `B-14 duplicate filenames across subdirectories deduplicate cleanly in EPUB CBZ LIVP DOCX to ZIP`() = runBlocking {
        val docConverter = DocumentConverter(object : ContextWrapper(null) {})
        val office = OfficeDocumentEngine(docConverter)
        val specialized = SpecializedDocumentEngine(docConverter, office)
        val liveEngine = ImagePrivacyAndLivePhotoEngine()

        // 1. EPUB -> ZIP with duplicate image names in two folders
        val epub = File(tmp.root, "dup.epub")
        ZipOutputStream(epub.outputStream()).use { zos ->
            zos.putNextEntry(ZipEntry("mimetype"))
            zos.write("application/epub+zip".toByteArray())
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("OEBPS/ch1/cover.png"))
            zos.write(byteArrayOf(1, 2, 3))
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("OEBPS/ch2/COVER.png"))
            zos.write(byteArrayOf(4, 5, 6))
            zos.closeEntry()
        }
        val epubZip = File(tmp.root, "dup_epub.zip")
        specialized.convert(epub, FileFormat.EPUB, FileFormat.ZIP, QualityPreset.RECOMMENDED, epubZip, "dup") {}
        ZipFile(epubZip).use { zf ->
            val names = zf.entries().toList().map { it.name }
            assertEquals("Expected 2 deduplicated images in EPUB->ZIP, got: $names", 2, names.size)
            assertEquals(2, names.map { it.lowercase() }.toSet().size)
        }

        // 2. CBZ -> ZIP with duplicate page names in nested chapter dirs
        val cbz = File(tmp.root, "dup.cbz")
        ZipOutputStream(cbz.outputStream()).use { zos ->
            zos.putNextEntry(ZipEntry("vol1/01.jpg"))
            zos.write(byteArrayOf(1, 2))
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("vol2/01.jpg"))
            zos.write(byteArrayOf(3, 4))
            zos.closeEntry()
        }
        val cbzZip = File(tmp.root, "dup_cbz.zip")
        specialized.convert(cbz, FileFormat.CBZ, FileFormat.ZIP, QualityPreset.RECOMMENDED, cbzZip, "dup") {}
        ZipFile(cbzZip).use { zf ->
            val names = zf.entries().toList().map { it.name }
            assertEquals(2, names.size)
            assertTrue("Expected deduped _2 entry, got: $names", names.any { it.contains("_2") })
        }

        // 3. LIVP -> ZIP with identically named entries in different dirs
        val livp = File(tmp.root, "dup.livp")
        ZipOutputStream(livp.outputStream()).use { zos ->
            zos.putNextEntry(ZipEntry("a/media.jpg"))
            zos.write(byteArrayOf(7, 8))
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("b/media.mov"))
            zos.write(byteArrayOf(9, 10))
            zos.closeEntry()
        }
        val livpZip = File(tmp.root, "dup_livp.zip")
        liveEngine.extractLivePhoto(livp, FileFormat.LIVP, FileFormat.ZIP, livpZip) {}
        ZipFile(livpZip).use { zf ->
            assertEquals(2, zf.entries().toList().size)
        }

        // 4. DOCX -> ZIP with duplicate filenames under word/media subdirectories
        val docx = File(tmp.root, "dup.docx")
        ZipOutputStream(docx.outputStream()).use { zos ->
            zos.putNextEntry(ZipEntry("word/media/sub1/image1.png"))
            zos.write(byteArrayOf(11, 12))
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("word/media/sub2/IMAGE1.png"))
            zos.write(byteArrayOf(13, 14))
            zos.closeEntry()
        }
        val docxZip = File(tmp.root, "dup_docx.zip")
        office.convertOffice(docx, FileFormat.DOCX, FileFormat.ZIP, QualityPreset.RECOMMENDED, docxZip, "dup") {}
        ZipFile(docxZip).use { zf ->
            val names = zf.entries().toList().map { it.name }
            assertEquals("Expected 2 deduplicated images in DOCX->ZIP, got: $names", 2, names.size)
            assertEquals(2, names.map { it.lowercase() }.toSet().size)
        }
    }

    @Test
    fun `B-15 JSON parser guards excessive nesting depth and OLE2 peekStreamNames sniffs without full read`() {
        // 1. Deeply nested JSON array (300 levels) throws IllegalArgumentException instead of StackOverflowError
        val deepJson = "[".repeat(300) + "1" + "]".repeat(300)
        try {
            DataCodecSupport.parseJson(deepJson)
            fail("Expected IllegalArgumentException for 300-level nested JSON")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message.orEmpty().contains("128"))
        }

        // Normal nesting (10 levels) still succeeds
        val okJson = "[".repeat(10) + "42" + "]".repeat(10)
        assertNotNull(DataCodecSupport.parseJson(okJson))

        // 2. Minimal OLE2 container with "WordDocument" stream -> peekStreamNames & FormatSniffer
        val oleFile = File(tmp.root, "legacy_doc_blob")
        oleFile.writeBytes(buildMinimalOle2WithStreams(listOf("WordDocument", "1Table")))
        val peeked = Ole2CompoundFile.peekStreamNames(oleFile)
        assertNotNull(peeked)
        assertTrue("worddocument" in peeked!!)
        assertTrue("1table" in peeked)
        assertEquals(FileFormat.DOC, FormatSniffer.detect(oleFile, "legacy_doc_blob", null))

        val xlsOle = File(tmp.root, "legacy_xls_blob")
        xlsOle.writeBytes(buildMinimalOle2WithStreams(listOf("Workbook")))
        assertEquals(FileFormat.XLS, FormatSniffer.detect(xlsOle, "legacy_xls_blob", null))

        val pptOle = File(tmp.root, "legacy_ppt_blob")
        pptOle.writeBytes(buildMinimalOle2WithStreams(listOf("PowerPoint Document")))
        assertEquals(FileFormat.PPT, FormatSniffer.detect(pptOle, "legacy_ppt_blob", null))
    }

    @Test
    fun `B-16 and P-06 ToolWorkspace excludes LIVP from image pipelines and splits thumbnail flag`() {
        val mergePdf = ToolWorkspaceId.WORKFLOW_MERGE_PDF.spec()
        val stitch = ToolWorkspaceId.WORKFLOW_STITCH_IMAGE.spec()
        val stripExif = ToolWorkspaceId.WORKFLOW_STRIP_EXIF.spec()
        val pdfMerge = ToolWorkspaceId.WORKFLOW_PDF_MERGE.spec()

        assertFalse(mergePdf.accepts(FileFormat.LIVP))
        assertFalse(stitch.accepts(FileFormat.LIVP))
        assertFalse(stripExif.accepts(FileFormat.LIVP))
        assertTrue(mergePdf.accepts(FileFormat.JPG))
        assertTrue(stitch.accepts(FileFormat.PNG))
        assertTrue(stripExif.accepts(FileFormat.HEIC))
        assertTrue(ToolWorkspaceId.WORKFLOW_LIVE_PHOTO.spec().accepts(FileFormat.LIVP))

        assertTrue(mergePdf.supportsImageReordering)
        assertTrue(mergePdf.showImageThumbnails)
        assertTrue(stitch.supportsImageReordering)
        assertTrue(stitch.showImageThumbnails)
        assertTrue(pdfMerge.supportsImageReordering)
        assertFalse("PDF merge workspace should not attempt image bitmap thumbnail decoding", pdfMerge.showImageThumbnails)
    }

    @Test
    fun `Q-03 ensureAccessiblePrimary clamps extreme white and black custom accents`() {
        val adjustedWhiteLight = ensureAccessiblePrimary(Color.White, darkTheme = false)
        assertTrue(
            "White in light theme must be darkened for contrast, lum=${adjustedWhiteLight.luminance()}",
            adjustedWhiteLight.luminance() < 0.55f
        )

        val adjustedBlackDark = ensureAccessiblePrimary(Color.Black, darkTheme = true)
        assertTrue(
            "Black in dark theme must be lightened for contrast, lum=${adjustedBlackDark.luminance()}",
            adjustedBlackDark.luminance() > 0.14f
        )

        val normalBlue = Color(0xFF0A84FF)
        assertEquals(normalBlue, ensureAccessiblePrimary(normalBlue, darkTheme = false))
        assertEquals(normalBlue, ensureAccessiblePrimary(normalBlue, darkTheme = true))
    }

    @Test
    fun `Q-04 and Q-05 5-language strings completeness fixes and subfolder control char sanitization`() {
        for (lang in AppLanguage.entries) {
            val s = stringsForLanguage(lang)
            assertTrue("${lang.name} navBackDesc blank", s.navBackDesc.isNotBlank())
            assertTrue("${lang.name} navClearCacheDesc blank", s.navClearCacheDesc.isNotBlank())
            assertTrue("${lang.name} taskCancelledReason blank", s.taskCancelledReason.isNotBlank())
            assertTrue("${lang.name} taskInterruptedReason blank", s.taskInterruptedReason.isNotBlank())
            assertTrue("${lang.name} unknownErrorLabel blank", s.unknownErrorLabel.isNotBlank())
            assertTrue("${lang.name} emptyFolderLabel blank", s.emptyFolderLabel.isNotBlank())
            assertFalse("${lang.name} stitch(0) should not contain '0'", s.toolWsStitchAction(0).contains("0"))
            assertFalse("${lang.name} pdfMerge(0) should not contain '0'", s.toolWsPdfMergeAction(0).contains("0"))
            assertTrue("${lang.name} stitch(3) should contain '3'", s.toolWsStitchAction(3).contains("3"))
            assertTrue("${lang.name} pdfMerge(2) should contain '2'", s.toolWsPdfMergeAction(2).contains("2"))
        }

        val zhTw = stringsForLanguage(AppLanguage.ZH_TW)
        assertTrue(zhTw.toolWsAudioDesc.contains("音質"))
        assertFalse(zhTw.toolWsAudioDesc.contains("畫質"))

        val ja = stringsForLanguage(AppLanguage.JA)
        assertEquals("外観モード", ja.settingsThemeModeTitle)

        assertEquals("MyFolder", UserPreferencesRepository.sanitizeSubfolder("My\n\r\t\u0000Folder\u007F   "))
        assertEquals(
            UserPreferencesRepository.DEFAULT_OUTPUT_SUBFOLDER,
            UserPreferencesRepository.sanitizeSubfolder("\n\r\t...")
        )
    }

    private fun buildMinimalOle2WithStreams(streamNames: List<String>): ByteArray {
        // Sector 0 = FAT, Sector 1 = Directory (4 entries x 128 bytes = 512 bytes)
        val total = 512 * 3
        val bytes = ByteArray(total)
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)

        // Header magic
        val magic = byteArrayOf(
            0xD0.toByte(), 0xCF.toByte(), 0x11.toByte(), 0xE0.toByte(),
            0xA1.toByte(), 0xB1.toByte(), 0x1A.toByte(), 0xE1.toByte()
        )
        magic.copyInto(bytes, 0)
        buf.putShort(0x1E, 9) // sectorShift = 9 -> 512 bytes
        buf.putShort(0x20, 6) // miniSectorShift = 6 -> 64 bytes
        buf.putInt(0x30, 1)   // firstDirSector = 1
        buf.putInt(0x38, 4096) // miniStreamCutoff
        buf.putInt(0x3C, -2)  // firstMiniFatSector = END_OF_CHAIN
        buf.putInt(0x44, -2)  // firstDifatSector = END_OF_CHAIN
        buf.putInt(0x48, 0)   // numDifatSectors = 0
        for (i in 0 until 109) buf.putInt(0x4C + i * 4, -1)
        buf.putInt(0x4C, 0)   // DIFAT[0] = sector 0 (FAT)

        // Sector 0 (offset 512): FAT
        val fatBase = 512
        for (i in 0 until 128) buf.putInt(fatBase + i * 4, -1)
        buf.putInt(fatBase + 0 * 4, -3) // FATSECT
        buf.putInt(fatBase + 1 * 4, -2) // Dir END_OF_CHAIN

        // Sector 1 (offset 1024): Directory entries
        fun writeDirEntry(slot: Int, name: String, type: Int) {
            val off = 1024 + slot * 128
            val utf16 = (name + "\u0000").toByteArray(Charsets.UTF_16LE)
            utf16.copyInto(bytes, off, 0, minOf(utf16.size, 64))
            buf.putShort(off + 64, minOf(utf16.size, 64).toShort())
            bytes[off + 66] = type.toByte()
            buf.putInt(off + 116, -2) // startSector
            buf.putInt(off + 120, 0)  // streamSize
        }

        writeDirEntry(0, "Root Entry", 5)
        streamNames.take(3).forEachIndexed { idx, name ->
            writeDirEntry(idx + 1, name, 2)
        }
        return bytes
    }
}
