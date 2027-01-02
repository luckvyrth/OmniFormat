package com.omniformat.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFprobeKit
import com.arthenica.ffmpegkit.ReturnCode
import com.omniformat.app.data.engine.ArchiveConverter
import com.omniformat.app.data.engine.DocumentConverter
import com.omniformat.app.data.engine.DocumentSuiteEngine
import com.omniformat.app.data.engine.ImageConverter
import com.omniformat.app.data.engine.ImagePrivacyAndLivePhotoEngine
import com.omniformat.app.data.engine.MediaConverter
import com.omniformat.app.data.engine.OfficeDocumentEngine
import com.omniformat.app.data.engine.OfflineOcrEngine
import com.omniformat.app.data.engine.PdfToolbox
import com.omniformat.app.data.engine.PipelineExecutor
import com.omniformat.app.data.engine.PrivacySecurityEngine
import com.omniformat.app.data.engine.SpecializedDocumentEngine
import com.omniformat.app.data.engine.VideoToolbox
import com.omniformat.app.domain.model.AppDistribution
import com.omniformat.app.domain.model.ConversionPipeline
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.OcrScript
import com.omniformat.app.domain.model.PipelineInputDomain
import com.omniformat.app.domain.model.PipelineStep
import com.omniformat.app.domain.model.PipelineStepKind
import com.omniformat.app.domain.model.QualityPreset
import com.omniformat.app.domain.model.ScanEnhanceMode
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.runBlocking
import net.lingala.zip4j.ZipFile
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

/**
 * End-to-end physical instrumented tests for the upgraded 5-domain 26-step Multi-Step Pipelines:
 * 1. Fixed Gov Image Flow: Watermark -> Compress <=100KB -> AES-256 ZIP (proves KB cap preserved + zero temp leak)
 * 2. Scan Enhance (lossless PNG handoff) -> Offline OCR Searchable PDF -> PDF Watermark
 * 3. Audio Denoise & Level -> Metadata Scrub (verified via FFprobe)
 * 4. 5-step DOCUMENT flow: Markdown -> PDF -> Page Numbers -> Watermark -> AES-128 PDF Encrypt
 * 5. 1->N fan-out flow: Multi-page PDF -> PDF_TO_IMAGES -> IMAGE_WATERMARK -> ZIP
 * 6. Multi-file validation guard & legacy "MEDIA" JSON migration
 */
@RunWith(AndroidJUnit4::class)
class V120Batch3AInstrumentedTest {

    private lateinit var workDir: File
    private lateinit var executor: PipelineExecutor

