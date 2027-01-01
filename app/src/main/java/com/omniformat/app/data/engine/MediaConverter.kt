package com.omniformat.app.data.engine

import android.os.SystemClock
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
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

/**
 * Audio / video engine on top of FFmpegKit.
 *
 * Video is encoded to H.264 with the device's hardware encoder (`h264_mediacodec`); when the
 * device refuses that configuration a second pixel layout is tried, and finally FFmpeg's
 * built-in MPEG-4 encoder so a conversion never fails only because of the hardware.
 */
@Singleton
class MediaConverter @Inject constructor() {

    /** One way of producing the output; several are tried in order. */
    data class CommandPlan(val label: String, val args: List<String>)

    private sealed interface Outcome {
        data class Success(val ffmpegOutput: String) : Outcome
        data object Cancelled : Outcome
        data class Failure(val message: String) : Outcome
    }

    private data class ProbedMediaInfo(
        val durationMs: Long,
        val hasAudioStream: Boolean?,
        val hasVideoStream: Boolean?,
        val videoCodec: String? = null,
        val audioCodec: String? = null,
        val subtitleCodecs: List<String> = emptyList()
    )

    /**
     * Converts [source] into [output]. Returns the label of the plan that succeeded
     * (for example `h264_mediacodec`), useful for logs and tests.
     */
    suspend fun convert(
        source: File,
        sourceFormat: FileFormat,
        targetFormat: FileFormat,
        quality: QualityPreset,
        output: File,
        animatedFps: Int = 0,
        animatedMaxWidth: Int = 0,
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
        onProgress(0.03f)
        if ((sourceFormat.category == MediaCategory.VIDEO || sourceFormat == FileFormat.GIF || sourceFormat == FileFormat.APNG) &&
            targetFormat == FileFormat.WEBP
        ) {
            AnimatedWebpEncoder.convertToAnimatedWebp(
                sourceFile = source,
                sourceFormat = sourceFormat,
                quality = quality,
                outputFile = output,
                fpsOverride = animatedFps,
                maxSideOverride = animatedMaxWidth,
                onProgress = onProgress
            )
            return@withContext "animated-webp"
        }

        val probed = probeMediaInfo(source)
        if (sourceFormat.category == MediaCategory.VIDEO &&
            targetFormat.category == MediaCategory.AUDIO &&
            probed.hasAudioStream == false
        ) {
            throw IllegalArgumentException("当前视频不包含音轨，无法提取音频")
        }
        if (sourceFormat.category == MediaCategory.VIDEO &&
            targetFormat.category == MediaCategory.SUBTITLE
        ) {
            if (probed.subtitleCodecs.isEmpty()) {
                throw IllegalArgumentException("当前视频未包含内嵌字幕轨，无法提取字幕")
            }
            val firstSub = probed.subtitleCodecs.first().lowercase()
            if (firstSub in BITMAP_SUBTITLE_CODECS) {
                throw UnsupportedOperationException("该视频内嵌的是图片字幕（$firstSub），暂不支持直接导出为纯文本字幕")
            }
        }
        val clampedSpeed = mediaSpeed.coerceIn(0.5f, 2.0f)
        val effectiveDurationMs = if (probed.durationMs > 0L && kotlin.math.abs(clampedSpeed - 1.0f) >= 0.01f &&
            (targetFormat.category == MediaCategory.AUDIO || targetFormat.category == MediaCategory.VIDEO)
        ) {
            (probed.durationMs / clampedSpeed).toLong().coerceAtLeast(100L)
        } else {
            probed.durationMs
        }
        val plans = buildPlans(
            source = source,
            sourceFormat = sourceFormat,
            targetFormat = targetFormat,
            quality = quality,
            output = output,
            probedVideoCodec = probed.videoCodec,
            probedAudioCodec = probed.audioCodec,
            animatedFps = animatedFps,
            animatedMaxWidth = animatedMaxWidth,
            mediaSpeed = mediaSpeed,
            mediaVolumePercent = mediaVolumePercent,
            audioFadeInSec = audioFadeInSec,
            audioFadeOutSec = audioFadeOutSec,
            audioNormalizeLoudness = audioNormalizeLoudness,
            audioDenoise = audioDenoise,
            videoRotation = videoRotation,
            videoCropAspect = videoCropAspect,
            expectedOutputDurationMs = effectiveDurationMs,
            hasAudioStream = probed.hasAudioStream != false
        )
        require(plans.isNotEmpty()) {
            "音视频引擎不支持 ${sourceFormat.label} → ${targetFormat.label}"
        }
        executePlans(
            source = source,
            plans = plans,
            output = output,
            onProgress = onProgress,
            durationMsOverride = effectiveDurationMs,
            expectVideoStream = targetFormat.category == MediaCategory.VIDEO
        )
    }

