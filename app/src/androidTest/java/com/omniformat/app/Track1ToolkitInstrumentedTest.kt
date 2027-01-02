package com.omniformat.app

import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.ReturnCode
import com.omniformat.app.data.engine.MediaConverter
import com.omniformat.app.data.engine.PdfToolbox
import com.omniformat.app.data.engine.VideoToolbox
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.PdfPagePlanItem
import com.omniformat.app.domain.model.QualityPreset
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs

/**
 * End-to-end Android 16 instrumented verification for Track 1 practical toolboxes:
 * 1. PDF visual page organize (reorder + delete + rotate 90°/180°) & thumbnail rendering
 * 2. PDF AES-128 encrypt + wrong-password rejection + unlock round-trip
 * 3. PDF diagonal tiled & centered CJK + English watermark (lossless vector preservation)
 * 4. Video & Audio time-range trim (fast lossless copy + frame-accurate re-encode)
 * 5. Video & Audio concatenation (same-spec lossless copy + mixed-resolution auto-normalize)
 */
@RunWith(AndroidJUnit4::class)
class Track1ToolkitInstrumentedTest {

    private val ctx by lazy { InstrumentationRegistry.getInstrumentation().targetContext }
    private val workDir by lazy {
        File(ctx.cacheDir, "track1_test_${System.currentTimeMillis()}").apply { mkdirs() }
    }
    private val pdfToolbox by lazy { PdfToolbox(ctx) }
    private val mediaConverter by lazy { MediaConverter() }
    private val videoToolbox by lazy { VideoToolbox(mediaConverter) }

    private fun createThreePageTextPdf(file: File): File {
        PDFBoxResourceLoader.init(ctx.applicationContext)
        PDDocument().use { doc ->
            listOf("PAGE_ONE_ALPHA", "PAGE_TWO_BETA", "PAGE_THREE_GAMMA").forEach { marker ->
                val page = PDPage(PDRectangle.A4)
                doc.addPage(page)
                PDPageContentStream(doc, page).use { cs ->
                    cs.beginText()
                    cs.setFont(PDType1Font.HELVETICA_BOLD, 24f)
                    cs.newLineAtOffset(72f, 700f)
                    cs.showText(marker)
                    cs.endText()
                }
            }
            doc.save(file)
        }
        return file
    }

    private fun generateTestVideo(file: File, width: Int, height: Int, durationSec: Int, toneHz: Int): File {
        val session = FFmpegKit.executeWithArguments(
            arrayOf(
                "-hide_banner", "-y",
                "-f", "lavfi", "-i", "testsrc2=size=${width}x${height}:rate=24:duration=$durationSec",
                "-f", "lavfi", "-i", "sine=frequency=$toneHz:sample_rate=44100:duration=$durationSec",
                "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p",
                "-c:a", "aac", "-b:a", "96k",
                "-movflags", "+faststart",
                file.absolutePath
            )
        )
        assertTrue("FFmpeg failed generating test video: ${session.output}", ReturnCode.isSuccess(session.returnCode))
        assertTrue(file.exists() && file.length() > 1024L)
        return file
    }

    private fun generateTestAudio(file: File, durationSec: Int, toneHz: Int): File {
        val session = FFmpegKit.executeWithArguments(
            arrayOf(
                "-hide_banner", "-y",
                "-f", "lavfi", "-i", "sine=frequency=$toneHz:sample_rate=44100:duration=$durationSec",
                "-c:a", "aac", "-b:a", "128k",
                file.absolutePath
            )
        )
        assertTrue("FFmpeg failed generating test audio: ${session.output}", ReturnCode.isSuccess(session.returnCode))
        assertTrue(file.exists() && file.length() > 512L)
        return file
    }

