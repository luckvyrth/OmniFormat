package com.omniformat.app.data.engine

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Bounded bitmap decoder guarding against OOM from untrusted or high-resolution inputs.
 */
internal object SafeBitmapDecoder {

    /**
     * Returns the smallest power-of-two sample size >= 1 such that the decoded dimensions
     * satisfy both `width <= maxSidePx`, `height <= maxSidePx`, and
     * `width.toLong() * height.toLong() <= maxPixels`.
     */
    fun computeBoundedSampleSize(
        srcWidth: Int,
        srcHeight: Int,
        maxSidePx: Int = 4096,
        maxPixels: Long = 16_000_000L
    ): Int {
        if (srcWidth <= 0 || srcHeight <= 0) return 1
        val safeMaxSide = maxSidePx.coerceAtLeast(1)
        val safeMaxPixels = maxPixels.coerceAtLeast(1L)
        var sample = 1
        while (true) {
            val scaledW = (srcWidth.toLong() + sample - 1L) / sample
            val scaledH = (srcHeight.toLong() + sample - 1L) / sample
            val sideOk = scaledW <= safeMaxSide && scaledH <= safeMaxSide
            val pixelsOk = scaledW * scaledH <= safeMaxPixels
            if (sideOk && pixelsOk) return sample
            if (sample >= (1 shl 20)) return sample
            sample *= 2
        }
    }

    /** Decodes [file] using a two-pass bounds check and power-of-two downsampling. */
    fun decodeBoundedFile(
        file: File,
        maxSidePx: Int = 4096,
        maxPixels: Long = 16_000_000L,
        preferredConfig: Bitmap.Config = Bitmap.Config.ARGB_8888
    ): Bitmap? {
        if (!file.exists() || !file.isFile) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val sample = computeBoundedSampleSize(bounds.outWidth, bounds.outHeight, maxSidePx, maxPixels)
        return BitmapFactory.decodeFile(
            file.absolutePath,
            BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = preferredConfig
            }
        )
    }

    /** Decodes a slice of [bytes] using a two-pass bounds check and power-of-two downsampling. */
    fun decodeBoundedBytes(
        bytes: ByteArray,
        offset: Int = 0,
        length: Int = bytes.size,
        maxSidePx: Int = 4096,
        maxPixels: Long = 16_000_000L,
        preferredConfig: Bitmap.Config = Bitmap.Config.ARGB_8888
    ): Bitmap? {
        if (bytes.isEmpty() || offset < 0 || length <= 0 || offset > bytes.size - length) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, offset, length, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val sample = computeBoundedSampleSize(bounds.outWidth, bounds.outHeight, maxSidePx, maxPixels)
        return BitmapFactory.decodeByteArray(
            bytes,
            offset,
            length,
            BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = preferredConfig
            }
        )
    }

    /**
     * Decodes [bytes] via [ImageDecoder] (preserving EXIF orientation and allocating in software
     * memory), scaling oversized images proportionally to fit [maxSidePx] and [maxPixels].
     * Falls back to [decodeBoundedBytes] if [ImageDecoder] fails.
     */
    fun decodeBoundedWithImageDecoder(
        bytes: ByteArray,
        maxSidePx: Int = 4096,
        maxPixels: Long = 16_000_000L
    ): Bitmap? {
        if (bytes.isEmpty()) return null
        val safeMaxSide = maxSidePx.coerceAtLeast(1)
        val safeMaxPixels = maxPixels.coerceAtLeast(1L)
        val decoded = runCatching {
            val source = ImageDecoder.createSource(ByteBuffer.wrap(bytes))
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val srcW = info.size.width
                val srcH = info.size.height
                if (srcW > 0 && srcH > 0) {
                    val longest = max(srcW, srcH)
                    var scale = if (longest > safeMaxSide) {
                        safeMaxSide.toDouble() / longest.toDouble()
                    } else {
                        1.0
                    }
                    val totalPixels = srcW.toDouble() * srcH.toDouble()
                    if (totalPixels * scale * scale > safeMaxPixels.toDouble()) {
                        scale = min(scale, sqrt(safeMaxPixels.toDouble() / totalPixels))
                    }
                    if (scale < 1.0) {
                        val targetW = (srcW * scale).roundToInt().coerceIn(1, safeMaxSide)
                        val targetH = (srcH * scale).roundToInt().coerceIn(1, safeMaxSide)
                        decoder.setTargetSize(targetW, targetH)
                    }
                }
            }
        }.getOrNull()
        return decoded ?: decodeBoundedBytes(
            bytes = bytes,
            maxSidePx = safeMaxSide,
            maxPixels = safeMaxPixels
        )
    }
}
