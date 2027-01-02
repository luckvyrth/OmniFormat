package com.omniformat.app.data.history

import android.content.Context
import android.util.Log
import androidx.core.util.AtomicFile
import com.omniformat.app.domain.model.ConversionRecipe
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.ImageCropAspect
import com.omniformat.app.domain.model.ImageEditOptions
import com.omniformat.app.domain.model.ImageRotationOption
import com.omniformat.app.domain.model.ImageScaleMode
import com.omniformat.app.domain.model.OcrScript
import com.omniformat.app.domain.model.QualityPreset
import com.omniformat.app.domain.model.StitchOrientation
import com.omniformat.app.domain.model.ToolWorkspaceId
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Atomic disk-persisted repository for user-saved one-tap [ConversionRecipe] presets,
 * merged seamlessly with [ConversionRecipe.BUILT_IN_PRESETS].
 */
@Singleton
class RecipeRepository @Inject constructor(
    @param:ApplicationContext private val context: Context
) {
    private val file: File get() = File(context.filesDir, "custom_recipes.json")
    private val writeLock = Mutex()
    private val loaded = CompletableDeferred<Unit>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _customRecipes = MutableStateFlow<List<ConversionRecipe>>(emptyList())
    private val _allRecipes = MutableStateFlow(ConversionRecipe.BUILT_IN_PRESETS)
    val recipes: StateFlow<List<ConversionRecipe>> = _allRecipes.asStateFlow()

    init {
        scope.launch {
            try {
                writeLock.withLock {
                    val diskRecipes = readFromDisk()
                    _customRecipes.value = diskRecipes
                    _allRecipes.value = diskRecipes + ConversionRecipe.BUILT_IN_PRESETS
                }
            } finally {
                loaded.complete(Unit)
            }
        }
    }

    fun findById(id: String): ConversionRecipe? =
        _allRecipes.value.firstOrNull { it.id == id }

    suspend fun findByIdAwait(id: String): ConversionRecipe? {
        loaded.await()
        return _allRecipes.value.firstOrNull { it.id == id }
    }

    suspend fun saveCustomRecipe(recipe: ConversionRecipe) = withContext(Dispatchers.IO) {
        loaded.await()
        val safeId = if (recipe.id.isBlank() || recipe.id in BUILT_IN_IDS) {
            "custom_${UUID.randomUUID().toString().take(8)}"
        } else {
            recipe.id
        }
        val clean = recipe.copy(
            id = safeId,
            name = recipe.name.trim().take(28),
            builtInKey = null
        )
        if (clean.name.isBlank()) return@withContext
        writeLock.withLock {
            val next = (listOf(clean) + _customRecipes.value.filterNot {
                it.id == clean.id || it.name.equals(clean.name, ignoreCase = true)
            }).take(MAX_CUSTOM_RECIPES)
            writeToDisk(next)
            _customRecipes.value = next
            _allRecipes.value = next + ConversionRecipe.BUILT_IN_PRESETS
        }
    }

    suspend fun deleteCustomRecipe(id: String) = withContext(Dispatchers.IO) {
        loaded.await()
        writeLock.withLock {
            val next = _customRecipes.value.filterNot { it.id == id }
            if (next.size == _customRecipes.value.size) return@withContext
            writeToDisk(next)
            _customRecipes.value = next
            _allRecipes.value = next + ConversionRecipe.BUILT_IN_PRESETS
        }
    }

    suspend fun customRecipesSnapshot(): List<ConversionRecipe> {
        loaded.await()
        return writeLock.withLock { _customRecipes.value }
    }

    suspend fun replaceCustomRecipes(importedCustom: List<ConversionRecipe>) = withContext(Dispatchers.IO) {
        loaded.await()
        val sanitized = importedCustom
            .filter { !it.isBuiltIn && it.id !in BUILT_IN_IDS && it.name.isNotBlank() }
            .distinctBy { it.id }
            .take(MAX_CUSTOM_RECIPES)
        writeLock.withLock {
            writeToDisk(sanitized)
            _customRecipes.value = sanitized
            _allRecipes.value = sanitized + ConversionRecipe.BUILT_IN_PRESETS
        }
    }

    private fun readFromDisk(): List<ConversionRecipe> {
        val bakFile = File(file.parentFile, "${file.name}.bak")
        if (!file.exists() && !bakFile.exists()) return emptyList()
        return try {
            val rawText = AtomicFile(file).readFully().toString(Charsets.UTF_8)
            val arr = JSONArray(rawText)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    try {
                        fromJson(arr.getJSONObject(i))
                            ?.takeIf { it.id !in BUILT_IN_IDS }
                            ?.let { add(it) }
                    } catch (_: JSONException) {
                    } catch (_: IllegalArgumentException) {
                    }
                }
            }.distinctBy { it.id }.take(MAX_CUSTOM_RECIPES)
        } catch (err: JSONException) {
            backupCorruptFile(bakFile, err)
            emptyList()
        } catch (err: IllegalArgumentException) {
            backupCorruptFile(bakFile, err)
            emptyList()
        } catch (err: IOException) {
            Log.w("RecipeRepository", "Failed to read custom recipes (${err.javaClass.simpleName})")
            emptyList()
        }
    }

    private fun backupCorruptFile(bakFile: File, err: Exception) {
        val backup = File(file.parentFile, "${file.name}.corrupt")
        val target = when {
            file.exists() -> file
            bakFile.exists() -> bakFile
            else -> null
        }
        val moved = if (target != null) {
            if (backup.exists()) backup.delete()
            target.renameTo(backup)
        } else {
            false
        }
        Log.w("RecipeRepository", "Custom recipes file corrupt (${err.javaClass.simpleName}); backupMoved=$moved")
    }

    private fun writeToDisk(list: List<ConversionRecipe>) {
        val atomicFile = AtomicFile(file)
        var fos: FileOutputStream? = null
        try {
            val arr = JSONArray()
            list.forEach { arr.put(toJson(it)) }
            val bytes = arr.toString().toByteArray(Charsets.UTF_8)
            val stream = atomicFile.startWrite()
            fos = stream
            stream.write(bytes)
            stream.flush()
            atomicFile.finishWrite(stream)
            fos = null
        } catch (t: Throwable) {
            fos?.let { runCatching { atomicFile.failWrite(it) } }
            if (t is Error) throw t
            Log.w("RecipeRepository", "Failed to save custom recipes (${t.javaClass.simpleName})")
            throw IOException("Failed to save custom recipes", t)
        }
    }

    companion object {
        private const val MAX_CUSTOM_RECIPES = 16
        private val BUILT_IN_IDS = ConversionRecipe.BUILT_IN_PRESETS.map { it.id }.toSet()

        internal fun toJson(recipe: ConversionRecipe): JSONObject = JSONObject().apply {
            put("id", recipe.id)
            put("name", recipe.name.trim().take(28))
            put("toolId", recipe.toolId.name)
            put("targetFormat", recipe.targetFormat.name)
            put("quality", recipe.quality.name)
            put("ocrScript", recipe.ocrScript.name)
            put("videoTargetHeight", recipe.videoTargetHeight)
            put("videoTargetSizeMb", recipe.videoTargetSizeMb.takeIf { it.isFinite() }?.toDouble() ?: 0.0)
            put("pdfWatermarkText", recipe.pdfWatermarkText)
            put("pdfWatermarkOpacity", recipe.pdfWatermarkOpacity.takeIf { it.isFinite() }?.toDouble() ?: 0.22)
            put("pdfWatermarkAngle", recipe.pdfWatermarkAngle.takeIf { it.isFinite() }?.toDouble() ?: -30.0)
            put("pdfWatermarkFontSize", recipe.pdfWatermarkFontSize.takeIf { it.isFinite() }?.toDouble() ?: 26.0)
            put("pdfWatermarkTiled", recipe.pdfWatermarkTiled)
            put("pdfWatermarkColorArgb", recipe.pdfWatermarkColorArgb)
            put("animatedFps", recipe.animatedFps)
            put("animatedMaxWidth", recipe.animatedMaxWidth)
            put("mediaSpeed", recipe.mediaSpeed.takeIf { it.isFinite() }?.toDouble() ?: 1.0)
            put("mediaVolumePercent", recipe.mediaVolumePercent)
            put("audioFadeInSec", recipe.audioFadeInSec.takeIf { it.isFinite() }?.toDouble() ?: 0.0)
            put("audioFadeOutSec", recipe.audioFadeOutSec.takeIf { it.isFinite() }?.toDouble() ?: 0.0)
            put("audioNormalizeLoudness", recipe.audioNormalizeLoudness)
            put("audioDenoise", recipe.audioDenoise)
            put("videoRotation", recipe.videoRotation.name)
            put("videoCropAspect", recipe.videoCropAspect.name)
            put("pdfPageNumberFormat", recipe.pdfPageNumberFormat.name)
            put("pdfPageNumberPosition", recipe.pdfPageNumberPosition.name)
            put("pdfPageNumberFontSize", recipe.pdfPageNumberFontSize.takeIf { it.isFinite() }?.toDouble() ?: 11.0)
            put("pdfPageNumberMarginPt", recipe.pdfPageNumberMarginPt.takeIf { it.isFinite() }?.toDouble() ?: 24.0)
            put("pdfPageNumberSkipFirst", recipe.pdfPageNumberSkipFirst)
            put("imageGridMode", recipe.imageGridMode.name)
            put("pdfSplitByChunks", recipe.pdfSplitByChunks)
            put("pdfSplitChunkSize", recipe.pdfSplitChunkSize)
            put("pdfSplitRange", recipe.pdfSplitRange)
            put("stitchOrientation", recipe.stitchOrientation.name)
            put("videoSubtitleBurnIn", recipe.videoSubtitleBurnIn)
            put("mediaTrimAccurate", recipe.mediaTrimAccurate)
            put("enableScannedPdfOcr", recipe.enableScannedPdfOcr)
            put("pdfUnlockMode", recipe.pdfUnlockMode)
            put("scanEnhanceMode", recipe.scanEnhanceMode.name)
            put("scanContrastBoost", recipe.scanContrastBoost.takeIf { it.isFinite() }?.toDouble() ?: 1.0)
            put("a4LayoutMode", recipe.a4LayoutMode.name)
            put("a4MarginPreset", recipe.a4MarginPreset.name)
            put("a4ShowCutLines", recipe.a4ShowCutLines)
            put("a4WatermarkText", recipe.a4WatermarkText.take(48))
            put("pdfSignPageScope", recipe.pdfSignPageScope.name)
            put("pdfSignWidthRatio", recipe.pdfSignWidthRatio.takeIf { it.isFinite() }?.toDouble() ?: 0.28)
            put("pdfSignDateFormat", recipe.pdfSignDateFormat.name)
            put(
                "imageEditOptions",
                JSONObject().apply {
                    put("grayscale", recipe.imageEditOptions.grayscale)
                    put("trimTransparent", recipe.imageEditOptions.trimTransparent)
                    put("imageQualityPercent", recipe.imageEditOptions.imageQualityPercent)
                    put("scaleMode", recipe.imageEditOptions.scaleMode.name)
                    put("overallScalePercent", recipe.imageEditOptions.overallScalePercent)
                    put("widthScalePercent", recipe.imageEditOptions.widthScalePercent)
                    put("heightScalePercent", recipe.imageEditOptions.heightScalePercent)
                    put("rotation", recipe.imageEditOptions.rotation.name)
                    put("flipHorizontal", recipe.imageEditOptions.flipHorizontal)
                    put("flipVertical", recipe.imageEditOptions.flipVertical)
                    put("cropAspect", recipe.imageEditOptions.cropAspect.name)
                    put("stripExif", recipe.imageEditOptions.stripExif)
                    put("matteBackgroundArgb", recipe.imageEditOptions.matteBackgroundArgb)
                    put("multiSizeIco", recipe.imageEditOptions.multiSizeIco)
                    put("watermarkText", recipe.imageEditOptions.watermarkText.take(48))
                    put("watermarkOpacity", recipe.imageEditOptions.watermarkOpacity.takeIf { it.isFinite() }?.toDouble() ?: 0.25)
                    put("watermarkColorArgb", recipe.imageEditOptions.watermarkColorArgb)
                    put("watermarkTiled", recipe.imageEditOptions.watermarkTiled)
                    put("targetSizeKb", recipe.imageEditOptions.targetSizeKb)
                    put("splitLongImageToA4Pages", recipe.imageEditOptions.splitLongImageToA4Pages)
                }
            )
        }

        internal fun fromJson(obj: JSONObject): ConversionRecipe? {
            val id = obj.optString("id").trim().takeIf { it.isNotBlank() } ?: return null
            val name = obj.optString("name").trim().take(28).takeIf { it.isNotBlank() } ?: return null
            val toolId = runCatching { ToolWorkspaceId.valueOf(obj.optString("toolId")) }.getOrNull() ?: return null
            val targetFormat = runCatching { FileFormat.valueOf(obj.optString("targetFormat")) }.getOrNull() ?: return null
            val quality = runCatching { QualityPreset.valueOf(obj.optString("quality")) }.getOrDefault(QualityPreset.RECOMMENDED)
            val ocrScript = runCatching { OcrScript.valueOf(obj.optString("ocrScript")) }.getOrDefault(OcrScript.CHINESE)
            val stitchOrientation = runCatching { StitchOrientation.valueOf(obj.optString("stitchOrientation")) }
                .getOrDefault(StitchOrientation.VERTICAL)
            val editObj = obj.optJSONObject("imageEditOptions")
            val editOpts = if (editObj != null) {
                ImageEditOptions(
                    grayscale = editObj.optBoolean("grayscale", false),
                    trimTransparent = editObj.optBoolean("trimTransparent", false),
                    imageQualityPercent = editObj.optInt("imageQualityPercent", 100).coerceIn(10, 100),
                    scaleMode = runCatching { ImageScaleMode.valueOf(editObj.optString("scaleMode")) }.getOrDefault(ImageScaleMode.OVERALL),
                    overallScalePercent = editObj.optInt("overallScalePercent", 100).coerceIn(10, 200),
                    widthScalePercent = editObj.optInt("widthScalePercent", 100).coerceIn(10, 200),
                    heightScalePercent = editObj.optInt("heightScalePercent", 100).coerceIn(10, 200),
                    rotation = runCatching { ImageRotationOption.valueOf(editObj.optString("rotation")) }.getOrDefault(ImageRotationOption.NONE),
                    flipHorizontal = editObj.optBoolean("flipHorizontal", false),
                    flipVertical = editObj.optBoolean("flipVertical", false),
                    cropAspect = runCatching { ImageCropAspect.valueOf(editObj.optString("cropAspect")) }.getOrDefault(ImageCropAspect.NONE),
                    stripExif = editObj.optBoolean("stripExif", false),
                    matteBackgroundArgb = editObj.optLong("matteBackgroundArgb", 0xFFFFFFFFL),
                    multiSizeIco = editObj.optBoolean("multiSizeIco", true),
                    watermarkText = editObj.optString("watermarkText").take(48),
                    watermarkOpacity = editObj.optDouble("watermarkOpacity", 0.25).toFloat()
                        .let { if (it.isFinite()) it else 0.25f }
                        .coerceIn(0.05f, 0.80f),
                    watermarkColorArgb = editObj.optLong("watermarkColorArgb", 0xFF1F2937L),
                    watermarkTiled = editObj.optBoolean("watermarkTiled", true),
                    targetSizeKb = editObj.optInt("targetSizeKb", 0).coerceIn(0, 20_480),
                    splitLongImageToA4Pages = editObj.optBoolean("splitLongImageToA4Pages", false)
                )
            } else {
                ImageEditOptions()
            }
            fun safeFloat(key: String, default: Float, minVal: Float, maxVal: Float): Float {
                val raw = obj.optDouble(key, default.toDouble()).toFloat()
                return (if (raw.isFinite()) raw else default).coerceIn(minVal, maxVal)
            }
            return ConversionRecipe(
                id = id,
                name = name,
                builtInKey = null,
                toolId = toolId,
                targetFormat = targetFormat,
                quality = quality,
                imageEditOptions = editOpts,
                ocrScript = ocrScript,
                videoTargetHeight = obj.optInt("videoTargetHeight", 720).coerceIn(360, 2160),
                videoTargetSizeMb = safeFloat("videoTargetSizeMb", 0f, 0f, 4096f),
                pdfWatermarkText = obj.optString("pdfWatermarkText").take(48),
                pdfWatermarkOpacity = safeFloat("pdfWatermarkOpacity", 0.22f, 0.06f, 0.85f),
                pdfWatermarkAngle = safeFloat("pdfWatermarkAngle", -30f, -90f, 90f),
                pdfWatermarkFontSize = safeFloat("pdfWatermarkFontSize", 26f, 12f, 72f),
                pdfWatermarkTiled = obj.optBoolean("pdfWatermarkTiled", true),
                pdfWatermarkColorArgb = obj.optLong("pdfWatermarkColorArgb", 0xFF1F2937L),
                animatedFps = obj.optInt("animatedFps", 12).coerceIn(5, 24),
                animatedMaxWidth = obj.optInt("animatedMaxWidth", 480).coerceIn(240, 1080),
                mediaSpeed = safeFloat("mediaSpeed", 1.0f, 0.5f, 2.0f),
                mediaVolumePercent = obj.optInt("mediaVolumePercent", 100).coerceIn(0, 200),
                audioFadeInSec = safeFloat("audioFadeInSec", 0f, 0f, 5f),
                audioFadeOutSec = safeFloat("audioFadeOutSec", 0f, 0f, 5f),
                audioNormalizeLoudness = obj.optBoolean("audioNormalizeLoudness", false),
                audioDenoise = obj.optBoolean("audioDenoise", false),
                videoRotation = runCatching {
                    com.omniformat.app.domain.model.VideoRotationOption.valueOf(obj.optString("videoRotation", "NONE"))
                }.getOrDefault(com.omniformat.app.domain.model.VideoRotationOption.NONE),
                videoCropAspect = runCatching {
                    com.omniformat.app.domain.model.VideoCropAspect.valueOf(obj.optString("videoCropAspect", "NONE"))
                }.getOrDefault(com.omniformat.app.domain.model.VideoCropAspect.NONE),
                pdfPageNumberFormat = runCatching {
                    com.omniformat.app.domain.model.PdfPageNumberFormat.valueOf(obj.optString("pdfPageNumberFormat", "PAGE_OF_TOTAL"))
                }.getOrDefault(com.omniformat.app.domain.model.PdfPageNumberFormat.PAGE_OF_TOTAL),
                pdfPageNumberPosition = runCatching {
                    com.omniformat.app.domain.model.PdfPageNumberPosition.valueOf(obj.optString("pdfPageNumberPosition", "BOTTOM_CENTER"))
                }.getOrDefault(com.omniformat.app.domain.model.PdfPageNumberPosition.BOTTOM_CENTER),
                pdfPageNumberFontSize = safeFloat("pdfPageNumberFontSize", 11f, 8f, 20f),
                pdfPageNumberMarginPt = safeFloat("pdfPageNumberMarginPt", 24f, 12f, 48f),
                pdfPageNumberSkipFirst = obj.optBoolean("pdfPageNumberSkipFirst", false),
                imageGridMode = runCatching {
                    com.omniformat.app.domain.model.ImageGridMode.valueOf(obj.optString("imageGridMode", "GRID_3X3"))
                }.getOrDefault(com.omniformat.app.domain.model.ImageGridMode.GRID_3X3),
                pdfSplitByChunks = obj.optBoolean("pdfSplitByChunks", false),
                pdfSplitChunkSize = obj.optInt("pdfSplitChunkSize", 2).coerceIn(1, 500),
                pdfSplitRange = obj.optString("pdfSplitRange").take(64),
                stitchOrientation = stitchOrientation,
                videoSubtitleBurnIn = obj.optBoolean("videoSubtitleBurnIn", false),
                mediaTrimAccurate = obj.optBoolean("mediaTrimAccurate", false),
                enableScannedPdfOcr = obj.optBoolean("enableScannedPdfOcr", false),
                pdfUnlockMode = obj.optBoolean("pdfUnlockMode", false),
                scanEnhanceMode = runCatching {
                    com.omniformat.app.domain.model.ScanEnhanceMode.valueOf(obj.optString("scanEnhanceMode", "BW_DOCUMENT"))
                }.getOrDefault(com.omniformat.app.domain.model.ScanEnhanceMode.BW_DOCUMENT),
                scanContrastBoost = safeFloat("scanContrastBoost", 1.0f, 0.65f, 1.45f),
                a4LayoutMode = runCatching {
                    com.omniformat.app.domain.model.A4LayoutMode.valueOf(obj.optString("a4LayoutMode", "INVOICE_2UP"))
                }.getOrDefault(com.omniformat.app.domain.model.A4LayoutMode.INVOICE_2UP),
                a4MarginPreset = runCatching {
                    com.omniformat.app.domain.model.A4MarginPreset.valueOf(obj.optString("a4MarginPreset", "STANDARD"))
                }.getOrDefault(com.omniformat.app.domain.model.A4MarginPreset.STANDARD),
                a4ShowCutLines = obj.optBoolean("a4ShowCutLines", true),
                a4WatermarkText = obj.optString("a4WatermarkText").take(48),
                pdfSignPageScope = runCatching {
                    com.omniformat.app.domain.model.PdfSignPageScope.valueOf(obj.optString("pdfSignPageScope", "CURRENT_PAGE"))
                }.getOrDefault(com.omniformat.app.domain.model.PdfSignPageScope.CURRENT_PAGE),
                pdfSignWidthRatio = safeFloat("pdfSignWidthRatio", 0.28f, 0.10f, 0.65f),
                pdfSignDateFormat = runCatching {
                    com.omniformat.app.domain.model.PdfSignDateFormat.valueOf(obj.optString("pdfSignDateFormat", "NONE"))
                }.getOrDefault(com.omniformat.app.domain.model.PdfSignDateFormat.NONE)
            )
        }
    }
}
