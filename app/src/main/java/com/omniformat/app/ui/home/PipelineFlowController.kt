package com.omniformat.app.ui.home

import android.net.Uri
import com.omniformat.app.data.history.PipelineRepository
import com.omniformat.app.data.history.TaskRepository
import com.omniformat.app.data.io.UriCacheRepository
import com.omniformat.app.data.preferences.UserPreferencesRepository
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
 * persistence, staged input validation, quick-share handoff, and task enqueueing.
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
    private val showBannerMessage: (String) -> Unit,
    private val newBanner: (String?) -> BannerEvent?,
    private val strings: () -> OmniStrings,
    private val onSavedStateChanged: () -> Unit
) {

    fun openPipelineRunner(pipeline: ConversionPipeline) {
        pipelineSessionId.incrementAndGet()
        var oldPaths: List<String> = emptyList()
        uiState.update {
            oldPaths = it.pipelineStagedFiles.mapNotNull { f -> f.cachedPath }
            it.copy(
                activePipelineForRun = pipeline,
                pipelineStagedFiles = emptyList()
            )
        }
        deleteUnreferencedStaged(oldPaths)
    }

    fun dismissPipelineRunner() {
        pipelineSessionId.incrementAndGet()
        var dropped: List<String> = emptyList()
        uiState.update {
            dropped = it.pipelineStagedFiles.mapNotNull { f -> f.cachedPath }
            it.copy(
                activePipelineForRun = null,
                pipelineStagedFiles = emptyList()
            )
        }
        deleteUnreferencedStaged(dropped)
    }

    fun openPipelineBuilder(
        initialPipeline: ConversionPipeline? = null,
        fork: Boolean = false
    ) {
        pipelineSessionId.incrementAndGet()
        var dropped: List<String> = emptyList()
        uiState.update {
            dropped = it.pipelineStagedFiles.mapNotNull { f -> f.cachedPath }
            it.copy(
                activePipelineForRun = null,
                pipelineStagedFiles = emptyList(),
                showPipelineBuilder = true,
                editingPipeline = initialPipeline,
                isForkingPipeline = fork
            )
        }
        deleteUnreferencedStaged(dropped)
    }

    fun dismissPipelineBuilder() {
        uiState.update {
            it.copy(
                showPipelineBuilder = false,
                editingPipeline = null,
                isForkingPipeline = false
            )
        }
    }

    fun saveCustomPipeline(pipeline: ConversionPipeline) {
        val validation = PipelineValidator.validate(pipeline)
        if (!validation.isValid) {
            showBannerMessage(validation.errorReason ?: "流程配置无效")
            return
        }
        scope.launch {
            pipelineRepository.saveCustomPipeline(pipeline)
            uiState.update {
                it.copy(
                    showPipelineBuilder = false,
                    editingPipeline = null,
                    isForkingPipeline = false,
                    bannerEvent = newBanner(strings().v120.pipelineSavedBanner)
                )
            }
        }
    }

    fun deleteCustomPipeline(pipelineId: String) {
        if (uiState.value.activePipelineForRun?.id == pipelineId) {
            pipelineSessionId.incrementAndGet()
        }
        scope.launch {
            pipelineRepository.deleteCustomPipeline(pipelineId)
            var dropped: List<String> = emptyList()
            uiState.update { state ->
                val closingActive = state.activePipelineForRun?.id == pipelineId
                if (closingActive) {
                    pipelineSessionId.incrementAndGet()
                    dropped = state.pipelineStagedFiles.mapNotNull { it.cachedPath }
                } else {
                    dropped = emptyList()
                }
                state.copy(
                    activePipelineForRun = if (closingActive) null else state.activePipelineForRun,
                    pipelineStagedFiles = if (closingActive) emptyList() else state.pipelineStagedFiles,
                    bannerEvent = newBanner(strings().v120.pipelineDeletedBanner)
                )
            }
            if (dropped.isNotEmpty()) deleteUnreferencedStaged(dropped)
        }
    }

    fun removePipelineStagedFile(index: Int) {
        val current = uiState.value.pipelineStagedFiles
        if (index !in current.indices) return
        val removedPath = current[index].cachedPath
        uiState.update { state ->
            val updated = state.pipelineStagedFiles.toMutableList().also {
                if (index in it.indices) it.removeAt(index)
            }
            state.copy(pipelineStagedFiles = updated)
        }
        if (removedPath != null) deleteUnreferencedStaged(listOf(removedPath))
    }

    fun stagePipelineUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val pipeline = uiState.value.activePipelineForRun ?: return
        val sessionId = pipelineSessionId.get()
        scope.launch {
            val result = uriCacheRepository.stageUris(uris)
            val accepted = result.imported.filter { pipeline.acceptsInitialFormat(it.format) }
            val rejected = result.imported - accepted.toSet()
            if (pipelineSessionId.get() != sessionId) {
                deleteUnreferencedStaged(result.imported.mapNotNull { it.cachedPath })
                return@launch
            }
            deleteUnreferencedStaged(rejected.mapNotNull { it.cachedPath })
            if (accepted.isEmpty()) {
                val names = (result.unsupportedNames + rejected.map { it.displayName }).joinToString(", ")
                showBannerMessage(strings().bannerUnsupported(names))
                return@launch
            }
            if (rejected.isNotEmpty()) {
                val skippedNames = rejected.joinToString(", ") { it.displayName }
                showBannerMessage(strings().bannerUnsupported(skippedNames))
            }
            var oldPaths: List<String> = emptyList()
            var committed = false
            uiState.update { state ->
                if (pipelineSessionId.get() != sessionId || state.activePipelineForRun?.id != pipeline.id) {
                    committed = false
                    oldPaths = emptyList()
                    state
                } else {
                    committed = true
                    oldPaths = state.pipelineStagedFiles.mapNotNull { it.cachedPath }
                    state.copy(pipelineStagedFiles = accepted)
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
        val pipeline = state.activePipelineForRun ?: return
        val files = state.pipelineStagedFiles
        if (files.isEmpty()) return
        for (file in files) {
            val check = PipelineValidator.validate(pipeline, file.format)
            if (!check.isValid) {
                showBannerMessage("${file.displayName}：${check.errorReason ?: "输入格式不兼容此流程"}")
                return
            }
        }
        if (pipeline.requiresPdfProtectPassword && pdfPassword.isBlank()) {
            showBannerMessage(strings().v120.pipelineRunnerPdfPassRequiredCta)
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
        uiState.update {
            it.copy(
                activePipelineForRun = null,
                pipelineStagedFiles = emptyList(),
                selectedTab = OmniTab.HOME,
                bannerEvent = newBanner(s.v120.pipelineEnqueuedBanner)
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
        cancelHomeImport()
        pipelineSessionId.incrementAndGet()

        var pathsToClean: List<String> = emptyList()
        uiState.update { state ->
            if (!state.showQuickShareSheet && state.pendingImportFiles.isEmpty()) {
                pathsToClean = emptyList()
                return@update state
            }
            val incoming = state.pendingImportFiles
            val accepted = incoming.filter { pipeline.acceptsInitialFormat(it.format) }
            val rejected = incoming - accepted.toSet()
            if (incoming.isNotEmpty() && accepted.isEmpty()) {
                pathsToClean = rejected.mapNotNull { it.cachedPath }
                val names = rejected.joinToString(", ") { it.displayName }
                state.copy(
                    isImporting = false,
                    showQuickShareSheet = false,
                    showConfigSheet = false,
                    pendingImportFiles = emptyList(),
                    extractArchiveSelected = false,
                    customOutputName = "",
                    homeArchivePassword = "",
                    homeImageEditOptions = ImageEditOptions(),
                    homeEnableScannedPdfOcr = false,
                    homeOcrScript = OcrScript.CHINESE,
                    bannerEvent = newBanner(strings().bannerUnsupported(names))
                )
            } else {
                val oldPipelinePaths = state.pipelineStagedFiles.mapNotNull { it.cachedPath }
                pathsToClean = oldPipelinePaths + rejected.mapNotNull { it.cachedPath }
                val skippedBanner = if (rejected.isNotEmpty()) {
                    newBanner(strings().bannerUnsupported(rejected.joinToString(", ") { it.displayName }))
                } else {
                    state.bannerEvent
                }
                state.copy(
                    isImporting = false,
                    showQuickShareSheet = false,
                    showConfigSheet = false,
                    pendingImportFiles = emptyList(),
                    extractArchiveSelected = false,
                    customOutputName = "",
                    homeArchivePassword = "",
                    homeImageEditOptions = ImageEditOptions(),
                    homeEnableScannedPdfOcr = false,
                    homeOcrScript = OcrScript.CHINESE,
                    activePipelineForRun = pipeline,
                    pipelineStagedFiles = accepted,
                    showPipelineBuilder = false,
                    editingPipeline = null,
                    isForkingPipeline = false,
                    bannerEvent = skippedBanner
                )
            }
        }
        if (pathsToClean.isNotEmpty()) {
            deleteUnreferencedStaged(pathsToClean)
        }
    }
}
