package com.omniformat.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFprobeKit
import com.arthenica.ffmpegkit.ReturnCode
import com.omniformat.app.data.engine.ImageConverter
import com.omniformat.app.data.engine.MediaConverter
import com.omniformat.app.data.engine.VideoToolbox
import com.omniformat.app.data.history.RecipeRepository
import com.omniformat.app.domain.model.ConversionRecipe
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.ImageEditOptions
import com.omniformat.app.domain.model.QualityPreset
import com.omniformat.app.domain.model.ToolWorkspaceId
import com.omniformat.app.domain.model.VideoCropAspect
import com.omniformat.app.domain.model.VideoRotationOption
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Random
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Physical end-to-end instrumented tests for v1.1.0 Batch 2A (normal + devil edge samples):
 * 1. Image target-KB binary search & smart downscale (JPG, WebP, alpha matte, extreme 12 KB budget)
 * 2. Tall screenshot smart A4 PDF pagination (region decoder, whitespace cut anti-slicing, normal photo guard)
 * 3. Video rotation + centered aspect crop + odd-dimension (173x131) devil sample
 * 4. Meeting voice denoise real PCM16 noise-floor attenuation + silent video guardrail
 * 5. Recipe JSON round-trip persistence for all new v1.1.0 fields
 */
@RunWith(AndroidJUnit4::class)
class V110Batch2AInstrumentedTest {

    private lateinit var workDir: File
    private val mediaConverter = MediaConverter()
    private val imageConverter = ImageConverter()
    private val videoToolbox = VideoToolbox(mediaConverter)

