package com.omniformat.app

import com.omniformat.app.data.engine.AnimatedWebpEncoder
import com.omniformat.app.data.engine.MediaConverter
import com.omniformat.app.data.engine.VideoToolbox
import com.omniformat.app.data.io.FormatSniffer
import com.omniformat.app.domain.model.AppLanguage
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.ImageEditOptions
import com.omniformat.app.domain.model.ImportedFileItem
import com.omniformat.app.domain.model.MediaCategory
import com.omniformat.app.domain.model.ToolWorkspaceId
import com.omniformat.app.domain.model.spec
import com.omniformat.app.domain.routing.FormatRouter
import com.omniformat.app.domain.routing.RoutePlanner
import com.omniformat.app.ui.theme.stringsForLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class PackageBRegressionTest {

    @Test
    fun `rare audio and video formats sniff cleanly and route to standard targets`() {
        assertEquals(93, FileFormat.entries.size)

        // APE: "MAC "
        assertEquals(FileFormat.APE, FormatSniffer.detectFromMagic("MAC \u0000\u0000\u0000\u0000".toByteArray()))
        // WavPack: "wvpk"
        assertEquals(FileFormat.WV, FormatSniffer.detectFromMagic("wvpk\u0000\u0000\u0000\u0000".toByteArray()))
        // TTA: "TTA1" and "TTA2"
        assertEquals(FileFormat.TTA, FormatSniffer.detectFromMagic("TTA1\u0000\u0000\u0000\u0000".toByteArray()))
        assertEquals(FileFormat.TTA, FormatSniffer.detectFromMagic("TTA2\u0000\u0000\u0000\u0000".toByteArray()))
        // OGV: OggS + theora header
        val ogvMagic = ByteArray(40)
        "OggS".toByteArray().copyInto(ogvMagic, 0)
        "theora".toByteArray().copyInto(ogvMagic, 28)
        assertEquals(FileFormat.OGV, FormatSniffer.detectFromMagic(ogvMagic))
        // VOB: MPEG-2 Pack Start Code 00 00 01 BA
        val vobMagic = byteArrayOf(0x00, 0x00, 0x01, 0xBA.toByte(), 0x44, 0x00, 0x04, 0x00)
        assertEquals(FileFormat.VOB, FormatSniffer.detectFromMagic(vobMagic))

        // Routing verification for new formats + new targets (WEBP / SRT / VTT / ASS / HEIC)
        for (rareAudio in listOf(FileFormat.APE, FileFormat.WV, FileFormat.TTA)) {
            assertEquals(MediaCategory.AUDIO, rareAudio.category)
            val targets = FormatRouter.targetsFor(rareAudio)
            assertTrue("${rareAudio.label} should route to MP3", FileFormat.MP3 in targets)
            assertTrue("${rareAudio.label} should route to FLAC", FileFormat.FLAC in targets)
            assertEquals(listOf(rareAudio, FileFormat.MP3), RoutePlanner.findRoute(rareAudio, FileFormat.MP3))
        }

        for (rareVideo in listOf(FileFormat.OGV, FileFormat.VOB, FileFormat.MP4)) {
            val targets = FormatRouter.targetsFor(rareVideo)
            assertTrue("${rareVideo.label} should route to WEBP", FileFormat.WEBP in targets)
            assertTrue("${rareVideo.label} should route to SRT", FileFormat.SRT in targets)
            assertTrue("${rareVideo.label} should route to VTT", FileFormat.VTT in targets)
            assertTrue("${rareVideo.label} should route to ASS", FileFormat.ASS in targets)
        }

        assertTrue(FileFormat.HEIC in FormatRouter.targetsFor(FileFormat.PNG))
        assertTrue(FileFormat.HEIC in FormatRouter.targetsFor(FileFormat.JPG))
        assertTrue(FileFormat.WEBP in FormatRouter.targetsFor(FileFormat.GIF))
        assertTrue(FileFormat.WEBP in FormatRouter.targetsFor(FileFormat.APNG))
    }

    @Test
    fun `AnimatedWebpEncoder strips nested VP8X headers and writes spec-compliant RIFF container`() {
        fun buildFakeSingleWebpWithVp8x(vp8lBytes: ByteArray): ByteArray {
            val vp8x = ByteArray(18).apply {
                "VP8X".toByteArray().copyInto(this, 0)
                ByteBuffer.wrap(this, 4, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(10)
                this[8] = 0x10 // alpha flag
            }
            val vp8lChunkSize = 8 + vp8lBytes.size + (vp8lBytes.size and 1)
            val vp8l = ByteArray(vp8lChunkSize).apply {
                "VP8L".toByteArray().copyInto(this, 0)
                ByteBuffer.wrap(this, 4, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(vp8lBytes.size)
                vp8lBytes.copyInto(this, 8)
            }
            val payloadSize = 4 + vp8x.size + vp8l.size
            val out = ByteArrayOutputStream()
            out.write("RIFF".toByteArray())
            out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(payloadSize).array())
            out.write("WEBP".toByteArray())
            out.write(vp8x)
            out.write(vp8l)
            return out.toByteArray()
        }

        val frame1 = AnimatedWebpEncoder.EncodedWebpFrame(
            webpBytes = buildFakeSingleWebpWithVp8x(byteArrayOf(0x2F, 0x01, 0x02, 0x03, 0x04)), // odd length 5 -> padded to 6
            width = 120,
            height = 80,
            durationMs = 100,
            hasAlpha = true
        )
        val frame2 = AnimatedWebpEncoder.EncodedWebpFrame(
            webpBytes = buildFakeSingleWebpWithVp8x(byteArrayOf(0x2F, 0x0A, 0x0B, 0x0C)),
            width = 120,
            height = 80,
            durationMs = 150,
            hasAlpha = true
        )

        val muxedOut = ByteArrayOutputStream()
        AnimatedWebpEncoder.muxAnimatedWebp(
            frames = listOf(frame1, frame2),
            canvasWidth = 120,
            canvasHeight = 80,
            hasAlpha = true,
            out = muxedOut
        )
        val bytes = muxedOut.toByteArray()
        assertEquals("RIFF", String(bytes, 0, 4, Charsets.US_ASCII))
        assertEquals("WEBP", String(bytes, 8, 4, Charsets.US_ASCII))
        val riffSize = ByteBuffer.wrap(bytes, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
        assertEquals("RIFF size field must equal totalBytes - 8", bytes.size - 8, riffSize)

        // Walk top-level chunks: must be VP8X -> ANIM -> ANMF -> ANMF
        val topChunks = mutableListOf<String>()
        var pos = 12
        while (pos + 8 <= bytes.size) {
            val fourCc = String(bytes, pos, 4, Charsets.US_ASCII)
            val len = ByteBuffer.wrap(bytes, pos + 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
            topChunks += fourCc
            if (fourCc == "VP8X") {
                val flags = bytes[pos + 8].toInt() and 0xFF
                assertEquals("VP8X flags must set Animation (0x02) + Alpha (0x10)", 0x12, flags)
            }
            if (fourCc == "ANMF") {
                val innerPayload = String(bytes, pos + 24, len - 16, Charsets.ISO_8859_1)
                assertFalse("ANMF must NOT contain nested VP8X chunk", innerPayload.contains("VP8X"))
                assertTrue("ANMF must contain VP8L chunk", innerPayload.startsWith("VP8L"))
            }
            pos += 8 + len + (len and 1)
        }
        assertEquals(listOf("VP8X", "ANIM", "ANMF", "ANMF"), topChunks)
    }

    @Test
    fun `VideoToolbox subtitle path escaping and subtitle workspace dynamic targets work`() {
        val toolbox = VideoToolbox(MediaConverter())
        val escaped = toolbox.escapeSubtitleFilterPath("/storage/emulated/0/it's [sub]:a\\b.srt")
        assertEquals("/storage/emulated/0/it\\'s \\[sub\\]\\:a\\\\b.srt", escaped)

        val spec = ToolWorkspaceId.WORKFLOW_VIDEO_SUBTITLE.spec()
        val videoItem = ImportedFileItem("1", "clip.mp4", FileFormat.MP4, 1024, "1 KB")
        val subItem = ImportedFileItem("2", "zh.srt", FileFormat.SRT, 512, "512 B")

        assertEquals(
            listOf(FileFormat.SRT, FileFormat.VTT, FileFormat.ASS),
            spec.resolveTargets(listOf(videoItem))
        )
        assertEquals(
            listOf(FileFormat.MP4, FileFormat.MKV, FileFormat.MOV),
            spec.resolveTargets(listOf(videoItem, subItem))
        )

        // Default ImageEditOptions keeps matte white and multiSizeIco enabled without triggering hasAnyTransform
        val defaults = ImageEditOptions()
        assertEquals(0xFFFFFFFFL, defaults.matteBackgroundArgb)
        assertTrue(defaults.multiSizeIco)
        assertFalse(defaults.hasAnyTransform)
    }

    @Test
    fun `all 5 languages define non-blank Package B strings without ClassFormatError`() {
        for (lang in AppLanguage.entries) {
            val s = stringsForLanguage(lang)
            assertTrue(s.toolWsVideoSubtitleTitle.isNotBlank())
            assertTrue(s.toolWsVideoSubtitleDesc.isNotBlank())
            assertTrue(s.videoCompressModeLabel.isNotBlank())
            assertTrue(s.videoCompressModeResolution.isNotBlank())
            assertTrue(s.videoCompressModeTargetSize.isNotBlank())
            assertTrue(s.videoTargetSizeMbLabel.isNotBlank())
            assertTrue(s.videoSubtitleModeLabel.isNotBlank())
            assertTrue(s.videoSubtitleSoftMux.isNotBlank())
            assertTrue(s.videoSubtitleBurnIn.isNotBlank())
            assertTrue(s.imgOptMatteTitle.isNotBlank())
            assertTrue(s.imgOptMatteWhite.isNotBlank())
            assertTrue(s.imgOptMatteBlack.isNotBlank())
            assertTrue(s.imgOptMatteGray.isNotBlank())
            assertTrue(s.imgOptMatteCustom.isNotBlank())
            assertTrue(s.imgOptMultiSizeIco.isNotBlank())
        }
    }
}
