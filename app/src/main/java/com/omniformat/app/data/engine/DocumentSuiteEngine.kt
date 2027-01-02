package com.omniformat.app.data.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix as AndroidMatrix
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfRenderer
import android.os.Build
import android.os.ParcelFileDescriptor
import android.graphics.ImageDecoder
import androidx.exifinterface.media.ExifInterface
import com.omniformat.app.domain.model.A4LayoutMode
import com.omniformat.app.domain.model.A4MarginPreset
import com.omniformat.app.domain.model.ConversionError
import com.omniformat.app.domain.model.ConversionException
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.OcrScript
import com.omniformat.app.domain.model.PerspectiveQuad
import com.omniformat.app.domain.model.QualityPreset
import com.omniformat.app.domain.model.ScanEnhanceMode
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.util.UUID
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Pure-Kotlin pixel & ISO A4 geometric math backing [DocumentSuiteEngine].
 * Kept Android-free so every algorithm is 100% covered by fast JVM unit tests.
 */
object DocumentImageMath {
    /** Exact ISO 216 A4 portrait dimensions in PostScript points (1 mm = 72 / 25.4 pt). */
    const val MM_TO_PT = 72f / 25.4f
    const val A4_SHORT_PT = 210f * MM_TO_PT   // 595.2756 pt
    const val A4_LONG_PT = 297f * MM_TO_PT    // 841.8898 pt

    /** Exact ISO/IEC 7810 ID-1 physical ID card size: 85.6 mm × 54.0 mm. */
    const val ID_CARD_WIDTH_PT = 85.6f * MM_TO_PT   // 242.6457 pt
    const val ID_CARD_HEIGHT_PT = 54.0f * MM_TO_PT  // 153.0709 pt

    data class A4SlotRect(
        val left: Float,
        val bottom: Float,
        val width: Float,
        val height: Float
    )

    data class A4CutLine(
        val x1: Float,
        val y1: Float,
        val x2: Float,
        val y2: Float
    )

    data class A4PageLayoutSpec(
        val pageWidthPt: Float,
        val pageHeightPt: Float,
        val slotsPerPage: Int,
        val slots: List<A4SlotRect>,
        val cutLines: List<A4CutLine>,
        val autoRotatePortraitToLandscape: Boolean = false
    )

    data class CutoutResult(
        val pixels: IntArray,
        val width: Int,
        val height: Int
    )

    /**
     * Computes exact PostScript point coordinates (origin at bottom-left, PDF user space)
     * for one A4 page under [mode] and [marginPreset].
     */
    fun computeA4PageLayout(
        mode: A4LayoutMode,
        marginPreset: A4MarginPreset = A4MarginPreset.STANDARD
    ): A4PageLayoutSpec = when (mode) {
        A4LayoutMode.ID_CARD_1TO1 -> {
            // Preserve exact ISO/IEC 7810 ID-1 physical 85.6 × 54.0 mm dimensions regardless of margin preset
            val pageW = A4_SHORT_PT
            val pageH = A4_LONG_PT
            val cardW = ID_CARD_WIDTH_PT
            val cardH = ID_CARD_HEIGHT_PT
            val gap = when (marginPreset) {
                A4MarginPreset.COMPACT -> 24f * MM_TO_PT
                A4MarginPreset.STANDARD -> 42f * MM_TO_PT
                A4MarginPreset.WIDE -> 64f * MM_TO_PT
            }
            val totalH = cardH * 2f + gap
            val baseBottom = (pageH - totalH) * 0.5f
            val left = (pageW - cardW) * 0.5f
            // Slot 0 = top (front), Slot 1 = bottom (back)
            val topSlot = A4SlotRect(left, baseBottom + cardH + gap, cardW, cardH)
            val bottomSlot = A4SlotRect(left, baseBottom, cardW, cardH)
            A4PageLayoutSpec(
                pageWidthPt = pageW,
                pageHeightPt = pageH,
                slotsPerPage = 2,
                slots = listOf(topSlot, bottomSlot),
                cutLines = listOf(
                    A4CutLine(24f, pageH * 0.5f, pageW - 24f, pageH * 0.5f)
                ),
                autoRotatePortraitToLandscape = true
            )
        }
        A4LayoutMode.INVOICE_2UP -> {
            val pageW = A4_SHORT_PT
            val pageH = A4_LONG_PT
            val marginX = marginPreset.outerPt
            val marginY = marginPreset.outerPt
            val midGap = marginPreset.gapPt
            val slotW = pageW - marginX * 2f
            val slotH = (pageH - marginY * 2f - midGap) * 0.5f
            val topSlot = A4SlotRect(marginX, marginY + slotH + midGap, slotW, slotH)
            val bottomSlot = A4SlotRect(marginX, marginY, slotW, slotH)
            val cutInset = max(12f, marginX * 0.65f)
            A4PageLayoutSpec(
                pageWidthPt = pageW,
                pageHeightPt = pageH,
                slotsPerPage = 2,
                slots = listOf(topSlot, bottomSlot),
                cutLines = listOf(
                    A4CutLine(cutInset, pageH * 0.5f, pageW - cutInset, pageH * 0.5f)
                )
            )
        }
        A4LayoutMode.INVOICE_4UP -> {
            val pageW = A4_LONG_PT
            val pageH = A4_SHORT_PT
            val margin = marginPreset.outerPt * 0.85f
            val gap = marginPreset.gapPt
            val slotW = (pageW - margin * 2f - gap) * 0.5f
            val slotH = (pageH - margin * 2f - gap) * 0.5f
            val topY = margin + slotH + gap
            val botY = margin
            val leftX = margin
            val rightX = margin + slotW + gap
            val cutInset = max(10f, margin * 0.65f)
            A4PageLayoutSpec(
                pageWidthPt = pageW,
                pageHeightPt = pageH,
                slotsPerPage = 4,
                slots = listOf(
                    A4SlotRect(leftX, topY, slotW, slotH),
                    A4SlotRect(rightX, topY, slotW, slotH),
                    A4SlotRect(leftX, botY, slotW, slotH),
                    A4SlotRect(rightX, botY, slotW, slotH)
                ),
                cutLines = listOf(
                    A4CutLine(cutInset, pageH * 0.5f, pageW - cutInset, pageH * 0.5f),
                    A4CutLine(pageW * 0.5f, cutInset, pageW * 0.5f, pageH - cutInset)
                )
            )
        }
        A4LayoutMode.PHOTO_GRID_2X2 -> {
            val pageW = A4_SHORT_PT
            val pageH = A4_LONG_PT
            val margin = marginPreset.outerPt
            val gap = marginPreset.gapPt
            val slotW = (pageW - margin * 2f - gap) * 0.5f
            val slotH = (pageH - margin * 2f - gap) * 0.5f
            val topY = margin + slotH + gap
            val botY = margin
            val leftX = margin
            val rightX = margin + slotW + gap
            val cutInset = max(12f, margin * 0.65f)
            A4PageLayoutSpec(
                pageWidthPt = pageW,
                pageHeightPt = pageH,
                slotsPerPage = 4,
                slots = listOf(
                    A4SlotRect(leftX, topY, slotW, slotH),
                    A4SlotRect(rightX, topY, slotW, slotH),
                    A4SlotRect(leftX, botY, slotW, slotH),
                    A4SlotRect(rightX, botY, slotW, slotH)
                ),
                cutLines = listOf(
                    A4CutLine(cutInset, pageH * 0.5f, pageW - cutInset, pageH * 0.5f),
                    A4CutLine(pageW * 0.5f, cutInset, pageW * 0.5f, pageH - cutInset)
                )
            )
        }
    }

