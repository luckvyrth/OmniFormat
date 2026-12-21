package com.omniformat.app

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.ReturnCode
import com.omniformat.app.data.engine.DocumentConverter
import com.omniformat.app.data.engine.ImageConverter
import com.omniformat.app.data.engine.MediaConverter
import com.omniformat.app.data.engine.OfficeDocumentEngine
import com.omniformat.app.data.engine.OfflineOcrEngine
import com.omniformat.app.data.engine.PdfToolbox
import com.omniformat.app.data.engine.VideoToolbox
import com.omniformat.app.data.history.RecipeRepository
import com.omniformat.app.data.io.MediaStoreOutputWriter
import com.omniformat.app.data.preferences.UserPreferencesRepository
import com.omniformat.app.domain.model.ConversionRecipe
import com.omniformat.app.domain.model.ConversionTask
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.ImageEditOptions
import com.omniformat.app.domain.model.ImageGridMode
import com.omniformat.app.domain.model.PdfPageNumberFormat
import com.omniformat.app.domain.model.PdfPageNumberPosition
import com.omniformat.app.domain.model.QualityPreset
import com.omniformat.app.domain.model.TaskStatus
import com.omniformat.app.domain.model.ToolWorkspaceId
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Wave 3 Real-File End-to-End Instrumented Verification Suite (Content-Level Physical Assertions):
 * Covers prior 2A-2D + Wave 1 (2A-2C) + Wave 2 (3A-3C) + devil-sample edge cases on Android 16:
 * 1. Image batch watermark (alpha preservation + pixel diff) & single-pass EXIF-strip + watermark combo
 * 2. Animated GIF & Animated WebP custom FPS + maxWidth honoring & RIFF/ANIM verification
 * 3. Media speed/volume, EBU R128 loudnorm + afade head/tail PCM16 physics, 0.8s short-clip clamp, silent video guard
 * 4. PDF -> XLSX direct table extraction round-trip content assertion
 * 5. PDF batch page numbering (vector text, 90° rotated page, skip cover page, CJK Skia XObject, PdfRenderer check)
 * 6. Image square grid splitter (3x3 landscape color quadrant check + 3x1 odd-prime transparent PNG)
 * 7. Wave 1 recipe JSON round-trip (real org.json), batch ZIP share streaming + dedup, lifetime stats math
 */
@RunWith(AndroidJUnit4::class)
class Wave1To3EndToEndInstrumentedTest {

    private val ctx by lazy { InstrumentationRegistry.getInstrumentation().targetContext }
    private val imageConverter by lazy { ImageConverter() }
    private val mediaConverter by lazy { MediaConverter() }
    private val videoToolbox by lazy { VideoToolbox(mediaConverter) }
    private val pdfToolbox by lazy { PdfToolbox(ctx) }

    private fun newWorkDir(tag: String): File =
        File(ctx.cacheDir, "wave3_${tag}_${System.nanoTime()}").apply { mkdirs() }

