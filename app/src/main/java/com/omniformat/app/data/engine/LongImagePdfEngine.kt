package com.omniformat.app.data.engine

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.QualityPreset
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Memory-safe A4 pagination engine for tall screenshots and long vertical images.
 *
 * - Uses [BitmapRegionDecoder] slice-by-slice whenever the source file supports region decoding
 *   without EXIF rotation, keeping peak heap memory under ~15 MB even for 30,000 px screenshots.
 * - Scans horizontal luminance gradient energy in a look-back band above each ideal A4 page break
 *   so cuts automatically snap to clean whitespace / bubble gaps (light or dark mode) instead of
 *   slicing text lines in half.
 */
object LongImagePdfEngine {

    private const val A4_WIDTH_PT = 595
    private const val A4_HEIGHT_PT = 842
    private const val PAGE_MARGIN_PT = 20f
    private const val LONG_ASPECT_THRESHOLD = 1.55f
    private const val MAX_PAGES_PER_IMAGE = 120

    private val REGION_DECODABLE_FORMATS = setOf(
        FileFormat.JPG,
        FileFormat.PNG,
        FileFormat.WEBP,
        FileFormat.HEIC
    )

    fun isLongImage(width: Int, height: Int): Boolean {
        if (width <= 0 || height <= 0) return false
        return height.toFloat() / width.toFloat() > LONG_ASPECT_THRESHOLD
    }

    /**
     * Pure helper: computes horizontal luminance-transition energy of a single pixel row.
     * Text rows have sharp adjacent-pixel transitions (high energy); blank margins or solid
     * light/dark chat backgrounds have near-zero horizontal gradient energy.
     */
    internal fun computeRowGradientEnergy(rowPixels: IntArray, width: Int): Float {
        if (width <= 2 || rowPixels.size < width) return 0f
        var sumDiff = 0.0
        var sumLuma = 0.0
        var sumLumaSq = 0.0
        var prevLuma = luma(rowPixels[0])
        sumLuma += prevLuma
        sumLumaSq += prevLuma * prevLuma
        val step = if (width > 640) 2 else 1
        var samples = 1
        var x = step
        while (x < width) {
            val cur = luma(rowPixels[x])
            sumDiff += abs(cur - prevLuma)
            sumLuma += cur
            sumLumaSq += cur * cur
            prevLuma = cur
            samples++
            x += step
        }
        val meanDiff = sumDiff / samples.coerceAtLeast(1)
        val mean = sumLuma / samples.coerceAtLeast(1)
        val variance = (sumLumaSq / samples.coerceAtLeast(1) - mean * mean).coerceAtLeast(0.0)
        // Combine edge transitions + standard deviation so solid horizontal divider lines also score slightly higher than clean blank space
        return (meanDiff * 1.4 + kotlin.math.sqrt(variance) * 0.45).toFloat()
    }

    /**
     * Pure helper: picks the cleanest row index within [minCutOffset..maxCutOffset] (inclusive)
     * from a precomputed per-row energy array. Slightly favors cuts closer to [maxCutOffset]
     * when multiple rows share equally low energy, avoiding unnecessarily short pages.
     */
    internal fun findOptimalCutOffset(
        rowEnergies: FloatArray,
        minCutOffset: Int,
        maxCutOffset: Int
    ): Int {
        if (rowEnergies.isEmpty()) return maxCutOffset
        val lo = minCutOffset.coerceIn(0, rowEnergies.lastIndex)
        val hi = maxCutOffset.coerceIn(lo, rowEnergies.lastIndex)
        if (lo == hi) return hi

        // Smooth over a 3-row vertical kernel so we pick the middle of a real gap, not a 1px fluke
        var bestIdx = hi
        var bestScore = Float.POSITIVE_INFINITY
        val span = (hi - lo).coerceAtLeast(1).toFloat()
        for (i in lo..hi) {
            val prev = rowEnergies[(i - 1).coerceAtLeast(0)]
            val cur = rowEnergies[i]
            val next = rowEnergies[(i + 1).coerceAtMost(rowEnergies.lastIndex)]
            val smoothedEnergy = prev * 0.25f + cur * 0.50f + next * 0.25f
            // Small distance penalty (at most ~2.5 luma units) breaks ties in favor of fuller pages
            val distanceRatio = (hi - i) / span
            val score = smoothedEnergy + distanceRatio * 2.4f
            if (score < bestScore) {
                bestScore = score
                bestIdx = i
            }
        }
        return bestIdx
    }