    internal suspend fun executePlans(
        source: File,
        plans: List<CommandPlan>,
        output: File,
        onProgress: (Float) -> Unit,
        durationMsOverride: Long? = null,
        expectVideoStream: Boolean = false
    ): String = withContext(Dispatchers.IO) {
        val durationMs = durationMsOverride ?: probeMediaInfo(source).durationMs
        var lastError = "未知错误"
        for (plan in plans) {
            output.delete()
            when (val outcome = runFfmpeg(plan.args, durationMs, onProgress)) {
                is Outcome.Success -> {
                    if (output.exists() && output.length() > 0L) {
                        val videoOk = !expectVideoStream || verifyVideoOutputValid(output, outcome.ffmpegOutput)
                        if (videoOk) {
                            onProgress(0.96f)
                            return@withContext plan.label
                        }
                        lastError = "编码器 ${plan.label} 未输出有效视频帧"
                    } else {
                        lastError = "FFmpeg 未生成输出文件"
                    }
                }
                Outcome.Cancelled -> {
                    output.delete()
                    throw CancellationException("转换已取消")
                }
                is Outcome.Failure -> lastError = outcome.message
            }
        }
        output.delete()
        throw IllegalStateException("音视频转码失败：$lastError")
    }

    /**
     * Builds the unified audio DSP filter chain in optimal studio order:
     * `atempo` (time stretch) -> `highpass/lowpass/afftdn` (meeting voice denoise BEFORE leveling!)
     * -> `loudnorm` (EBU R128 loudness leveling before fades!) -> `volume` (user gain) ->
     * `afade=in` -> `afade=out` (clamped dynamically to <= 45% of duration so short clips never
     * trigger negative start times in FFmpeg).
     */
    internal fun buildAudioSpeedVolumeFilter(
        speed: Float,
        volumePercent: Int,
        fadeInSec: Float = 0f,
        fadeOutSec: Float = 0f,
        normalizeLoudness: Boolean = false,
        denoise: Boolean = false,
        expectedOutputDurationMs: Long = -1L
    ): String? {
        val clampedSpeed = speed.coerceIn(0.5f, 2.0f)
        val clampedVol = volumePercent.coerceIn(0, 200)
        val safeFadeIn = fadeInSec.takeIf { it.isFinite() }?.coerceIn(0f, 5f) ?: 0f
        val safeFadeOut = fadeOutSec.takeIf { it.isFinite() }?.coerceIn(0f, 5f) ?: 0f
        val parts = mutableListOf<String>()
        if (kotlin.math.abs(clampedSpeed - 1.0f) >= 0.01f) {
            parts += String.format(java.util.Locale.US, "atempo=%.3f", clampedSpeed)
        }
        if (denoise) {
            // Cut <85 Hz AC hum/rumble and >7.8 kHz hiss, then run FFT adaptive noise reduction
            parts += "highpass=f=85,lowpass=f=7800,afftdn=nr=14:nf=-25:tn=1"
        }
        if (normalizeLoudness) {
            parts += "loudnorm=I=-16:TP=-1.5:LRA=11"
        }
        if (clampedVol != 100) {
            val gain = clampedVol / 100.0
            parts += String.format(java.util.Locale.US, "volume=%.3f", gain)
        }
        val durationSec = if (expectedOutputDurationMs > 0L) expectedOutputDurationMs / 1000.0 else -1.0
        if (safeFadeIn >= 0.05f) {
            val effIn = if (durationSec > 0.0) {
                minOf(safeFadeIn.toDouble(), durationSec * 0.45)
            } else {
                safeFadeIn.toDouble()
            }
            if (effIn >= 0.05) {
                parts += String.format(java.util.Locale.US, "afade=t=in:st=0:d=%.3f", effIn)
            }
        }
        if (safeFadeOut >= 0.05f && durationSec > 0.20) {
            val effOut = minOf(safeFadeOut.toDouble(), durationSec * 0.45)
            if (effOut >= 0.05) {
                val startSec = (durationSec - effOut).coerceAtLeast(0.0)
                parts += String.format(java.util.Locale.US, "afade=t=out:st=%.3f:d=%.3f", startSec, effOut)
            }
        }
        return parts.takeIf { it.isNotEmpty() }?.joinToString(",")
    }

