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
import com.arthenica.ffmpegkit.FFprobeKit
import com.arthenica.ffmpegkit.LogCallback
import com.arthenica.ffmpegkit.ReturnCode
import com.arthenica.ffmpegkit.StatisticsCallback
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
        onProgress: (Float) -> Unit
    ): Int = withContext(Dispatchers.IO) {
        onProgress(0.08f)
        val maxSide = quality.pick(960, 1280, 1920)
        val jpegQuality = quality.pick(80, 90, 96)

        val retriever = MediaMetadataRetriever()
        var capturedCount = try {
            retriever.setDataSource(sourceFile.absolutePath)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
            val stepMs = max(1000L, durationMs / 36L)
            val timestampsMs = if (durationMs <= 1000L) {
                listOf(0L)
            } else {
                buildList {
                    var t = 0L
                    while (t < durationMs && size < 40) {
                        add(t)
                        t += stepMs
                    }
                }
            }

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
                            val name = "frame_${String.format(Locale.US, "%03d", written + 1)}.jpg"
                            zos.putNextEntry(ZipEntry(name))
                            scaled.compress(Bitmap.CompressFormat.JPEG, jpegQuality, zos)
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
            capturedCount = extractFramesViaFfmpegFallback(sourceFile, maxSide, quality, outputZip, onProgress)
        }

        require(capturedCount > 0) { "未能从该视频提取到有效关键帧" }
        onProgress(0.96f)
        capturedCount
    }

    private suspend fun extractFramesViaFfmpegFallback(
        sourceFile: File,
        maxSide: Int,
        quality: QualityPreset,
        outputZip: File,
        onProgress: (Float) -> Unit
    ): Int {
        val tempDir = File(outputZip.parentFile ?: sourceFile.parentFile, "frames_${System.nanoTime()}").apply { mkdirs() }
        try {
            val info = runCatching {
                FFprobeKit.getMediaInformation(sourceFile.absolutePath).mediaInformation
            }.getOrNull()
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            val durationSec = info?.duration?.toDoubleOrNull()?.takeIf { it > 0.0 } ?: 10.0
            val targetFps = (36.0 / durationSec).coerceIn(0.05, 1.0)
            val pattern = File(tempDir, "frame_%03d.jpg").absolutePath
            val qScale = quality.pick("5", "3", "2")
            val vf = "fps=${String.format(Locale.US, "%.4f", targetFps)}," +
                "scale='if(gte(iw,ih),min($maxSide,iw),-2)':'if(gte(iw,ih),-2,min($maxSide,ih))'"
            val args = arrayOf(
                "-hide_banner", "-y",
                "-i", sourceFile.absolutePath,
                "-map", "0:v:0", "-an", "-sn",
                "-vf", vf,
                "-frames:v", "40",
                "-q:v", qScale,
                pattern
            )
            val returnCode = suspendCancellableCoroutine { cont ->
                val session: FFmpegSession = FFmpegKit.executeWithArgumentsAsync(
                    args,
                    FFmpegSessionCompleteCallback { finished ->
                        if (cont.isActive) cont.resume(finished.returnCode)
                    },
                    LogCallback { },
                    StatisticsCallback { }
                )
                cont.invokeOnCancellation { FFmpegKit.cancel(session.sessionId) }
            }
            if (ReturnCode.isCancel(returnCode)) {
                outputZip.delete()
                throw CancellationException("抽帧已取消")
            }
            if (!ReturnCode.isSuccess(returnCode)) return 0
            val frames = tempDir.listFiles { f -> f.isFile && f.name.endsWith(".jpg") }
                ?.sortedBy { it.name }
                .orEmpty()
            if (frames.isEmpty()) return 0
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
        val info = runCatching {
            com.arthenica.ffmpegkit.FFprobeKit.getMediaInformation(sourceFile.absolutePath).mediaInformation
        }.getOrNull()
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

        // Hard burn-in via libass subtitles filter (using system NotoSansCJK fonts for CJK readability)
        val escapedPath = escapeSubtitleFilterPath(subtitleFile.absolutePath)
        val subFilter = "subtitles='$escapedPath':fontsdir=/system/fonts"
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
    }

    suspend fun probeMediaDurationMs(file: File): Long = withContext(Dispatchers.IO) {
        if (!file.exists()) return@withContext 0L
        val fromRetriever = probeDurationSecFallback(file)
        if (fromRetriever > 0.05) return@withContext (fromRetriever * 1000.0).roundToInt().toLong()
        val info = runCatching {
            com.arthenica.ffmpegkit.FFprobeKit.getMediaInformation(file.absolutePath).mediaInformation
        }.getOrNull()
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
            else -> throw IllegalArgumentException("裁剪结束时间必须大于开始时间")
        }
        val clipDurationMs = resolvedEnd - safeStart
        require(clipDurationMs >= 100L) { "裁剪片段时长不能小于 0.1 秒" }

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

        val hasAudio = runCatching {
            FFprobeKit.getMediaInformation(sourceFile.absolutePath).mediaInformation?.streams
                ?.any { it.type.equals("audio", ignoreCase = true) }
        }.getOrNull() != false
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
        require(sources.size >= 2) { "至少需要 2 个音视频文件才能拼接合并" }
        onProgress(0.05f)

        val probes = sources.map { file ->
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            val info = runCatching {
                com.arthenica.ffmpegkit.FFprobeKit.getMediaInformation(file.absolutePath).mediaInformation
            }.getOrNull()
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
            val anyHasAudio = probes.any { it.hasAudio }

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
            probes.forEachIndexed { idx, clip ->
                filterParts.append(
                    "[$idx:v]scale=$targetW:$targetH:force_original_aspect_ratio=decrease," +
                        "pad=$targetW:$targetH:(ow-iw)/2:(oh-ih)/2:black,setsar=1,fps=30,format=yuv420p[v$idx];"
                )
                concatInputs.append("[v$idx]")
                if (anyHasAudio) {
                    if (clip.hasAudio) {
                        filterParts.append("[$idx:a]aformat=sample_fmts=fltp:sample_rates=44100:channel_layouts=stereo[a$idx];")
                    } else {
                        val durSec = formatFfmpegSeconds(clip.durationMs)
                        filterParts.append("anullsrc=channel_layout=stereo:sample_rate=44100,atrim=duration=$durSec[a$idx];")
                    }
                    concatInputs.append("[a$idx]")
                }
            }
            if (anyHasAudio) {
                filterParts.append("${concatInputs}concat=n=${probes.size}:v=1:a=1[vout][aout]")
            } else {
                filterParts.append("${concatInputs}concat=n=${probes.size}:v=1:a=0[vout]")
            }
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
                        args = inputArgs + listOf("-filter_complex", filterParts.toString()) + mapOut + listOf(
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
                        args = inputArgs + listOf("-filter_complex", filterParts.toString()) + mapOut + listOf(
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

    internal fun escapeSubtitleFilterPath(path: String): String = path
        .replace("\\", "\\\\")
        .replace(":", "\\:")
        .replace("'", "\\'")
        .replace("[", "\\[")
        .replace("]", "\\]")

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
                videoFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE).coerceAtLeast(2 * 1024 * 1024)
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
        internal fun formatFfmpegSeconds(ms: Long): String {
            val safe = ms.coerceAtLeast(0L)
            return String.format(Locale.US, "%.3f", safe / 1000.0)
        }

        internal fun escapeConcatFilePath(path: String): String =
            path.replace("'", "'\\''")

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
