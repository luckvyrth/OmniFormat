package com.omniformat.app.data.engine

import android.graphics.Bitmap
import android.os.Build
import com.arthenica.ffmpegkit.ReturnCode
import com.omniformat.app.domain.model.ConversionError
import com.omniformat.app.domain.model.ConversionException
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.QualityPreset
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure offline Animated WebP muxer (`RIFF` / `WEBP` / `VP8X` / `ANIM` / `ANMF`) built on top of
 * Android's native `libwebp` frame encoder (`Bitmap.compress`), removing any dependency on
 * `libwebp_anim` inside FFmpegKit while producing 100% spec-compliant animated WebP files from
 * `GIF`, `APNG`, and any video format (`MP4`, `MKV`, `MOV`, `WebM`, `OGV`, `VOB`, etc.).
 */
internal object AnimatedWebpEncoder {

    private const val MAX_ANIMATED_FRAMES = 180

    data class EncodedWebpFrame(
        val webpBytes: ByteArray,
        val width: Int,
        val height: Int,
        val durationMs: Int,
        val hasAlpha: Boolean
    )

    suspend fun convertToAnimatedWebp(
        sourceFile: File,
        sourceFormat: FileFormat,
        quality: QualityPreset,
        outputFile: File,
        fpsOverride: Int = 0,
        maxSideOverride: Int = 0,
        onProgress: (Float) -> Unit
    ) = withContext(Dispatchers.IO) {
        onProgress(0.08f)
        val isAnimatedImage = sourceFormat == FileFormat.GIF || sourceFormat == FileFormat.APNG
        val targetFps = if (fpsOverride > 0) {
            fpsOverride.coerceIn(5, 24)
        } else {
            when (quality) {
                QualityPreset.FAST_COMPRESS -> 10
                QualityPreset.RECOMMENDED -> 12
                QualityPreset.LOSSLESS -> 15
            }
        }
        val maxSide = if (maxSideOverride > 0) {
            maxSideOverride.coerceIn(240, 1080)
        } else {
            when (quality) {
                QualityPreset.FAST_COMPRESS -> 360
                QualityPreset.RECOMMENDED -> 480
                QualityPreset.LOSSLESS -> 640
            }
        }
        val webpQuality = when (quality) {
            QualityPreset.FAST_COMPRESS -> 70
            QualityPreset.RECOMMENDED -> 82
            QualityPreset.LOSSLESS -> 92
        }

        val tempDir = File(outputFile.parentFile ?: sourceFile.parentFile, "anim_webp_${System.nanoTime()}").apply {
            mkdirs()
        }
        try {
            val probedDurationsMs = if (isAnimatedImage) probeFrameDurationsMs(sourceFile) else emptyList()
            val framePattern = File(tempDir, "frame_%04d.png").absolutePath
            val scaleFilter = "scale='if(gte(iw,ih),min($maxSide,iw),-1)':'if(gte(iw,ih),-1,min($maxSide,ih))':flags=lanczos"
            val args = if (isAnimatedImage) {
                arrayOf(
                    "-hide_banner", "-y",
                    "-i", sourceFile.absolutePath,
                    "-vf", "$scaleFilter,format=rgba",
                    "-vsync", "0",
                    "-frames:v", MAX_ANIMATED_FRAMES.toString(),
                    framePattern
                )
            } else {
                arrayOf(
                    "-hide_banner", "-y",
                    "-i", sourceFile.absolutePath,
                    "-map", "0:v:0", "-an", "-sn",
                    "-vf", "fps=$targetFps,$scaleFilter,format=rgba",
                    "-frames:v", MAX_ANIMATED_FRAMES.toString(),
                    framePattern
                )
            }

            val session = FfmpegExecutionSupport.executeAsync(args)
            FfmpegExecutionSupport.throwIfCancelled(session.returnCode, outputFile)
            if (!ReturnCode.isSuccess(session.returnCode)) {
                FfmpegExecutionSupport.throwCodecFailure(session)
            }
            onProgress(0.45f)

            val pngFiles = tempDir.listFiles { f -> f.isFile && f.name.endsWith(".png") }
                ?.sortedBy { it.name }
                .orEmpty()
            if (pngFiles.isEmpty()) {
                throw ConversionException(ConversionError.CodecFailure("no animation frames decoded"))
            }

            val defaultDelayMs = (1000.0 / targetFps).roundToInt().coerceIn(20, 1000)
            val encodedFrames = ArrayList<EncodedWebpFrame>(pngFiles.size)
            var canvasW = 0
            var canvasH = 0
            var anyAlpha = false

            pngFiles.forEachIndexed { idx, frameFile ->
                currentCoroutineContext().ensureActive()
                val bmp = SafeBitmapDecoder.decodeBoundedFile(frameFile, maxSidePx = 2048)
                    ?: throw ConversionException(ConversionError.CodecFailure("frame decode failed (${frameFile.name})"))
                try {
                    if (canvasW == 0) {
                        canvasW = bmp.width
                        canvasH = bmp.height
                    }
                    val frameHasAlpha = bmp.hasAlpha() && hasTransparentPixel(bmp)
                    if (frameHasAlpha) anyAlpha = true

                    val baos = ByteArrayOutputStream(16 * 1024)
                    val compressFmt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        if (quality == QualityPreset.LOSSLESS && isAnimatedImage) {
                            Bitmap.CompressFormat.WEBP_LOSSLESS
                        } else {
                            Bitmap.CompressFormat.WEBP_LOSSY
                        }
                    } else {
                        @Suppress("DEPRECATION")
                        Bitmap.CompressFormat.WEBP
                    }
                    if (!bmp.compress(compressFmt, webpQuality, baos)) {
                        throw ConversionException(ConversionError.CodecFailure("WebP frame encode failed"))
                    }
                    val delayMs = probedDurationsMs.getOrNull(idx)?.coerceIn(20, 5000) ?: defaultDelayMs
                    encodedFrames += EncodedWebpFrame(
                        webpBytes = baos.toByteArray(),
                        width = bmp.width,
                        height = bmp.height,
                        durationMs = delayMs,
                        hasAlpha = frameHasAlpha
                    )
                } finally {
                    bmp.recycle()
                }
                onProgress(0.45f + 0.43f * ((idx + 1).toFloat() / pngFiles.size))
            }

            if (encodedFrames.size == 1) {
                outputFile.writeBytes(encodedFrames.first().webpBytes)
            } else {
                BufferedOutputStream(outputFile.outputStream(), 64 * 1024).use { out ->
                    muxAnimatedWebp(encodedFrames, canvasW, canvasH, anyAlpha, out)
                    out.flush()
                }
            }
            onProgress(0.96f)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    /**
     * Pure-Kotlin RIFF/WEBP animated container muxer (`VP8X` + `ANIM` + `N * ANMF`).
     * Extracts raw `ALPH` / `VP8 ` / `VP8L` bitstream chunks from each single-frame WebP so
     * nested `VP8X` headers are never embedded illegally inside `ANMF` payloads.
     */
    internal fun muxAnimatedWebp(
        frames: List<EncodedWebpFrame>,
        canvasWidth: Int,
        canvasHeight: Int,
        hasAlpha: Boolean,
        out: OutputStream
    ) {
        if (frames.isEmpty()) {
            throw ConversionException(ConversionError.NotEnoughInputs)
        }
        val w = canvasWidth.coerceIn(1, 16_777_215)
        val h = canvasHeight.coerceIn(1, 16_777_215)

        val anmfChunks = frames.map { frame ->
            val payload = extractAnmfBitstreamPayload(frame.webpBytes)
            if (payload.isEmpty()) {
                throw ConversionException(ConversionError.CorruptedFile)
            }
            buildAnmfChunk(
                width = min(frame.width, w).coerceAtLeast(1),
                height = min(frame.height, h).coerceAtLeast(1),
                durationMs = frame.durationMs.coerceIn(10, 16_777_215),
                bitstreamPayload = payload
            )
        }

        // VP8X (18 bytes) + ANIM (14 bytes) + ANMF chunks
        val vp8xChunk = buildVp8xChunk(w, h, hasAlpha)
        val animChunk = buildAnimChunk(bgBgra = 0, loopCount = 0)
        val riffPayloadSize = 4 + vp8xChunk.size + animChunk.size + anmfChunks.sumOf { it.size }

        val riffHeader = ByteArray(12)
        riffHeader[0] = 'R'.code.toByte()
        riffHeader[1] = 'I'.code.toByte()
        riffHeader[2] = 'F'.code.toByte()
        riffHeader[3] = 'F'.code.toByte()
        writeLe32(riffHeader, 4, riffPayloadSize)
        riffHeader[8] = 'W'.code.toByte()
        riffHeader[9] = 'E'.code.toByte()
        riffHeader[10] = 'B'.code.toByte()
        riffHeader[11] = 'P'.code.toByte()

        out.write(riffHeader)
        out.write(vp8xChunk)
        out.write(animChunk)
        for (chunk in anmfChunks) {
            out.write(chunk)
        }
    }

    /**
     * Parses a standard RIFF WEBP single-frame file and extracts ONLY the chunks valid inside an
     * `ANMF` frame (`ALPH`, `VP8 `, `VP8L`), preserving each subchunk's even-byte padding.
     */
    internal fun extractAnmfBitstreamPayload(singleWebp: ByteArray): ByteArray {
        if (singleWebp.size < 20) return ByteArray(0)
        if (singleWebp[0] != 'R'.code.toByte() || singleWebp[1] != 'I'.code.toByte() ||
            singleWebp[2] != 'F'.code.toByte() || singleWebp[3] != 'F'.code.toByte() ||
            singleWebp[8] != 'W'.code.toByte() || singleWebp[9] != 'E'.code.toByte() ||
            singleWebp[10] != 'B'.code.toByte() || singleWebp[11] != 'P'.code.toByte()
        ) {
            return ByteArray(0)
        }
        val out = ByteArrayOutputStream(singleWebp.size)
        var pos = 12
        while (pos + 8 <= singleWebp.size) {
            val fourCc = String(singleWebp, pos, 4, Charsets.US_ASCII)
            val chunkLen = readLe32(singleWebp, pos + 4)
            if (chunkLen < 0 || pos + 8L + chunkLen > singleWebp.size) break
            val paddedLen = chunkLen + (chunkLen and 1)
            val totalChunkBytes = min(8 + paddedLen, singleWebp.size - pos)
            if (fourCc == "ALPH" || fourCc == "VP8 " || fourCc == "VP8L") {
                out.write(singleWebp, pos, 8 + chunkLen)
                if ((chunkLen and 1) != 0) out.write(0)
            }
            pos += max(8, totalChunkBytes)
        }
        return out.toByteArray()
    }

    private fun buildVp8xChunk(width: Int, height: Int, hasAlpha: Boolean): ByteArray {
        val chunk = ByteArray(18)
        chunk[0] = 'V'.code.toByte()
        chunk[1] = 'P'.code.toByte()
        chunk[2] = '8'.code.toByte()
        chunk[3] = 'X'.code.toByte()
        writeLe32(chunk, 4, 10)
        // Flags: bit 1 (0x02) = Animation, bit 4 (0x10) = Alpha
        chunk[8] = (0x02 or (if (hasAlpha) 0x10 else 0x00)).toByte()
        writeLe24(chunk, 12, width - 1)
        writeLe24(chunk, 15, height - 1)
        return chunk
    }

    private fun buildAnimChunk(bgBgra: Int, loopCount: Int): ByteArray {
        val chunk = ByteArray(14)
        chunk[0] = 'A'.code.toByte()
        chunk[1] = 'N'.code.toByte()
        chunk[2] = 'I'.code.toByte()
        chunk[3] = 'M'.code.toByte()
        writeLe32(chunk, 4, 6)
        writeLe32(chunk, 8, bgBgra)
        chunk[12] = (loopCount and 0xFF).toByte()
        chunk[13] = ((loopCount ushr 8) and 0xFF).toByte()
        return chunk
    }

    private fun buildAnmfChunk(
        width: Int,
        height: Int,
        durationMs: Int,
        bitstreamPayload: ByteArray
    ): ByteArray {
        val dataSize = 16 + bitstreamPayload.size
        val needsPad = (dataSize and 1) != 0
        val chunk = ByteArray(8 + dataSize + if (needsPad) 1 else 0)
        chunk[0] = 'A'.code.toByte()
        chunk[1] = 'N'.code.toByte()
        chunk[2] = 'M'.code.toByte()
        chunk[3] = 'F'.code.toByte()
        writeLe32(chunk, 4, dataSize)
        // Frame X/2 = 0 (bytes 8..10), Frame Y/2 = 0 (bytes 11..13)
        writeLe24(chunk, 14, width - 1)
        writeLe24(chunk, 17, height - 1)
        writeLe24(chunk, 20, durationMs)
        // Flags: bit 0 = dispose to background (1), bit 1 = do not blend (1) => 0x03
        chunk[23] = 0x03
        System.arraycopy(bitstreamPayload, 0, chunk, 24, bitstreamPayload.size)
        return chunk
    }

    private suspend fun probeFrameDurationsMs(file: File): List<Int> = try {
        val session = FfmpegExecutionSupport.executeProbeAsync(
            arrayOf(
                "-v", "error",
                "-select_streams", "v:0",
                "-show_entries", "frame=duration_time,pkt_duration_time",
                "-of", "csv=p=0",
                file.absolutePath
            )
        ) ?: return emptyList()
        session.output.orEmpty().lineSequence()
            .take(MAX_ANIMATED_FRAMES)
            .mapNotNull { line ->
                val sec = line.split(',')
                    .map { it.trim() }
                    .firstOrNull { it.isNotEmpty() && it != "N/A" }
                    ?.toDoubleOrNull()
                sec?.takeIf { it > 0.0 }?.let { (it * 1000.0).roundToInt().coerceIn(20, 5000) }
            }
            .toList()
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Throwable) {
        emptyList()
    }

    private fun hasTransparentPixel(bitmap: Bitmap): Boolean {
        val w = bitmap.width
        val h = bitmap.height
        val stepY = max(1, h / 24)
        val stepX = max(1, w / 24)
        for (y in 0 until h step stepY) {
            for (x in 0 until w step stepX) {
                if ((bitmap.getPixel(x, y) ushr 24) < 250) return true
            }
        }
        return false
    }

    private fun writeLe32(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = (value and 0xFF).toByte()
        buf[offset + 1] = ((value ushr 8) and 0xFF).toByte()
        buf[offset + 2] = ((value ushr 16) and 0xFF).toByte()
        buf[offset + 3] = ((value ushr 24) and 0xFF).toByte()
    }

    private fun writeLe24(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = (value and 0xFF).toByte()
        buf[offset + 1] = ((value ushr 8) and 0xFF).toByte()
        buf[offset + 2] = ((value ushr 16) and 0xFF).toByte()
    }

    private fun readLe32(buf: ByteArray, offset: Int): Int =
        (buf[offset].toInt() and 0xFF) or
            ((buf[offset + 1].toInt() and 0xFF) shl 8) or
            ((buf[offset + 2].toInt() and 0xFF) shl 16) or
            ((buf[offset + 3].toInt() and 0xFF) shl 24)
}
