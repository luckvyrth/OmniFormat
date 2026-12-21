package com.omniformat.app

import com.omniformat.app.data.engine.DocumentConverter
import com.omniformat.app.data.io.FormatSniffer
import com.omniformat.app.data.io.UriCacheRepository
import com.omniformat.app.data.preferences.UserPreferencesRepository
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.routing.FormatRouter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.charset.Charset
import java.nio.file.Files

class FormatRouterAndDocumentTest {

    @Test
    fun `image batch computes common targets including PDF merge`() {
        val targets = FormatRouter.commonTargetsFor(listOf(FileFormat.HEIC, FileFormat.PNG))
        assertTrue(FileFormat.JPG in targets)
        assertTrue(FileFormat.WEBP in targets)
        assertTrue(FileFormat.PDF in targets)
        assertFalse(FileFormat.PNG in targets)
    }

    @Test
    fun `mixed incompatible batch returns empty target list instead of invalid union`() {
        val targets = FormatRouter.commonTargetsFor(listOf(FileFormat.MP3, FileFormat.PNG))
        assertTrue(targets.isEmpty())
    }

    @Test
    fun `single jpg allows expanded image targets and pdf output without self-conversion`() {
        val targets = FormatRouter.targetsFor(FileFormat.JPG)
        assertEquals(
            listOf(FileFormat.PNG, FileFormat.WEBP, FileFormat.HEIC, FileFormat.BMP, FileFormat.ICO, FileFormat.TIFF, FileFormat.PDF),
            targets
        )
    }

    @Test
    fun `markdown targets html pdf txt docx epub`() {
        val directTargets = FormatRouter.directTargetsFor(FileFormat.MARKDOWN)
        assertEquals(listOf(FileFormat.HTML, FileFormat.PDF, FileFormat.TXT, FileFormat.DOCX, FileFormat.EPUB), directTargets)
        val allTargets = FormatRouter.targetsFor(FileFormat.MARKDOWN)
        assertTrue(directTargets.all { it in allTargets })
        assertTrue(FileFormat.CBZ in allTargets)
    }

    @Test
    fun `video targets container conversions animated exports and audio extraction`() {
        val targets = FormatRouter.targetsFor(FileFormat.MKV)
        assertFalse(FileFormat.MKV in targets)
        assertTrue(FileFormat.MP4 in targets)
        assertTrue(FileFormat.MOV in targets)
        assertTrue(FileFormat.AVI in targets)
        assertTrue(FileFormat.TS in targets)
        assertTrue(FileFormat.FLV in targets)
        assertTrue(FileFormat.WMV in targets)
        assertTrue(FileFormat.THREE_GP in targets)
        assertTrue(FileFormat.GIF in targets)
        assertTrue(FileFormat.APNG in targets)
        assertTrue(FileFormat.MP3 in targets)
        assertTrue(FileFormat.OPUS in targets)
    }

    @Test
    fun `audio targets include M4A OPUS AMR AIFF AC3 WMA without self`() {
        val targets = FormatRouter.targetsFor(FileFormat.MP3)
        assertFalse(FileFormat.MP3 in targets)
        assertTrue(
            listOf(
                FileFormat.M4A, FileFormat.WAV, FileFormat.FLAC, FileFormat.AAC,
                FileFormat.OGG, FileFormat.OPUS, FileFormat.AIFF, FileFormat.AMR,
                FileFormat.AC3, FileFormat.WMA
            ).all { it in targets }
        )
    }

    @Test
    fun `sniffer avoids false positives and detects new phase1 step1 magic signatures`() {
        assertNull(FormatSniffer.detectFromMagic(byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0x41, 0x00)))
        assertNull(FormatSniffer.detectFromMagic("BMW M3 2026 specs...".toByteArray(Charsets.US_ASCII)))

