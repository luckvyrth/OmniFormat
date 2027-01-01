package com.omniformat.app

import com.omniformat.app.data.engine.ImageTargetSizeEngine
import com.omniformat.app.data.engine.LongImagePdfEngine
import com.omniformat.app.data.engine.MediaConverter
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.ImageEditOptions
import com.omniformat.app.domain.model.QualityPreset
import com.omniformat.app.domain.model.VideoCropAspect
import com.omniformat.app.domain.model.VideoRotationOption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class V110Batch2AUnitTest {

    @Test
    fun imageTargetSize_supportsOnlyLossyFormatsAndBoundsScaleFactor() {
        assertTrue(ImageTargetSizeEngine.supportsTargetSizeKb(FileFormat.JPG))
        assertTrue(ImageTargetSizeEngine.supportsTargetSizeKb(FileFormat.WEBP))
        assertTrue(ImageTargetSizeEngine.supportsTargetSizeKb(FileFormat.HEIC))
        assertFalse(ImageTargetSizeEngine.supportsTargetSizeKb(FileFormat.PNG))
        assertFalse(ImageTargetSizeEngine.supportsTargetSizeKb(FileFormat.PDF))
        assertFalse(ImageTargetSizeEngine.supportsTargetSizeKb(null))

        // Scale factor always stays cleanly bounded in [0.45, 0.85] even for extreme ratios
        val tinyTarget = ImageTargetSizeEngine.computeNextScaleFactor(currentBytes = 5_000_000L, targetBytes = 10_000L)
        assertTrue("Expected scale >= 0.45, got $tinyTarget", tinyTarget in 0.45f..0.85f)
        val slightOver = ImageTargetSizeEngine.computeNextScaleFactor(currentBytes = 210_000L, targetBytes = 200_000L)
        assertTrue("Expected scale <= 0.85, got $slightOver", slightOver in 0.45f..0.85f)
        val invalid = ImageTargetSizeEngine.computeNextScaleFactor(currentBytes = 0L, targetBytes = 100_000L)
        assertTrue("Zero currentBytes must return safe fallback", invalid in 0.45f..0.85f)

        // Setting targetSizeKb or splitLongImageToA4Pages activates hasAnyTransform
        assertTrue(ImageEditOptions(targetSizeKb = 200).hasAnyTransform)
        assertTrue(ImageEditOptions(splitLongImageToA4Pages = true).hasAnyTransform)
    }

    @Test
    fun longImagePdf_detectsTallImagesAndSnapsCutToWhitespaceGaps() {
        assertFalse(LongImagePdfEngine.isLongImage(1080, 1080))
        assertFalse(LongImagePdfEngine.isLongImage(1920, 1080))
        assertFalse(LongImagePdfEngine.isLongImage(1080, 1600)) // 1.48x
        assertTrue(LongImagePdfEngine.isLongImage(1080, 2400))  // 2.22x
        assertFalse(LongImagePdfEngine.isLongImage(0, 3000))

        // 1. White background vs black text row energy
        val w = 200
        val blankWhiteRow = IntArray(w) { 0xFFFFFFFF.toInt() }
        val darkModeBlankRow = IntArray(w) { 0xFF121418.toInt() }
        val transparentBlankRow = IntArray(w) { 0x00000000 }
        val textOnWhiteRow = IntArray(w) { x -> if (x % 6 < 3) 0xFF111111.toInt() else 0xFFFFFFFF.toInt() }
        val textOnDarkRow = IntArray(w) { x -> if (x % 6 < 3) 0xFFEEEEEE.toInt() else 0xFF121418.toInt() }
        // Regression test: black text on transparent background must still show high energy!
        val blackTextOnTransparent = IntArray(w) { x -> if (x % 6 < 3) 0xFF000000.toInt() else 0x00000000 }

        assertEquals(0f, LongImagePdfEngine.computeRowGradientEnergy(blankWhiteRow, w), 0.01f)
        assertEquals(0f, LongImagePdfEngine.computeRowGradientEnergy(darkModeBlankRow, w), 0.01f)
        assertEquals(0f, LongImagePdfEngine.computeRowGradientEnergy(transparentBlankRow, w), 0.01f)
        assertTrue(LongImagePdfEngine.computeRowGradientEnergy(textOnWhiteRow, w) > 50f)
        assertTrue(LongImagePdfEngine.computeRowGradientEnergy(textOnDarkRow, w) > 50f)
        assertTrue(
            "Transparent-background black text must yield high energy so cuts never slice it",
            LongImagePdfEngine.computeRowGradientEnergy(blackTextOnTransparent, w) > 50f
        )

        // 2. Optimal cut avoids text line at bottom (rows 70..99) and picks clean gap (rows 40..55)
        val energies = FloatArray(100) { idx ->
            when {
                idx in 40..55 -> 0.0f   // clean whitespace gap between paragraphs
                else -> 65.0f           // text rows
            }
        }
        val chosen = LongImagePdfEngine.findOptimalCutOffset(energies, 0, 99)
        assertTrue("Expected cut inside clean whitespace band [41..54], got $chosen", chosen in 41..54)
    }

    @Test
    fun mediaConverter_buildsDenoiseAndVideoTransformFiltersAndDisablesStreamCopy() {
        val converter = MediaConverter()

        // 1. Denoise runs BEFORE loudnorm & volume
        val af = converter.buildAudioSpeedVolumeFilter(
            speed = 1.25f,
            volumePercent = 120,
            fadeInSec = 1.0f,
            fadeOutSec = 1.0f,
            normalizeLoudness = true,
            denoise = true,
            expectedOutputDurationMs = 10_000L
        )
        assertNotNull(af)
        val denoiseIdx = af!!.indexOf("afftdn")
        val loudnormIdx = af.indexOf("loudnorm")
        val volumeIdx = af.indexOf("volume=")
        val fadeOutIdx = af.indexOf("afade=t=out")
        assertTrue("Expected highpass+lowpass+afftdn in $af", af.contains("highpass=f=85") && denoiseIdx >= 0)
        assertTrue("Denoise must run BEFORE loudnorm ($af)", denoiseIdx < loudnormIdx)
        assertTrue("loudnorm must run BEFORE volume ($af)", loudnormIdx < volumeIdx)
        assertTrue("volume must run BEFORE fadeOut ($af)", volumeIdx < fadeOutIdx)

        // 2. Video transform puts transpose BEFORE even-aligned crop
        assertNull(converter.buildVideoTransformFilter(VideoRotationOption.NONE, VideoCropAspect.NONE))
        val vf = converter.buildVideoTransformFilter(VideoRotationOption.ROTATE_90_CW, VideoCropAspect.RATIO_16_9)
        assertNotNull(vf)
        assertTrue(vf!!.startsWith("transpose=1,crop="))
        assertTrue("Crop must enforce even dimensions via trunc(.../2)*2", vf.contains("/2)*2"))

        val vf180 = converter.buildVideoTransformFilter(VideoRotationOption.ROTATE_180, VideoCropAspect.NONE)
        assertEquals("transpose=1,transpose=1", vf180)

        // 3. Enabling rotation/crop or denoise MUST disable lossless remux stream copy
        val dummySrc = File("sample.mp4")
        val dummyOut = File("sample.mkv")
        val remuxPlans = converter.buildPlans(
            source = dummySrc,
            sourceFormat = FileFormat.MP4,
            targetFormat = FileFormat.MKV,
            quality = QualityPreset.LOSSLESS,
            output = dummyOut,
            probedVideoCodec = "h264",
            probedAudioCodec = "aac",
            videoRotation = VideoRotationOption.ROTATE_90_CCW
        )
        assertTrue(
            "Video rotation must disable remux-copy plan",
            remuxPlans.none { it.label.startsWith("remux-copy") }
        )
        assertTrue(
            "Video rotation filter must appear in -vf",
            remuxPlans.first().args.joinToString(" ").contains("transpose=2")
        )

        // 4. Silent video with audioDenoise=true must NOT attach -af
        val silentPlans = converter.buildPlans(
            source = dummySrc,
            sourceFormat = FileFormat.MP4,
            targetFormat = FileFormat.MP4,
            quality = QualityPreset.RECOMMENDED,
            output = dummyOut,
            audioDenoise = true,
            hasAudioStream = false
        )
        assertTrue(
            "Silent video must never attach -af even when audioDenoise is true",
            silentPlans.none { it.args.contains("-af") }
        )
    }
}
