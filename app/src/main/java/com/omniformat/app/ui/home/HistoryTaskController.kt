package com.omniformat.app.ui.home

import android.content.Context
import android.net.Uri
import com.omniformat.app.data.engine.FileInspectionField
import com.omniformat.app.data.engine.FileInspectionReport
import com.omniformat.app.data.engine.MediaFileInspector
import com.omniformat.app.data.history.TaskRepository
import com.omniformat.app.data.io.MediaStoreOutputWriter
import com.omniformat.app.data.io.UriCacheRepository
import com.omniformat.app.domain.model.AppDistribution
import com.omniformat.app.domain.model.ConversionError
import com.omniformat.app.domain.model.ConversionPipeline
import com.omniformat.app.domain.model.ConversionTask
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.ImportedFileItem
import com.omniformat.app.domain.model.PdfTaskAction
import com.omniformat.app.domain.model.TaskStatus
import com.omniformat.app.domain.model.ToolWorkspaceId
import com.omniformat.app.system.OmniQuickWidgetProvider
import com.omniformat.app.ui.theme.ConversionErrorFormatter
import com.omniformat.app.ui.theme.OmniStrings
import com.omniformat.app.work.ConversionNotifier
import com.omniformat.app.work.ConversionWorkScheduler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

internal enum class StreamCopyResult {
    COPIED,
    TOO_LARGE,
    UNREADABLE
}

internal data class PendingDeletedTask(
    val task: ConversionTask,
    val originalIndex: Int,
    val deferredCleanupPaths: List<String>
)

/**
 * Domain controller owning history task management (cancel, delete with Undo staging,
 * batch delete, clear, retry, rename), output continuation handoffs, and bounded offline
 * file inspection.
 */