    /**
     * Builds video rotation + centered even-aligned aspect-ratio crop filter chain.
     * Rotation always runs BEFORE aspect crop so rotated portrait/landscape clips crop to the
     * visually intended aspect ratio, and `trunc(.../2)*2` guarantees even dimensions for H.264.
     */
    internal fun buildVideoTransformFilter(
        rotation: VideoRotationOption,
        cropAspect: VideoCropAspect
    ): String? {
        val parts = mutableListOf<String>()
        when (rotation) {
            VideoRotationOption.NONE -> Unit
            VideoRotationOption.ROTATE_90_CW -> parts += "transpose=1"
            VideoRotationOption.ROTATE_90_CCW -> parts += "transpose=2"
            VideoRotationOption.ROTATE_180 -> parts += "transpose=1,transpose=1"
        }
        if (cropAspect != VideoCropAspect.NONE && cropAspect.ratioWidth > 0 && cropAspect.ratioHeight > 0) {
            val rw = cropAspect.ratioWidth
            val rh = cropAspect.ratioHeight
            parts += "crop='max(2,trunc(min(iw,ih*$rw/$rh)/2)*2)':'max(2,trunc(min(ih,iw*$rh/$rw)/2)*2)'"
        }
        return parts.takeIf { it.isNotEmpty() }?.joinToString(",")
    }

    internal fun buildVideoSpeedFilter(speed: Float): String? {
        val clampedSpeed = speed.coerceIn(0.5f, 2.0f)
        if (kotlin.math.abs(clampedSpeed - 1.0f) < 0.01f) return null
        val ptsFactor = 1.0 / clampedSpeed.toDouble()
        return String.format(java.util.Locale.US, "setpts=%.5f*PTS", ptsFactor)
    }

    fun buildPlans(
        source: File,
        sourceFormat: FileFormat,
        targetFormat: FileFormat,
        quality: QualityPreset,
        output: File,
        probedVideoCodec: String? = null,
        probedAudioCodec: String? = null,
        animatedFps: Int = 0,
        animatedMaxWidth: Int = 0,
        mediaSpeed: Float = 1.0f,
        mediaVolumePercent: Int = 100,
        audioFadeInSec: Float = 0f,
        audioFadeOutSec: Float = 0f,
        audioNormalizeLoudness: Boolean = false,
        audioDenoise: Boolean = false,
        videoRotation: VideoRotationOption = VideoRotationOption.NONE,
        videoCropAspect: VideoCropAspect = VideoCropAspect.NONE,
        expectedOutputDurationMs: Long = -1L,
        hasAudioStream: Boolean = true
    ): List<CommandPlan> {
        val input = listOf("-hide_banner", "-y", "-i", source.absolutePath)
        val out = output.absolutePath

        return when (targetFormat.category) {
            MediaCategory.AUDIO -> {
                val audioFilter = buildAudioSpeedVolumeFilter(
                    speed = mediaSpeed,
                    volumePercent = mediaVolumePercent,
                    fadeInSec = audioFadeInSec,
                    fadeOutSec = audioFadeOutSec,
                    normalizeLoudness = audioNormalizeLoudness,
                    denoise = audioDenoise,
                    expectedOutputDurationMs = expectedOutputDurationMs
                )?.let { listOf("-af", it) }.orEmpty()
                listOf(
                    CommandPlan(
                        label = "audio-${targetFormat.id}",
                        args = input + audioOnlyArgs() + audioFilter + audioCodecArgs(targetFormat, quality) + out
                    )
                )
            }

            MediaCategory.VIDEO -> videoPlans(
                input = input,
                sourceFormat = sourceFormat,
                targetFormat = targetFormat,
                quality = quality,
                out = out,
                probedVideoCodec = probedVideoCodec,
                probedAudioCodec = probedAudioCodec,
                mediaSpeed = mediaSpeed,
                mediaVolumePercent = mediaVolumePercent,
                audioFadeInSec = audioFadeInSec,
                audioFadeOutSec = audioFadeOutSec,
                audioNormalizeLoudness = audioNormalizeLoudness,
                audioDenoise = audioDenoise,
                videoRotation = videoRotation,
                videoCropAspect = videoCropAspect,
                expectedOutputDurationMs = expectedOutputDurationMs,
                hasAudioStream = hasAudioStream
            )

            MediaCategory.IMAGE -> when (targetFormat) {
                FileFormat.GIF -> listOf(
                    CommandPlan("gif-palette", input + gifArgs(quality, animatedFps, animatedMaxWidth) + out)
                )
                FileFormat.APNG -> listOf(
                    CommandPlan("apng", input + apngArgs(quality, animatedFps, animatedMaxWidth) + out)
                )
                else -> emptyList()
            }

            MediaCategory.SUBTITLE -> if (sourceFormat.category == MediaCategory.VIDEO) {
                subtitleExtractPlans(input, targetFormat, out)
            } else emptyList()

            MediaCategory.DOCUMENT,
            MediaCategory.DATA,
            MediaCategory.ARCHIVE,
            MediaCategory.FONT -> emptyList()
        }
    }