    @Test
    fun t1_pdfOrganizeReorderDeleteRotateAndThumbnail() = runBlocking {
        val src = createThreePageTextPdf(File(workDir, "org_src.pdf"))
        assertEquals(3, pdfToolbox.probePageCount(src))

        val thumb = pdfToolbox.renderPageThumbnail(src, pageIndex = 1, maxSidePx = 220)
        assertNotNull("Page thumbnail must render cleanly", thumb)
        thumb!!.recycle()

        // Keep page 3 (rotate 90°), then page 1 (rotate 180°), deleting page 2
        val planSpec = PdfToolbox.encodePagePlan(
            listOf(
                PdfPagePlanItem(originalPageIndex = 2, rotationDegrees = 90),
                PdfPagePlanItem(originalPageIndex = 0, rotationDegrees = 180)
            )
        )
        val out = File(workDir, "org_out.pdf")
        pdfToolbox.organizePdf(src, planSpec, out) {}
        assertTrue(out.exists() && out.length() > 500L)

        PDDocument.load(out).use { doc ->
            assertEquals(2, doc.numberOfPages)
            assertEquals(90, doc.getPage(0).rotation)
            assertEquals(180, doc.getPage(1).rotation)
            val stripper = PDFTextStripper()
            stripper.startPage = 1
            stripper.endPage = 1
            val p1Text = stripper.getText(doc)
            val p1Compact = p1Text.replace(Regex("\\s+"), "")
            assertTrue("Expected PAGE_THREE_GAMMA on rotated page 1, got: '$p1Text'", p1Compact.contains("PAGE_THREE_GAMMA"))
            stripper.startPage = 2
            stripper.endPage = 2
            val p2Text = stripper.getText(doc)
            val p2Compact = p2Text.replace(Regex("\\s+"), "")
            assertTrue("Expected PAGE_ONE_ALPHA on rotated page 2, got: '$p2Text'", p2Compact.contains("PAGE_ONE_ALPHA"))
        }
    }

    @Test
    fun t2_pdfAes128EncryptAndUnlockRoundTrip() = runBlocking {
        val src = createThreePageTextPdf(File(workDir, "sec_src.pdf"))
        val locked = File(workDir, "sec_locked.pdf")
        val unlocked = File(workDir, "sec_unlocked.pdf")

        pdfToolbox.encryptPdf(src, "Omni2026!", locked) {}
        assertTrue(locked.exists() && locked.length() > 500L)

        // Loading locked PDF without password must fail with InvalidPasswordException
        try {
            PDDocument.load(locked).use { fail("Encrypted PDF must require password") }
        } catch (_: InvalidPasswordException) {
            // Expected
        }

        // Wrong password must fail cleanly in unlockPdf
        val wrongOut = File(workDir, "sec_wrong.pdf")
        try {
            pdfToolbox.unlockPdf(locked, "WrongPass", wrongOut) {}
            fail("Wrong password must fail")
        } catch (e: IllegalArgumentException) {
            val msg = e.message.orEmpty()
            assertTrue(
                "Unexpected wrong-password error: $msg",
                msg.contains("密码") || msg.contains("password", ignoreCase = true)
            )
        }

        // Correct password unlocks cleanly
        pdfToolbox.unlockPdf(locked, "Omni2026!", unlocked) {}
        assertTrue(unlocked.exists() && unlocked.length() > 500L)
        PDDocument.load(unlocked).use { doc ->
            assertFalse("Unlocked PDF must no longer be encrypted", doc.isEncrypted)
            assertEquals(3, doc.numberOfPages)
            assertTrue(PDFTextStripper().getText(doc).contains("PAGE_TWO_BETA"))
        }
    }

    @Test
    fun t3_pdfDiagonalTiledAndCenteredCjkWatermark() = runBlocking {
        val src = createThreePageTextPdf(File(workDir, "wm_src.pdf"))
        val tiledOut = File(workDir, "wm_tiled.pdf")
        val singleOut = File(workDir, "wm_single.pdf")

        pdfToolbox.watermarkPdf(
            sourceFile = src,
            text = "仅供内部参考 · CONFIDENTIAL",
            opacity = 0.24f,
            angleDegrees = -38f,
            fontSizeSp = 26f,
            tiled = true,
            outputFile = tiledOut
        ) {}
        assertTrue(tiledOut.exists() && tiledOut.length() > src.length())
        // Single shared watermark XObject should keep size overhead tiny (< 120 KB)
        assertTrue(
            "Watermark overhead too high: ${tiledOut.length() - src.length()} bytes",
            tiledOut.length() - src.length() < 120_000L
        )
        PDDocument.load(tiledOut).use { doc ->
            assertEquals(3, doc.numberOfPages)
            val txt = PDFTextStripper().getText(doc)
            assertTrue(txt.contains("PAGE_ONE_ALPHA"))
            assertTrue(txt.contains("PAGE_THREE_GAMMA"))
        }
        // Verify Android PdfRenderer renders watermarked page cleanly without errors
        ParcelFileDescriptor.open(tiledOut, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            PdfRenderer(pfd).use { r -> assertEquals(3, r.pageCount) }
        }

        pdfToolbox.watermarkPdf(
            sourceFile = src,
            text = "社外秘 · 대외비",
            opacity = 0.32f,
            angleDegrees = -30f,
            fontSizeSp = 34f,
            tiled = false,
            outputFile = singleOut
        ) {}
        assertTrue(singleOut.exists() && singleOut.length() > src.length())
    }

