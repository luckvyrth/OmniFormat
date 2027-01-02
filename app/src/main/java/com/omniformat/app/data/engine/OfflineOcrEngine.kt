package com.omniformat.app.data.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix as AndroidMatrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.omniformat.app.domain.model.ConversionError
import com.omniformat.app.domain.model.ConversionException
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.OcrScript
import com.omniformat.app.domain.model.QualityPreset
import com.tom_roush.fontbox.ttf.TrueTypeCollection
import com.tom_roush.fontbox.ttf.TrueTypeFont
import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.cos.COSInteger
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdfparser.PDFStreamParser
import com.tom_roush.pdfbox.pdfwriter.ContentStreamWriter
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.common.PDStream
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.pdmodel.graphics.state.RenderingMode
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageXYZDestination
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import com.tom_roush.pdfbox.util.Matrix
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 100% offline, zero-GMS Chinese (Simplified/Traditional), Japanese, Korean, and Latin/English
 * OCR engine delegating platform recognition to flavor-specific [OcrPlatformBackend].
 *
 * Features:
 * - Single/multi-image and scanned/mixed PDF streaming recognition (1 page in RAM at a time)
 * - Auto-orientation detection (90°/180°/270° for EXIF-stripped sideways photos)
 * - Geometric deskew (3°–35° tilted photos) + dark-mode inversion & contrast retry
 * - Structured text / Markdown / DOCX (with native tables) reconstruction via [OcrLayoutBuilder]
 * - True ISO 32000-1 `3 Tr` (`RenderingMode.NEITHER`) dual-layer searchable PDF generation with
 *   compact JPEG visual page compression & universal Android CFF/TTF CJK support
 */
