package com.omniformat.app.work

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.omniformat.app.data.history.TaskRepository
import com.omniformat.app.data.io.UriCacheRepository
import com.omniformat.app.data.preferences.UserPreferencesRepository
import com.omniformat.app.domain.model.TaskStatus
import com.omniformat.app.ui.theme.stringsForLanguage
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject

/**
 * Handles the notification bar "Cancel" action for an active conversion job without
 * bringing the app to the foreground.
 */
@AndroidEntryPoint
class ConversionCancelReceiver : BroadcastReceiver() {

    @Inject lateinit var taskRepository: TaskRepository
    @Inject lateinit var workScheduler: ConversionWorkScheduler
    @Inject lateinit var uriCacheRepository: UriCacheRepository
    @Inject lateinit var notifier: ConversionNotifier
    @Inject lateinit var userPreferencesRepository: UserPreferencesRepository

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != ACTION_CANCEL_JOB) return
        val jobId = intent.getStringExtra(EXTRA_JOB_ID).orEmpty()
        if (jobId.isBlank()) return

        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                withTimeout(CANCEL_TIMEOUT_MS) {
                    val reason = stringsForLanguage(userPreferencesRepository.getAppLanguage())
                        .taskCancelledReason
                    val timestamp = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date())

                    val cancelledTasks = taskRepository.cancelActiveByJobId(jobId, reason, timestamp)
                    val cancelledIds = cancelledTasks.mapTo(HashSet(cancelledTasks.size)) { it.id }
                    // Only immediately delete staged files for tasks that were QUEUED (not yet running);
                    // CONVERTING tasks are cleaned up safely by ConversionWorker after engine exit.
                    val candidatePaths = buildList {
                        for (task in cancelledTasks) {
                            if (task.status == TaskStatus.QUEUED) {
                                addAll(task.sourcePaths)
                                if (task.pdfSignImagePath.isNotBlank()) {
                                    add(task.pdfSignImagePath)
                                }
                            }
                        }
                    }

                    workScheduler.cancelJob(jobId)
                    notifier.cancel(ConversionNotifier.notificationIdForJob(jobId))

                    if (candidatePaths.isNotEmpty()) {
                        val stillReferenced = taskRepository.tasks.value
                            .asSequence()
                            .filter { it.id !in cancelledIds && (it.status.isActive || it.status == TaskStatus.FAILED) }
                            .flatMap { task ->
                                task.sourcePaths.asSequence() +
                                    sequenceOf(task.pdfSignImagePath).filter { it.isNotBlank() }
                            }
                            .toHashSet()
                        val safeToDelete = candidatePaths.distinct().filter { it !in stillReferenced }
                        if (safeToDelete.isNotEmpty()) {
                            uriCacheRepository.deleteStaged(safeToDelete)
                        }
                    }
                }
            } catch (_: TimeoutCancellationException) {
                Log.w(TAG, "Timed out cancelling conversion job ${jobId.take(8)}")
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (t: Throwable) {
                Log.w(TAG, "Failed to cancel conversion job ${jobId.take(8)} (${t.javaClass.simpleName})")
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        private const val TAG = "ConversionCancelRx"
        private const val CANCEL_TIMEOUT_MS = 8_000L
        const val ACTION_CANCEL_JOB = "com.omniformat.app.action.CANCEL_JOB"
        const val EXTRA_JOB_ID = "extra_job_id"
    }
}