    /**
     * Solves the 3×3 projective homography matrix mapping 4 destination rectangle corners
     * `(dstX[i], dstY[i])` back to 4 source quadrilateral corners `(srcX[i], srcY[i])` using
     * pivoted Gaussian elimination. Returns 9 doubles `[h00..h22]` (with `h22 = 1.0`), or `null`
     * if the quadrilateral is degenerate/collinear.
     */
    internal fun solveHomography(
        dstX: DoubleArray,
        dstY: DoubleArray,
        srcX: DoubleArray,
        srcY: DoubleArray
    ): DoubleArray? {
        val a = Array(8) { DoubleArray(9) }
        for (i in 0 until 4) {
            val x = dstX[i]
            val y = dstY[i]
            val u = srcX[i]
            val v = srcY[i]
            val r1 = i * 2
            a[r1][0] = x; a[r1][1] = y; a[r1][2] = 1.0
            a[r1][3] = 0.0; a[r1][4] = 0.0; a[r1][5] = 0.0
            a[r1][6] = -u * x; a[r1][7] = -u * y; a[r1][8] = u

            val r2 = r1 + 1
            a[r2][0] = 0.0; a[r2][1] = 0.0; a[r2][2] = 0.0
            a[r2][3] = x; a[r2][4] = y; a[r2][5] = 1.0
            a[r2][6] = -v * x; a[r2][7] = -v * y; a[r2][8] = v
        }

        // Gaussian elimination with partial pivoting
        for (col in 0 until 8) {
            var pivotRow = col
            var maxAbs = abs(a[col][col])
            for (r in col + 1 until 8) {
                val cur = abs(a[r][col])
                if (cur > maxAbs) {
                    maxAbs = cur
                    pivotRow = r
                }
            }
            if (maxAbs < 1e-9) return null
            if (pivotRow != col) {
                val tmp = a[col]
                a[col] = a[pivotRow]
                a[pivotRow] = tmp
            }
            val pivotVal = a[col][col]
            for (c in col until 9) a[col][c] /= pivotVal
            for (r in 0 until 8) {
                if (r == col) continue
                val factor = a[r][col]
                if (factor != 0.0) {
                    for (c in col until 9) {
                        a[r][c] -= factor * a[col][c]
                    }
                }
            }
        }
        return doubleArrayOf(
            a[0][8], a[1][8], a[2][8],
            a[3][8], a[4][8], a[5][8],
            a[6][8], a[7][8], 1.0
        )
    }