    /**
     * Decodes a raster/still image via FFmpeg (used as fallback for TIFF or ZIP-compressed PSD)
     * or encodes a single frame to a still format such as TIFF.
     */
    suspend fun transcodeSingleImageFrame(
        source: File,
        output: File,
        extraArgs: List<String> = emptyList()
    ) = withContext(Dispatchers.IO) {
        output.delete()
        val args = listOf("-hide_banner", "-y", "-i", source.absolutePath, "-frames:v", "1") +
            extraArgs + output.absolutePath
        when (val outcome = runFfmpeg(args, durationMs = -1L, onProgress = {})) {
            is Outcome.Success -> {
                if (!output.exists() || output.length() <= 0L) {
                    output.delete()
                    throw IllegalStateException("FFmpeg 图像转码未生成有效文件")
                }
            }
            Outcome.Cancelled -> {
                output.delete()
                throw CancellationException("转换已取消")
            }
            is Outcome.Failure -> {
                output.delete()
                throw IllegalStateException("图像转码失败：${outcome.message}")
            }
        }
    }

    // ---------------------------------------------------------------- audio

    private fun audioOnlyArgs(): List<String> = listOf(
        "-map", "0:a:0", "-vn", "-sn", "-dn", "-map_metadata", "0"
    )

    private fun audioCodecArgs(target: FileFormat, quality: QualityPreset): List<String> = when (target) {
        FileFormat.MP3 -> listOf(
            "-c:a", "libmp3lame",
            "-b:a", quality.pick("128k", "192k", "320k"),
            "-id3v2_version", "3"
        )
        FileFormat.AAC -> listOf(
            "-c:a", "aac",
            "-b:a", quality.pick("96k", "160k", "256k")
        )
        FileFormat.M4A -> listOf(
            "-c:a", "aac",
            "-b:a", quality.pick("96k", "160k", "256k"),
            "-movflags", "+faststart"
        )
        FileFormat.OGG -> listOf(
            "-c:a", "libvorbis",
            "-q:a", quality.pick("3", "5", "8")
        )
        FileFormat.OPUS -> listOf(
            "-c:a", "libopus",
            "-b:a", quality.pick("64k", "128k", "256k"),
            "-vbr", "on"
        )
        FileFormat.FLAC -> listOf(
            "-c:a", "flac",
            "-compression_level", quality.pick("2", "5", "8")
        )
        FileFormat.WAV -> pcmCodecArgs("pcm_s16le", quality)
        FileFormat.AIFF -> pcmCodecArgs("pcm_s16be", quality)
        FileFormat.AMR -> listOf(
            "-c:a", "libopencore_amrnb",
            "-ac", "1",
            "-ar", "8000",
            "-b:a", quality.pick("7.4k", "10.2k", "12.2k")
        )
        FileFormat.AC3 -> listOf(
            "-c:a", "ac3",
            "-b:a", quality.pick("192k", "384k", "640k")
        )
        FileFormat.WMA -> listOf(
            "-c:a", "wmav2",
            "-b:a", quality.pick("96k", "160k", "320k"),
            "-ar", "44100"
        )
        else -> throw IllegalArgumentException("不支持的音频输出格式: ${target.label}")
    }

    private fun pcmCodecArgs(codec: String, quality: QualityPreset): List<String> = when (quality) {
        QualityPreset.FAST_COMPRESS -> listOf("-c:a", codec, "-ar", "22050")
        QualityPreset.RECOMMENDED -> listOf("-c:a", codec, "-ar", "44100")
        QualityPreset.LOSSLESS -> listOf("-c:a", codec)
    }

    // ---------------------------------------------------------------- video

