package com.omniformat.app.data.engine

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Path
import android.graphics.PointF
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.omniformat.app.domain.model.ConversionError
import com.omniformat.app.domain.model.ConversionException
import com.omniformat.app.domain.model.QualityPreset
import com.tom_roush.pdfbox.contentstream.PDFGraphicsStreamEngine
import com.tom_roush.pdfbox.contentstream.operator.color.SetNonStrokingColor
import com.tom_roush.pdfbox.contentstream.operator.color.SetNonStrokingColorN
import com.tom_roush.pdfbox.contentstream.operator.color.SetNonStrokingColorSpace
import com.tom_roush.pdfbox.contentstream.operator.color.SetNonStrokingDeviceCMYKColor
import com.tom_roush.pdfbox.contentstream.operator.color.SetNonStrokingDeviceGrayColor
import com.tom_roush.pdfbox.contentstream.operator.color.SetNonStrokingDeviceRGBColor
import com.tom_roush.pdfbox.contentstream.operator.text.SetTextRenderingMode
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImage
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.pdmodel.graphics.state.RenderingMode
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.IdentityHashMap
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * High-fidelity coordinate-aware PDF -> [OfficeDocumentEngine.DocxBlock] layout extractor:
 * 1. Captures every rendered text line with exact (x, y, width, height), true rendered font size,
 *    font family (serif / sans-serif / monospace), real & synthetic (`2 Tr` Fill+Stroke) bold,
 *    italic / synthetic oblique, and live fill color.
 * 2. Captures every drawn raster image (`Do` / `PDImageXObject` / inline / nested `PDFormXObject`)
 *    AND vector artwork/diagram clusters (timing diagrams, flowcharts, circuits, charts) via
 *    [PDFGraphicsStreamEngine], crop-rendering vector diagrams cleanly at high DPI with absorbed
 *    floating labels while keeping genuine bordered tables as editable native Word tables.
 * 3. Preserves centered/right alignment against true page midline, Chinese & English numbered lists
 *    with exact visual indentation, and borderless tab-aligned columns via native Word `<w:tabs>`.
 * 4. Automatically falls back to high-DPI [PdfRenderer] rendering on pure scanned pages.
 */
internal object PdfLayoutExtractor {

    private data class StyledGlyph(
        val text: String,
        val xLeft: Float,
        val xRight: Float,
        val yTop: Float,
        val yBottom: Float,
        val fontSizePt: Float,
        val spaceWidth: Float,
        val isBold: Boolean,
        val isItalic: Boolean,
        val fontFamily: String?,
        val colorHex: String?
    )

    private data class TextSegment(
        val xLeft: Float,
        val xRight: Float,
        val text: String,
        val runs: List<OfficeDocumentEngine.TextRun>
    )

    private data class PdfVisualLine(
        val yTop: Float,
        val yBottom: Float,
        val xLeft: Float,
        val xRight: Float,
        val fontSizePt: Float,
        val spaceWidth: Float,
        val isBold: Boolean,
        val isItalic: Boolean,
        val fontFamily: String?,
        val colorHex: String?,
        val text: String,
        val runs: List<OfficeDocumentEngine.TextRun>,
        val segments: List<TextSegment>
    ) {
        val height: Float get() = (yBottom - yTop).coerceAtLeast(fontSizePt.coerceAtLeast(6f))
    }

    private data class PositionedImage(
        val yTop: Float,
        val yBottom: Float,
        val xLeft: Float,
        val widthPt: Float,
        val heightPt: Float,
        val alignment: Int,
        val bytes: ByteArray,
        val mime: String,
        val name: String,
        val coverageRatio: Float
    )

    private data class VectorPrimitive(
        val xMin: Float,
        val yMin: Float,
        val xMax: Float,
        val yMax: Float,
        val isHorizontal: Boolean,
        val isVertical: Boolean,
        val isCurveOrDiag: Boolean
    )

    private data class VectorDiagramRegion(
        val pageIdx: Int,
        val xMin: Float,
        val yMin: Float,
        val xMax: Float,
        val yMax: Float,
        val alignment: Int
    )

    private data class YBand(val yMin: Float, val yMax: Float)

    private sealed class PageElement(val yTop: Float, val yBottom: Float) {
        class LineEl(val line: PdfVisualLine) : PageElement(line.yTop, line.yBottom)
        class ImageEl(val image: PositionedImage) : PageElement(image.yTop, image.yBottom)
    }

    private data class ExtractedPageData(
        val pageNum: Int,
        val pageWidthPt: Float,
        val pageHeightPt: Float,
        val lines: List<PdfVisualLine>,
        val images: MutableList<PositionedImage>,
        val vectorPrimitives: List<VectorPrimitive>,
        val borderedTableBands: MutableList<YBand> = mutableListOf()
    )