    @Before
    fun setup() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        workDir = File(ctx.cacheDir, "v110_batch2a_${System.nanoTime()}").apply { mkdirs() }
    }

    @After
    fun teardown() {
        workDir.deleteRecursively()
    }

    @Test
    fun test1_imageTargetKbCompression_jpgWebpAlphaAndExtremeBudget() = runBlocking {
        // High-entropy 1400x1050 noisy color image that naturally compresses to > 450 KB at Q90
        val noisyPng = File(workDir, "noisy_photo.png")
        val bmp = Bitmap.createBitmap(1400, 1050, Bitmap.Config.ARGB_8888)
        val rng = Random(42L)
        val row = IntArray(1400)
        for (y in 0 until 1050) {
            for (x in 0 until 1400) {
                val r = ((x * 3 + y) xor rng.nextInt(180)) and 0xFF
                val g = ((y * 5) xor rng.nextInt(180)) and 0xFF
                val b = ((x + y * 2) xor rng.nextInt(180)) and 0xFF
                row[x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
            bmp.setPixels(row, 0, 1400, 0, y, 1400, 1)
        }
        FileOutputStream(noisyPng).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()

        // 1A. Compress to <= 120 KB JPG
        val outJpg = File(workDir, "target_120k.jpg")
        imageConverter.convertSingleImage(
            sourceFile = noisyPng,
            sourceFormat = FileFormat.PNG,
            targetFormat = FileFormat.JPG,
            quality = QualityPreset.RECOMMENDED,
            outputFile = outJpg,
            editOptions = ImageEditOptions(targetSizeKb = 120),
            onProgress = {}
        )
        assertTrue("JPG must exist and be non-empty", outJpg.exists() && outJpg.length() > 1024L)
        assertTrue(
            "JPG size ${outJpg.length()} exceeded 120 KB budget",
            outJpg.length() <= 120L * 1024L
        )
        val decodedJpg = BitmapFactory.decodeFile(outJpg.absolutePath)
        assertNotNull("Compressed JPG must decode cleanly", decodedJpg)
        assertTrue(decodedJpg!!.width >= 64 && decodedJpg.height >= 64)
        decodedJpg.recycle()

        // 1B. Compress to <= 100 KB WebP
        val outWebp = File(workDir, "target_100k.webp")
        imageConverter.convertSingleImage(
            sourceFile = noisyPng,
            sourceFormat = FileFormat.PNG,
            targetFormat = FileFormat.WEBP,
            quality = QualityPreset.RECOMMENDED,
            outputFile = outWebp,
            editOptions = ImageEditOptions(targetSizeKb = 100),
            onProgress = {}
        )
        assertTrue("WebP must fit within 100 KB (actual=${outWebp.length()})", outWebp.length() in 512L..(100L * 1024L))
        val decodedWebp = BitmapFactory.decodeFile(outWebp.absolutePath)
        assertNotNull(decodedWebp)
        decodedWebp!!.recycle()

        // 1C. Devil sample: transparent PNG with custom blue matte compressed to <= 60 KB JPG (no black block)
        val alphaPng = File(workDir, "alpha_logo.png")
        val alphaBmp = Bitmap.createBitmap(900, 900, Bitmap.Config.ARGB_8888)
        alphaBmp.eraseColor(Color.TRANSPARENT)
        val c = Canvas(alphaBmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.RED }
        c.drawCircle(450f, 450f, 260f, p)
        FileOutputStream(alphaPng).use { alphaBmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        alphaBmp.recycle()

        val outAlphaJpg = File(workDir, "alpha_60k.jpg")
        imageConverter.convertSingleImage(
            sourceFile = alphaPng,
            sourceFormat = FileFormat.PNG,
            targetFormat = FileFormat.JPG,
            quality = QualityPreset.RECOMMENDED,
            outputFile = outAlphaJpg,
            editOptions = ImageEditOptions(targetSizeKb = 60, matteBackgroundArgb = 0xFF1D4ED8L),
            onProgress = {}
        )
        assertTrue("Alpha JPG must fit within 60 KB", outAlphaJpg.length() in 512L..(60L * 1024L))
        val decAlpha = BitmapFactory.decodeFile(outAlphaJpg.absolutePath)!!
        val cornerPx = decAlpha.getPixel(5, 5)
        assertTrue("Corner must reflect blue matte (B > R + 80), got #${Integer.toHexString(cornerPx)}", Color.blue(cornerPx) > Color.red(cornerPx) + 80)
        decAlpha.recycle()

        // 1D. Devil sample: extreme 12 KB budget must terminate cleanly & yield decodable JPEG
        val outTiny = File(workDir, "target_12k.jpg")
        imageConverter.convertSingleImage(
            sourceFile = noisyPng,
            sourceFormat = FileFormat.PNG,
            targetFormat = FileFormat.JPG,
            quality = QualityPreset.FAST_COMPRESS,
            outputFile = outTiny,
            editOptions = ImageEditOptions(targetSizeKb = 12),
            onProgress = {}
        )
        assertTrue("Extreme 12 KB target must produce valid file", outTiny.exists() && outTiny.length() in 256L..(14L * 1024L))
        val decTiny = BitmapFactory.decodeFile(outTiny.absolutePath)
        assertNotNull("Extreme 12 KB output must remain decodable", decTiny)
        decTiny!!.recycle()
    }

    @Test
    fun test2_longScreenshotSmartA4Pagination_avoidsSlicingTextAndGuardsNormalPhotos() = runBlocking {
        // 800 x 5600 tall synthetic screenshot with bold dark text stripes separated by clean white gaps
        val tallPng = File(workDir, "tall_chat.png")
        val tallW = 800
        val tallH = 5600
        val tallBmp = Bitmap.createBitmap(tallW, tallH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(tallBmp)
        canvas.drawColor(Color.WHITE)
        val textPaint = Paint().apply { color = Color.BLACK; strokeWidth = 14f }
        // Draw dashed text-like bars every 90 px (36 px tall bar + 54 px clean whitespace gap)
        var y = 40
        while (y < tallH - 60) {
            var x = 60
            while (x < tallW - 80) {
                canvas.drawRect(x.toFloat(), y.toFloat(), (x + 28).toFloat(), (y + 34).toFloat(), textPaint)
                x += 42
            }
            y += 90
        }
        FileOutputStream(tallPng).use { tallBmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        tallBmp.recycle()

        val outPdf = File(workDir, "tall_paginated.pdf")
        imageConverter.convertSingleImage(
            sourceFile = tallPng,
            sourceFormat = FileFormat.PNG,
            targetFormat = FileFormat.PDF,
            quality = QualityPreset.RECOMMENDED,
            outputFile = outPdf,
            editOptions = ImageEditOptions(splitLongImageToA4Pages = true),
            onProgress = {}
        )
        assertTrue("Paginated PDF must exist", outPdf.exists() && outPdf.length() > 2048L)

        ParcelFileDescriptor.open(outPdf, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            PdfRenderer(pfd).use { renderer ->
                assertTrue(
                    "800x5600 tall screenshot should paginate into >= 5 A4 pages, got ${renderer.pageCount}",
                    renderer.pageCount >= 5
                )
                // Render page 1 and verify portrait A4 aspect + clean white bottom margin (no sliced black bar at cut seam)
                renderer.openPage(0).use { page ->
                    assertEquals(595, page.width)
                    assertEquals(842, page.height)
                    val renderBmp = Bitmap.createBitmap(595, 842, Bitmap.Config.ARGB_8888)
                    renderBmp.eraseColor(Color.WHITE)
                    page.render(renderBmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    // Check bottom border area around y=820..830 (just inside/below content margin) has zero black ink
                    var darkCount = 0
                    for (pxX in 40 until 555) {
                        val px = renderBmp.getPixel(pxX, 825)
                        if (Color.red(px) < 80 && Color.green(px) < 80 && Color.blue(px) < 80) {
                            darkCount++
                        }
                    }
                    renderBmp.recycle()
                    assertEquals("Page bottom seam should be clean whitespace without sliced text", 0, darkCount)
                }
            }
        }

        // Devil guard: normal landscape 800x600 photo with splitLongImageToA4Pages=true must stay 1 landscape page
        val normalPng = File(workDir, "normal_photo.png")
        val normalBmp = Bitmap.createBitmap(800, 600, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.LTGRAY) }
        FileOutputStream(normalPng).use { normalBmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        normalBmp.recycle()

        val normalPdf = File(workDir, "normal_single.pdf")
        imageConverter.convertSingleImage(
            sourceFile = normalPng,
            sourceFormat = FileFormat.PNG,
            targetFormat = FileFormat.PDF,
            quality = QualityPreset.RECOMMENDED,
            outputFile = normalPdf,
            editOptions = ImageEditOptions(splitLongImageToA4Pages = true),
            onProgress = {}
        )
        ParcelFileDescriptor.open(normalPdf, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            PdfRenderer(pfd).use { renderer ->
                assertEquals("Normal aspect photo must remain 1 page", 1, renderer.pageCount)
                renderer.openPage(0).use { p0 ->
                    assertTrue("Landscape photo stays landscape A4", p0.width > p0.height)
                }
            }
        }
    }

    @Test
    fun test3_videoRotationAndCrop_withOddDimensionDevilSample() = runBlocking {
        // Generate a real 320x180 1.2s MP4 with audio
        val srcMp4 = File(workDir, "src_320x180.mp4")
        val genSession = FFmpegKit.executeWithArguments(
            arrayOf(
                "-hide_banner", "-y",
                "-f", "lavfi", "-i", "testsrc=duration=1.2:size=320x180:rate=15",
                "-f", "lavfi", "-i", "sine=frequency=600:duration=1.2",
                "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p",
                "-c:a", "aac", "-shortest", srcMp4.absolutePath
            )
        )
        assertTrue("Sample MP4 generation failed: ${genSession.output}", ReturnCode.isSuccess(genSession.returnCode))

        // 3A. Rotate 90° CW -> verify dimensions swap to 180x320
        val rotOut = File(workDir, "rot90.mp4")
        mediaConverter.convert(
            source = srcMp4,
            sourceFormat = FileFormat.MP4,
            targetFormat = FileFormat.MP4,
            quality = QualityPreset.FAST_COMPRESS,
            output = rotOut,
            videoRotation = VideoRotationOption.ROTATE_90_CW,
            onProgress = {}
        )
        assertTrue(rotOut.exists() && rotOut.length() > 1000L)
        val rotStream = FFprobeKit.getMediaInformation(rotOut.absolutePath).mediaInformation
            .streams.first { it.type.equals("video", ignoreCase = true) }
        assertEquals("Rotated width must be 180", 180L, rotStream.width.toLong())
        assertEquals("Rotated height must be 320", 320L, rotStream.height.toLong())

        // 3B. Rotate 90° CW + 1:1 square crop via VideoToolbox.trimMedia -> verify 180x180 square even dimensions
        val sqOut = File(workDir, "rot_crop_1x1.mp4")
        videoToolbox.trimMedia(
            sourceFile = srcMp4,
            sourceFormat = FileFormat.MP4,
            targetFormat = FileFormat.MP4,
            startMs = 0L,
            endMs = 1000L,
            accurateReencode = false, // Must auto-disable stream copy when rotation/crop is set!
            quality = QualityPreset.FAST_COMPRESS,
            outputFile = sqOut,
            videoRotation = VideoRotationOption.ROTATE_90_CW,
            videoCropAspect = VideoCropAspect.SQUARE,
            onProgress = {}
        )
        assertTrue(sqOut.exists() && sqOut.length() > 1000L)
        val sqStream = FFprobeKit.getMediaInformation(sqOut.absolutePath).mediaInformation
            .streams.first { it.type.equals("video", ignoreCase = true) }
        assertEquals("Square cropped video must have equal W and H", sqStream.width.toLong(), sqStream.height.toLong())
        assertEquals(0L, sqStream.width.toLong() % 2L)

        // 3C. Devil sample: odd-dimension 173x131 silent AVI -> 16:9 crop + rotate 180° + audioDenoise=true
        val oddAvi = File(workDir, "odd_silent_173x131.avi")
        val oddGen = FFmpegKit.executeWithArguments(
            arrayOf(
                "-hide_banner", "-y",
                "-f", "lavfi", "-i", "testsrc=duration=1.0:size=173x131:rate=12",
                "-an", "-c:v", "mpeg4", "-q:v", "5", oddAvi.absolutePath
            )
        )
        assertTrue("Odd AVI generation failed", ReturnCode.isSuccess(oddGen.returnCode))

        val oddOut = File(workDir, "odd_cropped_mp4.mp4")
        mediaConverter.convert(
            source = oddAvi,
            sourceFormat = FileFormat.AVI,
            targetFormat = FileFormat.MP4,
            quality = QualityPreset.FAST_COMPRESS,
            output = oddOut,
            audioDenoise = true, // Must be safely skipped on silent video
            videoRotation = VideoRotationOption.ROTATE_180,
            videoCropAspect = VideoCropAspect.RATIO_16_9,
            onProgress = {}
        )
        assertTrue("Odd silent video conversion must succeed", oddOut.exists() && oddOut.length() > 1000L)
        val oddStream = FFprobeKit.getMediaInformation(oddOut.absolutePath).mediaInformation
            .streams.first { it.type.equals("video", ignoreCase = true) }
        assertEquals("Output width must be even", 0L, oddStream.width.toLong() % 2L)
        assertEquals("Output height must be even", 0L, oddStream.height.toLong() % 2L)
        assertTrue("16:9 aspect ratio expected, got ${oddStream.width}x${oddStream.height}", oddStream.width.toFloat() / oddStream.height.toFloat() > 1.65f)
    }

    @Test
    fun test4_meetingVoiceDenoise_attenuatesHumAndNoiseWhilePreservingVoice() = runBlocking {
        // Synthesize 3.0s 16kHz mono PCM16 WAV:
        // - 0.0..1.5s: 50Hz AC hum + high-frequency noise (pure noise floor)
        // - 1.5..3.0s: 1000Hz voice tone + same noise
        val sampleRate = 16000
        val totalSamples = sampleRate * 3
        val pcm = ShortArray(totalSamples)
        val rng = Random(77L)
        for (i in 0 until totalSamples) {
            val t = i.toDouble() / sampleRate
            val hum50 = 4500.0 * sin(2.0 * PI * 50.0 * t)
            val hiss = (rng.nextDouble() * 2.0 - 1.0) * 1800.0
            val voice = if (t >= 1.5) 11000.0 * sin(2.0 * PI * 1000.0 * t) else 0.0
            pcm[i] = (hum50 + hiss + voice).toInt().coerceIn(-32767, 32767).toShort()
        }
        val noisyWav = File(workDir, "meeting_noisy.wav")
        writeMonoPcm16Wav(noisyWav, pcm, sampleRate)

        val cleanWav = File(workDir, "meeting_clean.wav")
        mediaConverter.convert(
            source = noisyWav,
            sourceFormat = FileFormat.WAV,
            targetFormat = FileFormat.WAV,
            quality = QualityPreset.LOSSLESS,
            output = cleanWav,
            audioDenoise = true,
            onProgress = {}
        )
        assertTrue("Denoised WAV must exist", cleanWav.exists() && cleanWav.length() > 1000L)

        val outPcm = readPcm16Samples(cleanWav)
        assertTrue("Expected enough PCM samples, got ${outPcm.size}", outPcm.size >= sampleRate * 2)

        // Measure noise-only segment (0.4s .. 1.3s) RMS before vs after denoise
        val inNoiseRms = computeRms(pcm, (sampleRate * 0.4).toInt(), (sampleRate * 1.3).toInt())
        val outNoiseRms = computeRms(outPcm, (sampleRate * 0.4).toInt(), (sampleRate * 1.3).toInt())
        val outVoiceRms = computeRms(outPcm, (sampleRate * 1.7).toInt(), (sampleRate * 2.7).toInt())

        assertTrue(
            "Denoise must significantly cut 50Hz hum & hiss floor (in=$inNoiseRms, out=$outNoiseRms)",
            outNoiseRms < inNoiseRms * 0.45
        )
        assertTrue(
            "Voice band (1kHz) must remain clearly preserved above noise floor (voice=$outVoiceRms, noise=$outNoiseRms)",
            outVoiceRms > outNoiseRms * 3.0 && outVoiceRms > 2000.0
        )
    }

    @Test
    fun test5_recipeJsonRoundTripPersistsAllV110Fields() {
        val original = ConversionRecipe(
            id = "custom_v110_test",
            name = "GovForm 200KB + Denoise",
            toolId = ToolWorkspaceId.CATEGORY_IMAGE,
            targetFormat = FileFormat.JPG,
            imageEditOptions = ImageEditOptions(
                targetSizeKb = 200,
                splitLongImageToA4Pages = true
            ),
            audioDenoise = true,
            videoRotation = VideoRotationOption.ROTATE_90_CW,
            videoCropAspect = VideoCropAspect.RATIO_9_16
        )
        val json = RecipeRepository.toJson(original)
        val restored = RecipeRepository.fromJson(json)
        assertNotNull(restored)
        assertEquals(200, restored!!.imageEditOptions.targetSizeKb)
        assertTrue(restored.imageEditOptions.splitLongImageToA4Pages)
        assertTrue(restored.audioDenoise)
        assertEquals(VideoRotationOption.ROTATE_90_CW, restored.videoRotation)
        assertEquals(VideoCropAspect.RATIO_9_16, restored.videoCropAspect)
    }

    private fun writeMonoPcm16Wav(file: File, samples: ShortArray, sampleRate: Int) {
        val dataSize = samples.size * 2
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(36 + dataSize)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16)
            putShort(1) // PCM
            putShort(1) // mono
            putInt(sampleRate)
            putInt(sampleRate * 2)
            putShort(2)
            putShort(16)
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(dataSize)
        }
        val body = ByteBuffer.allocate(dataSize).order(ByteOrder.LITTLE_ENDIAN)
        samples.forEach { body.putShort(it) }
        FileOutputStream(file).use { fos ->
            fos.write(header.array())
            fos.write(body.array())
        }
    }

    private fun readPcm16Samples(wavFile: File): ShortArray {
        val bytes = wavFile.readBytes()
        // Locate "data" subchunk safely (FFmpeg may write LIST/INFO metadata chunks before data)
        var offset = 12
        while (offset + 8 <= bytes.size) {
            val id = String(bytes, offset, 4, Charsets.US_ASCII)
            val chunkSize = ByteBuffer.wrap(bytes, offset + 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
            if (id == "data") {
                val start = offset + 8
                val avail = (bytes.size - start).coerceAtMost(chunkSize.coerceAtLeast(0))
                val count = avail / 2
                val bb = ByteBuffer.wrap(bytes, start, count * 2).order(ByteOrder.LITTLE_ENDIAN)
                return ShortArray(count) { bb.short }
            }
            offset += 8 + chunkSize + (chunkSize and 1)
        }
        error("No data chunk found in WAV")
    }

    private fun computeRms(samples: ShortArray, fromIdx: Int, toIdx: Int): Double {
        val start = fromIdx.coerceIn(0, samples.lastIndex)
        val end = toIdx.coerceIn(start + 1, samples.size)
        var sumSq = 0.0
        for (i in start until end) {
            val v = samples[i].toDouble()
            sumSq += v * v
        }
        return sqrt(sumSq / (end - start).coerceAtLeast(1))
    }
}