    private fun videoPlans(
        input: List<String>,
        sourceFormat: FileFormat,
        targetFormat: FileFormat,
        quality: QualityPreset,
        out: String,
        probedVideoCodec: String? = null,
        probedAudioCodec: String? = null,
        mediaSpeed: Float = 1.0f,
        mediaVolumePercent: Int = 100,
        audioFadeInSec: Float = 0f,
        audioFadeOutSec: Float = 0f,
        audioNormalizeLoudness: Boolean = false,
        audioDenoise: Boolean = false,
        videoRotation: VideoRotationOption = VideoRotationOption.NONE,
        videoCropAspect: VideoCropAspect = VideoCropAspect.NONE,
        expectedOutputDurationMs: Long = -1L,
        hasAudioStream: Boolean = true
    ): List<CommandPlan> {
        val longestSide = quality.pick(1280, 1920, 3840)
        val bitrate = quality.pick("2500k", "6M", "16M")
        val fpsFilter = if (sourceFormat == FileFormat.GIF || sourceFormat == FileFormat.APNG) "fps=25," else ""
        val videoTransformFilter = buildVideoTransformFilter(videoRotation, videoCropAspect)
        val videoSpeedFilter = buildVideoSpeedFilter(mediaSpeed)
        val audioFilter = if (hasAudioStream) {
            buildAudioSpeedVolumeFilter(
                speed = mediaSpeed,
                volumePercent = mediaVolumePercent,
                fadeInSec = audioFadeInSec,
                fadeOutSec = audioFadeOutSec,
                normalizeLoudness = audioNormalizeLoudness,
                denoise = audioDenoise,
                expectedOutputDurationMs = expectedOutputDurationMs
            )
        } else {
            null
        }
        val audioFilterArgs = audioFilter?.let { listOf("-af", it) }.orEmpty()
        val hasMediaEffect = videoTransformFilter != null || videoSpeedFilter != null || audioFilter != null
        val scaleFilter = buildString {
            append(fpsFilter)
            if (videoTransformFilter != null) {
                append(videoTransformFilter).append(',')
            }
            if (videoSpeedFilter != null) {
                append(videoSpeedFilter).append(',')
            }
            append("scale='if(gte(iw,ih),min($longestSide,iw),-2)':'if(gte(iw,ih),-2,min($longestSide,ih))'")
            // Hardware encoders require even dimensions.
            append(",scale=trunc(iw/2)*2:trunc(ih/2)*2,setsar=1")
        }
        val mapping = listOf("-map", "0:v:0", "-map", "0:a:0?", "-sn", "-dn", "-map_metadata", "0")
        val reencodeMapping = mapping + listOf("-metadata:s:v:0", "rotate=0")
        val aacAudio = audioFilterArgs + listOf("-c:a", "aac", "-b:a", quality.pick("128k", "160k", "256k"))
        val mp3Audio = audioFilterArgs + listOf("-c:a", "libmp3lame", "-b:a", quality.pick("128k", "192k", "256k"), "-ar", "44100")

        val plans = mutableListOf<CommandPlan>()
        val isContainerSwap = !hasMediaEffect &&
            sourceFormat.category == MediaCategory.VIDEO &&
            sourceFormat != targetFormat &&
            quality == QualityPreset.LOSSLESS
        if (isContainerSwap && targetFormat in REMUX_COMPATIBLE_CONTAINERS &&
            isRemuxCompatible(targetFormat, probedVideoCodec, probedAudioCodec)
        ) {
            val bsfArgs = if (targetFormat == FileFormat.TS) {
                when (probedVideoCodec?.lowercase()) {
                    "h264" -> listOf("-bsf:v", "h264_mp4toannexb")
                    "hevc" -> listOf("-bsf:v", "hevc_mp4toannexb")
                    else -> emptyList()
                }
            } else emptyList()
            plans += CommandPlan(
                label = "remux-copy-${targetFormat.id}",
                args = input + mapping + listOf("-c", "copy") + bsfArgs + containerMuxArgs(targetFormat) + out
            )
        }

        fun mediacodecH264(pixFmt: String, audioArgs: List<String>, containerArgs: List<String>) = CommandPlan(
            label = "h264_mediacodec/${targetFormat.id}/$pixFmt",
            args = input + reencodeMapping + listOf(
                "-vf", "$scaleFilter,format=$pixFmt",
                "-c:v", "h264_mediacodec",
                "-pix_fmt", pixFmt,
                "-b:v", bitrate,
                "-g", "60"
            ) + audioArgs + containerArgs + out
        )

        fun softwarePlan(
            label: String,
            videoArgs: List<String>,
            audioArgs: List<String>,
            containerArgs: List<String>
        ) = CommandPlan(
            label = label,
            args = input + reencodeMapping + listOf("-vf", "$scaleFilter,format=yuv420p") +
                videoArgs + listOf("-pix_fmt", "yuv420p") + audioArgs + containerArgs + out
        )

        val x264Args = listOf(
            "-c:v", "libx264",
            "-preset", quality.pick("ultrafast", "veryfast", "fast"),
            "-crf", quality.pick("26", "22", "18"),
            "-g", "60"
        )
        val mpeg4Args = listOf("-c:v", "mpeg4", "-q:v", quality.pick("6", "4", "2"))

        when (targetFormat) {
            FileFormat.MP4, FileFormat.MOV, FileFormat.MKV, FileFormat.THREE_GP -> {
                val containerArgs = containerMuxArgs(targetFormat)
                plans += mediacodecH264("nv12", aacAudio, containerArgs)
                plans += mediacodecH264("yuv420p", aacAudio, containerArgs)
                plans += softwarePlan("libx264-${targetFormat.id}", x264Args, aacAudio, containerArgs)
                plans += softwarePlan("mpeg4-${targetFormat.id}", mpeg4Args, aacAudio, containerArgs)
            }
            FileFormat.AVI -> {
                val containerArgs = containerMuxArgs(FileFormat.AVI)
                plans += mediacodecH264("nv12", mp3Audio, containerArgs)
                plans += softwarePlan("libx264-avi", x264Args, mp3Audio, containerArgs)
                plans += softwarePlan("mpeg4-avi", mpeg4Args, mp3Audio, containerArgs)
            }
            FileFormat.TS -> {
                val containerArgs = containerMuxArgs(FileFormat.TS)
                plans += mediacodecH264("nv12", aacAudio, containerArgs)
                plans += mediacodecH264("yuv420p", aacAudio, containerArgs)
                plans += softwarePlan("libx264-ts", x264Args, aacAudio, containerArgs)
                plans += softwarePlan(
                    "mpeg2video-ts",
                    listOf("-c:v", "mpeg2video", "-b:v", bitrate, "-g", "30"),
                    audioFilterArgs + listOf("-c:a", "mp2", "-b:a", "192k"),
                    containerArgs
                )
            }
            FileFormat.FLV -> {
                val containerArgs = containerMuxArgs(FileFormat.FLV)
                val flvAac = audioFilterArgs + listOf("-c:a", "aac", "-b:a", quality.pick("96k", "128k", "192k"), "-ar", "44100")
                plans += mediacodecH264("nv12", flvAac, containerArgs)
                plans += softwarePlan("libx264-flv", x264Args, flvAac, containerArgs)
                plans += softwarePlan(
                    "flv1-flv",
                    listOf("-c:v", "flv", "-b:v", bitrate),
                    mp3Audio,
                    containerArgs
                )
            }
            FileFormat.WMV -> {
                plans += softwarePlan(
                    "wmv2-wmv",
                    listOf("-c:v", "wmv2", "-b:v", bitrate),
                    audioFilterArgs + listOf("-c:a", "wmav2", "-b:a", quality.pick("96k", "160k", "256k"), "-ar", "44100"),
                    listOf("-f", "asf")
                )
            }
            FileFormat.WEBM -> {
                val opusAudio = audioFilterArgs + listOf("-c:a", "libopus", "-ar", "48000", "-b:a", quality.pick("96k", "128k", "192k"))
                listOf("vp8_mediacodec", "vp9_mediacodec").forEach { codec ->
                    listOf("nv12", "yuv420p").forEach { pixFmt ->
                        plans += CommandPlan(
                            label = "$codec/webm/$pixFmt",
                            args = input + mapping + listOf(
                                "-vf", "$scaleFilter,format=$pixFmt",
                                "-c:v", codec,
                                "-pix_fmt", pixFmt,
                                "-b:v", bitrate,
                                "-g", "60"
                            ) + opusAudio + listOf("-f", "webm") + out
                        )
                    }
                }
                // Software fallbacks for devices without hardware VP8/VP9 MediaCodec encoders
                plans += softwarePlan(
                    "libvpx-webm",
                    listOf("-c:v", "libvpx", "-b:v", bitrate, "-deadline", "realtime", "-cpu-used", "4"),
                    opusAudio,
                    listOf("-f", "webm")
                )
                plans += softwarePlan(
                    "libvpx-vp9-webm",
                    listOf("-c:v", "libvpx-vp9", "-b:v", bitrate, "-deadline", "realtime", "-cpu-used", "4"),
                    opusAudio,
                    listOf("-f", "webm")
                )
            }
            else -> Unit
        }
        return plans
    }

