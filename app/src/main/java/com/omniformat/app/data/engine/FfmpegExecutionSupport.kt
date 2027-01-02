package com.omniformat.app.data.engine

import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFmpegSession
import com.arthenica.ffmpegkit.FFmpegSessionCompleteCallback
import com.arthenica.ffmpegkit.FFprobeKit
import com.arthenica.ffmpegkit.FFprobeSession
import com.arthenica.ffmpegkit.FFprobeSessionCompleteCallback
import com.arthenica.ffmpegkit.LogCallback
import com.arthenica.ffmpegkit.MediaInformation
import com.arthenica.ffmpegkit.MediaInformationSession
import com.arthenica.ffmpegkit.MediaInformationSessionCompleteCallback
import com.arthenica.ffmpegkit.ReturnCode
import com.arthenica.ffmpegkit.StatisticsCallback
import com.omniformat.app.domain.model.ConversionError
import com.omniformat.app.domain.model.ConversionException
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import kotlin.coroutines.resume

/**
 * Shared FFmpegKit async session execution, cancellation wiring, and diagnostic error reporting
 * used across media, video toolbox, animated image, and privacy engines.
 */
internal object FfmpegExecutionSupport {

    /** Creates a completion callback that resumes [cont] safely when it is still active. */
    fun <T> completeCallback(
        cont: CancellableContinuation<T>,
        mapper: (FFmpegSession) -> T
    ): FFmpegSessionCompleteCallback = FFmpegSessionCompleteCallback { finished ->
        if (cont.isActive) cont.resume(mapper(finished))
    }

    /** Executes FFmpeg arguments asynchronously with coroutine cancellation wiring. */
    suspend fun executeAsync(
        args: Array<String>,
        onTimeMs: ((Double) -> Unit)? = null
    ): FFmpegSession = suspendCancellableCoroutine { cont ->
        val session: FFmpegSession = FFmpegKit.executeWithArgumentsAsync(
            args,
            completeCallback(cont) { it },
            LogCallback { },
            StatisticsCallback { stats ->
                if (onTimeMs != null) {
                    val timeMs = stats.time.toDouble()
                    if (timeMs > 0.0) onTimeMs(timeMs)
                }
            }
        )
        cont.invokeOnCancellation { FFmpegKit.cancel(session.sessionId) }
    }

    /** Probes media metadata asynchronously with timeout and coroutine cancellation wiring. */
    suspend fun probeMediaInformationAsync(
        filePath: String,
        timeoutMs: Long = 15_000L
    ): MediaInformation? = withTimeoutOrNull(timeoutMs) {
        suspendCancellableCoroutine { cont ->
            val session: MediaInformationSession = FFprobeKit.getMediaInformationAsync(
                filePath,
                MediaInformationSessionCompleteCallback { finished ->
                    if (cont.isActive) cont.resume(finished.mediaInformation)
                }
            )
            cont.invokeOnCancellation { FFmpegKit.cancel(session.sessionId) }
        }
    }

    /** Executes FFprobe arguments asynchronously with timeout and coroutine cancellation wiring. */
    suspend fun executeProbeAsync(
        args: Array<String>,
        timeoutMs: Long = 15_000L
    ): FFprobeSession? = withTimeoutOrNull(timeoutMs) {
        suspendCancellableCoroutine { cont ->
            val session: FFprobeSession = FFprobeKit.executeWithArgumentsAsync(
                args,
                FFprobeSessionCompleteCallback { finished ->
                    if (cont.isActive) cont.resume(finished)
                }
            )
            cont.invokeOnCancellation { FFmpegKit.cancel(session.sessionId) }
        }
    }

    /** Deletes [partialOutput] and throws [CancellationException] when FFmpeg returned cancel. */
    fun throwIfCancelled(returnCode: ReturnCode?, partialOutput: File? = null) {
        if (ReturnCode.isCancel(returnCode)) {
            partialOutput?.delete()
            throw CancellationException("FFmpeg session cancelled")
        }
    }

    /** Extracts a concise ASCII-friendly error line from a failed [FFmpegSession]. */
    fun extractError(session: FFmpegSession): String {
        session.failStackTrace?.takeIf { it.isNotBlank() }?.let {
            return it.lineSequence().first().take(160)
        }
        val lines = session.output.orEmpty()
            .lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toList()
        val errorLine = lines.lastOrNull {
            it.contains("error", ignoreCase = true) || it.contains("invalid", ignoreCase = true)
        }
        return (errorLine ?: lines.lastOrNull() ?: "returnCode=${session.returnCode}").take(160)
    }

    /** Throws a typed [ConversionException] carrying the extracted FFmpeg diagnostic line. */
    fun throwCodecFailure(session: FFmpegSession): Nothing {
        throw ConversionException(ConversionError.CodecFailure(extractError(session)))
    }
}
