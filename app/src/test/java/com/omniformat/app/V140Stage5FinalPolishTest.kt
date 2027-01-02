package com.omniformat.app

import com.omniformat.app.data.engine.ArchiveConverter
import com.omniformat.app.data.engine.DocumentConverter
import com.omniformat.app.data.engine.ImageConverter
import com.omniformat.app.data.engine.ImagePrivacyAndLivePhotoEngine
import com.omniformat.app.data.engine.MediaConverter
import com.omniformat.app.data.engine.MediaFileInspector
import com.omniformat.app.data.engine.PdfToolbox
import com.omniformat.app.data.engine.PrivacyRedactionMath
import com.omniformat.app.data.engine.SafeBitmapDecoder
import com.omniformat.app.data.engine.VideoToolbox
import com.omniformat.app.domain.model.ConversionError
import com.omniformat.app.domain.model.ConversionException
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.QualityPreset
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.EncryptionMethod
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class V140Stage5FinalPolishTest {

    private fun buildJpegSegment(marker: Int, payload: ByteArray): ByteArray {
        val segLen = payload.size + 2
        val out = ByteArrayOutputStream(segLen + 2)
        out.write(0xFF)
        out.write(marker)
        out.write((segLen ushr 8) and 0xFF)
        out.write(segLen and 0xFF)
        out.write(payload)
        return out.toByteArray()
    }

    private fun buildTestJpegWithMetadataAndMotionTrailer(
        scanBytes: ByteArray,
        trailer: ByteArray
    ): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0xFF.toByte(), 0xD8.toByte())) // SOI
        out.write(buildJpegSegment(0xE0, "JFIF\u0000\u0001\u0001\u0000\u0000\u0001\u0000\u0001\u0000\u0000".toByteArray(Charsets.ISO_8859_1)))
        out.write(buildJpegSegment(0xE1, "Exif\u0000\u0000SECRET_GPS_COORD".toByteArray(Charsets.ISO_8859_1)))
        out.write(buildJpegSegment(0xE2, "ICC_PROFILE\u0000\u0001\u0001RGB_P3_PROFILE".toByteArray(Charsets.ISO_8859_1)))
        out.write(buildJpegSegment(0xE2, "MPF\u0000VENDOR_APP2_SECRET".toByteArray(Charsets.ISO_8859_1)))
        out.write(buildJpegSegment(0xEB, "jumbC2PA_SECRET_PROVENANCE".toByteArray(Charsets.ISO_8859_1)))
        out.write(buildJpegSegment(0xED, "Photoshop 3.0\u0000IPTC_SECRET".toByteArray(Charsets.ISO_8859_1)))
        out.write(buildJpegSegment(0xFE, "COMMENT_SECRET".toByteArray(Charsets.ISO_8859_1)))
        out.write(byteArrayOf(0xFF.toByte(), 0xDA.toByte())) // SOS
        out.write(scanBytes)
        out.write(trailer)
        return out.toByteArray()
    }

    @Test
    fun archiveConverter_encryptedZipWithoutPasswordThrowsPasswordRequired() = runBlocking {
        val dir = Files.createTempDirectory("omni_enc_zip_").toFile()
        try {
            val payload = File(dir, "secret.txt").apply { writeText("top-secret-data") }
            val zipFile = File(dir, "encrypted.zip")
            val outTar = File(dir, "out.tar")
            ZipFile(zipFile, "pw12345".toCharArray()).use { zf ->
                val params = ZipParameters().apply {
                    isEncryptFiles = true
                    encryptionMethod = EncryptionMethod.AES
                }
                zf.addFile(payload, params)
            }
            val converter = ArchiveConverter()
            try {
                converter.repackArchive(
                    sourceFile = zipFile,
                    sourceFormat = FileFormat.ZIP,
                    targetFormat = FileFormat.TAR,
                    quality = QualityPreset.RECOMMENDED,
                    outputFile = outTar,
                    sourceDisplayName = "encrypted.zip",
                    password = "",
                    onProgress = {}
                )
                fail("Expected ConversionException(PasswordRequired)")
            } catch (e: ConversionException) {
                assertEquals(ConversionError.PasswordRequired, e.error)
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun archiveConverter_repackToTarIgnoresSpoofedEntrySize() = runBlocking {
        val dir = Files.createTempDirectory("omni_spoof_tar_").toFile()
        try {
            val spoofedTar = File(dir, "spoofed.tar")
            val outTar = File(dir, "out.tar")
            val actualPayload = "hello-world!".toByteArray(Charsets.UTF_8)
            val spoofedSize = 256L * 1024L * 1024L

            // Build a real POSIX ustar header whose size field is tampered to 256 MB with a valid checksum,
            // followed immediately by only 12 bytes of actual payload and EOF.
            val header = ByteArray(512)
            "tiny.txt".toByteArray(Charsets.US_ASCII).copyInto(header, 0)
            "0000644\u0000".toByteArray(Charsets.US_ASCII).copyInto(header, 100)
            "0000000\u0000".toByteArray(Charsets.US_ASCII).copyInto(header, 108)
            "0000000\u0000".toByteArray(Charsets.US_ASCII).copyInto(header, 116)
            val octalSize = spoofedSize.toString(8).padStart(11, '0') + "\u0000"
            octalSize.toByteArray(Charsets.US_ASCII).copyInto(header, 124)
            "00000000000\u0000".toByteArray(Charsets.US_ASCII).copyInto(header, 136)
            java.util.Arrays.fill(header, 148, 156, ' '.code.toByte())
            header[156] = '0'.code.toByte()
            "ustar\u000000".toByteArray(Charsets.US_ASCII).copyInto(header, 257)
            var sum = 0
            for (b in header) sum += (b.toInt() and 0xFF)
            val checksum = String.format(java.util.Locale.ROOT, "%06o\u0000 ", sum).toByteArray(Charsets.US_ASCII)
            checksum.copyInto(header, 148)

            spoofedTar.outputStream().use { fos ->
                fos.write(header)
                fos.write(actualPayload)
            }

            val converter = ArchiveConverter()
            converter.repackArchive(
                sourceFile = spoofedTar,
                sourceFormat = FileFormat.TAR,
                targetFormat = FileFormat.TAR,
                quality = QualityPreset.RECOMMENDED,
                outputFile = outTar,
                sourceDisplayName = "spoofed.tar",
                password = "",
                onProgress = {}
            )
            assertTrue("TAR output must be compact, got ${outTar.length()}", outTar.length() < 16 * 1024L)
            TarArchiveInputStream(outTar.inputStream()).use { tis ->
                val e = tis.nextEntry!!
                assertEquals("tiny.txt", e.name)
                assertEquals(actualPayload.size.toLong(), e.size)
                assertArrayEquals(actualPayload, tis.readBytes())
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun safeBitmapDecoder_boundsHugePdfImageDimensions() {
        val sample = SafeBitmapDecoder.computeBoundedSampleSize(
            srcWidth = 20_000,
            srcHeight = 20_000,
            maxSidePx = 1480,
            maxPixels = 16_000_000L
        )
        assertTrue("Expected sample >= 16, got $sample", sample >= 16)
        val scaledW = (20_000L + sample - 1L) / sample
        val scaledH = (20_000L + sample - 1L) / sample
        assertTrue(scaledW <= 1480L && scaledH <= 1480L)
        assertTrue(scaledW * scaledH <= 16_000_000L)
    }

    @Test
    fun mediaFileInspector_boundedInspectStreamStopsAtLimitAndOnCancellation() {
        val endlessZeros = object : InputStream() {
            override fun read(): Int = 0
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                java.util.Arrays.fill(b, off, off + len, 0.toByte())
                return len
            }
        }
        val bounded = MediaFileInspector.wrapBoundedInspectStream(endlessZeros, maxBytes = 4096L)
        val buf = ByteArray(1024)
        var total = 0L
        try {
            repeat(10) {
                total += bounded.read(buf)
            }
            fail("Expected InspectDecompressionLimitException")
        } catch (_: MediaFileInspector.Companion.InspectDecompressionLimitException) {
            assertEquals(4096L, total)
        }

        val skipBounded = MediaFileInspector.wrapBoundedInspectStream(endlessZeros, maxBytes = 2048L)
        try {
            skipBounded.skip(8192L)
            fail("Expected InspectDecompressionLimitException on skip")
        } catch (_: MediaFileInspector.Companion.InspectDecompressionLimitException) {
            // Expected
        }

        val cancelledJob = Job().apply { cancel() }
        val cancelBounded = MediaFileInspector.wrapBoundedInspectStream(
            delegate = endlessZeros,
            maxBytes = 1024 * 1024L,
            coroutineContext = cancelledJob
        )
        try {
            cancelBounded.read(buf)
            fail("Expected CancellationException")
        } catch (_: CancellationException) {
            // Expected
        }
    }

    @Test
    fun jpegScrub_truncatesAtFirstEoiHandlesStuffingRstAndAlignsApp2App11() {
        val scanWithStuffingAndRst = byteArrayOf(
            0x00, 0x08, 0x01, 0x01, 0x00, 0x00, 0x3F, 0x00,
            0x12, 0xFF.toByte(), 0x00, 0x34,
            0xFF.toByte(), 0xD0.toByte(),
            0x56,
            0xFF.toByte(), 0xD7.toByte(),
            0x78,
            0xFF.toByte(), 0xFF.toByte(), 0xD9.toByte()
        )
        val motionTrailer = "ftypmp42MOTION_PHOTO_VIDEO_BYTES\u00FF\u00D9".toByteArray(Charsets.ISO_8859_1)
        val jpegBytes = buildTestJpegWithMetadataAndMotionTrailer(scanWithStuffingAndRst, motionTrailer)

        val out = ByteArrayOutputStream()
        assertTrue(PrivacyRedactionMath.stripJpegMetadataStream(ByteArrayInputStream(jpegBytes), out))
        val scrubbed = out.toByteArray()
        val latin = String(scrubbed, Charsets.ISO_8859_1)

        assertTrue("ICC_PROFILE must be preserved", latin.contains("ICC_PROFILE\u0000\u0001\u0001RGB_P3_PROFILE"))
        assertFalse("APP1 EXIF must be stripped", latin.contains("SECRET_GPS_COORD"))
        assertFalse("Non-ICC APP2 must be stripped", latin.contains("VENDOR_APP2_SECRET"))
        assertFalse("APP11 C2PA must be stripped", latin.contains("C2PA_SECRET_PROVENANCE"))
        assertFalse("APP13 IPTC must be stripped", latin.contains("IPTC_SECRET"))
        assertFalse("COM must be stripped", latin.contains("COMMENT_SECRET"))
        assertFalse("Motion Photo MP4 trailer must be truncated", latin.contains("MOTION_PHOTO_VIDEO_BYTES"))
        assertEquals(0xFF, scrubbed[scrubbed.size - 2].toInt() and 0xFF)
        assertEquals(0xD9, scrubbed[scrubbed.size - 1].toInt() and 0xFF)
        assertTrue(latin.contains(String(byteArrayOf(0xFF.toByte(), 0x00, 0x34, 0xFF.toByte(), 0xD0.toByte()), Charsets.ISO_8859_1)))

        // Boundary test: 0xFF at index 65535 and 0xD9 at index 65536 across 64 KB buffer read
        val boundaryScan = ByteArray(65536 + 1) { 0x42 }
        boundaryScan[65535] = 0xFF.toByte()
        boundaryScan[65536] = 0xD9.toByte()
        val boundaryJpeg = buildTestJpegWithMetadataAndMotionTrailer(boundaryScan, motionTrailer)
        val boundaryOut = ByteArrayOutputStream()
        assertTrue(PrivacyRedactionMath.stripJpegMetadataStream(ByteArrayInputStream(boundaryJpeg), boundaryOut))
        val boundaryScrubbed = boundaryOut.toByteArray()
        assertFalse(String(boundaryScrubbed, Charsets.ISO_8859_1).contains("MOTION_PHOTO_VIDEO_BYTES"))
        assertEquals(0xFF, boundaryScrubbed[boundaryScrubbed.size - 2].toInt() and 0xFF)
        assertEquals(0xD9, boundaryScrubbed[boundaryScrubbed.size - 1].toInt() and 0xFF)

        // Verify ImagePrivacyAndLivePhotoEngine.stripExifLossless matches exact behavior
        val dir = Files.createTempDirectory("omni_jpeg_strip_").toFile()
        try {
            val src = File(dir, "in.jpg").apply { writeBytes(jpegBytes) }
            val dst = File(dir, "out.jpg")
            assertTrue(ImagePrivacyAndLivePhotoEngine().stripExifLossless(src, dst, FileFormat.JPG))
            val dstBytes = dst.readBytes()
            assertArrayEquals(scrubbed, dstBytes)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun videoToolbox_subtitleEscapingAndConcatFilterGuard() {
        val vt = VideoToolbox(MediaConverter())

        for (bad in listOf("/tmp/a\rb.srt", "/tmp/a\nb.srt", "/tmp/a\u0000b.srt")) {
            try {
                vt.escapeSubtitleFilterPath(bad)
                fail("Expected ConversionException for control char path")
            } catch (e: ConversionException) {
                assertTrue(e.error is ConversionError.InvalidParameters)
            }
        }

        val escaped = vt.escapeSubtitleFilterPath("/tmp/it's:a[1],b;c\\d.srt")
        assertTrue("Expected FFmpeg single-quote escaping, got $escaped", escaped.contains("\\'"))
        assertTrue(escaped.contains("\\:"))
        assertTrue(escaped.contains("\\\\"))

        val mixedFilter = vt.buildVideoConcatFilterComplex(
            hasVideoList = listOf(true, false),
            hasAudioList = listOf(true, true),
            durationsMs = listOf(2000L, 3500L),
            targetW = 1280,
            targetH = 720
        )
        assertTrue(mixedFilter.contains("[0:v]scale=1280:720"))
        assertFalse("Audio-only clip must not reference [1:v]", mixedFilter.contains("[1:v]"))
        assertTrue(mixedFilter.contains("color=c=black:s=1280x720:r=30:d=3.500"))
        assertTrue(mixedFilter.contains("[v0][a0][v1][a1]concat=n=2:v=1:a=1[vout][aout]"))
    }

    @Test
    fun documentConverter_unescapesColonTabNewlineAndBlocksJavascriptSchemes() {
        assertEquals("a:b\tc\nd", DocumentConverter.unescapeHtmlEntitiesFull("a&colon;b&tab;c&newline;d"))
        assertEquals("a:b\tc\nd", DocumentConverter.unescapeHtmlEntitiesFull("a&COLON;b&TAB;c&NewLine;d"))

        val sanitized = DocumentConverter.sanitizeUntrustedHtml(
            """<a href="javascript&colon;alert(1)">x</a>""" +
                """<a href="java&tab;script&colon;alert(2)">y</a>""" +
                """<a href="java&newline;script&COLON;alert(3)">z</a>"""
        )
        assertFalse("Must block javascript&colon;", sanitized.contains("javascript", ignoreCase = true))
        assertFalse("Must block alert()", sanitized.contains("alert(", ignoreCase = true))
        assertTrue(sanitized.contains("href=\"#\""))
    }

    @Test
    fun imageConverter_stitchCapIs24Megapixels() {
        assertEquals(24_000_000L, ImageConverter.MAX_STITCH_TOTAL_PIXELS)
    }

    @Test
    fun pdfToolbox_signatureCompositeScalesProportionallyWithoutClipping() {
        val normal = PdfToolbox.computeSignatureCompositeLayout(
            sigW = 600,
            sigH = 200,
            measuredTextW = 240f,
            textH = 40
        )
        assertEquals(1f, normal.scale, 0.0001f)
        assertEquals(600, normal.outW)

        val wide = PdfToolbox.computeSignatureCompositeLayout(
            sigW = 2048,
            sigH = 1024,
            measuredTextW = 300f,
            textH = 60
        )
        assertEquals(1400, wide.outW)
        assertTrue(wide.outH in 64..1400)
        assertTrue("Wide signature must scale down", wide.scale < 1f)
        assertEquals(1400f, wide.drawSigW, 1f)
        assertEquals(wide.drawSigW / 2f, wide.drawSigH, 1f)

        val tall = PdfToolbox.computeSignatureCompositeLayout(
            sigW = 500,
            sigH = 2000,
            measuredTextW = 240f,
            textH = 60
        )
        assertEquals(1400, tall.outH)
        assertTrue(tall.outW in 64..1400)
        assertTrue("Tall signature must scale down", tall.scale < 1f)
        assertTrue("Signature height plus text space must fit in canvas", tall.drawSigH < tall.outH)
    }
}
