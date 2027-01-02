package com.omniformat.app.data.engine

import android.graphics.Bitmap
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import com.omniformat.app.domain.model.OcrScript
import kotlinx.coroutines.suspendCancellableCoroutine
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Full-flavor OCR backend backed by bundled ML Kit text-recognition models
 * (Chinese, Japanese, Korean) running fully offline on-device.
 * Uses the ML Kit SDK and GMS Tasks library (`com.google.android.gms.tasks.Task`)
 * locally without cloud recognition calls.
 */
@Singleton
class OcrPlatformBackend @Inject constructor() {
    val isAvailable: Boolean = true

    private val recognizerLock = Any()
    private val cachedRecognizers = mutableMapOf<OcrScript, TextRecognizer>()

    private fun getRecognizer(script: OcrScript = OcrScript.CHINESE): TextRecognizer {
        return synchronized(recognizerLock) {
            cachedRecognizers.getOrPut(script) {
                when (script) {
                    OcrScript.CHINESE -> TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
                    OcrScript.JAPANESE -> TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
                    OcrScript.KOREAN -> TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
                }
            }
        }
    }

    suspend fun recognizeRaw(
        bitmap: Bitmap,
        script: OcrScript,
        rotationDegrees: Int = 0
    ): List<OcrLayoutBuilder.OcrLine> {
        val inputImage = InputImage.fromBitmap(bitmap, rotationDegrees)
        val visionText = getRecognizer(script).process(inputImage).awaitCancellable()
        val result = mutableListOf<OcrLayoutBuilder.OcrLine>()
        for (block in visionText.textBlocks) {
            for (line in block.lines) {
                val box = line.boundingBox ?: continue
                if (line.text.isBlank()) continue
                val words = line.elements.mapNotNull { el ->
                    val elBox = el.boundingBox ?: return@mapNotNull null
                    if (el.text.isBlank()) return@mapNotNull null
                    OcrLayoutBuilder.OcrWord(
                        text = el.text,
                        left = elBox.left.toFloat(),
                        top = elBox.top.toFloat(),
                        right = elBox.right.toFloat(),
                        bottom = elBox.bottom.toFloat()
                    )
                }
                result += OcrLayoutBuilder.OcrLine(
                    text = line.text,
                    left = box.left.toFloat(),
                    top = box.top.toFloat(),
                    right = box.right.toFloat(),
                    bottom = box.bottom.toFloat(),
                    angle = line.angle,
                    elements = words
                )
            }
        }
        return result
    }

    /**
     * Releases ML Kit's native TFLite recognizer heap (~35-45 MB) once an OCR batch completes
     * so subsequent heavy video/image tasks do not compete for native memory.
     */
    fun release() {
        val toClose = synchronized(recognizerLock) {
            val copy = cachedRecognizers.values.toList()
            cachedRecognizers.clear()
            copy
        }
        toClose.forEach { rec -> runCatching { rec.close() } }
    }
}

private suspend fun <T> Task<T>.awaitCancellable(): T = suspendCancellableCoroutine { cont ->
    addOnSuccessListener { result ->
        if (cont.isActive) cont.resume(result)
    }
    addOnFailureListener { err ->
        if (cont.isActive) cont.resumeWithException(err)
    }
    addOnCanceledListener {
        if (cont.isActive) cont.cancel()
    }
}
