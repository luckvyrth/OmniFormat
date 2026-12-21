package com.omniformat.app.work

import android.content.Context
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.omniformat.app.data.history.TaskRepository
import com.omniformat.app.data.preferences.UserPreferencesRepository
import com.omniformat.app.ui.theme.stringsForLanguage
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.first
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ConversionWorkScheduler @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val taskRepository: TaskRepository,
    private val userPreferencesRepository: UserPreferencesRepository
) {
    private val workManager: WorkManager get() = WorkManager.getInstance(context)

    /**
     * Enqueues one batch onto a single serial WorkManager queue so concurrent batches never
     * compete for the Android 15 `mediaProcessing` foreground service quota.
     * Task IDs are resolved from [TaskRepository] by [jobId] inside [ConversionWorker]
     * to avoid WorkManager's 10 KB inputData limit on large batches.
     */
    fun enqueue(jobId: String, @Suppress("UNUSED_PARAMETER") taskIds: List<String> = emptyList()) {
        val request = OneTimeWorkRequestBuilder<ConversionWorker>()
            .setId(UUID.fromString(jobId))
            .setInputData(
                workDataOf(
                    ConversionWorker.KEY_JOB_ID to jobId
                )
            )
            .addTag(ConversionWorker.TAG)
            .build()
        workManager.enqueueUniqueWork(
            UNIQUE_QUEUE_NAME,
            ExistingWorkPolicy.APPEND_OR_REPLACE,
            request
        )
    }

    /** Cancels a WorkManager batch by its [jobId]. */
    fun cancelJob(jobId: String) {
        if (jobId.isBlank()) return
        runCatching {
            workManager.cancelWorkById(UUID.fromString(jobId))
        }
    }

    /**
     * Tasks still marked as running whose job WorkManager no longer knows (app data cleared,
     * work pruned …) would otherwise spin forever: mark them failed.
     * Snapshots candidate IDs before querying WorkManager so newly enqueued tasks are never killed.
     */
    suspend fun reconcileOrphanedTasks() {
        taskRepository.awaitLoaded()
        val snapshotActiveIds = taskRepository.tasks.value
            .asSequence()
            .filter { it.status.isActive }
            .map { it.id }
            .toSet()
        if (snapshotActiveIds.isEmpty()) return
        val alive = workManager.getWorkInfosByTagFlow(ConversionWorker.TAG).first()
            .filterNot { it.state.isFinished }
            .map { it.id.toString() }
            .toSet()
        val reason = stringsForLanguage(userPreferencesRepository.getAppLanguage()).taskInterruptedReason
        taskRepository.failOrphans(
            aliveJobIds = alive,
            reason = reason,
            timestamp = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date()),
            candidateIds = snapshotActiveIds
        )
    }

    companion object {
        private const val UNIQUE_QUEUE_NAME = "omniformat_conversion_queue"
    }
}
