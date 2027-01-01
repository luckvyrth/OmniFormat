package com.omniformat.app.work

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.omniformat.app.data.engine.ConversionCoordinator
import com.omniformat.app.data.history.TaskRepository
import com.omniformat.app.data.io.UriCacheRepository
import com.omniformat.app.domain.model.ConversionTask
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.MediaCategory
import com.omniformat.app.domain.model.TaskStatus
import com.omniformat.app.system.OmniQuickWidgetProvider
import com.omniformat.app.ui.theme.ConversionErrorFormatter
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Runs one batch of conversions as a long-running foreground worker, so it keeps going when the
 * user leaves the app or locks the screen. Progress is shown in a notification with a progress bar.
 *
 * Every task is resolved from [TaskRepository]; if the process dies, WorkManager starts this
 * worker again and the tasks that already finished are skipped.
 */
@HiltWorker
class ConversionWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val taskRepository: TaskRepository,
    private val coordinator: ConversionCoordinator,
    private val notifier: ConversionNotifier,
    private val uriCacheRepository: UriCacheRepository,
    private val userPreferencesRepository: com.omniformat.app.data.preferences.UserPreferencesRepository
) : CoroutineWorker(appContext, params) {

    private val jobId: String get() = inputData.getString(KEY_JOB_ID).orEmpty()
    private val notificationId: Int get() = NOTIFICATION_BASE + (jobId.hashCode() and 0xFFFF) * 2

    override suspend fun getForegroundInfo(): ForegroundInfo =
        notifier.foregroundInfo(
            notificationId,
            notifier.progressNotification(0, 1, "OmniFormat", 0f, waiting = true)
        )

    override suspend fun doWork(): Result {
        taskRepository.awaitLoaded()
        val legacyTaskIds = inputData.getStringArray(KEY_TASK_IDS)?.toList().orEmpty()
        val pending = if (legacyTaskIds.isNotEmpty()) {
            legacyTaskIds.mapNotNull { taskRepository.find(it) }.filter { it.status.isActive }
        } else {
            taskRepository.findActiveByJobId(jobId)
        }
        if (pending.isEmpty()) return Result.success()

        val total = pending.size
        val promotedToForeground = promoteToForeground(0, total, pending.first().sourceName)

        var succeeded = 0
        var failed = 0
        var lastName = pending.first().sourceName
        var lastSuccessName: String? = null
        var lastFailureName: String? = null
        var lastFailureMessage: String? = null

        try {
            pending.forEachIndexed { index, initialTask ->
                val currentTask = taskRepository.find(initialTask.id) ?: return@forEachIndexed
                if (!currentTask.status.isActive || (jobId.isNotBlank() && currentTask.jobId != jobId)) {
                    return@forEachIndexed
                }

                lastName = currentTask.sourceName
                notifier.update(
                    notificationId,
                    notifier.progressNotification(
                        index = index,
                        total = total,
                        fileName = currentTask.sourceName,
                        progress = 0f,
                        waiting = true,
                        ongoing = promotedToForeground
                    )
                )

                coordinator.engineLock.withLock {
                    // Re-check after acquiring engineLock in case the user cancelled or re-enqueued while queued.
                    val task = taskRepository.find(currentTask.id) ?: return@withLock
                    if (!task.status.isActive || (jobId.isNotBlank() && task.jobId != jobId)) return@withLock

                    taskRepository.update(task.id) {
                        if (!it.status.isActive || (jobId.isNotBlank() && it.jobId != jobId)) it
                        else it.copy(status = TaskStatus.CONVERTING, progress = 0.02f)
                    }
                    var lastNotifyAt = 0L
                    var currentDetail: String? = null
                    try {
                        val result = coordinator.execute(
                            task = task,
                            onStatusDetail = { detail ->
                                currentDetail = detail
                                taskRepository.updateStatusDetail(task.id, detail)
                            }
                        ) { pct ->
                            taskRepository.updateProgress(task.id, pct, currentDetail)
                            val now = SystemClock.elapsedRealtime()
                            if (now - lastNotifyAt >= NOTIFICATION_THROTTLE_MS) {
                                lastNotifyAt = now
                                val displayName = if (!currentDetail.isNullOrBlank()) {
                                    "${task.sourceName} · $currentDetail"
                                } else {
                                    task.sourceName
                                }
                                notifier.update(
                                    notificationId,
                                    notifier.progressNotification(
                                        index = index,
                                        total = total,
                                        fileName = displayName,
                                        progress = pct,
                                        waiting = false,
                                        ongoing = promotedToForeground
                                    )
                                )
                            }
                        }
                        val outputSizeText = result.outputSizeBytes
                            .takeIf { it > 0L }
                            ?.let { UriCacheRepository.formatBytes(it) }
                        val beforePreviewPath = captureBeforeImagePreviewIfEligible(task)
                        val resolvedSourceBytes = if (task.sourceSizeBytes > 0L) {
                            task.sourceSizeBytes
                        } else {
                            task.sourcePaths.sumOf { path -> runCatching { File(path).length() }.getOrDefault(0L) }
                        }
                        var committedSuccess = false
                        taskRepository.update(task.id) {
                            if (!it.status.isActive || (jobId.isNotBlank() && it.jobId != jobId)) {
                                it
                            } else {
                                committedSuccess = true
                                it.copy(
                                    status = TaskStatus.COMPLETED,
                                    progress = 1f,
                                    outputDisplayPath = result.displayPath,
                                    outputUriString = result.contentUriString,
                                    outputSizeText = outputSizeText,
                                    sourceSizeBytes = resolvedSourceBytes,
                                    outputSizeBytes = result.outputSizeBytes.coerceAtLeast(0L),
                                    beforePreviewPath = beforePreviewPath,
                                    timestampText = now(),
                                    errorMessage = null,
                                    archivePassword = "",
                                    pdfProtectPassword = "",
                                    statusDetail = null
                                )
                            }
                        }
                        deleteUnreferencedStaged(
                            task.id,
                            task.sourcePaths + listOfNotNull(task.pdfSignImagePath.takeIf { it.isNotBlank() })
                        )
                        if (committedSuccess) {
                            succeeded++
                            lastSuccessName = task.sourceName
                            userPreferencesRepository.recordCompletedConversion(
                                sourceBytes = resolvedSourceBytes,
                                outputBytes = result.outputSizeBytes.coerceAtLeast(0L)
                            )
                            val shortOut = result.finalFileName
                                .ifBlank { result.displayPath.trimEnd('/').substringAfterLast('/') }
                                .ifBlank { task.sourceName }
                            OmniQuickWidgetProvider.recordLatestTaskSummary(
                                applicationContext,
                                "✓ $shortOut"
                            )
                        } else if (beforePreviewPath != null) {
                            runCatching { File(beforePreviewPath).delete() }
                        }
                    } catch (cancel: CancellationException) {
                        withContext(NonCancellable) {
                            val latest = taskRepository.find(task.id)
                            val cancelledMessage = ConversionErrorFormatter.localizeException(
                                cancel,
                                userPreferencesRepository.getAppLanguage()
                            )
                            Log.i(TAG, "Conversion cancelled: ${task.sourceName} ($cancelledMessage)")
                            // Only requeue for WorkManager retry if still owned by this job and not cancelled by the user.
                            if (latest != null && latest.status.isActive && (jobId.isBlank() || latest.jobId == jobId)) {
                                taskRepository.update(task.id) {
                                    if (it.status.isActive && (jobId.isBlank() || it.jobId == jobId)) {
                                        it.copy(
                                            status = TaskStatus.QUEUED,
                                            progress = 0f,
                                            statusDetail = null
                                        )
                                    } else {
                                        it
                                    }
                                }
                            } else {
                                if (latest != null && latest.status == TaskStatus.FAILED && latest.errorMessage.isNullOrBlank()) {
                                    taskRepository.update(task.id) {
                                        if (it.status == TaskStatus.FAILED && it.errorMessage.isNullOrBlank()) {
                                            it.copy(errorMessage = cancelledMessage, statusDetail = null)
                                        } else {
                                            it
                                        }
                                    }
                                }
                                deleteUnreferencedStaged(
                                    task.id,
                                    task.sourcePaths + listOfNotNull(task.pdfSignImagePath.takeIf { it.isNotBlank() })
                                )
                            }
                        }
                        throw cancel
                    } catch (t: Throwable) {
                        Log.w(TAG, "Conversion failed: ${task.sourceName}", t)
                        val localizedError = ConversionErrorFormatter.localizeException(
                            t,
                            userPreferencesRepository.getAppLanguage()
                        )
                        var committedFail = false
                        taskRepository.update(task.id) {
                            if (!it.status.isActive || (jobId.isNotBlank() && it.jobId != jobId)) {
                                it
                            } else {
                                committedFail = true
                                it.copy(
                                    status = TaskStatus.FAILED,
                                    errorMessage = localizedError,
                                    timestampText = now(),
                                    archivePassword = "",
                                    pdfProtectPassword = "",
                                    statusDetail = null
                                )
                            }
                        }
                        val requiresPassword = task.archivePassword.isNotBlank() ||
                            task.pdfProtectPassword.isNotBlank() ||
                            task.pdfAction == com.omniformat.app.domain.model.PdfTaskAction.ENCRYPT_PDF ||
                            task.pdfAction == com.omniformat.app.domain.model.PdfTaskAction.UNLOCK_PDF
                        val stagedTotalBytes = task.sourcePaths.sumOf { p -> runCatching { File(p).length() }.getOrDefault(0L) }
                        val keepForRetry = committedFail &&
                            !requiresPassword &&
                            task.sourcePaths.isNotEmpty() &&
                            stagedTotalBytes in 1L..MAX_RETRY_STAGED_BYTES
                        if (!keepForRetry) {
                            deleteUnreferencedStaged(
                                task.id,
                                task.sourcePaths + listOfNotNull(task.pdfSignImagePath.takeIf { it.isNotBlank() })
                            )
                        }
                        if (committedFail) {
                            failed++
                            lastFailureName = task.sourceName
                            lastFailureMessage = localizedError
                        }
                    }
                }
            }
        } finally {
            withContext(NonCancellable) {
                notifier.cancel(notificationId)
            }
        }

        if (succeeded + failed > 0) {
            val summaryName = when {
                succeeded == 0 && failed == 1 -> {
                    val base = lastFailureName ?: lastName
                    val shortReason = lastFailureMessage
                        ?.trim()
                        ?.trimEnd('.', '。')
                        ?.takeIf { it.isNotBlank() }
                        ?.let { reason ->
                            if (reason.length <= MAX_NOTIFICATION_REASON_LENGTH) {
                                reason
                            } else {
                                reason.take(MAX_NOTIFICATION_REASON_LENGTH - 1).trimEnd() + "…"
                            }
                        }
                    if (shortReason != null) "$base ($shortReason)" else base
                }
                succeeded == 1 && failed == 0 -> lastSuccessName ?: lastName
                else -> lastName
            }
            notifier.postSummary(notificationId + 1, succeeded, failed, summaryName)
        }
        return Result.success()
    }

    private suspend fun promoteToForeground(index: Int, total: Int, name: String): Boolean {
        val info = notifier.foregroundInfo(
            notificationId,
            notifier.progressNotification(index, total, name, 0f, waiting = true, ongoing = true)
        )
        return try {
            setForeground(info)
            true
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (e: Exception) {
            // Android 12+ refuses to start a foreground service while the app is in the background.
            // The work still runs, just without the long-running guarantee.
            Log.w(TAG, "Could not promote worker to foreground", e)
            false
        }
    }

    private suspend fun deleteUnreferencedStaged(completedTaskId: String, paths: List<String>) {
        if (paths.isEmpty()) return
        val stillReferenced = taskRepository.tasks.value
            .asSequence()
            .filter { it.id != completedTaskId && (it.status.isActive || it.status == TaskStatus.FAILED) }
            .flatMap { t ->
                t.sourcePaths.asSequence() +
                    sequenceOf(t.pdfSignImagePath).filter { it.isNotBlank() }
            }
            .toHashSet()
        val safeToDelete = paths.filter { it !in stillReferenced }
        if (safeToDelete.isNotEmpty()) {
            uriCacheRepository.deleteStaged(safeToDelete)
        }
    }

    private fun captureBeforeImagePreviewIfEligible(task: ConversionTask): String? {
        val targetDecodableByImageDecoder = when (task.targetFormat) {
            FileFormat.JPG, FileFormat.PNG, FileFormat.WEBP, FileFormat.HEIC,
            FileFormat.BMP, FileFormat.GIF, FileFormat.APNG -> true
            FileFormat.AVIF -> Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
            else -> false
        }
        if (task.sourcePaths.size != 1 ||
            task.sourceFormat.category != MediaCategory.IMAGE ||
            !targetDecodableByImageDecoder ||
            task.isStitchImage ||
            task.isLivePhotoExtract ||
            task.pdfAction == com.omniformat.app.domain.model.PdfTaskAction.A4_LAYOUT
        ) {
            return null
        }
        val srcFile = File(task.sourcePaths.first())
        if (!srcFile.exists()) return null
        return runCatching {
            val maxSide = 1080
            val bmp = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val source = ImageDecoder.createSource(srcFile)
                ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val longest = max(info.size.width, info.size.height)
                    if (longest > maxSide && longest > 0) {
                        val ratio = maxSide.toFloat() / longest.toFloat()
                        decoder.setTargetSize(
                            (info.size.width * ratio).roundToInt().coerceAtLeast(1),
                            (info.size.height * ratio).roundToInt().coerceAtLeast(1)
                        )
                    }
                }
            } else {
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(srcFile.absolutePath, opts)
                var sample = 1
                while (max(opts.outWidth, opts.outHeight) / sample > maxSide) sample *= 2
                BitmapFactory.decodeFile(
                    srcFile.absolutePath,
                    BitmapFactory.Options().apply { inSampleSize = sample }
                )
            } ?: return null

            val dir = File(applicationContext.filesDir, "before_thumbs").apply { mkdirs() }
            val outFile = File(dir, "${task.id}.webp")
            try {
                FileOutputStream(outFile).use { fos ->
                    val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        Bitmap.CompressFormat.WEBP_LOSSY
                    } else {
                        @Suppress("DEPRECATION")
                        Bitmap.CompressFormat.WEBP
                    }
                    bmp.compress(format, 90, fos)
                    fos.flush()
                }
            } catch (t: Throwable) {
                runCatching { outFile.delete() }
                throw t
            } finally {
                bmp.recycle()
            }
            if (outFile.exists() && outFile.length() > 0L) outFile.absolutePath else null
        }.getOrNull()
    }

    private fun now(): String = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date())

    companion object {
        const val TAG = "omniformat_conversion"
        const val KEY_JOB_ID = "job_id"
        const val KEY_TASK_IDS = "task_ids"
        private const val NOTIFICATION_BASE = 4000
        private const val NOTIFICATION_THROTTLE_MS = 500L
        private const val MAX_RETRY_STAGED_BYTES = 250L * 1024L * 1024L
        private const val MAX_NOTIFICATION_REASON_LENGTH = 96
    }
}
