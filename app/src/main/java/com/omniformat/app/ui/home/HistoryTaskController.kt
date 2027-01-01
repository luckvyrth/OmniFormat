package com.omniformat.app.ui.home

import android.content.Context
import android.net.Uri
import com.omniformat.app.data.engine.FileInspectionField
import com.omniformat.app.data.engine.FileInspectionReport
import com.omniformat.app.data.engine.MediaFileInspector
import com.omniformat.app.data.history.TaskRepository
import com.omniformat.app.data.io.MediaStoreOutputWriter
import com.omniformat.app.data.io.UriCacheRepository
import com.omniformat.app.domain.model.ConversionPipeline
import com.omniformat.app.domain.model.ConversionTask
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.PdfTaskAction
import com.omniformat.app.domain.model.TaskStatus
import com.omniformat.app.domain.model.ToolWorkspaceId
import com.omniformat.app.system.OmniQuickWidgetProvider
import com.omniformat.app.ui.theme.OmniStrings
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

/**
 * Domain controller owning history task management (cancel, delete, batch delete, clear,
 * retry, rename), output continuation handoffs, and bounded offline file inspection.
 */
internal class HistoryTaskController(
    private val appContext: Context,
    private val uiState: MutableStateFlow<HomeUiState>,
    private val scope: CoroutineScope,
    private val taskRepository: TaskRepository,
    private val uriCacheRepository: UriCacheRepository,
    private val workScheduler: ConversionWorkScheduler,
    private val mediaStoreOutputWriter: MediaStoreOutputWriter,
    private val mediaFileInspector: MediaFileInspector,
    private val pipelineSessionId: AtomicLong,
    private val cancelHomeImport: () -> Unit,
    private val deleteUnreferencedStaged: (List<String>) -> Unit,
    private val importUris: (List<Uri>, Boolean) -> Unit,
    private val openToolWorkspace: (ToolWorkspaceId) -> Unit,
    private val appendToolUris: (List<Uri>) -> Unit,
    private val showBannerMessage: (String) -> Unit,
    private val newBanner: (String?) -> BannerEvent?,
    private val strings: () -> OmniStrings
) {
    private val inspectionToken = AtomicLong(0L)
    private var inspectionJob: Job? = null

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
                        taskRepository.update(sibling.id) { it.copy(jobId = newJobId, progress = 0f) }
                    }
                    workScheduler.enqueue(newJobId)
                }
            }
            uiState.update { it.copy(bannerEvent = newBanner(s.bannerTaskCancelled(previous.sourceName))) }
        }
    }

    fun deleteHistoryTask(taskId: String) {
        scope.launch {
            val removedPaths = taskRepository.find(taskId)
                ?.takeIf { it.status == TaskStatus.FAILED }
                ?.let { t -> t.sourcePaths + listOfNotNull(t.pdfSignImagePath.takeIf { it.isNotBlank() }) }
                .orEmpty()
            taskRepository.delete(taskId)
            if (removedPaths.isNotEmpty()) {
                deleteUnreferencedStaged(removedPaths)
            }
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
    }

    /** A3 One-tap retry for a failed task using its retained staged source copy. */
    fun retryFailedTask(task: ConversionTask) {
        if (task.status != TaskStatus.FAILED) return
        scope.launch {
            val s = strings()
            val needsPassword = task.pdfAction == PdfTaskAction.ENCRYPT_PDF ||
                task.pdfAction == PdfTaskAction.UNLOCK_PDF
            if (needsPassword) {
                uiState.update { it.copy(bannerEvent = newBanner(s.mediaExtras.taskRetryNeedsPassword)) }
                return@launch
            }
            val filesReady = withContext(Dispatchers.IO) {
                task.sourcePaths.isNotEmpty() &&
                    task.sourcePaths.all { path -> File(path).let { it.exists() && it.length() > 0L } } &&
                    (task.pdfSignImagePath.isBlank() || File(task.pdfSignImagePath).exists())
            }
            if (!filesReady) {
                uiState.update { it.copy(bannerEvent = newBanner(s.mediaExtras.taskRetrySourceMissing)) }
                return@launch
            }
            val newJobId = UUID.randomUUID().toString()
            val timestamp = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date())
            taskRepository.update(task.id) { current ->
                if (current.status != TaskStatus.FAILED) current
                else current.copy(
                    status = TaskStatus.QUEUED,
                    progress = 0f,
                    errorMessage = null,
                    statusDetail = null,
                    timestampText = timestamp,
                    jobId = newJobId
                )
            }
            workScheduler.enqueue(newJobId)
            uiState.update { it.copy(bannerEvent = newBanner(s.mediaExtras.taskRetryStarted)) }
        }
    }

    /** A1 Seamless output handoff: re-stage a completed task's output into General Format Conversion. */
    fun continueTaskToGeneralConvert(task: ConversionTask) {
        val uriStr = task.outputUriString
        if (uriStr.isNullOrBlank()) {
            showBannerMessage(strings().mediaExtras.taskContinueFileMissing)
            return
        }
        scope.launch {
            val uri = Uri.parse(uriStr)
            val readable = isUriReadable(uri)
            if (!readable) {
                showBannerMessage(strings().mediaExtras.taskContinueFileMissing)
                return@launch
            }
            importUris(listOf(uri), true)
        }
    }

    /** A1 Seamless output handoff: open target specialized workspace with the completed output pre-staged. */
    fun continueTaskToWorkspace(task: ConversionTask, toolId: ToolWorkspaceId) {
        val uriStr = task.outputUriString
        if (uriStr.isNullOrBlank()) {
            showBannerMessage(strings().mediaExtras.taskContinueFileMissing)
            return
        }
        scope.launch {
            val uri = Uri.parse(uriStr)
            val readable = isUriReadable(uri)
            if (!readable) {
                showBannerMessage(strings().mediaExtras.taskContinueFileMissing)
                return@launch
            }
            openToolWorkspace(toolId)
            appendToolUris(listOf(uri))
        }
    }

    /** A1 Seamless output handoff: safely probe & stage a completed output into a compatible pipeline runner. */
    fun continueTaskToPipeline(task: ConversionTask, pipeline: ConversionPipeline) {
        val uriStr = task.outputUriString
        if (uriStr.isNullOrBlank()) {
            showBannerMessage(strings().mediaExtras.taskContinueFileMissing)
            return
        }
        val sessionId = pipelineSessionId.incrementAndGet()
        scope.launch {
            val uri = Uri.parse(uriStr)
            val readable = isUriReadable(uri)
            if (!readable) {
                if (pipelineSessionId.get() == sessionId) {
                    showBannerMessage(strings().mediaExtras.taskContinueFileMissing)
                }
                return@launch
            }
            if (pipelineSessionId.get() != sessionId) return@launch

            val result = uriCacheRepository.stageUris(listOf(uri))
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
                showBannerMessage(message)
                return@launch
            }

            cancelHomeImport()

            var pathsToClean: List<String> = emptyList()
            var committed = false
            uiState.update { state ->
                if (pipelineSessionId.get() != sessionId) {
                    committed = false
                    pathsToClean = emptyList()
                    state
                } else {
                    committed = true
                    val closingHomeSheet = state.showQuickShareSheet || state.showConfigSheet
                    val oldPendingPaths = if (closingHomeSheet) {
                        state.pendingImportFiles.mapNotNull { it.cachedPath }
                    } else {
                        emptyList()
                    }
                    val oldPipelinePaths = state.pipelineStagedFiles.mapNotNull { it.cachedPath }
                    pathsToClean = oldPipelinePaths + oldPendingPaths + rejected.mapNotNull { it.cachedPath }
                    state.copy(
                        isImporting = false,
                        showQuickShareSheet = false,
                        showConfigSheet = false,
                        pendingImportFiles = if (closingHomeSheet) emptyList() else state.pendingImportFiles,
                        activePipelineForRun = pipeline,
                        pipelineStagedFiles = accepted,
                        showPipelineBuilder = false,
                        editingPipeline = null,
                        isForkingPipeline = false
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
                    it.copy(bannerEvent = newBanner(strings().bannerRenamed(renamed.finalFileName)))
                }
            }.onFailure { err ->
                uiState.update {
                    val s = strings()
                    it.copy(bannerEvent = newBanner(s.bannerRenameFailed(err.message ?: s.unknownErrorLabel)))
                }
            }
        }
    }

    fun clearHistoryRecords() {
        if (uiState.value.recentTasks.isEmpty()) return
        scope.launch {
            val failedPaths = taskRepository.tasks.value
                .filter { it.status == TaskStatus.FAILED }
                .flatMap { t -> t.sourcePaths + listOfNotNull(t.pdfSignImagePath.takeIf { it.isNotBlank() }) }
            taskRepository.clearFinished()
            if (failedPaths.isNotEmpty()) {
                deleteUnreferencedStaged(failedPaths)
            }
            OmniQuickWidgetProvider.clearLatestTaskSummary(appContext)
            uiState.update {
                it.copy(bannerEvent = newBanner(strings().bannerHistoryCleared))
            }
        }
    }

    fun deleteHistoryTasks(ids: Set<String>) {
        if (ids.isEmpty()) return
        scope.launch {
            val failedPaths = taskRepository.tasks.value
                .filter { it.status == TaskStatus.FAILED && it.id in ids }
                .flatMap { t -> t.sourcePaths + listOfNotNull(t.pdfSignImagePath.takeIf { it.isNotBlank() }) }
            taskRepository.deleteFinishedByIds(ids)
            if (failedPaths.isNotEmpty()) {
                deleteUnreferencedStaged(failedPaths)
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
                missingBanner = { newBanner(strings().mediaExtras.taskContinueFileMissing) },
                resolveAndInspect = ::resolveAndInspectTask
            )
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
                        state.copy(
                            isInspectingFile = false,
                            activeInspectionReport = null,
                            bannerEvent = missingBanner() ?: state.bannerEvent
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
                        state.copy(
                            isInspectingFile = false,
                            activeInspectionReport = null,
                            bannerEvent = missingBanner() ?: state.bannerEvent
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