    internal fun containerMuxArgs(target: FileFormat): List<String> = when (target) {
        FileFormat.MP4 -> listOf("-movflags", "+faststart")
        FileFormat.MOV -> listOf("-f", "mov", "-movflags", "+faststart")
        FileFormat.MKV -> listOf("-f", "matroska")
        FileFormat.AVI -> listOf("-f", "avi")
        FileFormat.TS -> listOf("-f", "mpegts")
        FileFormat.FLV -> listOf("-f", "flv")
        FileFormat.THREE_GP -> listOf("-f", "3gp")
        FileFormat.WMV -> listOf("-f", "asf")
        FileFormat.WEBM -> listOf("-f", "webm")
        else -> emptyList()
    }

    private fun isRemuxCompatible(target: FileFormat, videoCodec: String?, audioCodec: String?): Boolean {
        val v = videoCodec?.lowercase() ?: return true
        val a = audioCodec?.lowercase()
        return when (target) {
            FileFormat.MP4, FileFormat.MOV ->
                v in setOf("h264", "hevc", "mpeg4", "av1") &&
                    (a == null || a in setOf("aac", "mp3", "ac3", "alac", "opus"))
            FileFormat.TS ->
                v in setOf("h264", "hevc", "mpeg2video") &&
                    (a == null || a in setOf("aac", "mp3", "ac3", "mp2"))
            FileFormat.THREE_GP ->
                v in setOf("h264", "mpeg4", "h263") &&
                    (a == null || a in setOf("aac", "amr_nb", "amr_wb"))
            FileFormat.MKV -> true
            else -> false
        }
    }

