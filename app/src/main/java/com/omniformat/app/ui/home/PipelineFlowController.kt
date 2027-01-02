package com.omniformat.app.ui.home

import android.net.Uri
import com.omniformat.app.data.history.PipelineRepository
import com.omniformat.app.data.history.TaskRepository
import com.omniformat.app.data.io.UriCacheRepository
import com.omniformat.app.data.preferences.UserPreferencesRepository
import com.omniformat.app.domain.model.AppDistribution
import com.omniformat.app.domain.model.AppLanguage
import com.omniformat.app.domain.model.ConversionError
import com.omniformat.app.domain.model.ConversionPipeline
import com.omniformat.app.domain.model.ConversionTask
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.ImageEditOptions
import com.omniformat.app.domain.model.OcrScript
import com.omniformat.app.domain.model.OmniTab
import com.omniformat.app.domain.model.PipelineStepKind
import com.omniformat.app.domain.model.PipelineValidator
import com.omniformat.app.domain.model.QualityPreset
import com.omniformat.app.domain.model.TaskStatus
import com.omniformat.app.ui.theme.ConversionErrorFormatter
import com.omniformat.app.ui.theme.OmniStrings
import com.omniformat.app.work.ConversionWorkScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

/**
 * Domain controller owning multi-step pipeline runner/builder lifecycle, custom pipeline
 * persistence, staged input validation, quick-share handoff, secondary route synchronization,
 * and task enqueueing.
 */
