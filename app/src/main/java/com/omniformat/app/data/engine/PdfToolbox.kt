package com.omniformat.app.data.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.ParcelFileDescriptor
import android.graphics.pdf.PdfRenderer
import com.omniformat.app.domain.model.PdfPageNumberFormat
import com.omniformat.app.domain.model.PdfPageNumberPosition
import com.omniformat.app.domain.model.PdfPagePlanItem
import com.omniformat.app.domain.model.PdfSignPageScope
import com.omniformat.app.domain.model.QualityPreset
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.multipdf.PDFMergerUtility
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.util.Matrix
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Pure offline PDF toolbox powered by pdfbox-android + Android PdfRenderer:
 * - Streaming multi-PDF merge (lossless vector preservation)
 * - Page-range extraction or fixed-chunk split into ZIP
 * - Embedded image re-compression (PDF size shrink)
 * - Page count probing
 */
@Singleton
class PdfToolbox @Inject constructor(
    @param:ApplicationContext private val context: Context
) {
    private val pdfBoxReady = AtomicBoolean(false)

    private fun ensurePdfBoxInitialized() {
        if (pdfBoxReady.compareAndSet(false, true)) {
            PDFBoxResourceLoader.init(context.applicationContext)
        }
    }

    suspend fun probePageCount(pdfFile: File): Int = withContext(Dispatchers.IO) {
        ensurePdfBoxInitialized()
        ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            PdfRenderer(pfd).use { renderer -> renderer.pageCount }
        }
    }

    /**
     * Renders a single lightweight thumbnail bitmap for the visual PDF Page Organizer UI.
     */
    suspend fun renderPageThumbnail(
        pdfFile: File,
        pageIndex: Int,
        maxSidePx: Int = 280
    ): Bitmap? = withContext(Dispatchers.IO) {
        if (!pdfFile.exists() || pageIndex < 0) return@withContext null
        runCatching {
            ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    if (pageIndex >= renderer.pageCount) return@use null
                    renderer.openPage(pageIndex).use { page ->
                        val pw = page.width.coerceAtLeast(1)
                        val ph = page.height.coerceAtLeast(1)
                        val scale = maxSidePx.toFloat() / max(pw, ph).toFloat()
                        val targetW = (pw * scale).roundToInt().coerceAtLeast(32)
                        val targetH = (ph * scale).roundToInt().coerceAtLeast(32)
                        val bmp = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
                        bmp.eraseColor(Color.WHITE)
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        bmp
                    }
                }
            }
        }.getOrNull()
    }

    /**
     * Lossless vector PDF page organizer: reorders, deletes, and rotates individual pages
     * according to [pagePlanSpec] (e.g. `"2:90,0:0,1:180"`).
     */
    suspend fun organizePdf(
        sourceFile: File,
        pagePlanSpec: String,
        outputFile: File,
        onProgress: (Float) -> Unit
    ) = withContext(Dispatchers.IO) {
        ensurePdfBoxInitialized()
        onProgress(0.10f)
        loadPdfSafely(sourceFile).use { srcDoc ->
            val totalPages = srcDoc.numberOfPages
            require(totalPages > 0) { "PDF 文件不含任何页面" }
            val plan = parsePagePlan(pagePlanSpec, totalPages)
            require(plan.isNotEmpty()) { "至少需要保留 1 页才能导出 PDF" }

            PDDocument().use { outDoc ->
                plan.forEachIndexed { idx, item ->
                    ensureActive()
                    val srcPage = srcDoc.getPage(item.originalPageIndex)
                    val imported = outDoc.importPage(srcPage)
                    if (item.rotationDegrees != 0) {
                        val combined = ((imported.rotation + item.rotationDegrees) % 360 + 360) % 360
                        imported.rotation = combined
                    }
                    onProgress(0.15f + 0.72f * ((idx + 1).toFloat() / plan.size))
                }
                ensureActive()
                outDoc.save(outputFile)
            }
        }
        onProgress(0.96f)
    }

    /**
     * Encrypts an unencrypted PDF with AES-256 standard password protection.
     */
    suspend fun encryptPdf(
        sourceFile: File,
        password: String,
        outputFile: File,
        onProgress: (Float) -> Unit
    ) = withContext(Dispatchers.IO) {
        val cleanPwd = password.trim()
        require(cleanPwd.isNotEmpty()) { "请输入要设置的 PDF 加密密码" }
        ensurePdfBoxInitialized()
        onProgress(0.12f)
        val doc = try {
            PDDocument.load(sourceFile, MemoryUsageSetting.setupTempFileOnly())
        } catch (e: InvalidPasswordException) {
            throw IllegalArgumentException("该 PDF 已有密码保护，请切换为「解密」模式", e)
        }
        doc.use { pd ->
            if (pd.isEncrypted) {
                throw IllegalArgumentException("该 PDF 已有密码保护，请切换为「解密」模式")
            }
            ensureActive()
            onProgress(0.42f)
            val ap = AccessPermission()
            val policy = StandardProtectionPolicy(cleanPwd, cleanPwd, ap).apply {
                encryptionKeyLength = 256
                isPreferAES = true
            }
            pd.protect(policy)
            ensureActive()
            onProgress(0.74f)
            try {
                pd.save(outputFile)
            } catch (t: Throwable) {
                if (runCatching { outputFile.canonicalPath != sourceFile.canonicalPath }.getOrDefault(false)) {
                    outputFile.delete()
                }
                throw t
            }
        }
        onProgress(0.96f)
    }

    /**
     * Decrypts a password-protected PDF and removes all security restrictions.
     */
    suspend fun unlockPdf(
        sourceFile: File,
        password: String,
        outputFile: File,
        onProgress: (Float) -> Unit
    ) = withContext(Dispatchers.IO) {
        ensurePdfBoxInitialized()
        onProgress(0.12f)
        val doc = try {
            PDDocument.load(sourceFile, password, MemoryUsageSetting.setupTempFileOnly())
        } catch (e: InvalidPasswordException) {
            val trimmed = password.trim()
            if (trimmed != password) {
                try {
                    PDDocument.load(sourceFile, trimmed, MemoryUsageSetting.setupTempFileOnly())
                } catch (e2: InvalidPasswordException) {
                    throw IllegalArgumentException("密码不正确，请核对 PDF 密码后重试", e2)
                }
            } else {
                throw IllegalArgumentException("密码不正确，请核对 PDF 密码后重试", e)
            }
        }
        doc.use { pd ->
            ensureActive()
            onProgress(0.50f)
            pd.isAllSecurityToBeRemoved = true
            ensureActive()
            onProgress(0.78f)
            try {
                pd.save(outputFile)
            } catch (t: Throwable) {
                if (runCatching { outputFile.canonicalPath != sourceFile.canonicalPath }.getOrDefault(false)) {
                    outputFile.delete()
                }
                throw t
            }
        }
        onProgress(0.96f)
    }

    /**
     * Applies a lossless vector-preserving diagonal tiled (or single centered) text watermark
     * across every page of a PDF. Renders the watermark once via Android Skia Canvas into a
     * single shared transparent [PDImageXObject] so Chinese/Japanese/Korean/Latin/Symbols work
     * identically on every Android device with negligible output size overhead.
     */
    suspend fun watermarkPdf(
        sourceFile: File,
        text: String,
        opacity: Float,
        angleDegrees: Float,
        fontSizeSp: Float,
        tiled: Boolean,
        outputFile: File,
        onProgress: (Float) -> Unit
    ) = withContext(Dispatchers.IO) {
        val cleanText = text.trim()
        require(cleanText.isNotEmpty()) { "请输入水印文字内容" }
        ensurePdfBoxInitialized()
        onProgress(0.08f)

        val safeOpacity = opacity.coerceIn(0.05f, 0.85f)
        val safeAngle = angleDegrees.coerceIn(-85f, 85f)
        val safeFontPt = fontSizeSp.coerceIn(12f, 72f)

        loadPdfSafely(sourceFile).use { doc ->
            val totalPages = doc.numberOfPages.coerceAtLeast(1)
            val stampPtSize = if (tiled) safeFontPt else (safeFontPt * 1.45f).coerceAtMost(84f)
            val (stampBitmap, stampWidthPt, stampHeightPt) = renderWatermarkStampBitmap(
                text = cleanText,
                fontSizePt = stampPtSize,
                opacity = safeOpacity,
                angleDegrees = safeAngle
            )
            try {
                val stampXObj = LosslessFactory.createFromImage(doc, stampBitmap)
                for (pageIdx in 0 until doc.numberOfPages) {
                    ensureActive()
                    val page = doc.getPage(pageIdx)
                    val box = page.cropBox ?: page.mediaBox
                    val pageW = box.width.coerceAtLeast(1f)
                    val pageH = box.height.coerceAtLeast(1f)
                    val rot = ((page.rotation % 360) + 360) % 360

                    PDPageContentStream(
                        doc,
                        page,
                        PDPageContentStream.AppendMode.APPEND,
                        true,
                        true
                    ).use { cs ->
                        cs.saveGraphicsState()
                        // Map drawing into visually upright page coordinates centered on the page
                        val visualW: Float
                        val visualH: Float
                        when (rot) {
                            90 -> {
                                cs.transform(Matrix.getTranslateInstance(box.lowerLeftX, box.lowerLeftY + pageH))
                                cs.transform(Matrix.getRotateInstance(Math.toRadians(-90.0), 0f, 0f))
                                visualW = pageH
                                visualH = pageW
                            }
                            180 -> {
                                cs.transform(Matrix.getTranslateInstance(box.lowerLeftX + pageW, box.lowerLeftY + pageH))
                                cs.transform(Matrix.getRotateInstance(Math.toRadians(180.0), 0f, 0f))
                                visualW = pageW
                                visualH = pageH
                            }
                            270 -> {
                                cs.transform(Matrix.getTranslateInstance(box.lowerLeftX + pageW, box.lowerLeftY))
                                cs.transform(Matrix.getRotateInstance(Math.toRadians(90.0), 0f, 0f))
                                visualW = pageH
                                visualH = pageW
                            }
                            else -> {
                                cs.transform(Matrix.getTranslateInstance(box.lowerLeftX, box.lowerLeftY))
                                visualW = pageW
                                visualH = pageH
                            }
                        }

                        if (!tiled) {
                            val maxFitW = visualW * 0.88f
                            val maxFitH = visualH * 0.88f
                            val scale = minOf(1f, maxFitW / stampWidthPt, maxFitH / stampHeightPt)
                            val drawW = stampWidthPt * scale
                            val drawH = stampHeightPt * scale
                            cs.drawImage(
                                stampXObj,
                                (visualW - drawW) * 0.5f,
                                (visualH - drawH) * 0.5f,
                                drawW,
                                drawH
                            )
                        } else {
                            val stepX = maxOf(stampWidthPt * 1.18f, 110f, visualW / 12f)
                            val stepY = maxOf(stampHeightPt * 1.24f, 95f, visualH / 12f)
                            var row = 0
                            var y = -stepY * 0.3f
                            while (y < visualH + stepY * 0.4f) {
                                ensureActive()
                                val rowOffset = if (row % 2 == 1) stepX * 0.5f else 0f
                                var x = -stepX * 0.4f + rowOffset
                                while (x < visualW + stepX * 0.4f) {
                                    cs.drawImage(stampXObj, x, y, stampWidthPt, stampHeightPt)
                                    x += stepX
                                }
                                y += stepY
                                row++
                            }
                        }
                        cs.restoreGraphicsState()
                    }
                    onProgress(0.15f + 0.72f * ((pageIdx + 1).toFloat() / totalPages))
                }
                ensureActive()
                doc.save(outputFile)
            } finally {
                stampBitmap.recycle()
            }
        }
        onProgress(0.96f)
    }

    private fun renderWatermarkStampBitmap(
        text: String,
        fontSizePt: Float,
        opacity: Float,
        angleDegrees: Float
    ): Triple<Bitmap, Float, Float> {
        val renderScale = 2.0f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            color = Color.rgb(92, 102, 118)
            alpha = (opacity * 255f).roundToInt().coerceIn(16, 220)
            textSize = fontSizePt * renderScale
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val textWidth = paint.measureText(text).coerceAtLeast(24f)
        val fm = paint.fontMetrics
        val textHeight = (fm.descent - fm.ascent).coerceAtLeast(20f)

        val rad = Math.toRadians(angleDegrees.toDouble())
        val absCos = abs(cos(rad)).toFloat()
        val absSin = abs(sin(rad)).toFloat()
        val pad = 16f * renderScale
        val rotW = textWidth * absCos + textHeight * absSin + pad
        val rotH = textWidth * absSin + textHeight * absCos + pad

        val maxPx = 960f
        val fitScale = minOf(1f, maxPx / max(rotW, rotH))
        val bmpW = (rotW * fitScale).roundToInt().coerceIn(32, 960)
        val bmpH = (rotH * fitScale).roundToInt().coerceIn(32, 960)

        val bmp = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.translate(bmpW * 0.5f, bmpH * 0.5f)
        canvas.scale(fitScale, fitScale)
        canvas.rotate(angleDegrees)
        val baselineY = -(fm.ascent + fm.descent) * 0.5f
        canvas.drawText(text, 0f, baselineY, paint)

        val widthPt = rotW / renderScale
        val heightPt = rotH / renderScale
        return Triple(bmp, widthPt, heightPt)
    }

    /**
     * Stamps vector (or crisp 3x Skia CJK) page numbers onto every page of a PDF without
     * rasterizing original vector content, honoring `0°/90°/180°/270°` page rotation and optional
     * cover-page skipping.
     */
    suspend fun addPageNumbers(
        sourceFile: File,
        format: PdfPageNumberFormat,
        position: PdfPageNumberPosition,
        fontSizePt: Float,
        marginPt: Float,
        skipFirstPage: Boolean,
        outputFile: File,
        onProgress: (Float) -> Unit
    ) = withContext(Dispatchers.IO) {
        ensurePdfBoxInitialized()
        onProgress(0.10f)

        val safeFontPt = fontSizePt.coerceIn(8f, 20f)
        val safeMarginPt = marginPt.coerceIn(12f, 48f)

        loadPdfSafely(sourceFile).use { doc ->
            val totalPages = doc.numberOfPages
            require(totalPages > 0) { "PDF 文件不含任何页面" }
            val startIndex = if (skipFirstPage && totalPages > 1) 1 else 0
            val numberedTotal = (totalPages - startIndex).coerceAtLeast(1)
            val helvetica = PDType1Font.HELVETICA

            for (pageIdx in startIndex until totalPages) {
                ensureActive()
                val displayNum = (pageIdx - startIndex) + 1
                val label = formatPageNumberLabel(displayNum, numberedTotal, format)
                val page = doc.getPage(pageIdx)
                val box = page.cropBox ?: page.mediaBox
                val pageW = box.width.coerceAtLeast(1f)
                val pageH = box.height.coerceAtLeast(1f)
                val rot = ((page.rotation % 360) + 360) % 360

                PDPageContentStream(
                    doc,
                    page,
                    PDPageContentStream.AppendMode.APPEND,
                    true,
                    true
                ).use { cs ->
                    cs.saveGraphicsState()
                    val visualW: Float
                    val visualH: Float
                    when (rot) {
                        90 -> {
                            cs.transform(Matrix.getTranslateInstance(box.lowerLeftX, box.lowerLeftY + pageH))
                            cs.transform(Matrix.getRotateInstance(Math.toRadians(-90.0), 0f, 0f))
                            visualW = pageH
                            visualH = pageW
                        }
                        180 -> {
                            cs.transform(Matrix.getTranslateInstance(box.lowerLeftX + pageW, box.lowerLeftY + pageH))
                            cs.transform(Matrix.getRotateInstance(Math.toRadians(180.0), 0f, 0f))
                            visualW = pageW
                            visualH = pageH
                        }
                        270 -> {
                            cs.transform(Matrix.getTranslateInstance(box.lowerLeftX + pageW, box.lowerLeftY))
                            cs.transform(Matrix.getRotateInstance(Math.toRadians(90.0), 0f, 0f))
                            visualW = pageH
                            visualH = pageW
                        }
                        else -> {
                            cs.transform(Matrix.getTranslateInstance(box.lowerLeftX, box.lowerLeftY))
                            visualW = pageW
                            visualH = pageH
                        }
                    }

                    if (format == PdfPageNumberFormat.CJK_PAGE) {
                        val (bmp, wPt, hPt) = renderPageNumberStampBitmap(label, safeFontPt)
                        try {
                            val xObj = LosslessFactory.createFromImage(doc, bmp)
                            val drawX = when (position) {
                                PdfPageNumberPosition.BOTTOM_CENTER -> ((visualW - wPt) * 0.5f).coerceAtLeast(4f)
                                PdfPageNumberPosition.BOTTOM_RIGHT,
                                PdfPageNumberPosition.TOP_RIGHT -> (visualW - safeMarginPt - wPt).coerceAtLeast(4f)
                            }
                            val drawY = when (position) {
                                PdfPageNumberPosition.BOTTOM_CENTER,
                                PdfPageNumberPosition.BOTTOM_RIGHT -> safeMarginPt.coerceAtMost((visualH - hPt).coerceAtLeast(4f))
                                PdfPageNumberPosition.TOP_RIGHT -> (visualH - safeMarginPt - hPt).coerceAtLeast(4f)
                            }
                            cs.drawImage(xObj, drawX, drawY, wPt, hPt)
                        } finally {
                            bmp.recycle()
                        }
                    } else {
                        val textW = (helvetica.getStringWidth(label) / 1000f) * safeFontPt
                        val drawX = when (position) {
                            PdfPageNumberPosition.BOTTOM_CENTER -> ((visualW - textW) * 0.5f).coerceAtLeast(4f)
                            PdfPageNumberPosition.BOTTOM_RIGHT,
                            PdfPageNumberPosition.TOP_RIGHT -> (visualW - safeMarginPt - textW).coerceAtLeast(4f)
                        }
                        val drawY = when (position) {
                            PdfPageNumberPosition.BOTTOM_CENTER,
                            PdfPageNumberPosition.BOTTOM_RIGHT -> safeMarginPt.coerceAtMost((visualH - safeFontPt).coerceAtLeast(4f))
                            PdfPageNumberPosition.TOP_RIGHT -> (visualH - safeMarginPt - safeFontPt).coerceAtLeast(4f)
                        }
                        cs.setNonStrokingColor(68f / 255f, 76f / 255f, 90f / 255f)
                        cs.beginText()
                        cs.setFont(helvetica, safeFontPt)
                        cs.newLineAtOffset(drawX, drawY)
                        cs.showText(label)
                        cs.endText()
                    }
                    cs.restoreGraphicsState()
                }
                onProgress(0.15f + 0.75f * ((pageIdx + 1).toFloat() / totalPages))
            }
            ensureActive()
            doc.save(outputFile)
        }
        onProgress(0.96f)
    }

    private fun renderPageNumberStampBitmap(
        text: String,
        fontSizePt: Float
    ): Triple<Bitmap, Float, Float> {
        val renderScale = 3.0f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            color = Color.rgb(68, 76, 90)
            textSize = fontSizePt * renderScale
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
            textAlign = Paint.Align.CENTER
        }
        val textW = paint.measureText(text).coerceAtLeast(16f)
        val fm = paint.fontMetrics
        val textH = (fm.descent - fm.ascent).coerceAtLeast(14f)
        val pad = 4f * renderScale
        val bmpW = (textW + pad * 2f).roundToInt().coerceIn(16, 1024)
        val bmpH = (textH + pad * 2f).roundToInt().coerceIn(16, 256)
        val bmp = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val baselineY = bmpH * 0.5f - (fm.ascent + fm.descent) * 0.5f
        canvas.drawText(text, bmpW * 0.5f, baselineY, paint)
        return Triple(bmp, bmpW / renderScale, bmpH / renderScale)
    }

    /**
     * Losslessly overlays a transparent PNG electronic signature or seal onto selected page(s)
     * of a PDF without rasterizing original vector text or graphics.
     *
     * @param centerXRatio normalized horizontal center in visual upright page space (`0f..1f`, left→right)
     * @param centerYRatio normalized vertical center in visual upright page space (`0f..1f`, top→bottom)
     * @param widthRatio normalized signature width relative to visual page width (`0.08f..0.70f`)
     */
    suspend fun signPdf(
        sourceFile: File,
        signatureImageFile: File,
        pageIndex: Int,
        scope: PdfSignPageScope,
        centerXRatio: Float,
        centerYRatio: Float,
        widthRatio: Float,
        outputFile: File,
        dateText: String = "",
        onProgress: (Float) -> Unit
    ) = withContext(Dispatchers.IO) {
        require(signatureImageFile.exists() && signatureImageFile.length() > 0L) {
            "请先手写签名或选择签名照片"
        }
        ensurePdfBoxInitialized()
        onProgress(0.10f)

        val rawSigBitmap = BitmapFactory.decodeFile(
            signatureImageFile.absolutePath,
            BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
        ) ?: throw IllegalArgumentException("无法读取签名图片，请重新生成签名")

        val cleanDate = dateText.trim()
        val sigBitmap = if (cleanDate.isNotEmpty()) {
            val composed = composeSignatureWithDateBitmap(rawSigBitmap, cleanDate)
            rawSigBitmap.recycle()
            composed
        } else {
            rawSigBitmap
        }

        try {
            require(sigBitmap.width > 0 && sigBitmap.height > 0) { "签名图片尺寸无效" }
            val sigAspect = sigBitmap.height.toFloat() / sigBitmap.width.toFloat()

            loadPdfSafely(sourceFile).use { doc ->
                val totalPages = doc.numberOfPages
                require(totalPages > 0) { "PDF 文件不含任何页面" }
                val targetIndices = when (scope) {
                    PdfSignPageScope.CURRENT_PAGE -> listOf(pageIndex.coerceIn(0, totalPages - 1))
                    PdfSignPageScope.LAST_PAGE -> listOf(totalPages - 1)
                    PdfSignPageScope.ALL_PAGES -> (0 until totalPages).toList()
                }
                val sigXObj = LosslessFactory.createFromImage(doc, sigBitmap)
                val safeXRatio = centerXRatio.coerceIn(0f, 1f)
                val safeYRatio = centerYRatio.coerceIn(0f, 1f)
                val safeWRatio = widthRatio.coerceIn(0.08f, 0.70f)

                targetIndices.forEachIndexed { idx, pIdx ->
                    ensureActive()
                    val page = doc.getPage(pIdx)
                    val box = page.cropBox ?: page.mediaBox
                    val pageW = box.width.coerceAtLeast(1f)
                    val pageH = box.height.coerceAtLeast(1f)
                    val rot = ((page.rotation % 360) + 360) % 360

                    PDPageContentStream(
                        doc,
                        page,
                        PDPageContentStream.AppendMode.APPEND,
                        true,
                        true
                    ).use { cs ->
                        cs.saveGraphicsState()
                        val visualW: Float
                        val visualH: Float
                        when (rot) {
                            90 -> {
                                cs.transform(Matrix.getTranslateInstance(box.lowerLeftX, box.lowerLeftY + pageH))
                                cs.transform(Matrix.getRotateInstance(Math.toRadians(-90.0), 0f, 0f))
                                visualW = pageH
                                visualH = pageW
                            }
                            180 -> {
                                cs.transform(Matrix.getTranslateInstance(box.lowerLeftX + pageW, box.lowerLeftY + pageH))
                                cs.transform(Matrix.getRotateInstance(Math.toRadians(180.0), 0f, 0f))
                                visualW = pageW
                                visualH = pageH
                            }
                            270 -> {
                                cs.transform(Matrix.getTranslateInstance(box.lowerLeftX + pageW, box.lowerLeftY))
                                cs.transform(Matrix.getRotateInstance(Math.toRadians(90.0), 0f, 0f))
                                visualW = pageH
                                visualH = pageW
                            }
                            else -> {
                                cs.transform(Matrix.getTranslateInstance(box.lowerLeftX, box.lowerLeftY))
                                visualW = pageW
                                visualH = pageH
                            }
                        }

                        var drawW = visualW * safeWRatio
                        var drawH = drawW * sigAspect
                        val maxDrawH = visualH * 0.45f
                        if (drawH > maxDrawH && drawH > 0f) {
                            val shrink = maxDrawH / drawH
                            drawW *= shrink
                            drawH *= shrink
                        }
                        val pdfCenterX = visualW * safeXRatio
                        val pdfCenterY = visualH * (1f - safeYRatio)
                        val drawX = (pdfCenterX - drawW * 0.5f).coerceIn(0f, maxOf(0f, visualW - drawW))
                        val drawY = (pdfCenterY - drawH * 0.5f).coerceIn(0f, maxOf(0f, visualH - drawH))
                        cs.drawImage(sigXObj, drawX, drawY, drawW, drawH)
                        cs.restoreGraphicsState()
                    }
                    onProgress(0.18f + 0.72f * ((idx + 1).toFloat() / targetIndices.size))
                }
                ensureActive()
                doc.save(outputFile)
            }
        } finally {
            sigBitmap.recycle()
        }
        onProgress(0.96f)
    }

    /**
     * Composites a crisp anti-aliased date stamp line directly beneath a transparent signature
     * bitmap so ISO / slash / CJK dates render with 100% font fidelity offline.
     */
    private fun composeSignatureWithDateBitmap(signature: Bitmap, dateText: String): Bitmap {
        val sigW = signature.width.coerceAtLeast(1)
        val sigH = signature.height.coerceAtLeast(1)
        val targetW = max(sigW, 320)
        val textSizePx = (targetW * 0.088f).coerceIn(22f, 64f)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            color = Color.rgb(30, 41, 59)
            textSize = textSizePx
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
            textAlign = Paint.Align.CENTER
        }
        val measuredW = paint.measureText(dateText).roundToInt() + 24
        val fm = paint.fontMetrics
        val textH = (fm.descent - fm.ascent).roundToInt().coerceAtLeast(24)
        val gap = (textH * 0.28f).roundToInt().coerceAtLeast(8)
        val outW = max(targetW, measuredW).coerceIn(64, 1400)
        val outH = (sigH + gap + textH + 10).coerceIn(64, 1400)

        val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val sigLeft = (outW - sigW) * 0.5f
        canvas.drawBitmap(signature, sigLeft, 0f, null)
        val baseline = sigH + gap - fm.ascent
        canvas.drawText(dateText, outW * 0.5f, baseline, paint)
        return out
    }

    suspend fun mergePdfs(
        sources: List<File>,
        outputFile: File,
        onProgress: (Float) -> Unit
    ) = withContext(Dispatchers.IO) {
        require(sources.size >= 2) { "至少需要 2 份 PDF 才能合并" }
        ensurePdfBoxInitialized()
        onProgress(0.15f)
        val merger = PDFMergerUtility()
        sources.forEach { src ->
            ensureActive()
            merger.addSource(src)
        }
        ensureActive()
        onProgress(0.35f)
        outputFile.outputStream().buffered().use { out ->
            merger.destinationStream = out
            merger.mergeDocuments(MemoryUsageSetting.setupTempFileOnly())
            out.flush()
        }
        onProgress(0.95f)
    }

    private fun loadPdfSafely(sourceFile: File): PDDocument {
        val doc = try {
            PDDocument.load(sourceFile, MemoryUsageSetting.setupTempFileOnly())
        } catch (e: InvalidPasswordException) {
            throw IllegalArgumentException("该 PDF 文件已加密，暂不支持直接处理", e)
        }
        if (doc.isEncrypted) {
            runCatching { doc.close() }
            throw IllegalArgumentException("该 PDF 文件已加密，暂不支持直接处理")
        }
        return doc
    }

    suspend fun splitPdfByRanges(
        sourceFile: File,
        pageRangeSpec: String,
        outputFile: File,
        onProgress: (Float) -> Unit
    ) = withContext(Dispatchers.IO) {
        ensurePdfBoxInitialized()
        onProgress(0.12f)
        loadPdfSafely(sourceFile).use { srcDoc ->
            val totalPages = srcDoc.numberOfPages
            require(totalPages > 0) { "PDF 文件不含任何页面" }
            val selectedPages = parsePageRanges(pageRangeSpec, totalPages)
            require(selectedPages.isNotEmpty()) { "页码范围未匹配到任何有效页面（共 $totalPages 页）" }

            PDDocument().use { outDoc ->
                selectedPages.forEachIndexed { idx, pageNum ->
                    ensureActive()
                    outDoc.importPage(srcDoc.getPage(pageNum - 1))
                    onProgress(0.20f + 0.65f * ((idx + 1).toFloat() / selectedPages.size))
                }
                outDoc.save(outputFile)
            }
        }
        onProgress(0.95f)
    }

    suspend fun splitPdfByChunkSize(
        sourceFile: File,
        pagesPerChunk: Int,
        baseName: String,
        outputZipFile: File,
        onProgress: (Float) -> Unit
    ) = withContext(Dispatchers.IO) {
        ensurePdfBoxInitialized()
        onProgress(0.10f)
        loadPdfSafely(sourceFile).use { srcDoc ->
            val totalPages = srcDoc.numberOfPages
            require(totalPages > 0) { "PDF 文件不含任何页面" }
            val chunks = buildFixedChunkRanges(totalPages, pagesPerChunk)
            val cleanBase = baseName.ifBlank { "split" }

            ZipOutputStream(BufferedOutputStream(outputZipFile.outputStream(), 64 * 1024)).use { zos ->
                zos.setLevel(Deflater.DEFAULT_COMPRESSION)
                chunks.forEachIndexed { idx, range ->
                    ensureActive()
                    val tempChunk = File.createTempFile("omni_pdf_chunk_", ".pdf", outputZipFile.parentFile)
                    try {
                        PDDocument().use { chunkDoc ->
                            for (pageNum in range) {
                                ensureActive()
                                chunkDoc.importPage(srcDoc.getPage(pageNum - 1))
                            }
                            chunkDoc.save(tempChunk)
                        }
                        val label = if (range.first == range.last) {
                            "${cleanBase}_p${range.first}.pdf"
                        } else {
                            "${cleanBase}_p${range.first}-${range.last}.pdf"
                        }
                        zos.putNextEntry(ZipEntry(label))
                        tempChunk.inputStream().use { it.copyTo(zos, 64 * 1024) }
                        zos.closeEntry()
                    } finally {
                        tempChunk.delete()
                    }
                    onProgress(0.15f + 0.78f * ((idx + 1).toFloat() / chunks.size))
                }
                zos.flush()
            }
        }
        onProgress(0.96f)
    }

    suspend fun compressPdf(
        sourceFile: File,
        quality: QualityPreset,
        outputFile: File,
        onProgress: (Float) -> Unit
    ) = withContext(Dispatchers.IO) {
        ensurePdfBoxInitialized()
        onProgress(0.10f)

        val (maxImageSide, jpegQuality) = when (quality) {
            QualityPreset.FAST_COMPRESS -> 1080 to 0.56f
            QualityPreset.RECOMMENDED -> 1480 to 0.72f
            QualityPreset.LOSSLESS -> 2048 to 0.86f
        }

        loadPdfSafely(sourceFile).use { doc ->
            val totalPages = doc.numberOfPages.coerceAtLeast(1)
            val recompressedCache = java.util.IdentityHashMap<com.tom_roush.pdfbox.cos.COSBase, PDImageXObject?>()
            val visitedForms = java.util.Collections.newSetFromMap(
                java.util.IdentityHashMap<com.tom_roush.pdfbox.cos.COSBase, Boolean>()
            )

            suspend fun compressResources(resources: com.tom_roush.pdfbox.pdmodel.PDResources?) {
                if (resources == null) return
                val xObjNames = resources.xObjectNames?.toList().orEmpty()
                for (name in xObjNames) {
                    ensureActive()
                    val xObj = runCatching { resources.getXObject(name) }.getOrNull() ?: continue
                    when (xObj) {
                        is com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject -> {
                            val formCos = xObj.cosObject
                            if (visitedForms.add(formCos)) {
                                compressResources(xObj.resources)
                            }
                        }
                        is PDImageXObject -> {
                            val streamCos = xObj.cosObject
                            if (recompressedCache.containsKey(streamCos)) {
                                recompressedCache[streamCos]?.let { cached -> resources.put(name, cached) }
                                continue
                            }
                            // Preserve transparent/masked images (e.g. stamps, signatures with SMask) and tiny icons
                            val hasTransparencyMask = xObj.isStencil ||
                                runCatching { xObj.softMask != null || xObj.mask != null }.getOrDefault(false)
                            if (hasTransparencyMask || (xObj.width <= 96 && xObj.height <= 96)) {
                                recompressedCache[streamCos] = null
                                continue
                            }
                            val originalBytes: Long = runCatching { xObj.stream.length.toLong() }.getOrDefault(-1L)
                            val srcBmp = runCatching { xObj.image }.getOrNull()
                            if (srcBmp == null) {
                                recompressedCache[streamCos] = null
                                continue
                            }
                            val prepared = prepareScaledWhiteOpaqueBitmap(srcBmp, maxImageSide)
                            try {
                                val recompressed = JPEGFactory.createFromImage(doc, prepared, jpegQuality)
                                val newBytes: Long = runCatching { recompressed.stream.length.toLong() }.getOrDefault(-1L)
                                if (originalBytes <= 0L || newBytes <= 0L || newBytes < (originalBytes * 0.95).toLong()) {
                                    resources.put(name, recompressed)
                                    recompressedCache[streamCos] = recompressed
                                } else {
                                    recompressedCache[streamCos] = null
                                }
                            } finally {
                                if (prepared !== srcBmp) prepared.recycle()
                                srcBmp.recycle()
                            }
                        }
                    }
                }
            }

            for (pageIndex in 0 until doc.numberOfPages) {
                ensureActive()
                compressResources(doc.getPage(pageIndex).resources)
                onProgress(0.15f + 0.70f * ((pageIndex + 1).toFloat() / totalPages))
            }
            doc.save(outputFile)
        }
        // Never produce a "compressed" PDF larger than the source file.
        if (outputFile.exists() && sourceFile.length() > 0L && outputFile.length() > sourceFile.length()) {
            sourceFile.inputStream().use { input ->
                outputFile.outputStream().use { out ->
                    input.copyTo(out, 64 * 1024)
                    out.flush()
                }
            }
        }
        onProgress(0.96f)
    }

    private fun prepareScaledWhiteOpaqueBitmap(src: Bitmap, maxSide: Int): Bitmap {
        val longest = max(src.width, src.height)
        val targetW: Int
        val targetH: Int
        if (longest > maxSide && longest > 0) {
            val ratio = maxSide.toFloat() / longest.toFloat()
            targetW = (src.width * ratio).roundToInt().coerceAtLeast(1)
            targetH = (src.height * ratio).roundToInt().coerceAtLeast(1)
        } else {
            targetW = src.width
            targetH = src.height
        }

        val scaled = if (targetW != src.width || targetH != src.height) {
            Bitmap.createScaledBitmap(src, targetW, targetH, true)
        } else {
            src
        }

        if (!scaled.hasAlpha()) return scaled

        val flattened = Bitmap.createBitmap(scaled.width, scaled.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(flattened)
        canvas.drawColor(Color.WHITE)
        canvas.drawBitmap(scaled, 0f, 0f, null)
        if (scaled !== src) scaled.recycle()
        return flattened
    }

    companion object {
        /**
         * Parses expressions like `"1-3, 5, 8-10"` into ordered unique 1-based page numbers
         * within `1..totalPages`.
         */
        fun parsePageRanges(spec: String, totalPages: Int): List<Int> {
            if (totalPages <= 0) return emptyList()
            val cleaned = spec.trim()
            if (cleaned.isEmpty()) return (1..totalPages).toList()

            val result = LinkedHashSet<Int>()
            cleaned.split(',', '，', ';', '；').forEach { rawToken ->
                val token = rawToken.trim()
                if (token.isEmpty()) return@forEach
                val dashIdx = token.indexOf('-')
                if (dashIdx > 0) {
                    val start = token.substring(0, dashIdx).trim().toIntOrNull()
                    val end = token.substring(dashIdx + 1).trim().toIntOrNull()
                    if (start != null && end != null) {
                        val lo = minOf(start, end).coerceIn(1, totalPages)
                        val hi = maxOf(start, end).coerceIn(1, totalPages)
                        for (p in lo..hi) result.add(p)
                    }
                } else {
                    val page = token.toIntOrNull()
                    if (page != null && page in 1..totalPages) {
                        result.add(page)
                    }
                }
            }
            return result.toList()
        }

        fun buildFixedChunkRanges(totalPages: Int, pagesPerChunk: Int): List<IntRange> {
            if (totalPages <= 0) return emptyList()
            val step = pagesPerChunk.coerceIn(1, totalPages)
            val ranges = mutableListOf<IntRange>()
            var start = 1
            while (start <= totalPages) {
                val end = (start + step - 1).coerceAtMost(totalPages)
                ranges += start..end
                start = end + 1
            }
            return ranges
        }

        /**
         * Encodes an ordered list of [PdfPagePlanItem] into compact string spec `"0:90,2:0,1:180"`.
         */
        fun formatPageNumberLabel(
            displayIndex: Int,
            displayTotal: Int,
            format: PdfPageNumberFormat
        ): String {
            val safeIdx = displayIndex.coerceAtLeast(1)
            val safeTot = displayTotal.coerceAtLeast(safeIdx)
            return when (format) {
                PdfPageNumberFormat.PAGE_OF_TOTAL -> "$safeIdx / $safeTot"
                PdfPageNumberFormat.PAGE_ONLY -> "$safeIdx"
                PdfPageNumberFormat.CJK_PAGE -> "第 $safeIdx 页"
            }
        }

        fun encodePagePlan(items: List<PdfPagePlanItem>): String =
            items.joinToString(",") { item ->
                val normRot = ((item.rotationDegrees % 360) + 360) % 360
                "${item.originalPageIndex}:$normRot"
            }

        /**
         * Parses `"0:90,2:0,1:180"` into validated [PdfPagePlanItem] entries within `0 until totalPages`.
         * Falls back to identity page order when [spec] is blank.
         */
        fun parsePagePlan(spec: String, totalPages: Int): List<PdfPagePlanItem> {
            if (totalPages <= 0) return emptyList()
            val trimmed = spec.trim()
            if (trimmed.isEmpty()) {
                return List(totalPages) { PdfPagePlanItem(originalPageIndex = it, rotationDegrees = 0) }
            }
            val result = mutableListOf<PdfPagePlanItem>()
            trimmed.split(',').forEach { raw ->
                val token = raw.trim()
                if (token.isEmpty()) return@forEach
                val parts = token.split(':')
                val pageIdx = parts.getOrNull(0)?.trim()?.toIntOrNull() ?: return@forEach
                if (pageIdx !in 0 until totalPages) return@forEach
                val rotRaw = parts.getOrNull(1)?.trim()?.toIntOrNull() ?: 0
                val normRot = (((rotRaw / 90) * 90) % 360 + 360) % 360
                result += PdfPagePlanItem(originalPageIndex = pageIdx, rotationDegrees = normRot)
            }
            return result
        }
    }
}
