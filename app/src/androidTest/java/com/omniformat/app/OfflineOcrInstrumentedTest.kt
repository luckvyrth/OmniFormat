package com.omniformat.app

import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.omniformat.app.data.engine.DocumentConverter
import com.omniformat.app.data.engine.ImageConverter
import com.omniformat.app.data.engine.OcrLayoutBuilder
import com.omniformat.app.data.engine.OfficeDocumentEngine
import com.omniformat.app.data.engine.OfflineOcrEngine
import com.omniformat.app.domain.model.AppDistribution
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.QualityPreset
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.zip.ZipFile

@RunWith(AndroidJUnit4::class)
class OfflineOcrInstrumentedTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun appManifestPrivacyGuards_noDatatransportAndAllowBackupDisabled() {
        assertEquals(
            "allowBackup must remain disabled for offline privacy",
            0,
            context.applicationInfo.flags and ApplicationInfo.FLAG_ALLOW_BACKUP
        )
        val pm = context.packageManager
        val flags = PackageManager.GET_SERVICES or PackageManager.GET_RECEIVERS
        val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(flags.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(context.packageName, flags)
        }
        val dtServices = pkgInfo.services.orEmpty()
            .mapNotNull { it.name }
            .filter { it.contains("datatransport", ignoreCase = true) }
        val dtReceivers = pkgInfo.receivers.orEmpty()
            .mapNotNull { it.name }
            .filter { it.contains("datatransport", ignoreCase = true) }
        assertTrue("Unexpected datatransport services: $dtServices", dtServices.isEmpty())
        assertTrue("Unexpected datatransport receivers: $dtReceivers", dtReceivers.isEmpty())
    }

    @Test
    fun offlineOcr_cleanChineseAndEnglishImage_exportsTxtMarkdownDocxAndSearchablePdf() {
        Assume.assumeTrue("Requires full flavor with offline OCR", AppDistribution.hasOfflineOcr)
        runBlocking {
        val dir = File(context.cacheDir, "ocr_test_clean").apply { mkdirs() }
        try {
            PDFBoxResourceLoader.init(context.applicationContext)
            val imgFile = renderDocumentImage(
                target = File(dir, "cn_en_doc.png"),
                width = 1240,
                height = 1600,
                title = "离线文档识别测试报告",
                lines = listOf(
                    "OmniFormat 2026 Offline OCR Engine",
                    "1. 支持简体中文与英文混合高精度识别。",
                    "2. 生成双层可搜索 PDF 保留清晰原图画质。",
                    "Verification Code: OMNI-9527"
                )
            )

            val ocrEngine = OfflineOcrEngine(context, ImageConverter())
            val docConverter = DocumentConverter(context, ocrEngine)
            val officeEngine = OfficeDocumentEngine(docConverter)

            // 1. TXT export
            val outTxt = File(dir, "out.txt")
            ocrEngine.runOcrToTextOrMarkdown(
                sources = listOf(imgFile to FileFormat.PNG),
                targetFormat = FileFormat.TXT,
                outputFile = outTxt,
                onProgress = {}
            )
            val txt = outTxt.readText(Charsets.UTF_8)
            assertTrue("TXT missing Chinese title: $txt", txt.contains("离线") || txt.contains("识别"))
            assertTrue("TXT missing English brand: $txt", txt.contains("OmniFormat", ignoreCase = true))
            assertTrue("TXT missing code: $txt", txt.contains("9527"))

            // 2. Markdown export
            val outMd = File(dir, "out.md")
            ocrEngine.runOcrToTextOrMarkdown(
                sources = listOf(imgFile to FileFormat.PNG),
                targetFormat = FileFormat.MARKDOWN,
                outputFile = outMd,
                onProgress = {}
            )
            val md = outMd.readText(Charsets.UTF_8)
            assertTrue("MD should contain heading or text: $md", md.contains("#") && md.contains("9527"))

            // 3. DOCX export
            val outDocx = File(dir, "out.docx")
            val blocks = ocrEngine.runOcrToDocxBlocks(listOf(imgFile to FileFormat.PNG)) {}
            officeEngine.writeDocxBlocks(blocks, outDocx)
            assertTrue("DOCX missing", outDocx.exists() && outDocx.length() > 1000L)
            ZipFile(outDocx).use { zip ->
                val xml = zip.getInputStream(zip.getEntry("word/document.xml")).bufferedReader().readText()
                assertTrue("DOCX XML missing Chinese text: $xml", xml.contains("识别") || xml.contains("双层"))
                assertTrue("DOCX XML missing English text: $xml", xml.contains("OmniFormat"))
            }

            // 4. Dual-Layer Searchable PDF export
            val outPdf = File(dir, "searchable.pdf")
            ocrEngine.runOcrToSearchablePdf(
                sources = listOf(imgFile to FileFormat.PNG),
                quality = QualityPreset.RECOMMENDED,
                outputFile = outPdf,
                onProgress = {}
            )
            assertTrue("Searchable PDF missing", outPdf.exists() && outPdf.length() > 2000L)

            // Verify PDFBox PDFTextStripper extracts real selectable Chinese + English text from the dual-layer PDF!
            val extractedPdfText = PDDocument.load(outPdf).use { doc ->
                assertEquals(1, doc.numberOfPages)
                PDFTextStripper().getText(doc)
            }
            assertTrue(
                "Searchable PDF must contain selectable Chinese text! Got: [$extractedPdfText]",
                extractedPdfText.contains("离线") || extractedPdfText.contains("识别")
            )
            assertTrue(
                "Searchable PDF must contain selectable English text! Got: [$extractedPdfText]",
                extractedPdfText.contains("OmniFormat", ignoreCase = true) && extractedPdfText.contains("9527")
            )

            // Verify visual layer renders cleanly via PdfRenderer (non-blank crisp page)
            ParcelFileDescriptor.open(outPdf, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    assertEquals(1, renderer.pageCount)
                    renderer.openPage(0).use { page ->
                        val bmp = Bitmap.createBitmap(page.width, page.height, Bitmap.Config.ARGB_8888)
                        try {
                            bmp.eraseColor(Color.WHITE)
                            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            var darkPixels = 0
                            for (y in 0 until bmp.height step 4) {
                                for (x in 0 until bmp.width step 4) {
                                    val c = bmp.getPixel(x, y)
                                    if (Color.red(c) < 200 || Color.green(c) < 200 || Color.blue(c) < 200) {
                                        darkPixels++
                                    }
                                }
                            }
                            assertTrue("Rendered searchable PDF page appears blank ($darkPixels dark pixels)", darkPixels > 50)
                        } finally {
                            bmp.recycle()
                        }
                    }
                }
            }
        } finally {
            dir.deleteRecursively()
        }
        }
    }

    @Test
    fun scannedAndMixedPdf_withToggleOffAndOn_convertsToEditableTxtAndDocx() {
        Assume.assumeTrue("Requires full flavor with offline OCR", AppDistribution.hasOfflineOcr)
        runBlocking {
        val dir = File(context.cacheDir, "ocr_test_scanned_pdf").apply { mkdirs() }
        try {
            PDFBoxResourceLoader.init(context.applicationContext)
            val ocrEngine = OfflineOcrEngine(context, ImageConverter())
            val docConverter = DocumentConverter(context, ocrEngine)
            val officeEngine = OfficeDocumentEngine(docConverter)

            // Build a pure scanned 1-page PDF (text rasterized into bitmap only, zero PDF text operators)
            val pureScannedPdf = createPureScannedPdf(
                target = File(dir, "pure_scan.pdf"),
                title = "纯扫描合同文件",
                lines = listOf("甲方：本地离线实验室", "编号：SCAN-2026-88")
            )

            // Toggle OFF -> PDF -> TXT fails gracefully with helpful OCR guidance
            var failedWithoutOcr = false
            try {
                docConverter.convertDocument(
                    sourceFile = pureScannedPdf,
                    sourceFormat = FileFormat.PDF,
                    targetFormat = FileFormat.TXT,
                    quality = QualityPreset.RECOMMENDED,
                    outputFile = File(dir, "fail.txt"),
                    baseTitle = "pure_scan",
                    onProgress = {},
                    enableScannedPdfOcr = false
                )
            } catch (e: com.omniformat.app.domain.model.ConversionException) {
                failedWithoutOcr = e.error == com.omniformat.app.domain.model.ConversionError.EmptyDocument
            } catch (e: IllegalStateException) {
                failedWithoutOcr = e.message.orEmpty().contains("OCR")
            }
            assertTrue("Expected helpful OCR hint when toggle is OFF on pure scanned PDF", failedWithoutOcr)

            // Toggle ON -> PDF -> TXT extracts scanned text
            val scannedTxtOut = File(dir, "scanned_ocr.txt")
            docConverter.convertDocument(
                sourceFile = pureScannedPdf,
                sourceFormat = FileFormat.PDF,
                targetFormat = FileFormat.TXT,
                quality = QualityPreset.RECOMMENDED,
                outputFile = scannedTxtOut,
                baseTitle = "pure_scan",
                onProgress = {},
                enableScannedPdfOcr = true
            )
            val scannedTxt = scannedTxtOut.readText(Charsets.UTF_8)
            assertTrue("Scanned PDF->TXT missing OCR content: $scannedTxt", scannedTxt.contains("SCAN") || scannedTxt.contains("扫描"))

            // Build a MIXED 2-page PDF: Page 1 = native vector text, Page 2 = pure scanned bitmap!
            val mixedPdf = createMixedNativeAndScannedPdf(File(dir, "mixed.pdf"))
            val mixedDocx = File(dir, "mixed_ocr.docx")
            officeEngine.convertOffice(
                sourceFile = mixedPdf,
                sourceFormat = FileFormat.PDF,
                targetFormat = FileFormat.DOCX,
                quality = QualityPreset.RECOMMENDED,
                outputFile = mixedDocx,
                baseTitle = "mixed",
                onProgress = {},
                enableScannedPdfOcr = true
            )
            ZipFile(mixedDocx).use { zip ->
                val xml = zip.getInputStream(zip.getEntry("word/document.xml")).bufferedReader().readText()
                assertTrue("Mixed DOCX missing Page 1 native text: $xml", xml.contains("Native Vector Page One"))
                assertTrue("Mixed DOCX missing Page 2 OCR text: $xml", xml.contains("MIXED-PAGE-TWO") || xml.contains("第二页扫描"))
            }
        } finally {
            dir.deleteRecursively()
        }
        }
    }

    @Test
    fun adversarialOcrSamples_exifRotatedLowContrastSmallSealAndBlank() {
        Assume.assumeTrue("Requires full flavor with offline OCR", AppDistribution.hasOfflineOcr)
        runBlocking {
        val dir = File(context.cacheDir, "ocr_test_adversarial").apply { mkdirs() }
        try {
            val ocrEngine = OfflineOcrEngine(context, ImageConverter())

            // 1. EXIF-rotated 90° CW JPEG photo (stored rotated 270° with EXIF orientation=6 so upright needs +90°)
            val uprightBmp = createTextBitmap(
                width = 1000,
                height = 700,
                title = "EXIF 旋转照片测试",
                lines = listOf("Orientation Auto Fix OK 2026")
            )
            val rotatedJpg = File(dir, "exif_rotated.jpg")
            try {
                val matrix = Matrix().apply { postRotate(270f) }
                val storedBmp = Bitmap.createBitmap(uprightBmp, 0, 0, uprightBmp.width, uprightBmp.height, matrix, true)
                try {
                    rotatedJpg.outputStream().use { storedBmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }
                } finally {
                    storedBmp.recycle()
                }
            } finally {
                uprightBmp.recycle()
            }
            ExifInterface(rotatedJpg.absolutePath).apply {
                setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
                saveAttributes()
            }
            val exifTxt = File(dir, "exif.txt")
            ocrEngine.runOcrToTextOrMarkdown(listOf(rotatedJpg to FileFormat.JPG), FileFormat.TXT, exifTxt) {}
            val exifOut = exifTxt.readText(Charsets.UTF_8)
            assertTrue("EXIF-rotated OCR failed: $exifOut", exifOut.contains("Orientation") || exifOut.contains("2026") || exifOut.contains("旋转"))

            // 2. Low-contrast shadowed photo (gray gradient bg + medium-dark text)
            val dimBmp = Bitmap.createBitmap(1100, 600, Bitmap.Config.ARGB_8888)
            val dimFile = File(dir, "low_contrast.png")
            try {
                val canvas = Canvas(dimBmp)
                val bgPaint = Paint().apply {
                    shader = LinearGradient(0f, 0f, 1100f, 600f, Color.rgb(175, 175, 180), Color.rgb(140, 140, 145), Shader.TileMode.CLAMP)
                }
                canvas.drawRect(0f, 0f, 1100f, 600f, bgPaint)
                val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.rgb(92, 92, 96)
                    textSize = 46f
                    typeface = Typeface.SANS_SERIF
                }
                canvas.drawText("低对比度阴影文本测试", 100f, 220f, textPaint)
                canvas.drawText("SHADOW-RECOVERY-7788", 100f, 340f, textPaint)
                dimFile.outputStream().use { dimBmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            } finally {
                dimBmp.recycle()
            }
            val dimTxt = File(dir, "dim.txt")
            ocrEngine.runOcrToTextOrMarkdown(listOf(dimFile to FileFormat.PNG), FileFormat.TXT, dimTxt) {}
            val dimOut = dimTxt.readText(Charsets.UTF_8)
            assertTrue("Low-contrast OCR failed: $dimOut", dimOut.contains("7788") || dimOut.contains("对比度"))

            // 3. Tiny low-res screenshot (480x220 -> triggers automatic 2x upscale)
            val tinyFile = renderDocumentImage(
                target = File(dir, "tiny.png"),
                width = 480,
                height = 240,
                title = "小图放大识别",
                lines = listOf("TINY-UPSCALE-42"),
                titleSize = 24f,
                bodySize = 18f
            )
            val tinyTxt = File(dir, "tiny.txt")
            ocrEngine.runOcrToTextOrMarkdown(listOf(tinyFile to FileFormat.PNG), FileFormat.TXT, tinyTxt) {}
            val tinyOut = tinyTxt.readText(Charsets.UTF_8)
            assertTrue("Tiny image upscale OCR failed: $tinyOut", tinyOut.contains("42") || tinyOut.contains("小图"))

            // 4. Red official seal / stamp overlaid on Chinese text
            val sealBmp = createTextBitmap(
                width = 1100,
                height = 650,
                title = "公章压字识别测试",
                lines = listOf("合同编号：SEAL-2026-01", "本协议经双方签字盖章后生效。")
            )
            val sealFile = File(dir, "red_seal.png")
            try {
                val canvas = Canvas(sealBmp)
                val sealPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.argb(120, 220, 35, 35)
                    style = Paint.Style.STROKE
                    strokeWidth = 8f
                }
                canvas.drawCircle(420f, 310f, 110f, sealPaint)
                sealFile.outputStream().use { sealBmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            } finally {
                sealBmp.recycle()
            }
            val sealTxt = File(dir, "seal.txt")
            ocrEngine.runOcrToTextOrMarkdown(listOf(sealFile to FileFormat.PNG), FileFormat.TXT, sealTxt) {}
            val sealOut = sealTxt.readText(Charsets.UTF_8)
            assertTrue("Red seal OCR failed: $sealOut", sealOut.contains("SEAL") || sealOut.contains("协议"))

            // 5. Blank white image -> graceful error on TXT, valid PDF page on searchable PDF
            val blankFile = File(dir, "blank.png")
            val blankBmp = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888)
            try {
                blankBmp.eraseColor(Color.WHITE)
                blankFile.outputStream().use { blankBmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            } finally {
                blankBmp.recycle()
            }
            var blankThrew = false
            try {
                ocrEngine.runOcrToTextOrMarkdown(listOf(blankFile to FileFormat.PNG), FileFormat.TXT, File(dir, "blank.txt")) {}
            } catch (e: com.omniformat.app.domain.model.ConversionException) {
                blankThrew = e.error == com.omniformat.app.domain.model.ConversionError.EmptyOcrResult
            } catch (_: IllegalStateException) {
                blankThrew = true
            }
            assertTrue("Blank image should throw user-friendly empty OCR error for TXT", blankThrew)

            val blankPdf = File(dir, "blank_searchable.pdf")
            ocrEngine.runOcrToSearchablePdf(listOf(blankFile to FileFormat.PNG), QualityPreset.FAST_COMPRESS, blankPdf) {}
            assertTrue("Blank image searchable PDF should still produce valid 1-page visual PDF", blankPdf.exists() && blankPdf.length() > 300L)

            // 6. Cancellation safety check on multi-image OCR
            val batchSources = List(6) { tinyFile to FileFormat.PNG }
            val job = async {
                ocrEngine.recognizeSources(batchSources) {}
            }
            delay(5)
            job.cancel()
            var cancelled = false
            try {
                job.await()
            } catch (_: CancellationException) {
                cancelled = true
            }
            assertTrue("Cancelled OCR coroutine should propagate CancellationException cleanly", cancelled || job.isCancelled)
        } finally {
            dir.deleteRecursively()
        }
        }
    }

    @Test
    fun deepOcrStressBenchmark_traditionalCnDarkModeSkewTwoColumnTableAnd5PageSearchablePdf() {
        Assume.assumeTrue("Requires full flavor with offline OCR", AppDistribution.hasOfflineOcr)
        runBlocking {
        val dir = File(context.cacheDir, "ocr_test_deep_bench").apply { mkdirs() }
        try {
            PDFBoxResourceLoader.init(context.applicationContext)
            val ocrEngine = OfflineOcrEngine(context, ImageConverter())

            // 1. Traditional Chinese (繁體中文)
            val tradFile = renderDocumentImage(
                target = File(dir, "trad_cn.png"),
                width = 1100,
                height = 700,
                title = "離線文字辨識測試",
                lines = listOf("檔案轉換與雙層可搜尋檔案驗證 2026")
            )
            val tradTxt = File(dir, "trad.txt")
            ocrEngine.runOcrToTextOrMarkdown(listOf(tradFile to FileFormat.PNG), FileFormat.TXT, tradTxt) {}
            val tradOut = tradTxt.readText(Charsets.UTF_8)
            android.util.Log.i("OCR_BENCH", "TraditionalCN=[${tradOut.replace('\n', ' ')}]")
            assertTrue("Traditional Chinese OCR failed: $tradOut", tradOut.contains("2026") && (tradOut.contains("辨識") || tradOut.contains("轉換") || tradOut.contains("檔案")))

            // 2. Dark-mode screenshot (light gray/white text on #121212 obsidian dark bg)
            val darkBmp = Bitmap.createBitmap(1100, 620, Bitmap.Config.ARGB_8888)
            val darkFile = File(dir, "dark_mode.png")
            try {
                val c = Canvas(darkBmp)
                c.drawColor(Color.rgb(18, 20, 26))
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.rgb(228, 232, 240)
                    textSize = 44f
                    typeface = Typeface.SANS_SERIF
                }
                c.drawText("深色模式截图文字识别", 90f, 220f, p)
                c.drawText("DARK-MODE-OCR-OK-99", 90f, 340f, p)
                darkFile.outputStream().use { darkBmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            } finally {
                darkBmp.recycle()
            }
            val darkTxt = File(dir, "dark.txt")
            ocrEngine.runOcrToTextOrMarkdown(listOf(darkFile to FileFormat.PNG), FileFormat.TXT, darkTxt) {}
            val darkOut = darkTxt.readText(Charsets.UTF_8)
            android.util.Log.i("OCR_BENCH", "DarkMode=[${darkOut.replace('\n', ' ')}]")
            assertTrue("Dark-mode screenshot OCR failed: $darkOut", darkOut.contains("DARK") || darkOut.contains("深色"))

            // 3. Skewed 10-degree tilted phone photo
            val skewBmp = Bitmap.createBitmap(1200, 800, Bitmap.Config.ARGB_8888)
            val skewFile = File(dir, "skewed.png")
            try {
                val c = Canvas(skewBmp)
                c.drawColor(Color.rgb(245, 243, 238))
                c.save()
                c.rotate(10f, 600f, 400f)
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.rgb(25, 25, 30)
                    textSize = 46f
                    typeface = Typeface.SANS_SERIF
                }
                c.drawText("倾斜拍摄文档识别测试", 200f, 320f, p)
                c.drawText("SKEW-ANGLE-10DEG-OK", 200f, 430f, p)
                c.restore()
                skewFile.outputStream().use { skewBmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            } finally {
                skewBmp.recycle()
            }
            val skewTxt = File(dir, "skew.txt")
            ocrEngine.runOcrToTextOrMarkdown(listOf(skewFile to FileFormat.PNG), FileFormat.TXT, skewTxt) {}
            val skewOut = skewTxt.readText(Charsets.UTF_8)
            android.util.Log.i("OCR_BENCH", "Skew10deg=[${skewOut.replace('\n', ' ')}]")
            assertTrue("Skewed photo OCR failed: $skewOut", skewOut.contains("SKEW") || skewOut.contains("倾斜"))

            // 4. Two-column layout end-to-end OCR reading order
            val twoColBmp = Bitmap.createBitmap(1400, 1000, Bitmap.Config.ARGB_8888)
            val twoColFile = File(dir, "two_col.png")
            try {
                val c = Canvas(twoColBmp)
                c.drawColor(Color.WHITE)
                val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.BLACK
                    textSize = 52f
                    typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                    textAlign = Paint.Align.CENTER
                }
                val bp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.BLACK
                    textSize = 34f
                    typeface = Typeface.SANS_SERIF
                }
                c.drawText("双栏期刊排版测试", 700f, 110f, tp)
                val leftRows = listOf("LEFT-ONE 左栏第一段", "LEFT-TWO 左栏第二段", "LEFT-THREE 左栏第三段", "LEFT-FOUR 左栏第四段")
                val rightRows = listOf("RIGHT-ONE 右栏第一段", "RIGHT-TWO 右栏第二段", "RIGHT-THREE 右栏第三段", "RIGHT-FOUR 右栏第四段")
                leftRows.forEachIndexed { idx, s -> c.drawText(s, 80f, 250f + idx * 120f, bp) }
                rightRows.forEachIndexed { idx, s -> c.drawText(s, 780f, 250f + idx * 120f, bp) }
                twoColFile.outputStream().use { twoColBmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            } finally {
                twoColBmp.recycle()
            }
            val twoColTxt = File(dir, "two_col.txt")
            ocrEngine.runOcrToTextOrMarkdown(listOf(twoColFile to FileFormat.PNG), FileFormat.TXT, twoColTxt) {}
            val twoColOut = twoColTxt.readText(Charsets.UTF_8)
            android.util.Log.i("OCR_BENCH", "TwoCol=[${twoColOut.replace('\n', ' ')}]")
            val lastLeftIdx = twoColOut.lastIndexOf("LEFT")
            val firstRightIdx = twoColOut.indexOf("RIGHT")
            assertTrue("Two-column reading order should read left column before right column: $twoColOut", lastLeftIdx >= 0 && firstRightIdx > lastLeftIdx)

            // 5. 5-page scanned PDF -> Searchable PDF benchmark across FAST_COMPRESS & RECOMMENDED
            val scan5Pdf = File(dir, "scan_5pages.pdf")
            val doc5 = PdfDocument()
            try {
                for (p in 1..5) {
                    val bmp = createTextBitmap(
                        width = 1100,
                        height = 1500,
                        title = "多页扫描文档第 $p 页",
                        lines = listOf(
                            "Page $p benchmark content for OmniFormat OCR.",
                            "离线双层可搜索 PDF 性能与体积实测编号 P00$p"
                        )
                    )
                    try {
                        val page = doc5.startPage(PdfDocument.PageInfo.Builder(595, 842, p).create())
                        page.canvas.drawColor(Color.WHITE)
                        page.canvas.drawBitmap(bmp, null, android.graphics.RectF(0f, 0f, 595f, 842f), null)
                        doc5.finishPage(page)
                    } finally {
                        bmp.recycle()
                    }
                }
                scan5Pdf.outputStream().use { doc5.writeTo(it) }
            } finally {
                doc5.close()
            }

            val fastPdf = File(dir, "searchable_5p_fast.pdf")
            val t0 = android.os.SystemClock.elapsedRealtime()
            ocrEngine.runOcrToSearchablePdf(listOf(scan5Pdf to FileFormat.PDF), QualityPreset.FAST_COMPRESS, fastPdf) {}
            val fastMs = android.os.SystemClock.elapsedRealtime() - t0

            val recPdf = File(dir, "searchable_5p_rec.pdf")
            val t1 = android.os.SystemClock.elapsedRealtime()
            ocrEngine.runOcrToSearchablePdf(listOf(scan5Pdf to FileFormat.PDF), QualityPreset.RECOMMENDED, recPdf) {}
            val recMs = android.os.SystemClock.elapsedRealtime() - t1

            android.util.Log.i(
                "OCR_BENCH",
                "5PagePdf: src=${scan5Pdf.length() / 1024}KB fast=${fastPdf.length() / 1024}KB(${fastMs}ms) rec=${recPdf.length() / 1024}KB(${recMs}ms)"
            )

            // Verify all 5 pages are searchable & extractable in recPdf AND contain ISO 32000-1 `3 Tr`!
            val all5Text = PDDocument.load(recPdf).use { doc ->
                assertEquals(5, doc.numberOfPages)
                val p0Parser = com.tom_roush.pdfbox.pdfparser.PDFStreamParser(doc.getPage(0))
                p0Parser.parse()
                val tokens = p0Parser.tokens
                var hasThreeTr = false
                for (i in 1 until tokens.size) {
                    val prev = tokens[i - 1]
                    val cur = tokens[i]
                    if (prev is com.tom_roush.pdfbox.cos.COSInteger && prev.intValue() == 3 &&
                        cur is com.tom_roush.pdfbox.contentstream.operator.Operator && cur.name == "Tr"
                    ) {
                        hasThreeTr = true
                        break
                    }
                }
                assertTrue("OPT-4: Dual-layer searchable PDF page 0 must embed ISO 32000-1 `3 Tr` invisible rendering mode!", hasThreeTr)
                PDFTextStripper().getText(doc)
            }
            for (p in 1..5) {
                assertTrue("5-page searchable PDF missing page $p text: $all5Text", all5Text.contains("P00$p") || all5Text.contains("Page $p"))
            }

            // 6. OPT-1: EXIF-stripped 90-degree sideways PNG + 180-degree upside-down PNG auto-orientation
            val uprightSource = createTextBitmap(
                width = 1100,
                height = 700,
                title = "无EXIF自动旋正测试",
                lines = listOf("AUTO-ROTATE-90-OK 2026")
            )
            val sidewaysPng = File(dir, "sideways_no_exif.png")
            val upsideDownPng = File(dir, "upside_down_no_exif.png")
            try {
                val rot90 = Bitmap.createBitmap(
                    uprightSource, 0, 0, uprightSource.width, uprightSource.height,
                    Matrix().apply { postRotate(270f) }, true
                )
                try {
                    sidewaysPng.outputStream().use { rot90.compress(Bitmap.CompressFormat.PNG, 100, it) }
                } finally {
                    rot90.recycle()
                }
                val rot180 = Bitmap.createBitmap(
                    uprightSource, 0, 0, uprightSource.width, uprightSource.height,
                    Matrix().apply { postRotate(180f) }, true
                )
                try {
                    upsideDownPng.outputStream().use { rot180.compress(Bitmap.CompressFormat.PNG, 100, it) }
                } finally {
                    rot180.recycle()
                }
            } finally {
                uprightSource.recycle()
            }

            val rot90Txt = File(dir, "rot90.txt")
            val pageEvents = mutableListOf<Pair<Int, Int>>()
            ocrEngine.runOcrToTextOrMarkdown(
                sources = listOf(sidewaysPng to FileFormat.PNG, upsideDownPng to FileFormat.PNG),
                targetFormat = FileFormat.TXT,
                outputFile = rot90Txt,
                onPageProgress = { cur, tot -> pageEvents += (cur to tot) }
            ) {}
            val rotOut = rot90Txt.readText(Charsets.UTF_8)
            android.util.Log.i("OCR_BENCH", "OPT1_AutoRotate=[${rotOut.replace('\n', ' ')}] events=$pageEvents")
            assertEquals("OPT-6: Expected 2 per-page progress callbacks", listOf(1 to 2, 2 to 2), pageEvents)
            assertTrue("OPT-1: Auto-orientation failed on EXIF-stripped rotated PNGs: $rotOut", rotOut.contains("AUTO") || rotOut.contains("2026") || rotOut.contains("旋正"))

            // 7. OPT-3: 3-column table image -> native Word <w:tbl> & GFM pipe table
            val tblBmp = Bitmap.createBitmap(1200, 700, Bitmap.Config.ARGB_8888)
            val tblFile = File(dir, "table_scan.png")
            try {
                val c = Canvas(tblBmp)
                c.drawColor(Color.WHITE)
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.BLACK
                    textSize = 38f
                    typeface = Typeface.SANS_SERIF
                }
                val rows = listOf(
                    Triple("设备名称", "数量", "总价"),
                    Triple("工业主机", "2台", "¥4800"),
                    Triple("采集模块", "4套", "¥1600")
                )
                rows.forEachIndexed { rIdx, (c1, c2, c3) ->
                    val y = 180f + rIdx * 130f
                    c.drawText(c1, 80f, y, p)
                    c.drawText(c2, 540f, y, p)
                    c.drawText(c3, 880f, y, p)
                }
                tblFile.outputStream().use { tblBmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            } finally {
                tblBmp.recycle()
            }
            val tblMd = File(dir, "table.md")
            ocrEngine.runOcrToTextOrMarkdown(listOf(tblFile to FileFormat.PNG), FileFormat.MARKDOWN, tblMd) {}
            val tblMdText = tblMd.readText(Charsets.UTF_8)
            android.util.Log.i("OCR_BENCH", "OPT3_TableMD=[${tblMdText.replace('\n', ' ')}]")
            assertTrue("OPT-3: Expected GFM pipe table in Markdown: $tblMdText", tblMdText.contains("| --- |"))

            val tblBlocks = ocrEngine.runOcrToDocxBlocks(listOf(tblFile to FileFormat.PNG)) {}
            val tblDocx = File(dir, "table.docx")
            OfficeDocumentEngine(DocumentConverter(context, ocrEngine)).writeDocxBlocks(tblBlocks, tblDocx)
            ZipFile(tblDocx).use { zip ->
                val xml = zip.getInputStream(zip.getEntry("word/document.xml")).bufferedReader().readText()
                assertTrue("OPT-3: Expected native <w:tbl> inside OCR DOCX", xml.contains("<w:tbl>"))
            }
        } finally {
            dir.deleteRecursively()
        }
        }
    }

    private fun createTextBitmap(
        width: Int,
        height: Int,
        title: String,
        lines: List<String>,
        titleSize: Float = 52f,
        bodySize: Float = 36f
    ): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.WHITE)
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = titleSize
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(24, 24, 28)
            textSize = bodySize
            typeface = Typeface.SANS_SERIF
        }
        canvas.drawText(title, width / 2f, titleSize * 2.2f, titlePaint)
        var y = titleSize * 4.2f
        for (line in lines) {
            canvas.drawText(line, width * 0.08f, y, bodyPaint)
            y += bodySize * 1.9f
        }
        return bmp
    }

    private fun renderDocumentImage(
        target: File,
        width: Int,
        height: Int,
        title: String,
        lines: List<String>,
        titleSize: Float = 52f,
        bodySize: Float = 36f
    ): File {
        val bmp = createTextBitmap(width, height, title, lines, titleSize, bodySize)
        try {
            target.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } finally {
            bmp.recycle()
        }
        return target
    }

    private fun createPureScannedPdf(target: File, title: String, lines: List<String>): File {
        val doc = PdfDocument()
        val bmp = createTextBitmap(1100, 1500, title, lines)
        try {
            val page = doc.startPage(PdfDocument.PageInfo.Builder(595, 842, 1).create())
            page.canvas.drawColor(Color.WHITE)
            page.canvas.drawBitmap(bmp, null, android.graphics.RectF(0f, 0f, 595f, 842f), null)
            doc.finishPage(page)
            target.outputStream().use { doc.writeTo(it) }
        } finally {
            bmp.recycle()
            doc.close()
        }
        return target
    }

    private fun createMixedNativeAndScannedPdf(target: File): File {
        val doc = PdfDocument()
        val scanBmp = createTextBitmap(
            width = 1100,
            height = 1500,
            title = "第二页扫描图片",
            lines = listOf("MIXED-PAGE-TWO OCR Verification")
        )
        try {
            // Page 1: real vector text
            val p1 = doc.startPage(PdfDocument.PageInfo.Builder(595, 842, 1).create())
            p1.canvas.drawColor(Color.WHITE)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK
                textSize = 18f
            }
            p1.canvas.drawText("Native Vector Page One", 56f, 120f, paint)
            doc.finishPage(p1)

            // Page 2: pure raster bitmap only
            val p2 = doc.startPage(PdfDocument.PageInfo.Builder(595, 842, 2).create())
            p2.canvas.drawColor(Color.WHITE)
            p2.canvas.drawBitmap(scanBmp, null, android.graphics.RectF(0f, 0f, 595f, 842f), null)
            doc.finishPage(p2)

            target.outputStream().use { doc.writeTo(it) }
        } finally {
            scanBmp.recycle()
            doc.close()
        }
        return target
    }
}