    /**
     * Pure-Kotlin 4-point perspective flattening (homography + bilinear interpolation) for
     * straightening crooked phone photos of contracts, receipts, or whiteboards.
     */
    fun warpPerspectivePixels(
        srcPixels: IntArray,
        srcW: Int,
        srcH: Int,
        quad: PerspectiveQuad,
        maxOutputSide: Int = max(srcW, srcH)
    ): CutoutResult {
        if (srcW <= 1 || srcH <= 1 || quad.isIdentity) {
            return CutoutResult(srcPixels.copyOf(), srcW, srcH)
        }
        val sx0 = quad.tlX.coerceIn(0f, 1f) * (srcW - 1)
        val sy0 = quad.tlY.coerceIn(0f, 1f) * (srcH - 1)
        val sx1 = quad.trX.coerceIn(0f, 1f) * (srcW - 1)
        val sy1 = quad.trY.coerceIn(0f, 1f) * (srcH - 1)
        val sx2 = quad.brX.coerceIn(0f, 1f) * (srcW - 1)
        val sy2 = quad.brY.coerceIn(0f, 1f) * (srcH - 1)
        val sx3 = quad.blX.coerceIn(0f, 1f) * (srcW - 1)
        val sy3 = quad.blY.coerceIn(0f, 1f) * (srcH - 1)

        val topEdge = hypot((sx1 - sx0).toDouble(), (sy1 - sy0).toDouble())
        val botEdge = hypot((sx2 - sx3).toDouble(), (sy2 - sy3).toDouble())
        val leftEdge = hypot((sx3 - sx0).toDouble(), (sy3 - sy0).toDouble())
        val rightEdge = hypot((sx2 - sx1).toDouble(), (sy2 - sy1).toDouble())

        var estW = max(topEdge, botEdge).roundToInt().coerceAtLeast(32)
        var estH = max(leftEdge, rightEdge).roundToInt().coerceAtLeast(32)
        val cap = maxOutputSide.coerceAtLeast(64)
        val longest = max(estW, estH)
        if (longest > cap) {
            val scale = cap.toDouble() / longest.toDouble()
            estW = (estW * scale).roundToInt().coerceAtLeast(32)
            estH = (estH * scale).roundToInt().coerceAtLeast(32)
        }

        val h = solveHomography(
            dstX = doubleArrayOf(0.0, (estW - 1).toDouble(), (estW - 1).toDouble(), 0.0),
            dstY = doubleArrayOf(0.0, 0.0, (estH - 1).toDouble(), (estH - 1).toDouble()),
            srcX = doubleArrayOf(sx0.toDouble(), sx1.toDouble(), sx2.toDouble(), sx3.toDouble()),
            srcY = doubleArrayOf(sy0.toDouble(), sy1.toDouble(), sy2.toDouble(), sy3.toDouble())
        ) ?: return CutoutResult(srcPixels.copyOf(), srcW, srcH)

        val h00 = h[0]; val h01 = h[1]; val h02 = h[2]
        val h10 = h[3]; val h11 = h[4]; val h12 = h[5]
        val h20 = h[6]; val h21 = h[7]; val h22 = h[8]

        val dstPixels = IntArray(estW * estH)
        val maxX = srcW - 1
        val maxY = srcH - 1
        for (y in 0 until estH) {
            val rowOff = y * estW
            val wy0 = h01 * y + h02
            val wy1 = h11 * y + h12
            val wy2 = h21 * y + h22
            for (x in 0 until estW) {
                val denom = h20 * x + wy2
                if (abs(denom) < 1e-8) {
                    dstPixels[rowOff + x] = 0xFFFFFFFF.toInt()
                    continue
                }
                val u = (h00 * x + wy0) / denom
                val v = (h10 * x + wy1) / denom
                val x0 = u.toInt().coerceIn(0, maxX)
                val y0 = v.toInt().coerceIn(0, maxY)
                val x1 = min(maxX, x0 + 1)
                val y1 = min(maxY, y0 + 1)
                val dx = (u - x0).toFloat().coerceIn(0f, 1f)
                val dy = (v - y0).toFloat().coerceIn(0f, 1f)
                val c00 = srcPixels[y0 * srcW + x0]
                val c10 = srcPixels[y0 * srcW + x1]
                val c01 = srcPixels[y1 * srcW + x0]
                val c11 = srcPixels[y1 * srcW + x1]
                val r = bilerp((c00 ushr 16) and 0xFF, (c10 ushr 16) and 0xFF, (c01 ushr 16) and 0xFF, (c11 ushr 16) and 0xFF, dx, dy)
                val g = bilerp((c00 ushr 8) and 0xFF, (c10 ushr 8) and 0xFF, (c01 ushr 8) and 0xFF, (c11 ushr 8) and 0xFF, dx, dy)
                val b = bilerp(c00 and 0xFF, c10 and 0xFF, c01 and 0xFF, c11 and 0xFF, dx, dy)
                dstPixels[rowOff + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        return CutoutResult(dstPixels, estW, estH)
    }

    private fun bilerp(c00: Int, c10: Int, c01: Int, c11: Int, dx: Float, dy: Float): Int {
        val top = c00 + (c10 - c00) * dx
        val bot = c01 + (c11 - c01) * dx
        return (top + (bot - top) * dy).roundToInt().coerceIn(0, 255)
    }

    /**
     * Estimates the smooth paper illumination field on a downsampled grid (longest side <= 72 px)
     * by taking the bright upper envelope per block (morphological closing proxy so ink strokes
     * never pull down background estimation) followed by two separable box-blur passes.
     */
    internal fun estimatePaperIlluminationGrid(
        pixels: IntArray,
        width: Int,
        height: Int
    ): Triple<IntArray, Int, Int> {
        val maxGridSide = 72
        val longest = max(width, height).coerceAtLeast(1)
        val scale = if (longest > maxGridSide) longest.toFloat() / maxGridSide else 1f
        val gw = (width / scale).roundToInt().coerceIn(4, width.coerceAtLeast(1))
        val gh = (height / scale).roundToInt().coerceIn(4, height.coerceAtLeast(1))
        val grid = IntArray(gw * gh)

        val stepX = width.toFloat() / gw
        val stepY = height.toFloat() / gh
        // Sample inside each block and take a robust high-percentile proxy (2nd brightest or max)
        for (gy in 0 until gh) {
            val y0 = (gy * stepY).toInt().coerceIn(0, height - 1)
            val y1 = (((gy + 1) * stepY).toInt()).coerceIn(y0 + 1, height)
            val strideY = max(1, (y1 - y0) / 4)
            for (gx in 0 until gw) {
                val x0 = (gx * stepX).toInt().coerceIn(0, width - 1)
                val x1 = (((gx + 1) * stepX).toInt()).coerceIn(x0 + 1, width)
                val strideX = max(1, (x1 - x0) / 4)
                var max1 = 0
                var max2 = 0
                var y = y0
                while (y < y1) {
                    val row = y * width
                    var x = x0
                    while (x < x1) {
                        val c = pixels[row + x]
                        val luma = (77 * ((c ushr 16) and 0xFF) +
                            150 * ((c ushr 8) and 0xFF) +
                            29 * (c and 0xFF)) ushr 8
                        if (luma >= max1) {
                            max2 = max1
                            max1 = luma
                        } else if (luma > max2) {
                            max2 = luma
                        }
                        x += strideX
                    }
                    y += strideY
                }
                grid[gy * gw + gx] = max(48, if (max2 > 0) max2 else max1)
            }
        }

        // Two passes of separable box smoothing to eliminate block boundaries & isolated dark spots
        val radius = max(2, min(gw, gh) / 14)
        val temp = IntArray(gw * gh)
        repeat(2) {
            // Horizontal pass
            for (y in 0 until gh) {
                val row = y * gw
                for (x in 0 until gw) {
                    val a = max(0, x - radius)
                    val b = min(gw - 1, x + radius)
                    var sum = 0
                    for (k in a..b) sum += grid[row + k]
                    temp[row + x] = sum / (b - a + 1)
                }
            }
            // Vertical pass
            for (x in 0 until gw) {
                for (y in 0 until gh) {
                    val a = max(0, y - radius)
                    val b = min(gh - 1, y + radius)
                    var sum = 0
                    for (k in a..b) sum += temp[k * gw + x]
                    grid[y * gw + x] = sum / (b - a + 1)
                }
            }
        }
        return Triple(grid, gw, gh)
    }

    private fun sampleBilinear(
        grid: IntArray,
        gw: Int,
        gh: Int,
        x: Int,
        y: Int,
        width: Int,
        height: Int
    ): Int {
        val fx = if (width > 1) x.toFloat() * (gw - 1) / (width - 1) else 0f
        val fy = if (height > 1) y.toFloat() * (gh - 1) / (height - 1) else 0f
        val x0 = fx.toInt().coerceIn(0, gw - 1)
        val y0 = fy.toInt().coerceIn(0, gh - 1)
        val x1 = min(gw - 1, x0 + 1)
        val y1 = min(gh - 1, y0 + 1)
        val dx = fx - x0
        val dy = fy - y0
        val v00 = grid[y0 * gw + x0]
        val v10 = grid[y0 * gw + x1]
        val v01 = grid[y1 * gw + x0]
        val v11 = grid[y1 * gw + x1]
        val top = v00 + (v10 - v00) * dx
        val bot = v01 + (v11 - v01) * dx
        return (top + (bot - top) * dy).roundToInt().coerceIn(48, 255)
    }

    /**
     * In-place shadow/gray-background removal and document contrast enhancement on ARGB [pixels].
     */
    fun enhancePixelsInPlace(
        pixels: IntArray,
        width: Int,
        height: Int,
        mode: ScanEnhanceMode,
        contrastBoost: Float = 1.0f
    ) {
        if (width <= 0 || height <= 0 || pixels.size < width * height) return
        val boost = contrastBoost.coerceIn(0.65f, 1.45f)
        val (bgGrid, gw, gh) = estimatePaperIlluminationGrid(pixels, width, height)

        when (mode) {
            ScanEnhanceMode.BW_DOCUMENT -> {
                // Soft anti-aliased threshold knee: paper snaps to 255, text ink snaps to deep charcoal/black
                val knee = (196f + (boost - 1.0f) * 34f).coerceIn(155f, 228f)
                val band = 26f
                val lowCut = knee - band
                val highCut = knee + band
                val span = (highCut - lowCut).coerceAtLeast(1f)
                for (y in 0 until height) {
                    val row = y * width
                    for (x in 0 until width) {
                        val c = pixels[row + x]
                        val r = (c ushr 16) and 0xFF
                        val g = (c ushr 8) and 0xFF
                        val b = c and 0xFF
                        val luma = (77 * r + 150 * g + 29 * b) ushr 8
                        val bg = sampleBilinear(bgGrid, gw, gh, x, y, width, height)
                        val norm = min(255f, luma * 255f / bg)
                        val out = when {
                            norm >= highCut -> 255
                            norm <= lowCut -> ((norm / lowCut.coerceAtLeast(1f)) * 28f).roundToInt().coerceIn(0, 28)
                            else -> {
                                val t = (norm - lowCut) / span
                                // Smoothstep for crisp anti-aliased text strokes
                                val s = t * t * (3f - 2f * t)
                                (28f + s * 227f).roundToInt().coerceIn(0, 255)
                            }
                        }
                        pixels[row + x] = (0xFF shl 24) or (out shl 16) or (out shl 8) or out
                    }
                }
            }
            ScanEnhanceMode.COLOR_ENHANCED -> {
                // Preserve red stamps & blue ink while lifting uneven shadowed paper to pure white
                val whiteClip = (240f - (boost - 1.0f) * 20f).coerceIn(216f, 248f)
                val gamma = (1.12f + (boost - 1.0f) * 0.45f).coerceIn(0.85f, 1.65f)
                val lut = IntArray(256) { v ->
                    if (v >= whiteClip) {
                        255
                    } else {
                        val norm = (v / whiteClip).coerceIn(0f, 1f)
                        (norm.pow(gamma) * 255f).roundToInt().coerceIn(0, 255)
                    }
                }
                for (y in 0 until height) {
                    val row = y * width
                    for (x in 0 until width) {
                        val c = pixels[row + x]
                        val r = (c ushr 16) and 0xFF
                        val g = (c ushr 8) and 0xFF
                        val b = c and 0xFF
                        val bg = sampleBilinear(bgGrid, gw, gh, x, y, width, height)
                        val gain = min(2.65f, 255f / bg)
                        val nr = lut[(r * gain).roundToInt().coerceIn(0, 255)]
                        val ng = lut[(g * gain).roundToInt().coerceIn(0, 255)]
                        val nb = lut[(b * gain).roundToInt().coerceIn(0, 255)]
                        pixels[row + x] = (0xFF shl 24) or (nr shl 16) or (ng shl 8) or nb
                    }
                }
            }
            ScanEnhanceMode.GRAYSCALE_CLEAN -> {
                val whiteClip = (232f - (boost - 1.0f) * 22f).coerceIn(204f, 244f)
                val gamma = (1.22f + (boost - 1.0f) * 0.55f).coerceIn(0.85f, 1.8f)
                val lut = IntArray(256) { v ->
                    if (v >= whiteClip) {
                        255
                    } else {
                        val norm = (v / whiteClip).coerceIn(0f, 1f)
                        (norm.pow(gamma) * 255f).roundToInt().coerceIn(0, 255)
                    }
                }
                for (y in 0 until height) {
                    val row = y * width
                    for (x in 0 until width) {
                        val c = pixels[row + x]
                        val r = (c ushr 16) and 0xFF
                        val g = (c ushr 8) and 0xFF
                        val b = c and 0xFF
                        val luma = (77 * r + 150 * g + 29 * b) ushr 8
                        val bg = sampleBilinear(bgGrid, gw, gh, x, y, width, height)
                        val norm = ((luma * 255f) / bg).roundToInt().coerceIn(0, 255)
                        val out = lut[norm]
                        pixels[row + x] = (0xFF shl 24) or (out shl 16) or (out shl 8) or out
                    }
                }
            }
        }
    }

    /**
     * Converts a photo of a handwritten signature or red stamp on paper into a clean
     * transparent ARGB cutout, automatically stripping shadowed paper background and
     * cropping tightly to non-transparent ink bounds.
     */
    fun cutoutSignaturePixels(
        pixels: IntArray,
        width: Int,
        height: Int
    ): CutoutResult? {
        if (width <= 0 || height <= 0 || pixels.size < width * height) {
            throw ConversionException(ConversionError.SignatureInvalid("invalid dimensions"))
        }
        val (bgGrid, gw, gh) = estimatePaperIlluminationGrid(pixels, width, height)
        val out = IntArray(width * height)
        var minX = width
        var minY = height
        var maxX = -1
        var maxY = -1
        var inkPixelCount = 0

        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                val c = pixels[row + x]
                val origA = (c ushr 24) and 0xFF
                if (origA < 12) {
                    out[row + x] = 0
                    continue
                }
                val r = (c ushr 16) and 0xFF
                val g = (c ushr 8) and 0xFF
                val b = c and 0xFF
                val bg = sampleBilinear(bgGrid, gw, gh, x, y, width, height)
                val gain = min(2.4f, 255f / bg)
                val nr = (r * gain).roundToInt().coerceIn(0, 255)
                val ng = (g * gain).roundToInt().coerceIn(0, 255)
                val nb = (b * gain).roundToInt().coerceIn(0, 255)
                val normLuma = (77 * nr + 150 * ng + 29 * nb) ushr 8
                val chroma = max(nr, max(ng, nb)) - min(nr, min(ng, nb))

                // Ink strength combines darkness relative to paper + color saturation (preserves red stamps!)
                val inkStrength = max(255 - normLuma, (chroma * 1.4f).roundToInt())
                val alpha = when {
                    inkStrength <= 28 -> 0
                    inkStrength >= 82 -> origA
                    else -> (((inkStrength - 28f) / 54f) * origA).roundToInt().coerceIn(0, origA)
                }
                if (alpha > 16) {
                    inkPixelCount++
                    // Deepen dark neutral strokes slightly for crisp printing while keeping colored stamps vivid
                    val fr: Int
                    val fg: Int
                    val fb: Int
                    if (chroma < 32) {
                        val dark = (normLuma * 0.45f).roundToInt().coerceIn(0, 80)
                        fr = dark; fg = dark; fb = dark
                    } else {
                        fr = r; fg = g; fb = b
                    }
                    out[row + x] = (alpha shl 24) or (fr shl 16) or (fg shl 8) or fb
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                } else {
                    out[row + x] = 0
                }
            }
        }

        if (maxX < minX || maxY < minY || inkPixelCount < 20) {
            return null
        }

        val pad = 8
        val cx0 = max(0, minX - pad)
        val cy0 = max(0, minY - pad)
        val cx1 = min(width - 1, maxX + pad)
        val cy1 = min(height - 1, maxY + pad)
        val cropW = (cx1 - cx0 + 1).coerceAtLeast(1)
        val cropH = (cy1 - cy0 + 1).coerceAtLeast(1)
        val cropped = IntArray(cropW * cropH)
        for (rowIdx in 0 until cropH) {
            System.arraycopy(out, (cy0 + rowIdx) * width + cx0, cropped, rowIdx * cropW, cropW)
        }
        return CutoutResult(cropped, cropW, cropH)
    }
}

/**
 * Pure offline everyday mobile document power suite (zero new native `.so` libraries):
 * 1. Camera Document Scan Enhancement (illumination normalization / shadow & gray removal + optional 2-layer OCR PDF)
 * 2. ISO A4 Smart Layout (1:1 physical 85.6×54mm ID card, 2-up & 4-up PDF/OFD/image e-invoices, 2×2 grid)
 * 3. Transparent Handwritten / Red Stamp Signature Cutout
 */
@Singleton
class DocumentSuiteEngine @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val specializedDocumentEngine: SpecializedDocumentEngine,
    private val offlineOcrEngine: OfflineOcrEngine
) {
    private fun ensurePdfBoxInitialized() {
        PdfBoxInitializer.ensureReady(context)
    }

    /**
     * Enhances a single [Bitmap] by optionally applying 4-point perspective flattening followed
     * by shadow/gray paper cast removal.
     */
    fun enhanceDocumentBitmap(
        source: Bitmap,
        mode: ScanEnhanceMode,
        contrastBoost: Float = 1.0f,
        perspectiveQuad: PerspectiveQuad = PerspectiveQuad.FULL
    ): Bitmap {
        val w = source.width.coerceAtLeast(1)
        val h = source.height.coerceAtLeast(1)
        val rawPixels = IntArray(w * h)
        source.getPixels(rawPixels, 0, w, 0, 0, w, h)
        val (pixels, outW, outH) = if (!perspectiveQuad.isIdentity) {
            val warped = DocumentImageMath.warpPerspectivePixels(rawPixels, w, h, perspectiveQuad)
            Triple(warped.pixels, warped.width, warped.height)
        } else {
            Triple(rawPixels, w, h)
        }
        DocumentImageMath.enhancePixelsInPlace(pixels, outW, outH, mode, contrastBoost)
        val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        out.setPixels(pixels, 0, outW, 0, 0, outW, outH)
        return out
    }

    /**
     * Strips paper background from a photographed signature or red seal and tightly crops it
     * to a crisp transparent PNG-ready [Bitmap], or returns `null` if no clear ink strokes exist.
     */
    fun extractTransparentSignatureBitmap(source: Bitmap): Bitmap? {
        val maxSide = 1200
        val longest = max(source.width, source.height).coerceAtLeast(1)
        val work = if (longest > maxSide) {
            val ratio = maxSide.toFloat() / longest
            Bitmap.createScaledBitmap(
                source,
                (source.width * ratio).roundToInt().coerceAtLeast(1),
                (source.height * ratio).roundToInt().coerceAtLeast(1),
                true
            )
        } else {
            source
        }
        val ownsWork = work !== source
        return try {
            val w = work.width.coerceAtLeast(1)
            val h = work.height.coerceAtLeast(1)
            val pixels = IntArray(w * h)
            work.getPixels(pixels, 0, w, 0, 0, w, h)
            val cutout = DocumentImageMath.cutoutSignaturePixels(pixels, w, h) ?: return null
            Bitmap.createBitmap(cutout.width, cutout.height, Bitmap.Config.ARGB_8888).apply {
                setPixels(cutout.pixels, 0, cutout.width, 0, 0, cutout.width, cutout.height)
            }
        } finally {
            if (ownsWork) work.recycle()
        }
    }

    /**
     * Loads a lightweight preview bitmap (first image or page 0 of PDF) bounded to [maxSidePx]
     * for live UI preview inside Scan Enhance workspace.
     */
    suspend fun decodePreviewBitmap(file: File, format: FileFormat, maxSidePx: Int = 720): Bitmap? =
        withContext(Dispatchers.IO) {
            if (!file.exists()) return@withContext null
            runCatching {
                if (format == FileFormat.PDF) {
                    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                        PdfRenderer(pfd).use { renderer ->
                            if (renderer.pageCount <= 0) return@use null
                            renderPdfPage(renderer, 0, maxSidePx)
                        }
                    }
                } else {
                    decodeImageBounded(file, maxSidePx)
                }
            }.getOrNull()
        }

    /**
     * Streams 1+ images or PDFs through shadow/gray removal and writes either:
     * - A clean scan PDF (or 2-layer searchable OCR PDF when [enableSearchableOcr] is true), or
     * - Single/ZIP enhanced image(s) (`JPG` / `PNG` / `WEBP`).
     *
     * @return extension override (`"zip"` when a multi-page PDF is exported to image format), or `null`.
     */
    suspend fun runScanEnhance(
        sources: List<Pair<File, FileFormat>>,
        targetFormat: FileFormat,
        mode: ScanEnhanceMode,
        contrastBoost: Float,
        quality: QualityPreset,
        enableSearchableOcr: Boolean,
        ocrScript: OcrScript,
        outputFile: File,
        perspectiveQuad: PerspectiveQuad = PerspectiveQuad.FULL,
        onStatusDetail: ((String?) -> Unit)? = null,
        onProgress: (Float) -> Unit
    ): String? = withContext(Dispatchers.IO) {
        if (sources.isEmpty()) {
            throw ConversionException(ConversionError.NotEnoughInputs)
        }
        ensurePdfBoxInitialized()
        onProgress(0.05f)

        val maxSide = when (quality) {
            QualityPreset.FAST_COMPRESS -> 1480
            QualityPreset.RECOMMENDED -> 1920
            QualityPreset.LOSSLESS -> 2400
        }
        val jpegQuality = when (quality) {
            QualityPreset.FAST_COMPRESS -> 76
            QualityPreset.RECOMMENDED -> 86
            QualityPreset.LOSSLESS -> 94
        }

        val totalPages = countTotalVisualPages(sources)
        if (totalPages <= 0) {
            throw ConversionException(ConversionError.EmptyDocument)
        }
        if (totalPages > MAX_SCAN_PAGES) {
            throw ConversionException(ConversionError.FileSizeLimitExceeded("$MAX_SCAN_PAGES pages"))
        }

        val tempDir = File(context.cacheDir, "scan_enhance_${UUID.randomUUID()}").apply { mkdirs() }
        try {
            if (targetFormat == FileFormat.PDF && enableSearchableOcr) {
                // Stage 1 (0..45%): Enhance each page into a clean white-background temp JPG
                val enhancedFiles = mutableListOf<Pair<File, FileFormat>>()
                var pageIdx = 0
                streamSourceBitmaps(sources, maxSide) { rawBmp ->
                    ensureActive()
                    pageIdx++
                    onStatusDetail?.invoke("Scan $pageIdx / $totalPages")
                    val pageQuad = if (pageIdx == 1) perspectiveQuad else PerspectiveQuad.FULL
                    val enhanced = enhanceDocumentBitmap(rawBmp, mode, contrastBoost, pageQuad)
                    try {
                        val tmpJpg = File(tempDir, "enh_${pageIdx.toString().padStart(4, '0')}.jpg")
                        tmpJpg.outputStream().buffered().use { os ->
                            enhanced.compress(Bitmap.CompressFormat.JPEG, jpegQuality, os)
                        }
                        enhancedFiles += tmpJpg to FileFormat.JPG
                    } finally {
                        enhanced.recycle()
                    }
                    onProgress(0.06f + 0.39f * (pageIdx.toFloat() / totalPages))
                }
                // Stage 2 (45..98%): Run offline ML Kit OCR to build searchable 2-layer PDF
                offlineOcrEngine.runOcrToSearchablePdf(
                    sources = enhancedFiles,
                    quality = quality,
                    outputFile = outputFile,
                    script = ocrScript,
                    onPageProgress = { cur, tot -> onStatusDetail?.invoke("OCR $cur / $tot") },
                    onProgress = { p -> onProgress(0.45f + p * 0.53f) }
                )
                return@withContext null
            }

            if (targetFormat == FileFormat.PDF) {
                PDDocument().use { doc ->
                    var pageIdx = 0
                    streamSourceBitmaps(sources, maxSide) { rawBmp ->
                        ensureActive()
                        pageIdx++
                        onStatusDetail?.invoke("Scan $pageIdx / $totalPages")
                        val pageQuad = if (pageIdx == 1) perspectiveQuad else PerspectiveQuad.FULL
                        val enhanced = enhanceDocumentBitmap(rawBmp, mode, contrastBoost, pageQuad)
                        try {
                            val isLandscape = enhanced.width > enhanced.height
                            val pageW = if (isLandscape) DocumentImageMath.A4_LONG_PT else DocumentImageMath.A4_SHORT_PT
                            val pageH = if (isLandscape) DocumentImageMath.A4_SHORT_PT else DocumentImageMath.A4_LONG_PT
                            val page = PDPage(PDRectangle(pageW, pageH))
                            doc.addPage(page)
                            val xImg = JPEGFactory.createFromImage(doc, enhanced, jpegQuality / 100f)
                            val margin = 12f
                            val availW = pageW - margin * 2f
                            val availH = pageH - margin * 2f
                            val scale = min(availW / enhanced.width.toFloat(), availH / enhanced.height.toFloat())
                            val drawW = enhanced.width * scale
                            val drawH = enhanced.height * scale
                            val drawX = (pageW - drawW) * 0.5f
                            val drawY = (pageH - drawH) * 0.5f
                            PDPageContentStream(doc, page).use { cs ->
                                cs.drawImage(xImg, drawX, drawY, drawW, drawH)
                            }
                        } finally {
                            enhanced.recycle()
                        }
                        onProgress(0.08f + 0.84f * (pageIdx.toFloat() / totalPages))
                    }
                    ensureActive()
                    doc.save(outputFile)
                }
                onProgress(0.97f)
                return@withContext null
            }

            // Image output (JPG / PNG / WEBP): single visual page -> direct image, multi-page -> ZIP
            val compressFormat = when (targetFormat) {
                FileFormat.PNG -> Bitmap.CompressFormat.PNG
                FileFormat.WEBP -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    Bitmap.CompressFormat.WEBP_LOSSY
                } else {
                    @Suppress("DEPRECATION")
                    Bitmap.CompressFormat.WEBP
                }
                else -> Bitmap.CompressFormat.JPEG
            }

            if (totalPages == 1) {
                streamSourceBitmaps(sources, maxSide) { rawBmp ->
                    ensureActive()
                    val enhanced = enhanceDocumentBitmap(rawBmp, mode, contrastBoost, perspectiveQuad)
                    try {
                        outputFile.outputStream().buffered().use { os ->
                            enhanced.compress(compressFormat, jpegQuality, os)
                        }
                    } finally {
                        enhanced.recycle()
                    }
                }
                onProgress(0.96f)
                return@withContext null
            } else {
                var pageIdx = 0
                ZipOutputStream(BufferedOutputStream(outputFile.outputStream(), 64 * 1024)).use { zos ->
                    zos.setLevel(Deflater.DEFAULT_COMPRESSION)
                    streamSourceBitmaps(sources, maxSide) { rawBmp ->
                        ensureActive()
                        pageIdx++
                        onStatusDetail?.invoke("Scan $pageIdx / $totalPages")
                        val pageQuad = if (pageIdx == 1) perspectiveQuad else PerspectiveQuad.FULL
                        val enhanced = enhanceDocumentBitmap(rawBmp, mode, contrastBoost, pageQuad)
                        try {
                            val entryName = "scan_${pageIdx.toString().padStart(3, '0')}.${targetFormat.extension}"
                            zos.putNextEntry(ZipEntry(entryName))
                            enhanced.compress(compressFormat, jpegQuality, zos)
                            zos.closeEntry()
                        } finally {
                            enhanced.recycle()
                        }
                        onProgress(0.08f + 0.86f * (pageIdx.toFloat() / totalPages))
                    }
                    zos.flush()
                }
                onProgress(0.97f)
                return@withContext "zip"
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }

    /**
     * Composes 1+ inputs (`PDF`, `OFD`, or images) onto exact ISO A4 sheets according to [mode]:
     * - `ID_CARD_1TO1`: exact physical 85.6 × 54.0 mm front+back on portrait A4
     * - `INVOICE_2UP`: 2 e-invoices per portrait A4 page
     * - `INVOICE_4UP`: 4 e-invoices per landscape A4 page (2×2)
     * - `PHOTO_GRID_2X2`: 4 photos per portrait A4 page (2×2)
     *
     * @return `"zip"` if exporting multi-page A4 PNGs, or `null` for PDF / single-page PNG.
     */
    suspend fun runA4Layout(
        sources: List<Pair<File, FileFormat>>,
        targetFormat: FileFormat,
        mode: A4LayoutMode,
        showCutLines: Boolean,
        watermarkText: String,
        quality: QualityPreset,
        outputFile: File,
        marginPreset: A4MarginPreset = A4MarginPreset.STANDARD,
        onStatusDetail: ((String?) -> Unit)? = null,
        onProgress: (Float) -> Unit
    ): String? = withContext(Dispatchers.IO) {
        if (sources.isEmpty()) {
            throw ConversionException(ConversionError.NotEnoughInputs)
        }
        ensurePdfBoxInitialized()
        onProgress(0.05f)

        val tempDir = File(context.cacheDir, "a4_layout_${UUID.randomUUID()}").apply { mkdirs() }
        try {
            // Convert any OFD e-invoice inputs to temporary PDF via our existing OFD engine
            val resolvedSources = sources.mapIndexed { idx, (file, fmt) ->
                ensureActive()
                if (fmt == FileFormat.OFD) {
                    val tmpPdf = File(tempDir, "ofd_${idx}.pdf")
                    specializedDocumentEngine.convert(
                        sourceFile = file,
                        sourceFormat = FileFormat.OFD,
                        targetFormat = FileFormat.PDF,
                        quality = quality,
                        outputFile = tmpPdf,
                        baseTitle = file.nameWithoutExtension
                    ) {}
                    tmpPdf to FileFormat.PDF
                } else {
                    file to fmt
                }
            }

            val spec = DocumentImageMath.computeA4PageLayout(mode, marginPreset)
            val totalItems = countTotalVisualPages(resolvedSources)
            if (totalItems <= 0) {
                throw ConversionException(ConversionError.EmptyDocument)
            }
            if (totalItems > MAX_A4_ITEMS) {
                throw ConversionException(ConversionError.FileSizeLimitExceeded("$MAX_A4_ITEMS items"))
            }

            val itemMaxSide = when (quality) {
                QualityPreset.FAST_COMPRESS -> 1400
                QualityPreset.RECOMMENDED -> 1850
                QualityPreset.LOSSLESS -> 2300
            }
            val jpegQuality = when (quality) {
                QualityPreset.FAST_COMPRESS -> 0.80f
                QualityPreset.RECOMMENDED -> 0.90f
                QualityPreset.LOSSLESS -> 0.96f
            }

            val targetPdf = if (targetFormat == FileFormat.PDF) {
                outputFile
            } else {
                File(tempDir, "a4_composed.pdf")
            }

            val cleanWatermark = watermarkText.trim()
            PDDocument().use { doc ->
                val watermarkStamp = if (cleanWatermark.isNotEmpty()) {
                    renderDiagonalWatermarkTile(cleanWatermark)
                } else {
                    null
                }
                val watermarkXObj = watermarkStamp?.let { (bmp, _, _) ->
                    LosslessFactory.createFromImage(doc, bmp)
                }

                try {
                    var currentPage: PDPage? = null
                    var currentStream: PDPageContentStream? = null
                    var slotCursor = 0
                    var processed = 0
                    var pageNum = 0

                    fun finishCurrentPage() {
                        val cs = currentStream ?: return
                        val pageW = spec.pageWidthPt
                        val pageH = spec.pageHeightPt
                        // Draw dashed cut guidelines
                        if (showCutLines && spec.cutLines.isNotEmpty()) {
                            cs.saveGraphicsState()
                            cs.setStrokingColor(0.66f, 0.70f, 0.76f)
                            cs.setLineWidth(0.75f)
                            cs.setLineDashPattern(floatArrayOf(5f, 4f), 0f)
                            spec.cutLines.forEach { line ->
                                cs.moveTo(line.x1, line.y1)
                                cs.lineTo(line.x2, line.y2)
                                cs.stroke()
                            }
                            cs.restoreGraphicsState()
                        }
                        // Draw subtle border around 1:1 ID card slots when cut lines enabled
                        if (showCutLines && mode == A4LayoutMode.ID_CARD_1TO1) {
                            cs.saveGraphicsState()
                            cs.setStrokingColor(0.74f, 0.78f, 0.84f)
                            cs.setLineWidth(0.55f)
                            cs.setLineDashPattern(floatArrayOf(3f, 3f), 0f)
                            spec.slots.take(slotCursor).forEach { s ->
                                cs.addRect(s.left, s.bottom, s.width, s.height)
                                cs.stroke()
                            }
                            cs.restoreGraphicsState()
                        }
                        // Optional anti-misuse diagonal watermark across the sheet
                        if (watermarkXObj != null) {
                            val (_, stampW, stampH) = watermarkStamp!!
                            val stepX = max(stampW * 1.25f, 130f)
                            val stepY = max(stampH * 1.35f, 110f)
                            var row = 0
                            var y = -stepY * 0.25f
                            while (y < pageH + stepY * 0.35f) {
                                val rowOff = if (row % 2 == 1) stepX * 0.5f else 0f
                                var x = -stepX * 0.3f + rowOff
                                while (x < pageW + stepX * 0.35f) {
                                    cs.drawImage(watermarkXObj, x, y, stampW, stampH)
                                    x += stepX
                                }
                                y += stepY
                                row++
                            }
                        }
                        cs.close()
                        currentStream = null
                        currentPage = null
                        slotCursor = 0
                    }

                    try {
                        streamSourceBitmaps(resolvedSources, itemMaxSide) { rawBmp ->
                            ensureActive()
                            if (currentPage == null || slotCursor >= spec.slotsPerPage) {
                                finishCurrentPage()
                                pageNum++
                                val page = PDPage(PDRectangle(spec.pageWidthPt, spec.pageHeightPt))
                                doc.addPage(page)
                                currentPage = page
                                currentStream = PDPageContentStream(doc, page)
                                slotCursor = 0
                            }
                            val slot = spec.slots[slotCursor]
                            slotCursor++
                            processed++
                            onStatusDetail?.invoke("A4 $processed / $totalItems")

                            // Auto-rotate portrait ID card photos to landscape so 85.6×54mm fills cleanly
                            val oriented = if (spec.autoRotatePortraitToLandscape && rawBmp.height > rawBmp.width) {
                                val m = AndroidMatrix().apply { postRotate(90f) }
                                Bitmap.createBitmap(rawBmp, 0, 0, rawBmp.width, rawBmp.height, m, true)
                            } else {
                                rawBmp
                            }
                            val ownsOriented = oriented !== rawBmp
                            try {
                                val xImg = JPEGFactory.createFromImage(doc, oriented, jpegQuality)
                                val scale = min(
                                    slot.width / oriented.width.toFloat(),
                                    slot.height / oriented.height.toFloat()
                                )
                                val drawW = oriented.width * scale
                                val drawH = oriented.height * scale
                                val drawX = slot.left + (slot.width - drawW) * 0.5f
                                val drawY = slot.bottom + (slot.height - drawH) * 0.5f
                                currentStream?.drawImage(xImg, drawX, drawY, drawW, drawH)
                            } finally {
                                if (ownsOriented) oriented.recycle()
                            }
                            onProgress(0.10f + 0.72f * (processed.toFloat() / totalItems))
                        }
                        finishCurrentPage()
                    } finally {
                        runCatching { currentStream?.close() }
                    }

                    ensureActive()
                    doc.save(targetPdf)
                } finally {
                    watermarkStamp?.first?.recycle()
                }
            }

            if (targetFormat == FileFormat.PDF) {
                onProgress(0.97f)
                return@withContext null
            }

            // Export A4 PDF pages as crisp PNG (single page -> PNG, multi-page -> ZIP)
            val pngMaxSide = when (quality) {
                QualityPreset.FAST_COMPRESS -> 1650
                QualityPreset.RECOMMENDED -> 2200
                QualityPreset.LOSSLESS -> 2800
            }
            ParcelFileDescriptor.open(targetPdf, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    val pages = renderer.pageCount.coerceAtLeast(1)
                    if (pages == 1) {
                        val bmp = renderPdfPage(renderer, 0, pngMaxSide)
                        try {
                            outputFile.outputStream().buffered().use { os ->
                                bmp.compress(Bitmap.CompressFormat.PNG, 100, os)
                            }
                        } finally {
                            bmp.recycle()
                        }
                        onProgress(0.97f)
                        return@withContext null
                    } else {
                        ZipOutputStream(BufferedOutputStream(outputFile.outputStream(), 64 * 1024)).use { zos ->
                            zos.setLevel(Deflater.DEFAULT_COMPRESSION)
                            for (p in 0 until pages) {
                                ensureActive()
                                val bmp = renderPdfPage(renderer, p, pngMaxSide)
                                try {
                                    zos.putNextEntry(ZipEntry("a4_page_${p + 1}.png"))
                                    bmp.compress(Bitmap.CompressFormat.PNG, 100, zos)
                                    zos.closeEntry()
                                } finally {
                                    bmp.recycle()
                                }
                                onProgress(0.84f + 0.13f * ((p + 1).toFloat() / pages))
                            }
                            zos.flush()
                        }
                        return@withContext "zip"
                    }
                }
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }

    // --------------------------------------------------------- Internal Helpers

    private suspend fun countTotalVisualPages(sources: List<Pair<File, FileFormat>>): Int {
        var total = 0
        for ((file, fmt) in sources) {
            total += if (fmt == FileFormat.PDF) {
                try {
                    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                        PdfRenderer(pfd).use { it.pageCount }
                    }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (e: SecurityException) {
                    throw ConversionException(ConversionError.PasswordRequired, e)
                } catch (_: Exception) {
                    0
                }
            } else {
                1
            }
        }
        return total
    }

    private suspend fun streamSourceBitmaps(
        sources: List<Pair<File, FileFormat>>,
        maxSidePx: Int,
        onPageBitmap: suspend (Bitmap) -> Unit
    ) {
        for ((file, fmt) in sources) {
            if (fmt == FileFormat.PDF) {
                ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                    PdfRenderer(pfd).use { renderer ->
                        for (i in 0 until renderer.pageCount) {
                            val bmp = renderPdfPage(renderer, i, maxSidePx)
                            try {
                                onPageBitmap(bmp)
                            } finally {
                                bmp.recycle()
                            }
                        }
                    }
                }
            } else {
                val bmp = decodeImageBounded(file, maxSidePx)
                    ?: throw ConversionException(ConversionError.CodecFailure("image decode failed (${file.name})"))
                try {
                    onPageBitmap(bmp)
                } finally {
                    bmp.recycle()
                }
            }
        }
    }

    private fun renderPdfPage(renderer: PdfRenderer, pageIndex: Int, maxSidePx: Int): Bitmap {
        return renderer.openPage(pageIndex).use { page ->
            val pw = page.width.coerceAtLeast(1)
            val ph = page.height.coerceAtLeast(1)
            val scale = maxSidePx.toFloat() / max(pw, ph).toFloat()
            val tw = (pw * scale).roundToInt().coerceAtLeast(64)
            val th = (ph * scale).roundToInt().coerceAtLeast(64)
            val bmp = Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888)
            bmp.eraseColor(Color.WHITE)
            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            bmp
        }
    }

    private fun decodeImageBounded(file: File, maxSidePx: Int): Bitmap? {
        if (!file.exists()) return null
        val decoded = runCatching {
            val source = ImageDecoder.createSource(file)
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val longest = max(info.size.width, info.size.height)
                if (longest > maxSidePx && longest > 0) {
                    val ratio = maxSidePx.toFloat() / longest.toFloat()
                    decoder.setTargetSize(
                        (info.size.width * ratio).roundToInt().coerceAtLeast(1),
                        (info.size.height * ratio).roundToInt().coerceAtLeast(1)
                    )
                }
            }
        }.getOrNull()
        val base = decoded ?: run {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            val longest = max(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
            var sample = 1
            while (longest / sample > maxSidePx * 2) sample *= 2
            val raw = BitmapFactory.decodeFile(
                file.absolutePath,
                BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
            ) ?: return null
            applyExifOrientation(raw, file)
        }
        // Ensure opaque white-flattened ARGB_8888 for clean enhancement / JPEG encoding
        return if (base.config != Bitmap.Config.ARGB_8888 || base.hasAlpha()) {
            val flat = Bitmap.createBitmap(base.width, base.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(flat)
            canvas.drawColor(Color.WHITE)
            canvas.drawBitmap(base, 0f, 0f, null)
            base.recycle()
            flat
        } else {
            base
        }
    }

    private fun applyExifOrientation(bitmap: Bitmap, file: File): Bitmap {
        val orientation = runCatching {
            ExifInterface(file.absolutePath).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        val matrix = AndroidMatrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            else -> return bitmap
        }
        val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (rotated !== bitmap) bitmap.recycle()
        return rotated
    }

    private fun renderDiagonalWatermarkTile(text: String): Triple<Bitmap, Float, Float> {
        val renderScale = 2.0f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            color = Color.rgb(100, 110, 126)
            alpha = 52
            textSize = 18f * renderScale
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val textW = paint.measureText(text).coerceAtLeast(24f)
        val fm = paint.fontMetrics
        val textH = (fm.descent - fm.ascent).coerceAtLeast(18f)
        val rad = Math.toRadians(-30.0)
        val absCos = abs(cos(rad)).toFloat()
        val absSin = abs(sin(rad)).toFloat()
        val pad = 16f * renderScale
        val rotW = textW * absCos + textH * absSin + pad
        val rotH = textW * absSin + textH * absCos + pad
        val fitScale = min(1f, 800f / max(rotW, rotH))
        val bmpW = (rotW * fitScale).roundToInt().coerceIn(32, 800)
        val bmpH = (rotH * fitScale).roundToInt().coerceIn(32, 800)
        val bmp = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.translate(bmpW * 0.5f, bmpH * 0.5f)
        canvas.scale(fitScale, fitScale)
        canvas.rotate(-30f)
        canvas.drawText(text, 0f, -(fm.ascent + fm.descent) * 0.5f, paint)
        return Triple(bmp, rotW / renderScale, rotH / renderScale)
    }

    companion object {
        const val MAX_SCAN_PAGES = 120
        const val MAX_A4_ITEMS = 120
    }
}