    private fun gifArgs(
        quality: QualityPreset,
        fpsOverride: Int = 0,
        maxSideOverride: Int = 0
    ): List<String> {
        val fps = if (fpsOverride > 0) fpsOverride.coerceIn(5, 24) else quality.pick(10, 12, 15)
        val side = if (maxSideOverride > 0) maxSideOverride.coerceIn(240, 1080) else quality.pick(360, 480, 720)
        val colors = quality.pick(128, 256, 256)
        val dither = quality.pick("bayer:bayer_scale=5", "bayer:bayer_scale=3", "sierra2_4a")
        val filter = "fps=$fps," +
            "scale='if(gte(iw,ih),min($side,iw),-1)':'if(gte(iw,ih),-1,min($side,ih))':flags=lanczos," +
            "split[s0][s1];[s0]palettegen=max_colors=$colors:stats_mode=diff:reserve_transparent=1[p];" +
            "[s1][p]paletteuse=dither=$dither"
        return listOf("-map", "0:v:0", "-an", "-sn", "-vf", filter, "-loop", "0")
    }

    private fun apngArgs(
        quality: QualityPreset,
        fpsOverride: Int = 0,
        maxSideOverride: Int = 0
    ): List<String> {
        val fps = if (fpsOverride > 0) fpsOverride.coerceIn(5, 24) else quality.pick(10, 15, 20)
        val side = if (maxSideOverride > 0) maxSideOverride.coerceIn(240, 1080) else quality.pick(360, 480, 720)
        val filter = "fps=$fps," +
            "scale='if(gte(iw,ih),min($side,iw),-1)':'if(gte(iw,ih),-1,min($side,ih))':flags=lanczos,format=rgba"
        return listOf("-map", "0:v:0", "-an", "-sn", "-vf", filter, "-f", "apng", "-plays", "0")
    }

    private fun subtitleExtractPlans(
        input: List<String>,
        targetFormat: FileFormat,
        out: String
    ): List<CommandPlan> {
        val (codec, fmt) = when (targetFormat) {
            FileFormat.SRT -> "srt" to "srt"
            FileFormat.VTT -> "webvtt" to "webvtt"
            FileFormat.ASS, FileFormat.SSA -> "ass" to "ass"
            else -> return emptyList()
        }
        return listOf(
            CommandPlan(
                label = "subtitle-extract-${targetFormat.id}",
                args = input + listOf("-map", "0:s:0", "-vn", "-an", "-c:s", codec, "-f", fmt, out)
            )
        )
    }

    // ---------------------------------------------------------------- execution

    private fun probeMediaInfo(file: File): ProbedMediaInfo = runCatching {
        val info = FFprobeKit.getMediaInformation(file.absolutePath).mediaInformation
        val durationMs = info?.duration?.toDoubleOrNull()?.let { (it * 1000.0).toLong() } ?: -1L
        val streams = info?.streams
        val audioStream = streams?.firstOrNull { it.type.equals("audio", ignoreCase = true) }
        val videoStream = streams?.firstOrNull { it.type.equals("video", ignoreCase = true) }
        val subCodecs = streams?.filter { it.type.equals("subtitle", ignoreCase = true) }
            ?.mapNotNull { it.codec?.takeIf { c -> c.isNotBlank() } }
            .orEmpty()
        ProbedMediaInfo(
            durationMs = durationMs,
            hasAudioStream = audioStream != null,
            hasVideoStream = videoStream != null,
            videoCodec = videoStream?.codec,
            audioCodec = audioStream?.codec,
            subtitleCodecs = subCodecs
        )
    }.getOrDefault(ProbedMediaInfo(durationMs = -1L, hasAudioStream = null, hasVideoStream = null))