internal class PipelineFlowController(
    private val uiState: MutableStateFlow<HomeUiState>,
    private val scope: CoroutineScope,
    private val pipelineRepository: PipelineRepository,
    private val taskRepository: TaskRepository,
    private val uriCacheRepository: UriCacheRepository,
    private val userPreferencesRepository: UserPreferencesRepository,
    private val workScheduler: ConversionWorkScheduler,
    private val pipelineSessionId: AtomicLong,
    private val cancelHomeImport: () -> Unit,
    private val deleteUnreferencedStaged: (List<String>) -> Unit,
    private val showBannerMessage: (String, BannerSeverity) -> Unit,
    private val newBanner: (String?, BannerSeverity, BannerAction?) -> BannerEvent?,
    private val strings: () -> OmniStrings,
    private val currentLanguage: () -> AppLanguage,
    private val onSavedStateChanged: () -> Unit
) {

    fun handle(action: PipelineAction) {
        when (action) {
            is PipelineAction.OpenRunner -> openPipelineRunner(action.pipeline)
            PipelineAction.DismissRunner -> dismissPipelineRunner()
            is PipelineAction.OpenBuilder -> openPipelineBuilder(action.initialPipeline, action.fork)
            PipelineAction.DismissBuilder -> dismissPipelineBuilder()
            is PipelineAction.SaveCustom -> saveCustomPipeline(action.pipeline)
            is PipelineAction.DeleteCustom -> deleteCustomPipeline(action.pipelineId)
            is PipelineAction.RemoveStagedFile -> removePipelineStagedFile(action.index)
            is PipelineAction.RunActive -> runActivePipeline(action.watermarkOverride, action.pdfPassword, action.zipPassword)
        }
    }

    private fun notifyOcrUnavailable() {
        uiState.update {
            BannerQueue.enqueue(
                it,
                newBanner(
                    ConversionErrorFormatter.format(ConversionError.FeatureUnavailableInFoss("OCR"), currentLanguage()),
                    BannerSeverity.INFO,
                    null
                )
            )
        }
    }

    fun onPipelinesUpdated(list: List<ConversionPipeline>, isLoaded: Boolean = true) {
        var droppedPaths: List<String> = emptyList()
        uiState.update { state ->
            droppedPaths = emptyList()
            val filteredRoutes = state.secondaryRoutes.filterNot { route ->
                when (route) {
                    is OmniRoute.PipelineRunner -> {
                        val matched = list.firstOrNull { it.id == route.pipelineId }
                        shouldRemovePipelineRunnerRoute(matched, isLoaded)
                    }
                    is OmniRoute.PipelineEditor -> {
                        val editId = route.editingPipelineId
                        if (editId == null) {
                            false
                        } else {
                            val matched = list.firstOrNull { it.id == editId }
                            shouldRemovePipelineRunnerRoute(matched, isLoaded)
                        }
                    }
                    else -> false
                }
            }
            val topRunnerRoute = filteredRoutes.lastOrNull { it is OmniRoute.PipelineRunner } as? OmniRoute.PipelineRunner
            val hydratedActive = topRunnerRoute?.let { runner ->
                list.firstOrNull { it.id == runner.pipelineId }
            }
            val topEditorRoute = filteredRoutes.lastOrNull { it is OmniRoute.PipelineEditor } as? OmniRoute.PipelineEditor
            val hydratedEditor = topEditorRoute?.editingPipelineId?.let { editId ->
                list.firstOrNull { it.id == editId }
            } ?: if (topEditorRoute != null) state.pipeline.editingPipeline else null
            val keepPendingCustomStaged = !isLoaded && topRunnerRoute != null && hydratedActive == null
            droppedPaths = if (hydratedActive == null && !keepPendingCustomStaged && state.pipeline.pipelineStagedFiles.isNotEmpty()) {
                state.pipeline.pipelineStagedFiles.mapNotNull { it.cachedPath }
            } else {
                emptyList()
            }
            state.copy(
                secondaryRoutes = filteredRoutes,
                pipeline = state.pipeline.copy(
                    pipelines = list,
                    pipelinesLoaded = isLoaded,
                    activePipelineForRun = hydratedActive,
                    pipelineStagedFiles = if (hydratedActive == null && !keepPendingCustomStaged) emptyList() else state.pipeline.pipelineStagedFiles,
                    showPipelineBuilder = topEditorRoute != null,
                    editingPipeline = hydratedEditor,
                    isForkingPipeline = topEditorRoute?.isForking ?: false
                )
            )
        }
        if (droppedPaths.isNotEmpty()) deleteUnreferencedStaged(droppedPaths)
        onSavedStateChanged()
    }

    fun openPipelineRunner(pipeline: ConversionPipeline) {
        if (isBlockedOfflineOcr(pipeline)) {
            notifyOcrUnavailable()
            return
        }
        pipelineSessionId.incrementAndGet()
        var oldPaths: List<String> = emptyList()
        uiState.update { state ->
            oldPaths = state.pipeline.pipelineStagedFiles.mapNotNull { f -> f.cachedPath }
            state.copy(
                secondaryRoutes = OmniBackStack.push(
                    state.secondaryRoutes.filterNot { it is OmniRoute.PipelineRunner },
                    OmniRoute.PipelineRunner(pipeline.id)
                ),
                pipeline = state.pipeline.copy(
                    activePipelineForRun = pipeline,
                    pipelineStagedFiles = emptyList()
                )
            )
        }
        deleteUnreferencedStaged(oldPaths)
        onSavedStateChanged()
    }

    fun dismissPipelineRunner() {
        pipelineSessionId.incrementAndGet()
        var dropped: List<String> = emptyList()
        uiState.update { state ->
            dropped = state.pipeline.pipelineStagedFiles.mapNotNull { f -> f.cachedPath }
            state.copy(
                secondaryRoutes = state.secondaryRoutes.filterNot { it is OmniRoute.PipelineRunner },
                pipeline = state.pipeline.copy(
                    activePipelineForRun = null,
                    pipelineStagedFiles = emptyList()
                )
            )
        }
        deleteUnreferencedStaged(dropped)
        onSavedStateChanged()
    }

    fun openPipelineBuilder(
        initialPipeline: ConversionPipeline? = null,
        fork: Boolean = false
    ) {
        if (initialPipeline != null && isBlockedOfflineOcr(initialPipeline)) {
            notifyOcrUnavailable()
            return
        }
        pipelineSessionId.incrementAndGet()
        uiState.update { state ->
            state.copy(
                secondaryRoutes = OmniBackStack.push(
                    state.secondaryRoutes.filterNot { it is OmniRoute.PipelineEditor },
                    OmniRoute.PipelineEditor(
                        editingPipelineId = initialPipeline?.id,
                        isForking = fork
                    )
                ),
                pipeline = state.pipeline.copy(
                    showPipelineBuilder = true,
                    editingPipeline = initialPipeline,
                    isForkingPipeline = fork
                )
            )
        }
        onSavedStateChanged()
    }

    fun dismissPipelineBuilder() {
        uiState.update { state ->
            val nextRoutes = state.secondaryRoutes.filterNot { it is OmniRoute.PipelineEditor }
            val topRunner = nextRoutes.lastOrNull { it is OmniRoute.PipelineRunner } as? OmniRoute.PipelineRunner
            val hydratedActive = topRunner?.let { runner ->
                state.pipeline.pipelines.firstOrNull { it.id == runner.pipelineId }
                    ?: state.pipeline.activePipelineForRun?.takeIf { it.id == runner.pipelineId }
            }
            state.copy(
                secondaryRoutes = nextRoutes,
                pipeline = state.pipeline.copy(
                    activePipelineForRun = hydratedActive,
                    showPipelineBuilder = false,
                    editingPipeline = null,
                    isForkingPipeline = false
                )
            )
        }
        onSavedStateChanged()
    }

    fun saveCustomPipeline(pipeline: ConversionPipeline) {
        if (isBlockedOfflineOcr(pipeline)) {
            notifyOcrUnavailable()
            return
        }
        val validation = PipelineValidator.validate(pipeline)
        if (!validation.isValid) {
            showBannerMessage(
                ConversionErrorFormatter.format(ConversionError.InvalidPipelineConfig, currentLanguage()),
                BannerSeverity.ERROR
            )
            return
        }
        val wasForking = uiState.value.pipeline.isForkingPipeline
        scope.launch {
            runCatching { pipelineRepository.saveCustomPipeline(pipeline) }
                .onSuccess {
                    var droppedPaths: List<String> = emptyList()
                    uiState.update { state ->
                        droppedPaths = emptyList()
                        val withoutEditor = state.secondaryRoutes.filterNot { it is OmniRoute.PipelineEditor }
                        val underlyingRunner = withoutEditor.lastOrNull {
                            it is OmniRoute.PipelineRunner
                        } as? OmniRoute.PipelineRunner
                        val updatedRoutes = when {
                            underlyingRunner == null -> withoutEditor
                            wasForking -> withoutEditor.map { route ->
                                if (route is OmniRoute.PipelineRunner) OmniRoute.PipelineRunner(pipeline.id) else route
                            }
                            else -> withoutEditor
                        }
                        val nextActive = when {
                            underlyingRunner == null -> null
                            wasForking || underlyingRunner.pipelineId == pipeline.id -> pipeline
                            else -> state.pipeline.pipelines.firstOrNull { it.id == underlyingRunner.pipelineId }
                                ?: state.pipeline.activePipelineForRun
                        }
                        val keepStaged = nextActive != null && state.pipeline.pipelineStagedFiles.all {
                            nextActive.inputDomain.accepts(it.format)
                        }
                        if (!keepStaged && state.pipeline.pipelineStagedFiles.isNotEmpty()) {
                            droppedPaths = state.pipeline.pipelineStagedFiles.mapNotNull { it.cachedPath }
                        }
                        BannerQueue.enqueue(
                            state.copy(
                                secondaryRoutes = updatedRoutes,
                                pipeline = state.pipeline.copy(
                                    activePipelineForRun = nextActive,
                                    pipelineStagedFiles = if (keepStaged) state.pipeline.pipelineStagedFiles else emptyList(),
                                    showPipelineBuilder = false,
                                    editingPipeline = null,
                                    isForkingPipeline = false
                                )
                            ),
                            newBanner(strings().v120.pipelineSavedBanner, BannerSeverity.SUCCESS, null)
                        )
                    }
                    if (droppedPaths.isNotEmpty()) deleteUnreferencedStaged(droppedPaths)
                    onSavedStateChanged()
                }
                .onFailure { err ->
                    if (err is kotlinx.coroutines.CancellationException) throw err
                    if (err is Error) throw err
                    showBannerMessage(
                        ConversionErrorFormatter.format(ConversionError.InvalidPipelineConfig, currentLanguage()),
                        BannerSeverity.ERROR
                    )
                }
        }
    }

    fun deleteCustomPipeline(pipelineId: String) {
        if (uiState.value.pipeline.activePipelineForRun?.id == pipelineId) {
            pipelineSessionId.incrementAndGet()
        }
        scope.launch {
            pipelineRepository.deleteCustomPipeline(pipelineId)
            var dropped: List<String> = emptyList()
            var closedActive = false
            uiState.update { state ->
                dropped = emptyList()
                closedActive = false
                val p = state.pipeline
                val closingActive = p.activePipelineForRun?.id == pipelineId
                val closingEditor = p.editingPipeline?.id == pipelineId
                if (closingActive) {
                    closedActive = true
                    dropped = p.pipelineStagedFiles.mapNotNull { it.cachedPath }
                }
                val nextRoutes = state.secondaryRoutes.filterNot { route ->
                    (closingActive && route is OmniRoute.PipelineRunner && route.pipelineId == pipelineId) ||
                        (closingEditor && route is OmniRoute.PipelineEditor)
                }
                BannerQueue.enqueue(
                    state.copy(
                        secondaryRoutes = nextRoutes,
                        pipeline = p.copy(
                            activePipelineForRun = if (closingActive) null else p.activePipelineForRun,
                            pipelineStagedFiles = if (closingActive) emptyList() else p.pipelineStagedFiles,
                            showPipelineBuilder = if (closingEditor) false else p.showPipelineBuilder,
                            editingPipeline = if (closingEditor) null else p.editingPipeline,
                            isForkingPipeline = if (closingEditor) false else p.isForkingPipeline
                        )
                    ),
                    newBanner(strings().v120.pipelineDeletedBanner, BannerSeverity.INFO, null)
                )
            }
            if (closedActive) pipelineSessionId.incrementAndGet()
            if (dropped.isNotEmpty()) deleteUnreferencedStaged(dropped)
            onSavedStateChanged()
        }
    }

    fun removePipelineStagedFile(index: Int) {
        val current = uiState.value.pipeline.pipelineStagedFiles
        if (index !in current.indices) return
        val removedPath = current[index].cachedPath
        uiState.update { state ->
            val updated = state.pipeline.pipelineStagedFiles.toMutableList().also {
                if (index in it.indices) it.removeAt(index)
            }
            state.copy(pipeline = state.pipeline.copy(pipelineStagedFiles = updated))
        }
        if (removedPath != null) deleteUnreferencedStaged(listOf(removedPath))
    }

    fun stagePipelineUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val immediatePipeline = uiState.value.pipeline.activePipelineForRun
        val pendingRouteId = if (immediatePipeline == null) {
            (uiState.value.secondaryRoutes.lastOrNull { it is OmniRoute.PipelineRunner } as? OmniRoute.PipelineRunner)?.pipelineId
        } else {
            null
        }
        if (immediatePipeline == null && pendingRouteId == null) return
        val sessionId = pipelineSessionId.get()
        scope.launch {
            val pipeline = immediatePipeline ?: run {
                pipelineRepository.awaitLoaded()
                if (pipelineSessionId.get() != sessionId) return@launch
                pipelineRepository.pipelines.value.firstOrNull { it.id == pendingRouteId }
            } ?: return@launch
            if (isBlockedOfflineOcr(pipeline)) {
                notifyOcrUnavailable()
                return@launch
            }
            val result = uriCacheRepository.stageUris(uris)
            val accepted = result.imported.filter { pipeline.acceptsInitialFormat(it.format) }
            val rejected = result.imported - accepted.toSet()
            if (pipelineSessionId.get() != sessionId) {
                deleteUnreferencedStaged(result.imported.mapNotNull { it.cachedPath })
                return@launch
            }
            deleteUnreferencedStaged(rejected.mapNotNull { it.cachedPath })
            if (accepted.isEmpty()) {
                val s = strings()
                val msg = if (result.storageIssue != null) {
                    s.v150.storageInsufficientShort(
                        uriCacheRepository.formatBytesPublic(result.storageIssue.availableBytes)
                    )
                } else {
                    val names = (result.unsupportedNames + rejected.map { it.displayName }).joinToString(", ")
                    s.bannerUnsupported(names)
                }
                showBannerMessage(msg, BannerSeverity.ERROR)
                return@launch
            }
            if (rejected.isNotEmpty()) {
                val skippedNames = rejected.joinToString(", ") { it.displayName }
                showBannerMessage(strings().bannerUnsupported(skippedNames), BannerSeverity.INFO)
            }
            var oldPaths: List<String> = emptyList()
            var committed = false
            uiState.update { state ->
                committed = false
                oldPaths = emptyList()
                val routeMatches = state.pipeline.activePipelineForRun?.id == pipeline.id ||
                    (state.pipeline.activePipelineForRun == null &&
                        state.secondaryRoutes.any { it is OmniRoute.PipelineRunner && it.pipelineId == pipeline.id })
                if (pipelineSessionId.get() != sessionId || !routeMatches) {
                    state
                } else {
                    committed = true
                    oldPaths = state.pipeline.pipelineStagedFiles.mapNotNull { it.cachedPath }
                    state.copy(
                        pipeline = state.pipeline.copy(
                            activePipelineForRun = state.pipeline.activePipelineForRun ?: pipeline,
                            pipelineStagedFiles = accepted
                        )
                    )
                }
            }
            if (!committed) {
                deleteUnreferencedStaged(accepted.mapNotNull { it.cachedPath })
            } else {
                deleteUnreferencedStaged(oldPaths)
            }
        }
    }

    fun runActivePipeline(watermarkOverride: String, pdfPassword: String, zipPassword: String) {
        val state = uiState.value
        val pipeline = state.pipeline.activePipelineForRun ?: return
        if (isBlockedOfflineOcr(pipeline)) {
            notifyOcrUnavailable()
            return
        }
        val files = state.pipeline.pipelineStagedFiles
        if (files.isEmpty()) return
        for (file in files) {
            val check = PipelineValidator.validate(pipeline, file.format)
            if (!check.isValid) {
                val reason = ConversionErrorFormatter.format(ConversionError.InvalidPipelineConfig, currentLanguage())
                showBannerMessage("${file.displayName}: $reason", BannerSeverity.ERROR)
                return
            }
        }
        if (pipeline.requiresPdfProtectPassword && pdfPassword.isBlank()) {
            showBannerMessage(strings().v120.pipelineRunnerPdfPassRequiredCta, BannerSeverity.ERROR)
            return
        }
        val firstFmt = files.first().format
        val validation = PipelineValidator.validate(pipeline, firstFmt)
        val effectivePipeline = if (watermarkOverride.isNotBlank()) {
            pipeline.copy(
                steps = pipeline.steps.map { step ->
                    if (step.kind == PipelineStepKind.IMAGE_WATERMARK ||
                        step.kind == PipelineStepKind.PDF_WATERMARK
                    ) {
                        step.copy(watermarkText = watermarkOverride.take(48))
                    } else {
                        step
                    }
                }
            )
        } else {
            pipeline
        }
        val finalTarget = validation.finalOutputFormat ?: pipeline.resolvedFinalOutputFormat(firstFmt)
        val effectiveTarget = if (files.size > 1 && effectivePipeline.steps.none { it.kind.mergesMultipleIntoSingle }) {
            FileFormat.ZIP
        } else {
            finalTarget
        }
        val jobId = UUID.randomUUID().toString()
        val s = strings()
        val timestamp = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date())
        val subfolder = userPreferencesRepository.getOutputSubfolder()
        val totalSize = files.sumOf { it.sizeBytes }
        val pipeTitle = if (pipeline.isBuiltIn) {
            s.v120.builtInPipelineName(pipeline.builtInKey.orEmpty())
        } else {
            pipeline.name
        }
        val firstBase = files.first().displayName.substringBeforeLast('.')
        val task = ConversionTask(
            id = UUID.randomUUID().toString(),
            sourceName = if (files.size == 1) files.first().displayName else "$pipeTitle (${files.size})",
            sourceFormat = firstFmt,
            targetFormat = effectiveTarget,
            quality = QualityPreset.RECOMMENDED,
            fileSizeText = UriCacheRepository.formatBytes(totalSize),
            sourceSizeBytes = totalSize,
            progress = 0f,
            status = TaskStatus.QUEUED,
            outputDisplayPath = "Download/$subfolder/...",
            timestampText = timestamp,
            jobId = jobId,
            sourcePaths = files.mapNotNull { it.cachedPath },
            outputBaseName = "${firstBase}_flow",
            archivePassword = zipPassword,
            pdfProtectPassword = pdfPassword,
            pdfWatermarkText = watermarkOverride.take(48),
            pipelineSpecJson = ConversionPipeline.toJson(effectivePipeline).toString()
        )
        pipelineSessionId.incrementAndGet()
        uiState.update { current ->
            BannerQueue.enqueue(
                current.copy(
                    selectedTab = OmniTab.HOME,
                    secondaryRoutes = current.secondaryRoutes.filterNot { it is OmniRoute.PipelineRunner },
                    pipeline = current.pipeline.copy(
                        activePipelineForRun = null,
                        pipelineStagedFiles = emptyList()
                    )
                ),
                newBanner(s.v120.pipelineEnqueuedBanner, BannerSeverity.INFO, null)
            )
        }
        onSavedStateChanged()
        scope.launch {
            taskRepository.insertAll(listOf(task))
            workScheduler.enqueue(jobId)
        }
    }

    /**
     * Hands externally shared staged files straight into a compatible multi-step pipeline runner
     * without re-reading expiring external URIs. Cancels any in-flight share import and bumps
     * [pipelineSessionId] so late async staging cannot overwrite or reopen sheets.
     */
    fun applyQuickSharePipeline(pipeline: ConversionPipeline) {
        if (isBlockedOfflineOcr(pipeline)) {
            notifyOcrUnavailable()
            return
        }
        cancelHomeImport()
        pipelineSessionId.incrementAndGet()

        var pathsToClean: List<String> = emptyList()
        uiState.update { state ->
            pathsToClean = emptyList()
            val qi = state.quickImport
            if (!qi.showQuickShareSheet && qi.pendingImportFiles.isEmpty()) {
                pathsToClean = emptyList()
                return@update state
            }
            val incoming = qi.pendingImportFiles
            val accepted = incoming.filter { pipeline.acceptsInitialFormat(it.format) }
            val rejected = incoming - accepted.toSet()
            val resetQuickImport = qi.copy(
                isImporting = false,
                showQuickShareSheet = false,
                showConfigSheet = false,
                pendingImportFiles = emptyList(),
                extractArchiveSelected = false,
                customOutputName = "",
                homeArchivePassword = "",
                homeImageEditOptions = ImageEditOptions(),
                homeEnableScannedPdfOcr = false,
                homeOcrScript = OcrScript.CHINESE
            )
            if (incoming.isNotEmpty() && accepted.isEmpty()) {
                pathsToClean = rejected.mapNotNull { it.cachedPath }
                val names = rejected.joinToString(", ") { it.displayName }
                BannerQueue.enqueue(
                    state.copy(quickImport = resetQuickImport),
                    newBanner(strings().bannerUnsupported(names), BannerSeverity.ERROR, null)
                )
            } else {
                val oldPipelinePaths = state.pipeline.pipelineStagedFiles.mapNotNull { it.cachedPath }
                pathsToClean = oldPipelinePaths + rejected.mapNotNull { it.cachedPath }
                val skippedBanner = if (rejected.isNotEmpty()) {
                    newBanner(
                        strings().bannerUnsupported(rejected.joinToString(", ") { it.displayName }),
                        BannerSeverity.INFO,
                        null
                    )
                } else {
                    null
                }
                BannerQueue.enqueue(
                    state.copy(
                        secondaryRoutes = OmniBackStack.push(
                            state.secondaryRoutes.filterNot {
                                it is OmniRoute.PipelineRunner || it is OmniRoute.PipelineEditor
                            },
                            OmniRoute.PipelineRunner(pipeline.id)
                        ),
                        quickImport = resetQuickImport,
                        pipeline = state.pipeline.copy(
                            activePipelineForRun = pipeline,
                            pipelineStagedFiles = accepted,
                            showPipelineBuilder = false,
                            editingPipeline = null,
                            isForkingPipeline = false
                        )
                    ),
                    skippedBanner
                )
            }
        }
        if (pathsToClean.isNotEmpty()) {
            deleteUnreferencedStaged(pathsToClean)
        }
        onSavedStateChanged()
    }

    companion object {
        internal fun isBlockedOfflineOcr(
            pipeline: ConversionPipeline,
            hasOfflineOcr: Boolean = AppDistribution.hasOfflineOcr
        ): Boolean = !hasOfflineOcr && pipeline.steps.any { it.kind == PipelineStepKind.OFFLINE_OCR }

        internal fun shouldRemovePipelineRunnerRoute(
            matched: ConversionPipeline?,
            isLoaded: Boolean,
            hasOfflineOcr: Boolean = AppDistribution.hasOfflineOcr
        ): Boolean = (isLoaded && matched == null) ||
            (matched != null && isBlockedOfflineOcr(matched, hasOfflineOcr))
    }
}