    private fun luma(argb: Int): Double {
        val a = (argb ushr 24) and 0xFF
        val rawR = (argb shr 16) and 0xFF
        val rawG = (argb shr 8) and 0xFF
        val rawB = argb and 0xFF
        // Alpha-composite onto white matte so transparent-background black text isn't misread as solid black
        val r = if (a >= 255) rawR else (rawR * a + 255 * (255 - a)) / 255
        val g = if (a >= 255) rawG else (rawG * a + 255 * (255 - a)) / 255
        val b = if (a >= 255) rawB else (rawB * a + 255 * (255 - a)) / 255
        return 0.299 * r + 0.587 * g + 0.114 * b
    }

    /**
     * Writes an already-decoded (and possibly edited) bitmap into a paginated A4 PDF
     * if tall, or a single centered A4 page if normal aspect ratio.
     */
    suspend fun writeBitmapAsPaginatedA4Pdf(
        bitmap: Bitmap,
        pdfDocument: PdfDocument,
        startPageNumber: Int,
        onProgress: (Float) -> Unit = {}
    ): Int {
        val filterPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        if (!isLongImage(bitmap.width, bitmap.height)) {
            drawSingleFittedPage(bitmap, pdfDocument, startPageNumber, filterPaint)
            onProgress(1f)
            return startPageNumber + 1
        }

        val availW = A4_WIDTH_PT - PAGE_MARGIN_PT * 2f
        val availH = A4_HEIGHT_PT - PAGE_MARGIN_PT * 2f
        val idealSliceH = (bitmap.width.toDouble() * (availH / availW)).roundToInt().coerceAtLeast(64)
        val searchBand = (idealSliceH * 0.20f).roundToInt().coerceIn(24, idealSliceH / 2)

        var currentY = 0
        var pageNum = startPageNumber
        val rowBuffer = IntArray(bitmap.width)

        while (currentY < bitmap.height && (pageNum - startPageNumber) < MAX_PAGES_PER_IMAGE) {
            currentCoroutineContext().ensureActive()
            val remaining = bitmap.height - currentY
            val sliceBottom = if (remaining <= (idealSliceH * 1.06f).roundToInt()) {
                bitmap.height
            } else {
                val maxCutY = (currentY + idealSliceH).coerceAtMost(bitmap.height - 1)
                val minCutY = (maxCutY - searchBand).coerceAtLeast(currentY + idealSliceH / 2)
                val bandH = (maxCutY - minCutY + 1).coerceAtLeast(1)
                val energies = FloatArray(bandH)
                for (row in 0 until bandH) {
                    bitmap.getPixels(rowBuffer, 0, bitmap.width, 0, minCutY + row, bitmap.width, 1)
                    energies[row] = computeRowGradientEnergy(rowBuffer, bitmap.width)
                }
                val bestOffset = findOptimalCutOffset(energies, 0, bandH - 1)
                (minCutY + bestOffset).coerceIn(currentY + 32, bitmap.height)
            }

            val sliceH = (sliceBottom - currentY).coerceAtLeast(1)
            val page = pdfDocument.startPage(
                PdfDocument.PageInfo.Builder(A4_WIDTH_PT, A4_HEIGHT_PT, pageNum).create()
            )
            val canvas = page.canvas
            canvas.drawColor(Color.WHITE)

            val scale = min(availW / bitmap.width.toFloat(), availH / sliceH.toFloat())
            val drawW = bitmap.width * scale
            val drawH = sliceH * scale
            val left = (A4_WIDTH_PT - drawW) / 2f
            val top = PAGE_MARGIN_PT
            val srcRect = Rect(0, currentY, bitmap.width, sliceBottom)
            val dstRect = RectF(left, top, left + drawW, top + drawH)
            canvas.drawBitmap(bitmap, srcRect, dstRect, filterPaint)
            pdfDocument.finishPage(page)

            currentY = sliceBottom
            pageNum++
            onProgress((currentY.toFloat() / bitmap.height.coerceAtLeast(1)).coerceIn(0f, 1f))
        }
        return pageNum
    }