    /**
     * Guards against hardware encoders (e.g. MediaCodec on some Android 16 / SoC builds) that exit
     * with code 0 while silently discarding all video frames (`video:0kB` / 0 video packets).
     */
    private fun verifyVideoOutputValid(output: File, ffmpegOutput: String): Boolean {
        val suspiciousZeroVideo = ZERO_VIDEO_BYTES_REGEX.containsMatchIn(ffmpegOutput)
        if (!suspiciousZeroVideo && output.length() >= 4096L) return true
        return runCatching {
            val probe = FFprobeKit.executeWithArguments(
                arrayOf(
                    "-v", "error",
                    "-select_streams", "v:0",
                    "-count_packets",
                    "-show_entries", "stream=nb_read_packets",
                    "-of", "csv=p=0",
                    output.absolutePath
                )
            )
            val packets = probe.output.orEmpty()
                .lineSequence()
                .map { it.trim().trimEnd(',') }
                .firstOrNull { it.isNotEmpty() }
                ?.toLongOrNull() ?: 0L
            packets > 0L
        }.getOrDefault(!suspiciousZeroVideo)
    }

    private suspend fun runFfmpeg(
        args: List<String>,
        durationMs: Long,
        onProgress: (Float) -> Unit
    ): Outcome = coroutineScope {
        val tracker = ProgressTracker(onProgress)

        // Filters such as palettegen report no time until the very end: keep the bar moving.
        val heartbeat = launch {
            while (isActive) {
                delay(800L)
                tracker.nudgeIfIdle()
            }
        }

        try {
            suspendCancellableCoroutine { cont ->
                val session: FFmpegSession = FFmpegKit.executeWithArgumentsAsync(
                    args.toTypedArray(),
                    FFmpegSessionCompleteCallback { finished ->
                        val rc = finished.returnCode
                        val outcome = when {
                            ReturnCode.isSuccess(rc) -> Outcome.Success(finished.output.orEmpty())
                            ReturnCode.isCancel(rc) -> Outcome.Cancelled
                            else -> Outcome.Failure(extractError(finished))
                        }
                        if (cont.isActive) cont.resume(outcome)
                    },
                    LogCallback { },
                    StatisticsCallback { stats ->
                        val timeMs = stats.time.toDouble()
                        if (durationMs > 0L && timeMs > 0.0) {
                            tracker.report((timeMs / durationMs).toFloat())
                        }
                    }
                )
                cont.invokeOnCancellation { FFmpegKit.cancel(session.sessionId) }
            }
        } finally {
            heartbeat.cancel()
        }
    }

    private fun extractError(session: FFmpegSession): String {
        session.failStackTrace?.takeIf { it.isNotBlank() }?.let { return it.lineSequence().first() }
        val lines = session.output.orEmpty()
            .lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toList()
        val errorLine = lines.lastOrNull {
            it.contains("error", ignoreCase = true) || it.contains("invalid", ignoreCase = true)
        }
        return (errorLine ?: lines.lastOrNull() ?: "返回码 ${session.returnCode}").take(160)
    }

    /** Maps FFmpeg's 0..1 into the 0.05..0.95 band and fills gaps when FFmpeg is silent. */
    private class ProgressTracker(private val downstream: (Float) -> Unit) {
        @Volatile private var current = 0.05f
        @Volatile private var lastRealAt = SystemClock.elapsedRealtime()

        fun report(fraction: Float) {
            val mapped = 0.05f + 0.90f * fraction.coerceIn(0f, 1f)
            if (mapped > current) {
                current = mapped
                lastRealAt = SystemClock.elapsedRealtime()
                downstream(mapped)
            }
        }

        fun nudgeIfIdle() {
            if (SystemClock.elapsedRealtime() - lastRealAt < 1500L) return
            val next = (current + (0.90f - current) * 0.05f).coerceAtMost(0.90f)
            if (next > current) {
                current = next
                downstream(next)
            }
        }
    }

    companion object {
        private val ZERO_VIDEO_BYTES_REGEX = Regex("""\bvideo:0(?:kB|KiB|B)\b""")
        private val BITMAP_SUBTITLE_CODECS = setOf(
            "hdmv_pgs_subtitle",
            "dvd_subtitle",
            "dvb_subtitle",
            "xsub"
        )
        private val REMUX_COMPATIBLE_CONTAINERS = setOf(
            FileFormat.MP4,
            FileFormat.MOV,
            FileFormat.MKV,
            FileFormat.TS,
            FileFormat.THREE_GP
        )
    }
}

private fun <T> QualityPreset.pick(fast: T, recommended: T, lossless: T): T = when (this) {
    QualityPreset.FAST_COMPRESS -> fast
    QualityPreset.RECOMMENDED -> recommended
    QualityPreset.LOSSLESS -> lossless
}