    @Test
    fun t4_mediaTrimVideoAndAudioFastAndAccurate() = runBlocking {
        val srcVid = generateTestVideo(File(workDir, "trim_src.mp4"), 320, 240, durationSec = 4, toneHz = 440)
        val totalVidMs = videoToolbox.probeMediaDurationMs(srcVid)
        assertTrue("Expected ~4s source video, got ${totalVidMs}ms", totalVidMs in 3500L..4500L)

        // Frame-accurate trim 1.0s .. 3.0s -> ~2.0s
        val accurateOut = File(workDir, "trim_acc.mp4")
        videoToolbox.trimMedia(
            sourceFile = srcVid,
            sourceFormat = FileFormat.MP4,
            targetFormat = FileFormat.MP4,
            startMs = 1000L,
            endMs = 3000L,
            accurateReencode = true,
            quality = QualityPreset.FAST_COMPRESS,
            outputFile = accurateOut
        ) {}
        val accMs = videoToolbox.probeMediaDurationMs(accurateOut)
        assertTrue("Expected ~2s accurate trimmed video, got ${accMs}ms", accMs in 1600L..2500L)

        // Audio trim 0.5s .. 2.5s -> ~2.0s
        val srcAud = generateTestAudio(File(workDir, "trim_src.m4a"), durationSec = 4, toneHz = 523)
        val audOut = File(workDir, "trim_out.m4a")
        videoToolbox.trimMedia(
            sourceFile = srcAud,
            sourceFormat = FileFormat.M4A,
            targetFormat = FileFormat.M4A,
            startMs = 500L,
            endMs = 2500L,
            accurateReencode = false,
            quality = QualityPreset.RECOMMENDED,
            outputFile = audOut
        ) {}
        val audMs = videoToolbox.probeMediaDurationMs(audOut)
        assertTrue("Expected ~2s trimmed audio, got ${audMs}ms", audMs in 1600L..2600L)
    }

    @Test
    fun t5_mediaConcatMixedResolutionVideosAndAudio() = runBlocking {
        // Deliberately test mismatched resolutions (320x240 + 480x360) to verify seamless normalize fallback
        val clipA = generateTestVideo(File(workDir, "concat_a.mp4"), 320, 240, durationSec = 2, toneHz = 440)
        val clipB = generateTestVideo(File(workDir, "concat_b.mp4"), 480, 360, durationSec = 2, toneHz = 660)
        val mergedVid = File(workDir, "concat_vid.mp4")

        videoToolbox.concatMedia(
            sources = listOf(clipA, clipB),
            targetFormat = FileFormat.MP4,
            quality = QualityPreset.FAST_COMPRESS,
            outputFile = mergedVid
        ) {}
        assertTrue(mergedVid.exists() && mergedVid.length() > 2048L)
        val mergedVidMs = videoToolbox.probeMediaDurationMs(mergedVid)
        assertTrue("Expected ~4s merged video, got ${mergedVidMs}ms", abs(mergedVidMs - 4000L) < 900L)

        // Audio concatenation (2s + 2s -> ~4s MP3)
        val audA = generateTestAudio(File(workDir, "concat_a.m4a"), durationSec = 2, toneHz = 440)
        val audB = generateTestAudio(File(workDir, "concat_b.m4a"), durationSec = 2, toneHz = 587)
        val mergedAud = File(workDir, "concat_aud.mp3")
        videoToolbox.concatMedia(
            sources = listOf(audA, audB),
            targetFormat = FileFormat.MP3,
            quality = QualityPreset.RECOMMENDED,
            outputFile = mergedAud
        ) {}
        assertTrue(mergedAud.exists() && mergedAud.length() > 2048L)
        val mergedAudMs = videoToolbox.probeMediaDurationMs(mergedAud)
        assertTrue("Expected ~4s merged audio, got ${mergedAudMs}ms", abs(mergedAudMs - 4000L) < 900L)
    }
}