    /**
     * Attempts memory-safe streaming pagination via [BitmapRegionDecoder] directly from disk.
     * Returns the next page number on success, or `null` if the file should fall back to
     * full-bitmap decoding (e.g., EXIF-rotated image or non-region format like SVG/BMP/TIFF).
     */
    suspend fun tryAppendLongFileViaRegionDecoder(
        sourceFile: File,
        sourceFormat: FileFormat,
        quality: QualityPreset,
        pdfDocument: PdfDocument,
        startPageNumber: Int,
        onProgress: (Float) -> Unit
    ): Int? {
        if (sourceFormat !in REGION_DECODABLE_FORMATS) return null

        // If EXIF rotation is non-normal, fall back so orientation correction runs cleanly
        val exifOrientation = runCatching {
            ExifInterface(sourceFile.absolutePath).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        if (exifOrientation != ExifInterface.ORIENTATION_NORMAL &&
            exifOrientation != ExifInterface.ORIENTATION_UNDEFINED
        ) {
            return null
        }

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(sourceFile.absolutePath, bounds)
        val rawW = bounds.outWidth
        val rawH = bounds.outHeight
        if (rawW <= 0 || rawH <= 0 || !isLongImage(rawW, rawH)) return null

        val decoder = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                BitmapRegionDecoder.newInstance(sourceFile.absolutePath)
            } else {
                @Suppress("DEPRECATION")
                BitmapRegionDecoder.newInstance(sourceFile.absolutePath, false)
            }
        }.getOrNull() ?: return null

        val targetMaxWidth = when (quality) {
            QualityPreset.FAST_COMPRESS -> 1080
            QualityPreset.RECOMMENDED -> 1440
            QualityPreset.LOSSLESS -> 1800
        }
        var sampleSize = 1
        while (rawW / (sampleSize * 2) >= targetMaxWidth) {
            sampleSize *= 2
        }

        val availW = A4_WIDTH_PT - PAGE_MARGIN_PT * 2f
        val availH = A4_HEIGHT_PT - PAGE_MARGIN_PT * 2f
        val idealSliceH = (rawW.toDouble() * (availH / availW)).roundToInt().coerceAtLeast(64)
        val searchBand = (idealSliceH * 0.20f).roundToInt().coerceIn(24, idealSliceH / 2)
        val filterPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        return try {
            var currentY = 0
            var pageNum = startPageNumber

            while (currentY < rawH && (pageNum - startPageNumber) < MAX_PAGES_PER_IMAGE) {
                currentCoroutineContext().ensureActive()
                val remaining = rawH - currentY
                val sliceBottom = if (remaining <= (idealSliceH * 1.06f).roundToInt()) {
                    rawH
                } else {
                    val maxCutY = (currentY + idealSliceH).coerceAtMost(rawH - 1)
                    val minCutY = (maxCutY - searchBand).coerceAtLeast(currentY + idealSliceH / 2)
                    findBestCutViaRegionBand(decoder, rawW, minCutY, maxCutY, sampleSize)
                }

                val opts = BitmapFactory.Options().apply {
                    inSampleSize = sampleSize
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                val regionBmp = decoder.decodeRegion(Rect(0, currentY, rawW, sliceBottom), opts)
                    ?: return null
                try {
                    val page = pdfDocument.startPage(
                        PdfDocument.PageInfo.Builder(A4_WIDTH_PT, A4_HEIGHT_PT, pageNum).create()
                    )
                    val canvas = page.canvas
                    canvas.drawColor(Color.WHITE)
                    val scale = min(availW / regionBmp.width.toFloat(), availH / regionBmp.height.toFloat())
                    val drawW = regionBmp.width * scale
                    val drawH = regionBmp.height * scale
                    val left = (A4_WIDTH_PT - drawW) / 2f
                    val top = PAGE_MARGIN_PT
                    canvas.drawBitmap(regionBmp, null, RectF(left, top, left + drawW, top + drawH), filterPaint)
                    pdfDocument.finishPage(page)
                } finally {
                    if (!regionBmp.isRecycled) regionBmp.recycle()
                }

                currentY = sliceBottom
                pageNum++
                onProgress((currentY.toFloat() / rawH.coerceAtLeast(1)).coerceIn(0f, 1f))
            }
            pageNum
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { decoder.recycle() }
        }
    }

