package com.omniformat.app

import com.omniformat.app.data.engine.MediaConverter
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.QualityPreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MediaConverterPlanTest {

    private val converter = MediaConverter()
    private val dummyIn = File("input.mkv")
    private val dummyOut = File("output.mp4")

    @Test
    fun `video to mp4 plans hardware mediacodec with mpeg4 fallback and lossless remux`() {
        val plans = converter.buildPlans(
            source = dummyIn,
            sourceFormat = FileFormat.MKV,
            targetFormat = FileFormat.MP4,
            quality = QualityPreset.RECOMMENDED,
            output = dummyOut
        )
        assertEquals(4, plans.size)
        assertEquals("h264_mediacodec/mp4/nv12", plans[0].label)
        assertEquals("h264_mediacodec/mp4/yuv420p", plans[1].label)
        assertEquals("libx264-mp4", plans[2].label)
        assertEquals("mpeg4-mp4", plans[3].label)
        assertTrue(plans[0].args.contains("h264_mediacodec"))
        assertTrue(plans[2].args.contains("libx264"))
        assertTrue(plans[3].args.contains("mpeg4"))

        val losslessPlans = converter.buildPlans(
            source = dummyIn,
            sourceFormat = FileFormat.MKV,
            targetFormat = FileFormat.MP4,
            quality = QualityPreset.LOSSLESS,
            output = dummyOut
        )
        assertEquals("remux-copy-mp4", losslessPlans[0].label)
        assertTrue(losslessPlans[0].args.contains("copy"))
    }

    @Test
    fun `video to gif and apng use expected filters`() {
        val plans = converter.buildPlans(
            source = dummyIn,
            sourceFormat = FileFormat.MP4,
            targetFormat = FileFormat.GIF,
            quality = QualityPreset.FAST_COMPRESS,
            output = File("out.gif")
        )
        assertEquals(1, plans.size)
        val filterArg = plans[0].args[plans[0].args.indexOf("-vf") + 1]
        assertTrue(filterArg.contains("palettegen"))
        assertTrue(filterArg.contains("paletteuse"))

        val apngPlans = converter.buildPlans(
            source = dummyIn,
            sourceFormat = FileFormat.MP4,
            targetFormat = FileFormat.APNG,
            quality = QualityPreset.RECOMMENDED,
            output = File("out.apng")
        )
        assertEquals(1, apngPlans.size)
        assertTrue(apngPlans[0].args.contains("apng"))
    }

    @Test
    fun `audio extraction and new audio codecs produce expected ffmpeg args`() {
        val plans = converter.buildPlans(
            source = dummyIn,
            sourceFormat = FileFormat.MKV,
            targetFormat = FileFormat.MP3,
            quality = QualityPreset.LOSSLESS,
            output = File("out.mp3")
        )
        assertEquals(1, plans.size)
        assertTrue(plans[0].args.contains("-vn"))
        assertTrue(plans[0].args.contains("libmp3lame"))
        assertTrue(plans[0].args.contains("320k"))

        val amrPlans = converter.buildPlans(
            source = File("in.wav"),
            sourceFormat = FileFormat.WAV,
            targetFormat = FileFormat.AMR,
            quality = QualityPreset.RECOMMENDED,
            output = File("out.amr")
        )
        assertTrue(amrPlans[0].args.contains("libopencore_amrnb"))
        assertTrue(amrPlans[0].args.contains("8000"))

        val opusPlans = converter.buildPlans(
            source = File("in.wav"),
            sourceFormat = FileFormat.WAV,
            targetFormat = FileFormat.OPUS,
            quality = QualityPreset.RECOMMENDED,
            output = File("out.opus")
        )
        assertTrue(opusPlans[0].args.contains("libopus"))
    }
}
