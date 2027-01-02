package com.omniformat.app.data.engine

import android.graphics.Bitmap
import com.omniformat.app.domain.model.ConversionError
import com.omniformat.app.domain.model.ConversionException
import com.omniformat.app.domain.model.OcrScript
import javax.inject.Inject
import javax.inject.Singleton

/**
 * FOSS-flavor OCR backend stub with zero proprietary ML Kit or GMS dependencies.
 */
@Singleton
class OcrPlatformBackend @Inject constructor() {
    val isAvailable: Boolean = false

    suspend fun recognizeRaw(
        bitmap: Bitmap,
        script: OcrScript,
        rotationDegrees: Int = 0
    ): List<OcrLayoutBuilder.OcrLine> {
        throw ConversionException(ConversionError.FeatureUnavailableInFoss("OCR"))
    }

    fun release() {}
}