internal class HistoryTaskController(
    private val appContext: Context,
    private val uiState: MutableStateFlow<HomeUiState>,
    private val scope: CoroutineScope,
    private val taskRepository: TaskRepository,
    private val uriCacheRepository: UriCacheRepository,
    private val workScheduler: ConversionWorkScheduler,
    private val notifier: ConversionNotifier,
    private val mediaStoreOutputWriter: MediaStoreOutputWriter,
    private val mediaFileInspector: MediaFileInspector,
    private val pipelineSessionId: AtomicLong,
    private val cancelHomeImport: () -> Unit,
    private val deleteUnreferencedStaged: (List<String>) -> Unit,
    private val importUris: (List<Uri>, Boolean, Boolean) -> Unit,
    private val openToolWorkspace: (ToolWorkspaceId) -> Unit,
    private val appendToolUris: (List<Uri>, Boolean) -> Unit,
    private val showBannerMessage: (String, BannerSeverity) -> Unit,
    private val newBanner: (String?, BannerSeverity, BannerAction?) -> BannerEvent?,
    private val strings: () -> OmniStrings
) {
    private val inspectionToken = AtomicLong(0L)
    private var inspectionJob: Job? = null
    private val pendingDeleteMutex = Mutex()
    private var pendingDeletedTask: PendingDeletedTask? = null

    fun cancelActiveTask(task: ConversionTask) {
        scope.launch {
            val s = strings()
            val timestamp = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date())
            val previous = taskRepository.cancelTask(task.id, s.taskCancelledReason, timestamp)
                ?: return@launch

            if (previous.status == TaskStatus.QUEUED) {
                deleteUnreferencedStaged(previous.sourcePaths)
            }

            val siblingActive = taskRepository.tasks.value.filter {
                it.status.isActive && it.id != previous.id && it.jobId == previous.jobId && it.jobId.isNotBlank()
            }
            if (previous.status == TaskStatus.CONVERTING || siblingActive.isEmpty()) {
                workScheduler.cancelJob(previous.jobId)
                if (previous.status == TaskStatus.CONVERTING && siblingActive.isNotEmpty()) {
                    val newJobId = UUID.randomUUID().toString()
                    siblingActive.forEach { sibling ->
                        taskRepository.update(sibling.id) {
                            guardSiblingJobUpdate(it, newJobId)
                        }
                    }
                    workScheduler.enqueue(newJobId)
                }
            }
            uiState.update {
                BannerQueue.enqueue(
                    it,
                    newBanner(
                        s.bannerTaskCancelled(previous.sourceName),
                        BannerSeverity.INFO,
                        null
                    )
                )
            }
        }
    }

    fun cancelAllActiveTasks() {
        scope.launch {
            val s = strings()
            val timestamp = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date())
            val cancelled = taskRepository.cancelAllActive(s.taskCancelledReason, timestamp)
            if (cancelled.isEmpty()) return@launch

            val pathsToClean = cancelled
                .flatMap { task ->
                    task.sourcePaths + listOfNotNull(task.pdfSignImagePath.takeIf { it.isNotBlank() })
                }
                .distinct()
            if (pathsToClean.isNotEmpty()) {
                deleteUnreferencedStaged(pathsToClean)
            }

            cancelled.map { it.jobId }
                .filter { it.isNotBlank() }
                .distinct()
                .forEach { jid ->
                    workScheduler.cancelJob(jid)
                    notifier.cancel(ConversionNotifier.notificationIdForJob(jid))
                }

            uiState.update {
                BannerQueue.enqueue(
                    it,
                    newBanner(
                        s.v131.batchCancelAllBanner(cancelled.size),
                        BannerSeverity.INFO,
                        null
                    )
                )
            }
        }
    }

    fun pendingProtectedPaths(): Set<String> {
        val pending = pendingDeletedTask ?: return emptySet()
        return buildSet {
            addAll(pending.deferredCleanupPaths)
            pending.task.beforePreviewPath?.takeIf { it.isNotBlank() }?.let { add(it) }
        }
    }

    /**
     * Deletes a single history item from [TaskRepository] immediately while staging it in memory
     * so the user can undo the removal before deferred cache cleanup executes.
     */
    fun deleteHistoryTask(taskId: String) {
        scope.launch {
            var safeStalePaths: List<String> = emptyList()
            var staleBeforePreview: String? = null
            var replacedPendingTaskId: String? = null
            var deletedForUndo: ConversionTask? = null
            pendingDeleteMutex.withLock {
                taskRepository.awaitLoaded()
                val snapshot = taskRepository.tasks.value
                val originalIndex = snapshot.indexOfFirst { it.id == taskId }
                if (originalIndex < 0) return@launch
                val target = snapshot[originalIndex]
                if (!target.status.isActive) {
                    val deferredPaths = target
                        .takeIf { it.status == TaskStatus.FAILED }
                        ?.let { t -> t.sourcePaths + listOfNotNull(t.pdfSignImagePath.takeIf { it.isNotBlank() }) }
                        .orEmpty()
                    val prevPending = pendingDeletedTask
                    replacedPendingTaskId = prevPending?.task?.id
                    pendingDeletedTask = PendingDeletedTask(
                        task = target,
                        originalIndex = originalIndex,
                        deferredCleanupPaths = deferredPaths
                    )
                    val keepDeferred = deferredPaths.toHashSet()
                    safeStalePaths = prevPending?.deferredCleanupPaths
                        .orEmpty()
                        .filterNot { it in keepDeferred }
                    staleBeforePreview = prevPending?.task?.beforePreviewPath
                    deletedForUndo = target
                }
                taskRepository.delete(taskId, preserveBeforePreview = !target.status.isActive)
            }
            if (safeStalePaths.isNotEmpty()) {
                deleteUnreferencedStaged(safeStalePaths)
            }
            staleBeforePreview?.let { path ->
                taskRepository.purgeUnreferencedBeforePreviews(listOf(path))
            }
            refreshLatestWidgetSummary()
            deletedForUndo?.let { deleted ->
                val s = strings()
                uiState.update { state ->
                    val cleaned = replacedPendingTaskId?.let { prevId ->
                        BannerQueue.removeUndoForTask(state, prevId)
                    } ?: state
                    BannerQueue.enqueue(
                        cleaned,
                        newBanner(
                            s.v140.bannerTaskDeleted(deleted.sourceName),
                            BannerSeverity.INFO,
                            BannerAction.UndoDeleteTask(deleted.id)
                        )
                    )
                }
            }
        }
    }

    /** Restores the staged deleted task back to its original position if [taskId] matches. */
    fun undoDeleteHistoryTask(taskId: String) {
        scope.launch {
            val restored = pendingDeleteMutex.withLock {
                val pending = pendingDeletedTask ?: return@withLock false
                if (pending.task.id != taskId) return@withLock false
                pendingDeletedTask = null
                taskRepository.restore(pending.task, pending.originalIndex)
                true
            }
            if (!restored) return@launch
            refreshLatestWidgetSummary()
            uiState.update { state ->
                BannerQueue.removeUndoForTask(state, taskId)
            }
        }
    }

    /** Cleans up any deferred staged files once the Undo Snackbar expires or is dismissed. */
    fun finalizePendingDelete(taskId: String) {
        scope.launch {
            val (pathsToClean, beforePreviewPath) = pendingDeleteMutex.withLock {
                val pending = pendingDeletedTask ?: return@withLock emptyList<String>() to null
                if (pending.task.id != taskId) return@withLock emptyList<String>() to null
                pendingDeletedTask = null
                pending.deferredCleanupPaths to pending.task.beforePreviewPath
            }
            if (pathsToClean.isNotEmpty()) {
                deleteUnreferencedStaged(pathsToClean)
            }
            beforePreviewPath?.let { path ->
                taskRepository.purgeUnreferencedBeforePreviews(listOf(path))
            }
        }
    }

    private fun refreshLatestWidgetSummary() {
        val latestCompleted = taskRepository.tasks.value
            .firstOrNull { it.status == TaskStatus.COMPLETED }
        if (latestCompleted == null) {
            OmniQuickWidgetProvider.clearLatestTaskSummary(appContext)
        } else {
            val shortOut = latestCompleted.outputDisplayPath.trimEnd('/').substringAfterLast('/')
                .ifBlank { latestCompleted.sourceName }
            OmniQuickWidgetProvider.recordLatestTaskSummary(appContext, "✓ $shortOut")
        }
    }

    /** A3 One-tap retry for a failed task using its retained staged source copy. */
    fun retryFailedTask(task: ConversionTask) {
        if (task.status != TaskStatus.FAILED) return
        scope.launch {
            val s = strings()
            if (needsPasswordRequired(task)) {
                uiState.update {
                    BannerQueue.enqueue(
                        it,
                        newBanner(
                            s.mediaExtras.taskRetryNeedsPassword,
                            BannerSeverity.ERROR,
                            null
                        )
                    )
                }
                return@launch
            }
            if (!AppDistribution.hasOfflineOcr && task.isOcrTask) {
                notifyOcrUnavailable()
                return@launch
            }
            val filesReady = withContext(Dispatchers.IO) {
                task.sourcePaths.isNotEmpty() &&
                    task.sourcePaths.all { path -> File(path).let { it.exists() && it.length() > 0L } } &&
                    (task.pdfSignImagePath.isBlank() || File(task.pdfSignImagePath).exists())
            }
            if (!filesReady) {
                uiState.update {
                    BannerQueue.enqueue(
                        it,
                        newBanner(
                            s.mediaExtras.taskRetrySourceMissing,
                            BannerSeverity.ERROR,
                            null
                        )
                    )
                }
                return@launch
            }
            val newJobId = UUID.randomUUID().toString()
            val timestamp = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date())
            var queued = false
            var blockedForPassword = false
            taskRepository.update(task.id) { current ->
                queued = false
                blockedForPassword = false
                if (current.status != TaskStatus.FAILED) {
                    current
                } else if (needsPasswordRequired(current)) {
                    blockedForPassword = true
                    current
                } else {
                    queued = true
                    current.copy(
                        status = TaskStatus.QUEUED,
                        progress = 0f,
                        errorMessage = null,
                        statusDetail = null,
                        timestampText = timestamp,
                        jobId = newJobId,
                        requiresPassword = current.requiresPassword
                    )
                }
            }
            if (blockedForPassword) {
                uiState.update {
                    BannerQueue.enqueue(
                        it,
                        newBanner(
                            s.mediaExtras.taskRetryNeedsPassword,
                            BannerSeverity.ERROR,
                            null
                        )
                    )
                }
                return@launch
            }
            if (!queued) return@launch
            workScheduler.enqueue(newJobId)
            uiState.update {
                BannerQueue.enqueue(
                    it,
                    newBanner(
                        s.mediaExtras.taskRetryStarted,
                        BannerSeverity.INFO,
                        null
                    )
                )
            }
        }
    }

    fun retryAllFailedTasks() {
        scope.launch {
            val s = strings()
            val allFailed = taskRepository.tasks.value.filter { it.status == TaskStatus.FAILED }
            if (allFailed.isEmpty()) return@launch

            val candidates = taskRepository.getRetryableFailedTasks()
            val readyTasks = withContext(Dispatchers.IO) {
                candidates.filter { task ->
                    if (needsPasswordRequired(task)) return@filter false
                    if (!AppDistribution.hasOfflineOcr && task.isOcrTask) return@filter false
                    task.sourcePaths.isNotEmpty() &&
                        task.sourcePaths.all { path ->
                            File(path).let { it.exists() && it.isFile && it.length() > 0L }
                        } &&
                        (task.pdfSignImagePath.isBlank() ||
                            File(task.pdfSignImagePath).let { it.exists() && it.isFile && it.length() > 0L })
                }
            }

            val newJobId = UUID.randomUUID().toString()
            val timestamp = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date())
            var retriedCount = 0
            if (readyTasks.isNotEmpty()) {
                readyTasks.forEach { task ->
                    var queued = false
                    taskRepository.update(task.id) { current ->
                        queued = false
                        if (current.status != TaskStatus.FAILED || needsPasswordRequired(current)) {
                            current
                        } else {
                            queued = true
                            current.copy(
                                status = TaskStatus.QUEUED,
                                progress = 0f,
                                errorMessage = null,
                                statusDetail = null,
                                timestampText = timestamp,
                                jobId = newJobId,
                                requiresPassword = current.requiresPassword
                            )
                        }
                    }
                    if (queued) retriedCount++
                }
                if (retriedCount > 0) {
                    workScheduler.enqueue(newJobId)
                }
            }
            val skippedCount = (allFailed.size - retriedCount).coerceAtLeast(0)
            val severity = if (retriedCount > 0) BannerSeverity.INFO else BannerSeverity.ERROR
            uiState.update {
                BannerQueue.enqueue(
                    it,
                    newBanner(
                        s.v131.batchRetryFailedBanner(retriedCount, skippedCount),
                        severity,
                        null
                    )
                )
            }
        }
    }

    /** A1 Seamless output handoff: re-stage a completed task's output into General Format Conversion. */
    fun continueTaskToGeneralConvert(task: ConversionTask) {
        val uriStr = task.outputUriString
        if (uriStr.isNullOrBlank()) {
            showBannerMessage(strings().mediaExtras.taskContinueFileMissing, BannerSeverity.ERROR)
            return
        }
        scope.launch {
            val uri = Uri.parse(uriStr)
            val readable = isUriReadable(uri)
            if (!readable) {
                showBannerMessage(strings().mediaExtras.taskContinueFileMissing, BannerSeverity.ERROR)
                return@launch
            }
            importUris(listOf(uri), true, true)
        }
    }

    private fun notifyOcrUnavailable() {
        showBannerMessage(
            ConversionErrorFormatter.format(
                ConversionError.FeatureUnavailableInFoss("OCR"),
                uiState.value.appearance.appLanguage
            ),
            BannerSeverity.INFO
        )
    }

    /** A1 Seamless output handoff: open target specialized workspace with the completed output pre-staged. */
    fun continueTaskToWorkspace(task: ConversionTask, toolId: ToolWorkspaceId) {
        if (!AppDistribution.hasOfflineOcr && toolId == ToolWorkspaceId.WORKFLOW_OCR) {
            notifyOcrUnavailable()
            return
        }
        val uriStr = task.outputUriString
        if (uriStr.isNullOrBlank()) {
            showBannerMessage(strings().mediaExtras.taskContinueFileMissing, BannerSeverity.ERROR)
            return
        }
        scope.launch {
            val uri = Uri.parse(uriStr)
            val readable = isUriReadable(uri)
            if (!readable) {
                showBannerMessage(strings().mediaExtras.taskContinueFileMissing, BannerSeverity.ERROR)
                return@launch
            }
            openToolWorkspace(toolId)
            appendToolUris(listOf(uri), true)
        }
    }

    /** A1 Seamless output handoff: safely probe & stage a completed output into a compatible pipeline runner. */
    fun continueTaskToPipeline(task: ConversionTask, pipeline: ConversionPipeline) {
        if (PipelineFlowController.isBlockedOfflineOcr(pipeline)) {
            notifyOcrUnavailable()
            return
        }
        val uriStr = task.outputUriString
        if (uriStr.isNullOrBlank()) {
            showBannerMessage(strings().mediaExtras.taskContinueFileMissing, BannerSeverity.ERROR)
            return
        }
        val sessionId = pipelineSessionId.incrementAndGet()
        scope.launch {
            val uri = Uri.parse(uriStr)
            val readable = isUriReadable(uri)
            if (!readable) {
                if (pipelineSessionId.get() == sessionId) {
                    showBannerMessage(strings().mediaExtras.taskContinueFileMissing, BannerSeverity.ERROR)
                }
                return@launch
            }
            if (pipelineSessionId.get() != sessionId) return@launch

            val result = uriCacheRepository.stageUris(listOf(uri), allowInternalFileProvider = true)
            if (pipelineSessionId.get() != sessionId) {
                deleteUnreferencedStaged(result.imported.mapNotNull { it.cachedPath })
                return@launch
            }
            val accepted = result.imported.filter { pipeline.acceptsInitialFormat(it.format) }
            val rejected = result.imported - accepted.toSet()
            if (accepted.isEmpty()) {
                deleteUnreferencedStaged(rejected.mapNotNull { it.cachedPath })
                val message = if (result.imported.isEmpty() && result.unsupportedNames.isEmpty()) {
                    strings().mediaExtras.taskContinueFileMissing
                } else {
                    val names = (result.unsupportedNames + rejected.map { it.displayName }).joinToString(", ")
                    strings().bannerUnsupported(names)
                }
                showBannerMessage(message, BannerSeverity.ERROR)
                return@launch
            }

            cancelHomeImport()

            var pathsToClean: List<String> = emptyList()
            var committed = false
            uiState.update { state ->
                committed = false
                pathsToClean = emptyList()
                if (pipelineSessionId.get() != sessionId) {
                    state
                } else {
                    committed = true
                    val qi = state.quickImport
                    val p = state.pipeline
                    val closingHomeSheet = qi.showQuickShareSheet || qi.showConfigSheet
                    val oldPendingPaths = if (closingHomeSheet) {
                        qi.pendingImportFiles.mapNotNull { it.cachedPath }
                    } else {
                        emptyList()
                    }
                    val oldPipelinePaths = p.pipelineStagedFiles.mapNotNull { it.cachedPath }
                    pathsToClean = oldPipelinePaths + oldPendingPaths + rejected.mapNotNull { it.cachedPath }
                    state.copy(
                        secondaryRoutes = OmniBackStack.push(
                            state.secondaryRoutes.filterNot {
                                it is OmniRoute.PipelineRunner || it is OmniRoute.PipelineEditor
                            },
                            OmniRoute.PipelineRunner(pipeline.id)
                        ),
                        quickImport = qi.copy(
                            isImporting = false,
                            showQuickShareSheet = false,
                            showConfigSheet = false,
                            pendingImportFiles = if (closingHomeSheet) emptyList() else qi.pendingImportFiles
                        ),
                        pipeline = p.copy(
                            activePipelineForRun = pipeline,
                            pipelineStagedFiles = accepted,
                            showPipelineBuilder = false,
                            editingPipeline = null,
                            isForkingPipeline = false
                        )
                    )
                }
            }
            if (!committed) {
                deleteUnreferencedStaged(accepted.mapNotNull { it.cachedPath } + rejected.mapNotNull { it.cachedPath })
            } else if (pathsToClean.isNotEmpty()) {
                deleteUnreferencedStaged(pathsToClean)
            }
        }
    }

    fun renameCompletedTask(task: ConversionTask, newBaseName: String) {
        val uriString = task.outputUriString ?: return
        scope.launch {
            runCatching {
                mediaStoreOutputWriter.renameSavedOutput(
                    uriString = uriString,
                    newBaseName = newBaseName,
                    displayPath = task.outputDisplayPath,
                    targetFormat = task.targetFormat
                )
            }.onFailure { err ->
                if (err is kotlinx.coroutines.CancellationException) throw err
                if (err is Error) throw err
            }.onSuccess { renamed ->
                val cleanBase = renamed.finalFileName.let { name ->
                    val lower = name.lowercase(Locale.ROOT)
                    when {
                        lower.endsWith(".tar.gz") -> name.dropLast(7)
                        lower.endsWith(".tar.bz2") -> name.dropLast(8)
                        lower.endsWith(".tar.xz") -> name.dropLast(7)
                        else -> name.substringBeforeLast('.')
                    }
                }
                taskRepository.update(task.id) {
                    it.copy(
                        outputDisplayPath = renamed.displayPath,
                        outputUriString = renamed.contentUriString,
                        outputBaseName = cleanBase
                    )
                }
                val isMostRecentCompleted = taskRepository.tasks.value
                    .firstOrNull { it.status == TaskStatus.COMPLETED }?.id == task.id
                if (isMostRecentCompleted) {
                    OmniQuickWidgetProvider.recordLatestTaskSummary(
                        appContext,
                        "✓ ${renamed.finalFileName}"
                    )
                }
                uiState.update {
                    BannerQueue.enqueue(
                        it,
                        newBanner(
                            strings().bannerRenamed(renamed.finalFileName),
                            BannerSeverity.SUCCESS,
                            null
                        )
                    )
                }
            }.onFailure { err ->
                uiState.update { state ->
                    val s = strings()
                    val localized = ConversionErrorFormatter.localizeException(err, state.appearance.appLanguage)
                    BannerQueue.enqueue(
                        state,
                        newBanner(
                            s.bannerRenameFailed(localized),
                            BannerSeverity.ERROR,
                            null
                        )
                    )
                }
            }
        }
    }

    fun clearHistoryRecords() {
        if (uiState.value.recentTasks.isEmpty()) return
        scope.launch {
            var droppedPendingId: String? = null
            val (failedPaths, pendingPaths) = pendingDeleteMutex.withLock {
                val pending = pendingDeletedTask
                droppedPendingId = pending?.task?.id
                pendingDeletedTask = null
                val failed = taskRepository.tasks.value
                    .filter { it.status == TaskStatus.FAILED }
                    .flatMap { t -> t.sourcePaths + listOfNotNull(t.pdfSignImagePath.takeIf { it.isNotBlank() }) }
                taskRepository.clearFinished()
                failed to pending?.deferredCleanupPaths.orEmpty()
            }
            val cleanup = (failedPaths + pendingPaths).distinct()
            if (cleanup.isNotEmpty()) {
                deleteUnreferencedStaged(cleanup)
            }
            OmniQuickWidgetProvider.clearLatestTaskSummary(appContext)
            uiState.update { state ->
                val cleaned = droppedPendingId?.let { BannerQueue.removeUndoForTask(state, it) } ?: state
                BannerQueue.enqueue(
                    cleaned,
                    newBanner(
                        strings().bannerHistoryCleared,
                        BannerSeverity.INFO,
                        null
                    )
                )
            }
        }
    }

    fun deleteHistoryTasks(ids: Set<String>) {
        if (ids.isEmpty()) return
        scope.launch {
            var droppedPendingId: String? = null
            val (failedPaths, pendingPaths) = pendingDeleteMutex.withLock {
                val pending = pendingDeletedTask
                val droppedPendingPaths = if (pending != null && pending.task.id in ids) {
                    droppedPendingId = pending.task.id
                    pendingDeletedTask = null
                    pending.deferredCleanupPaths
                } else {
                    emptyList()
                }
                val failed = taskRepository.tasks.value
                    .filter { it.status == TaskStatus.FAILED && it.id in ids }
                    .flatMap { t -> t.sourcePaths + listOfNotNull(t.pdfSignImagePath.takeIf { it.isNotBlank() }) }
                taskRepository.deleteFinishedByIds(ids)
                failed to droppedPendingPaths
            }
            val cleanup = (failedPaths + pendingPaths).distinct()
            if (cleanup.isNotEmpty()) {
                deleteUnreferencedStaged(cleanup)
            }
            droppedPendingId?.let { prevId ->
                uiState.update { state -> BannerQueue.removeUndoForTask(state, prevId) }
            }
            val remaining = taskRepository.tasks.value.any { !it.status.isActive }
            if (!remaining) {
                OmniQuickWidgetProvider.clearLatestTaskSummary(appContext)
            }
        }
    }

    /**
     * Runs a bounded offline inspection of a task's output file (up to 256 MB streamed to a
     * temporary cache file deleted in `finally`), falling back to the first existing local file
     * in [ConversionTask.sourcePaths]. Cancels any prior in-flight inspection.
     */
    fun inspectTaskFile(task: ConversionTask) {
        val token = inspectionToken.incrementAndGet()
        inspectionJob?.cancel()
        inspectionJob = scope.launch {
            runInspectionLifecycle(
                task = task,
                uiState = uiState,
                token = token,
                currentToken = inspectionToken::get,
                missingBanner = {
                    newBanner(strings().mediaExtras.taskContinueFileMissing, BannerSeverity.ERROR, null)
                },
                resolveAndInspect = ::resolveAndInspectTask
            )
        }
    }

    fun inspectStagedFile(item: ImportedFileItem) {
        val token = inspectionToken.incrementAndGet()
        inspectionJob?.cancel()
        inspectionJob = scope.launch {
            uiState.update {
                if (inspectionToken.get() == token) {
                    it.copy(isInspectingFile = true, activeInspectionReport = null)
                } else {
                    it
                }
            }
            try {
                val report = withContext(Dispatchers.IO) {
                    val path = item.cachedPath?.takeIf { it.isNotBlank() } ?: return@withContext null
                    val file = File(path)
                    if (!file.exists() || !file.isFile || file.length() <= 0L) return@withContext null
                    mediaFileInspector.inspect(
                        file = file,
                        displayName = item.displayName,
                        format = item.format
                    )
                }
                if (inspectionToken.get() != token) return@launch
                uiState.update { state ->
                    if (inspectionToken.get() != token) {
                        state
                    } else if (report != null) {
                        state.copy(isInspectingFile = false, activeInspectionReport = report)
                    } else {
                        BannerQueue.enqueue(
                            state.copy(
                                isInspectingFile = false,
                                activeInspectionReport = null
                            ),
                            newBanner(
                                strings().mediaExtras.taskContinueFileMissing,
                                BannerSeverity.ERROR,
                                null
                            )
                        )
                    }
                }
            } catch (cancel: CancellationException) {
                if (inspectionToken.get() == token) {
                    uiState.update { it.copy(isInspectingFile = false) }
                }
                throw cancel
            } catch (_: Throwable) {
                if (inspectionToken.get() == token) {
                    uiState.update { state ->
                        BannerQueue.enqueue(
                            state.copy(
                                isInspectingFile = false,
                                activeInspectionReport = null
                            ),
                            newBanner(
                                strings().mediaExtras.taskContinueFileMissing,
                                BannerSeverity.ERROR,
                                null
                            )
                        )
                    }
                }
            }
        }
    }

    fun dismissFileInspection() {
        inspectionToken.incrementAndGet()
        inspectionJob?.cancel()
        inspectionJob = null
        dismissInspectionState(uiState)
    }

    private suspend fun resolveAndInspectTask(task: ConversionTask): FileInspectionReport? =
        withContext(Dispatchers.IO) {
            val uriStr = task.outputUriString
            if (!uriStr.isNullOrBlank()) {
                val displayName = resolveInspectionDisplayName(task)
                val resolvedFormat = resolveInspectionFormat(task, displayName)
                val tempFile = File(
                    appContext.cacheDir,
                    "inspect_${UUID.randomUUID()}.${resolvedFormat.extension}"
                )
                try {
                    val uri = Uri.parse(uriStr)
                    val copyResult = try {
                        appContext.contentResolver.openInputStream(uri)?.use { input ->
                            copyBoundedStream(input, tempFile, MAX_INSPECT_BYTES)
                        } ?: StreamCopyResult.UNREADABLE
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Throwable) {
                        StreamCopyResult.UNREADABLE
                    }
                    when (copyResult) {
                        StreamCopyResult.COPIED -> {
                            return@withContext mediaFileInspector.inspect(
                                file = tempFile,
                                displayName = displayName,
                                format = resolvedFormat
                            )
                        }
                        StreamCopyResult.TOO_LARGE -> {
                            val sizeBytes = try {
                                appContext.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length }
                            } catch (cancel: CancellationException) {
                                throw cancel
                            } catch (_: Throwable) {
                                null
                            }?.takeIf { it > 0L } ?: task.outputSizeBytes.coerceAtLeast(0L)
                            return@withContext FileInspectionReport(
                                fileName = displayName,
                                format = resolvedFormat,
                                fileSizeBytes = sizeBytes,
                                fields = listOf(
                                    FileInspectionField(
                                        "file_size",
                                        UriCacheRepository.formatBytes(sizeBytes)
                                    )
                                )
                            )
                        }
                        StreamCopyResult.UNREADABLE -> Unit
                    }
                } finally {
                    runCatching { tempFile.delete() }
                }
            }

            currentCoroutineContext().ensureActive()
            val fallbackFile = task.sourcePaths
                .asSequence()
                .filter { it.isNotBlank() }
                .map(::File)
                .firstOrNull { it.exists() && it.isFile && it.length() > 0L }
                ?: return@withContext null

            mediaFileInspector.inspect(
                file = fallbackFile,
                displayName = task.sourceName,
                format = task.sourceFormat
            )
        }

    private suspend fun isUriReadable(uri: Uri): Boolean = withContext(Dispatchers.IO) {
        try {
            appContext.contentResolver.openInputStream(uri)?.use { true } ?: false
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Throwable) {
            false
        }
    }

    companion object {
        internal const val MAX_INSPECT_BYTES = 256L * 1024L * 1024L
        private const val COPY_BUFFER_BYTES = 32 * 1024

        internal fun needsPasswordRequired(task: ConversionTask): Boolean =
            task.requiresPassword ||
                task.pdfAction == PdfTaskAction.ENCRYPT_PDF ||
                task.pdfAction == PdfTaskAction.UNLOCK_PDF

        internal fun guardSiblingJobUpdate(
            sibling: ConversionTask,
            newJobId: String
        ): ConversionTask = if (sibling.status.isActive) {
            sibling.copy(jobId = newJobId, progress = 0f)
        } else {
            sibling
        }

        internal fun resolveInspectionDisplayName(task: ConversionTask): String {
            val fromPath = task.outputDisplayPath.trimEnd('/').substringAfterLast('/')
            if (fromPath.isNotBlank() && fromPath != "...") return fromPath
            val fromBase = task.outputBaseName.trim()
            if (fromBase.isNotBlank()) return "$fromBase.${task.targetFormat.extension}"
            return task.sourceName
        }

        internal fun resolveInspectionFormat(task: ConversionTask, displayName: String): FileFormat {
            val lower = displayName.trim().lowercase(Locale.ROOT)
            val ext = when {
                lower.endsWith(".tar.gz") -> "tar.gz"
                lower.endsWith(".tar.bz2") -> "tar.bz2"
                lower.endsWith(".tar.xz") -> "tar.xz"
                '.' in lower -> lower.substringAfterLast('.')
                else -> ""
            }
            if (ext.isBlank()) return task.targetFormat
            return FileFormat.entries.firstOrNull { it.extension.equals(ext, ignoreCase = true) }
                ?: task.targetFormat
        }

        internal suspend fun copyBoundedStream(
            input: InputStream,
            dest: File,
            maxBytes: Long = MAX_INSPECT_BYTES
        ): StreamCopyResult {
            var total = 0L
            val buf = ByteArray(COPY_BUFFER_BYTES)
            dest.outputStream().buffered().use { out ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = input.read(buf)
                    if (read <= 0) break
                    total += read
                    if (total > maxBytes) return StreamCopyResult.TOO_LARGE
                    out.write(buf, 0, read)
                }
                out.flush()
            }
            return if (total > 0L) StreamCopyResult.COPIED else StreamCopyResult.UNREADABLE
        }

        internal suspend fun runInspectionLifecycle(
            task: ConversionTask,
            uiState: MutableStateFlow<HomeUiState>,
            token: Long,
            currentToken: () -> Long,
            missingBanner: () -> BannerEvent?,
            resolveAndInspect: suspend (ConversionTask) -> FileInspectionReport?
        ) {
            uiState.update {
                if (currentToken() == token) {
                    it.copy(isInspectingFile = true, activeInspectionReport = null)
                } else {
                    it
                }
            }
            try {
                val report = resolveAndInspect(task)
                if (currentToken() != token) return
                uiState.update { state ->
                    if (currentToken() != token) {
                        state
                    } else if (report != null) {
                        state.copy(isInspectingFile = false, activeInspectionReport = report)
                    } else {
                        BannerQueue.enqueue(
                            state.copy(
                                isInspectingFile = false,
                                activeInspectionReport = null
                            ),
                            missingBanner()
                        )
                    }
                }
            } catch (cancel: CancellationException) {
                if (currentToken() == token) {
                    uiState.update { it.copy(isInspectingFile = false) }
                }
                throw cancel
            } catch (_: Throwable) {
                if (currentToken() == token) {
                    uiState.update { state ->
                        BannerQueue.enqueue(
                            state.copy(
                                isInspectingFile = false,
                                activeInspectionReport = null
                            ),
                            missingBanner()
                        )
                    }
                }
            }
        }

        internal fun dismissInspectionState(uiState: MutableStateFlow<HomeUiState>) {
            uiState.update {
                it.copy(isInspectingFile = false, activeInspectionReport = null)
            }
        }
    }
}
