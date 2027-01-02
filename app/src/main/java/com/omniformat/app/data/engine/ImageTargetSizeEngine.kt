package com.omniformat.app.data.engine

import android.graphics.Bitmap
import android.os.Build
import com.omniformat.app.domain.model.ConversionError
import com.omniformat.app.domain.model.ConversionException
import com.omniformat.app.domain.model.FileFormat
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Pure offline image target-size compressor (KB budget) for lossy formats (JPG / WebP / HEIC).
 *
 * Uses a strictly bounded 2-phase strategy so it never infinite-loops and never emits 0-byte files:
 *  - Phase 1: Binary search encode quality in [18..94] at current pixel dimensions (<= 7 probes).
 *  - Phase 2: If even low quality exceeds the target KB budget, progressively downscales dimensions
 *    using area-ratio estimation (up to 6 bounded passes, min side >= 64px) and refines quality.
 */
object ImageTargetSizeEngine {

    const val MIN_TARGET_KB = 10
    const val MAX_TARGET_KB = 20_480
    private const val MIN_DIMENSION_PX = 64
    private const val MAX_QUALITY_PROBES = 7
    private const val MAX_SCALE_PASSES = 6

    fun supportsTargetSizeKb(format: FileFormat?): Boolean =
        format == FileFormat.JPG || format == FileFormat.WEBP || format == FileFormat.HEIC

    /**
     * Pure helper: computes the next linear scale factor in [0.45f, 0.85f] from the observed
     * byte overrun ratio, so large high-entropy photos converge within 2-4 scale iterations.
     */
    internal fun computeNextScaleFactor(currentBytes: Long, targetBytes: Long): Float {
        if (currentBytes <= 0L || targetBytes <= 0L) return 0.72f
        val areaRatio = targetBytes.toDouble() / currentBytes.toDouble()
        val linear = sqrt(areaRatio.coerceIn(0.05, 0.95)).toFloat() * 0.90f
        return linear.coerceIn(0.45f, 0.85f)
    }

    suspend fun compressToTargetKb(
        bitmap: Bitmap,
        targetFormat: FileFormat,
        targetSizeKb: Int,
        outputFile: File,
        onProgress: (Float) -> Unit = {}
    ) {
        if (!supportsTargetSizeKb(targetFormat)) {
            throw ConversionException(ConversionError.UnsupportedConversion(targetLabel = targetFormat.label))
        }
        val targetBytes = targetSizeKb.coerceIn(MIN_TARGET_KB, MAX_TARGET_KB).toLong() * 1024L
        var bestUnderBytes: ByteArray? = null
        var smallestEverBytes: ByteArray? = null

        fun recordCandidate(bytes: ByteArray) {
            if (bytes.isEmpty()) return
            if (smallestEverBytes == null || bytes.size < smallestEverBytes!!.size) {
                smallestEverBytes = bytes
            }
            if (bytes.size <= targetBytes) {
                if (bestUnderBytes == null || bytes.size > bestUnderBytes!!.size) {
                    bestUnderBytes = bytes
                }
            }
        }

        // Phase 1: Binary search quality on original edited dimensions
        currentCoroutineContext().ensureActive()
        val highBytes = encodeCandidate(bitmap, targetFormat, 94, outputFile)
        recordCandidate(highBytes)
        if (highBytes.size <= targetBytes) {
            writeBytesAtomically(highBytes, outputFile)
            onProgress(0.92f)
            return
        }

        currentCoroutineContext().ensureActive()
        val lowQuality = 22
        val lowBytes = encodeCandidate(bitmap, targetFormat, lowQuality, outputFile)
        recordCandidate(lowBytes)

        if (lowBytes.size <= targetBytes) {
            var lo = lowQuality
            var hi = 94
            var bestAtFullRes = lowBytes
            for (step in 0 until MAX_QUALITY_PROBES) {
                currentCoroutineContext().ensureActive()
                if (hi - lo <= 3) break
                val mid = (lo + hi) / 2
                val probe = encodeCandidate(bitmap, targetFormat, mid, outputFile)
                recordCandidate(probe)
                if (probe.size <= targetBytes) {
                    bestAtFullRes = probe
                    lo = mid
                } else {
                    hi = mid - 1
                }
                onProgress(0.68f + 0.22f * ((step + 1).toFloat() / MAX_QUALITY_PROBES))
            }
            writeBytesAtomically(bestAtFullRes, outputFile)
            onProgress(0.92f)
            return
        }

        // Phase 2: Bounded progressive downscaling with quality refinement
        var currentBitmap: Bitmap = bitmap
        var lastBytesCount = lowBytes.size.toLong()
        var currentScale = 1.0f

        try {
            for (pass in 0 until MAX_SCALE_PASSES) {
                currentCoroutineContext().ensureActive()
                val stepFactor = computeNextScaleFactor(lastBytesCount, targetBytes)
                currentScale *= stepFactor
                val nextW = (bitmap.width * currentScale).roundToInt().coerceAtLeast(MIN_DIMENSION_PX)
                val nextH = (bitmap.height * currentScale).roundToInt().coerceAtLeast(MIN_DIMENSION_PX)
                if (nextW >= currentBitmap.width && nextH >= currentBitmap.height) {
                    break
                }
                val scaled = Bitmap.createScaledBitmap(bitmap, nextW, nextH, true)
                if (currentBitmap !== bitmap && !currentBitmap.isRecycled) {
                    currentBitmap.recycle()
                }
                currentBitmap = scaled

                // Probe mid-high quality first, then low quality
                val probeMid = encodeCandidate(currentBitmap, targetFormat, 78, outputFile)
                recordCandidate(probeMid)
                if (probeMid.size <= targetBytes) {
                    // Refine upwards between [78..94] to maximize clarity within budget
                    var lo = 78
                    var hi = 94
                    var best = probeMid
                    repeat(4) {
                        currentCoroutineContext().ensureActive()
                        if (hi - lo <= 3) return@repeat
                        val mid = (lo + hi) / 2
                        val p = encodeCandidate(currentBitmap, targetFormat, mid, outputFile)
                        recordCandidate(p)
                        if (p.size <= targetBytes) {
                            best = p
                            lo = mid
                        } else {
                            hi = mid - 1
                        }
                    }
                    writeBytesAtomically(best, outputFile)
                    onProgress(0.92f)
                    return
                }

                val probeLow = encodeCandidate(currentBitmap, targetFormat, 26, outputFile)
                recordCandidate(probeLow)
                if (probeLow.size <= targetBytes) {
                    var lo = 26
                    var hi = 77
                    var best = probeLow
                    repeat(5) {
                        currentCoroutineContext().ensureActive()
                        if (hi - lo <= 3) return@repeat
                        val mid = (lo + hi) / 2
                        val p = encodeCandidate(currentBitmap, targetFormat, mid, outputFile)
                        recordCandidate(p)
                        if (p.size <= targetBytes) {
                            best = p
                            lo = mid
                        } else {
                            hi = mid - 1
                        }
                    }
                    writeBytesAtomically(best, outputFile)
                    onProgress(0.92f)
                    return
                }

                lastBytesCount = probeLow.size.toLong()
                onProgress(0.70f + 0.20f * ((pass + 1).toFloat() / MAX_SCALE_PASSES))

                if (max(nextW, nextH) <= MIN_DIMENSION_PX) {
                    break
                }
            }
        } finally {
            if (currentBitmap !== bitmap && !currentBitmap.isRecycled) {
                currentBitmap.recycle()
            }
        }

        // Fallback: write best candidate under budget, or smallest valid encoded candidate
        val winner = bestUnderBytes ?: smallestEverBytes
            ?: encodeCandidate(bitmap, targetFormat, 20, outputFile)
        writeBytesAtomically(winner, outputFile)
        onProgress(0.92f)
    }

