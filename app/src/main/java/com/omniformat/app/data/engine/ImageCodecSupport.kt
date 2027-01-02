package com.omniformat.app.data.engine

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.omniformat.app.domain.model.ConversionError
import com.omniformat.app.domain.model.ConversionException
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.OutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure-Kotlin / Android-framework codecs for raster formats not natively written by
 * [Bitmap.compress] (`BMP`, `ICO`) or decoded by [android.graphics.ImageDecoder] (`ICO`, `PSD`).
 */
internal object ImageCodecSupport {

    fun writeBmp(bitmap: Bitmap, out: OutputStream) {
        val buffered = if (out is java.io.BufferedOutputStream) out else java.io.BufferedOutputStream(out, 64 * 1024)
        val width = bitmap.width
        val height = bitmap.height
        val hasAlpha = bitmap.hasAlpha()
        val bytesPerPixel = if (hasAlpha) 4 else 3
        val rowDataBytes = width * bytesPerPixel
        val rowStride = (rowDataBytes + 3) and 3.inv()
        val padding = rowStride - rowDataBytes
        val pixelDataSize = rowStride * height
        // Use BITMAPV4HEADER (108 bytes) with BI_BITFIELDS (3) for 32-bit alpha BMP so decoders honor the alpha channel.
        val dibHeaderSize = if (hasAlpha) 108 else 40
        val headerSize = 14 + dibHeaderSize
        val fileSize = headerSize + pixelDataSize

        val header = ByteArray(headerSize)
        header[0] = 'B'.code.toByte()
        header[1] = 'M'.code.toByte()
        writeLeInt(header, 2, fileSize)
        writeLeInt(header, 10, headerSize)
        writeLeInt(header, 14, dibHeaderSize)
        writeLeInt(header, 18, width)
        writeLeInt(header, 22, height) // positive -> bottom-up DIB
        writeLeShort(header, 26, 1) // planes
        writeLeShort(header, 28, bytesPerPixel * 8)
        writeLeInt(header, 30, if (hasAlpha) 3 else 0) // BI_BITFIELDS vs BI_RGB
        writeLeInt(header, 34, pixelDataSize)
        if (hasAlpha) {
            writeLeInt(header, 54, 0x00FF_0000) // R mask
            writeLeInt(header, 58, 0x0000_FF00) // G mask
            writeLeInt(header, 62, 0x0000_00FF) // B mask
            writeLeInt(header, 66, 0xFF00_0000.toInt()) // A mask
            // LCS_sRGB ("BGRs")
            header[70] = 'B'.code.toByte()
            header[71] = 'G'.code.toByte()
            header[72] = 'R'.code.toByte()
            header[73] = 's'.code.toByte()
        }
        buffered.write(header)

        // Stream row-by-row (bottom-up) so peak temporary memory stays O(width).
        val pixels = IntArray(width)
        val rowBytes = ByteArray(rowStride)
        for (y in height - 1 downTo 0) {
            bitmap.getPixels(pixels, 0, width, 0, y, width, 1)
            var outIdx = 0
            for (x in 0 until width) {
                val argb = pixels[x]
                rowBytes[outIdx++] = (argb and 0xFF).toByte() // B
                rowBytes[outIdx++] = ((argb ushr 8) and 0xFF).toByte() // G
                rowBytes[outIdx++] = ((argb ushr 16) and 0xFF).toByte() // R
                if (hasAlpha) {
                    rowBytes[outIdx++] = ((argb ushr 24) and 0xFF).toByte() // A
                }
            }
            for (p in 0 until padding) {
                rowBytes[outIdx++] = 0
            }
            buffered.write(rowBytes)
        }
        buffered.flush()
    }

