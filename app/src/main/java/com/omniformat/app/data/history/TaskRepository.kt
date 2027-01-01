package com.omniformat.app.data.history

import android.content.Context
import com.omniformat.app.domain.model.A4LayoutMode
import com.omniformat.app.domain.model.A4MarginPreset
import com.omniformat.app.domain.model.ConversionTask
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.ImageCropAspect
import com.omniformat.app.domain.model.ImageEditOptions
import com.omniformat.app.domain.model.ImageGridMode
import com.omniformat.app.domain.model.ImageRotationOption
import com.omniformat.app.domain.model.ImageScaleMode
import com.omniformat.app.domain.model.PdfPageNumberFormat
import com.omniformat.app.domain.model.PdfPageNumberPosition
import com.omniformat.app.domain.model.PdfSignDateFormat
import com.omniformat.app.domain.model.PdfSignPageScope
import com.omniformat.app.domain.model.PdfTaskAction
import com.omniformat.app.domain.model.QualityPreset
import com.omniformat.app.domain.model.ScanEnhanceMode
import com.omniformat.app.domain.model.StitchOrientation
import com.omniformat.app.domain.model.TaskStatus
import com.omniformat.app.domain.model.VideoCropAspect
import com.omniformat.app.domain.model.VideoRotationOption
import com.omniformat.app.domain.model.VideoTaskAction
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Single source of truth for every conversion task (queued, running and finished).
 *
 * The UI and [com.omniformat.app.work.ConversionWorker] run in the same process and share this
 * in-memory [tasks] flow; status changes are written to disk so a batch survives process death.
 * Progress ticks stay in memory only.
 */