    private fun encodeCandidate(
        bitmap: Bitmap,
        targetFormat: FileFormat,
        quality: Int,
        scratchParentRef: File
    ): ByteArray {
        val q = quality.coerceIn(10, 96)
        if (targetFormat == FileFormat.HEIC) {
            val tmp = File(
                scratchParentRef.parentFile ?: File("."),
                "heic_probe_${System.nanoTime()}.heic"
            )
            val evenW = (bitmap.width and 1.inv()).coerceAtLeast(2)
            val evenH = (bitmap.height and 1.inv()).coerceAtLeast(2)
            val prepared = if (evenW != bitmap.width || evenH != bitmap.height) {
                Bitmap.createScaledBitmap(bitmap, evenW, evenH, true)
            } else {
                bitmap
            }
            return try {
                androidx.heifwriter.HeifWriter.Builder(
                    tmp.absolutePath,
                    prepared.width,
                    prepared.height,
                    androidx.heifwriter.HeifWriter.INPUT_MODE_BITMAP
                )
                    .setQuality(q)
                    .setMaxImages(1)
                    .build()
                    .use { writer ->
                        writer.start()
                        writer.addBitmap(prepared)
                        writer.stop(15_000L)
                    }
                if (tmp.exists() && tmp.length() > 32L) tmp.readBytes() else ByteArray(0)
            } finally {
                if (prepared !== bitmap && !prepared.isRecycled) prepared.recycle()
                tmp.delete()
            }
        }
        val baos = ByteArrayOutputStream(64 * 1024)
        val format = when (targetFormat) {
            FileFormat.JPG -> Bitmap.CompressFormat.JPEG
            FileFormat.WEBP -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Bitmap.CompressFormat.WEBP_LOSSY
            } else {
                @Suppress("DEPRECATION")
                Bitmap.CompressFormat.WEBP
            }
            else -> Bitmap.CompressFormat.JPEG
        }
        bitmap.compress(format, q, baos)
        return baos.toByteArray()
    }

    private fun writeBytesAtomically(bytes: ByteArray, outputFile: File) {
        outputFile.outputStream().use { out ->
            out.write(bytes)
            out.flush()
        }
    }
}