    @Before
    fun setup() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        PDFBoxResourceLoader.init(ctx)
        workDir = File(ctx.cacheDir, "v120_batch3a_${System.nanoTime()}").apply { mkdirs() }
        val media = MediaConverter()
        val privacyImg = ImagePrivacyAndLivePhotoEngine()
        val img = ImageConverter(media, privacyImg)
        val ocr = OfflineOcrEngine(ctx, img)
        val docConverter = DocumentConverter(ctx, ocr)
        val office = OfficeDocumentEngine(docConverter)
        val specialized = SpecializedDocumentEngine(docConverter, office)
        val pdf = PdfToolbox(ctx)
        val docSuite = DocumentSuiteEngine(ctx, specialized, ocr)
        val video = VideoToolbox(media)
        val privSec = PrivacySecurityEngine(ctx, docSuite, privacyImg, img)
        val archive = ArchiveConverter()
        executor = PipelineExecutor(
            imageConverter = img,
            documentConverter = docConverter,
            officeDocumentEngine = office,
            specializedDocumentEngine = specialized,
            documentSuiteEngine = docSuite,
            offlineOcrEngine = ocr,
            pdfToolbox = pdf,
            mediaConverter = media,
            videoToolbox = video,
            privacySecurityEngine = privSec,
            archiveConverter = archive
        )
    }

    @After
    fun teardown() {
        workDir.deleteRecursively()
    }

    @Test
    fun test1_fixedGovFlow_watermarkBeforeKbCompress_respects100KbCapAndEncryptedZip() = runBlocking {
        val srcPng = File(workDir, "gov_doc.png")
        val bmp = Bitmap.createBitmap(1200, 900, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.WHITE)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        for (i in 0..80) {
            p.color = Color.rgb((i * 19) % 255, (i * 37) % 255, (i * 61) % 255)
            c.drawRect((i * 13f) % 1000f, (i * 11f) % 800f, ((i * 13f) % 1000f) + 140f, ((i * 11f) % 800f) + 90f, p)
        }
        FileOutputStream(srcPng).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()

        val pipeline = ConversionPipeline(
            id = "test_img_pipe",
            name = "Gov Image Flow",
            inputDomain = PipelineInputDomain.IMAGE,
            steps = listOf(
                PipelineStep(kind = PipelineStepKind.IMAGE_WATERMARK, targetFormat = FileFormat.JPG, watermarkText = "GOV_ONLY"),
                PipelineStep(kind = PipelineStepKind.IMAGE_COMPRESS_KB, targetFormat = FileFormat.JPG, targetSizeKb = 100, stripExif = true),
                PipelineStep(kind = PipelineStepKind.PACK_ARCHIVE, targetFormat = FileFormat.ZIP)
            )
        )

        val outZip = File(workDir, "gov_flow_out.zip")
        val statusLog = mutableListOf<String>()
        val outcome = executor.execute(
            sources = listOf(srcPng to FileFormat.PNG),
            pipeline = pipeline,
            quality = QualityPreset.RECOMMENDED,
            outputFile = outZip,
            archivePassword = "PipeSecret!2026",
            onStatusDetail = { detail -> if (detail != null) statusLog += detail },
            onProgress = {}
        )

        assertEquals(FileFormat.ZIP, outcome.finalFormat)
        assertTrue("Encrypted ZIP must exist", outZip.exists() && outZip.length() > 500L)
        assertTrue("Must emit multi-step status updates ($statusLog)", statusLog.any { it.contains("1/3") } && statusLog.any { it.contains("3/3") })

        val zf = ZipFile(outZip)
        assertTrue("ZIP must be encrypted", zf.isEncrypted)
        val extractDir = File(workDir, "unzipped").apply { mkdirs() }
        var wrongRejected = false
        try {
            ZipFile(outZip, "WrongPass".toCharArray()).extractAll(extractDir.absolutePath)
        } catch (_: Exception) {
            wrongRejected = true
        }
        assertTrue("Wrong password must fail decryption", wrongRejected)

        ZipFile(outZip, "PipeSecret!2026".toCharArray()).extractAll(extractDir.absolutePath)
        val extractedJpg = extractDir.listFiles()?.firstOrNull { it.extension.equals("jpg", ignoreCase = true) }
        assertNotNull("Decrypted ZIP must contain processed JPG", extractedJpg)
        assertTrue(
            "Final compressed JPG inside ZIP must strictly obey 100 KB ceiling (actual=${extractedJpg!!.length()} bytes)",
            extractedJpg.length() <= 100L * 1024L
        )
        val dec = BitmapFactory.decodeFile(extractedJpg.absolutePath)
        assertNotNull("Extracted watermarked JPG must decode cleanly", dec)
        dec!!.recycle()

        val leakedDirs = workDir.listFiles { f -> f.isDirectory && f.name.startsWith("pipeline_") }.orEmpty()
        assertEquals("PipelineExecutor must clean all intermediate temp dirs", 0, leakedDirs.size)
    }

    @Test
    fun test2_threeStepScanEnhancePngOcrWatermarkPdf_preservesSearchableText() = runBlocking {
        Assume.assumeTrue("Requires full flavor with offline OCR", AppDistribution.hasOfflineOcr)
        val scanImg = File(workDir, "contract_photo.png")
        val bmp = Bitmap.createBitmap(1200, 1600, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.rgb(235, 232, 224))
        val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(25, 25, 25)
            textSize = 72f
        }
        c.drawText("OmniFormat Pipeline", 120f, 320f, tp)
        c.drawText("合同归档测试 2026", 120f, 460f, tp)
        FileOutputStream(scanImg).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()

        val pipeline = ConversionPipeline.BUILT_IN_PIPELINES.first {
            it.builtInKey == ConversionPipeline.KEY_SCAN_OCR_WATERMARK
        }

        val outPdf = File(workDir, "contract_flow.pdf")
        val outcome = executor.execute(
            sources = listOf(scanImg to FileFormat.PNG),
            pipeline = pipeline,
            quality = QualityPreset.RECOMMENDED,
            outputFile = outPdf,
            onProgress = {}
        )
        assertEquals(FileFormat.PDF, outcome.finalFormat)
        assertTrue("Final PDF must exist", outPdf.exists() && outPdf.length() > 4096L)

        PDDocument.load(outPdf).use { doc ->
            assertEquals(1, doc.numberOfPages)
            val text = PDFTextStripper().getText(doc)
            assertTrue(
                "Final watermarked PDF must still preserve searchable OCR text, got: '$text'",
                text.contains("OmniFormat", ignoreCase = true) || text.contains("合同") || text.contains("2026")
            )
        }
    }

    @Test
    fun test3_twoStepMeetingAudioDenoiseAndMetadataScrub() = runBlocking {
        val taggedMp3 = File(workDir, "secret_meeting.mp3")
        val gen = FFmpegKit.executeWithArguments(
            arrayOf(
                "-hide_banner", "-y",
                "-f", "lavfi", "-i", "sine=frequency=900:duration=2.0",
                "-metadata", "artist=SecretCEO",
                "-metadata", "comment=ConfidentialGPS",
                "-c:a", "libmp3lame", "-b:a", "128k",
                taggedMp3.absolutePath
            )
        )
        assertTrue("Generate tagged MP3 failed", ReturnCode.isSuccess(gen.returnCode))

        val pipeline = ConversionPipeline.BUILT_IN_PIPELINES.first {
            it.builtInKey == ConversionPipeline.KEY_MEETING_VOICE_CLEAN
        }
        val outMp3 = File(workDir, "clean_meeting.mp3")
        val outcome = executor.execute(
            sources = listOf(taggedMp3 to FileFormat.MP3),
            pipeline = pipeline,
            quality = QualityPreset.RECOMMENDED,
            outputFile = outMp3,
            onProgress = {}
        )
        assertEquals(FileFormat.MP3, outcome.finalFormat)
        assertTrue("Output MP3 must exist", outMp3.exists() && outMp3.length() > 2000L)

        val info = FFprobeKit.getMediaInformation(outMp3.absolutePath).mediaInformation
        val tagsJson = info?.tags?.toString().orEmpty()
        assertTrue("Sensitive artist metadata must be scrubbed ($tagsJson)", !tagsJson.contains("SecretCEO"))
        assertTrue("Sensitive comment metadata must be scrubbed ($tagsJson)", !tagsJson.contains("ConfidentialGPS"))
    }

    @Test
    fun test4_fourStepDocumentToEncryptedPdf_andFanOutPdfToImagesWatermarkZip() = runBlocking {
        // 4A. DOCUMENT domain: Markdown -> PDF -> Page Numbers -> Watermark -> AES-128 Encrypt
        val srcMd = File(workDir, "contract.md").apply {
            writeText("# OmniFormat Contract\n\nSection 1: Pure offline workflow test 2026.\n", Charsets.UTF_8)
        }
        val docPipe = ConversionPipeline(
            id = "doc_to_locked_pdf",
            name = "Contract Lock",
            inputDomain = PipelineInputDomain.DOCUMENT,
            steps = listOf(
                PipelineStep(kind = PipelineStepKind.DOC_TO_PDF, targetFormat = FileFormat.PDF),
                PipelineStep(kind = PipelineStepKind.PDF_PAGE_NUMBER, targetFormat = FileFormat.PDF),
                PipelineStep(kind = PipelineStepKind.PDF_WATERMARK, targetFormat = FileFormat.PDF, watermarkText = "CONFIDENTIAL"),
                PipelineStep(kind = PipelineStepKind.PDF_PROTECT, targetFormat = FileFormat.PDF)
            )
        )
        val lockedPdf = File(workDir, "contract_locked.pdf")
        val docOut = executor.execute(
            sources = listOf(srcMd to FileFormat.MARKDOWN),
            pipeline = docPipe,
            quality = QualityPreset.RECOMMENDED,
            outputFile = lockedPdf,
            pdfPassword = "PdfLock#2026",
            onProgress = {}
        )
        assertEquals(FileFormat.PDF, docOut.finalFormat)
        assertTrue("Locked PDF must exist", lockedPdf.exists() && lockedPdf.length() > 1024L)

        var wrongPdfPwdBlocked = false
        try {
            PDDocument.load(lockedPdf, "WrongPwd").close()
        } catch (_: InvalidPasswordException) {
            wrongPdfPwdBlocked = true
        }
        assertTrue("Wrong PDF password must fail opening locked PDF", wrongPdfPwdBlocked)
        PDDocument.load(lockedPdf, "PdfLock#2026").use { pd ->
            assertTrue("Locked PDF must be encrypted", pd.isEncrypted)
            assertTrue("Locked PDF must have >= 1 page", pd.numberOfPages >= 1)
        }

        // 4B. 1->N fan-out: Unlocked PDF -> PDF_TO_IMAGES -> IMAGE_WATERMARK -> PACK_ARCHIVE
        val plainPdf = File(workDir, "plain_doc.pdf")
        PDDocument.load(lockedPdf, "PdfLock#2026").use { pd ->
            pd.isAllSecurityToBeRemoved = true
            pd.save(plainPdf)
        }
        val fanOutPipe = ConversionPipeline(
            id = "pdf_fanout_zip",
            name = "PDF Pages Watermark ZIP",
            inputDomain = PipelineInputDomain.PDF,
            steps = listOf(
                PipelineStep(kind = PipelineStepKind.PDF_TO_IMAGES, targetFormat = FileFormat.PNG),
                PipelineStep(kind = PipelineStepKind.IMAGE_WATERMARK, targetFormat = FileFormat.JPG, watermarkText = "PREVIEW"),
                PipelineStep(kind = PipelineStepKind.PACK_ARCHIVE, targetFormat = FileFormat.ZIP)
            )
        )
        val fanOutZip = File(workDir, "pdf_pages_wm.zip")
        val fanOutOutcome = executor.execute(
            sources = listOf(plainPdf to FileFormat.PDF),
            pipeline = fanOutPipe,
            quality = QualityPreset.RECOMMENDED,
            outputFile = fanOutZip,
            onProgress = {}
        )
        assertEquals(FileFormat.ZIP, fanOutOutcome.finalFormat)
        val headers = ZipFile(fanOutZip).fileHeaders
        assertTrue("ZIP must contain rendered watermarked JPG page(s)", headers.any { it.fileName.endsWith(".jpg") })
    }

    @Test
    fun test5_multiFileValidationRejectsMixedBadInput_andLegacyMediaJsonMigrates() = runBlocking {
        // 5A. Mixed input [valid.png, bad.txt] MUST be rejected before Step 1 runs
        val validPng = File(workDir, "ok.png")
        val bmp = Bitmap.createBitmap(120, 120, Bitmap.Config.ARGB_8888)
        FileOutputStream(validPng).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()
        val badTxt = File(workDir, "oops.txt").apply { writeText("not an image") }

        val imgPipe = ConversionPipeline.BUILT_IN_PIPELINES.first {
            it.builtInKey == ConversionPipeline.KEY_GOV_IMAGE_PACK
        }
        var mixedRejected = false
        try {
            executor.execute(
                sources = listOf(validPng to FileFormat.PNG, badTxt to FileFormat.TXT),
                pipeline = imgPipe,
                quality = QualityPreset.RECOMMENDED,
                outputFile = File(workDir, "should_not_exist.zip"),
                onProgress = {}
            )
        } catch (_: IllegalArgumentException) {
            mixedRejected = true
        }
        assertTrue("Mixed incompatible file in multi-select MUST be rejected up front", mixedRejected)

        // 5B. Legacy "MEDIA" domain JSON cleanly migrates to AUDIO / VIDEO
        val legacyAudioJson = JSONObject().apply {
            put("id", "legacy_audio")
            put("name", "Legacy Audio")
            put("inputDomain", "MEDIA")
            put("steps", JSONArray().apply {
                put(JSONObject().put("kind", "AUDIO_ENHANCE").put("targetFormat", "MP3"))
                put(JSONObject().put("kind", "SCRUB_METADATA"))
            })
        }
        val migratedAudio = ConversionPipeline.fromJson(legacyAudioJson)
        assertNotNull("Legacy MEDIA audio pipeline must migrate seamlessly", migratedAudio)
        assertEquals(PipelineInputDomain.AUDIO, migratedAudio!!.inputDomain)

        val legacyVideoJson = JSONObject().apply {
            put("id", "legacy_video")
            put("name", "Legacy Video")
            put("inputDomain", "MEDIA")
            put("steps", JSONArray().apply {
                put(JSONObject().put("kind", "VIDEO_COMPRESS").put("targetFormat", "MP4"))
                put(JSONObject().put("kind", "SCRUB_METADATA"))
            })
        }
        val migratedVideo = ConversionPipeline.fromJson(legacyVideoJson)
        assertNotNull("Legacy MEDIA video pipeline must migrate seamlessly", migratedVideo)
        assertEquals(PipelineInputDomain.VIDEO, migratedVideo!!.inputDomain)
    }
}