    private fun createTransparentCenterPng(file: File, width: Int, height: Int, centerColor: Int): File {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.TRANSPARENT)
        val paint = Paint().apply { color = centerColor }
        canvas.drawRect(40f, 40f, (width - 40).toFloat(), (height - 40).toFloat(), paint)
        FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()
        return file
    }

    private fun createQuadrantPng(file: File, width: Int, height: Int): File {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val halfW = width / 2f
        val halfH = height / 2f
        val p = Paint()
        p.color = Color.rgb(235, 35, 35) // Top-Left Red
        canvas.drawRect(0f, 0f, halfW, halfH, p)
        p.color = Color.rgb(35, 220, 55) // Top-Right Green
        canvas.drawRect(halfW, 0f, width.toFloat(), halfH, p)
        p.color = Color.rgb(35, 80, 235) // Bottom-Left Blue
        canvas.drawRect(0f, halfH, halfW, height.toFloat(), p)
        p.color = Color.rgb(245, 225, 30) // Bottom-Right Yellow
        canvas.drawRect(halfW, halfH, width.toFloat(), height.toFloat(), p)
        FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()
        return file
    }

    private fun countDifferingPixels(
        a: Bitmap,
        b: Bitmap,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        channelThreshold: Int = 18
    ): Int {
        var diff = 0
        for (y in top until bottom) {
            for (x in left until right) {
                val pa = a.getPixel(x, y)
                val pb = b.getPixel(x, y)
                if (
                    abs(Color.red(pa) - Color.red(pb)) > channelThreshold ||
                    abs(Color.green(pa) - Color.green(pb)) > channelThreshold ||
                    abs(Color.blue(pa) - Color.blue(pb)) > channelThreshold
                ) {
                    diff++
                }
            }
        }
        return diff
    }

    /**
     * Parses a standard 16-bit signed PCM WAV file by scanning RIFF chunks until `"data"`
     * (handles optional `LIST`/`INFO` metadata chunks emitted by FFmpeg).
     */
    private fun readWavPcm16MonoOrInterleaved(file: File): Pair<Int, ShortArray> {
        val bytes = file.readBytes()
        assertTrue("WAV too small: ${bytes.size}", bytes.size > 44)
        assertEquals("RIFF", String(bytes, 0, 4, Charsets.US_ASCII))
        assertEquals("WAVE", String(bytes, 8, 4, Charsets.US_ASCII))
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var offset = 12
        var sampleRate = 44100
        var channels = 1
        while (offset + 8 <= bytes.size) {
            val chunkId = String(bytes, offset, 4, Charsets.US_ASCII)
            val chunkSize = bb.getInt(offset + 4)
            val payloadStart = offset + 8
            if (chunkId == "fmt " && payloadStart + 16 <= bytes.size) {
                channels = bb.getShort(payloadStart + 2).toInt().coerceAtLeast(1)
                sampleRate = bb.getInt(payloadStart + 4).coerceAtLeast(8000)
            } else if (chunkId == "data" && chunkSize > 0) {
                val safeBytes = chunkSize.coerceAtMost(bytes.size - payloadStart)
                val sampleCount = safeBytes / 2
                val samples = ShortArray(sampleCount)
                for (i in 0 until sampleCount) {
                    samples[i] = bb.getShort(payloadStart + i * 2)
                }
                return (sampleRate * channels) to samples
            }
            val padded = if (chunkSize % 2 == 1) chunkSize + 1 else chunkSize
            offset = payloadStart + padded
        }
        throw AssertionError("No PCM data chunk found in ${file.name}")
    }

    private fun rmsAmplitude(samples: ShortArray, startIdx: Int, endIdx: Int): Double {
        val s = startIdx.coerceIn(0, samples.size)
        val e = endIdx.coerceIn(s, samples.size)
        if (e <= s) return 0.0
        var sumSq = 0.0
        for (i in s until e) {
            val v = samples[i].toDouble()
            sumSq += v * v
        }
        return sqrt(sumSq / (e - s))
    }

    private fun peakAmplitude(samples: ShortArray, startIdx: Int, endIdx: Int): Int {
        val s = startIdx.coerceIn(0, samples.size)
        val e = endIdx.coerceIn(s, samples.size)
        var peak = 0
        for (i in s until e) {
            val v = abs(samples[i].toInt())
            if (v > peak) peak = v
        }
        return peak
    }

    @Test
    fun t1_imageBatchWatermarkAndSinglePassCombo(): Unit = runBlocking {
        val dir = newWorkDir("img_wm")
        try {
            // 1a. Batch image watermark on transparent PNG -> preserves alpha AND draws white watermark pixels
            val srcPng = createTransparentCenterPng(File(dir, "alpha_src.png"), 400, 300, Color.rgb(32, 110, 210))
            val outPng = File(dir, "alpha_watermarked.png")
            imageConverter.watermarkImage(
                sourceFile = srcPng,
                sourceFormat = FileFormat.PNG,
                targetFormat = FileFormat.PNG,
                text = "OMNI WATERMARK 水印",
                opacity = 0.65f,
                angleDegrees = -30f,
                fontSizeSp = 30f,
                tiled = true,
                colorArgb = 0xFFFFFFFFL,
                quality = QualityPreset.LOSSLESS,
                outputFile = outPng
            ) {}
            assertTrue(outPng.exists() && outPng.length() > 1024L)
            val srcBmp = BitmapFactory.decodeFile(srcPng.absolutePath)
            val wmBmp = BitmapFactory.decodeFile(outPng.absolutePath)
            assertNotNull(srcBmp)
            assertNotNull(wmBmp)
            try {
                assertEquals(400, wmBmp.width)
                assertEquals(300, wmBmp.height)
                assertTrue("PNG watermark output must preserve alpha", wmBmp.hasAlpha())
                // Top-left transparent margin corner should remain mostly transparent
                assertTrue("Outer transparent corner was unexpectedly opaque", Color.alpha(wmBmp.getPixel(2, 2)) < 25)
                val changedCenter = countDifferingPixels(srcBmp, wmBmp, 50, 50, 350, 250)
                assertTrue("Watermark pixels must visibly alter center area (changed=$changedCenter)", changedCenter > 300)
            } finally {
                srcBmp.recycle()
                wmBmp.recycle()
            }

            // 1b. Wave 1 2B single-pass combo: stripExif + watermarkText in convertSingleImage
            val srcJpg = File(dir, "photo_with_exif.jpg")
            val solidBmp = Bitmap.createBitmap(400, 300, Bitmap.Config.ARGB_8888).apply {
                eraseColor(Color.rgb(30, 42, 60))
            }
            FileOutputStream(srcJpg).use { solidBmp.compress(Bitmap.CompressFormat.JPEG, 95, it) }
            solidBmp.recycle()
            ExifInterface(srcJpg.absolutePath).apply {
                setAttribute(ExifInterface.TAG_MAKE, "OmniTestCam")
                setAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION, "TOP_SECRET_GPS")
                saveAttributes()
            }
            assertEquals("OmniTestCam", ExifInterface(srcJpg.absolutePath).getAttribute(ExifInterface.TAG_MAKE))

            val plainOut = File(dir, "plain_no_wm.jpg")
            imageConverter.convertSingleImage(
                sourceFile = srcJpg,
                sourceFormat = FileFormat.JPG,
                targetFormat = FileFormat.JPG,
                quality = QualityPreset.RECOMMENDED,
                outputFile = plainOut,
                editOptions = ImageEditOptions(imageQualityPercent = 90, stripExif = true)
            ) {}

            val comboOut = File(dir, "combo_exif_and_wm.jpg")
            imageConverter.convertSingleImage(
                sourceFile = srcJpg,
                sourceFormat = FileFormat.JPG,
                targetFormat = FileFormat.JPG,
                quality = QualityPreset.RECOMMENDED,
                outputFile = comboOut,
                editOptions = ImageEditOptions(
                    imageQualityPercent = 90,
                    stripExif = true,
                    watermarkText = "CONFIDENTIAL COMBO",
                    watermarkOpacity = 0.70f,
                    watermarkColorArgb = 0xFFFFFFFFL,
                    watermarkTiled = false
                )
            ) {}

            assertNull("Combo must strip EXIF Make", ExifInterface(comboOut.absolutePath).getAttribute(ExifInterface.TAG_MAKE))
            assertNull("Combo must strip EXIF description", ExifInterface(comboOut.absolutePath).getAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION))

            val plainBmp = BitmapFactory.decodeFile(plainOut.absolutePath)
            val comboBmp = BitmapFactory.decodeFile(comboOut.absolutePath)
            try {
                val comboDiff = countDifferingPixels(plainBmp, comboBmp, 20, 60, 380, 240)
                assertTrue(
                    "Single-pass combo watermark must NOT be bypassed by pureExifStrip (diff=$comboDiff)",
                    comboDiff > 250
                )
            } finally {
                plainBmp.recycle()
                comboBmp.recycle()
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun t2_animatedGifAndWebpCustomFpsWidth(): Unit = runBlocking {
        val dir = newWorkDir("anim")
        try {
            val srcMp4 = File(dir, "clip_640x360.mp4")
            val gen = FFmpegKit.executeWithArguments(
                arrayOf(
                    "-hide_banner", "-y",
                    "-f", "lavfi", "-i", "testsrc2=size=640x360:rate=24:duration=2",
                    "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=44100:duration=2",
                    "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p",
                    "-c:a", "aac", "-b:a", "96k",
                    srcMp4.absolutePath
                )
            )
            assertTrue("Failed generating test mp4: ${gen.output}", ReturnCode.isSuccess(gen.returnCode))

            // 2a. MP4 -> GIF with custom fps=8, maxWidth=320
            val outGif = File(dir, "custom_320.gif")
            mediaConverter.convert(
                source = srcMp4,
                sourceFormat = FileFormat.MP4,
                targetFormat = FileFormat.GIF,
                quality = QualityPreset.RECOMMENDED,
                output = outGif,
                animatedFps = 8,
                animatedMaxWidth = 320
            ) {}
            assertTrue(outGif.exists() && outGif.length() > 1024L)
            val gifHeader = outGif.inputStream().use { ByteArray(6).also { b -> it.read(b) } }
            val gifSig = String(gifHeader, Charsets.US_ASCII)
            assertTrue("Invalid GIF header: $gifSig", gifSig == "GIF89a" || gifSig == "GIF87a")
            val gifBounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(outGif.absolutePath, gifBounds)
            assertEquals("GIF must honor animatedMaxWidth=320", 320, gifBounds.outWidth)
            assertEquals("GIF height must preserve 16:9 aspect", 180, gifBounds.outHeight)

            // 2b. MP4 -> Animated WebP with custom fps=10, maxWidth=300
            val outWebp = File(dir, "custom_300.webp")
            mediaConverter.convert(
                source = srcMp4,
                sourceFormat = FileFormat.MP4,
                targetFormat = FileFormat.WEBP,
                quality = QualityPreset.RECOMMENDED,
                output = outWebp,
                animatedFps = 10,
                animatedMaxWidth = 300
            ) {}
            assertTrue(outWebp.exists() && outWebp.length() > 1024L)
            val webpBytes = outWebp.readBytes()
            val headerAscii = String(webpBytes, 0, minOf(webpBytes.size, 256), Charsets.ISO_8859_1)
            assertTrue("Missing RIFF/WEBP header", headerAscii.startsWith("RIFF") && headerAscii.contains("WEBP"))
            assertTrue("Missing ANIM/ANMF chunks for animated WebP", headerAscii.contains("ANIM") && headerAscii.contains("ANMF"))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val drawable = ImageDecoder.decodeDrawable(ImageDecoder.createSource(outWebp))
                assertTrue("Animated WebP must decode as AnimatedImageDrawable", drawable is AnimatedImageDrawable)
                assertTrue(
                    "Animated WebP width should match ~300px (got ${drawable.intrinsicWidth})",
                    drawable.intrinsicWidth in 298..302
                )
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun t3_mediaSpeedVolumeFadeLoudnormAndDevilSamples(): Unit = runBlocking {
        val dir = newWorkDir("audio_dsp")
        try {
            // Generate a real 3-second quiet 440Hz sine WAV at -24 dBFS
            val quietWav = File(dir, "quiet_3s.wav")
            val genQuiet = FFmpegKit.executeWithArguments(
                arrayOf(
                    "-hide_banner", "-y",
                    "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=44100:duration=3",
                    "-af", "volume=-24dB",
                    "-c:a", "pcm_s16le",
                    quietWav.absolutePath
                )
            )
            assertTrue("Failed generating quiet wav: ${genQuiet.output}", ReturnCode.isSuccess(genQuiet.returnCode))

            // 3a. 2.0x speed + 150% volume -> duration physically halved (~1500ms)
            val speedOut = File(dir, "speed_2x.m4a")
            mediaConverter.convert(
                source = quietWav,
                sourceFormat = FileFormat.WAV,
                targetFormat = FileFormat.M4A,
                quality = QualityPreset.RECOMMENDED,
                output = speedOut,
                mediaSpeed = 2.0f,
                mediaVolumePercent = 150
            ) {}
            val speedDur = videoToolbox.probeMediaDurationMs(speedOut)
            assertTrue("2.0x speed on 3s audio must yield ~1500ms (got ${speedDur}ms)", speedDur in 1100L..1950L)

            // 3b. Wave 2 3B Studio DSP: loudnorm (EBU R128) + 1.0s fade-in + 1.0s fade-out -> verify PCM16 waveform physics!
            val dspWav = File(dir, "dsp_fade_loudnorm.wav")
            mediaConverter.convert(
                source = quietWav,
                sourceFormat = FileFormat.WAV,
                targetFormat = FileFormat.WAV,
                quality = QualityPreset.LOSSLESS,
                output = dspWav,
                audioFadeInSec = 1.0f,
                audioFadeOutSec = 1.0f,
                audioNormalizeLoudness = true
            ) {}
            assertTrue(dspWav.exists() && dspWav.length() > 10_000L)

            val (inRate, inSamples) = readWavPcm16MonoOrInterleaved(quietWav)
            val (outRate, outSamples) = readWavPcm16MonoOrInterleaved(dspWav)
            val inMidRms = rmsAmplitude(inSamples, (inRate * 1.0).toInt(), (inRate * 2.0).toInt())
            val outMidRms = rmsAmplitude(outSamples, (outRate * 1.2).toInt(), (outRate * 1.8).toInt())
            val outHeadPeak = peakAmplitude(outSamples, 0, (outRate * 0.04).toInt())
            val outTailPeak = peakAmplitude(outSamples, (outSamples.size - outRate * 0.04).toInt(), outSamples.size)

            assertTrue("Quiet input RMS should be low (<3000), got $inMidRms", inMidRms < 3000.0)
            assertTrue(
                "EBU R128 loudnorm must significantly raise quiet -24dBFS audio (inRms=$inMidRms, outMidRms=$outMidRms)",
                outMidRms > inMidRms * 1.8
            )
            assertTrue(
                "afade=t=in must silence first 40ms even with loudnorm enabled (headPeak=$outHeadPeak, midRms=$outMidRms)",
                outHeadPeak < outMidRms * 0.30
            )
            assertTrue(
                "afade=t=out must silence last 40ms AFTER loudnorm (tailPeak=$outTailPeak, midRms=$outMidRms)",
                outTailPeak < outMidRms * 0.30
            )

            // 3c. Devil sample: 0.8s short audio trim with huge 4.0s fade-in + 4.0s fade-out + loudnorm
            val shortTrimOut = File(dir, "short_0p8s_fade.m4a")
            videoToolbox.trimMedia(
                sourceFile = quietWav,
                sourceFormat = FileFormat.WAV,
                targetFormat = FileFormat.M4A,
                startMs = 200L,
                endMs = 1000L,
                accurateReencode = false,
                quality = QualityPreset.RECOMMENDED,
                outputFile = shortTrimOut,
                audioFadeInSec = 4.0f,
                audioFadeOutSec = 4.0f,
                audioNormalizeLoudness = true
            ) {}
            val shortDur = videoToolbox.probeMediaDurationMs(shortTrimOut)
            assertTrue("0.8s short clip with 4s fades must succeed cleanly (got ${shortDur}ms)", shortDur in 500L..1200L)

            // 3d. Devil sample: silent video (NO audio stream) with speed 1.5x + volume 150% + loudnorm + fades
            val silentMp4 = File(dir, "silent_3s.mp4")
            val genSilent = FFmpegKit.executeWithArguments(
                arrayOf(
                    "-hide_banner", "-y",
                    "-f", "lavfi", "-i", "testsrc2=size=320x240:rate=24:duration=3",
                    "-an",
                    "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p",
                    silentMp4.absolutePath
                )
            )
            assertTrue("Failed generating silent mp4: ${genSilent.output}", ReturnCode.isSuccess(genSilent.returnCode))
            val silentSpeedOut = File(dir, "silent_speed_out.mp4")
            mediaConverter.convert(
                source = silentMp4,
                sourceFormat = FileFormat.MP4,
                targetFormat = FileFormat.MP4,
                quality = QualityPreset.FAST_COMPRESS,
                output = silentSpeedOut,
                mediaSpeed = 1.5f,
                mediaVolumePercent = 150,
                audioFadeInSec = 1.0f,
                audioFadeOutSec = 1.0f,
                audioNormalizeLoudness = true
            ) {}
            val silentOutDur = videoToolbox.probeMediaDurationMs(silentSpeedOut)
            assertTrue(
                "Silent video with speed=1.5x + audio DSP flags must succeed without -af crash (got ${silentOutDur}ms)",
                silentOutDur in 1400L..2500L
            )
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun t4_pdfToXlsxDirectTableExtraction(): Unit = runBlocking {
        val dir = newWorkDir("pdf_xlsx")
        try {
            PDFBoxResourceLoader.init(ctx.applicationContext)
            val docConverter = DocumentConverter(ctx, OfflineOcrEngine(ctx, imageConverter))
            val office = OfficeDocumentEngine(docConverter)

            val csv = File(dir, "sales.csv").apply {
                writeText(
                    "Product,Region,Units,Revenue\n" +
                        "AlphaSensor,Tokyo,120,9800\n" +
                        "BetaModule,Seoul,85,6450\n",
                    Charsets.UTF_8
                )
            }
            val srcXlsx = File(dir, "sales.xlsx")
            office.convertOffice(csv, FileFormat.CSV, FileFormat.XLSX, QualityPreset.RECOMMENDED, srcXlsx, "Sales") {}
            val tablePdf = File(dir, "sales_table.pdf")
            office.convertOffice(srcXlsx, FileFormat.XLSX, FileFormat.PDF, QualityPreset.RECOMMENDED, tablePdf, "Sales") {}

            val extractedXlsx = File(dir, "extracted_from_pdf.xlsx")
            office.convertOffice(tablePdf, FileFormat.PDF, FileFormat.XLSX, QualityPreset.RECOMMENDED, extractedXlsx, "Sales") {}
            assertTrue(extractedXlsx.exists() && extractedXlsx.length() > 1024L)

            val sheets = office.parseXlsxSheets(extractedXlsx)
            assertTrue("Extracted XLSX must contain at least 1 sheet", sheets.isNotEmpty())
            val allCellsText = sheets.flatMap { it.rows }.flatten().joinToString(" | ")
            assertTrue("Missing header 'Product' in PDF->XLSX cells: $allCellsText", allCellsText.contains("Product"))
            assertTrue("Missing value 'AlphaSensor' in PDF->XLSX cells: $allCellsText", allCellsText.contains("AlphaSensor"))
            assertTrue("Missing value '9800' in PDF->XLSX cells: $allCellsText", allCellsText.contains("9800"))
            assertTrue("Missing value 'BetaModule' in PDF->XLSX cells: $allCellsText", allCellsText.contains("BetaModule"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun t5_pdfBatchPageNumberingVectorRotatedCoverSkipAndCjk(): Unit = runBlocking {
        val dir = newWorkDir("pdf_pagenum")
        try {
            PDFBoxResourceLoader.init(ctx.applicationContext)
            val srcPdf = File(dir, "three_pages_with_rot90.pdf")
            PDDocument().use { doc ->
                val labels = listOf("COVER_PAGE_TITLE", "BODY_ROTATED_90", "BODY_FINAL_PAGE")
                labels.forEachIndexed { idx, marker ->
                    val page = PDPage(PDRectangle.A4)
                    if (idx == 1) page.rotation = 90
                    doc.addPage(page)
                    PDPageContentStream(doc, page).use { cs ->
                        cs.beginText()
                        cs.setFont(PDType1Font.HELVETICA_BOLD, 20f)
                        cs.newLineAtOffset(72f, 700f)
                        cs.showText(marker)
                        cs.endText()
                    }
                }
                doc.save(srcPdf)
            }

            // 5a. Vector "1 / 2" with skipFirstPage=true and 90° rotated middle page
            val outVec = File(dir, "numbered_skip_cover.pdf")
            pdfToolbox.addPageNumbers(
                sourceFile = srcPdf,
                format = PdfPageNumberFormat.PAGE_OF_TOTAL,
                position = PdfPageNumberPosition.BOTTOM_CENTER,
                fontSizePt = 12f,
                marginPt = 24f,
                skipFirstPage = true,
                outputFile = outVec
            ) {}
            assertTrue(outVec.exists() && outVec.length() > srcPdf.length())

            PDDocument.load(outVec).use { doc ->
                assertEquals(3, doc.numberOfPages)
                assertEquals(90, doc.getPage(1).rotation)

                val stripper = PDFTextStripper()
                stripper.startPage = 1; stripper.endPage = 1
                val p1 = stripper.getText(doc)
                assertTrue("Page 1 lost original cover text: $p1", p1.contains("COVER_PAGE_TITLE"))
                assertFalse("Cover page must NOT receive page number when skipFirstPage=true: $p1", p1.contains("1 / 2") || p1.contains("1 / 3"))

                stripper.startPage = 2; stripper.endPage = 2
                val p2Compact = stripper.getText(doc).replace(Regex("\\s+"), "")
                assertTrue("Rotated page 2 lost original text: $p2Compact", p2Compact.contains("BODY_ROTATED_90"))
                assertTrue("Rotated page 2 missing vector '1/2' page number: $p2Compact", p2Compact.contains("1/2"))

                stripper.startPage = 3; stripper.endPage = 3
                val p3Compact = stripper.getText(doc).replace(Regex("\\s+"), "")
                assertTrue("Page 3 lost original text: $p3Compact", p3Compact.contains("BODY_FINAL_PAGE"))
                assertTrue("Page 3 missing vector '2/2' page number: $p3Compact", p3Compact.contains("2/2"))
            }

            // Verify Android PdfRenderer renders all 3 pages (including rotated page 2) cleanly
            ParcelFileDescriptor.open(outVec, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { r ->
                    assertEquals(3, r.pageCount)
                    r.openPage(1).use { p ->
                        val bmp = Bitmap.createBitmap(p.width.coerceAtLeast(100), p.height.coerceAtLeast(100), Bitmap.Config.ARGB_8888)
                        p.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        bmp.recycle()
                    }
                }
            }

            // 5b. CJK_PAGE ("第 X 页") at TOP_RIGHT on all 3 pages -> Skia XObject overlay + intact vector text
            val outCjk = File(dir, "numbered_cjk_all.pdf")
            pdfToolbox.addPageNumbers(
                sourceFile = srcPdf,
                format = PdfPageNumberFormat.CJK_PAGE,
                position = PdfPageNumberPosition.TOP_RIGHT,
                fontSizePt = 11f,
                marginPt = 20f,
                skipFirstPage = false,
                outputFile = outCjk
            ) {}
            assertTrue(outCjk.exists() && outCjk.length() > srcPdf.length())
            PDDocument.load(outCjk).use { doc ->
                assertEquals(3, doc.numberOfPages)
                for (i in 0 until 3) {
                    val hasXObj = doc.getPage(i).resources.xObjectNames.iterator().hasNext()
                    assertTrue("CJK page number stamp XObject missing on page ${i + 1}", hasXObj)
                }
                val allText = PDFTextStripper().getText(doc)
                assertTrue(allText.contains("COVER_PAGE_TITLE") && allText.contains("BODY_FINAL_PAGE"))
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun t6_imageGridSplitter3x3AndOddDimension3x1(): Unit = runBlocking {
        val dir = newWorkDir("img_grid")
        try {
            // 6a. 600x400 color quadrant PNG -> 3x3 JPG ZIP (centered 399x399 square -> 9 tiles of 133x133)
            val quadPng = createQuadrantPng(File(dir, "quad_600x400.png"), 600, 400)
            val outBase = File(dir, "quad_grid.jpg")
            val res3x3 = imageConverter.splitImageToGridZip(
                sourceFile = quadPng,
                sourceFormat = FileFormat.PNG,
                targetFormat = FileFormat.JPG,
                gridMode = ImageGridMode.GRID_3X3,
                quality = QualityPreset.LOSSLESS,
                outputFile = outBase
            ) {}
            assertEquals("zip", res3x3.extensionOverride)
            assertEquals("_3x3", res3x3.baseNameSuffix)
            assertTrue(res3x3.outputFile.exists() && res3x3.outputFile.length() > 1024L)

            ZipFile(res3x3.outputFile).use { zip ->
                val names = zip.entries().toList().map { it.name }.sorted()
                assertEquals(
                    (1..9).map { String.format("grid_%02d.jpg", it) },
                    names
                )
                val topLeftBmp = zip.getInputStream(zip.getEntry("grid_01.jpg")).use { BitmapFactory.decodeStream(it) }
                val botRightBmp = zip.getInputStream(zip.getEntry("grid_09.jpg")).use { BitmapFactory.decodeStream(it) }
                try {
                    assertEquals(133, topLeftBmp.width)
                    assertEquals(133, topLeftBmp.height)
                    assertEquals(133, botRightBmp.width)
                    assertEquals(133, botRightBmp.height)
                    val tlPx = topLeftBmp.getPixel(40, 40)
                    assertTrue(
                        "grid_01 must come from Top-Left Red quadrant (R=${Color.red(tlPx)},G=${Color.green(tlPx)},B=${Color.blue(tlPx)})",
                        Color.red(tlPx) > 190 && Color.green(tlPx) < 70 && Color.blue(tlPx) < 70
                    )
                    val brPx = botRightBmp.getPixel(90, 90)
                    assertTrue(
                        "grid_09 must come from Bottom-Right Yellow quadrant (R=${Color.red(brPx)},G=${Color.green(brPx)},B=${Color.blue(brPx)})",
                        Color.red(brPx) > 190 && Color.green(brPx) > 180 && Color.blue(brPx) < 70
                    )
                } finally {
                    topLeftBmp.recycle()
                    botRightBmp.recycle()
                }
            }

            // 6b. Devil sample: odd prime 173x131 transparent PNG -> 3x1 PNG ZIP (3 tiles of 57x57 preserving alpha)
            val oddPng = createTransparentCenterPng(File(dir, "odd_173x131.png"), 173, 131, Color.rgb(18, 175, 130))
            val res3x1 = imageConverter.splitImageToGridZip(
                sourceFile = oddPng,
                sourceFormat = FileFormat.PNG,
                targetFormat = FileFormat.PNG,
                gridMode = ImageGridMode.GRID_3X1,
                quality = QualityPreset.LOSSLESS,
                outputFile = File(dir, "odd_grid.png")
            ) {}
            ZipFile(res3x1.outputFile).use { zip ->
                val names = zip.entries().toList().map { it.name }.sorted()
                assertEquals(listOf("grid_01.png", "grid_02.png", "grid_03.png"), names)
                names.forEach { name ->
                    val bmp = zip.getInputStream(zip.getEntry(name)).use { BitmapFactory.decodeStream(it) }
                    try {
                        assertEquals(57, bmp.width)
                        assertEquals(57, bmp.height)
                        assertTrue("PNG tile $name must retain alpha channel", bmp.hasAlpha())
                    } finally {
                        bmp.recycle()
                    }
                }
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun t7_wave1RecipeJsonRoundTripBatchZipShareAndStats(): Unit = runBlocking {
        // 7a. Real Android org.json round-trip for ALL Wave 1 + Wave 2 recipe fields
        val original = ConversionRecipe(
            id = "custom_wave3_test",
            name = "全参数实测配方",
            toolId = ToolWorkspaceId.WORKFLOW_PDF_PAGE_NUMBER,
            targetFormat = FileFormat.PDF,
            quality = QualityPreset.LOSSLESS,
            imageEditOptions = ImageEditOptions(
                grayscale = true,
                imageQualityPercent = 82,
                stripExif = true,
                watermarkText = "OMNI_COMBO",
                watermarkOpacity = 0.42f,
                watermarkColorArgb = 0xFFFFFFFFL,
                watermarkTiled = false
            ),
            pdfWatermarkText = "机密文件",
            pdfWatermarkColorArgb = 0xFF94A3B8L,
            animatedFps = 18,
            animatedMaxWidth = 720,
            mediaSpeed = 1.5f,
            mediaVolumePercent = 145,
            audioFadeInSec = 1.5f,
            audioFadeOutSec = 2.0f,
            audioNormalizeLoudness = true,
            pdfPageNumberFormat = PdfPageNumberFormat.CJK_PAGE,
            pdfPageNumberPosition = PdfPageNumberPosition.TOP_RIGHT,
            pdfPageNumberFontSize = 14f,
            pdfPageNumberMarginPt = 30f,
            pdfPageNumberSkipFirst = true,
            imageGridMode = ImageGridMode.GRID_3X2
        )
        val rawJson = RecipeRepository.toJson(original).toString()
        val restored = RecipeRepository.fromJson(JSONObject(rawJson))
        assertNotNull("RecipeRepository.fromJson returned null", restored)
        assertEquals(original, restored)

        // 7b. Wave 1 2A buildBatchZipShareIntent streaming + case-insensitive duplicate filename dedup
        val shareSrcDir = File(ctx.cacheDir, "export_temp/wave3_share_${System.nanoTime()}").apply { mkdirs() }
        try {
            val f1 = File(shareSrcDir, "a.txt").apply { writeText("ALPHA_BODY", Charsets.UTF_8) }
            val f2 = File(shareSrcDir, "b.txt").apply { writeText("BETA_BODY", Charsets.UTF_8) }
            val authority = "${ctx.packageName}.fileprovider"
            val u1 = FileProvider.getUriForFile(ctx, authority, f1).toString()
            val u2 = FileProvider.getUriForFile(ctx, authority, f2).toString()

            val t1 = ConversionTask(
                id = "t1",
                sourceName = "report.txt",
                sourceFormat = FileFormat.TXT,
                targetFormat = FileFormat.TXT,
                quality = QualityPreset.RECOMMENDED,
                fileSizeText = "10 B",
                progress = 1f,
                status = TaskStatus.COMPLETED,
                outputDisplayPath = "Download/OmniFormat/report.txt",
                outputUriString = u1,
                timestampText = "12:00"
            )
            val t2 = ConversionTask(
                id = "t2",
                sourceName = "REPORT.txt",
                sourceFormat = FileFormat.TXT,
                targetFormat = FileFormat.TXT,
                quality = QualityPreset.RECOMMENDED,
                fileSizeText = "9 B",
                progress = 1f,
                status = TaskStatus.COMPLETED,
                outputDisplayPath = "Download/OmniFormat/REPORT.txt",
                outputUriString = u2,
                timestampText = "12:01"
            )
            val writer = MediaStoreOutputWriter(ctx, UserPreferencesRepository(ctx))
            val intent = writer.buildBatchZipShareIntent(listOf(t1, t2))
            assertNotNull("Batch ZIP share intent must be created", intent)
            assertEquals(Intent.ACTION_SEND, intent!!.action)
            assertEquals("application/zip", intent.type)
            val streamUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_STREAM)
            }
            assertNotNull("EXTRA_STREAM zip URI missing", streamUri)

            val entries = linkedMapOf<String, String>()
            ctx.contentResolver.openInputStream(streamUri!!)!!.use { input ->
                ZipInputStream(input).use { zis ->
                    while (true) {
                        val entry = zis.nextEntry ?: break
                        entries[entry.name] = zis.readBytes().toString(Charsets.UTF_8)
                        zis.closeEntry()
                    }
                }
            }
            assertEquals(2, entries.size)
            assertEquals("ALPHA_BODY", entries["report.txt"])
            assertEquals("BETA_BODY", entries["REPORT (2).txt"])
        } finally {
            shareSrcDir.deleteRecursively()
        }

        // 7c. Wave 1 2C lifetime stats math (positive compression delta + non-negative guard on enlarged output)
        val prefs = UserPreferencesRepository(ctx)
        val count0 = prefs.getTotalConvertedCount()
        val saved0 = prefs.getTotalSavedBytes()
        prefs.recordCompletedConversion(sourceBytes = 120_000L, outputBytes = 45_000L) // +75_000 saved
        prefs.recordCompletedConversion(sourceBytes = 10_000L, outputBytes = 28_000L)  // enlarged -> +0 saved
        assertEquals(count0 + 2L, prefs.getTotalConvertedCount())
        assertEquals(saved0 + 75_000L, prefs.getTotalSavedBytes())
    }
}