@Singleton
class TaskRepository @Inject constructor(
    @param:ApplicationContext private val context: Context
) {
    private val file: File get() = File(context.filesDir, "conversion_history.json")
    private val writeLock = Mutex()
    private val loaded = CompletableDeferred<Unit>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _tasks = MutableStateFlow<List<ConversionTask>>(emptyList())
    val tasks: StateFlow<List<ConversionTask>> = _tasks.asStateFlow()

    init {
        scope.launch {
            val diskTasks = readFromDisk()
            _tasks.value = diskTasks
            sweepOrphanedBeforePreviews(diskTasks)
            loaded.complete(Unit)
        }
    }

    suspend fun awaitLoaded() = loaded.await()

    suspend fun find(id: String): ConversionTask? {
        awaitLoaded()
        return _tasks.value.firstOrNull { it.id == id }
    }

    suspend fun findActiveByJobId(jobId: String): List<ConversionTask> {
        if (jobId.isBlank()) return emptyList()
        awaitLoaded()
        return _tasks.value.filter { it.jobId == jobId && it.status.isActive }
    }

    suspend fun insertAll(newTasks: List<ConversionTask>) = mutate { newTasks + it }

    suspend fun update(id: String, transform: (ConversionTask) -> ConversionTask) = mutate { list ->
        list.map { if (it.id == id) transform(it) else it }
    }

    suspend fun delete(id: String) = mutate { list ->
        list.filterNot { it.id == id }
    }

    /** Removes all finished or failed tasks while preserving active ones. */
    suspend fun clearFinished() = mutate { list ->
        list.filter { it.status.isActive }
    }

    /** Removes a batch of finished/failed tasks by id while preserving active tasks. */
    suspend fun deleteFinishedByIds(ids: Set<String>) {
        if (ids.isEmpty()) return
        mutate { list ->
            list.filterNot { !it.status.isActive && it.id in ids }
        }
    }

    /** In-memory progress tick, never persisted (called up to every 100 ms). */
    fun updateProgress(id: String, progress: Float, statusDetail: String? = null) {
        _tasks.update { list ->
            list.map {
                if (it.id == id && it.status.isActive) {
                    it.copy(progress = progress, statusDetail = statusDetail ?: it.statusDetail)
                } else {
                    it
                }
            }
        }
    }

    /** In-memory transient status detail update (e.g. OCR page X / N). */
    fun updateStatusDetail(id: String, statusDetail: String?) {
        _tasks.update { list ->
            list.map { if (it.id == id && it.status.isActive) it.copy(statusDetail = statusDetail) else it }
        }
    }

    /** Atomically marks an active task as cancelled and returns its pre-cancellation snapshot. */
    suspend fun cancelTask(id: String, reason: String, timestamp: String): ConversionTask? {
        var previous: ConversionTask? = null
        mutate { list ->
            list.map { task ->
                if (task.id == id && task.status.isActive) {
                    previous = task
                    task.copy(
                        status = TaskStatus.FAILED,
                        errorMessage = reason,
                        timestampText = timestamp,
                        archivePassword = "",
                        pdfProtectPassword = ""
                    )
                } else {
                    task
                }
            }
        }
        return previous
    }

    /** Marks active tasks whose WorkManager job no longer exists as failed. */
    suspend fun failOrphans(
        aliveJobIds: Set<String>,
        reason: String,
        timestamp: String,
        candidateIds: Set<String>? = null
    ) = mutate { list ->
        applyFailOrphans(list, aliveJobIds, reason, timestamp, candidateIds)
    }

    private suspend fun mutate(block: (List<ConversionTask>) -> List<ConversionTask>) {
        awaitLoaded()
        withContext(Dispatchers.IO) {
            writeLock.withLock {
                var removedPaths: List<String> = emptyList()
                _tasks.update { current ->
                    val next = trim(block(current).map(::scrubInactiveTaskPasswords))
                    val keptPaths = next.mapNotNull { it.beforePreviewPath }.toHashSet()
                    removedPaths = current.mapNotNull { it.beforePreviewPath }.filter { it !in keptPaths }
                    next
                }
                removedPaths.forEach { deleteBeforePreviewPath(it) }
                writeToDisk(_tasks.value)
            }
        }
    }

    private fun trim(list: List<ConversionTask>): List<ConversionTask> {
        var finished = 0
        val kept = mutableListOf<ConversionTask>()
        list.forEach { task ->
            if (task.status.isActive || ++finished <= MAX_FINISHED_ITEMS) {
                kept.add(task)
            }
        }
        return kept
    }

    private fun sweepOrphanedBeforePreviews(tasks: List<ConversionTask>) {
        runCatching {
            val dir = File(context.filesDir, "before_thumbs")
            if (!dir.exists() || !dir.isDirectory) return
            val keepCanonical = tasks.mapNotNull { path ->
                path.beforePreviewPath?.let { runCatching { File(it).canonicalPath }.getOrNull() }
            }.toHashSet()
            dir.listFiles()?.forEach { child ->
                val canon = runCatching { child.canonicalPath }.getOrNull()
                if (canon != null && canon !in keepCanonical) {
                    runCatching { child.delete() }
                }
            }
        }
    }

    private fun deleteBeforePreviewPath(path: String) {
        runCatching {
            val thumbsDir = File(context.filesDir, "before_thumbs").canonicalPath + File.separator
            val target = File(path)
            if (target.canonicalPath.startsWith(thumbsDir)) {
                target.delete()
            }
        }
    }

    // ---------------------------------------------------------------- JSON

    private fun readFromDisk(): List<ConversionTask> {
        if (!file.exists()) return emptyList()
        return runCatching {
            val array = JSONArray(file.readText(Charsets.UTF_8))
            buildList(array.length()) {
                for (i in 0 until array.length()) {
                    // Isolate malformed records so one corrupt entry never wipes the full history.
                    runCatching { parse(array.getJSONObject(i)) }.getOrNull()?.let { add(it) }
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun writeToDisk(list: List<ConversionTask>) {
        runCatching {
            val array = JSONArray()
            list.forEach { array.put(toJson(it)) }
            val payload = array.toString().toByteArray(Charsets.UTF_8)
            val tmp = File(file.parentFile, "${file.name}.tmp")
            FileOutputStream(tmp).use { fos ->
                fos.write(payload)
                fos.flush()
                runCatching { fos.fd.sync() }
            }
            if (!tmp.renameTo(file)) {
                FileOutputStream(file).use { fos ->
                    fos.write(payload)
                    fos.flush()
                    runCatching { fos.fd.sync() }
                }
                tmp.delete()
            }
        }.onFailure { err ->
            Log.w("TaskRepository", "Failed to persist conversion history", err)
        }
    }

    private fun parseFormat(raw: String): FileFormat? =
        runCatching { FileFormat.valueOf(raw) }.getOrNull() ?: FileFormat.fromExtension(raw)

    private fun parse(obj: JSONObject): ConversionTask? {
        val sourceFormat = parseFormat(obj.optString("sourceFormat")) ?: return null
        val targetFormat = parseFormat(obj.optString("targetFormat")) ?: return null
        val quality = runCatching { QualityPreset.valueOf(obj.optString("quality")) }
            .getOrDefault(QualityPreset.RECOMMENDED)
        val status = runCatching { TaskStatus.valueOf(obj.optString("status")) }
            .getOrDefault(TaskStatus.COMPLETED)
        val paths = obj.optJSONArray("sourcePaths")?.let { arr ->
            List(arr.length()) { arr.getString(it) }
        }.orEmpty()
        val entryNames = obj.optJSONArray("archiveEntryNames")?.let { arr ->
            List(arr.length()) { arr.getString(it) }
        }.orEmpty()

        val stitchOrientation = runCatching {
            StitchOrientation.valueOf(obj.optString("stitchOrientation"))
        }.getOrDefault(StitchOrientation.VERTICAL)
        val editObj = obj.optJSONObject("imageEditOptions")
        val editOptions = if (editObj != null) {
            ImageEditOptions(
                grayscale = editObj.optBoolean("grayscale", false),
                trimTransparent = editObj.optBoolean("trimTransparent", false),
                imageQualityPercent = editObj.optInt("imageQualityPercent", 100).coerceIn(10, 100),
                scaleMode = runCatching {
                    ImageScaleMode.valueOf(editObj.optString("scaleMode"))
                }.getOrDefault(ImageScaleMode.OVERALL),
                overallScalePercent = editObj.optInt("overallScalePercent", 100).coerceIn(10, 200),
                widthScalePercent = editObj.optInt("widthScalePercent", 100).coerceIn(10, 200),
                heightScalePercent = editObj.optInt("heightScalePercent", 100).coerceIn(10, 200),
                rotation = runCatching {
                    ImageRotationOption.valueOf(editObj.optString("rotation"))
                }.getOrDefault(ImageRotationOption.NONE),
                flipHorizontal = editObj.optBoolean("flipHorizontal", false),
                flipVertical = editObj.optBoolean("flipVertical", false),
                cropAspect = runCatching {
                    ImageCropAspect.valueOf(editObj.optString("cropAspect"))
                }.getOrDefault(ImageCropAspect.NONE),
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

        val pdfAction = runCatching {
            PdfTaskAction.valueOf(obj.optString("pdfAction"))
        }.getOrDefault(PdfTaskAction.NONE)
        val videoAction = runCatching {
            VideoTaskAction.valueOf(obj.optString("videoAction"))
        }.getOrDefault(VideoTaskAction.NONE)

        return ConversionTask(
            id = obj.getString("id"),
            sourceName = obj.optString("sourceName"),
            sourceFormat = sourceFormat,
            targetFormat = targetFormat,
            quality = quality,
            fileSizeText = obj.optString("fileSizeText"),
            outputSizeText = obj.optString("outputSizeText").takeIf { it.isNotBlank() },
            sourceSizeBytes = obj.optLong("sourceSizeBytes", 0L).coerceAtLeast(0L),
            outputSizeBytes = obj.optLong("outputSizeBytes", 0L).coerceAtLeast(0L),
            beforePreviewPath = obj.optString("beforePreviewPath").takeIf { it.isNotBlank() },
            progress = if (status.isActive) 0f else obj.optDouble("progress", 1.0).toFloat(),
            status = status,
            outputDisplayPath = obj.optString("outputDisplayPath"),
            outputUriString = obj.optString("outputUriString").takeIf { it.isNotBlank() },
            timestampText = obj.optString("timestampText"),
            errorMessage = obj.optString("errorMessage").takeIf { it.isNotBlank() },
            jobId = obj.optString("jobId"),
            sourcePaths = paths,
            archiveEntryNames = entryNames,
            archivePassword = if (status.isActive) obj.optString("archivePassword") else "",
            pdfProtectPassword = if (status.isActive) obj.optString("pdfProtectPassword") else "",
            outputBaseName = obj.optString("outputBaseName"),
            isMergedPdf = obj.optBoolean("isMergedPdf", false),
            isArchivePack = obj.optBoolean("isArchivePack", false),
            isExtractArchive = obj.optBoolean("isExtractArchive", false),
            isStitchImage = obj.optBoolean("isStitchImage", false),
            isImageWatermark = obj.optBoolean("isImageWatermark", false),
            isImageGridSplit = obj.optBoolean("isImageGridSplit", false),
            imageGridMode = runCatching {
                ImageGridMode.valueOf(obj.optString("imageGridMode", "GRID_3X3"))
            }.getOrDefault(ImageGridMode.GRID_3X3),
            isLivePhotoExtract = obj.optBoolean("isLivePhotoExtract", false),
            stitchOrientation = stitchOrientation,
            imageEditOptions = editOptions,
            pdfAction = pdfAction,
            pdfSplitSpec = obj.optString("pdfSplitSpec"),
            pdfSplitChunkSize = obj.optInt("pdfSplitChunkSize", 1).coerceAtLeast(1),
            pdfPagePlanSpec = obj.optString("pdfPagePlanSpec"),
            pdfWatermarkText = obj.optString("pdfWatermarkText"),
            pdfWatermarkOpacity = obj.optDouble("pdfWatermarkOpacity", 0.22).toFloat().coerceIn(0.05f, 0.85f),
            pdfWatermarkAngle = obj.optDouble("pdfWatermarkAngle", -30.0).toFloat().coerceIn(-90f, 90f),
            pdfWatermarkFontSize = obj.optDouble("pdfWatermarkFontSize", 26.0).toFloat().coerceIn(10f, 96f),
            pdfWatermarkTiled = obj.optBoolean("pdfWatermarkTiled", true),
            pdfWatermarkColorArgb = obj.optLong("pdfWatermarkColorArgb", 0xFF1F2937L),
            animatedFps = obj.optInt("animatedFps", 0).coerceIn(0, 30),
            animatedMaxWidth = obj.optInt("animatedMaxWidth", 0).coerceIn(0, 1920),
            mediaSpeed = obj.optDouble("mediaSpeed", 1.0).toFloat().coerceIn(0.5f, 2.0f),
            mediaVolumePercent = obj.optInt("mediaVolumePercent", 100).coerceIn(0, 200),
            audioFadeInSec = obj.optDouble("audioFadeInSec", 0.0).toFloat()
                .let { if (it.isFinite()) it else 0f }.coerceIn(0f, 5f),
            audioFadeOutSec = obj.optDouble("audioFadeOutSec", 0.0).toFloat()
                .let { if (it.isFinite()) it else 0f }.coerceIn(0f, 5f),
            audioNormalizeLoudness = obj.optBoolean("audioNormalizeLoudness", false),
            audioDenoise = obj.optBoolean("audioDenoise", false),
            videoRotation = runCatching {
                VideoRotationOption.valueOf(obj.optString("videoRotation", "NONE"))
            }.getOrDefault(VideoRotationOption.NONE),
            videoCropAspect = runCatching {
                VideoCropAspect.valueOf(obj.optString("videoCropAspect", "NONE"))
            }.getOrDefault(VideoCropAspect.NONE),
            pdfPageNumberFormat = runCatching {
                PdfPageNumberFormat.valueOf(obj.optString("pdfPageNumberFormat", "PAGE_OF_TOTAL"))
            }.getOrDefault(PdfPageNumberFormat.PAGE_OF_TOTAL),
            pdfPageNumberPosition = runCatching {
                PdfPageNumberPosition.valueOf(obj.optString("pdfPageNumberPosition", "BOTTOM_CENTER"))
            }.getOrDefault(PdfPageNumberPosition.BOTTOM_CENTER),
            pdfPageNumberFontSize = obj.optDouble("pdfPageNumberFontSize", 11.0).toFloat()
                .let { if (it.isFinite()) it else 11f }.coerceIn(8f, 20f),
            pdfPageNumberMarginPt = obj.optDouble("pdfPageNumberMarginPt", 24.0).toFloat()
                .let { if (it.isFinite()) it else 24f }.coerceIn(12f, 48f),
            pdfPageNumberSkipFirst = obj.optBoolean("pdfPageNumberSkipFirst", false),
            videoAction = videoAction,
            videoTargetHeight = obj.optInt("videoTargetHeight", 720).coerceIn(360, 2160),
            videoTargetSizeMb = obj.optDouble("videoTargetSizeMb", 0.0).toFloat().coerceIn(0f, 4096f),
            videoSubtitleBurnIn = obj.optBoolean("videoSubtitleBurnIn", false),
            mediaTrimStartMs = obj.optLong("mediaTrimStartMs", 0L).coerceAtLeast(0L),
            mediaTrimEndMs = obj.optLong("mediaTrimEndMs", 0L).coerceAtLeast(0L),
            mediaTrimAccurate = obj.optBoolean("mediaTrimAccurate", false),
            isOcrTask = obj.optBoolean("isOcrTask", false),
            enableScannedPdfOcr = obj.optBoolean("enableScannedPdfOcr", false),
            ocrScript = runCatching {
                com.omniformat.app.domain.model.OcrScript.valueOf(obj.optString("ocrScript", "CHINESE"))
            }.getOrDefault(com.omniformat.app.domain.model.OcrScript.CHINESE),
            scanEnhanceMode = runCatching {
                ScanEnhanceMode.valueOf(obj.optString("scanEnhanceMode", "BW_DOCUMENT"))
            }.getOrDefault(ScanEnhanceMode.BW_DOCUMENT),
            scanContrastBoost = obj.optDouble("scanContrastBoost", 1.0).toFloat().coerceIn(0.65f, 1.45f),
            scanPerspectiveQuadSpec = obj.optString("scanPerspectiveQuadSpec"),
            a4LayoutMode = runCatching {
                A4LayoutMode.valueOf(obj.optString("a4LayoutMode", "INVOICE_2UP"))
            }.getOrDefault(A4LayoutMode.INVOICE_2UP),
            a4MarginPreset = runCatching {
                A4MarginPreset.valueOf(obj.optString("a4MarginPreset", "STANDARD"))
            }.getOrDefault(A4MarginPreset.STANDARD),
            a4ShowCutLines = obj.optBoolean("a4ShowCutLines", true),
            a4WatermarkText = obj.optString("a4WatermarkText"),
            pdfSignImagePath = if (status.isActive) obj.optString("pdfSignImagePath") else "",
            pdfSignPageIndex = obj.optInt("pdfSignPageIndex", 0).coerceAtLeast(0),
            pdfSignPageScope = runCatching {
                PdfSignPageScope.valueOf(obj.optString("pdfSignPageScope", "CURRENT_PAGE"))
            }.getOrDefault(PdfSignPageScope.CURRENT_PAGE),
            pdfSignCenterXRatio = obj.optDouble("pdfSignCenterXRatio", 0.72).toFloat().coerceIn(0f, 1f),
            pdfSignCenterYRatio = obj.optDouble("pdfSignCenterYRatio", 0.82).toFloat().coerceIn(0f, 1f),
            pdfSignWidthRatio = obj.optDouble("pdfSignWidthRatio", 0.28).toFloat().coerceIn(0.08f, 0.70f),
            pdfSignDateFormat = runCatching {
                PdfSignDateFormat.valueOf(obj.optString("pdfSignDateFormat", "NONE"))
            }.getOrDefault(PdfSignDateFormat.NONE),
            isMetadataScrub = obj.optBoolean("isMetadataScrub", false),
            redactionSpec = obj.optString("redactionSpec"),
            redactionStrokesSpec = obj.optString("redactionStrokesSpec"),
            archiveSelectedEntries = buildList {
                val arr = obj.optJSONArray("archiveSelectedEntries")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        arr.optString(i).takeIf { it.isNotBlank() }?.let { add(it) }
                    }
                }
            },
            pipelineSpecJson = obj.optString("pipelineSpecJson")
        )
    }

    private fun toJson(task: ConversionTask) = JSONObject().apply {
        put("id", task.id)
        put("sourceName", task.sourceName)
        put("sourceFormat", task.sourceFormat.name)
        put("targetFormat", task.targetFormat.name)
        put("quality", task.quality.name)
        put("fileSizeText", task.fileSizeText)
        put("outputSizeText", task.outputSizeText ?: "")
        put("sourceSizeBytes", task.sourceSizeBytes)
        put("outputSizeBytes", task.outputSizeBytes)
        put("beforePreviewPath", task.beforePreviewPath ?: "")
        put("progress", task.progress.toDouble())
        put("status", task.status.name)
        put("outputDisplayPath", task.outputDisplayPath)
        put("outputUriString", task.outputUriString ?: "")
        put("timestampText", task.timestampText)
        put("errorMessage", task.errorMessage ?: "")
        put("jobId", task.jobId)
        put("sourcePaths", JSONArray(task.sourcePaths))
        put("archiveEntryNames", JSONArray(task.archiveEntryNames))
        // Only persist password transiently while queued/converting; never retain plaintext in completed history.
        put("archivePassword", if (task.status.isActive) task.archivePassword else "")
        put("pdfProtectPassword", if (task.status.isActive) task.pdfProtectPassword else "")
        put("outputBaseName", task.outputBaseName)
        put("isMergedPdf", task.isMergedPdf)
        put("isArchivePack", task.isArchivePack)
        put("isExtractArchive", task.isExtractArchive)
        put("isStitchImage", task.isStitchImage)
        put("isImageWatermark", task.isImageWatermark)
        put("isImageGridSplit", task.isImageGridSplit)
        put("imageGridMode", task.imageGridMode.name)
        put("isLivePhotoExtract", task.isLivePhotoExtract)
        put("stitchOrientation", task.stitchOrientation.name)
        put(
            "imageEditOptions",
            JSONObject().apply {
                put("grayscale", task.imageEditOptions.grayscale)
                put("trimTransparent", task.imageEditOptions.trimTransparent)
                put("imageQualityPercent", task.imageEditOptions.imageQualityPercent)
                put("scaleMode", task.imageEditOptions.scaleMode.name)
                put("overallScalePercent", task.imageEditOptions.overallScalePercent)
                put("widthScalePercent", task.imageEditOptions.widthScalePercent)
                put("heightScalePercent", task.imageEditOptions.heightScalePercent)
                put("rotation", task.imageEditOptions.rotation.name)
                put("flipHorizontal", task.imageEditOptions.flipHorizontal)
                put("flipVertical", task.imageEditOptions.flipVertical)
                put("cropAspect", task.imageEditOptions.cropAspect.name)
                put("stripExif", task.imageEditOptions.stripExif)
                put("matteBackgroundArgb", task.imageEditOptions.matteBackgroundArgb)
                put("multiSizeIco", task.imageEditOptions.multiSizeIco)
                put("watermarkText", task.imageEditOptions.watermarkText.take(48))
                put("watermarkOpacity", task.imageEditOptions.watermarkOpacity.toDouble())
                put("watermarkColorArgb", task.imageEditOptions.watermarkColorArgb)
                put("watermarkTiled", task.imageEditOptions.watermarkTiled)
                put("targetSizeKb", task.imageEditOptions.targetSizeKb)
                put("splitLongImageToA4Pages", task.imageEditOptions.splitLongImageToA4Pages)
            }
        )
        put("pdfAction", task.pdfAction.name)
        put("pdfSplitSpec", task.pdfSplitSpec)
        put("pdfSplitChunkSize", task.pdfSplitChunkSize)
        put("pdfPagePlanSpec", task.pdfPagePlanSpec)
        put("pdfWatermarkText", task.pdfWatermarkText)
        put("pdfWatermarkOpacity", task.pdfWatermarkOpacity.toDouble())
        put("pdfWatermarkAngle", task.pdfWatermarkAngle.toDouble())
        put("pdfWatermarkFontSize", task.pdfWatermarkFontSize.toDouble())
        put("pdfWatermarkTiled", task.pdfWatermarkTiled)
        put("pdfWatermarkColorArgb", task.pdfWatermarkColorArgb)
        put("animatedFps", task.animatedFps)
        put("animatedMaxWidth", task.animatedMaxWidth)
        put("mediaSpeed", task.mediaSpeed.toDouble())
        put("mediaVolumePercent", task.mediaVolumePercent)
        put("audioFadeInSec", task.audioFadeInSec.toDouble())
        put("audioFadeOutSec", task.audioFadeOutSec.toDouble())
        put("audioNormalizeLoudness", task.audioNormalizeLoudness)
        put("audioDenoise", task.audioDenoise)
        put("videoRotation", task.videoRotation.name)
        put("videoCropAspect", task.videoCropAspect.name)
        put("pdfPageNumberFormat", task.pdfPageNumberFormat.name)
        put("pdfPageNumberPosition", task.pdfPageNumberPosition.name)
        put("pdfPageNumberFontSize", task.pdfPageNumberFontSize.toDouble())
        put("pdfPageNumberMarginPt", task.pdfPageNumberMarginPt.toDouble())
        put("pdfPageNumberSkipFirst", task.pdfPageNumberSkipFirst)
        put("videoAction", task.videoAction.name)
        put("videoTargetHeight", task.videoTargetHeight)
        put("videoTargetSizeMb", task.videoTargetSizeMb.toDouble())
        put("videoSubtitleBurnIn", task.videoSubtitleBurnIn)
        put("mediaTrimStartMs", task.mediaTrimStartMs)
        put("mediaTrimEndMs", task.mediaTrimEndMs)
        put("mediaTrimAccurate", task.mediaTrimAccurate)
        put("isOcrTask", task.isOcrTask)
        put("enableScannedPdfOcr", task.enableScannedPdfOcr)
        put("ocrScript", task.ocrScript.name)
        put("scanEnhanceMode", task.scanEnhanceMode.name)
        put("scanContrastBoost", task.scanContrastBoost.toDouble())
        put("scanPerspectiveQuadSpec", task.scanPerspectiveQuadSpec)
        put("a4LayoutMode", task.a4LayoutMode.name)
        put("a4MarginPreset", task.a4MarginPreset.name)
        put("a4ShowCutLines", task.a4ShowCutLines)
        put("a4WatermarkText", task.a4WatermarkText)
        put("pdfSignImagePath", if (task.status.isActive) task.pdfSignImagePath else "")
        put("pdfSignPageIndex", task.pdfSignPageIndex)
        put("pdfSignPageScope", task.pdfSignPageScope.name)
        put("pdfSignCenterXRatio", task.pdfSignCenterXRatio.toDouble())
        put("pdfSignCenterYRatio", task.pdfSignCenterYRatio.toDouble())
        put("pdfSignWidthRatio", task.pdfSignWidthRatio.toDouble())
        put("pdfSignDateFormat", task.pdfSignDateFormat.name)
        put("isMetadataScrub", task.isMetadataScrub)
        put("redactionSpec", task.redactionSpec)
        put("redactionStrokesSpec", task.redactionStrokesSpec)
        put("archiveSelectedEntries", JSONArray(task.archiveSelectedEntries))
        put("pipelineSpecJson", task.pipelineSpecJson)
    }

    companion object {
        private const val MAX_FINISHED_ITEMS = 60

        /** Defense-in-depth invariant: inactive tasks must never retain plaintext passwords. */
        internal fun scrubInactiveTaskPasswords(task: ConversionTask): ConversionTask =
            if (!task.status.isActive &&
                (task.archivePassword.isNotEmpty() || task.pdfProtectPassword.isNotEmpty())
            ) {
                task.copy(archivePassword = "", pdfProtectPassword = "")
            } else {
                task
            }

        /** Pure orphan-sweep state transition clearing both archive and PDF plaintext passwords. */
        internal fun applyFailOrphans(
            list: List<ConversionTask>,
            aliveJobIds: Set<String>,
            reason: String,
            timestamp: String,
            candidateIds: Set<String>? = null
        ): List<ConversionTask> = list.map { task ->
            val inSnapshot = candidateIds == null || task.id in candidateIds
            if (inSnapshot && task.status.isActive && task.jobId !in aliveJobIds) {
                task.copy(
                    status = TaskStatus.FAILED,
                    errorMessage = reason,
                    timestampText = timestamp,
                    archivePassword = "",
                    pdfProtectPassword = ""
                )
            } else {
                scrubInactiveTaskPasswords(task)
            }
        }
    }
}
