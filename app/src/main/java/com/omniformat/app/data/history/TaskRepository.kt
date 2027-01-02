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
import org.json.JSONException
import org.json.JSONObject
import android.util.Log
import androidx.core.util.AtomicFile
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import kotlinx.coroutines.CancellationException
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
    @param:ApplicationContext private val context: Context,
    private val passwordVault: TaskPasswordVault = TaskPasswordVault()
) {
    private val file: File get() = File(context.filesDir, "conversion_history.json")
    private val writeLock = Mutex()
    private val loaded = CompletableDeferred<Unit>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _tasks = MutableStateFlow<List<ConversionTask>>(emptyList())
    val tasks: StateFlow<List<ConversionTask>> = _tasks.asStateFlow()

    init {
        scope.launch {
            try {
                val (diskTasks, hadLegacyPlaintext) = readFromDisk()
                _tasks.value = diskTasks
                if (hadLegacyPlaintext) {
                    writeLock.withLock {
                        writeToDisk(_tasks.value)
                    }
                }
                sweepOrphanedBeforePreviews(diskTasks)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (t: Throwable) {
                if (t is Error) throw t
                Log.w("TaskRepository", "Failed to initialize conversion history (${t.javaClass.simpleName})")
            } finally {
                loaded.complete(Unit)
            }
        }
    }

    suspend fun awaitLoaded() = loaded.await()

    suspend fun find(id: String): ConversionTask? {
        awaitLoaded()
        return _tasks.value.firstOrNull { it.id == id }
    }

    /** Loads a task for worker execution, hydrating transient in-memory secrets if active. */
    suspend fun findForExecution(id: String): ConversionTask? {
        val task = find(id) ?: return null
        if (!task.status.isActive) return task
        val secrets = passwordVault.get(id) ?: return task
        return task.copy(
            archivePassword = secrets.archivePassword,
            pdfProtectPassword = secrets.pdfProtectPassword
        )
    }

    fun getRetryableFailedTasks(): List<ConversionTask> =
        _tasks.value.filter {
            it.status == TaskStatus.FAILED &&
                !it.requiresPassword &&
                it.sourcePaths.isNotEmpty()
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

    suspend fun delete(id: String, preserveBeforePreview: Boolean = false) = mutate(preserveBeforePreview) { list ->
        list.filterNot { it.id == id }
    }

    /** Deletes [candidatePaths] from before_thumbs only if no retained task still references them. */
    suspend fun purgeUnreferencedBeforePreviews(candidatePaths: List<String>) {
        if (candidatePaths.isEmpty()) return
        awaitLoaded()
        withContext(Dispatchers.IO) {
            writeLock.withLock {
                val kept = _tasks.value.mapNotNull { it.beforePreviewPath }.toHashSet()
                candidatePaths.filter { it.isNotBlank() && it !in kept }.forEach { deleteBeforePreviewPath(it) }
            }
        }
    }

    /** Re-inserts a previously deleted task at [index] (clamped to bounds) if absent, then persists. */
    suspend fun restore(task: ConversionTask, index: Int = 0) = mutate { list ->
        if (list.any { it.id == task.id }) {
            list
        } else {
            val safeIndex = index.coerceIn(0, list.size)
            list.toMutableList().apply { add(safeIndex, task) }
        }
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
                    val safeProgress = if (progress.isFinite()) progress.coerceIn(0f, 1f) else it.progress
                    it.copy(progress = safeProgress, statusDetail = statusDetail ?: it.statusDetail)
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
                        pdfProtectPassword = "",
                        statusDetail = null
                    )
                } else {
                    task
                }
            }
        }
        return previous
    }

    /** Atomically marks every active task as failed, clears vault secrets, and returns pre-cancellation snapshots. */
    suspend fun cancelAllActive(reason: String, timestamp: String): List<ConversionTask> {
        var cancelled: List<ConversionTask> = emptyList()
        mutate { list ->
            val snapshot = mutableListOf<ConversionTask>()
            val updated = list.map { task ->
                if (task.status.isActive) {
                    snapshot += task
                    task.copy(
                        status = TaskStatus.FAILED,
                        errorMessage = reason,
                        timestampText = timestamp,
                        archivePassword = "",
                        pdfProtectPassword = "",
                        statusDetail = null
                    )
                } else {
                    task
                }
            }
            cancelled = snapshot
            updated
        }
        return cancelled
    }

    /** Atomically marks all active tasks in [jobId] as failed, clears their vault secrets, and returns snapshots. */
    suspend fun cancelActiveByJobId(
        jobId: String,
        reason: String,
        timestamp: String
    ): List<ConversionTask> {
        if (jobId.isBlank()) return emptyList()
        var cancelled: List<ConversionTask> = emptyList()
        mutate { list ->
            val snapshot = mutableListOf<ConversionTask>()
            val updated = list.map { task ->
                if (task.jobId == jobId && task.status.isActive) {
                    snapshot += task
                    task.copy(
                        status = TaskStatus.FAILED,
                        errorMessage = reason,
                        timestampText = timestamp,
                        archivePassword = "",
                        pdfProtectPassword = "",
                        statusDetail = null
                    )
                } else {
                    task
                }
            }
            cancelled = snapshot
            updated
        }
        return cancelled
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

    private suspend fun mutate(
        preserveBeforePreview: Boolean = false,
        block: (List<ConversionTask>) -> List<ConversionTask>
    ) {
        awaitLoaded()
        withContext(Dispatchers.IO) {
            writeLock.withLock {
                val previousTasks = _tasks.value
                val pendingSecrets = mutableMapOf<String, Pair<String, String>>()
                val stagedTasks = trim(
                    block(previousTasks).map { task ->
                        prepareTaskForPersistence(task, pendingSecrets)
                    }
                )
                // Persist BEFORE publishing in-memory state, mutating passwordVault, or deleting previews.
                // writeToDisk throws IOException on failure so callers never observe ghost state.
                writeToDisk(stagedTasks)
                val removedPaths = if (!preserveBeforePreview) {
                    val keptPaths = stagedTasks.mapNotNull { it.beforePreviewPath }.toHashSet()
                    previousTasks.mapNotNull { it.beforePreviewPath }.filter { it !in keptPaths }
                } else {
                    emptyList()
                }
                val prevById = previousTasks.associateBy { it.id }
                _tasks.update { current ->
                    val liveById = current.associateBy { it.id }
                    stagedTasks.map { task ->
                        val live = liveById[task.id]
                        val prev = prevById[task.id]
                        if (shouldPreserveLiveTransientState(task, live, prev)) {
                            val liveTask = requireNotNull(live)
                            task.copy(progress = liveTask.progress, statusDetail = liveTask.statusDetail)
                        } else {
                            task
                        }
                    }
                }
                syncPasswordVault(previousTasks, stagedTasks, pendingSecrets)
                removedPaths.forEach { deleteBeforePreviewPath(it) }
            }
        }
    }

    private fun shouldPreserveLiveTransientState(
        staged: ConversionTask,
        live: ConversionTask?,
        prev: ConversionTask?
    ): Boolean {
        if (live == null || prev == null) return false
        if (!staged.status.isActive || !live.status.isActive) return false
        return staged.progress == prev.progress && staged.statusDetail == prev.statusDetail
    }

    private fun prepareTaskForPersistence(
        task: ConversionTask,
        pendingSecrets: MutableMap<String, Pair<String, String>>
    ): ConversionTask {
        return if (task.status.isActive) {
            if (task.archivePassword.isNotBlank() || task.pdfProtectPassword.isNotBlank()) {
                pendingSecrets[task.id] = task.archivePassword to task.pdfProtectPassword
                task.copy(
                    archivePassword = "",
                    pdfProtectPassword = "",
                    requiresPassword = true
                )
            } else if (task.archivePassword.isNotEmpty() || task.pdfProtectPassword.isNotEmpty()) {
                task.copy(archivePassword = "", pdfProtectPassword = "")
            } else {
                task
            }
        } else {
            pendingSecrets.remove(task.id)
            scrubInactiveTaskPasswords(task)
        }
    }

    private fun syncPasswordVault(
        previousTasks: List<ConversionTask>,
        nextTasks: List<ConversionTask>,
        pendingSecrets: Map<String, Pair<String, String>>
    ) {
        if (nextTasks.none { it.status.isActive }) {
            passwordVault.clearAll()
            return
        }
        val keptActiveIds = nextTasks.asSequence()
            .filter { it.status.isActive }
            .map { it.id }
            .toHashSet()
        previousTasks.forEach { prev ->
            if (prev.id !in keptActiveIds) {
                passwordVault.clear(prev.id)
            }
        }
        nextTasks.forEach { task ->
            if (!task.status.isActive) {
                passwordVault.clear(task.id)
            }
        }
        pendingSecrets.forEach { (id, secrets) ->
            if (id in keptActiveIds) {
                passwordVault.put(id, secrets.first, secrets.second)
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

    private fun readFromDisk(): Pair<List<ConversionTask>, Boolean> {
        val bakFile = File(file.parentFile, "${file.name}.bak")
        if (!file.exists() && !bakFile.exists()) return emptyList<ConversionTask>() to false
        return try {
            val rawText = AtomicFile(file).readFully().toString(Charsets.UTF_8)
            val array = JSONArray(rawText)
            var hadLegacyPlaintext = false
            val parsed = buildList(array.length()) {
                for (i in 0 until array.length()) {
                    // Isolate malformed records so one corrupt entry never wipes the full history.
                    try {
                        val obj = array.getJSONObject(i)
                        if (obj.optString("archivePassword").isNotEmpty() ||
                            obj.optString("pdfProtectPassword").isNotEmpty()
                        ) {
                            hadLegacyPlaintext = true
                        }
                        parse(obj)?.let { add(it) }
                    } catch (_: JSONException) {
                    } catch (_: IllegalArgumentException) {
                    }
                }
            }
            parsed to hadLegacyPlaintext
        } catch (err: JSONException) {
            backupCorruptHistoryFile(bakFile, err)
            emptyList<ConversionTask>() to false
        } catch (err: IllegalArgumentException) {
            backupCorruptHistoryFile(bakFile, err)
            emptyList<ConversionTask>() to false
        } catch (err: IOException) {
            Log.w("TaskRepository", "Failed to read conversion history (${err.javaClass.simpleName})")
            emptyList<ConversionTask>() to false
        }
    }

    private fun backupCorruptHistoryFile(bakFile: File, err: Exception) {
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
        Log.w("TaskRepository", "History file corrupt (${err.javaClass.simpleName}); backupMoved=$moved")
    }

    private fun writeToDisk(list: List<ConversionTask>) {
        val atomicFile = AtomicFile(file)
        var fos: FileOutputStream? = null
        try {
            val array = JSONArray()
            list.forEach { array.put(toJson(it)) }
            val payload = array.toString().toByteArray(Charsets.UTF_8)
            val stream = atomicFile.startWrite()
            fos = stream
            stream.write(payload)
            stream.flush()
            atomicFile.finishWrite(stream)
            fos = null
        } catch (t: Throwable) {
            fos?.let { runCatching { atomicFile.failWrite(it) } }
            if (t is Error) throw t
            Log.w("TaskRepository", "Failed to persist conversion history (${t.javaClass.simpleName})")
            throw IOException("Failed to persist conversion history", t)
        }
    }

    private fun finiteDouble(value: Float, fallback: Double): Double =
        if (value.isFinite()) value.toDouble() else fallback

    private fun safeFloat(obj: JSONObject, key: String, fallback: Float, min: Float, max: Float): Float {
        val raw = obj.optDouble(key, fallback.toDouble()).toFloat()
        return (if (raw.isFinite()) raw else fallback).coerceIn(min, max)
    }

    private fun parseFormat(raw: String): FileFormat? =
        runCatching { FileFormat.valueOf(raw) }.getOrNull() ?: FileFormat.fromExtension(raw)

    private fun parse(obj: JSONObject): ConversionTask? {
        val sourceFormat = parseFormat(obj.optString("sourceFormat")) ?: return null
        val targetFormat = parseFormat(obj.optString("targetFormat")) ?: return null
        val quality = runCatching { QualityPreset.valueOf(obj.optString("quality")) }
            .getOrDefault(QualityPreset.RECOMMENDED)
        val parsedStatus = runCatching { TaskStatus.valueOf(obj.optString("status")) }.getOrNull()
        val status = parsedStatus ?: TaskStatus.FAILED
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
                watermarkOpacity = safeFloat(editObj, "watermarkOpacity", 0.25f, 0.05f, 0.80f),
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
            progress = when {
                status.isActive -> 0f
                parsedStatus == null -> 0f
                else -> safeFloat(obj, "progress", if (status == TaskStatus.COMPLETED) 1f else 0f, 0f, 1f)
            },
            status = status,
            outputDisplayPath = obj.optString("outputDisplayPath"),
            outputUriString = obj.optString("outputUriString").takeIf { it.isNotBlank() },
            timestampText = obj.optString("timestampText"),
            errorMessage = obj.optString("errorMessage").takeIf { it.isNotBlank() }
                ?: if (parsedStatus == null) "Invalid task status" else null,
            jobId = obj.optString("jobId"),
            sourcePaths = paths,
            archiveEntryNames = entryNames,
            archivePassword = "",
            pdfProtectPassword = "",
            requiresPassword = obj.optBoolean("requiresPassword", false) ||
                (status.isActive && (
                    obj.optString("archivePassword").isNotBlank() ||
                        obj.optString("pdfProtectPassword").isNotBlank()
                    )),
            isFolderBatchConvert = obj.optBoolean("isFolderBatchConvert", false),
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
            pdfWatermarkOpacity = safeFloat(obj, "pdfWatermarkOpacity", 0.22f, 0.05f, 0.85f),
            pdfWatermarkAngle = safeFloat(obj, "pdfWatermarkAngle", -30f, -90f, 90f),
            pdfWatermarkFontSize = safeFloat(obj, "pdfWatermarkFontSize", 26f, 10f, 96f),
            pdfWatermarkTiled = obj.optBoolean("pdfWatermarkTiled", true),
            pdfWatermarkColorArgb = obj.optLong("pdfWatermarkColorArgb", 0xFF1F2937L),
            animatedFps = obj.optInt("animatedFps", 0).coerceIn(0, 30),
            animatedMaxWidth = obj.optInt("animatedMaxWidth", 0).coerceIn(0, 1920),
            mediaSpeed = safeFloat(obj, "mediaSpeed", 1.0f, 0.5f, 2.0f),
            mediaVolumePercent = obj.optInt("mediaVolumePercent", 100).coerceIn(0, 200),
            audioFadeInSec = safeFloat(obj, "audioFadeInSec", 0f, 0f, 5f),
            audioFadeOutSec = safeFloat(obj, "audioFadeOutSec", 0f, 0f, 5f),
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
            pdfPageNumberFontSize = safeFloat(obj, "pdfPageNumberFontSize", 11f, 8f, 20f),
            pdfPageNumberMarginPt = safeFloat(obj, "pdfPageNumberMarginPt", 24f, 12f, 48f),
            pdfPageNumberSkipFirst = obj.optBoolean("pdfPageNumberSkipFirst", false),
            videoAction = videoAction,
            videoTargetHeight = obj.optInt("videoTargetHeight", 720).coerceIn(360, 2160),
            videoTargetSizeMb = safeFloat(obj, "videoTargetSizeMb", 0f, 0f, 4096f),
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
            scanContrastBoost = safeFloat(obj, "scanContrastBoost", 1.0f, 0.65f, 1.45f),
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
            pdfSignCenterXRatio = safeFloat(obj, "pdfSignCenterXRatio", 0.72f, 0f, 1f),
            pdfSignCenterYRatio = safeFloat(obj, "pdfSignCenterYRatio", 0.82f, 0f, 1f),
            pdfSignWidthRatio = safeFloat(obj, "pdfSignWidthRatio", 0.28f, 0.08f, 0.70f),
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
            pipelineSpecJson = obj.optString("pipelineSpecJson"),
            pdfOutlineSpec = obj.optString("pdfOutlineSpec"),
            mediaSplitSegmentsSpec = obj.optString("mediaSplitSegmentsSpec"),
            videoFrameTimestampMs = obj.optLong("videoFrameTimestampMs", 0L).coerceAtLeast(0L),
            videoFrameIntervalSec = safeFloat(obj, "videoFrameIntervalSec", 0f, 0f, 60f),
            videoFrameOutputPng = obj.optBoolean("videoFrameOutputPng", false),
            barcodeAction = runCatching {
                com.omniformat.app.domain.model.BarcodeTaskAction.valueOf(obj.optString("barcodeAction", "NONE"))
            }.getOrDefault(com.omniformat.app.domain.model.BarcodeTaskAction.NONE),
            barcodeFormat = runCatching {
                com.omniformat.app.domain.model.BarcodeFormatOption.valueOf(obj.optString("barcodeFormat", "QR_CODE"))
            }.getOrDefault(com.omniformat.app.domain.model.BarcodeFormatOption.QR_CODE),
            barcodePayload = obj.optString("barcodePayload"),
            barcodeQrEcc = runCatching {
                com.omniformat.app.domain.model.QrEccLevel.valueOf(obj.optString("barcodeQrEcc", "M"))
            }.getOrDefault(com.omniformat.app.domain.model.QrEccLevel.M),
            barcodeSizePx = obj.optInt("barcodeSizePx", 1024).coerceIn(256, 2048),
            barcodeFgArgb = (0xFF000000L or (obj.optLong("barcodeFgArgb", 0xFF000000L) and 0xFFFFFFL)),
            barcodeBgArgb = (0xFF000000L or (obj.optLong("barcodeBgArgb", 0xFFFFFFFFL) and 0xFFFFFFL))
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
        put(
            "progress",
            if (task.progress.isFinite()) {
                task.progress.coerceIn(0f, 1f).toDouble()
            } else if (task.status == TaskStatus.COMPLETED) {
                1.0
            } else {
                0.0
            }
        )
        put("status", task.status.name)
        put("outputDisplayPath", task.outputDisplayPath)
        put("outputUriString", task.outputUriString ?: "")
        put("timestampText", task.timestampText)
        put("errorMessage", task.errorMessage ?: "")
        put("jobId", task.jobId)
        put("sourcePaths", JSONArray(task.sourcePaths))
        put("archiveEntryNames", JSONArray(task.archiveEntryNames))
        // Passwords live solely in TaskPasswordVault in memory and are never persisted to disk.
        put("archivePassword", "")
        put("pdfProtectPassword", "")
        put("requiresPassword", task.requiresPassword)
        put("isFolderBatchConvert", task.isFolderBatchConvert)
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
                put("watermarkOpacity", finiteDouble(task.imageEditOptions.watermarkOpacity, 0.25))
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
        put("pdfWatermarkOpacity", finiteDouble(task.pdfWatermarkOpacity, 0.22))
        put("pdfWatermarkAngle", finiteDouble(task.pdfWatermarkAngle, -30.0))
        put("pdfWatermarkFontSize", finiteDouble(task.pdfWatermarkFontSize, 26.0))
        put("pdfWatermarkTiled", task.pdfWatermarkTiled)
        put("pdfWatermarkColorArgb", task.pdfWatermarkColorArgb)
        put("animatedFps", task.animatedFps)
        put("animatedMaxWidth", task.animatedMaxWidth)
        put("mediaSpeed", finiteDouble(task.mediaSpeed, 1.0))
        put("mediaVolumePercent", task.mediaVolumePercent)
        put("audioFadeInSec", finiteDouble(task.audioFadeInSec, 0.0))
        put("audioFadeOutSec", finiteDouble(task.audioFadeOutSec, 0.0))
        put("audioNormalizeLoudness", task.audioNormalizeLoudness)
        put("audioDenoise", task.audioDenoise)
        put("videoRotation", task.videoRotation.name)
        put("videoCropAspect", task.videoCropAspect.name)
        put("pdfPageNumberFormat", task.pdfPageNumberFormat.name)
        put("pdfPageNumberPosition", task.pdfPageNumberPosition.name)
        put("pdfPageNumberFontSize", finiteDouble(task.pdfPageNumberFontSize, 11.0))
        put("pdfPageNumberMarginPt", finiteDouble(task.pdfPageNumberMarginPt, 24.0))
        put("pdfPageNumberSkipFirst", task.pdfPageNumberSkipFirst)
        put("videoAction", task.videoAction.name)
        put("videoTargetHeight", task.videoTargetHeight)
        put("videoTargetSizeMb", finiteDouble(task.videoTargetSizeMb, 0.0))
        put("videoSubtitleBurnIn", task.videoSubtitleBurnIn)
        put("mediaTrimStartMs", task.mediaTrimStartMs)
        put("mediaTrimEndMs", task.mediaTrimEndMs)
        put("mediaTrimAccurate", task.mediaTrimAccurate)
        put("isOcrTask", task.isOcrTask)
        put("enableScannedPdfOcr", task.enableScannedPdfOcr)
        put("ocrScript", task.ocrScript.name)
        put("scanEnhanceMode", task.scanEnhanceMode.name)
        put("scanContrastBoost", finiteDouble(task.scanContrastBoost, 1.0))
        put("scanPerspectiveQuadSpec", task.scanPerspectiveQuadSpec)
        put("a4LayoutMode", task.a4LayoutMode.name)
        put("a4MarginPreset", task.a4MarginPreset.name)
        put("a4ShowCutLines", task.a4ShowCutLines)
        put("a4WatermarkText", task.a4WatermarkText)
        put("pdfSignImagePath", if (task.status.isActive) task.pdfSignImagePath else "")
        put("pdfSignPageIndex", task.pdfSignPageIndex)
        put("pdfSignPageScope", task.pdfSignPageScope.name)
        put("pdfSignCenterXRatio", finiteDouble(task.pdfSignCenterXRatio, 0.72))
        put("pdfSignCenterYRatio", finiteDouble(task.pdfSignCenterYRatio, 0.82))
        put("pdfSignWidthRatio", finiteDouble(task.pdfSignWidthRatio, 0.28))
        put("pdfSignDateFormat", task.pdfSignDateFormat.name)
        put("isMetadataScrub", task.isMetadataScrub)
        put("redactionSpec", task.redactionSpec)
        put("redactionStrokesSpec", task.redactionStrokesSpec)
        put("archiveSelectedEntries", JSONArray(task.archiveSelectedEntries))
        put("pipelineSpecJson", task.pipelineSpecJson)
        put("pdfOutlineSpec", task.pdfOutlineSpec)
        put("mediaSplitSegmentsSpec", task.mediaSplitSegmentsSpec)
        put("videoFrameTimestampMs", task.videoFrameTimestampMs)
        put("videoFrameIntervalSec", finiteDouble(task.videoFrameIntervalSec, 0.0))
        put("videoFrameOutputPng", task.videoFrameOutputPng)
        put("barcodeAction", task.barcodeAction.name)
        put("barcodeFormat", task.barcodeFormat.name)
        put("barcodePayload", task.barcodePayload)
        put("barcodeQrEcc", task.barcodeQrEcc.name)
        put("barcodeSizePx", task.barcodeSizePx)
        put("barcodeFgArgb", task.barcodeFgArgb)
        put("barcodeBgArgb", task.barcodeBgArgb)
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