    fun writeIco(bitmap: Bitmap, out: OutputStream, multiSize: Boolean = true) {
        val longest = max(bitmap.width, bitmap.height).coerceAtLeast(1)
        val sizes: List<Int> = if (multiSize) {
            val standard = listOf(16, 32, 48, 256).filter { it <= max(longest, 32) }
            val capNatural = min(longest, 256)
            (standard + capNatural).distinct().sorted()
        } else {
            listOf(min(longest, 256))
        }

        val entries = ArrayList<Triple<Int, Int, ByteArray>>(sizes.size)
        for (targetSide in sizes) {
            val scale = targetSide.toFloat() / longest.toFloat()
            val drawW = (bitmap.width * scale).roundToInt().coerceIn(1, targetSide)
            val drawH = (bitmap.height * scale).roundToInt().coerceIn(1, targetSide)
            val frameBmp = if (multiSize && drawW != drawH) {
                // Center non-square artwork inside a clean transparent square icon slot
                val sq = Bitmap.createBitmap(targetSide, targetSide, Bitmap.Config.ARGB_8888)
                val canvas = android.graphics.Canvas(sq)
                val scaled = Bitmap.createScaledBitmap(bitmap, drawW, drawH, true)
                try {
                    val left = (targetSide - drawW) / 2f
                    val top = (targetSide - drawH) / 2f
                    canvas.drawBitmap(scaled, left, top, null)
                } finally {
                    if (scaled !== bitmap) scaled.recycle()
                }
                sq
            } else if (bitmap.width == drawW && bitmap.height == drawH) {
                bitmap
            } else {
                Bitmap.createScaledBitmap(bitmap, drawW, drawH, true)
            }

            try {
                val pngStream = ByteArrayOutputStream(16 * 1024)
                if (!frameBmp.compress(Bitmap.CompressFormat.PNG, 100, pngStream)) {
                    throw ConversionException(ConversionError.CodecFailure("ICO PNG encode failed"))
                }
                entries += Triple(frameBmp.width, frameBmp.height, pngStream.toByteArray())
            } finally {
                if (frameBmp !== bitmap) frameBmp.recycle()
            }
        }

        val count = entries.size
        val headerSize = 6 + count * 16
        val header = ByteArray(headerSize)
        // ICONDIR (6 bytes): reserved=0, type=1 (icon), count=N
        writeLeShort(header, 2, 1)
        writeLeShort(header, 4, count)

        var dataOffset = headerSize
        entries.forEachIndexed { idx, (w, h, pngBytes) ->
            val off = 6 + idx * 16
            header[off] = if (w >= 256) 0 else w.toByte()
            header[off + 1] = if (h >= 256) 0 else h.toByte()
            writeLeShort(header, off + 4, 1) // color planes
            writeLeShort(header, off + 6, 32) // bpp
            writeLeInt(header, off + 8, pngBytes.size)
            writeLeInt(header, off + 12, dataOffset)
            dataOffset += pngBytes.size
        }

        out.write(header)
        for ((_, _, pngBytes) in entries) {
            out.write(pngBytes)
        }
    }