@Singleton
class OfflineOcrEngine @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val imageConverter: ImageConverter,
    private val ocrPlatformBackend: OcrPlatformBackend
) {
    constructor(context: Context, imageConverter: ImageConverter) :
        this(context, imageConverter, OcrPlatformBackend())

    /**
     * Releases the platform OCR backend's native recognizer heap once an OCR batch completes
     * so subsequent heavy video/image tasks do not compete for native memory.
     */
    fun releaseRecognizer() {
        ocrPlatformBackend.release()
    }

    private fun ensurePdfBoxReady() {
        PdfBoxInitializer.ensureReady(context)
    }

    /**
     * Recognizes Chinese + English text from a single [Bitmap], returning pixel-accurate line
     * bounding boxes in the upright coordinate space.
     *
     * @param allowAutoOrientation when `true`, probes `90° / 270° / 180°` if `0°` yields empty
     *   text or sideways (`|angle| > 45°`) lines (handles EXIF-stripped rotated images).
     * @param enableDeskew when `true`, straightens `3°..35°` tilted scans and re-runs recognition
     *   if readability improves (recommended for TXT/MD/DOCX; disable for searchable PDF so boxes
     *   stay pixel-locked to the original visual page).
     */
    suspend fun recognizeBitmap(
        bitmap: Bitmap,
        pageIndex: Int = 0,
        allowAutoOrientation: Boolean = true,
        enableDeskew: Boolean = true,
        script: OcrScript = OcrScript.CHINESE
    ): OcrLayoutBuilder.OcrPageResult = withContext(Dispatchers.Default) {
        currentCoroutineContext().ensureActive()
        if (!ocrPlatformBackend.isAvailable) {
            throw ConversionException(ConversionError.FeatureUnavailableInFoss("OCR"))
        }
        val origW = bitmap.width.coerceAtLeast(1)
        val origH = bitmap.height.coerceAtLeast(1)
        val longest = max(origW, origH)

        // Prepare an OCR-optimal working bitmap (upscale tiny text, bound huge photos for OOM safety)
        val (workBitmap, scaleToWork) = when {
            longest < MIN_OCR_LONGEST_SIDE_PX -> {
                val factor = (TARGET_UPSCALE_SIDE_PX.toFloat() / longest.toFloat()).coerceIn(1.25f, 2.5f)
                val targetW = (origW * factor).roundToInt().coerceAtLeast(1)
                val targetH = (origH * factor).roundToInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(bitmap, targetW, targetH, true) to (targetW.toFloat() / origW.toFloat())
            }
            longest > MAX_OCR_LONGEST_SIDE_PX -> {
                val factor = MAX_OCR_LONGEST_SIDE_PX.toFloat() / longest.toFloat()
                val targetW = (origW * factor).roundToInt().coerceAtLeast(1)
                val targetH = (origH * factor).roundToInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(bitmap, targetW, targetH, true) to (targetW.toFloat() / origW.toFloat())
            }
            else -> bitmap to 1.0f
        }

        val ownsWorkBitmap = workBitmap !== bitmap
        try {
            val opaqueWork = if (workBitmap.hasAlpha()) flattenAlphaToWhite(workBitmap) else workBitmap
            val ownsOpaque = opaqueWork !== workBitmap
            try {
                // Pass 1: upright (0°) recognition
                val stripHalfWidthKatakana = script != OcrScript.JAPANESE
                var bestDeg = 0
                var bestLines = extractLinesFromRaw(
                    rawLines = runPlatformRecognition(opaqueWork, 0, script),
                    scaleToWork = scaleToWork,
                    origW = origW,
                    origH = origH,
                    stripHalfWidthKatakana = stripHalfWidthKatakana
                )
                currentCoroutineContext().ensureActive()

                // Pass 1b (OPT-1): Auto-orientation probe for EXIF-stripped 90°/180°/270° images
                val baseMedianAngle = computeWeightedMedianAngle(bestLines)
                if (allowAutoOrientation && (bestLines.isEmpty() || abs(baseMedianAngle) > 45f)) {
                    val baseReadable = scoreReadableText(bestLines)
                    var bestScore = scoreOrientationCandidate(bestLines, baseMedianAngle)
                    var bestWasSideways = bestLines.isNotEmpty() && abs(baseMedianAngle) > 45f
                    for (deg in intArrayOf(90, 270, 180)) {
                        currentCoroutineContext().ensureActive()
                        val (rotW, rotH) = if (deg == 90 || deg == 270) origH to origW else origW to origH
                        val candidateLines = extractLinesFromRaw(
                            rawLines = runPlatformRecognition(opaqueWork, deg, script),
                            scaleToWork = scaleToWork,
                            origW = rotW,
                            origH = rotH,
                            stripHalfWidthKatakana = stripHalfWidthKatakana
                        )
                        if (candidateLines.isEmpty()) continue
                        val candAngle = computeWeightedMedianAngle(candidateLines)
                        val candReadable = scoreReadableText(candidateLines)
                        val candScore = scoreOrientationCandidate(candidateLines, candAngle)
                        val uprightCandidate = abs(candAngle) <= 25f
                        val clearlyBetter = (bestLines.isEmpty() && candScore > 0) ||
                            (bestWasSideways && uprightCandidate && candReadable >= (baseReadable * 0.85f).roundToInt()) ||
                            (uprightCandidate && candScore > bestScore)
                        if (clearlyBetter) {
                            bestScore = candScore
                            bestDeg = deg
                            bestLines = candidateLines
                            bestWasSideways = !uprightCandidate
                        }
                    }
                }

                // Pass 1c: Contrast-boosted (and inverted for dark-mode white-on-black screenshots) retry if still empty
                if (bestLines.isEmpty()) {
                    val isDarkBg = computeMeanLuminance(opaqueWork) < 96
                    val enhanced = buildContrastEnhancedGrayscale(opaqueWork, invert = isDarkBg)
                    try {
                        currentCoroutineContext().ensureActive()
                        bestLines = extractLinesFromRaw(
                            rawLines = runPlatformRecognition(enhanced, bestDeg, script),
                            scaleToWork = scaleToWork,
                            origW = if (bestDeg == 90 || bestDeg == 270) origH else origW,
                            origH = if (bestDeg == 90 || bestDeg == 270) origW else origH,
                            stripHalfWidthKatakana = stripHalfWidthKatakana
                        )
                    } finally {
                        enhanced.recycle()
                    }
                }

                val (finalW, finalH) = if (bestDeg == 90 || bestDeg == 270) origH to origW else origW to origH

                // Pass 2 (OPT-2): Geometric deskew for 3°..35° tilted phone photos (editable exports)
                if (enableDeskew && bestLines.isNotEmpty()) {
                    val skewAngle = computeWeightedMedianAngle(bestLines)
                    if (abs(skewAngle) in 3.0f..35.0f) {
                        val uprightForDeskew = if (bestDeg != 0) rotateBitmap(opaqueWork, bestDeg.toFloat()) else opaqueWork
                        val ownsUpright = uprightForDeskew !== opaqueWork
                        try {
                            val deskewed = rotateBitmapOnWhite(uprightForDeskew, -skewAngle)
                            try {
                                currentCoroutineContext().ensureActive()
                                val deskewLines = extractLinesFromRaw(
                                    rawLines = runPlatformRecognition(deskewed, 0, script),
                                    scaleToWork = 1f,
                                    origW = deskewed.width,
                                    origH = deskewed.height,
                                    stripHalfWidthKatakana = stripHalfWidthKatakana
                                )
                                val origQuality = scoreReadableText(bestLines)
                                val deskewQuality = scoreReadableText(deskewLines)
                                if (deskewLines.isNotEmpty() && deskewQuality >= origQuality) {
                                    return@withContext OcrLayoutBuilder.OcrPageResult(
                                        pageIndex = pageIndex,
                                        widthPx = deskewed.width,
                                        heightPx = deskewed.height,
                                        lines = deskewLines,
                                        detectedRotationDegrees = bestDeg,
                                        stripHalfWidthKatakana = stripHalfWidthKatakana
                                    )
                                }
                            } finally {
                                if (!deskewed.isRecycled) deskewed.recycle()
                            }
                        } finally {
                            if (ownsUpright && !uprightForDeskew.isRecycled) uprightForDeskew.recycle()
                        }
                    }
                }

                OcrLayoutBuilder.OcrPageResult(
                    pageIndex = pageIndex,
                    widthPx = finalW,
                    heightPx = finalH,
                    lines = bestLines,
                    detectedRotationDegrees = bestDeg,
                    stripHalfWidthKatakana = stripHalfWidthKatakana
                )
            } finally {
                if (ownsOpaque && !opaqueWork.isRecycled) opaqueWork.recycle()
            }
        } finally {
            if (ownsWorkBitmap && !workBitmap.isRecycled) workBitmap.recycle()
        }
    }

    private suspend fun runPlatformRecognition(
        bitmap: Bitmap,
        rotationDegrees: Int,
        script: OcrScript
    ): List<OcrLayoutBuilder.OcrLine> =
        ocrPlatformBackend.recognizeRaw(bitmap, script, rotationDegrees)

    private fun extractLinesFromRaw(
        rawLines: List<OcrLayoutBuilder.OcrLine>,
        scaleToWork: Float,
        origW: Int,
        origH: Int,
        stripHalfWidthKatakana: Boolean = true
    ): List<OcrLayoutBuilder.OcrLine> {
        val invScale = if (scaleToWork > 0f) 1f / scaleToWork else 1f
        val maxX = origW.toFloat()
        val maxY = origH.toFloat()
        val result = mutableListOf<OcrLayoutBuilder.OcrLine>()

        for (line in rawLines) {
            val cleaned = OcrLayoutBuilder.sanitizeOcrLineText(line.text, stripHalfWidthKatakana)
            if (cleaned.isEmpty()) continue
            val left = (line.left * invScale).coerceIn(0f, maxX)
            val top = (line.top * invScale).coerceIn(0f, maxY)
            val right = (line.right * invScale).coerceIn(left + 1f, maxX + 1f)
            val bottom = (line.bottom * invScale).coerceIn(top + 1f, maxY + 1f)
            val words = line.elements.mapNotNull { el ->
                val elText = OcrLayoutBuilder.sanitizeOcrLineText(el.text, stripHalfWidthKatakana)
                if (elText.isEmpty()) null else OcrLayoutBuilder.OcrWord(
                    text = elText,
                    left = (el.left * invScale).coerceIn(0f, maxX),
                    top = (el.top * invScale).coerceIn(0f, maxY),
                    right = (el.right * invScale).coerceIn(1f, maxX + 1f),
                    bottom = (el.bottom * invScale).coerceIn(1f, maxY + 1f)
                )
            }
            result += OcrLayoutBuilder.OcrLine(
                text = cleaned,
                left = left,
                top = top,
                right = right,
                bottom = bottom,
                angle = line.angle,
                elements = words
            )
        }
        return result
    }

    /**
     * Streams all input images and/or PDF pages one-by-one (OOM-safe), runs offline OCR on each,
     * and returns structured [OcrLayoutBuilder.OcrPageResult] pages in user order.
     */
    suspend fun recognizeSources(
        sources: List<Pair<File, FileFormat>>,
        script: OcrScript = OcrScript.CHINESE,
        onPageProgress: ((currentPage: Int, totalPages: Int) -> Unit)? = null,
        onProgress: (Float) -> Unit
    ): List<OcrLayoutBuilder.OcrPageResult> =
        recognizeSourcesGrouped(sources, script, onPageProgress, onProgress).flatMap { it.second }

    private suspend fun recognizeSourcesGrouped(
        sources: List<Pair<File, FileFormat>>,
        script: OcrScript = OcrScript.CHINESE,
        onPageProgress: ((currentPage: Int, totalPages: Int) -> Unit)? = null,
        onProgress: (Float) -> Unit
    ): List<Pair<String, List<OcrLayoutBuilder.OcrPageResult>>> = withContext(Dispatchers.IO) {
        if (!ocrPlatformBackend.isAvailable) {
            throw ConversionException(ConversionError.FeatureUnavailableInFoss("OCR"))
        }
        if (sources.isEmpty()) {
            throw ConversionException(ConversionError.NotEnoughInputs)
        }
        val totalPages = countTotalInputPages(sources).coerceAtLeast(1)
        if (totalPages > MAX_OCR_PAGES) {
            throw ConversionException(ConversionError.FileSizeLimitExceeded("$MAX_OCR_PAGES pages"))
        }
        val grouped = mutableListOf<Pair<String, List<OcrLayoutBuilder.OcrPageResult>>>()
        var processedPages = 0

        for ((sourceIdx, entry) in sources.withIndex()) {
            val (file, format) = entry
            currentCoroutineContext().ensureActive()
            val sourcePages = mutableListOf<OcrLayoutBuilder.OcrPageResult>()
            if (format == FileFormat.PDF) {
                openPdfRendererSafely(file) { renderer ->
                    val count = renderer.pageCount
                    for (idx in 0 until count) {
                        currentCoroutineContext().ensureActive()
                        onPageProgress?.invoke(processedPages + 1, totalPages)
                        renderer.openPage(idx).use { pdfPage ->
                            val (w, h) = ImageConverter.computeSafePdfPageSize(pdfPage.width, pdfPage.height, PDF_OCR_RENDER_SCALE)
                            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                            try {
                                bmp.eraseColor(Color.WHITE)
                                pdfPage.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                sourcePages += recognizeBitmap(bmp, pageIndex = processedPages, script = script)
                            } finally {
                                bmp.recycle()
                            }
                        }
                        processedPages++
                        onProgress(0.08f + 0.80f * (processedPages.toFloat() / totalPages))
                    }
                }
            } else {
                onPageProgress?.invoke(processedPages + 1, totalPages)
                val bmp = imageConverter.decodeBitmapSafely(
                    file = file,
                    format = format,
                    quality = QualityPreset.RECOMMENDED,
                    maxSideOverride = MAX_OCR_LONGEST_SIDE_PX
                )
                try {
                    sourcePages += recognizeBitmap(bmp, pageIndex = processedPages, script = script)
                } finally {
                    if (!bmp.isRecycled) bmp.recycle()
                }
                processedPages++
                onProgress(0.08f + 0.80f * (processedPages.toFloat() / totalPages))
            }
            grouped += resolveSourceDisplayTitle(file, sourceIdx) to sourcePages
        }
        grouped
    }

    /**
     * Runs offline OCR on [sources] and writes editable plain text (`TXT`) or `Markdown`.
     */
    suspend fun runOcrToTextOrMarkdown(
        sources: List<Pair<File, FileFormat>>,
        targetFormat: FileFormat,
        outputFile: File,
        script: OcrScript = OcrScript.CHINESE,
        onPageProgress: ((Int, Int) -> Unit)? = null,
        onProgress: (Float) -> Unit
    ) = withContext(Dispatchers.IO) {
        try {
            val grouped = recognizeSourcesGrouped(sources, script = script, onPageProgress = onPageProgress, onProgress = onProgress)
            currentCoroutineContext().ensureActive()
            val content = when (targetFormat) {
                FileFormat.MARKDOWN -> buildMultiSourceMarkdown(grouped)
                else -> OcrLayoutBuilder.buildPlainText(grouped.flatMap { it.second })
            }
            if (content.isBlank()) {
                throw ConversionException(ConversionError.EmptyOcrResult)
            }
            outputFile.writeText(content, Charsets.UTF_8)
            onProgress(0.95f)
        } finally {
            releaseRecognizer()
        }
    }

    /**
     * Runs offline OCR on [sources] and returns structured [OfficeDocumentEngine.DocxBlock] items
     * ready to be written to `.docx` by [OfficeDocumentEngine].
     */
    suspend fun runOcrToDocxBlocks(
        sources: List<Pair<File, FileFormat>>,
        script: OcrScript = OcrScript.CHINESE,
        onPageProgress: ((Int, Int) -> Unit)? = null,
        onProgress: (Float) -> Unit
    ): List<OfficeDocumentEngine.DocxBlock> = withContext(Dispatchers.IO) {
        try {
            val grouped = recognizeSourcesGrouped(sources, script = script, onPageProgress = onPageProgress, onProgress = onProgress)
            currentCoroutineContext().ensureActive()
            val blocks = buildMultiSourceDocxBlocks(grouped)
            if (blocks.isEmpty()) {
                throw ConversionException(ConversionError.EmptyOcrResult)
            }
            blocks
        } finally {
            releaseRecognizer()
        }
    }

    /**
     * Generates a true **dual-layer searchable PDF** from images and/or scanned PDFs:
     * - Streams 1 page at a time (strict OOM protection: each page Bitmap is recycled immediately)
     * - Automatically uprights EXIF-stripped 90°/180°/270° rotated photos when detected
     * - Embeds an aligned, ISO 32000-1 `3 Tr` (`RenderingMode.NEITHER`) invisible, selectable &
     *   searchable CJK/Kana/Hangul + Latin text layer alongside a compact JPEG visual page image
     */
    suspend fun runOcrToSearchablePdf(
        sources: List<Pair<File, FileFormat>>,
        quality: QualityPreset,
        outputFile: File,
        script: OcrScript = OcrScript.CHINESE,
        onPageProgress: ((Int, Int) -> Unit)? = null,
        onProgress: (Float) -> Unit
    ) = withContext(Dispatchers.IO) {
        if (!ocrPlatformBackend.isAvailable) {
            throw ConversionException(ConversionError.FeatureUnavailableInFoss("OCR"))
        }
        if (sources.isEmpty()) {
            throw ConversionException(ConversionError.NotEnoughInputs)
        }
        ensurePdfBoxReady()
        onProgress(0.05f)

        val totalPages = countTotalInputPages(sources).coerceAtLeast(1)
        if (totalPages > MAX_OCR_PAGES) {
            throw ConversionException(ConversionError.FileSizeLimitExceeded("$MAX_OCR_PAGES pages"))
        }

        val visualMaxSide = when (quality) {
            QualityPreset.FAST_COMPRESS -> 1240
            QualityPreset.RECOMMENDED -> 1654
            QualityPreset.LOSSLESS -> 2200
        }
        val jpegQuality = when (quality) {
            QualityPreset.FAST_COMPRESS -> 0.72f
            QualityPreset.RECOMMENDED -> 0.85f
            QualityPreset.LOSSLESS -> 0.94f
        }
        val pdfRenderScale = when (quality) {
            QualityPreset.FAST_COMPRESS -> 1.8f
            QualityPreset.RECOMMENDED -> 2.2f
            QualityPreset.LOSSLESS -> 2.6f
        }

        try {
            val ttfCandidate = if (script == OcrScript.CHINESE) findTrueTypeCjkSystemFont() else null
            if (ttfCandidate != null) {
                val pdfBoxSucceeded = try {
                    buildSearchablePdfWithPdfBox(
                        sources = sources,
                        totalPages = totalPages,
                        visualMaxSide = visualMaxSide,
                        jpegQuality = jpegQuality,
                        pdfRenderScale = pdfRenderScale,
                        ttfCandidate = ttfCandidate,
                        outputFile = outputFile,
                        script = script,
                        onPageProgress = onPageProgress,
                        onProgress = onProgress
                    )
                    true
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (err: Error) {
                    throw err
                } catch (ce: ConversionException) {
                    if (ce.error == ConversionError.PasswordRequired) throw ce
                    false
                } catch (_: Exception) {
                    false
                }
                if (pdfBoxSucceeded && outputFile.exists() && outputFile.length() > 200L) {
                    onProgress(0.96f)
                    return@withContext
                }
                outputFile.delete()
            }

            // Universal Android Skia PdfDocument path (natively supports CJK, Japanese Kana, and Korean Hangul fallback fonts)
            // upgraded via PDFBox content-stream `3 Tr` (RenderingMode.NEITHER) + JPEG image optimization.
            buildSearchablePdfWithAndroidPdfDocument(
                sources = sources,
                totalPages = totalPages,
                visualMaxSide = visualMaxSide,
                jpegQuality = jpegQuality,
                pdfRenderScale = pdfRenderScale,
                outputFile = outputFile,
                script = script,
                onPageProgress = onPageProgress,
                onProgress = onProgress
            )
            onProgress(0.96f)
        } finally {
            releaseRecognizer()
        }
    }

    private suspend fun buildSearchablePdfWithPdfBox(
        sources: List<Pair<File, FileFormat>>,
        totalPages: Int,
        visualMaxSide: Int,
        jpegQuality: Float,
        pdfRenderScale: Float,
        ttfCandidate: SystemTtfCandidate,
        outputFile: File,
        script: OcrScript,
        onPageProgress: ((Int, Int) -> Unit)?,
        onProgress: (Float) -> Unit
    ) {
        var collectionToClose: Closeable? = null
        try {
            PDDocument(MemoryUsageSetting.setupTempFileOnly()).use { pdDoc ->
                val (font, openResource) = loadTrueTypeFontForPdfBox(pdDoc, ttfCandidate)
                collectionToClose = openResource
                var pageCounter = 0
                val sourceAnchors = mutableListOf<Pair<String, PDPage>>()

                forEachRenderedSourcePage(sources, visualMaxSide, pdfRenderScale) { pageBmp, origWidthPt, origHeightPt, sourceIndex, pageInSourceIndex ->
                    currentCoroutineContext().ensureActive()
                    onPageProgress?.invoke(pageCounter + 1, totalPages)
                    val ocrResult = recognizeBitmap(pageBmp, pageIndex = pageCounter, allowAutoOrientation = true, enableDeskew = false, script = script)
                    val orderedLines = OcrLayoutBuilder.sortLinesInReadingOrder(ocrResult.lines, ocrResult.widthPx, stripHalfWidthKatakana = script != OcrScript.JAPANESE)

                    val visualBmp = if (ocrResult.detectedRotationDegrees != 0) {
                        rotateBitmap(pageBmp, ocrResult.detectedRotationDegrees.toFloat())
                    } else {
                        pageBmp
                    }
                    val ownsVisual = visualBmp !== pageBmp
                    val (adjOrigW, adjOrigH) = if (ocrResult.detectedRotationDegrees == 90 || ocrResult.detectedRotationDegrees == 270) {
                        origHeightPt to origWidthPt
                    } else {
                        origWidthPt to origHeightPt
                    }
                    try {
                        val (pageW, pageH) = resolveTargetPdfPagePt(visualBmp.width, visualBmp.height, adjOrigW, adjOrigH)
                        val pdPage = PDPage(PDRectangle(pageW, pageH))
                        pdDoc.addPage(pdPage)
                        if (sources.size > 1 && pageInSourceIndex == 0) {
                            sourceAnchors += resolveSourceDisplayTitle(sources[sourceIndex].first, sourceIndex) to pdPage
                        }

                        val opaqueBmp = if (visualBmp.hasAlpha()) flattenAlphaToWhite(visualBmp) else visualBmp
                        val ownsOpaque = opaqueBmp !== visualBmp
                        try {
                            val pdImage = JPEGFactory.createFromImage(pdDoc, opaqueBmp, jpegQuality)
                            PDPageContentStream(pdDoc, pdPage).use { cs ->
                                cs.drawImage(pdImage, 0f, 0f, pageW, pageH)
                                if (orderedLines.isNotEmpty()) {
                                    val scaleX = pageW / ocrResult.widthPx.toFloat().coerceAtLeast(1f)
                                    val scaleY = pageH / ocrResult.heightPx.toFloat().coerceAtLeast(1f)
                                    cs.setRenderingMode(RenderingMode.NEITHER)
                                    for (line in orderedLines) {
                                        val safeText = filterEncodableForPdfBoxFont(line.text, font)
                                        if (safeText.isEmpty()) continue
                                        val boxX = line.left * scaleX
                                        val boxW = (line.width * scaleX).coerceAtLeast(2f)
                                        val boxH = (line.height * scaleY).coerceAtLeast(4f)
                                        val fontSize = (boxH * 0.85f).coerceIn(4f, 96f)
                                        val baselineY = (pageH - line.bottom * scaleY + boxH * 0.14f).coerceIn(2f, pageH - 2f)

                                        val rawTextWidth = runCatching { font.getStringWidth(safeText) / 1000f * fontSize }
                                            .getOrDefault(0f)
                                        val hScalePct = if (rawTextWidth > 0.5f) {
                                            ((boxW / rawTextWidth) * 100f).coerceIn(25f, 300f)
                                        } else {
                                            100f
                                        }

                                        runCatching {
                                            cs.beginText()
                                            cs.setFont(font, fontSize)
                                            cs.setHorizontalScaling(hScalePct)
                                            if (abs(line.angle) > 2f) {
                                                val rad = Math.toRadians((-line.angle).toDouble())
                                                val mat = Matrix.getTranslateInstance(boxX, baselineY)
                                                mat.concatenate(Matrix.getRotateInstance(rad, 0f, 0f))
                                                cs.setTextMatrix(mat)
                                            } else {
                                                cs.newLineAtOffset(boxX, baselineY)
                                            }
                                            cs.showText(safeText)
                                            cs.endText()
                                        }
                                    }
                                }
                            }
                        } finally {
                            if (ownsOpaque && !opaqueBmp.isRecycled) opaqueBmp.recycle()
                        }
                    } finally {
                        if (ownsVisual && !visualBmp.isRecycled) visualBmp.recycle()
                    }

                    pageCounter++
                    onProgress(0.08f + 0.84f * (pageCounter.toFloat() / totalPages))
                }

                if (sources.size > 1) {
                    attachSourceDocumentOutline(pdDoc, sourceAnchors)
                }
                pdDoc.save(outputFile)
            }
        } finally {
            runCatching { collectionToClose?.close() }
        }
    }

    private suspend fun buildSearchablePdfWithAndroidPdfDocument(
        sources: List<Pair<File, FileFormat>>,
        totalPages: Int,
        visualMaxSide: Int,
        jpegQuality: Float,
        pdfRenderScale: Float,
        outputFile: File,
        script: OcrScript,
        onPageProgress: ((Int, Int) -> Unit)?,
        onProgress: (Float) -> Unit
    ) {
        val pdfDocument = PdfDocument()
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            typeface = Typeface.SANS_SERIF
        }
        val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        var pageCounter = 0
        val sourcePageAnchors = mutableListOf<Pair<String, Int>>()

        try {
            forEachRenderedSourcePage(sources, visualMaxSide, pdfRenderScale) { pageBmp, origWidthPt, origHeightPt, sourceIndex, pageInSourceIndex ->
                currentCoroutineContext().ensureActive()
                onPageProgress?.invoke(pageCounter + 1, totalPages)
                if (sources.size > 1 && pageInSourceIndex == 0) {
                    sourcePageAnchors += resolveSourceDisplayTitle(sources[sourceIndex].first, sourceIndex) to pageCounter
                }
                val ocrResult = recognizeBitmap(pageBmp, pageIndex = pageCounter, allowAutoOrientation = true, enableDeskew = false, script = script)
                val orderedLines = OcrLayoutBuilder.sortLinesInReadingOrder(ocrResult.lines, ocrResult.widthPx, stripHalfWidthKatakana = script != OcrScript.JAPANESE)

                val visualBmp = if (ocrResult.detectedRotationDegrees != 0) {
                    rotateBitmap(pageBmp, ocrResult.detectedRotationDegrees.toFloat())
                } else {
                    pageBmp
                }
                val ownsVisual = visualBmp !== pageBmp
                val (adjOrigW, adjOrigH) = if (ocrResult.detectedRotationDegrees == 90 || ocrResult.detectedRotationDegrees == 270) {
                    origHeightPt to origWidthPt
                } else {
                    origWidthPt to origHeightPt
                }

                try {
                    val (pageWFloat, pageHFloat) = resolveTargetPdfPagePt(visualBmp.width, visualBmp.height, adjOrigW, adjOrigH)
                    val pageW = pageWFloat.roundToInt().coerceIn(72, 2384)
                    val pageH = pageHFloat.roundToInt().coerceIn(72, 2384)

                    val pageInfo = PdfDocument.PageInfo.Builder(pageW, pageH, pageCounter + 1).create()
                    val page = pdfDocument.startPage(pageInfo)
                    try {
                        val canvas = page.canvas
                        canvas.drawColor(Color.WHITE)

                        // Layer 1 (upgraded to ISO 32000-1 `3 Tr` below): exact-aligned CJK + Latin text
                        if (orderedLines.isNotEmpty()) {
                            val scaleX = pageW.toFloat() / ocrResult.widthPx.toFloat().coerceAtLeast(1f)
                            val scaleY = pageH.toFloat() / ocrResult.heightPx.toFloat().coerceAtLeast(1f)
                            for (line in orderedLines) {
                                val txt = line.text
                                if (txt.isBlank()) continue
                                val boxLeft = line.left * scaleX
                                val boxTop = line.top * scaleY
                                val boxW = (line.width * scaleX).coerceAtLeast(2f)
                                val boxH = (line.height * scaleY).coerceAtLeast(4f)

                                textPaint.textSize = (boxH * 0.85f).coerceIn(4f, 96f)
                                textPaint.textScaleX = 1f
                                val measuredW = textPaint.measureText(txt)
                                if (measuredW > 0.5f) {
                                    textPaint.textScaleX = (boxW / measuredW).coerceIn(0.25f, 3.0f)
                                }
                                val baselineY = (boxTop + boxH * 0.82f).coerceIn(4f, pageH - 2f)

                                if (abs(line.angle) > 2f) {
                                    canvas.save()
                                    canvas.rotate(line.angle, boxLeft, baselineY)
                                    canvas.drawText(txt, boxLeft, baselineY, textPaint)
                                    canvas.restore()
                                } else {
                                    canvas.drawText(txt, boxLeft, baselineY, textPaint)
                                }
                            }
                        }

                        // Layer 2: full-bleed crisp opaque visual page bitmap
                        val opaqueBmp = if (visualBmp.hasAlpha()) flattenAlphaToWhite(visualBmp) else visualBmp
                        val ownsOpaque = opaqueBmp !== visualBmp
                        try {
                            canvas.drawBitmap(
                                opaqueBmp,
                                null,
                                RectF(0f, 0f, pageW.toFloat(), pageH.toFloat()),
                                bitmapPaint
                            )
                        } finally {
                            if (ownsOpaque && !opaqueBmp.isRecycled) opaqueBmp.recycle()
                        }
                    } finally {
                        pdfDocument.finishPage(page)
                    }
                } finally {
                    if (ownsVisual && !visualBmp.isRecycled) visualBmp.recycle()
                }

                pageCounter++
                onProgress(0.08f + 0.82f * (pageCounter.toFloat() / totalPages))
            }

            outputFile.outputStream().buffered().use { out ->
                pdfDocument.writeTo(out)
                out.flush()
            }
        } finally {
            pdfDocument.close()
        }
        optimizeSearchablePdfStreams(outputFile, jpegQuality, sourcePageAnchors)
    }

    /**
     * Post-processes a Skia-generated dual-layer PDF in a single PDFBox pass:
     * 1. Injects standard ISO 32000-1 `3 Tr` (`RenderingMode.NEITHER`) into every text object
     *    (`BT ... ET`) so the searchable CJK/Latin text layer is spec-compliant invisible text
     *    even in PDF layer inspectors or when extracting/hiding the image layer.
     * 2. Recompresses Flate-encoded raster page images into compact DCT/JPEG streams when smaller,
     *    leaving Skia's subsetted CFF/TTF CJK fonts & `/ToUnicode` CMaps 100% intact.
     * 3. Attaches per-source document outline bookmarks when merging multiple input sources.
     */
    private suspend fun optimizeSearchablePdfStreams(
        pdfFile: File,
        jpegQuality: Float,
        sourcePageAnchors: List<Pair<String, Int>> = emptyList()
    ) {
        if (!pdfFile.exists() || pdfFile.length() < 300L) return
        val optimizedTmp = File(pdfFile.parentFile, "${pdfFile.name}.opt3tr.tmp")
        try {
            PDDocument.load(pdfFile, MemoryUsageSetting.setupTempFileOnly()).use { doc ->
                var modifiedAny = false
                for (pIdx in 0 until doc.numberOfPages) {
                    currentCoroutineContext().ensureActive()
                    val page = doc.getPage(pIdx)

                    // 1. Upgrade page content stream text blocks to `3 Tr` (RenderingMode.NEITHER)
                    if (injectInvisibleTextRenderingMode(doc, page)) {
                        modifiedAny = true
                    }

                    // 2. Recompress large Flate page bitmaps to compact JPEG streams
                    val resources = page.resources ?: continue
                    for (name in resources.xObjectNames?.toList().orEmpty()) {
                        currentCoroutineContext().ensureActive()
                        val xObj = runCatching { resources.getXObject(name) }.getOrNull()
                        if (xObj is PDImageXObject && !xObj.isStencil) {
                            val origLen = runCatching { xObj.stream.length.toLong() }.getOrDefault(Long.MAX_VALUE)
                            if (origLen < 48 * 1024L) continue
                            val bmp = try {
                                val imgW = xObj.width
                                val imgH = xObj.height
                                if (imgW <= 0 || imgH <= 0) {
                                    null
                                } else {
                                    val maxSide = 2560
                                    val maxPixels = 16_000_000L
                                    val subsampling = SafeBitmapDecoder.computeBoundedSampleSize(
                                        srcWidth = imgW,
                                        srcHeight = imgH,
                                        maxSidePx = maxSide,
                                        maxPixels = maxPixels
                                    )
                                    val estW = (imgW.toLong() + subsampling - 1L) / subsampling
                                    val estH = (imgH.toLong() + subsampling - 1L) / subsampling
                                    if (estW <= 0L || estH <= 0L || estW > maxSide || estH > maxSide ||
                                        estW * estH > maxPixels
                                    ) {
                                        null
                                    } else {
                                        xObj.getImage(null, subsampling)
                                    }
                                }
                            } catch (cancel: CancellationException) {
                                throw cancel
                            } catch (err: Error) {
                                throw err
                            } catch (_: Exception) {
                                null
                            } ?: continue
                            val opaque = if (bmp.hasAlpha()) flattenAlphaToWhite(bmp) else bmp
                            try {
                                val jpegImg = JPEGFactory.createFromImage(doc, opaque, jpegQuality)
                                val newLen = runCatching { jpegImg.stream.length.toLong() }.getOrDefault(Long.MAX_VALUE)
                                if (newLen > 0L && newLen < origLen) {
                                    resources.put(name, jpegImg)
                                    modifiedAny = true
                                }
                            } finally {
                                if (opaque !== bmp && !opaque.isRecycled) opaque.recycle()
                                if (!bmp.isRecycled) bmp.recycle()
                            }
                        }
                    }
                }
                if (sourcePageAnchors.size > 1) {
                    val pdAnchors = sourcePageAnchors.mapNotNull { (title, pageIdx) ->
                        if (pageIdx in 0 until doc.numberOfPages) {
                            title to doc.getPage(pageIdx)
                        } else {
                            null
                        }
                    }
                    if (attachSourceDocumentOutline(doc, pdAnchors) != null) {
                        modifiedAny = true
                    }
                }
                if (modifiedAny) {
                    doc.save(optimizedTmp)
                }
            }
            if (optimizedTmp.exists() && optimizedTmp.length() > 300L) {
                if (!optimizedTmp.renameTo(pdfFile)) {
                    optimizedTmp.copyTo(pdfFile, overwrite = true)
                    optimizedTmp.delete()
                }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (err: Error) {
            throw err
        } catch (_: Exception) {
            // Keep the already-valid searchable PDF untouched if stream optimization fails
        } finally {
            if (optimizedTmp.exists()) optimizedTmp.delete()
        }
    }

    private fun injectInvisibleTextRenderingMode(doc: PDDocument, page: PDPage): Boolean {
        return runCatching {
            val parser = PDFStreamParser(page)
            parser.parse()
            val tokens = parser.tokens
            if (tokens.isEmpty()) return@runCatching false

            val rewritten = ArrayList<Any>(tokens.size + 16)
            var injected = false
            var i = 0
            while (i < tokens.size) {
                val tok = tokens[i]
                if (tok is Operator && tok.name == "Tr") {
                    // Replace any existing Tr mode operand with 3 (NEITHER)
                    if (rewritten.isNotEmpty() && rewritten.last() is COSInteger) {
                        rewritten[rewritten.lastIndex] = COSInteger.get(3)
                    } else {
                        rewritten += COSInteger.get(3)
                    }
                    rewritten += tok
                    injected = true
                } else {
                    rewritten += tok
                    if (tok is Operator && tok.name == "BT") {
                        rewritten += COSInteger.get(3)
                        rewritten += Operator.getOperator("Tr")
                        injected = true
                    }
                }
                i++
            }
            if (!injected) return@runCatching false

            val newStream = PDStream(doc)
            newStream.createOutputStream(com.tom_roush.pdfbox.cos.COSName.FLATE_DECODE).use { out ->
                ContentStreamWriter(out).writeTokens(rewritten)
            }
            page.setContents(newStream)
            true
        }.getOrDefault(false)
    }

    private suspend inline fun openPdfRendererSafely(
        file: File,
        block: (PdfRenderer) -> Unit
    ) {
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            val renderer = try {
                PdfRenderer(pfd)
            } catch (sec: SecurityException) {
                throw ConversionException(ConversionError.PasswordRequired, sec)
            }
            renderer.use(block)
        }
    }

    private suspend fun forEachRenderedSourcePage(
        sources: List<Pair<File, FileFormat>>,
        visualMaxSide: Int,
        pdfRenderScale: Float,
        block: suspend (
            bitmap: Bitmap,
            origWidthPt: Float?,
            origHeightPt: Float?,
            sourceIndex: Int,
            pageInSourceIndex: Int
        ) -> Unit
    ) {
        for ((sourceIndex, entry) in sources.withIndex()) {
            val (file, format) = entry
            currentCoroutineContext().ensureActive()
            if (format == FileFormat.PDF) {
                openPdfRendererSafely(file) { renderer ->
                    val count = renderer.pageCount
                    for (idx in 0 until count) {
                        currentCoroutineContext().ensureActive()
                        renderer.openPage(idx).use { pdfPage ->
                            val origW = pdfPage.width.toFloat().coerceAtLeast(1f)
                            val origH = pdfPage.height.toFloat().coerceAtLeast(1f)
                            val (w, h) = ImageConverter.computeSafePdfPageSize(pdfPage.width, pdfPage.height, pdfRenderScale)
                            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                            try {
                                bmp.eraseColor(Color.WHITE)
                                pdfPage.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                block(bmp, origW, origH, sourceIndex, idx)
                            } finally {
                                bmp.recycle()
                            }
                        }
                    }
                }
            } else {
                val bmp = imageConverter.decodeBitmapSafely(
                    file = file,
                    format = format,
                    quality = QualityPreset.RECOMMENDED,
                    maxSideOverride = visualMaxSide
                )
                try {
                    block(bmp, null, null, sourceIndex, 0)
                } finally {
                    if (!bmp.isRecycled) bmp.recycle()
                }
            }
        }
    }

    private fun countTotalInputPages(sources: List<Pair<File, FileFormat>>): Int {
        var total = 0
        for ((file, format) in sources) {
            if (format == FileFormat.PDF) {
                total += runCatching {
                    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                        PdfRenderer(pfd).use { it.pageCount.coerceAtLeast(1) }
                    }
                }.getOrDefault(1)
            } else {
                total += 1
            }
        }
        return total
    }

    private data class SystemTtfCandidate(
        val file: File,
        val ttcFontName: String? = null
    )

    private fun findTrueTypeCjkSystemFont(): SystemTtfCandidate? {
        val fontDir = File("/system/fonts")
        if (!fontDir.isDirectory) return null
        val preferredNames = listOf(
            "DroidSansFallback.ttf",
            "DroidSansFallbackFull.ttf",
            "NotoSansSC-Regular.ttf",
            "NotoSansCJK-Regular.ttf",
            "MiSans-Regular.ttf",
            "HYQiHei-55S.ttf",
            "NotoSansCJK-Regular.ttc"
        )
        val candidates = preferredNames.map { File(fontDir, it) }.filter { it.isFile && it.canRead() }
        for (file in candidates) {
            val lower = file.name.lowercase()
            if (lower.endsWith(".ttc")) {
                var matchedName: String? = null
                runCatching {
                    TrueTypeCollection(file).use { ttc ->
                        ttc.processAllFonts { ttf ->
                            if (matchedName == null && isTrueTypeCjkSubsettable(ttf)) {
                                matchedName = runCatching { ttf.name }.getOrNull()
                            }
                        }
                    }
                }
                if (matchedName != null) {
                    return SystemTtfCandidate(file, matchedName)
                }
            } else if (lower.endsWith(".ttf")) {
                val ok = runCatching {
                    com.tom_roush.fontbox.ttf.TTFParser().parse(file).use { ttf ->
                        isTrueTypeCjkSubsettable(ttf)
                    }
                }.getOrDefault(false)
                if (ok) return SystemTtfCandidate(file, null)
            }
        }
        return null
    }

    private fun isTrueTypeCjkSubsettable(ttf: TrueTypeFont): Boolean {
        return runCatching {
            if (ttf.glyph == null) return@runCatching false
            val cmap = ttf.unicodeCmapLookup ?: return@runCatching false
            cmap.getGlyphId('中'.code) != 0 && cmap.getGlyphId('A'.code) != 0
        }.getOrDefault(false)
    }

    private fun loadTrueTypeFontForPdfBox(
        doc: PDDocument,
        candidate: SystemTtfCandidate
    ): Pair<PDType0Font, Closeable?> {
        if (candidate.ttcFontName != null) {
            val ttc = TrueTypeCollection(candidate.file)
            try {
                val ttf = ttc.getFontByName(candidate.ttcFontName)
                    ?: throw IllegalStateException("TTC font ${candidate.ttcFontName} unavailable")
                return PDType0Font.load(doc, ttf, true) to ttc
            } catch (t: Throwable) {
                runCatching { ttc.close() }
                throw t
            }
        }
        return PDType0Font.load(doc, candidate.file) to null
    }

    private fun filterEncodableForPdfBoxFont(text: String, font: PDType0Font): String {
        val sb = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val charCount = Character.charCount(cp)
            val piece = text.substring(i, i + charCount)
            val encodable = runCatching {
                font.encode(piece)
                true
            }.getOrDefault(false)
            if (encodable) {
                sb.append(piece)
            } else if (cp == ' '.code || Character.isWhitespace(cp)) {
                sb.append(' ')
            }
            i += charCount
        }
        return sb.toString().trim()
    }

    private fun rotateBitmap(src: Bitmap, degrees: Float): Bitmap {
        val matrix = AndroidMatrix().apply { postRotate(degrees) }
        return Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true)
    }

    private fun rotateBitmapOnWhite(src: Bitmap, degrees: Float): Bitmap {
        val bounds = RectF(0f, 0f, src.width.toFloat(), src.height.toFloat())
        val matrix = AndroidMatrix().apply { postRotate(degrees) }
        matrix.mapRect(bounds)
        val outW = bounds.width().roundToInt().coerceIn(1, MAX_OCR_LONGEST_SIDE_PX)
        val outH = bounds.height().roundToInt().coerceIn(1, MAX_OCR_LONGEST_SIDE_PX)
        val scale = minOf(outW.toFloat() / bounds.width().coerceAtLeast(1f), outH.toFloat() / bounds.height().coerceAtLeast(1f))
        matrix.postTranslate(-bounds.left, -bounds.top)
        if (scale < 0.999f) matrix.postScale(scale, scale)

        val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.WHITE)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(src, matrix, paint)
        return out
    }

    private fun flattenAlphaToWhite(src: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.WHITE)
        canvas.drawBitmap(src, 0f, 0f, null)
        return out
    }

    private fun computeMeanLuminance(bmp: Bitmap): Int {
        val w = bmp.width.coerceAtLeast(1)
        val h = bmp.height.coerceAtLeast(1)
        val stepX = (w / 16).coerceAtLeast(1)
        val stepY = (h / 16).coerceAtLeast(1)
        var sum = 0L
        var count = 0
        var y = 0
        while (y < h) {
            var x = 0
            while (x < w) {
                val c = bmp.getPixel(x, y)
                val luma = (299 * Color.red(c) + 587 * Color.green(c) + 114 * Color.blue(c)) / 1000
                sum += luma
                count++
                x += stepX
            }
            y += stepY
        }
        return if (count > 0) (sum / count).toInt() else 255
    }

    private fun buildContrastEnhancedGrayscale(src: Bitmap, invert: Boolean = false): Bitmap {
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.WHITE)
        val gray = ColorMatrix().apply { setSaturation(0f) }
        if (invert) {
            val inv = ColorMatrix(
                floatArrayOf(
                    -1f, 0f, 0f, 0f, 255f,
                    0f, -1f, 0f, 0f, 255f,
                    0f, 0f, -1f, 0f, 255f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
            gray.postConcat(inv)
        }
        val contrast = 1.55f
        val translate = (-0.5f * contrast + 0.5f) * 255f + 8f
        val boost = ColorMatrix(
            floatArrayOf(
                contrast, 0f, 0f, 0f, translate,
                0f, contrast, 0f, 0f, translate,
                0f, 0f, contrast, 0f, translate,
                0f, 0f, 0f, 1f, 0f
            )
        )
        gray.postConcat(boost)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(gray)
        }
        canvas.drawBitmap(src, 0f, 0f, paint)
        return out
    }

    companion object {
        const val MAX_OCR_PAGES = 150
        private const val MIN_OCR_LONGEST_SIDE_PX = 720
        private const val TARGET_UPSCALE_SIDE_PX = 1440
        private const val MAX_OCR_LONGEST_SIDE_PX = 2400
        private const val PDF_OCR_RENDER_SCALE = 2.2f
        private val UUID_PREFIX_REGEX =
            Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}_+")

        internal fun computeWeightedMedianAngle(lines: List<OcrLayoutBuilder.OcrLine>): Float {
            if (lines.isEmpty()) return 0f
            val weighted = lines
                .filter { it.text.length >= 2 }
                .ifEmpty { lines }
                .sortedBy { it.angle }
            val totalWeight = weighted.sumOf { it.text.length.coerceAtLeast(1) }
            var acc = 0
            val half = totalWeight / 2
            for (line in weighted) {
                acc += line.text.length.coerceAtLeast(1)
                if (acc >= half) return line.angle
            }
            return weighted.last().angle
        }

        internal fun scoreOrientationCandidate(lines: List<OcrLayoutBuilder.OcrLine>, medianAngle: Float): Int {
            if (lines.isEmpty()) return 0
            val readable = scoreReadableText(lines)
            val anglePenalty = (abs(medianAngle) * 1.5f).roundToInt()
            return (readable + lines.size * 4 - anglePenalty).coerceAtLeast(0)
        }

        internal fun scoreReadableText(lines: List<OcrLayoutBuilder.OcrLine>): Int {
            var score = 0
            for (line in lines) {
                for (ch in line.text) {
                    val code = ch.code
                    when {
                        code in 0x4E00..0x9FFF || code in 0x3400..0x4DBF ||
                            code in 0x3040..0x30FF || code in 0xAC00..0xD7AF -> score += 3
                        ch.isLetterOrDigit() -> score += 2
                        !ch.isWhitespace() -> score += 1
                    }
                }
            }
            return score
        }

        internal fun resolveSourceDisplayTitle(file: File, index: Int): String {
            val strippedName = UUID_PREFIX_REGEX.replaceFirst(file.name, "")
            val hadUuidPrefix = strippedName != file.name
            val stem = strippedName.substringBeforeLast('.', missingDelimiterValue = strippedName)
            val raw = if (hadUuidPrefix) stem else stem.ifBlank { strippedName }
            return sanitizeSectionTitle(raw, index)
        }

        private fun sanitizeSectionTitle(raw: String, index: Int): String {
            val sanitized = DocumentConverter.sanitizeXmlText(raw)
                .replace(Regex("[\\r\\n\\t]+"), " ")
                .trim()
                .take(120)
            return sanitized.ifBlank { "Document ${index + 1}" }
        }

        /**
         * Attaches a PDF document outline bookmark per source file's landing page.
         * Only creates the outline when merging multiple sources (`entries.size > 1`)
         * to keep single-image searchable PDFs free of redundant bookmarks.
         */
        internal fun attachSourceDocumentOutline(
            document: PDDocument,
            entries: List<Pair<String, PDPage>>
        ): PDDocumentOutline? {
            if (entries.size <= 1) return null
            val outline = PDDocumentOutline()
            entries.forEachIndexed { idx, (rawTitle, page) ->
                val destination = PDPageXYZDestination().apply {
                    setPage(page)
                    page.mediaBox?.let {
                        if (it.upperRightY.isFinite()) top = it.upperRightY.roundToInt()
                    }
                }
                val item = PDOutlineItem().apply {
                    title = sanitizeSectionTitle(rawTitle, idx)
                    setDestination(destination)
                }
                outline.addLast(item)
            }
            outline.openNode()
            document.documentCatalog.documentOutline = outline
            return outline
        }

        /**
         * Renders Markdown output for one or more OCR sources, inserting H1 section headings
         * with each source display name only when merging multiple sources.
         */
        internal fun buildMultiSourceMarkdown(
            groupedPages: List<Pair<String, List<OcrLayoutBuilder.OcrPageResult>>>
        ): String {
            if (groupedPages.size <= 1) {
                return OcrLayoutBuilder.buildMarkdown(groupedPages.flatMap { it.second })
            }
            val sections = mutableListOf<String>()
            groupedPages.forEachIndexed { idx, (rawTitle, pages) ->
                val body = OcrLayoutBuilder.buildMarkdown(pages)
                if (body.isBlank()) return@forEachIndexed
                val heading = "# ${sanitizeSectionTitle(rawTitle, idx)}"
                sections += "$heading\n\n$body"
            }
            return sections.joinToString("\n\n---\n\n")
        }

        /**
         * Builds DOCX blocks for one or more OCR sources, inserting H1 section headings
         * (with page breaks between sources) only when merging multiple sources.
         */
        internal fun buildMultiSourceDocxBlocks(
            groupedPages: List<Pair<String, List<OcrLayoutBuilder.OcrPageResult>>>
        ): List<OfficeDocumentEngine.DocxBlock> {
            if (groupedPages.size <= 1) {
                return OcrLayoutBuilder.buildDocxBlocks(groupedPages.flatMap { it.second })
            }
            val out = mutableListOf<OfficeDocumentEngine.DocxBlock>()
            groupedPages.forEachIndexed { idx, (rawTitle, pages) ->
                val bodyBlocks = OcrLayoutBuilder.buildDocxBlocks(pages, pageBreakBeforeFirst = false)
                if (bodyBlocks.isEmpty()) return@forEachIndexed
                out += OfficeDocumentEngine.DocxBlock(
                    text = sanitizeSectionTitle(rawTitle, idx),
                    headingLevel = 1,
                    isBold = true,
                    keepNext = true,
                    pageBreakBefore = out.isNotEmpty()
                )
                out.addAll(bodyBlocks)
            }
            return out
        }

        internal fun resolveTargetPdfPagePt(
            bmpWidth: Int,
            bmpHeight: Int,
            origWidthPt: Float?,
            origHeightPt: Float?
        ): Pair<Float, Float> {
            if (origWidthPt != null && origHeightPt != null && origWidthPt > 36f && origHeightPt > 36f) {
                return origWidthPt.coerceIn(72f, 1684f) to origHeightPt.coerceIn(72f, 2384f)
            }
            val w = bmpWidth.toFloat().coerceAtLeast(1f)
            val h = bmpHeight.toFloat().coerceAtLeast(1f)
            val ratio = w / h
            return if (w >= h) {
                val targetW = 842f
                val targetH = (targetW / ratio).coerceIn(200f, 1684f)
                targetW to targetH
            } else {
                val targetW = 595f
                val targetH = (targetW / ratio).coerceIn(200f, 1684f)
                targetW to targetH
            }
        }
    }
}