        // PSD header 8BPS version 1
        assertEquals(
            FileFormat.PSD,
            FormatSniffer.detectFromMagic(byteArrayOf('8'.code.toByte(), 'B'.code.toByte(), 'P'.code.toByte(), 'S'.code.toByte(), 0, 1))
        )
        // TIFF LE & BE
        assertEquals(FileFormat.TIFF, FormatSniffer.detectFromMagic(byteArrayOf(0x49, 0x49, 0x2A, 0x00)))
        assertEquals(FileFormat.TIFF, FormatSniffer.detectFromMagic(byteArrayOf(0x4D, 0x4D, 0x00, 0x2A)))
        // ICO
        assertEquals(FileFormat.ICO, FormatSniffer.detectFromMagic(ByteArray(16).apply { this[2] = 1; this[4] = 1 }))
        // AIFF
        assertEquals(FileFormat.AIFF, FormatSniffer.detectFromMagic("FORM\u0000\u0000\u0010\u0000AIFF".toByteArray(Charsets.US_ASCII)))
        // AMR
        assertEquals(FileFormat.AMR, FormatSniffer.detectFromMagic("#!AMR\n".toByteArray(Charsets.US_ASCII)))
        // Ogg Opus vs Ogg Vorbis
        val opusHeader = "OggS\u0000\u0002                    OpusHead".toByteArray(Charsets.ISO_8859_1)
        assertEquals(FileFormat.OPUS, FormatSniffer.detectFromMagic(opusHeader))
        assertEquals(FileFormat.OGG, FormatSniffer.detectFromMagic("OggS\u0000\u0002vorbis".toByteArray(Charsets.ISO_8859_1)))
        // FLV
        assertEquals(FileFormat.FLV, FormatSniffer.detectFromMagic(byteArrayOf(0x46, 0x4C, 0x56, 0x01)))
        // AVIF & 3GP ftyp
        assertEquals(FileFormat.AVIF, FormatSniffer.detectFromMagic("\u0000\u0000\u0000\u0018ftypavif".toByteArray(Charsets.US_ASCII)))
        assertEquals(FileFormat.THREE_GP, FormatSniffer.detectFromMagic("\u0000\u0000\u0000\u0014ftyp3gp5".toByteArray(Charsets.US_ASCII)))
        // MPEG-TS (0x47 every 188 bytes)
        val tsBytes = ByteArray(380).apply { this[0] = 0x47; this[188] = 0x47; this[376] = 0x47 }
        assertEquals(FileFormat.TS, FormatSniffer.detectFromMagic(tsBytes))

        val tmpDir = Files.createTempDirectory("sniffer_test").toFile()
        try {
            val mdFile = File(tmpDir, "notes.md").apply {
                writeBytes(byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 'h'.code.toByte(), 0))
            }
            assertEquals(FileFormat.MARKDOWN, FormatSniffer.detect(mdFile, "notes.md", "text/plain"))

            val bmpHeader = ByteArray(26).apply {
                this[0] = 'B'.code.toByte()
                this[1] = 'M'.code.toByte()
                this[2] = 100 // total file size
                this[14] = 40 // BITMAPINFOHEADER
            }
            assertEquals(FileFormat.BMP, FormatSniffer.detectFromMagic(bmpHeader))

            val asfGuid = byteArrayOf(
                0x30, 0x26, 0xB2.toByte(), 0x75, 0x8E.toByte(), 0x66, 0xCF.toByte(), 0x11,
                0xA6.toByte(), 0xD9.toByte(), 0x00, 0xAA.toByte(), 0x00, 0x62, 0xCE.toByte(), 0x6C
            )
            val wmaFile = File(tmpDir, "track.wma").apply { writeBytes(asfGuid) }
            val wmvFile = File(tmpDir, "clip.wmv").apply { writeBytes(asfGuid) }
            assertEquals(FileFormat.WMA, FormatSniffer.detect(wmaFile, "track.wma", null))
            assertEquals(FileFormat.WMV, FormatSniffer.detect(wmvFile, "clip.wmv", null))
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun `document decoder handles UTF-8 and falls back to GB18030`() {
        val sample = "你好 OmniFormat 转换测试"
        val utf8Bytes = sample.toByteArray(Charsets.UTF_8)
        assertEquals(sample, DocumentConverter.decodeBytesWithCharsetFallback(utf8Bytes))

        val gbBytes = sample.toByteArray(Charset.forName("GB18030"))
        assertEquals(sample, DocumentConverter.decodeBytesWithCharsetFallback(gbBytes))
    }

    @Test
    fun `subfolder sanitization and byte formatting stay clean`() {
        assertEquals("My_Output", UserPreferencesRepository.sanitizeSubfolder(" ../My:Output/ "))
        assertEquals(
            UserPreferencesRepository.DEFAULT_OUTPUT_SUBFOLDER,
            UserPreferencesRepository.sanitizeSubfolder("   ")
        )
        assertEquals("0 B", UriCacheRepository.formatBytes(0L))
        assertEquals("512 B", UriCacheRepository.formatBytes(512L))
        assertEquals("2 KB", UriCacheRepository.formatBytes(2048L))
        assertEquals("1.5 MB", UriCacheRepository.formatBytes((1.5 * 1024 * 1024).toLong()))
    }
}