    private fun findBestCutViaRegionBand(
        decoder: BitmapRegionDecoder,
        rawWidth: Int,
        minCutY: Int,
        maxCutY: Int,
        baseSampleSize: Int
    ): Int {
        // Use ARGB_8888 (narrow band is < 0.4 MB) so transparent-PNG text preserves alpha cleanly
        val probeSample = max(baseSampleSize, if (rawWidth > 900) 2 else 1)
        val probeOpts = BitmapFactory.Options().apply {
            inSampleSize = probeSample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val bandBmp = runCatching {
            decoder.decodeRegion(Rect(0, minCutY, rawWidth, maxCutY + 1), probeOpts)
        }.getOrNull() ?: return maxCutY

        return try {
            val bw = bandBmp.width
            val bh = bandBmp.height
            if (bw <= 2 || bh <= 1) return maxCutY
            val rowBuf = IntArray(bw)
            val energies = FloatArray(bh)
            for (y in 0 until bh) {
                bandBmp.getPixels(rowBuf, 0, bw, 0, y, bw, 1)
                energies[y] = computeRowGradientEnergy(rowBuf, bw)
            }
            val bestRow = findOptimalCutOffset(energies, 0, bh - 1)
            val mappedY = minCutY + ((bestRow.toDouble() / bh) * (maxCutY - minCutY + 1)).roundToInt()
            mappedY.coerceIn(minCutY, maxCutY)
        } finally {
            if (!bandBmp.isRecycled) bandBmp.recycle()
        }
    }

    private fun drawSingleFittedPage(
        bitmap: Bitmap,
        pdfDocument: PdfDocument,
        pageNumber: Int,
        filterPaint: Paint
    ) {
        val isLandscape = bitmap.width > bitmap.height * 1.15f
        val pageWidth = if (isLandscape) A4_HEIGHT_PT else A4_WIDTH_PT
        val pageHeight = if (isLandscape) A4_WIDTH_PT else A4_HEIGHT_PT
        val page = pdfDocument.startPage(
            PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create()
        )
        val canvas = page.canvas
        canvas.drawColor(Color.WHITE)
        val availW = pageWidth - PAGE_MARGIN_PT * 2f
        val availH = pageHeight - PAGE_MARGIN_PT * 2f
        val scale = min(availW / bitmap.width.toFloat(), availH / bitmap.height.toFloat())
        val drawW = bitmap.width * scale
        val drawH = bitmap.height * scale
        val left = (pageWidth - drawW) / 2f
        val top = (pageHeight - drawH) / 2f
        canvas.drawBitmap(bitmap, null, RectF(left, top, left + drawW, top + drawH), filterPaint)
        pdfDocument.finishPage(page)
    }
}
