package com.omniformat.app.data.engine

import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFmpegSession
import com.arthenica.ffmpegkit.FFmpegSessionCompleteCallback
import com.arthenica.ffmpegkit.LogCallback
import com.arthenica.ffmpegkit.ReturnCode
import com.arthenica.ffmpegkit.StatisticsCallback
import com.omniformat.app.domain.model.ConversionError
import com.omniformat.app.domain.model.ConversionException
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.MediaCategory
import com.omniformat.app.domain.model.QualityPreset
import com.omniformat.app.domain.model.VideoCropAspect
import com.omniformat.app.domain.model.VideoRotationOption
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.util.Locale
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Lightweight native-first Android video toolbox:
 * - Zero-reencode video muting via `MediaExtractor + MediaMuxer` (with FFmpeg copy/encode fallback)
 * - Keyframe batch extraction to `.zip` via `MediaMetadataRetriever`
 * - Hardware-accelerated resolution compression (`480p / 720p / 1080p`) via `MediaConverter`
 */
@Singleton
class VideoToolbox @Inject constructor(
    private val mediaConverter: MediaConverter
) {

    suspend fun muteVideo(
        sourceFile: File,
        targetFormat: FileFormat,
        quality: QualityPreset,
        outputFile: File,
        onProgress: (Float) -> Unit
    ): String = withContext(Dispatchers.IO) {
        onProgress(0.08f)
        if (targetFormat == FileFormat.MP4 || targetFormat == FileFormat.MOV || targetFormat == FileFormat.THREE_GP) {
            val nativeOk = try {
                muteWithNativeMuxer(sourceFile, targetFormat, outputFile, onProgress)
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                runCatching { outputFile.delete() }
                throw cancel
            } catch (_: Throwable) {
                false
            }
            if (nativeOk && outputFile.exists() && outputFile.length() > 0L) {
                onProgress(0.96f)
                return@withContext "native-mediamuxer-mute"
            }
            outputFile.delete()
        }

        val input = listOf("-y", "-i", sourceFile.absolutePath)
        val muxArgs = mediaConverter.containerMuxArgs(targetFormat)
        val out = listOf(outputFile.absolutePath)
        val plans = listOf(
            MediaConverter.CommandPlan(
                label = "ffmpeg-copy-mute",
                args = input + listOf("-map", "0:v:0", "-an", "-sn", "-dn", "-c:v", "copy") + muxArgs + out
            ),
            MediaConverter.CommandPlan(
                label = "h264_mediacodec-mute",
                args = input + listOf(
                    "-map", "0:v:0", "-an", "-sn", "-dn",
                    "-vf", "scale=trunc(iw/2)*2:trunc(ih/2)*2,format=nv12",
                    "-c:v", "h264_mediacodec", "-pix_fmt", "nv12",
                    "-b:v", quality.pick("2M", "5M", "10M"), "-g", "60"
                ) + muxArgs + out
            ),
            MediaConverter.CommandPlan(
                label = "libx264-mute",
                args = input + listOf(
                    "-map", "0:v:0", "-an", "-sn", "-dn",
                    "-vf", "scale=trunc(iw/2)*2:trunc(ih/2)*2,format=yuv420p",
                    "-c:v", "libx264", "-preset", quality.pick("ultrafast", "veryfast", "fast"),
                    "-crf", quality.pick("26", "22", "18"), "-pix_fmt", "yuv420p"
                ) + muxArgs + out
            ),
            MediaConverter.CommandPlan(
                label = "mpeg4-mute",
                args = input + listOf(
                    "-map", "0:v:0", "-an", "-sn", "-dn",
                    "-vf", "scale=trunc(iw/2)*2:trunc(ih/2)*2,format=yuv420p",
                    "-c:v", "mpeg4", "-q:v", quality.pick("6", "4", "2"), "-pix_fmt", "yuv420p"
                ) + muxArgs + out
            )
        )
        mediaConverter.executePlans(sourceFile, plans, outputFile, onProgress, expectVideoStream = true)
    }

    suspend fun extractFramesToZip(
        sourceFile: File,
        quality: QualityPreset,
        outputZip: File,
        intervalSec: Float = 0f,
        outputPng: Boolean = false,
        onProgress: (Float) -> Unit
    ): Int = withContext(Dispatchers.IO) {
        onProgress(0.08f)
        val maxSide = quality.pick(960, 1280, 1920)
        val jpegQuality = quality.pick(80, 90, 96)
        val useCustomInterval = intervalSec > 0f
        val maxFrames = if (useCustomInterval) MAX_BATCH_FRAMES else 40
        val ext = if (outputPng) "png" else "jpg"
        val compressFormat = if (outputPng) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
        val compressQuality = if (outputPng) 100 else jpegQuality

        val retriever = MediaMetadataRetriever()
        var capturedCount = try {
            retriever.setDataSource(sourceFile.absolutePath)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
            val stepMs = if (useCustomInterval) {
                max(100L, (intervalSec.coerceAtLeast(0.1f) * 1000.0).roundToInt().toLong())
            } else {
                max(1000L, durationMs / 36L)
            }
            val timestampsMs = if ((!useCustomInterval && durationMs <= 1000L) || durationMs <= 0L) {
                listOf(0L)
            } else {
                buildList {
                    var t = 0L
                    while (t < durationMs && size < maxFrames) {
                        add(t)
                        t += stepMs
                    }
                }
            }

            outputZip.parentFile?.mkdirs()
            var written = 0
            ZipOutputStream(BufferedOutputStream(outputZip.outputStream(), 64 * 1024)).use { zos ->
                zos.setLevel(Deflater.DEFAULT_COMPRESSION)
                timestampsMs.forEachIndexed { idx, ms ->
                    ensureActive()
                    val rawBmp = retriever.getFrameAtTime(ms * 1000L, MediaMetadataRetriever.OPTION_CLOSEST)
                        ?: retriever.getFrameAtTime(ms * 1000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    if (rawBmp != null) {
                        val scaled = downscaleIfNeeded(rawBmp, maxSide)
                        try {
                            val name = "frame_${String.format(Locale.US, "%03d", written + 1)}.$ext"
                            zos.putNextEntry(ZipEntry(name))
                            scaled.compress(compressFormat, compressQuality, zos)
                            zos.closeEntry()
                            written++
                        } finally {
                            if (scaled !== rawBmp) scaled.recycle()
                            rawBmp.recycle()
                        }
                    }
                    onProgress(0.15f + 0.78f * ((idx + 1).toFloat() / timestampsMs.size.coerceAtLeast(1)))
                }
                zos.flush()
            }
            written
        } catch (cancel: CancellationException) {
            outputZip.delete()
            throw cancel
        } catch (_: Throwable) {
            0
        } finally {
            runCatching { retriever.release() }
        }

        // Fallback to FFmpeg frame extraction for containers unsupported by MediaMetadataRetriever (MKV/AVI/FLV/WMV).
        if (capturedCount == 0) {
            outputZip.delete()
            capturedCount = extractFramesViaFfmpegFallback(
                sourceFile = sourceFile,
                maxSide = maxSide,
                quality = quality,
                outputZip = outputZip,
                intervalSec = intervalSec,
                outputPng = outputPng,
                onProgress = onProgress
            )
        }

        if (capturedCount <= 0) {
            throw ConversionException(ConversionError.CodecFailure("no keyframes extracted"))
        }
        onProgress(0.96f)
        capturedCount
    }

    private suspend fun extractFramesViaFfmpegFallback(
        sourceFile: File,
        maxSide: Int,
        quality: QualityPreset,
        outputZip: File,
        intervalSec: Float,
        outputPng: Boolean,
        onProgress: (Float) -> Unit
    ): Int {
        val tempParent = outputZip.parentFile ?: sourceFile.parentFile ?: File(System.getProperty("java.io.tmpdir") ?: ".")
        val tempDir = File(tempParent, "frames_${System.nanoTime()}").apply { mkdirs() }
        try {
            val info = try {
                FfmpegExecutionSupport.probeMediaInformationAsync(sourceFile.absolutePath)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Throwable) {
                null
            }
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            val durationSec = info?.duration?.toDoubleOrNull()?.takeIf { it > 0.0 } ?: 10.0
            val useCustomInterval = intervalSec > 0f
            val targetFps = if (useCustomInterval) {
                (1.0 / intervalSec.coerceAtLeast(0.1f)).coerceIn(0.05, 10.0)
            } else {
                (36.0 / durationSec).coerceIn(0.05, 1.0)
            }
            val maxFrames = if (useCustomInterval) MAX_BATCH_FRAMES else 40
            val ext = if (outputPng) "png" else "jpg"
            val pattern = File(tempDir, "frame_%03d.$ext").absolutePath
            val vf = "fps=${String.format(Locale.US, "%.4f", targetFps)}," +
                "scale='if(gte(iw,ih),min($maxSide,iw),-2)':'if(gte(iw,ih),-2,min($maxSide,ih))'"
            val args = buildList {
                add("-hide_banner")
                add("-y")
                add("-i")
                add(sourceFile.absolutePath)
                add("-map")
                add("0:v:0")
                add("-an")
                add("-sn")
                add("-vf")
                add(vf)
                add("-frames:v")
                add(maxFrames.toString())
                if (!outputPng) {
                    add("-q:v")
                    add(quality.pick("5", "3", "2"))
                }
                add(pattern)
            }.toTypedArray()
            val returnCode = suspendCancellableCoroutine { cont ->
                val session: FFmpegSession = FFmpegKit.executeWithArgumentsAsync(
                    args,
                    FfmpegExecutionSupport.completeCallback(cont) { it.returnCode },
                    LogCallback { },
                    StatisticsCallback { }
                )
                cont.invokeOnCancellation { FFmpegKit.cancel(session.sessionId) }
            }
            if (ReturnCode.isCancel(returnCode)) {
                outputZip.delete()
                throw CancellationException("Frame extraction cancelled")
            }
            if (!ReturnCode.isSuccess(returnCode)) return 0
            val frames = tempDir.listFiles { f -> f.isFile && f.name.endsWith(".$ext") }
                ?.sortedBy { it.name }
                .orEmpty()
            if (frames.isEmpty()) return 0
            outputZip.parentFile?.mkdirs()
            try {
                ZipOutputStream(BufferedOutputStream(outputZip.outputStream(), 64 * 1024)).use { zos ->
                    zos.setLevel(Deflater.DEFAULT_COMPRESSION)
                    frames.forEachIndexed { idx, frameFile ->
                        kotlinx.coroutines.currentCoroutineContext().ensureActive()
                        zos.putNextEntry(ZipEntry(frameFile.name))
                        frameFile.inputStream().use { it.copyTo(zos, 64 * 1024) }
                        zos.closeEntry()
                        onProgress(0.55f + 0.38f * ((idx + 1).toFloat() / frames.size))
                    }
                    zos.flush()
                }
            } catch (t: Throwable) {
                outputZip.delete()
                throw t
            }
            return frames.size
        } catch (cancel: CancellationException) {
            outputZip.delete()
            throw cancel
        } finally {
            tempDir.deleteRecursively()
        }
    }

    /**
     * Extracts a single frame at [timestampMs] as lossless PNG or high-quality JPEG.
     * Attempts native `MediaMetadataRetriever.getFrameAtTime(..., OPTION_CLOSEST)` first and falls
     * back to a cancellable async FFmpegKit command when the container/codec returns null.
     */
    suspend fun extractSingleFrame(
        sourceFile: File,
        timestampMs: Long,
        outputPng: Boolean,
        quality: QualityPreset,
        outputFile: File,
        onProgress: (Float) -> Unit
    ) = withContext(Dispatchers.IO) {
        onProgress(0.08f)
        ensureActive()
        val safeTimestampMs = timestampMs.coerceAtLeast(0L)
        outputFile.parentFile?.mkdirs()

        val jpegQuality = quality.pick(86, 94, 98)
        val retriever = MediaMetadataRetriever()
        val nativeExtracted = try {
            retriever.setDataSource(sourceFile.absolutePath)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
            val effectiveMs = if (durationMs > 0L) {
                safeTimestampMs.coerceAtMost((durationMs - 10L).coerceAtLeast(0L))
            } else {
                safeTimestampMs
            }
            val rawBmp = retriever.getFrameAtTime(
                effectiveMs * 1000L,
                MediaMetadataRetriever.OPTION_CLOSEST
            )
            if (rawBmp != null) {
                try {
                    ensureActive()
                    outputFile.outputStream().buffered(64 * 1024).use { out ->
                        val fmt = if (outputPng) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
                        val q = if (outputPng) 100 else jpegQuality
                        rawBmp.compress(fmt, q, out)
                        out.flush()
                    }
                    outputFile.exists() && outputFile.length() > 0L
                } finally {
                    rawBmp.recycle()
                }
            } else {
                false
            }
        } catch (cancel: CancellationException) {
            outputFile.delete()
            throw cancel
        } catch (_: Throwable) {
            outputFile.delete()
            false
        } finally {
            runCatching { retriever.release() }
        }

        if (nativeExtracted) {
            onProgress(0.96f)
            return@withContext
        }

        ensureActive()
        onProgress(0.40f)
        outputFile.delete()
        val ssArg = formatFfmpegSeconds(safeTimestampMs)
        val args = if (outputPng) {
            arrayOf(
                "-hide_banner", "-y",
                "-ss", ssArg,
                "-i", sourceFile.absolutePath,
                "-map", "0:v:0", "-an", "-sn",
                "-frames:v", "1",
                "-f", "image2",
                "-vcodec", "png",
                outputFile.absolutePath
            )
        } else {
            arrayOf(
                "-hide_banner", "-y",
                "-ss", ssArg,
                "-i", sourceFile.absolutePath,
                "-map", "0:v:0", "-an", "-sn",
                "-frames:v", "1",
                "-q:v", quality.pick("4", "2", "1"),
                "-f", "image2",
                outputFile.absolutePath
            )
        }
        val session = FfmpegExecutionSupport.executeAsync(args)
        FfmpegExecutionSupport.throwIfCancelled(session.returnCode, outputFile)
        if (!ReturnCode.isSuccess(session.returnCode) || !outputFile.exists() || outputFile.length() == 0L) {
            outputFile.delete()
            FfmpegExecutionSupport.throwCodecFailure(session)
        }
        onProgress(0.96f)
    }

    /**
     * Decodes a scaled preview frame at [timestampMs] for live UI scrubbing.
     */
    suspend fun renderFramePreview(
        sourceFile: File,
        timestampMs: Long,
        maxSidePx: Int = 480
    ): Bitmap? = decodeFramePreviewBitmap(sourceFile, timestampMs, maxSidePx)

    /**
     * Splits a media file into multiple segments described by [segmentsSpec] (e.g. `"0-15000;15000-32500"`)
     * using an isolated temp directory, then packs the resulting clips into [outputZip].
     */
    suspend fun splitMediaSegmentsToZip(
        sourceFile: File,
        targetFormat: FileFormat,
        segmentsSpec: String,
        accurate: Boolean,
        quality: QualityPreset,
        outputZip: File,
        onProgress: (Float) -> Unit
    ): Int = withContext(Dispatchers.IO) {
        onProgress(0.04f)
        ensureActive()
        val totalMs = probeMediaDurationMs(sourceFile)
        val parsedSegments = parseMediaSplitSegments(
            spec = segmentsSpec,
            durationMs = if (totalMs > 0L) totalMs else Long.MAX_VALUE
        ).filter { (start, end) -> (end - start) >= 100L }.take(MAX_SPLIT_SEGMENTS)

        if (parsedSegments.isEmpty()) {
            throw ConversionException(ConversionError.InvalidTimeRange("no valid split segments"))
        }

        val sourceFormat = FileFormat.fromExtension(sourceFile.extension) ?: targetFormat
        val tempParent = outputZip.parentFile ?: sourceFile.parentFile ?: File(System.getProperty("java.io.tmpdir") ?: ".")
        val tempDir = File(tempParent, "split_${System.nanoTime()}").apply { mkdirs() }
        val producedFiles = mutableListOf<File>()
        try {
            parsedSegments.forEachIndexed { idx, (startMs, endMs) ->
                ensureActive()
                val segName = "segment_${String.format(Locale.US, "%03d", idx + 1)}.${targetFormat.extension}"
                val segFile = File(tempDir, segName)
                trimMedia(
                    sourceFile = sourceFile,
                    sourceFormat = sourceFormat,
                    targetFormat = targetFormat,
                    startMs = startMs,
                    endMs = endMs,
                    accurateReencode = accurate,
                    quality = quality,
                    outputFile = segFile,
                    onProgress = { segProgress ->
                        val overall = 0.05f + 0.80f * ((idx + segProgress.coerceIn(0f, 1f)) / parsedSegments.size)
                        onProgress(overall)
                    }
                )
                if (segFile.exists() && segFile.length() > 0L) {
                    producedFiles += segFile
                }
            }
            if (producedFiles.isEmpty()) {
                throw ConversionException(ConversionError.CodecFailure("no segments exported"))
            }

            outputZip.parentFile?.mkdirs()
            ZipOutputStream(BufferedOutputStream(outputZip.outputStream(), 64 * 1024)).use { zos ->
                zos.setLevel(Deflater.BEST_SPEED)
                producedFiles.forEachIndexed { idx, segFile ->
                    ensureActive()
                    zos.putNextEntry(ZipEntry(segFile.name))
                    segFile.inputStream().use { it.copyTo(zos, 64 * 1024) }
                    zos.closeEntry()
                    onProgress(0.85f + 0.11f * ((idx + 1).toFloat() / producedFiles.size))
                }
                zos.flush()
            }
            onProgress(0.96f)
            producedFiles.size
        } catch (cancel: CancellationException) {
            outputZip.delete()
            throw cancel
        } catch (t: Throwable) {
            outputZip.delete()
            throw t
        } finally {
            tempDir.deleteRecursively()
        }
    }

    suspend fun compressVideo(
        sourceFile: File,
        targetFormat: FileFormat,
        quality: QualityPreset,
        targetMaxHeight: Int,
        outputFile: File,
        targetSizeMb: Float = 0f,
        videoRotation: VideoRotationOption = VideoRotationOption.NONE,
        videoCropAspect: VideoCropAspect = VideoCropAspect.NONE,
        audioDenoise: Boolean = false,
        onProgress: (Float) -> Unit
    ): String = withContext(Dispatchers.IO) {
        onProgress(0.05f)
        val info = try {
            FfmpegExecutionSupport.probeMediaInformationAsync(sourceFile.absolutePath)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Throwable) {
            null
        }
        val durationSec = info?.duration?.toDoubleOrNull()?.takeIf { it > 0.2 }
            ?: probeDurationSecFallback(sourceFile)
        val hasAudio = info?.streams?.any { it.type.equals("audio", ignoreCase = true) } ?: true

        val cappedKbps: Int
        val audioKbps: Int
        var cappedHeight = targetMaxHeight.coerceIn(360, 2160)

        if (targetSizeMb > 0.1f && durationSec > 0.2) {
            // Compute exact bitrate budget from target MB with 6% container overhead reserve.
            val totalKbps = (targetSizeMb.toDouble() * 8192.0 * 0.94 / durationSec)
            audioKbps = if (!hasAudio) {
                0
            } else {
                when {
                    totalKbps < 320.0 -> 48
                    totalKbps < 700.0 -> 64
                    totalKbps < 1800.0 -> 96
                    else -> 128
                }.coerceAtMost((totalKbps * 0.28).roundToInt().coerceAtLeast(32))
            }
            cappedKbps = (totalKbps - audioKbps).roundToInt().coerceIn(120, 20_000)
            // Automatically constrain resolution on tight target-MB budgets to avoid macroblocking.
            if (cappedKbps < 550) {
                cappedHeight = min(cappedHeight, 480)
            } else if (cappedKbps < 1300) {
                cappedHeight = min(cappedHeight, 720)
            }
        } else {
            val baseKbps = when {
                cappedHeight <= 480 -> 1200
                cappedHeight <= 720 -> 2500
                else -> 5000
            }
            val mult = when (quality) {
                QualityPreset.FAST_COMPRESS -> 0.75f
                QualityPreset.RECOMMENDED -> 1.0f
                QualityPreset.LOSSLESS -> 1.35f
            }
            val desiredKbps = (baseKbps * mult).roundToInt()
            val sourceBitrateKbps = runCatching {
                val videoStreamBitrate = info?.streams
                    ?.firstOrNull { it.type.equals("video", ignoreCase = true) }
                    ?.bitrate?.toLongOrNull()
                val overallBitrate = info?.bitrate?.toLongOrNull()
                ((videoStreamBitrate ?: overallBitrate)?.div(1000L))?.toInt()
            }.getOrNull()
            cappedKbps = if (sourceBitrateKbps != null && sourceBitrateKbps > 150) {
                min(desiredKbps, (sourceBitrateKbps * 0.85f).roundToInt().coerceAtLeast(250))
            } else {
                desiredKbps
            }
            audioKbps = quality.pick(96, 128, 192)
        }

        val bitrate = "${cappedKbps}k"
        val maxRate = "${(cappedKbps * 1.15f).roundToInt()}k"
        val bufSize = "${cappedKbps * 2}k"
        val videoTransformPrefix = mediaConverter.buildVideoTransformFilter(videoRotation, videoCropAspect)
            ?.let { "$it," }.orEmpty()
        val scaleFilter = "${videoTransformPrefix}scale='if(gte(iw,ih),-2,min($cappedHeight,iw))':'if(gte(iw,ih),min($cappedHeight,ih),-2)',scale=trunc(iw/2)*2:trunc(ih/2)*2,setsar=1"

        val input = listOf("-y", "-i", sourceFile.absolutePath)
        val mapping = listOf("-map", "0:v:0", "-map", "0:a:0?", "-sn", "-dn", "-map_metadata", "0", "-metadata:s:v:0", "rotate=0")
        val denoiseArgs = if (audioDenoise && hasAudio && audioKbps > 0) {
            mediaConverter.buildAudioSpeedVolumeFilter(
                speed = 1.0f,
                volumePercent = 100,
                denoise = true
            )?.let { listOf("-af", it) }.orEmpty()
        } else {
            emptyList()
        }
        val aacAudio = if (audioKbps > 0) denoiseArgs + listOf("-c:a", "aac", "-b:a", "${audioKbps}k") else listOf("-an")
        val muxArgs = mediaConverter.containerMuxArgs(targetFormat)
        val out = listOf(outputFile.absolutePath)

        val x264RateArgs = if (targetSizeMb > 0.1f) {
            listOf("-c:v", "libx264", "-preset", quality.pick("ultrafast", "veryfast", "fast"), "-b:v", bitrate, "-maxrate", maxRate, "-bufsize", bufSize)
        } else {
            listOf("-c:v", "libx264", "-preset", quality.pick("ultrafast", "veryfast", "fast"), "-crf", quality.pick("26", "22", "18"), "-maxrate", bitrate, "-bufsize", bufSize)
        }

        val plans = listOf(
            MediaConverter.CommandPlan(
                label = "h264_mediacodec/${cappedHeight}p/nv12",
                args = input + mapping + listOf(
                    "-vf", "$scaleFilter,format=nv12",
                    "-c:v", "h264_mediacodec", "-pix_fmt", "nv12",
                    "-b:v", bitrate, "-g", "60"
                ) + aacAudio + muxArgs + out
            ),
            MediaConverter.CommandPlan(
                label = "h264_mediacodec/${cappedHeight}p/yuv420p",
                args = input + mapping + listOf(
                    "-vf", "$scaleFilter,format=yuv420p",
                    "-c:v", "h264_mediacodec", "-pix_fmt", "yuv420p",
                    "-b:v", bitrate, "-g", "60"
                ) + aacAudio + muxArgs + out
            ),
            MediaConverter.CommandPlan(
                label = "libx264/${cappedHeight}p",
                args = input + mapping + listOf("-vf", "$scaleFilter,format=yuv420p") +
                    x264RateArgs + listOf("-pix_fmt", "yuv420p") + aacAudio + muxArgs + out
            ),
            MediaConverter.CommandPlan(
                label = "mpeg4/${cappedHeight}p",
                args = input + mapping + listOf(
                    "-vf", "$scaleFilter,format=yuv420p",
                    "-c:v", "mpeg4", "-b:v", bitrate, "-pix_fmt", "yuv420p"
                ) + aacAudio + muxArgs + out
            )
        )
        mediaConverter.executePlans(sourceFile, plans, outputFile, onProgress, expectVideoStream = true)
    }

    /**
     * Merges an external subtitle file (`SRT`, `VTT`, `ASS`, `SSA`) into a video file:
     * - Soft-mux (`burnIn = false`): fast zero-reencode subtitle track embedding (`mov_text` for MP4/MOV, `srt`/`ass` for MKV).
     * - Hard burn-in (`burnIn = true`): renders subtitles directly onto video frames via libass (`fontsdir=/system/fonts`).
     */
    suspend fun mergeSubtitleIntoVideo(
        videoFile: File,
        subtitleFile: File,
        targetFormat: FileFormat,
        quality: QualityPreset,
        burnIn: Boolean,
        outputFile: File,
        onProgress: (Float) -> Unit
    ): String = withContext(Dispatchers.IO) {
        onProgress(0.06f)
        val muxArgs = mediaConverter.containerMuxArgs(targetFormat)
        val out = listOf(outputFile.absolutePath)

        if (!burnIn) {
            val subExt = subtitleFile.extension.lowercase()
            val subCodec = when (targetFormat) {
                FileFormat.MP4, FileFormat.MOV -> "mov_text"
                FileFormat.MKV -> if (subExt == "ass" || subExt == "ssa") "ass" else "srt"
                else -> "srt"
            }
            val plans = listOf(
                MediaConverter.CommandPlan(
                    label = "subtitle-softmux-copy-${targetFormat.id}",
                    args = listOf(
                        "-hide_banner", "-y",
                        "-i", videoFile.absolutePath,
                        "-i", subtitleFile.absolutePath,
                        "-map", "0:v:0", "-map", "0:a:0?", "-map", "1:0",
                        "-c:v", "copy", "-c:a", "copy", "-c:s", subCodec
                    ) + muxArgs + out
                ),
                MediaConverter.CommandPlan(
                    label = "subtitle-softmux-libx264-${targetFormat.id}",
                    args = listOf(
                        "-hide_banner", "-y",
                        "-i", videoFile.absolutePath,
                        "-i", subtitleFile.absolutePath,
                        "-map", "0:v:0", "-map", "0:a:0?", "-map", "1:0",
                        "-vf", "scale=trunc(iw/2)*2:trunc(ih/2)*2,format=yuv420p",
                        "-c:v", "libx264", "-preset", quality.pick("ultrafast", "veryfast", "fast"),
                        "-crf", quality.pick("24", "21", "18"), "-pix_fmt", "yuv420p",
                        "-c:a", "aac", "-b:a", quality.pick("128k", "160k", "192k"),
                        "-c:s", subCodec
                    ) + muxArgs + out
                )
            )
            return@withContext mediaConverter.executePlans(videoFile, plans, outputFile, onProgress, expectVideoStream = true)
        }

        // Hard burn-in via libass subtitles filter (using system NotoSansCJK fonts for CJK readability).
        // Copy to a short ASCII-only temp file so FFmpeg/libass never chokes on non-ASCII or special characters.
        val safeSubExt = subtitleFile.extension.lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }.ifBlank { "srt" }
        val tempSub = File(
            outputFile.parentFile ?: subtitleFile.parentFile,
            "sub_${java.util.UUID.randomUUID().toString().take(8)}.$safeSubExt"
        )
        try {
            subtitleFile.copyTo(tempSub, overwrite = true)
            val escapedPath = escapeSubtitleFilterPath(tempSub.absolutePath)
            val subFilter = "subtitles=$escapedPath:fontsdir=/system/fonts"
            val baseVf = "$subFilter,scale=trunc(iw/2)*2:trunc(ih/2)*2"
        val input = listOf("-hide_banner", "-y", "-i", videoFile.absolutePath)
        val mapping = listOf("-map", "0:v:0", "-map", "0:a:0?", "-sn", "-dn", "-metadata:s:v:0", "rotate=0")
        val aacAudio = listOf("-c:a", "aac", "-b:a", quality.pick("128k", "160k", "256k"))
        val bitrate = quality.pick("2500k", "5M", "10M")

        val plans = listOf(
            MediaConverter.CommandPlan(
                label = "subtitle-burnin-mediacodec-${targetFormat.id}",
                args = input + mapping + listOf(
                    "-vf", "$baseVf,format=nv12",
                    "-c:v", "h264_mediacodec", "-pix_fmt", "nv12",
                    "-b:v", bitrate, "-g", "60"
                ) + aacAudio + muxArgs + out
            ),
            MediaConverter.CommandPlan(
                label = "subtitle-burnin-libx264-${targetFormat.id}",
                args = input + mapping + listOf(
                    "-vf", "$baseVf,format=yuv420p",
                    "-c:v", "libx264", "-preset", quality.pick("ultrafast", "veryfast", "fast"),
                    "-crf", quality.pick("25", "21", "18"), "-pix_fmt", "yuv420p"
                ) + aacAudio + muxArgs + out
            )
        )
        mediaConverter.executePlans(videoFile, plans, outputFile, onProgress, expectVideoStream = true)
        } finally {
            runCatching { tempSub.delete() }
        }
    }

    suspend fun probeMediaDurationMs(file: File): Long = withContext(Dispatchers.IO) {
        if (!file.exists()) return@withContext 0L
        val fromRetriever = probeDurationSecFallback(file)
        if (fromRetriever > 0.05) return@withContext (fromRetriever * 1000.0).roundToInt().toLong()
        val info = try {
            FfmpegExecutionSupport.probeMediaInformationAsync(file.absolutePath)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Throwable) {
            null
        }
        val sec = info?.duration?.toDoubleOrNull()?.takeIf { it > 0.05 } ?: 0.0
        (sec * 1000.0).roundToInt().toLong()
    }

    /**
     * Trims a video or audio file to `[startMs, endMs]`.
     * - Fast lossless mode (`accurateReencode = false`, same format): attempts zero-reencode stream
     *   copy first with automatic re-encode fallback.
     * - Frame-accurate mode (`accurateReencode = true` or format change): cleanly re-encodes the
     *   exact segment with hardware H.264 / libx264 or native audio encoders.
     */
    suspend fun trimMedia(
        sourceFile: File,
        sourceFormat: FileFormat,
        targetFormat: FileFormat,
        startMs: Long,
        endMs: Long,
        accurateReencode: Boolean,
        quality: QualityPreset,
        outputFile: File,
        mediaSpeed: Float = 1.0f,
        mediaVolumePercent: Int = 100,
        audioFadeInSec: Float = 0f,
        audioFadeOutSec: Float = 0f,
        audioNormalizeLoudness: Boolean = false,
        audioDenoise: Boolean = false,
        videoRotation: VideoRotationOption = VideoRotationOption.NONE,
        videoCropAspect: VideoCropAspect = VideoCropAspect.NONE,
        onProgress: (Float) -> Unit
    ): String = withContext(Dispatchers.IO) {
        onProgress(0.05f)
        val totalMs = probeMediaDurationMs(sourceFile)
        val safeStart = startMs.coerceAtLeast(0L)
        val resolvedEnd = when {
            endMs > safeStart -> if (totalMs > 0L) endMs.coerceAtMost(totalMs) else endMs
            totalMs > safeStart -> totalMs
            else -> throw ConversionException(ConversionError.InvalidTimeRange("end <= start"))
        }
        val clipDurationMs = resolvedEnd - safeStart
        if (clipDurationMs < 100L) {
            throw ConversionException(ConversionError.InvalidTimeRange("< 0.1s"))
        }

        val clampedSpeed = mediaSpeed.coerceIn(0.5f, 2.0f)
        val expectedOutputDurationMs = if (kotlin.math.abs(clampedSpeed - 1.0f) >= 0.01f) {
            (clipDurationMs / clampedSpeed).toLong().coerceAtLeast(100L)
        } else {
            clipDurationMs
        }
        val videoTransformFilter = if (targetFormat.category == MediaCategory.VIDEO) {
            mediaConverter.buildVideoTransformFilter(videoRotation, videoCropAspect)
        } else {
            null
        }
        val videoSpeedFilter = mediaConverter.buildVideoSpeedFilter(clampedSpeed)
        val rawAudioFilter = mediaConverter.buildAudioSpeedVolumeFilter(
            speed = clampedSpeed,
            volumePercent = mediaVolumePercent,
            fadeInSec = audioFadeInSec,
            fadeOutSec = audioFadeOutSec,
            normalizeLoudness = audioNormalizeLoudness,
            denoise = audioDenoise,
            expectedOutputDurationMs = expectedOutputDurationMs
        )
        val hasSpeedOrVolume = videoTransformFilter != null || videoSpeedFilter != null || rawAudioFilter != null

        val startArg = formatFfmpegSeconds(safeStart)
        val durArg = formatFfmpegSeconds(clipDurationMs)
        val isAudioTarget = targetFormat.category == MediaCategory.AUDIO
        val canStreamCopy = !accurateReencode && !hasSpeedOrVolume && sourceFormat == targetFormat
        val muxArgs = mediaConverter.containerMuxArgs(targetFormat)
        val out = listOf(outputFile.absolutePath)

        if (isAudioTarget) {
            val audioFilterArgs = rawAudioFilter?.let { listOf("-af", it) }.orEmpty()
            val audioEnc = audioFilterArgs + audioCodecArgs(targetFormat, quality)
            val plans = buildList {
                if (canStreamCopy) {
                    add(
                        MediaConverter.CommandPlan(
                            label = "trim-audio-copy-${targetFormat.id}",
                            args = listOf(
                                "-hide_banner", "-y",
                                "-ss", startArg,
                                "-i", sourceFile.absolutePath,
                                "-t", durArg,
                                "-vn", "-sn", "-dn",
                                "-c:a", "copy"
                            ) + muxArgs + out
                        )
                    )
                }
                add(
                    MediaConverter.CommandPlan(
                        label = "trim-audio-encode-${targetFormat.id}",
                        args = listOf(
                            "-hide_banner", "-y",
                            "-ss", startArg,
                            "-i", sourceFile.absolutePath,
                            "-t", durArg,
                            "-vn", "-sn", "-dn"
                        ) + audioEnc + muxArgs + out
                    )
                )
            }
            return@withContext mediaConverter.executePlans(
                source = sourceFile,
                plans = plans,
                output = outputFile,
                onProgress = onProgress,
                durationMsOverride = expectedOutputDurationMs,
                expectVideoStream = false
            )
        }

        val hasAudio = try {
            FfmpegExecutionSupport.probeMediaInformationAsync(sourceFile.absolutePath)?.streams
                ?.any { it.type.equals("audio", ignoreCase = true) }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Throwable) {
            null
        } != false
        val audioFilterArgs = if (hasAudio) rawAudioFilter?.let { listOf("-af", it) }.orEmpty() else emptyList()
        val vfPrefix = listOfNotNull(videoTransformFilter, videoSpeedFilter)
            .takeIf { it.isNotEmpty() }
            ?.joinToString(",")
            ?.let { "$it," }
            .orEmpty()
        val aacAudio = audioFilterArgs + listOf("-c:a", "aac", "-b:a", quality.pick("128k", "160k", "256k"))
        val bitrate = quality.pick("2500k", "5M", "10M")
        val mapping = listOf("-map", "0:v:0", "-map", "0:a:0?", "-sn", "-dn", "-metadata:s:v:0", "rotate=0")
        val plans = buildList {
            if (canStreamCopy) {
                add(
                    MediaConverter.CommandPlan(
                        label = "trim-video-copy-${targetFormat.id}",
                        args = listOf(
                            "-hide_banner", "-y",
                            "-ss", startArg,
                            "-i", sourceFile.absolutePath,
                            "-t", durArg,
                            "-map", "0:v:0", "-map", "0:a:0?", "-sn", "-dn",
                            "-c", "copy",
                            "-avoid_negative_ts", "make_zero"
                        ) + muxArgs + out
                    )
                )
            }
            add(
                MediaConverter.CommandPlan(
                    label = "trim-video-mediacodec-${targetFormat.id}",
                    args = listOf(
                        "-hide_banner", "-y",
                        "-ss", startArg,
                        "-i", sourceFile.absolutePath,
                        "-t", durArg
                    ) + mapping + listOf(
                        "-vf", "${vfPrefix}scale=trunc(iw/2)*2:trunc(ih/2)*2,format=nv12",
                        "-c:v", "h264_mediacodec", "-pix_fmt", "nv12",
                        "-b:v", bitrate, "-g", "60"
                    ) + aacAudio + muxArgs + out
                )
            )
            add(
                MediaConverter.CommandPlan(
                    label = "trim-video-libx264-${targetFormat.id}",
                    args = listOf(
                        "-hide_banner", "-y",
                        "-ss", startArg,
                        "-i", sourceFile.absolutePath,
                        "-t", durArg
                    ) + mapping + listOf(
                        "-vf", "${vfPrefix}scale=trunc(iw/2)*2:trunc(ih/2)*2,format=yuv420p",
                        "-c:v", "libx264", "-preset", quality.pick("ultrafast", "veryfast", "fast"),
                        "-crf", quality.pick("24", "20", "17"), "-pix_fmt", "yuv420p"
                    ) + aacAudio + muxArgs + out
                )
            )
            add(
                MediaConverter.CommandPlan(
                    label = "trim-video-mpeg4-${targetFormat.id}",
                    args = listOf(
                        "-hide_banner", "-y",
                        "-ss", startArg,
                        "-i", sourceFile.absolutePath,
                        "-t", durArg
                    ) + mapping + listOf(
                        "-vf", "${vfPrefix}scale=trunc(iw/2)*2:trunc(ih/2)*2,format=yuv420p",
                        "-c:v", "mpeg4", "-q:v", quality.pick("6", "4", "2"), "-pix_fmt", "yuv420p"
                    ) + aacAudio + muxArgs + out
                )
            )
        }
        mediaConverter.executePlans(
            source = sourceFile,
            plans = plans,
            output = outputFile,
            onProgress = onProgress,
            durationMsOverride = expectedOutputDurationMs,
            expectVideoStream = true
        )
    }

    private data class ConcatClipProbe(
        val file: File,
        val durationMs: Long,
        val hasVideo: Boolean,
        val hasAudio: Boolean,
        val videoCodec: String?,
        val audioCodec: String?,
        val width: Int,
        val height: Int
    )

    /**
     * Concatenates 2 or more video clips OR 2 or more audio clips in exact user order:
     * - Stage 1 (Lossless fast path): when all clips share compatible codecs & dimensions,
     *   uses FFmpeg `concat` demuxer with `-c copy` for instant zero-reencode joining.
     * - Stage 2 (Seamless normalize fallback): automatically normalizes mismatched resolutions,
     *   codecs, framerates, or missing audio tracks via `filter_complex` so mixed clips never fail.
     */
    suspend fun concatMedia(
        sources: List<File>,
        targetFormat: FileFormat,
        quality: QualityPreset,
        outputFile: File,
        onProgress: (Float) -> Unit
    ): String = withContext(Dispatchers.IO) {
        if (sources.size < 2) {
            throw ConversionException(ConversionError.NotEnoughInputs)
        }
        onProgress(0.05f)

        val probes = sources.map { file ->
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            val info = try {
                FfmpegExecutionSupport.probeMediaInformationAsync(file.absolutePath)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Throwable) {
                null
            }
            val vStream = info?.streams?.firstOrNull { it.type.equals("video", ignoreCase = true) }
            val aStream = info?.streams?.firstOrNull { it.type.equals("audio", ignoreCase = true) }
            val durMs = info?.duration?.toDoubleOrNull()?.takeIf { it > 0.05 }?.let { (it * 1000.0).roundToInt().toLong() }
                ?: probeMediaDurationMs(file)
            ConcatClipProbe(
                file = file,
                durationMs = durMs.coerceAtLeast(100L),
                hasVideo = vStream != null,
                hasAudio = aStream != null,
                videoCodec = vStream?.codec?.lowercase(),
                audioCodec = aStream?.codec?.lowercase(),
                width = vStream?.width?.toInt() ?: 0,
                height = vStream?.height?.toInt() ?: 0
            )
        }

        val totalDurationMs = probes.sumOf { it.durationMs }.coerceAtLeast(1000L)
        val isAudioTarget = targetFormat.category == MediaCategory.AUDIO
        val muxArgs = mediaConverter.containerMuxArgs(targetFormat)
        val out = listOf(outputFile.absolutePath)

        val listFile = File.createTempFile("omni_concat_", ".txt", outputFile.parentFile ?: sources.first().parentFile)
        try {
            listFile.writeText(
                sources.joinToString("\n") { "file '${escapeConcatFilePath(it.absolutePath)}'" },
                Charsets.UTF_8
            )

            val first = probes.first()
            val containerAllowsCopy = when (targetFormat) {
                FileFormat.MP4, FileFormat.MOV -> first.videoCodec in setOf("h264", "hevc", "mpeg4") &&
                    (!first.hasAudio || first.audioCodec in setOf("aac", "mp3", "alac"))
                FileFormat.MKV -> true
                else -> false
            }
            val sameVideoSpecs = if (isAudioTarget) {
                true
            } else {
                containerAllowsCopy && probes.all {
                    it.hasVideo &&
                        it.videoCodec != null && it.videoCodec == first.videoCodec &&
                        it.width > 0 && it.width == first.width &&
                        it.height > 0 && it.height == first.height &&
                        it.hasAudio == first.hasAudio &&
                        it.audioCodec == first.audioCodec
                }
            }
            val sameAudioSpecs = if (isAudioTarget) {
                val first = probes.first()
                probes.all { it.hasAudio && it.audioCodec != null && it.audioCodec == first.audioCodec } &&
                    sources.all { it.extension.equals(targetFormat.extension, ignoreCase = true) }
            } else {
                sameVideoSpecs
            }

            if (isAudioTarget) {
                val audioEnc = audioCodecArgs(targetFormat, quality)
                val inputArgs = buildList {
                    add("-hide_banner")
                    add("-y")
                    sources.forEach {
                        add("-i")
                        add(it.absolutePath)
                    }
                }
                val filterParts = StringBuilder()
                val concatInputs = StringBuilder()
                probes.forEachIndexed { idx, _ ->
                    filterParts.append("[$idx:a]aformat=sample_fmts=fltp:sample_rates=44100:channel_layouts=stereo[a$idx];")
                    concatInputs.append("[a$idx]")
                }
                filterParts.append("${concatInputs}concat=n=${probes.size}:v=0:a=1[aout]")

                val plans = buildList {
                    if (sameAudioSpecs) {
                        add(
                            MediaConverter.CommandPlan(
                                label = "concat-audio-copy-${targetFormat.id}",
                                args = listOf(
                                    "-hide_banner", "-y",
                                    "-f", "concat", "-safe", "0",
                                    "-i", listFile.absolutePath,
                                    "-vn", "-c:a", "copy"
                                ) + muxArgs + out
                            )
                        )
                    }
                    add(
                        MediaConverter.CommandPlan(
                            label = "concat-audio-filter-${targetFormat.id}",
                            args = inputArgs + listOf(
                                "-filter_complex", filterParts.toString(),
                                "-map", "[aout]"
                            ) + audioEnc + muxArgs + out
                        )
                    )
                }
                return@withContext mediaConverter.executePlans(
                    source = sources.first(),
                    plans = plans,
                    output = outputFile,
                    onProgress = onProgress,
                    durationMsOverride = totalDurationMs,
                    expectVideoStream = false
                )
            }

            // Video concatenation — respect 90°/270° portrait metadata so vertical clips aren't letterboxed
            val firstVideo = probes.firstOrNull { it.width > 0 && it.height > 0 }
            val firstRotatedPortrait = firstVideo?.let { clip ->
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(clip.file.absolutePath)
                    val rot = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                    (rot % 180) != 0
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Throwable) {
                    false
                } finally {
                    runCatching { retriever.release() }
                }
            } ?: false
            val orientedW = if (firstRotatedPortrait) (firstVideo?.height ?: 720) else (firstVideo?.width ?: 1280)
            val orientedH = if (firstRotatedPortrait) (firstVideo?.width ?: 1280) else (firstVideo?.height ?: 720)
            val rawW = orientedW.coerceIn(160, 1920)
            val rawH = orientedH.coerceIn(160, 1920)
            val targetW = (rawW / 2) * 2
            val targetH = (rawH / 2) * 2
            val anyHasVideo = probes.any { it.hasVideo }
            if (!anyHasVideo) {
                throw ConversionException(ConversionError.MissingRequiredContent("video stream"))
            }
            val anyHasAudio = probes.any { it.hasAudio }

            val inputArgs = buildList {
                add("-hide_banner")
                add("-y")
                sources.forEach {
                    add("-i")
                    add(it.absolutePath)
                }
            }
            val filterComplex = buildVideoConcatFilterComplex(
                hasVideoList = probes.map { it.hasVideo },
                hasAudioList = probes.map { it.hasAudio },
                durationsMs = probes.map { it.durationMs },
                targetW = targetW,
                targetH = targetH
            )
            val mapOut = if (anyHasAudio) listOf("-map", "[vout]", "-map", "[aout]") else listOf("-map", "[vout]")
            val audioArgs = if (anyHasAudio) listOf("-c:a", "aac", "-b:a", quality.pick("128k", "160k", "256k")) else listOf("-an")

            val plans = buildList {
                if (sameVideoSpecs) {
                    add(
                        MediaConverter.CommandPlan(
                            label = "concat-video-copy-${targetFormat.id}",
                            args = listOf(
                                "-hide_banner", "-y",
                                "-f", "concat", "-safe", "0",
                                "-i", listFile.absolutePath,
                                "-c", "copy"
                            ) + muxArgs + out
                        )
                    )
                }
                add(
                    MediaConverter.CommandPlan(
                        label = "concat-video-libx264-${targetFormat.id}",
                        args = inputArgs + listOf("-filter_complex", filterComplex) + mapOut + listOf(
                            "-c:v", "libx264",
                            "-preset", quality.pick("ultrafast", "veryfast", "fast"),
                            "-crf", quality.pick("24", "21", "18"),
                            "-pix_fmt", "yuv420p"
                        ) + audioArgs + muxArgs + out
                    )
                )
                add(
                    MediaConverter.CommandPlan(
                        label = "concat-video-mpeg4-${targetFormat.id}",
                        args = inputArgs + listOf("-filter_complex", filterComplex) + mapOut + listOf(
                            "-c:v", "mpeg4",
                            "-q:v", quality.pick("6", "4", "2"),
                            "-pix_fmt", "yuv420p"
                        ) + audioArgs + muxArgs + out
                    )
                )
            }
            mediaConverter.executePlans(
                source = sources.first(),
                plans = plans,
                output = outputFile,
                onProgress = onProgress,
                durationMsOverride = totalDurationMs,
                expectVideoStream = true
            )
        } finally {
            runCatching { listFile.delete() }
        }
    }

    private fun audioCodecArgs(targetFormat: FileFormat, quality: QualityPreset): List<String> = when (targetFormat) {
        FileFormat.MP3 -> listOf("-c:a", "libmp3lame", "-b:a", quality.pick("128k", "192k", "320k"))
        FileFormat.M4A, FileFormat.AAC -> listOf("-c:a", "aac", "-b:a", quality.pick("128k", "192k", "256k"))
        FileFormat.WAV -> listOf("-c:a", "pcm_s16le")
        FileFormat.FLAC -> listOf("-c:a", "flac")
        FileFormat.OGG -> listOf("-c:a", "libvorbis", "-q:a", quality.pick("4", "6", "8"))
        FileFormat.OPUS -> listOf("-c:a", "libopus", "-b:a", quality.pick("96k", "128k", "192k"))
        else -> listOf("-c:a", "aac", "-b:a", quality.pick("128k", "192k", "256k"))
    }

    private fun probeDurationSecFallback(file: File): Double {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val ms = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            ms / 1000.0
        } catch (_: Throwable) {
            0.0
        } finally {
            runCatching { retriever.release() }
        }
    }

    internal fun buildVideoConcatFilterComplex(
        hasVideoList: List<Boolean>,
        hasAudioList: List<Boolean>,
        durationsMs: List<Long>,
        targetW: Int,
        targetH: Int
    ): String {
        val anyHasAudio = hasAudioList.any { it }
        val filterParts = StringBuilder()
        val concatInputs = StringBuilder()
        hasVideoList.indices.forEach { idx ->
            val durSec = formatFfmpegSeconds(durationsMs.getOrElse(idx) { 1000L })
            if (hasVideoList[idx]) {
                filterParts.append(
                    "[$idx:v]scale=$targetW:$targetH:force_original_aspect_ratio=decrease," +
                        "pad=$targetW:$targetH:(ow-iw)/2:(oh-ih)/2:black,setsar=1,fps=30,format=yuv420p[v$idx];"
                )
            } else {
                filterParts.append(
                    "color=c=black:s=${targetW}x${targetH}:r=30:d=$durSec,setsar=1,format=yuv420p[v$idx];"
                )
            }
            concatInputs.append("[v$idx]")
            if (anyHasAudio) {
                if (hasAudioList.getOrElse(idx) { false }) {
                    filterParts.append("[$idx:a]aformat=sample_fmts=fltp:sample_rates=44100:channel_layouts=stereo[a$idx];")
                } else {
                    filterParts.append("anullsrc=channel_layout=stereo:sample_rate=44100,atrim=duration=$durSec[a$idx];")
                }
                concatInputs.append("[a$idx]")
            }
        }
        if (anyHasAudio) {
            filterParts.append("${concatInputs}concat=n=${hasVideoList.size}:v=1:a=1[vout][aout]")
        } else {
            filterParts.append("${concatInputs}concat=n=${hasVideoList.size}:v=1:a=0[vout]")
        }
        return filterParts.toString()
    }

    internal fun escapeSubtitleFilterPath(path: String): String {
        if (path.any { it.code < 0x20 || it.code == 0x7F }) {
            throw ConversionException(ConversionError.InvalidParameters("Invalid subtitle path"))
        }
        // FFmpeg unquoted filtergraph unescaping: escape \, :, ', [, ], ,, ;
        return path
            .replace("\\", "\\\\")
            .replace(":", "\\:")
            .replace("'", "\\'")
            .replace("[", "\\[")
            .replace("]", "\\]")
            .replace(",", "\\,")
            .replace(";", "\\;")
    }

    private suspend fun muteWithNativeMuxer(
        sourceFile: File,
        targetFormat: FileFormat,
        outputFile: File,
        onProgress: (Float) -> Unit
    ): Boolean {
        val muxerFormat = when (targetFormat) {
            FileFormat.MP4, FileFormat.MOV -> MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
            FileFormat.THREE_GP -> MediaMuxer.OutputFormat.MUXER_OUTPUT_3GPP
            else -> return false
        }
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        try {
            extractor.setDataSource(sourceFile.absolutePath)
            var videoTrackIndex = -1
            var videoFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("video/")) {
                    videoTrackIndex = i
                    videoFormat = fmt
                    break
                }
            }
            if (videoTrackIndex < 0 || videoFormat == null) return false

            val durationUs = if (videoFormat.containsKey(MediaFormat.KEY_DURATION)) {
                videoFormat.getLong(MediaFormat.KEY_DURATION).coerceAtLeast(1L)
            } else {
                1L
            }
            val maxInputSize = if (videoFormat.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                videoFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE)
                    .coerceIn(64 * 1024, 8 * 1024 * 1024)
            } else {
                2 * 1024 * 1024
            }

            extractor.selectTrack(videoTrackIndex)
            muxer = MediaMuxer(outputFile.absolutePath, muxerFormat)
            if (videoFormat.containsKey(MediaFormat.KEY_ROTATION)) {
                muxer.setOrientationHint(videoFormat.getInteger(MediaFormat.KEY_ROTATION))
            }
            val outTrack = muxer.addTrack(videoFormat)
            muxer.start()

            var buffer = ByteBuffer.allocate(maxInputSize)
            val info = MediaCodec.BufferInfo()
            while (true) {
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                var sampleSize = try {
                    extractor.readSampleData(buffer, 0)
                } catch (_: IllegalArgumentException) {
                    if (buffer.capacity() >= 8 * 1024 * 1024) return false
                    buffer = ByteBuffer.allocate((buffer.capacity() * 2).coerceAtMost(8 * 1024 * 1024))
                    extractor.readSampleData(buffer, 0)
                }
                if (sampleSize < 0) break
                info.offset = 0
                info.size = sampleSize
                info.presentationTimeUs = extractor.sampleTime
                info.flags = if ((extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                    MediaCodec.BUFFER_FLAG_KEY_FRAME
                } else {
                    0
                }
                muxer.writeSampleData(outTrack, buffer, info)
                if (durationUs > 1L) {
                    val frac = (info.presentationTimeUs.toFloat() / durationUs.toFloat()).coerceIn(0f, 1f)
                    onProgress(0.12f + 0.80f * frac)
                }
                extractor.advance()
            }
            muxer.stop()
            return true
        } finally {
            runCatching { muxer?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun downscaleIfNeeded(bmp: Bitmap, maxSide: Int): Bitmap {
        val longest = max(bmp.width, bmp.height)
        if (longest <= maxSide || longest <= 0) return bmp
        val ratio = maxSide.toFloat() / longest.toFloat()
        val w = max(1, (bmp.width * ratio).roundToInt())
        val h = max(1, (bmp.height * ratio).roundToInt())
        return Bitmap.createScaledBitmap(bmp, w, h, true)
    }

    private fun <T> QualityPreset.pick(fast: T, recommended: T, lossless: T): T = when (this) {
        QualityPreset.FAST_COMPRESS -> fast
        QualityPreset.RECOMMENDED -> recommended
        QualityPreset.LOSSLESS -> lossless
    }

    companion object {
        const val MAX_BATCH_FRAMES = 120
        const val MIN_SPLIT_PARTS = 2
        const val MAX_SPLIT_PARTS = 8

        const val MAX_SPLIT_SEGMENTS = 20

        /**
         * Parses semicolon-separated millisecond ranges like `"0-15000;15000-32500"`.
         * Filters invalid/malformed/reversed/zero-length ranges, caps at [MAX_SPLIT_SEGMENTS],
         * and clamps valid bounds to `[0, durationMs]`.
         */
        fun parseMediaSplitSegments(
            spec: String,
            durationMs: Long = Long.MAX_VALUE
        ): List<Pair<Long, Long>> {
            if (spec.isBlank() || durationMs <= 0L) return emptyList()
            val maxDuration = durationMs.coerceAtLeast(0L)
            return spec.split(';').mapNotNull { rawToken ->
                val token = rawToken.trim()
                if (token.isEmpty()) return@mapNotNull null
                val bounds = token.split('-')
                if (bounds.size != 2) return@mapNotNull null
                val rawStart = bounds[0].trim().toLongOrNull() ?: return@mapNotNull null
                val rawEnd = bounds[1].trim().toLongOrNull() ?: return@mapNotNull null
                if (rawStart < 0L || rawEnd < 0L) return@mapNotNull null
                val start = rawStart.coerceIn(0L, maxDuration)
                val end = rawEnd.coerceIn(0L, maxDuration)
                if (end > start) start to end else null
            }.take(MAX_SPLIT_SEGMENTS)
        }

        /**
         * Encodes millisecond ranges into `"start-end;start-end"` format, filtering invalid/reversed ranges.
         */
        fun encodeMediaSplitSegments(segments: List<Pair<Long, Long>>): String =
            segments.mapNotNull { (rawStart, rawEnd) ->
                val start = rawStart.coerceAtLeast(0L)
                if (rawEnd > start) "$start-$rawEnd" else null
            }.joinToString(";")

        /**
         * Splits `[0, durationMs]` into `parts` (clamped to `2..8`) contiguous equal-length segments
         * without Long multiplication overflow or zero-length trailing segments.
         */
        fun buildEqualSplitSegments(
            durationMs: Long,
            parts: Int
        ): List<Pair<Long, Long>> {
            if (durationMs <= 0L) return emptyList()
            val safeParts = parts.coerceIn(MIN_SPLIT_PARTS, MAX_SPLIT_PARTS)
            val quotient = durationMs / safeParts
            val remainder = durationMs % safeParts
            return buildList {
                for (i in 0 until safeParts) {
                    val start = quotient * i + (remainder * i) / safeParts
                    val end = if (i == safeParts - 1) {
                        durationMs
                    } else {
                        quotient * (i + 1) + (remainder * (i + 1)) / safeParts
                    }
                    if (end > start) {
                        add(start to end)
                    }
                }
            }
        }

        internal suspend fun decodeFramePreviewBitmap(
            sourceFile: File,
            timestampMs: Long,
            maxSidePx: Int = 480
        ): Bitmap? = withContext(Dispatchers.IO) {
            if (!sourceFile.exists()) return@withContext null
            val clampedMax = maxSidePx.coerceIn(64, 1920)
            val safeMs = timestampMs.coerceAtLeast(0L)
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(sourceFile.absolutePath)
                val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
                val effectiveMs = if (durationMs > 0L) {
                    safeMs.coerceAtMost((durationMs - 10L).coerceAtLeast(0L))
                } else {
                    safeMs
                }
                ensureActive()
                val rawBmp = retriever.getFrameAtTime(
                    effectiveMs * 1000L,
                    MediaMetadataRetriever.OPTION_CLOSEST
                ) ?: retriever.getFrameAtTime(
                    effectiveMs * 1000L,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC
                ) ?: return@withContext null
                val longest = max(rawBmp.width, rawBmp.height)
                val scaled = if (longest > clampedMax && longest > 0) {
                    val ratio = clampedMax.toFloat() / longest.toFloat()
                    val w = max(1, (rawBmp.width * ratio).roundToInt())
                    val h = max(1, (rawBmp.height * ratio).roundToInt())
                    Bitmap.createScaledBitmap(rawBmp, w, h, true)
                } else {
                    rawBmp
                }
                if (scaled !== rawBmp) {
                    rawBmp.recycle()
                }
                try {
                    ensureActive()
                    scaled
                } catch (cancel: CancellationException) {
                    scaled.recycle()
                    throw cancel
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Throwable) {
                null
            } finally {
                runCatching { retriever.release() }
            }
        }

        internal fun formatFfmpegSeconds(ms: Long): String {
            val safe = ms.coerceAtLeast(0L)
            return String.format(Locale.US, "%.3f", safe / 1000.0)
        }

        internal fun escapeConcatFilePath(path: String): String {
            if (path.indexOf('\n') >= 0 || path.indexOf('\r') >= 0 || path.indexOf('\u0000') >= 0) {
                throw ConversionException(ConversionError.InvalidParameters("Invalid path character in concat list"))
            }
            return path.replace("'", "'\\''")
        }

        /**
         * Formats milliseconds into concise human-readable timestamps (`MM:SS.s` or `H:MM:SS.s`).
         */
        fun formatDurationMs(ms: Long): String {
            val safe = ms.coerceAtLeast(0L)
            val totalTenths = (safe / 100L)
            val tenths = (totalTenths % 10L).toInt()
            val totalSec = totalTenths / 10L
            val sec = (totalSec % 60L).toInt()
            val min = ((totalSec / 60L) % 60L).toInt()
            val hrs = (totalSec / 3600L).toInt()
            return if (hrs > 0) {
                String.format(Locale.US, "%d:%02d:%02d.%d", hrs, min, sec, tenths)
            } else {
                String.format(Locale.US, "%02d:%02d.%d", min, sec, tenths)
            }
        }

        /**
         * Parses `"SS"`, `"SS.s"`, `"MM:SS"`, `"MM:SS.s"`, or `"HH:MM:SS.s"` into milliseconds.
         */
        fun parseTimestampToMs(raw: String): Long? {
            val cleaned = raw.trim().replace('：', ':')
            if (cleaned.isEmpty()) return null
            val parts = cleaned.split(':')
            return when (parts.size) {
                1 -> parts[0].toDoubleOrNull()?.takeIf { it >= 0.0 }?.let { (it * 1000.0).roundToInt().toLong() }
                2 -> {
                    val m = parts[0].toLongOrNull()?.takeIf { it >= 0L } ?: return null
                    val s = parts[1].toDoubleOrNull()?.takeIf { it >= 0.0 && it < 60.0 } ?: return null
                    m * 60_000L + (s * 1000.0).roundToInt().toLong()
                }
                3 -> {
                    val h = parts[0].toLongOrNull()?.takeIf { it >= 0L } ?: return null
                    val m = parts[1].toLongOrNull()?.takeIf { it in 0L..59L } ?: return null
                    val s = parts[2].toDoubleOrNull()?.takeIf { it >= 0.0 && it < 60.0 } ?: return null
                    h * 3_600_000L + m * 60_000L + (s * 1000.0).roundToInt().toLong()
                }
                else -> null
            }
        }
    }
}