    suspend fun extractRichBlocks(
        sourceFile: File,
        quality: QualityPreset,
        ocrPageRecognizer: (suspend (Bitmap) -> OcrLayoutBuilder.OcrPageResult)? = null,
        onProgress: (Float) -> Unit
    ): List<OfficeDocumentEngine.DocxBlock> {
        onProgress(0.16f)
        val maxImgSide = when (quality) {
            QualityPreset.FAST_COMPRESS -> 1280
            QualityPreset.RECOMMENDED -> 1800
            QualityPreset.LOSSLESS -> 2400
        }
        val jpegQuality = when (quality) {
            QualityPreset.FAST_COMPRESS -> 80
            QualityPreset.RECOMMENDED -> 90
            QualityPreset.LOSSLESS -> 96
        }

        val extractedPages = mutableListOf<ExtractedPageData>()
        val pagesNeedingFullRender = mutableSetOf<Int>()
        val pagesNeedingOcr = mutableSetOf<Int>()

        PDDocument.load(sourceFile, MemoryUsageSetting.setupTempFileOnly()).use { doc ->
            if (doc.isEncrypted) {
                throw ConversionException(ConversionError.PasswordRequired)
            }
            val pageCount = doc.numberOfPages.coerceAtLeast(1)
            for (pageNum in 1..pageCount) {
                currentCoroutineContext().ensureActive()
                val page = doc.getPage(pageNum - 1)
                val cropBox = page.cropBox ?: page.mediaBox
                val rotation = ((page.rotation % 360) + 360) % 360
                val isRotated = rotation == 90 || rotation == 270
                val pageWidthPt = if (isRotated) cropBox.height else cropBox.width
                val pageHeightPt = if (isRotated) cropBox.width else cropBox.height

                // Pass 1: Extract positioned styled glyphs & visual lines (including `2 Tr` synthetic bold)
                val stripper = LayoutTextStripper().apply {
                    sortByPosition = true
                    startPage = pageNum
                    endPage = pageNum
                }
                try {
                    stripper.getText(doc)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (err: Error) {
                    throw err
                } catch (ce: ConversionException) {
                    if (ce.error == ConversionError.PasswordRequired) throw ce
                } catch (_: Exception) {
                    // Best-effort text extraction for partially malformed pages
                }
                val lines = buildVisualLines(stripper.glyphs)

                // Pass 2: Extract drawn raster images AND vector path primitives
                val gfxExtractor = PositionedImageExtractor(
                    page = page,
                    pageNum = pageNum,
                    pageWidthPt = pageWidthPt,
                    pageHeightPt = pageHeightPt,
                    rotation = rotation,
                    maxImgSide = maxImgSide,
                    jpegQuality = jpegQuality
                )
                try {
                    gfxExtractor.processPage(page)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (err: Error) {
                    throw err
                } catch (ce: ConversionException) {
                    if (ce.error == ConversionError.PasswordRequired) throw ce
                } catch (_: Exception) {
                    // Best-effort graphics extraction for partially malformed pages
                }

                val pageTextLen = lines.sumOf { it.text.length }
                // Filter out full-page background/watermark images when real foreground text exists
                val filteredImages = gfxExtractor.images.filter { img ->
                    !(pageTextLen >= 20 && img.coverageRatio >= 0.85f)
                }.toMutableList()

                val nonSpaceTextLen = lines.sumOf { line -> line.text.count { !it.isWhitespace() } }
                if (ocrPageRecognizer != null && nonSpaceTextLen < 4) {
                    pagesNeedingOcr += (pageNum - 1)
                } else if (pageTextLen < 4 && filteredImages.isEmpty() && gfxExtractor.vectorPrimitives.isEmpty()) {
                    pagesNeedingFullRender += (pageNum - 1)
                } else if (pageTextLen < 4 && filteredImages.isEmpty()) {
                    pagesNeedingFullRender += (pageNum - 1)
                }

                extractedPages += ExtractedPageData(
                    pageNum = pageNum,
                    pageWidthPt = pageWidthPt.coerceIn(200f, 1684f),
                    pageHeightPt = pageHeightPt.coerceIn(200f, 2384f),
                    lines = lines,
                    images = filteredImages,
                    vectorPrimitives = gfxExtractor.vectorPrimitives
                )
                onProgress(0.20f + 0.42f * (pageNum.toFloat() / pageCount))
            }
        }

        // Pass 3: Detect vector diagram regions (waveforms, flowcharts, circuits, charts) vs bordered tables,
        // absorb floating diagram labels, and crop-render crisp vector diagrams via PdfRenderer.
        val pendingDiagramRegions = mutableMapOf<Int, MutableList<VectorDiagramRegion>>()
        val cleanedPages = extractedPages.map { page ->
            val pageIdx = page.pageNum - 1
            if (pageIdx in pagesNeedingFullRender || pageIdx in pagesNeedingOcr || page.vectorPrimitives.isEmpty()) {
                page
            } else {
                val (remainingLines, diagrams, tableBands) = extractVectorDiagramsAndTableBands(page)
                if (diagrams.isNotEmpty()) {
                    pendingDiagramRegions[pageIdx] = diagrams.toMutableList()
                }
                page.copy(
                    lines = remainingLines,
                    borderedTableBands = tableBands.toMutableList()
                )
            }
        }

        // Render pure-scanned pages, OCR-scanned pages, and cropped vector diagrams in a single PdfRenderer pass
        if (pagesNeedingFullRender.isNotEmpty() || pagesNeedingOcr.isNotEmpty() || pendingDiagramRegions.isNotEmpty()) {
            val fullPageScale = when (quality) {
                QualityPreset.FAST_COMPRESS -> 1.5f
                QualityPreset.RECOMMENDED -> 2.0f
                QualityPreset.LOSSLESS -> 2.5f
            }
            val ocrPageScale = when (quality) {
                QualityPreset.FAST_COMPRESS -> 1.8f
                QualityPreset.RECOMMENDED -> 2.2f
                QualityPreset.LOSSLESS -> 2.5f
            }
            val diagramScale = when (quality) {
                QualityPreset.FAST_COMPRESS -> 2.0f
                QualityPreset.RECOMMENDED -> 2.5f
                QualityPreset.LOSSLESS -> 3.0f
            }
            val renderedFullPages = mutableMapOf<Int, OfficeDocumentEngine.DocxBlock>()
            val ocrPageBlocks = mutableMapOf<Int, List<OfficeDocumentEngine.DocxBlock>>()
            try {
                ParcelFileDescriptor.open(sourceFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                    PdfRenderer(pfd).use { renderer ->
                        val pagesToOpen = (pagesNeedingFullRender + pagesNeedingOcr + pendingDiagramRegions.keys).sorted()
                        for (pageIdx in pagesToOpen) {
                            currentCoroutineContext().ensureActive()
                            if (pageIdx !in 0 until renderer.pageCount) continue
                            renderer.openPage(pageIdx).use { pdfPage ->
                                val rPageW = pdfPage.width.toFloat().coerceAtLeast(1f)
                                val rPageH = pdfPage.height.toFloat().coerceAtLeast(1f)

                                if (pageIdx in pagesNeedingOcr && ocrPageRecognizer != null) {
                                    val (w, h) = ImageConverter.computeSafePdfPageSize(pdfPage.width, pdfPage.height, ocrPageScale)
                                    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                                    try {
                                        bmp.eraseColor(Color.WHITE)
                                        pdfPage.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                        val ocrResult = ocrPageRecognizer(bmp)
                                        val recognizedBlocks = OcrLayoutBuilder.buildDocxBlocks(
                                            pages = listOf(ocrResult),
                                            pageWidthPt = rPageW,
                                            pageHeightPt = rPageH,
                                            pageBreakBeforeFirst = pageIdx > 0
                                        )
                                        if (recognizedBlocks.isNotEmpty()) {
                                            ocrPageBlocks[pageIdx] = recognizedBlocks
                                        } else {
                                            // Pure photo/illustration page with no text: keep visual page image
                                            val baos = ByteArrayOutputStream(64 * 1024)
                                            bmp.compress(Bitmap.CompressFormat.JPEG, jpegQuality, baos)
                                            renderedFullPages[pageIdx] = OfficeDocumentEngine.DocxBlock(
                                                imageBytes = baos.toByteArray(),
                                                imageMime = "image/jpeg",
                                                imageName = "page_${pageIdx + 1}.jpg",
                                                imageWidthPt = (rPageW - 72f).coerceAtLeast(180f),
                                                imageHeightPt = ((rPageW - 72f) * (rPageH / rPageW)).coerceAtLeast(180f),
                                                imageAlignment = 1,
                                                pageBreakBefore = pageIdx > 0,
                                                pageWidthPt = rPageW,
                                                pageHeightPt = rPageH
                                            )
                                        }
                                    } finally {
                                        bmp.recycle()
                                    }
                                } else if (pageIdx in pagesNeedingFullRender) {
                                    val (w, h) = ImageConverter.computeSafePdfPageSize(pdfPage.width, pdfPage.height, fullPageScale)
                                    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                                    try {
                                        bmp.eraseColor(Color.WHITE)
                                        pdfPage.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                        val baos = ByteArrayOutputStream(64 * 1024)
                                        bmp.compress(Bitmap.CompressFormat.JPEG, jpegQuality, baos)
                                        renderedFullPages[pageIdx] = OfficeDocumentEngine.DocxBlock(
                                            imageBytes = baos.toByteArray(),
                                            imageMime = "image/jpeg",
                                            imageName = "page_${pageIdx + 1}.jpg",
                                            imageWidthPt = (rPageW - 72f).coerceAtLeast(180f),
                                            imageHeightPt = ((rPageW - 72f) * (rPageH / rPageW)).coerceAtLeast(180f),
                                            imageAlignment = 1,
                                            pageBreakBefore = pageIdx > 0,
                                            pageWidthPt = rPageW,
                                            pageHeightPt = rPageH
                                        )
                                    } finally {
                                        bmp.recycle()
                                    }
                                }

                                val pageDiagrams = pendingDiagramRegions[pageIdx].orEmpty()
                                val targetPageData = cleanedPages.getOrNull(pageIdx)
                                if (pageDiagrams.isNotEmpty() && targetPageData != null) {
                                    val scaleToRendererX = rPageW / targetPageData.pageWidthPt.coerceAtLeast(1f)
                                    val scaleToRendererY = rPageH / targetPageData.pageHeightPt.coerceAtLeast(1f)
                                    pageDiagrams.forEachIndexed { dIdx, region ->
                                        currentCoroutineContext().ensureActive()
                                        val drawW = (region.xMax - region.xMin).coerceAtLeast(24f)
                                        val drawH = (region.yMax - region.yMin).coerceAtLeast(20f)
                                        val bmpW = (drawW * scaleToRendererX * diagramScale).roundToInt().coerceIn(48, 2400)
                                        val bmpH = (drawH * scaleToRendererY * diagramScale).roundToInt().coerceIn(40, 2400)
                                        val actualScaleX = bmpW.toFloat() / (drawW * scaleToRendererX)
                                        val actualScaleY = bmpH.toFloat() / (drawH * scaleToRendererY)
                                        val bmp = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
                                        try {
                                            bmp.eraseColor(Color.WHITE)
                                            val matrix = Matrix().apply {
                                                postTranslate(-(region.xMin * scaleToRendererX), -(region.yMin * scaleToRendererY))
                                                postScale(actualScaleX, actualScaleY)
                                            }
                                            pdfPage.render(bmp, null, matrix, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                            val baos = ByteArrayOutputStream(32 * 1024)
                                            // Lossless PNG keeps vector lines & diagram labels razor-sharp
                                            bmp.compress(Bitmap.CompressFormat.PNG, 100, baos)
                                            val pngBytes = baos.toByteArray()
                                            if (pngBytes.isNotEmpty()) {
                                                val cov = ((drawW * drawH) / (targetPageData.pageWidthPt * targetPageData.pageHeightPt).coerceAtLeast(1f)).coerceIn(0f, 1f)
                                                targetPageData.images += PositionedImage(
                                                    yTop = region.yMin,
                                                    yBottom = region.yMax,
                                                    xLeft = region.xMin,
                                                    widthPt = drawW,
                                                    heightPt = drawH,
                                                    alignment = region.alignment,
                                                    bytes = pngBytes,
                                                    mime = "image/png",
                                                    name = "p${pageIdx + 1}_vec${dIdx + 1}.png",
                                                    coverageRatio = cov
                                                )
                                            }
                                        } finally {
                                            bmp.recycle()
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (err: Error) {
                throw err
            } catch (_: Throwable) {
                // Keep any partially extracted non-rendered pages if PdfRenderer fails on a malformed file
            }

            // Compute document-wide weighted median body font size AFTER diagram labels are removed
            val bodyFontSize = computeMedianBodyFontSize(cleanedPages)
            val blocks = mutableListOf<OfficeDocumentEngine.DocxBlock>()
            for (pageData in cleanedPages) {
                currentCoroutineContext().ensureActive()
                val pageIdx = pageData.pageNum - 1
                val ocrBlocks = ocrPageBlocks[pageIdx]
                if (!ocrBlocks.isNullOrEmpty()) {
                    blocks += ocrBlocks
                    continue
                }
                if (pageIdx in pagesNeedingFullRender || pageIdx in pagesNeedingOcr) {
                    renderedFullPages[pageIdx]?.let { blocks += it }
                    continue
                }
                appendReconstructedPage(blocks, pageData, pageIdx, bodyFontSize)
            }
            onProgress(0.88f)
            return blocks.ifEmpty { listOf(OfficeDocumentEngine.DocxBlock(text = " ")) }
        }

        // Fast path when no pages needed PdfRenderer
        val bodyFontSize = computeMedianBodyFontSize(cleanedPages)
        val blocks = mutableListOf<OfficeDocumentEngine.DocxBlock>()
        for (pageData in cleanedPages) {
            currentCoroutineContext().ensureActive()
            appendReconstructedPage(blocks, pageData, pageData.pageNum - 1, bodyFontSize)
        }
        onProgress(0.88f)
        return blocks.ifEmpty { listOf(OfficeDocumentEngine.DocxBlock(text = " ")) }
    }

    private fun appendReconstructedPage(
        out: MutableList<OfficeDocumentEngine.DocxBlock>,
        pageData: ExtractedPageData,
        pageIdx: Int,
        bodyFontSize: Float
    ) {
        val marginH = estimatePageMarginH(pageData)
        val marginV = estimatePageMarginV(pageData)
        val pageBlocks = reconstructPageBlocks(pageData, bodyFontSize, marginH)
        if (pageBlocks.isNotEmpty()) {
            val first = pageBlocks.first().copy(
                pageBreakBefore = pageIdx > 0,
                pageWidthPt = pageData.pageWidthPt,
                pageHeightPt = pageData.pageHeightPt,
                pageMarginH = marginH,
                pageMarginV = marginV
            )
            out += first
            out += pageBlocks.drop(1)
        }
    }

    /**
     * Clusters vector primitives on a page, distinguishes genuine bordered text tables from
     * vector diagrams (waveforms, flowcharts, circuits, charts), absorbs floating text labels
     * inside/beside vector diagrams so they are never duplicated as scrambled prose, and returns
     * `(remainingTextLines, diagramRegions, borderedTableBands)`.
     */
    private fun extractVectorDiagramsAndTableBands(
        page: ExtractedPageData
    ): Triple<List<PdfVisualLine>, List<VectorDiagramRegion>, List<YBand>> {
        val rawPrims = page.vectorPrimitives
        if (rawPrims.isEmpty()) return Triple(page.lines, emptyList(), emptyList())

        val textLefts = page.lines.map { it.xLeft }.sorted()
        val estLeft = if (textLefts.isNotEmpty()) textLefts[(textLefts.size * 0.12f).toInt().coerceIn(0, textLefts.lastIndex)] else 48f
        val estContentWidth = (page.pageWidthPt - estLeft * 2f).coerceAtLeast(page.pageWidthPt * 0.55f)
        val estBodyFontSize = computeMedianBodyFontSize(listOf(page))

        // Drop standalone horizontal section dividers (full-width thin H-line with no nearby touching primitives)
        val prims = rawPrims.filterIndexed { i, p ->
            val isLongDivider = p.isHorizontal && (p.xMax - p.xMin) >= estContentWidth * 0.72f && (p.yMax - p.yMin) <= 3.5f
            if (!isLongDivider) return@filterIndexed true
            rawPrims.indices.any { j ->
                if (i == j) false
                else {
                    val o = rawPrims[j]
                    p.xMin - 6f <= o.xMax && p.xMax + 6f >= o.xMin &&
                        p.yMin - 6f <= o.yMax && p.yMax + 6f >= o.yMin
                }
            }
        }
        if (prims.isEmpty()) return Triple(page.lines, emptyList(), emptyList())

        // Iterative bounding-box clustering (connect primitives within padX=18pt, padY=22pt)
        val padX = 18f
        val padY = 22f
        val parent = IntArray(prims.size) { it }
        fun find(i: Int): Int {
            var x = i
            while (parent[x] != x) {
                parent[x] = parent[parent[x]]
                x = parent[x]
            }
            return x
        }
        fun union(a: Int, b: Int) {
            val ra = find(a)
            val rb = find(b)
            if (ra != rb) parent[ra] = rb
        }

        for (i in prims.indices) {
            val a = prims[i]
            for (j in i + 1 until prims.size) {
                val b = prims[j]
                if (a.xMin - padX <= b.xMax && a.xMax + padX >= b.xMin &&
                    a.yMin - padY <= b.yMax && a.yMax + padY >= b.yMin
                ) {
                    union(i, j)
                }
            }
        }

        val clusters = prims.indices.groupBy { find(it) }.values.map { idxs -> idxs.map { prims[it] } }
        val pageArea = (page.pageWidthPt * page.pageHeightPt).coerceAtLeast(1f)

        val consumedLineIndices = HashSet<Int>()
        val diagramRegions = mutableListOf<VectorDiagramRegion>()
        val tableBands = mutableListOf<YBand>()

        for (cluster in clusters) {
            var xMin = cluster.minOf { it.xMin }
            var yMin = cluster.minOf { it.yMin }
            var xMax = cluster.maxOf { it.xMax }
            var yMax = cluster.maxOf { it.yMax }
            val w = xMax - xMin
            val h = yMax - yMin
            val coverage = (w * h) / pageArea
            if (w < 36f || h < 20f || coverage >= 0.85f) continue

            val curveOrDiagCount = cluster.count { it.isCurveOrDiag }
            if (cluster.size < 4 && curveOrDiagCount < 2) continue

            // Classify bordered text table vs vector graphic diagram using collinear edge coverage
            // (handles both unbroken grid lines and per-cell stroked/shaded rectangles).
            val horizPrims = cluster.filter { it.isHorizontal }
            val vertPrims = cluster.filter { it.isVertical }
            val yGroups = mutableListOf<MutableList<VectorPrimitive>>()
            for (hp in horizPrims.sortedBy { (it.yMin + it.yMax) * 0.5f }) {
                val yMid = (hp.yMin + hp.yMax) * 0.5f
                val g = yGroups.lastOrNull { grp -> abs(((grp.first().yMin + grp.first().yMax) * 0.5f) - yMid) <= 3.5f }
                if (g != null) g += hp else yGroups += mutableListOf(hp)
            }
            val xGroups = mutableListOf<MutableList<VectorPrimitive>>()
            for (vp in vertPrims.sortedBy { (it.xMin + it.xMax) * 0.5f }) {
                val xMid = (vp.xMin + vp.xMax) * 0.5f
                val g = xGroups.lastOrNull { grp -> abs(((grp.first().xMin + grp.first().xMax) * 0.5f) - xMid) <= 3.5f }
                if (g != null) g += vp else xGroups += mutableListOf(vp)
            }
            fun mergedSpan(intervals: List<Pair<Float, Float>>): Float {
                if (intervals.isEmpty()) return 0f
                val sorted = intervals.sortedBy { it.first }
                var total = 0f
                var curS = sorted.first().first
                var curE = sorted.first().second
                for (k in 1 until sorted.size) {
                    val (s, e) = sorted[k]
                    if (s <= curE + 2f) {
                        curE = max(curE, e)
                    } else {
                        total += (curE - curS).coerceAtLeast(0f)
                        curS = s
                        curE = e
                    }
                }
                return total + (curE - curS).coerceAtLeast(0f)
            }
            val fullRowLines = yGroups.count { grp -> mergedSpan(grp.map { it.xMin to it.xMax }) >= w * 0.72f }
            val fullColLines = xGroups.count { grp -> mergedSpan(grp.map { it.yMin to it.yMax }) >= h * 0.65f }

            val insideLines = page.lines.filter { ln ->
                ln.yBottom >= yMin - 4f && ln.yTop <= yMax + 4f &&
                    ln.xRight >= xMin - 6f && ln.xLeft <= xMax + 6f
            }
            val multiColInside = insideLines.count { it.segments.size >= 2 }

            val isBorderedTable = curveOrDiagCount == 0 &&
                fullRowLines >= 2 &&
                fullColLines >= 2 &&
                insideLines.size >= 2 &&
                multiColInside * 2 >= insideLines.size

            if (isBorderedTable) {
                tableBands += YBand(yMin - 6f, yMax + 6f)
                continue
            }

            // It's a genuine vector diagram: absorb adjacent/overlapping floating text labels
            // (e.g., waveform axis labels `启动`/`1 绿`/`20 秒`/`3 秒`, flowchart/circuit labels)
            page.lines.forEachIndexed { idx, line ->
                if (idx in consumedLineIndices) return@forEachIndexed
                val trimmed = line.text.trim()
                if (SECTION_HEADING_REGEX.matches(trimmed)) return@forEachIndexed
                if (trimmed.endsWith("。") || trimmed.endsWith("：") || trimmed.endsWith(":")) return@forEachIndexed
                // Never absorb large headings or wide bold titles into a vector diagram
                if (line.fontSizePt > estBodyFontSize * 1.18f) return@forEachIndexed
                val lineW = (line.xRight - line.xLeft).coerceAtLeast(0f)
                if (line.isBold && lineW >= 60f) return@forEachIndexed
                val yOverlaps = line.yBottom >= yMin - 14f && line.yTop <= yMax + 14f
                if (!yOverlaps) return@forEachIndexed

                val xNear = line.xRight >= xMin - 90f && line.xLeft <= xMax + 90f
                val shortLabelTokens = line.segments.all { it.text.length <= 16 }
                val looksLikeBodyProse = lineW >= estContentWidth * 0.72f && line.segments.size == 1 && trimmed.length >= 22
                if (xNear && (!looksLikeBodyProse || shortLabelTokens)) {
                    consumedLineIndices += idx
                    xMin = min(xMin, line.xLeft)
                    yMin = min(yMin, line.yTop)
                    xMax = max(xMax, line.xRight)
                    yMax = max(yMax, line.yBottom)
                }
            }

            // Add clean white breathing margin around the cropped vector artwork
            val cropXMin = (xMin - 6f).coerceIn(0f, page.pageWidthPt - 10f)
            val cropYMin = (yMin - 6f).coerceIn(0f, page.pageHeightPt - 10f)
            val cropXMax = (xMax + 8f).coerceIn(cropXMin + 10f, page.pageWidthPt)
            val cropYMax = (yMax + 6f).coerceIn(cropYMin + 10f, page.pageHeightPt)
            val cropW = cropXMax - cropXMin
            val leftSpace = cropXMin
            val rightSpace = (page.pageWidthPt - cropXMax).coerceAtLeast(0f)
            val align = when {
                cropW >= page.pageWidthPt * 0.70f -> 1
                abs(leftSpace - rightSpace) <= max(24f, page.pageWidthPt * 0.08f) && leftSpace >= 20f -> 1
                leftSpace > rightSpace * 1.85f && leftSpace >= page.pageWidthPt * 0.22f -> 2
                else -> 0
            }

            diagramRegions += VectorDiagramRegion(
                pageIdx = page.pageNum - 1,
                xMin = cropXMin,
                yMin = cropYMin,
                xMax = cropXMax,
                yMax = cropYMax,
                alignment = align
            )
        }

        val remainingLines = page.lines.filterIndexed { idx, _ -> idx !in consumedLineIndices }
        return Triple(remainingLines, diagramRegions, tableBands)
    }

    /**
     * Custom [PDFTextStripper] that registers color and text rendering mode (`Tr`) operators so
     * live text fill colors AND synthetic bold (`2 Tr` Fill+Stroke used by MS Word/WPS for SimSun
     * bold) are captured accurately during [processTextPosition].
     */
    private class LayoutTextStripper : PDFTextStripper() {
        val glyphs = mutableListOf<StyledGlyph>()
        private val colorByPosition = IdentityHashMap<TextPosition, String>()
        private val syntheticBoldByPosition = IdentityHashMap<TextPosition, Boolean>()

        init {
            addOperator(SetNonStrokingColorSpace())
            addOperator(SetNonStrokingColor())
            addOperator(SetNonStrokingColorN())
            addOperator(SetNonStrokingDeviceRGBColor())
            addOperator(SetNonStrokingDeviceGrayColor())
            addOperator(SetNonStrokingDeviceCMYKColor())
            addOperator(SetTextRenderingMode())
        }

        override fun processTextPosition(text: TextPosition) {
            runCatching {
                val gs = graphicsState
                val rm = gs?.textState?.renderingMode
                if (rm == RenderingMode.FILL_STROKE || rm == RenderingMode.FILL_STROKE_CLIP) {
                    syntheticBoldByPosition[text] = true
                }
                val color = gs?.nonStrokingColor
                if (color != null && !color.isPattern) {
                    val rgb = color.toRGB() and 0xFFFFFF
                    val r = (rgb shr 16) and 0xFF
                    val g = (rgb shr 8) and 0xFF
                    val b = rgb and 0xFF
                    // Ignore standard black / near-black / near-white invisible text
                    val isNearBlack = r <= 36 && g <= 36 && b <= 36
                    val isNearWhite = r >= 242 && g >= 242 && b >= 242
                    if (!isNearBlack && !isNearWhite) {
                        colorByPosition[text] = String.format("%06X", rgb)
                    }
                }
            }
            super.processTextPosition(text)
        }

        override fun writeString(text: String, textPositions: MutableList<TextPosition>) {
            for (tp in textPositions) {
                val unicode = normalizePdfCjkRadicals(DocumentConverter.sanitizeXmlText(tp.unicode.orEmpty()))
                if (unicode.isEmpty() || unicode == "\u00AD") continue
                val renderedPt = resolveRenderedFontSizePt(tp)
                val font = tp.font
                val rawName = font?.name.orEmpty()
                val desc = runCatching { font?.fontDescriptor }.getOrNull()
                val isBold = (syntheticBoldByPosition[tp] == true) ||
                    detectBold(rawName, desc?.isForceBold == true, desc?.fontWeight ?: 0f)
                val syntheticOblique = abs(tp.textMatrix.shearX) > 0.08f * max(1f, abs(tp.textMatrix.scaleY))
                val isItalic = syntheticOblique || detectItalic(rawName, desc?.isItalic == true, desc?.italicAngle ?: 0f)
                val family = detectFontFamily(rawName, desc?.isFixedPitch == true, desc?.isSerif == true)

                val xLeft = tp.xDirAdj
                val width = tp.widthDirAdj.coerceAtLeast(0f)
                val height = tp.heightDir.takeIf { it > 0.5f } ?: (renderedPt * 0.85f)
                val yBottom = tp.yDirAdj
                val yTop = (yBottom - height).coerceAtLeast(0f)

                glyphs += StyledGlyph(
                    text = unicode,
                    xLeft = xLeft,
                    xRight = xLeft + width,
                    yTop = yTop,
                    yBottom = yBottom,
                    fontSizePt = renderedPt,
                    spaceWidth = tp.widthOfSpace.takeIf { it in 1f..40f } ?: (renderedPt * 0.28f),
                    isBold = isBold,
                    isItalic = isItalic,
                    fontFamily = family,
                    colorHex = colorByPosition[tp]
                )
            }
        }
    }

    /**
     * Subclass of [PDFGraphicsStreamEngine] that intercepts every rendered raster image (`Do`,
     * nested `PDFormXObject`, inline images) AND every stroked/filled vector path primitive
     * (`m`, `l`, `c`, `re`, `S`, `f`, `B`) while cleanly ignoring `W n` clipping paths (`endPath`).
     */
    private class PositionedImageExtractor(
        page: PDPage,
        private val pageNum: Int,
        private val pageWidthPt: Float,
        private val pageHeightPt: Float,
        private val rotation: Int,
        private val maxImgSide: Int,
        private val jpegQuality: Int
    ) : PDFGraphicsStreamEngine(page) {

        val images = mutableListOf<PositionedImage>()
        val vectorPrimitives = mutableListOf<VectorPrimitive>()
        private val cropBox = page.cropBox ?: page.mediaBox
        private val seenPlacements = HashSet<String>()

        private val curPoint = PointF(0f, 0f)
        private val subpathStart = PointF(0f, 0f)
        private val pendingSegments = mutableListOf<VectorPrimitive>()
        private val pendingRects = mutableListOf<QuadFloat>()

        override fun drawImage(pdImage: PDImage) {
            if (images.size >= 48) return
            if (pdImage.width < 16 || pdImage.height < 16) return
            if (pdImage is PDImageXObject && pdImage.isStencil) return

            val ctm = graphicsState.currentTransformationMatrix
            val p0 = ctm.transformPoint(0f, 0f)
            val p1 = ctm.transformPoint(1f, 0f)
            val p2 = ctm.transformPoint(0f, 1f)
            val p3 = ctm.transformPoint(1f, 1f)

            val rawMinX = minOf(p0.x, p1.x, p2.x, p3.x)
            val rawMaxX = maxOf(p0.x, p1.x, p2.x, p3.x)
            val rawMinY = minOf(p0.y, p1.y, p2.y, p3.y)
            val rawMaxY = maxOf(p0.y, p1.y, p2.y, p3.y)

            val (xLeft, yTop, drawW, drawH) = mapPdfRectToTopDown(rawMinX, rawMinY, rawMaxX, rawMaxY)
            if (drawW < 14f || drawH < 14f) return

            if (xLeft + drawW < -10f || xLeft > pageWidthPt + 10f || yTop + drawH < -10f || yTop > pageHeightPt + 10f) {
                return
            }

            val key = "${xLeft.roundToInt()}_${yTop.roundToInt()}_${drawW.roundToInt()}_${drawH.roundToInt()}_${pdImage.width}x${pdImage.height}"
            if (!seenPlacements.add(key)) return

            val bmp = try {
                val safeMaxSide = maxImgSide.coerceAtLeast(1)
                val maxPixels = 16_000_000L
                val subsampling = SafeBitmapDecoder.computeBoundedSampleSize(
                    srcWidth = pdImage.width,
                    srcHeight = pdImage.height,
                    maxSidePx = safeMaxSide,
                    maxPixels = maxPixels
                )
                val estW = (pdImage.width.toLong() + subsampling - 1L) / subsampling
                val estH = (pdImage.height.toLong() + subsampling - 1L) / subsampling
                if (estW <= 0L || estH <= 0L || estW > safeMaxSide || estH > safeMaxSide ||
                    estW * estH > maxPixels
                ) {
                    null
                } else {
                    pdImage.getImage(null, subsampling)
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (err: Error) {
                throw err
            } catch (_: Exception) {
                null
            } ?: return
            try {
                val longest = max(bmp.width, bmp.height)
                val scaled = if (longest > maxImgSide && longest > 0) {
                    val ratio = maxImgSide.toFloat() / longest.toFloat()
                    Bitmap.createScaledBitmap(
                        bmp,
                        (bmp.width * ratio).roundToInt().coerceAtLeast(1),
                        (bmp.height * ratio).roundToInt().coerceAtLeast(1),
                        true
                    )
                } else {
                    bmp
                }
                try {
                    val hasAlpha = scaled.hasAlpha()
                    val baos = ByteArrayOutputStream(32 * 1024)
                    val mime: String
                    val ext: String
                    if (hasAlpha) {
                        scaled.compress(Bitmap.CompressFormat.PNG, 100, baos)
                        mime = "image/png"
                        ext = "png"
                    } else {
                        scaled.compress(Bitmap.CompressFormat.JPEG, jpegQuality, baos)
                        mime = "image/jpeg"
                        ext = "jpg"
                    }
                    val bytes = baos.toByteArray()
                    if (bytes.isEmpty()) return

                    val clampedW = drawW.coerceAtMost(pageWidthPt)
                    val clampedH = drawH.coerceAtMost(pageHeightPt)
                    val leftSpace = xLeft.coerceAtLeast(0f)
                    val rightSpace = (pageWidthPt - (xLeft + clampedW)).coerceAtLeast(0f)
                    val alignment = when {
                        clampedW >= pageWidthPt * 0.72f -> 1
                        abs(leftSpace - rightSpace) <= max(20f, pageWidthPt * 0.07f) && leftSpace >= 16f -> 1
                        leftSpace > rightSpace * 1.85f && leftSpace >= pageWidthPt * 0.22f -> 2
                        else -> 0
                    }
                    val coverage = ((clampedW * clampedH) / (pageWidthPt * pageHeightPt).coerceAtLeast(1f)).coerceIn(0f, 1f)

                    images += PositionedImage(
                        yTop = yTop.coerceAtLeast(0f),
                        yBottom = (yTop + clampedH).coerceAtLeast(0f),
                        xLeft = leftSpace,
                        widthPt = clampedW,
                        heightPt = clampedH,
                        alignment = alignment,
                        bytes = bytes,
                        mime = mime,
                        name = "p${pageNum}_img${images.size + 1}.$ext",
                        coverageRatio = coverage
                    )
                } finally {
                    if (scaled !== bmp) scaled.recycle()
                }
            } finally {
                bmp.recycle()
            }
        }

        private fun mapPdfRectToTopDown(
            minX: Float,
            minY: Float,
            maxX: Float,
            maxY: Float
        ): QuadFloat {
            val llx = cropBox.lowerLeftX
            val lly = cropBox.lowerLeftY
            val urx = cropBox.upperRightX
            val ury = cropBox.upperRightY
            return when (rotation) {
                90 -> {
                    val x = minY - lly
                    val y = minX - llx
                    QuadFloat(x, y, maxY - minY, maxX - minX)
                }
                180 -> {
                    val x = urx - maxX
                    val y = minY - lly
                    QuadFloat(x, y, maxX - minX, maxY - minY)
                }
                270 -> {
                    val x = ury - maxY
                    val y = urx - maxX
                    QuadFloat(x, y, maxY - minY, maxX - minX)
                }
                else -> {
                    val x = minX - llx
                    val y = ury - maxY
                    QuadFloat(x, y, maxX - minX, maxY - minY)
                }
            }
        }

        private fun addRawLine(x0: Float, y0: Float, x1: Float, y1: Float) {
            if (pendingSegments.size >= 512) return
            val dx = abs(x1 - x0)
            val dy = abs(y1 - y0)
            if (hypot(dx.toDouble(), dy.toDouble()) < 0.8) return
            val isH = dy <= 1.2f && dx >= 1.5f
            val isV = dx <= 1.2f && dy >= 1.5f
            pendingSegments += VectorPrimitive(
                xMin = min(x0, x1),
                yMin = min(y0, y1),
                xMax = max(x0, x1),
                yMax = max(y0, y1),
                isHorizontal = isH,
                isVertical = isV,
                isCurveOrDiag = !isH && !isV
            )
        }

        private fun flushPrimitives(isStroke: Boolean, isFill: Boolean) {
            if (vectorPrimitives.size >= 2000) {
                pendingSegments.clear()
                pendingRects.clear()
                return
            }
            // Skip invisible near-white background fills
            val skipFillOnly = isFill && !isStroke && runCatching {
                val c = graphicsState?.nonStrokingColor
                if (c != null && !c.isPattern) {
                    val rgb = c.toRGB() and 0xFFFFFF
                    val r = (rgb shr 16) and 0xFF
                    val g = (rgb shr 8) and 0xFF
                    val b = rgb and 0xFF
                    r >= 246 && g >= 246 && b >= 246
                } else false
            }.getOrDefault(false)

            val pageArea = (pageWidthPt * pageHeightPt).coerceAtLeast(1f)
            fun emitMapped(rawMinX: Float, rawMinY: Float, rawMaxX: Float, rawMaxY: Float, hHint: Boolean, vHint: Boolean, curveHint: Boolean) {
                val (x, y, w, h) = mapPdfRectToTopDown(rawMinX, rawMinY, rawMaxX, rawMaxY)
                if (x + w < -5f || x > pageWidthPt + 5f || y + h < -5f || y > pageHeightPt + 5f) return
                if ((w * h) / pageArea >= 0.85f) return
                if (w < 1.2f && h < 1.2f) return
                val isRotated90 = rotation == 90 || rotation == 270
                val mappedH = if (isRotated90) vHint else hHint
                val mappedV = if (isRotated90) hHint else vHint
                vectorPrimitives += VectorPrimitive(
                    xMin = x.coerceIn(0f, pageWidthPt),
                    yMin = y.coerceIn(0f, pageHeightPt),
                    xMax = (x + w).coerceIn(0f, pageWidthPt),
                    yMax = (y + h).coerceIn(0f, pageHeightPt),
                    isHorizontal = mappedH || (h <= 3.0f && w >= 6.0f),
                    isVertical = mappedV || (w <= 3.0f && h >= 6.0f),
                    isCurveOrDiag = curveHint
                )
            }

            if (!skipFillOnly) {
                // Skip tiny isolated filled shapes (e.g., Skia vector-outlined emoji/arrows like `↔` or bullets)
                val skipTinyGlyphFill = isFill && !isStroke && run {
                    val allXMin = min(
                        pendingSegments.minOfOrNull { it.xMin } ?: Float.MAX_VALUE,
                        pendingRects.minOfOrNull { it.a } ?: Float.MAX_VALUE
                    )
                    val allXMax = max(
                        pendingSegments.maxOfOrNull { it.xMax } ?: -Float.MAX_VALUE,
                        pendingRects.maxOfOrNull { it.c } ?: -Float.MAX_VALUE
                    )
                    val allYMin = min(
                        pendingSegments.minOfOrNull { it.yMin } ?: Float.MAX_VALUE,
                        pendingRects.minOfOrNull { it.b } ?: Float.MAX_VALUE
                    )
                    val allYMax = max(
                        pendingSegments.maxOfOrNull { it.yMax } ?: -Float.MAX_VALUE,
                        pendingRects.maxOfOrNull { it.d } ?: -Float.MAX_VALUE
                    )
                    (allXMax - allXMin) <= 18f && (allYMax - allYMin) <= 18f
                }
                if (!skipTinyGlyphFill) {
                    for (seg in pendingSegments) {
                        if (vectorPrimitives.size >= 2000) break
                        emitMapped(seg.xMin, seg.yMin, seg.xMax, seg.yMax, seg.isHorizontal, seg.isVertical, seg.isCurveOrDiag)
                    }
                    for (rect in pendingRects) {
                        if (vectorPrimitives.size >= 2000) break
                        val (rx0, ry0, rx1, ry1) = rect
                        val rw = rx1 - rx0
                        val rh = ry1 - ry0
                        if (isStroke && rw >= 4f && rh >= 4f) {
                            // Emit the 4 orthogonal edges of a stroked rectangle
                            emitMapped(rx0, ry0, rx1, ry0, true, false, false)
                            emitMapped(rx0, ry1, rx1, ry1, true, false, false)
                            emitMapped(rx0, ry0, rx0, ry1, false, true, false)
                            emitMapped(rx1, ry0, rx1, ry1, false, true, false)
                        } else {
                            val thinH = rh <= 3.0f && rw >= 6.0f
                            val thinV = rw <= 3.0f && rh >= 6.0f
                            // Axis-aligned filled rectangles (like table header shading) are NOT curves/diagonals
                            emitMapped(rx0, ry0, rx1, ry1, thinH, thinV, false)
                        }
                    }
                }
            }
            pendingSegments.clear()
            pendingRects.clear()
        }

        override fun appendRectangle(p0: PointF?, p1: PointF?, p2: PointF?, p3: PointF?) {
            if (p0 == null || p1 == null || p2 == null || p3 == null) return
            val minX = minOf(p0.x, p1.x, p2.x, p3.x)
            val maxX = maxOf(p0.x, p1.x, p2.x, p3.x)
            val minY = minOf(p0.y, p1.y, p2.y, p3.y)
            val maxY = maxOf(p0.y, p1.y, p2.y, p3.y)
            if (pendingRects.size < 256) {
                pendingRects += QuadFloat(minX, minY, maxX, maxY)
            }
            curPoint.set(p0.x, p0.y)
            subpathStart.set(p0.x, p0.y)
        }

        override fun clip(windingRule: Path.FillType?) = Unit

        override fun moveTo(x: Float, y: Float) {
            curPoint.set(x, y)
            subpathStart.set(x, y)
        }

        override fun lineTo(x: Float, y: Float) {
            addRawLine(curPoint.x, curPoint.y, x, y)
            curPoint.set(x, y)
        }

        override fun curveTo(x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float) {
            if (pendingSegments.size < 512) {
                val minX = minOf(curPoint.x, x1, x2, x3)
                val maxX = maxOf(curPoint.x, x1, x2, x3)
                val minY = minOf(curPoint.y, y1, y2, y3)
                val maxY = maxOf(curPoint.y, y1, y2, y3)
                if (maxX - minX >= 1f || maxY - minY >= 1f) {
                    pendingSegments += VectorPrimitive(minX, minY, maxX, maxY, false, false, true)
                }
            }
            curPoint.set(x3, y3)
        }

        override fun getCurrentPoint(): PointF = PointF(curPoint.x, curPoint.y)

        override fun closePath() {
            addRawLine(curPoint.x, curPoint.y, subpathStart.x, subpathStart.y)
            curPoint.set(subpathStart.x, subpathStart.y)
        }

        override fun endPath() {
            // Clip paths (`W n`) terminate via `endPath` without painting -> discard cleanly
            pendingSegments.clear()
            pendingRects.clear()
        }

        override fun strokePath() = flushPrimitives(isStroke = true, isFill = false)
        override fun fillPath(windingRule: Path.FillType?) = flushPrimitives(isStroke = false, isFill = true)
        override fun fillAndStrokePath(windingRule: Path.FillType?) = flushPrimitives(isStroke = true, isFill = true)
        override fun shadingFill(shadingName: COSName?) = Unit
    }

    private data class QuadFloat(val a: Float, val b: Float, val c: Float, val d: Float)

    private fun resolveRenderedFontSizePt(tp: TextPosition): Float {
        val yScale = abs(tp.yScale)
        if (yScale in 4f..144f) return yScale
        val pt = abs(tp.fontSizeInPt)
        if (pt in 4f..144f) return pt
        val fs = abs(tp.fontSize)
        if (fs in 4f..144f) return fs
        return (tp.heightDir * 1.35f).coerceIn(6f, 72f)
    }

    private fun detectBold(fontName: String, forceBold: Boolean, fontWeight: Float): Boolean {
        if (forceBold || fontWeight >= 600f) return true
        val lower = fontName.substringAfter('+').lowercase()
        return lower.contains("bold") ||
            lower.contains("black") ||
            lower.contains("heavy") ||
            lower.contains("demi") ||
            lower.contains("semibold") ||
            lower.contains("-bd") ||
            lower.endsWith("-b") ||
            lower.endsWith(",b")
    }

    private fun detectItalic(fontName: String, isItalicFlag: Boolean, italicAngle: Float): Boolean {
        if (isItalicFlag || abs(italicAngle) >= 4f) return true
        val lower = fontName.substringAfter('+').lowercase()
        return lower.contains("italic") || lower.contains("oblique") || lower.contains("slant")
    }

    private fun detectFontFamily(fontName: String, isFixedPitch: Boolean, isSerifFlag: Boolean): String? {
        val lower = fontName.substringAfter('+').lowercase()
        if (isFixedPitch || lower.contains("mono") || lower.contains("courier") ||
            lower.contains("consola") || lower.contains("menlo") || lower.contains("code")
        ) {
            return "monospace"
        }
        val isExplicitSans = lower.contains("sans") || lower.contains("arial") || lower.contains("helvetica") ||
            lower.contains("calibri") || lower.contains("roboto") || lower.contains("yahei") ||
            lower.contains("pingfang") || lower.contains("heiti") || lower.contains("simhei") ||
            lower.contains("notosans") || lower.contains("sourcehansans")
        if (isExplicitSans) return "sans-serif"
        if (isSerifFlag || lower.contains("serif") || lower.contains("times") || lower.contains("georgia") ||
            lower.contains("song") || lower.contains("simsun") || lower.contains("mincho") ||
            lower.contains("ming") || lower.contains("fangsong") || lower.contains("kaiti")
        ) {
            return "serif"
        }
        return null
    }

    private fun buildVisualLines(glyphs: List<StyledGlyph>): List<PdfVisualLine> {
        if (glyphs.isEmpty()) return emptyList()
        val sorted = glyphs.sortedWith(compareBy<StyledGlyph> { it.yBottom }.thenBy { it.xLeft })
        val rawLineGroups = mutableListOf<MutableList<StyledGlyph>>()

        for (g in sorted) {
            if (g.text.isBlank() && g.xRight - g.xLeft < 0.5f) continue
            val targetGroup = rawLineGroups.lastOrNull { group ->
                val ref = group.first()
                val tol = max(2.8f, min(ref.fontSizePt, g.fontSizePt) * 0.45f)
                abs(ref.yBottom - g.yBottom) <= tol
            }
            if (targetGroup != null) {
                targetGroup += g
            } else {
                rawLineGroups += mutableListOf(g)
            }
        }

        val lines = mutableListOf<PdfVisualLine>()
        for (group in rawLineGroups) {
            val ordered = group.sortedBy { it.xLeft }
            val nonBlankOrdered = ordered.filter { it.text.isNotBlank() }
            if (nonBlankOrdered.isEmpty()) continue
            val avgSpace = nonBlankOrdered.map { it.spaceWidth }.average().toFloat().coerceIn(2f, 16f)
            val avgFontSize = weightedAvgFontSize(nonBlankOrdered)

            // Split into column/tab segments by measuring horizontal gap between NON-BLANK glyphs!
            // This catches both `Td` jumps AND runs of 10–30 literal ASCII space glyphs used for tab alignment.
            val colGapThreshold = max(18f, max(avgSpace * 3.2f, avgFontSize * 1.45f))
            val segGroups = mutableListOf<MutableList<StyledGlyph>>()
            var lastNonBlank: StyledGlyph? = null
            for (g in ordered) {
                if (g.text.isBlank()) {
                    // Only keep single inner spaces; long space runs will naturally split when the next non-blank arrives
                    if (lastNonBlank != null && segGroups.isNotEmpty() && (g.xRight - lastNonBlank.xRight) < colGapThreshold) {
                        segGroups.last() += g
                    }
                    continue
                }
                val prevNb = lastNonBlank
                if (prevNb == null) {
                    segGroups += mutableListOf(g)
                } else {
                    val gap = g.xLeft - prevNb.xRight
                    if (gap >= colGapThreshold) {
                        segGroups += mutableListOf(g)
                    } else {
                        segGroups.last() += g
                    }
                }
                lastNonBlank = g
            }

            val segments = segGroups.mapNotNull { segGlyphs ->
                buildTextSegment(segGlyphs, avgSpace)
            }
            if (segments.isEmpty()) continue

            val combinedRuns = mutableListOf<OfficeDocumentEngine.TextRun>()
            val combinedText = StringBuilder()
            segments.forEachIndexed { idx, seg ->
                if (idx > 0) {
                    combinedText.append("  ")
                    combinedRuns += OfficeDocumentEngine.TextRun(text = "  ")
                }
                combinedText.append(seg.text)
                combinedRuns += seg.runs
            }
            val mergedRuns = mergeAdjacentRuns(combinedRuns)
            val fullText = combinedText.toString().trim()
            if (fullText.isEmpty()) continue

            val boldRatio = nonBlankOrdered.count { it.isBold }.toFloat() / nonBlankOrdered.size.coerceAtLeast(1)
            val italicRatio = nonBlankOrdered.count { it.isItalic }.toFloat() / nonBlankOrdered.size.coerceAtLeast(1)
            val dominantFamily = nonBlankOrdered.mapNotNull { it.fontFamily }
                .groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
            val dominantColor = nonBlankOrdered.mapNotNull { it.colorHex }
                .takeIf { it.size * 2 >= nonBlankOrdered.size }
                ?.groupingBy { it }?.eachCount()?.maxByOrNull { it.value }?.key

            // Use NON-BLANK segment bounds so trailing `( )Tj` space glyphs never distort alignment!
            lines += PdfVisualLine(
                yTop = nonBlankOrdered.minOf { it.yTop },
                yBottom = nonBlankOrdered.maxOf { it.yBottom },
                xLeft = segments.minOf { it.xLeft },
                xRight = segments.maxOf { it.xRight },
                fontSizePt = avgFontSize,
                spaceWidth = avgSpace,
                isBold = boldRatio >= 0.65f,
                isItalic = italicRatio >= 0.65f,
                fontFamily = dominantFamily,
                colorHex = dominantColor,
                text = fullText,
                runs = mergedRuns,
                segments = segments
            )
        }
        return lines.sortedBy { it.yTop }
    }

    private fun buildTextSegment(glyphs: List<StyledGlyph>, avgSpace: Float): TextSegment? {
        val runs = mutableListOf<OfficeDocumentEngine.TextRun>()
        val sb = StringBuilder()
        var prev: StyledGlyph? = null

        for (g in glyphs) {
            val prevG = prev
            if (g.text.isBlank()) {
                // Keep at most one space between non-blank words; strip redundant multi-space runs
                if (sb.isNotEmpty() && !sb.endsWith(" ")) {
                    sb.append(' ')
                    appendStyledText(runs, " ", prevG ?: g)
                }
                continue
            }
            if (prevG != null && prevG.text.isNotBlank()) {
                val gap = g.xLeft - prevG.xRight
                val prevLast = prevG.text.last()
                val curFirst = g.text.first()
                val bothCjk = isCjkChar(prevLast) && isCjkChar(curFirst)
                val spaceThresh = if (bothCjk) {
                    max(prevG.fontSizePt * 0.62f, avgSpace * 1.4f)
                } else {
                    min(avgSpace * 0.45f, prevG.fontSizePt * 0.20f).coerceAtLeast(1.4f)
                }
                if (gap > spaceThresh && !sb.endsWith(" ")) {
                    sb.append(' ')
                    appendStyledText(runs, " ", prevG)
                }
            }
            // Skip duplicate overlapped glyphs (fake bold drawn twice at identical x/y)
            if (prevG != null && prevG.text == g.text && abs(g.xLeft - prevG.xLeft) <= 0.6f && abs(g.yBottom - prevG.yBottom) <= 0.6f) {
                if (runs.isNotEmpty()) {
                    val last = runs.last()
                    if (!last.isBold) runs[runs.lastIndex] = last.copy(isBold = true)
                }
                continue
            }
            sb.append(g.text)
            appendStyledText(runs, g.text, g)
            prev = g
        }
        val text = sb.toString().trim()
        if (text.isEmpty()) return null
        val merged = trimRunsWhitespace(mergeAdjacentRuns(runs))
        val nonBlank = glyphs.filter { it.text.isNotBlank() }
        val xLeft = (nonBlank.minOfOrNull { it.xLeft } ?: glyphs.first().xLeft)
        val xRight = (nonBlank.maxOfOrNull { it.xRight } ?: glyphs.last().xRight)
        return TextSegment(xLeft = xLeft, xRight = xRight, text = text, runs = merged)
    }

    private fun appendStyledText(
        runs: MutableList<OfficeDocumentEngine.TextRun>,
        text: String,
        style: StyledGlyph
    ) {
        val roundedSize = (style.fontSizePt * 2f).roundToInt() / 2f
        val isMono = style.fontFamily == "monospace"
        runs += OfficeDocumentEngine.TextRun(
            text = text,
            isBold = style.isBold,
            isItalic = style.isItalic,
            isCode = isMono,
            fontSizePt = roundedSize,
            colorHex = style.colorHex,
            fontFamily = style.fontFamily
        )
    }

    private fun mergeAdjacentRuns(runs: List<OfficeDocumentEngine.TextRun>): List<OfficeDocumentEngine.TextRun> {
        if (runs.isEmpty()) return emptyList()
        val out = mutableListOf<OfficeDocumentEngine.TextRun>()
        for (run in runs) {
            if (run.text.isEmpty()) continue
            val prev = out.lastOrNull()
            if (prev != null &&
                prev.isBold == run.isBold &&
                prev.isItalic == run.isItalic &&
                prev.isUnderline == run.isUnderline &&
                prev.isStrike == run.isStrike &&
                prev.isCode == run.isCode &&
                prev.colorHex == run.colorHex &&
                prev.fontFamily == run.fontFamily &&
                (prev.fontSizePt == run.fontSizePt ||
                    (prev.fontSizePt != null && run.fontSizePt != null && abs(prev.fontSizePt - run.fontSizePt) <= 0.5f))
            ) {
                out[out.lastIndex] = prev.copy(text = prev.text + run.text)
            } else {
                out += run
            }
        }
        return out
    }

    private fun trimRunsWhitespace(runs: List<OfficeDocumentEngine.TextRun>): List<OfficeDocumentEngine.TextRun> {
        val mutable = runs.toMutableList()
        while (mutable.isNotEmpty() && mutable.first().text.isBlank()) mutable.removeAt(0)
        while (mutable.isNotEmpty() && mutable.last().text.isBlank()) mutable.removeAt(mutable.lastIndex)
        if (mutable.isNotEmpty()) {
            mutable[0] = mutable.first().copy(text = mutable.first().text.trimStart())
            mutable[mutable.lastIndex] = mutable.last().copy(text = mutable.last().text.trimEnd())
        }
        return mutable.filter { it.text.isNotEmpty() }
    }

    private fun weightedAvgFontSize(glyphs: List<StyledGlyph>): Float {
        val nonBlank = glyphs.filter { it.text.isNotBlank() }
        if (nonBlank.isEmpty()) return 11f
        val sum = nonBlank.sumOf { it.fontSizePt.toDouble() * it.text.length }
        val count = nonBlank.sumOf { it.text.length }.coerceAtLeast(1)
        return ((sum / count).toFloat() * 2f).roundToInt() / 2f
    }

    private fun computeMedianBodyFontSize(pages: List<ExtractedPageData>): Float {
        val counts = HashMap<Int, Int>()
        for (p in pages) {
            for (line in p.lines) {
                val halfPt = (line.fontSizePt * 2f).roundToInt().coerceIn(12, 96)
                counts[halfPt] = (counts[halfPt] ?: 0) + line.text.length
            }
        }
        val modeHalfPt = counts.maxByOrNull { it.value }?.key ?: 22
        return (modeHalfPt / 2f).coerceIn(8f, 18f)
    }

    private fun estimatePageMarginH(page: ExtractedPageData): Float {
        if (page.lines.isEmpty()) return 48f
        val lefts = page.lines.map { it.xLeft }.sorted()
        val p15 = lefts[(lefts.size * 0.15f).toInt().coerceIn(0, lefts.lastIndex)]
        return p15.coerceIn(28f, 84f)
    }

    private fun estimatePageMarginV(page: ExtractedPageData): Float {
        val top = listOfNotNull(
            page.lines.minOfOrNull { it.yTop },
            page.images.minOfOrNull { it.yTop }
        ).minOrNull() ?: return 48f
        return top.coerceIn(28f, 84f)
    }

    private fun reconstructPageBlocks(
        page: ExtractedPageData,
        bodyFontSize: Float,
        pageMarginH: Float
    ): List<OfficeDocumentEngine.DocxBlock> {
        val elements = mutableListOf<PageElement>()
        page.lines.forEach { elements += PageElement.LineEl(it) }
        page.images.forEach { elements += PageElement.ImageEl(it) }
        elements.sortBy { it.yTop }
        if (elements.isEmpty()) return emptyList()

        // Estimate text content box; use symmetric right bound so pages with short lines never skew centering
        val textLefts = page.lines.map { it.xLeft }.sorted()
        val textRights = page.lines.map { it.xRight }.sorted()
        val contentLeft = if (textLefts.isNotEmpty()) {
            textLefts[(textLefts.size * 0.12f).toInt().coerceIn(0, textLefts.lastIndex)]
        } else 48f
        val observedRight = if (textRights.isNotEmpty()) {
            textRights[(textRights.size * 0.90f).toInt().coerceIn(0, textRights.lastIndex)]
        } else (page.pageWidthPt - 48f)
        val symmetricRight = max(observedRight, page.pageWidthPt - contentLeft).coerceAtMost(page.pageWidthPt - 18f)
        val contentWidth = (symmetricRight - contentLeft).coerceAtLeast(page.pageWidthPt * 0.55f)

        val blocks = mutableListOf<OfficeDocumentEngine.DocxBlock>()
        var idx = 0
        var prevBottomY = -1f
        var prevWasImage = false

        fun computeExtraSpaceBefore(curTopY: Float): Float? {
            if (prevBottomY < 0f) return null
            val rawGap = curTopY - prevBottomY
            val baselineNormalGap = if (prevWasImage) 10f else 13f
            val extra = (rawGap - baselineNormalGap).coerceIn(0f, 16f)
            return extra.takeIf { it >= 5f }
        }

        while (idx < elements.size) {
            val el = elements[idx]
            if (el is PageElement.ImageEl) {
                val img = el.image
                blocks += OfficeDocumentEngine.DocxBlock(
                    imageBytes = img.bytes,
                    imageMime = img.mime,
                    imageName = img.name,
                    imageWidthPt = img.widthPt,
                    imageHeightPt = img.heightPt,
                    imageAlignment = img.alignment,
                    spaceBeforePt = computeExtraSpaceBefore(img.yTop)
                )
                prevBottomY = max(prevBottomY, img.yBottom)
                prevWasImage = true
                idx++
                continue
            }

            // Try to detect a genuine multi-column table starting at idx
            val tableMatch = tryExtractTable(elements, idx, contentWidth, symmetricRight, page.borderedTableBands)
            if (tableMatch != null) {
                val (tableBlock, nextIdx, endY) = tableMatch
                blocks += tableBlock.copy(spaceBeforePt = computeExtraSpaceBefore(el.yTop))
                prevBottomY = max(prevBottomY, endY)
                prevWasImage = false
                idx = nextIdx
                continue
            }

            val firstLine = (el as PageElement.LineEl).line
            val gapBefore = if (prevBottomY >= 0f) (firstLine.yTop - prevBottomY).coerceIn(0f, 28f) else 0f
            val extraSpaceBefore = computeExtraSpaceBefore(firstLine.yTop)
            val align = detectLineAlignment(firstLine, contentLeft, symmetricRight, contentWidth, page.pageWidthPt)
            val headingLevel = detectHeadingLevel(firstLine, bodyFontSize, gapBefore, align, contentLeft)
            val listMatch = if (headingLevel == 0) parseListPrefix(firstLine.text) else null
            val isSectionLabel = headingLevel == 0 && listMatch == null && SECTION_HEADING_REGEX.matches(firstLine.text.trim())
            val isMonoCode = headingLevel == 0 && firstLine.fontFamily == "monospace" &&
                firstLine.fontSizePt <= bodyFontSize * 1.05f

            if (headingLevel > 0) {
                // Merge wrapped multi-line heading ONLY when next line is genuinely a continuation
                val grouped = mutableListOf(firstLine)
                var j = idx + 1
                while (j < elements.size) {
                    val nextEl = elements[j] as? PageElement.LineEl ?: break
                    val nextLine = nextEl.line
                    val prevLine = grouped.last()
                    val baselineStep = nextLine.yBottom - prevLine.yBottom
                    val nextAlign = detectLineAlignment(nextLine, contentLeft, symmetricRight, contentWidth, page.pageWidthPt)
                    val prevEndedShort = align == 0 && prevLine.xRight < symmetricRight - contentWidth * 0.25f
                    if (!prevEndedShort &&
                        nextLine.segments.size == 1 &&
                        parseListPrefix(nextLine.text) == null &&
                        !SECTION_HEADING_REGEX.matches(nextLine.text.trim()) &&
                        abs(nextLine.xLeft - firstLine.xLeft) <= 8f &&
                        baselineStep <= firstLine.fontSizePt * 1.85f &&
                        abs(nextLine.fontSizePt - firstLine.fontSizePt) <= 1.0f &&
                        nextLine.isBold == firstLine.isBold &&
                        nextAlign == align &&
                        grouped.size < 3
                    ) {
                        grouped += nextLine
                        j++
                    } else break
                }
                val (joinedText, joinedRuns) = joinGroupedLines(grouped)
                blocks += OfficeDocumentEngine.DocxBlock(
                    text = joinedText,
                    runs = joinedRuns,
                    headingLevel = headingLevel,
                    isBold = firstLine.isBold,
                    isItalic = firstLine.isItalic,
                    fontSizePt = firstLine.fontSizePt,
                    textColorHex = firstLine.colorHex,
                    fontFamily = firstLine.fontFamily,
                    alignment = align,
                    spaceBeforePt = extraSpaceBefore,
                    spaceAfterPt = 4f,
                    keepNext = true
                )
                prevBottomY = max(prevBottomY, grouped.last().yBottom)
                prevWasImage = false
                idx = j
                continue
            }

            if (isMonoCode) {
                val codeLines = mutableListOf(firstLine)
                var j = idx + 1
                while (j < elements.size) {
                    val nextEl = elements[j] as? PageElement.LineEl ?: break
                    val nextLine = nextEl.line
                    if (nextLine.fontFamily == "monospace" && nextLine.yBottom - codeLines.last().yBottom <= firstLine.fontSizePt * 2.0f) {
                        codeLines += nextLine
                        j++
                    } else break
                }
                blocks += OfficeDocumentEngine.DocxBlock(
                    text = codeLines.joinToString("\n") { it.text },
                    isCode = true,
                    fontSizePt = firstLine.fontSizePt,
                    fontFamily = "monospace",
                    spaceBeforePt = extraSpaceBefore
                )
                prevBottomY = max(prevBottomY, codeLines.last().yBottom)
                prevWasImage = false
                idx = j
                continue
            }

            // Normal paragraph, section label, tab-aligned line, or list item
            val grouped = mutableListOf(firstLine)
            var j = idx + 1
            if (!isSectionLabel && firstLine.segments.size < 2) {
                while (j < elements.size) {
                    val nextEl = elements[j] as? PageElement.LineEl ?: break
                    val nextLine = nextEl.line
                    val prevLine = grouped.last()
                    if (!shouldMergeParagraphLines(prevLine, nextLine, contentLeft, symmetricRight, contentWidth, page.pageWidthPt, bodyFontSize, align)) {
                        break
                    }
                    grouped += nextLine
                    j++
                }
            }

            val isTabAlignedLine = grouped.size == 1 && firstLine.segments.size >= 2
            val (joinedText, joinedRuns, tabStopsPt) = if (isTabAlignedLine) {
                val tabTextSb = StringBuilder()
                val tabRuns = mutableListOf<OfficeDocumentEngine.TextRun>()
                firstLine.segments.forEachIndexed { segIdx, seg ->
                    if (segIdx > 0) {
                        tabTextSb.append('\t')
                        tabRuns += OfficeDocumentEngine.TextRun(
                            text = "\t",
                            fontSizePt = firstLine.fontSizePt,
                            fontFamily = firstLine.fontFamily
                        )
                    }
                    tabTextSb.append(seg.text)
                    tabRuns += seg.runs
                }
                val stops = firstLine.segments.drop(1).map { seg ->
                    (seg.xLeft - pageMarginH).coerceIn(48f, contentWidth - 16f)
                }
                Triple(tabTextSb.toString().trim(), mergeAdjacentRuns(tabRuns), stops)
            } else {
                val (jt, jr) = joinGroupedLines(grouped)
                Triple(jt, jr, emptyList<Float>())
            }

            // Preserve visual indentation on BOTH normal paragraphs AND list items!
            val firstDiff = (firstLine.xLeft - contentLeft).coerceAtLeast(0f)
            val secondDiff = grouped.getOrNull(1)?.let { (it.xLeft - contentLeft).coerceAtLeast(0f) } ?: 0f
            val firstIndent = if (align == 0 && firstDiff in 10f..(contentWidth * 0.30f)) {
                if (grouped.size == 1 || firstDiff > secondDiff + 6f) firstDiff else 0f
            } else 0f
            val leftIndent = if (align == 0 && grouped.size >= 2 && secondDiff in 10f..(contentWidth * 0.30f)) {
                secondDiff
            } else 0f

            val cleanText = if (listMatch != null) joinedText.removePrefix(listMatch.first).trimStart() else joinedText
            val cleanRuns = if (listMatch != null) stripPrefixFromRuns(joinedRuns, listMatch.first) else joinedRuns

            val allNonSpaceChars = cleanRuns.sumOf { it.text.count { ch -> !ch.isWhitespace() } }.coerceAtLeast(1)
            val boldChars = cleanRuns.filter { it.isBold }.sumOf { it.text.count { ch -> !ch.isWhitespace() } }
            val italicChars = cleanRuns.filter { it.isItalic }.sumOf { it.text.count { ch -> !ch.isWhitespace() } }

            blocks += OfficeDocumentEngine.DocxBlock(
                text = cleanText,
                runs = cleanRuns,
                isBullet = listMatch != null,
                listMarker = listMatch?.second,
                isBold = boldChars * 2 >= allNonSpaceChars && cleanRuns.all { it.isBold || it.text.isBlank() },
                isItalic = italicChars * 2 >= allNonSpaceChars && cleanRuns.all { it.isItalic || it.text.isBlank() },
                fontSizePt = firstLine.fontSizePt,
                textColorHex = firstLine.colorHex,
                fontFamily = firstLine.fontFamily,
                alignment = align,
                spaceBeforePt = extraSpaceBefore,
                spaceAfterPt = if (listMatch != null || isTabAlignedLine || isSectionLabel) 2.5f else 4f,
                leftIndentPt = leftIndent,
                firstLineIndentPt = firstIndent,
                tabStopsPt = tabStopsPt,
                keepNext = isSectionLabel
            )
            prevBottomY = max(prevBottomY, grouped.last().yBottom)
            prevWasImage = false
            idx = j
        }
        return blocks
    }

    private fun detectLineAlignment(
        line: PdfVisualLine,
        contentLeft: Float,
        symmetricRight: Float,
        contentWidth: Float,
        pageWidthPt: Float
    ): Int {
        val lineW = (line.xRight - line.xLeft).coerceAtLeast(0f)
        if (lineW >= contentWidth * 0.84f) return 0
        val leftGap = (line.xLeft - contentLeft).coerceAtLeast(0f)
        val rightGap = (symmetricRight - line.xRight).coerceAtLeast(0f)
        val lineCenter = (line.xLeft + line.xRight) * 0.5f
        val pageCenter = pageWidthPt * 0.5f
        val contentCenter = (contentLeft + symmetricRight) * 0.5f
        val pageRightGap = (pageWidthPt - line.xRight).coerceAtLeast(0f)

        val isCentered = leftGap >= 16f &&
            pageRightGap >= 16f &&
            abs(leftGap - rightGap) <= max(18f, contentWidth * 0.055f) &&
            !(leftGap <= line.fontSizePt * 2.6f && (parseListPrefix(line.text) != null || line.text.trim().lastOrNull() in SENTENCE_END_CHARS)) &&
            (abs(lineCenter - pageCenter) <= max(14f, pageWidthPt * 0.032f) ||
                abs(lineCenter - contentCenter) <= max(14f, contentWidth * 0.045f))
        return when {
            isCentered -> 1
            leftGap >= contentWidth * 0.25f && rightGap <= max(18f, contentWidth * 0.065f) -> 2
            else -> 0
        }
    }

    private fun detectHeadingLevel(
        line: PdfVisualLine,
        bodyFontSize: Float,
        gapBefore: Float,
        align: Int,
        contentLeft: Float
    ): Int {
        val text = line.text.trim()
        if (text.length > 90 || line.segments.size >= 2) return 0
        val ratio = line.fontSizePt / bodyFontSize.coerceAtLeast(8f)
        val delta = line.fontSizePt - bodyFontSize
        val endsSentence = text.endsWith("。") || text.endsWith("；") || text.endsWith(";") ||
            (text.endsWith(".") && !Regex("^\\d+(\\.\\d+)*\\.?$").matches(text))
        val isIndented = align == 0 && (line.xLeft - contentLeft) >= 12f
        val isListLine = parseListPrefix(text) != null

        return when {
            ratio >= 1.50f || delta >= 5.5f -> 1
            (ratio >= 1.26f || delta >= 2.8f) && !isListLine -> 2
            line.isBold && text.length <= 48 && !endsSentence && !isListLine && !isIndented &&
                (align == 1 || gapBefore >= bodyFontSize * 0.55f || NUMBERED_HEADING_REGEX.matches(text) || ratio >= 1.10f) -> 3
            else -> 0
        }
    }

    private fun shouldMergeParagraphLines(
        prev: PdfVisualLine,
        next: PdfVisualLine,
        contentLeft: Float,
        symmetricRight: Float,
        contentWidth: Float,
        pageWidthPt: Float,
        bodyFontSize: Float,
        prevAlign: Int
    ): Boolean {
        if (prevAlign != 0) return false
        if (prev.segments.size >= 2 || next.segments.size >= 2) return false
        val nextAlign = detectLineAlignment(next, contentLeft, symmetricRight, contentWidth, pageWidthPt)
        if (nextAlign != 0) return false
        if (parseListPrefix(next.text) != null) return false
        if (SECTION_HEADING_REGEX.matches(next.text.trim()) || SECTION_HEADING_REGEX.matches(prev.text.trim())) return false
        if (detectHeadingLevel(next, bodyFontSize, next.yTop - prev.yBottom, nextAlign, contentLeft) > 0) return false
        if (abs(next.fontSizePt - prev.fontSizePt) > 1.2f) return false

        val baselineStep = next.yBottom - prev.yBottom
        if (baselineStep <= 0f || baselineStep > prev.fontSizePt * 1.92f) return false

        // A clear first-line indent on the next line signals a new paragraph
        val nextIndent = next.xLeft - contentLeft
        val prevIndent = prev.xLeft - contentLeft
        if (nextIndent >= max(14f, prev.fontSizePt * 1.2f) && nextIndent > prevIndent + 6f) {
            return false
        }

        // If prev line stopped well short of the right margin, it ended a paragraph explicitly
        val shortMargin = max(48f, contentWidth * 0.17f)
        if (prev.xRight < symmetricRight - shortMargin) {
            val prevEndsPunct = prev.text.lastOrNull() in SENTENCE_END_CHARS
            if (prevEndsPunct || prev.xRight < symmetricRight - contentWidth * 0.30f) {
                return false
            }
        }
        return true
    }

    private fun joinGroupedLines(lines: List<PdfVisualLine>): Pair<String, List<OfficeDocumentEngine.TextRun>> {
        if (lines.size == 1) {
            return lines.first().text to lines.first().runs
        }
        val textSb = StringBuilder()
        val allRuns = mutableListOf<OfficeDocumentEngine.TextRun>()
        for (line in lines) {
            if (textSb.isNotEmpty()) {
                val lastCh = textSb.last()
                val firstCh = line.text.firstOrNull()
                if (lastCh == '-' && firstCh != null && firstCh.isLowerCase()) {
                    textSb.setLength(textSb.length - 1)
                    if (allRuns.isNotEmpty() && allRuns.last().text.endsWith("-")) {
                        val lastRun = allRuns.last()
                        allRuns[allRuns.lastIndex] = lastRun.copy(text = lastRun.text.dropLast(1))
                    }
                } else if (firstCh != null && !isCjkChar(lastCh) && !isCjkChar(firstCh) && !lastCh.isWhitespace()) {
                    textSb.append(' ')
                    allRuns += OfficeDocumentEngine.TextRun(text = " ")
                }
            }
            textSb.append(line.text)
            allRuns += line.runs
        }
        return textSb.toString().trim() to mergeAdjacentRuns(allRuns)
    }

    private data class TableExtraction(
        val block: OfficeDocumentEngine.DocxBlock,
        val nextIndex: Int,
        val endY: Float
    )

    /**
     * Detects genuine multi-column tables when ≥2 consecutive lines have ≥2 horizontally separated
     * column segments whose column start positions align vertically.
     * Borderless 2-column numbered lists (e.g. `1. FX5U-64MT 型 PLC   1 台`) are deliberately left
     * as native `<w:tabs>` paragraphs rather than wrapped in an artificial bordered table.
     */
    private fun tryExtractTable(
        elements: List<PageElement>,
        startIndex: Int,
        contentWidth: Float,
        contentRight: Float,
        borderedTableBands: List<YBand>
    ): TableExtraction? {
        val firstLine = (elements[startIndex] as? PageElement.LineEl)?.line ?: return null
        if (firstLine.segments.size < 2) return null

        val candidateLines = mutableListOf(firstLine)
        var j = startIndex + 1
        while (j < elements.size) {
            val nextEl = elements[j] as? PageElement.LineEl ?: break
            val nextLine = nextEl.line
            val baselineStep = nextLine.yBottom - candidateLines.last().yBottom
            if (baselineStep > max(candidateLines.last().fontSizePt * 3.4f, 36f)) break
            if (nextLine.segments.size < 2) break
            candidateLines += nextLine
            j++
        }
        if (candidateLines.size < 2) return null

        val allStarts = candidateLines.flatMap { it.segments.map { s -> s.xLeft } }.sorted()
        val colAnchors = mutableListOf<Float>()
        val anchorTol = max(18f, contentWidth * 0.045f)
        for (x in allStarts) {
            val existingIdx = colAnchors.indexOfFirst { abs(it - x) <= anchorTol }
            if (existingIdx < 0) {
                colAnchors += x
            }
        }
        colAnchors.sort()
        if (colAnchors.size !in 2..12) return null

        val rows = candidateLines.map { line ->
            val cells = Array(colAnchors.size) { StringBuilder() }
            for (seg in line.segments) {
                val colIdx = colAnchors.indices.minByOrNull { c -> abs(colAnchors[c] - seg.xLeft) } ?: 0
                if (cells[colIdx].isNotEmpty()) cells[colIdx].append(' ')
                cells[colIdx].append(seg.text)
            }
            cells.map { it.toString().trim() }
        }
        val avgFilled = rows.map { row -> row.count { it.isNotEmpty() } }.average()
        if (avgFilled < 1.8) return null

        val yTopAll = candidateLines.first().yTop
        val yBottomAll = candidateLines.last().yBottom
        val insideBorderedTable = borderedTableBands.any { band ->
            yBottomAll >= band.yMin && yTopAll <= band.yMax
        }
        // Borderless 2-column numbered/tabbed lists (like equipment lists `1. PLC   1 台`) look far
        // better as native `<w:tabs>` paragraphs than as gray-header bordered Word tables!
        if (!insideBorderedTable && colAnchors.size == 2) {
            val mostlyNumbered = candidateLines.count { parseListPrefix(it.text) != null } * 2 >= candidateLines.size
            val shortRightCol = rows.all { it.getOrNull(1).orEmpty().length <= 10 }
            if (mostlyNumbered || shortRightCol) return null
        }

        val tableRight = max(candidateLines.maxOf { it.xRight }, contentRight)
        val colWidths = FloatArray(colAnchors.size) { c ->
            val nextX = if (c + 1 < colAnchors.size) colAnchors[c + 1] else tableRight
            (nextX - colAnchors[c]).coerceAtLeast(32f)
        }
        val totalW = colWidths.sum().coerceAtLeast(1f)
        val fractions = colWidths.map { it / totalW }

        return TableExtraction(
            block = OfficeDocumentEngine.DocxBlock(
                tableRows = rows,
                tableColWidthFractions = fractions
            ),
            nextIndex = j,
            endY = candidateLines.last().yBottom
        )
    }

    /**
     * Converts Kangxi Radical (`U+2E80..U+2FDF`) and CJK Compatibility Ideograph (`U+F900..U+FAFF`)
     * codepoints commonly emitted by NotoSansCJK / Adobe CJK PDF ToUnicode CMaps into canonical CJK
     * unified ideographs (e.g. `⽂` -> `文`, `⻬` -> `齐`, `⼀` -> `一`) without altering fullwidth
     * Chinese punctuation (`，。：（）` or `　`).
     */
    internal fun normalizePdfCjkRadicals(raw: String): String {
        if (raw.isEmpty()) return raw
        var needsFix = false
        for (ch in raw) {
            val code = ch.code
            if (code in 0x2E80..0x2FDF || code in 0xF900..0xFAFF) {
                needsFix = true
                break
            }
        }
        if (!needsFix) return raw
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            val code = ch.code
            if (code in 0x2E80..0x2EFF) {
                val mapped = CJK_RADICAL_SUPPLEMENT_MAP[code]
                if (mapped != null) sb.append(mapped) else sb.append(ch)
            } else if (code in 0x2F00..0x2FDF || code in 0xF900..0xFAFF) {
                sb.append(java.text.Normalizer.normalize(ch.toString(), java.text.Normalizer.Form.NFKC))
            } else {
                sb.append(ch)
            }
        }
        return sb.toString()
    }

    private val CJK_RADICAL_SUPPLEMENT_MAP = mapOf(
        0x2E81 to '厂', 0x2E84 to '乙', 0x2E85 to '亻', 0x2E88 to '刀', 0x2E8B to '卩',
        0x2E8E to '兀', 0x2E90 to '尤', 0x2E93 to '幺', 0x2E9B to '无', 0x2E9F to '母',
        0x2EA0 to '民', 0x2EA4 to '爪', 0x2EAA to '疋', 0x2EAC to '示', 0x2EAE to '竹',
        0x2EB3 to '网', 0x2EB6 to '羊', 0x2EB7 to '羊', 0x2EB9 to '老', 0x2EBC to '肉',
        0x2EBD to '臼', 0x2EC1 to '虎', 0x2EC3 to '西', 0x2EC4 to '西', 0x2EC5 to '见',
        0x2EC6 to '角', 0x2EC7 to '角', 0x2EC8 to '讠', 0x2EC9 to '贝', 0x2ECA to '足',
        0x2ECB to '车', 0x2ECC to '辶', 0x2ED0 to '钅', 0x2ED1 to '长', 0x2ED2 to '长',
        0x2ED3 to '长', 0x2ED4 to '门', 0x2ED8 to '青', 0x2ED9 to '韦', 0x2EDA to '页',
        0x2EDB to '风', 0x2EDC to '飞', 0x2EDD to '食', 0x2EE0 to '饣', 0x2EE1 to '首',
        0x2EE2 to '马', 0x2EE3 to '骨', 0x2EE4 to '鬼', 0x2EE5 to '鱼', 0x2EE6 to '鸟',
        0x2EE7 to '卤', 0x2EE8 to '麦', 0x2EE9 to '黄', 0x2EEA to '黾', 0x2EEB to '齐',
        0x2EEC to '齐', 0x2EED to '齿', 0x2EEE to '齿', 0x2EEF to '龙', 0x2EF0 to '龙',
        0x2EF1 to '龟', 0x2EF2 to '龟', 0x2EF3 to '龟'
    )

    internal fun parseListPrefix(text: String): Pair<String, String>? {
        val trimmed = text.trimStart()
        val bullet = BULLET_PREFIX_REGEX.find(trimmed)
        if (bullet != null) {
            return bullet.groupValues[1] to "•"
        }
        val ordered = ORDERED_PREFIX_REGEX.find(trimmed)
        if (ordered != null) {
            return ordered.groupValues[1] to ordered.groupValues[2]
        }
        return null
    }

    private fun stripPrefixFromRuns(
        runs: List<OfficeDocumentEngine.TextRun>,
        prefix: String
    ): List<OfficeDocumentEngine.TextRun> {
        var remaining = prefix.length
        val out = mutableListOf<OfficeDocumentEngine.TextRun>()
        for (run in runs) {
            if (remaining <= 0) {
                out += run
            } else if (run.text.length <= remaining) {
                remaining -= run.text.length
            } else {
                val sliced = run.text.substring(remaining).trimStart()
                remaining = 0
                if (sliced.isNotEmpty()) out += run.copy(text = sliced)
            }
        }
        return out
    }

    private fun isCjkChar(ch: Char): Boolean {
        val code = ch.code
        return (code in 0x4E00..0x9FFF) ||
            (code in 0x3400..0x4DBF) ||
            (code in 0x3000..0x303F) ||
            (code in 0xFF00..0xFFEF) ||
            (code in 0x2000..0x206F)
    }

    private val BULLET_PREFIX_REGEX = Regex("^([•·●▪◦\\-*]\\s+)")
    // Matches `1. `, `2．进一步`, `3.可编程序`, `2．8 盏`, `1、`, `(1) `, `（2）` while never matching decimals like `3.14`
    private val ORDERED_PREFIX_REGEX = Regex("^((\\d{1,3}(?:\\.(?!\\d)|．|[、)）])|[（(]\\d{1,3}[）)])\\s*)")
    private val SECTION_HEADING_REGEX = Regex("^(第[零〇一二两三四五六七八九十百0-9]+[章节条款回]|[一二三四五六七八九十百]+[、，,])\\s*.{1,36}$")
    private val NUMBERED_HEADING_REGEX = Regex("^(第[零〇一二两三四五六七八九十百0-9]+[章节条款回]|\\d+(?:\\.\\d+){0,2}[\\s、.])\\s*\\S{2,42}$")
    private val SENTENCE_END_CHARS = setOf('。', '！', '？', '!', '?', '；', ';', '”', '’', '.', '…', '：', ':')
}