    fun decodeIco(file: File, maxSide: Int): Bitmap? = runCatching {
        if (file.length() > MAX_ICO_BYTES) return null
        val bytes = file.readBytes()
        if (bytes.size < 22) return null
        val type = readLeU16(bytes, 2)
        val count = readLeU16(bytes, 4)
        if ((type != 1 && type != 2) || count !in 1..64) return null

        var bestOffset = -1
        var bestSize = -1
        var bestArea = -1
        var bestBpp = -1
        for (i in 0 until count) {
            val entryOffset = 6 + i * 16
            if (entryOffset + 16 > bytes.size) break
            val w = (bytes[entryOffset].toInt() and 0xFF).let { if (it == 0) 256 else it }
            val h = (bytes[entryOffset + 1].toInt() and 0xFF).let { if (it == 0) 256 else it }
            val bpp = readLeU16(bytes, entryOffset + 6)
            val dataSize = readLeI32(bytes, entryOffset + 8)
            val dataOffset = readLeI32(bytes, entryOffset + 12)
            if (dataSize > 8 && dataOffset >= 6 + count * 16 &&
                dataOffset.toLong() + dataSize.toLong() <= bytes.size.toLong()
            ) {
                val area = w * h
                if (area > bestArea || (area == bestArea && bpp > bestBpp)) {
                    bestArea = area
                    bestBpp = bpp
                    bestOffset = dataOffset
                    bestSize = dataSize
                }
            }
        }
        if (bestOffset < 0 || bestSize <= 0) return null

        val isPng = bestSize >= 8 &&
            bytes[bestOffset] == 0x89.toByte() && bytes[bestOffset + 1] == 0x50.toByte() &&
            bytes[bestOffset + 2] == 0x4E.toByte() && bytes[bestOffset + 3] == 0x47.toByte()

        var andMaskBytes: ByteArray? = null
        var andMaskWidth = 0
        var andMaskHeight = 0

        val imageBytes = if (isPng) {
            bytes.copyOfRange(bestOffset, bestOffset + bestSize)
        } else {
            // Classic DIB payload in ICO omits the 14-byte BMP file header and doubles biHeight (XOR+AND).
            if (bestSize < 40) return null
            val dib = bytes.copyOfRange(bestOffset, bestOffset + bestSize)
            val dibHeaderSize = readLeI32(dib, 0)
            if (dibHeaderSize != 40) return null
            val dibWidth = readLeI32(dib, 4)
            val combinedHeight = readLeI32(dib, 8)
            val actualHeight = if (combinedHeight > 1) combinedHeight / 2 else combinedHeight
            if (combinedHeight > 1) {
                writeLeInt(dib, 8, actualHeight)
            }
            val bpp = readLeU16(dib, 14)
            val clrUsed = readLeI32(dib, 32)
            val paletteEntries = when {
                bpp in 1..8 -> if (clrUsed > 0) clrUsed else (1 shl bpp)
                else -> 0
            }
            val paletteBytes = paletteEntries * 4
            if (bpp in 1..24 && dibWidth > 0 && actualHeight > 0) {
                val xorRowStride = ((dibWidth * bpp + 31) / 32) * 4
                val andRowStride = ((dibWidth + 31) / 32) * 4
                val andOffset = dibHeaderSize + paletteBytes + xorRowStride * actualHeight
                val andLen = andRowStride * actualHeight
                if (andOffset >= 0 && andOffset + andLen <= dib.size) {
                    andMaskBytes = dib.copyOfRange(andOffset, andOffset + andLen)
                    andMaskWidth = dibWidth
                    andMaskHeight = actualHeight
                }
            }
            ByteArray(14 + dib.size).also { bmp ->
                bmp[0] = 'B'.code.toByte()
                bmp[1] = 'M'.code.toByte()
                writeLeInt(bmp, 2, bmp.size)
                writeLeInt(bmp, 10, 14 + dibHeaderSize + paletteBytes)
                System.arraycopy(dib, 0, bmp, 14, dib.size)
            }
        }

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size, bounds)
        val opts = BitmapFactory.Options().apply {
            inSampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, maxSide)
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inMutable = andMaskBytes != null
        }
        val decoded = BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size, opts) ?: return null
        if (andMaskBytes != null && andMaskWidth == decoded.width && andMaskHeight == decoded.height) {
            val mutable = if (decoded.isMutable) decoded else decoded.copy(Bitmap.Config.ARGB_8888, true).also {
                decoded.recycle()
            }
            mutable.setHasAlpha(true)
            val andRowStride = ((andMaskWidth + 31) / 32) * 4
            val rowPixels = IntArray(andMaskWidth)
            for (y in 0 until andMaskHeight) {
                mutable.getPixels(rowPixels, 0, andMaskWidth, 0, y, andMaskWidth, 1)
                val maskRowBase = (andMaskHeight - 1 - y) * andRowStride
                for (x in 0 until andMaskWidth) {
                    val maskByte = andMaskBytes[maskRowBase + (x ushr 3)].toInt() and 0xFF
                    val transparentBit = (maskByte ushr (7 - (x and 7))) and 1
                    if (transparentBit == 1) {
                        rowPixels[x] = rowPixels[x] and 0x00FF_FFFF
                    }
                }
                mutable.setPixels(rowPixels, 0, andMaskWidth, 0, y, andMaskWidth, 1)
            }
            return mutable
        }
        decoded
    }.getOrNull()

    /**
     * Decodes standard 8-bit Grayscale/RGB/RGBA flattened PSD Section-5 composite image data
     * (`RAW=0` and `PackBits RLE=1`) while downsampling large canvases to keep memory bounded.
     * Returns null for PSB or ZIP-compressed PSDs so callers can delegate to FFmpeg.
     */
    fun decodePsdComposite(file: File, maxSide: Int): Bitmap? = runCatching {
        DataInputStream(BufferedInputStream(file.inputStream(), 32 * 1024)).use { input ->
            val sig = ByteArray(4)
            input.readFully(sig)
            if (String(sig, Charsets.US_ASCII) != "8BPS") return null
            val version = input.readUnsignedShort()
            if (version != 1) return null
            skipFully(input, 6) // reserved

            val channels = input.readUnsignedShort()
            val height = input.readInt()
            val width = input.readInt()
            val depth = input.readUnsignedShort()
            val colorMode = input.readUnsignedShort()

            if (width !in 1..16384 || height !in 1..16384 || depth != 8) return null
            if (colorMode != 1 && colorMode != 3) return null // 1=Grayscale, 3=RGB
            val minChannels = if (colorMode == 1) 1 else 3
            if (channels < minChannels || channels > 8) return null

            // Section 2..4: ColorModeData, ImageResources, LayerAndMaskInfo
            repeat(3) {
                val sectionLen = input.readInt().toLong() and 0xFFFF_FFFFL
                skipFully(input, sectionLen)
            }

            val compression = input.readUnsignedShort()
            if (compression != 0 && compression != 1) return null

            val totalScanlines = channels * height
            val maxEncodedRowBytes = width * 2 + 1024
            val rleCounts = if (compression == 1) {
                IntArray(totalScanlines) {
                    val len = input.readUnsignedShort()
                    if (len > maxEncodedRowBytes) return null
                    len
                }
            } else {
                null
            }

            val safeMax = maxSide.coerceAtLeast(1)
            val longest = max(width, height)
            val step = max(1, (longest + safeMax - 1) / safeMax)
            val outW = ((width + step - 1) / step).coerceAtLeast(1)
            val outH = ((height + step - 1) / step).coerceAtLeast(1)
            val argb = IntArray(outW * outH)
            val rowBuf = ByteArray(width)
            var packedScratch = ByteArray(if (compression == 1) min(maxEncodedRowBytes, 4096) else 0)
            val useChannels = min(channels, if (colorMode == 3) 4 else 2)

            for (ch in 0 until channels) {
                for (y in 0 until height) {
                    if (compression == 0) {
                        input.readFully(rowBuf)
                    } else {
                        val encLen = rleCounts!![ch * height + y]
                        if (packedScratch.size < encLen) {
                            packedScratch = ByteArray(encLen)
                        }
                        readPackBitsRow(input, encLen, packedScratch, rowBuf)
                    }
                    if (ch >= useChannels || y % step != 0) continue
                    val outY = y / step
                    val rowOffset = outY * outW
                    for (outX in 0 until outW) {
                        val srcX = min(outX * step, width - 1)
                        val v = rowBuf[srcX].toInt() and 0xFF
                        val cur = argb[rowOffset + outX]
                        argb[rowOffset + outX] = if (colorMode == 1) {
                            when (ch) {
                                0 -> (0xFF shl 24) or (v shl 16) or (v shl 8) or v
                                1 -> (cur and 0x00FF_FFFF) or (v shl 24)
                                else -> cur
                            }
                        } else {
                            when (ch) {
                                0 -> (0xFF shl 24) or (v shl 16)
                                1 -> cur or (v shl 8)
                                2 -> cur or v
                                3 -> (cur and 0x00FF_FFFF) or (v shl 24)
                                else -> cur
                            }
                        }
                    }
                }
            }
            Bitmap.createBitmap(argb, outW, outH, Bitmap.Config.ARGB_8888)
        }
    }.getOrNull()

    private fun readPackBitsRow(
        input: DataInputStream,
        encodedLen: Int,
        packed: ByteArray,
        dst: ByteArray
    ) {
        input.readFully(packed, 0, encodedLen)
        var srcPos = 0
        var dstPos = 0
        while (srcPos < encodedLen && dstPos < dst.size) {
            val header = packed[srcPos++].toInt() // signed byte -128..127
            when {
                header in 0..127 -> {
                    val count = min(header + 1, min(encodedLen - srcPos, dst.size - dstPos))
                    System.arraycopy(packed, srcPos, dst, dstPos, count)
                    srcPos += count
                    dstPos += count
                }
                header in -127..-1 -> {
                    if (srcPos >= encodedLen) break
                    val repeat = min(1 - header, dst.size - dstPos)
                    val value = packed[srcPos++]
                    for (k in 0 until repeat) dst[dstPos++] = value
                }
                else -> Unit // -128: no-op
            }
        }
    }

    private fun skipFully(input: DataInputStream, byteCount: Long) {
        var remaining = byteCount
        while (remaining > 0L) {
            val skipped = input.skip(remaining)
            if (skipped > 0L) {
                remaining -= skipped
            } else {
                if (input.read() < 0) throw EOFException("Unexpected EOF while skipping $remaining bytes")
                remaining--
            }
        }
    }

    private fun calculateInSampleSize(width: Int, height: Int, maxSide: Int): Int {
        var inSampleSize = 1
        var longest = max(width, height)
        while (longest / 2 >= maxSide) {
            inSampleSize *= 2
            longest /= 2
        }
        return inSampleSize
    }

    private const val MAX_ICO_BYTES = 16L * 1024L * 1024L

    private fun readLeU16(buf: ByteArray, offset: Int): Int =
        (buf[offset].toInt() and 0xFF) or ((buf[offset + 1].toInt() and 0xFF) shl 8)

    private fun readLeI32(buf: ByteArray, offset: Int): Int =
        (buf[offset].toInt() and 0xFF) or
            ((buf[offset + 1].toInt() and 0xFF) shl 8) or
            ((buf[offset + 2].toInt() and 0xFF) shl 16) or
            ((buf[offset + 3].toInt() and 0xFF) shl 24)

    private fun writeLeShort(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = (value and 0xFF).toByte()
        buf[offset + 1] = ((value ushr 8) and 0xFF).toByte()
    }

    private fun writeLeInt(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = (value and 0xFF).toByte()
        buf[offset + 1] = ((value ushr 8) and 0xFF).toByte()
        buf[offset + 2] = ((value ushr 16) and 0xFF).toByte()
        buf[offset + 3] = ((value ushr 24) and 0xFF).toByte()
    }
}
