package com.omniformat.app.ui.home

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.omniformat.app.data.engine.ArchiveConverter
import com.omniformat.app.data.engine.BarcodeCodecEngine
import com.omniformat.app.data.engine.DocumentSuiteEngine
import com.omniformat.app.data.engine.PdfToolbox
import com.omniformat.app.data.engine.PrivacySecurityEngine
import com.omniformat.app.data.engine.VideoToolbox
import com.omniformat.app.data.history.RecipeRepository
import com.omniformat.app.data.history.SavedSignatureRepository
import com.omniformat.app.data.history.TaskRepository
import com.omniformat.app.data.io.ImportBatchResult
import com.omniformat.app.data.io.UriCacheRepository
import com.omniformat.app.data.preferences.UserPreferencesRepository
import com.omniformat.app.domain.model.A4LayoutMode
import com.omniformat.app.domain.model.A4MarginPreset
import com.omniformat.app.domain.model.AppDistribution
import com.omniformat.app.domain.model.BarcodeFormatOption
import com.omniformat.app.domain.model.ConversionError
import com.omniformat.app.domain.model.ConversionRecipe
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.ImageEditOptions
import com.omniformat.app.domain.model.ImageGridMode
import com.omniformat.app.domain.model.ImportedFileItem
import com.omniformat.app.domain.model.MediaCategory
import com.omniformat.app.domain.model.OcrScript
import com.omniformat.app.domain.model.OmniTab
import com.omniformat.app.domain.model.PdfOutlineBookmark
import com.omniformat.app.domain.model.PdfPageNumberFormat
import com.omniformat.app.domain.model.PdfPageNumberPosition
import com.omniformat.app.domain.model.PdfPagePlanItem
import com.omniformat.app.domain.model.PdfSignDateFormat
import com.omniformat.app.domain.model.PdfSignPageScope
import com.omniformat.app.domain.model.PdfWatermarkOptions
import com.omniformat.app.domain.model.PerspectiveQuad
import com.omniformat.app.domain.model.QrEccLevel
import com.omniformat.app.domain.model.QualityPreset
import com.omniformat.app.domain.model.RedactionBox
import com.omniformat.app.domain.model.RedactionOp
import com.omniformat.app.domain.model.RedactionStroke
import com.omniformat.app.domain.model.RedactionStyle
import com.omniformat.app.domain.model.RedactionToolMode
import com.omniformat.app.domain.model.ScanEnhanceMode
import com.omniformat.app.domain.model.StitchOrientation
import com.omniformat.app.domain.model.ToolWorkspaceId
import com.omniformat.app.domain.model.ToolWorkspaceSpec
import com.omniformat.app.domain.model.VideoCropAspect
import com.omniformat.app.domain.model.VideoRotationOption
import com.omniformat.app.domain.model.spec
import com.omniformat.app.domain.routing.FormatRouter
import com.omniformat.app.system.OmniShortcutManager
import com.omniformat.app.ui.components.RouteBPreviewCache
import com.omniformat.app.ui.components.RouteCPreviewCache
import com.omniformat.app.ui.theme.ConversionErrorFormatter
import com.omniformat.app.ui.theme.OmniStrings
import com.omniformat.app.ui.tools.WorkspaceThumbnailCache
import com.omniformat.app.work.ConversionWorkScheduler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Domain controller owning specialized tool workspace lifecycle, staged file/folder imports,
 * recipes, PDF/media/OCR/watermark/signature/redaction/privacy/archive controls, and
 * conversion task enqueueing for both quick-import and specialized workspaces.
 */
internal class ToolWorkspaceController(
    private val appContext: Context,
    private val uiState: MutableStateFlow<HomeUiState>,
    private val scope: CoroutineScope,
    private val uriCacheRepository: UriCacheRepository,
    private val taskRepository: TaskRepository,
    private val recipeRepository: RecipeRepository,
    private val workScheduler: ConversionWorkScheduler,
    private val userPreferencesRepository: UserPreferencesRepository,
    private val pdfToolbox: PdfToolbox,
    private val videoToolbox: VideoToolbox,
    private val documentSuiteEngine: DocumentSuiteEngine,
    private val privacySecurityEngine: PrivacySecurityEngine,
    private val archiveConverter: ArchiveConverter,
    private val savedSignatureRepository: SavedSignatureRepository,
    private val cancelHomeImport: () -> Unit,
    private val deleteUnreferencedStaged: (List<String>) -> Unit,
    private val saveSavedState: (HomeUiState) -> Unit,
    private val newBanner: (String?, BannerSeverity, BannerAction?) -> BannerEvent?,
    private val strings: () -> OmniStrings
) {
    private val workspaceSessionId = AtomicLong(0L)
    private val activeToolImportCount = AtomicInteger(0)
    private var archiveProbeJob: Job? = null
    private var archivePreviewJob: Job? = null
    private var metadataInspectJob: Job? = null
    private var barcodeDecodeJob: Job? = null
    private val barcodeCodecEngine by lazy { BarcodeCodecEngine(appContext) }

    private inline fun updateWorkspace(transform: (WorkspaceUiState) -> WorkspaceUiState) {
        uiState.update { state -> state.copy(workspace = transform(state.workspace)) }
    }

    private inline fun updateAndSyncSavedState(transform: (HomeUiState) -> HomeUiState) {
        val next = uiState.updateAndGet(transform)
        saveSavedState(next)
    }

    private fun resetWorkspaceState(
        current: HomeUiState,
        toolId: ToolWorkspaceId? = null,
        targets: List<FileFormat> = emptyList(),
        defaultTarget: FileFormat? = null
    ): WorkspaceUiState = WorkspaceUiState(
        activeToolWorkspace = toolId,
        toolAvailableTargets = targets,
        toolSelectedTarget = defaultTarget,
        toolImageEditOptions = if (toolId == ToolWorkspaceId.WORKFLOW_STRIP_EXIF) {
            ImageEditOptions(stripExif = true)
        } else {
            ImageEditOptions()
        },
        toolPdfWatermarkOptions = PdfWatermarkOptions(text = strings().track1.pdfWatermarkDefaultText),
        toolPdfSignImagePath = if (toolId == ToolWorkspaceId.WORKFLOW_PDF_SIGN) {
            current.savedSignatures.firstOrNull()?.path.orEmpty()
        } else {
            ""
        }
    )

    // ---- Unified action handler ----

    fun handle(action: WorkspaceAction) {
        when (action) {
            is WorkspaceAction.Open -> openToolWorkspace(action.toolId)
            is WorkspaceAction.OpenRecipe -> openRecipe(action.recipe)
            is WorkspaceAction.OpenRecipeById -> openRecipeById(action.recipeId)
            is WorkspaceAction.SaveAsRecipe -> saveCurrentWorkspaceAsRecipe(action.rawName)
            is WorkspaceAction.DeleteRecipe -> deleteCustomRecipe(action.recipeId)
            WorkspaceAction.Close -> closeToolWorkspace()
            is WorkspaceAction.RemoveStagedFile -> removeToolStagedFile(action.fileId)
            is WorkspaceAction.MoveStagedFile -> moveToolStagedFile(action.fromIndex, action.toIndex)
            WorkspaceAction.ClearStagedFiles -> clearToolStagedFiles()
            is WorkspaceAction.SelectTarget -> selectToolTarget(action.format)
            is WorkspaceAction.SelectQuality -> selectToolQuality(action.quality)
            is WorkspaceAction.UpdateCustomOutputName -> updateToolCustomOutputName(action.name)
            is WorkspaceAction.UpdateArchivePassword -> updateToolArchivePassword(action.password)
            is WorkspaceAction.UpdateImageEditOptions -> updateToolImageEditOptions(action.transform)
            is WorkspaceAction.SelectStitchOrientation -> selectToolStitchOrientation(action.orientation)
            is WorkspaceAction.SelectPdfSplitMode -> selectToolPdfSplitMode(action.byChunks)
            is WorkspaceAction.UpdatePdfSplitRange -> updateToolPdfSplitRange(action.range)
            is WorkspaceAction.UpdatePdfSplitChunkSize -> updateToolPdfSplitChunkSize(action.size)
            is WorkspaceAction.RotatePdfPage -> rotateToolPdfPage(action.listIndex)
            is WorkspaceAction.MovePdfPage -> moveToolPdfPage(action.fromIndex, action.toIndex)
            is WorkspaceAction.DeletePdfPage -> deleteToolPdfPage(action.listIndex)
            WorkspaceAction.RestoreAllPdfPages -> restoreAllToolPdfPages()
            is WorkspaceAction.SelectPdfUnlockMode -> selectToolPdfUnlockMode(action.unlock)
            is WorkspaceAction.UpdatePdfWatermarkOptions -> updateToolPdfWatermarkOptions(action.transform)
            is WorkspaceAction.SelectVideoTargetHeight -> selectToolVideoTargetHeight(action.height)
            is WorkspaceAction.UpdateVideoTargetSizeMb -> updateToolVideoTargetSizeMb(action.sizeMb)
            is WorkspaceAction.SelectVideoSubtitleBurnIn -> selectToolVideoSubtitleBurnIn(action.burnIn)
            is WorkspaceAction.UpdateMediaTrimRange -> updateToolMediaTrimRange(action.startMs, action.endMs)
            is WorkspaceAction.SelectMediaTrimAccurate -> selectToolMediaTrimAccurate(action.accurate)
            is WorkspaceAction.UpdateAnimatedFps -> updateToolAnimatedFps(action.fps)
            is WorkspaceAction.UpdateAnimatedMaxWidth -> updateToolAnimatedMaxWidth(action.width)
            is WorkspaceAction.UpdateMediaSpeed -> updateToolMediaSpeed(action.speed)
            is WorkspaceAction.UpdateMediaVolumePercent -> updateToolMediaVolumePercent(action.percent)
            is WorkspaceAction.UpdateAudioFadeInSec -> updateToolAudioFadeInSec(action.sec)
            is WorkspaceAction.UpdateAudioFadeOutSec -> updateToolAudioFadeOutSec(action.sec)
            is WorkspaceAction.ToggleAudioNormalizeLoudness -> toggleToolAudioNormalizeLoudness(action.enabled)
            is WorkspaceAction.ToggleAudioDenoise -> toggleToolAudioDenoise(action.enabled)
            is WorkspaceAction.SelectVideoRotation -> selectToolVideoRotation(action.rotation)
            is WorkspaceAction.SelectVideoCropAspect -> selectToolVideoCropAspect(action.aspect)
            is WorkspaceAction.SelectPdfPageNumberFormat -> selectToolPdfPageNumberFormat(action.format)
            is WorkspaceAction.SelectPdfPageNumberPosition -> selectToolPdfPageNumberPosition(action.position)
            is WorkspaceAction.UpdatePdfPageNumberFontSize -> updateToolPdfPageNumberFontSize(action.pt)
            is WorkspaceAction.UpdatePdfPageNumberMarginPt -> updateToolPdfPageNumberMarginPt(action.pt)
            is WorkspaceAction.TogglePdfPageNumberSkipFirst -> toggleToolPdfPageNumberSkipFirst(action.skip)
            is WorkspaceAction.SelectImageGridMode -> selectToolImageGridMode(action.mode)
            is WorkspaceAction.ToggleScannedPdfOcr -> toggleToolScannedPdfOcr(action.enabled)
            is WorkspaceAction.SelectOcrScript -> selectToolOcrScript(action.script)
            is WorkspaceAction.SelectScanEnhanceMode -> selectToolScanEnhanceMode(action.mode)
            is WorkspaceAction.UpdateScanContrastBoost -> updateToolScanContrastBoost(action.boost)
            is WorkspaceAction.UpdateScanPerspectiveQuad -> updateToolScanPerspectiveQuad(action.quad)
            is WorkspaceAction.SelectA4LayoutMode -> selectToolA4LayoutMode(action.mode)
            is WorkspaceAction.SelectA4MarginPreset -> selectToolA4MarginPreset(action.preset)
            is WorkspaceAction.ToggleA4ShowCutLines -> toggleToolA4ShowCutLines(action.show)
            is WorkspaceAction.UpdateA4WatermarkText -> updateToolA4WatermarkText(action.text)
            is WorkspaceAction.UpdatePdfSignPageIndex -> updateToolPdfSignPageIndex(action.index)
            is WorkspaceAction.SelectPdfSignScope -> selectToolPdfSignScope(action.scope)
            is WorkspaceAction.SelectPdfSignDateFormat -> selectToolPdfSignDateFormat(action.format)
            is WorkspaceAction.UpdatePdfSignPlacement -> updateToolPdfSignPlacement(action.centerXRatio, action.centerYRatio)
            is WorkspaceAction.UpdatePdfSignWidthRatio -> updateToolPdfSignWidthRatio(action.widthRatio)
            is WorkspaceAction.SetPdfSignImagePath -> setToolPdfSignImagePath(action.path)
            is WorkspaceAction.SelectSavedSignature -> selectSavedSignature(action.path)
            is WorkspaceAction.DeleteSavedSignature -> deleteSavedSignature(action.id)
            is WorkspaceAction.SelectRedactionStyle -> selectToolRedactionStyle(action.style)
            is WorkspaceAction.SelectRedactionToolMode -> selectToolRedactionToolMode(action.mode)
            is WorkspaceAction.SelectRedactionBrushWidth -> selectToolRedactionBrushWidth(action.widthRatio)
            is WorkspaceAction.UpdateRedactionPageIndex -> updateToolRedactionPageIndex(action.index)
            is WorkspaceAction.AddRedactionBox -> addToolRedactionBox(action.box)
            is WorkspaceAction.AddRedactionStroke -> addToolRedactionStroke(action.stroke)
            WorkspaceAction.UndoRedactionOp -> undoToolRedactionOp()
            is WorkspaceAction.ClearRedactionPageOps -> clearToolRedactionPageOps(action.pageIndex)
            is WorkspaceAction.ToggleArchiveEntry -> toggleToolArchiveEntry(action.path)
            WorkspaceAction.SelectAllArchiveEntries -> selectAllToolArchiveEntries()
            WorkspaceAction.ClearAllArchiveEntries -> clearAllToolArchiveEntries()
            WorkspaceAction.RefreshArchiveEntries -> refreshToolArchiveEntries()
            is WorkspaceAction.PreviewArchiveEntry -> previewToolArchiveEntry(action.entryPath)
            WorkspaceAction.DismissArchivePreview -> dismissToolArchivePreview()
            is WorkspaceAction.InsertBlankPdfPage -> insertBlankPdfPage(action.afterListIndex)
            is WorkspaceAction.AddPdfOutlineBookmark -> addPdfOutlineBookmark(action.title, action.pageIndex)
            is WorkspaceAction.RemovePdfOutlineBookmark -> removePdfOutlineBookmark(action.index)
            is WorkspaceAction.ToggleMediaSplitMode -> toggleMediaSplitMode(action.enabled)
            is WorkspaceAction.AddMediaSplitSegment -> addMediaSplitSegment(action.startMs, action.endMs)
            is WorkspaceAction.RemoveMediaSplitSegment -> removeMediaSplitSegment(action.index)
            is WorkspaceAction.ApplyEqualMediaSplit -> applyEqualMediaSplit(action.parts)
            is WorkspaceAction.ToggleVideoFrameSingleMode -> toggleVideoFrameSingleMode(action.single)
            is WorkspaceAction.UpdateVideoFrameTimestampMs -> updateVideoFrameTimestampMs(action.ms)
            is WorkspaceAction.UpdateVideoFrameIntervalSec -> updateVideoFrameIntervalSec(action.sec)
            is WorkspaceAction.SelectVideoFrameOutputPng -> selectVideoFrameOutputPng(action.png)
            is WorkspaceAction.ToggleBarcodeDecodeMode -> toggleBarcodeDecodeMode(action.decode)
            is WorkspaceAction.SelectBarcodeFormat -> updateWorkspace { it.copy(toolBarcodeFormat = action.format) }
            is WorkspaceAction.UpdateBarcodePayload -> updateWorkspace { it.copy(toolBarcodePayload = action.payload) }
            is WorkspaceAction.SelectBarcodeQrEcc -> updateWorkspace { it.copy(toolBarcodeQrEcc = action.ecc) }
            is WorkspaceAction.SelectBarcodeSizePx -> updateWorkspace { it.copy(toolBarcodeSizePx = action.sizePx.coerceIn(256, 2048)) }
            is WorkspaceAction.SelectBarcodeFgArgb -> updateWorkspace { it.copy(toolBarcodeFgArgb = action.argb) }
            WorkspaceAction.StartConversion -> startToolWorkspaceConversion()
        }
    }

    // ---- Open / close / recipes ----

    private fun cancelActiveWorkspaceProbesAndClearCaches(evictThumbPaths: List<String> = emptyList()) {
        archiveProbeJob?.cancel()
        archivePreviewJob?.cancel()
        metadataInspectJob?.cancel()
        barcodeDecodeJob?.cancel()
        if (evictThumbPaths.isNotEmpty()) {
            WorkspaceThumbnailCache.evict(evictThumbPaths)
        }
        RouteBPreviewCache.clear()
        RouteCPreviewCache.clear()
    }

    private fun notifyOcrUnavailable() {
        uiState.update {
            BannerQueue.enqueue(
                it,
                newBanner(
                    ConversionErrorFormatter.format(
                        ConversionError.FeatureUnavailableInFoss("OCR"),
                        uiState.value.appearance.appLanguage
                    ),
                    BannerSeverity.INFO,
                    null
                )
            )
        }
    }

    fun openToolWorkspace(toolId: ToolWorkspaceId) {
        if (!AppDistribution.hasOfflineOcr && toolId == ToolWorkspaceId.WORKFLOW_OCR) {
            notifyOcrUnavailable()
            return
        }
        workspaceSessionId.incrementAndGet()
        activeToolImportCount.set(0)
        val updated = userPreferencesRepository.recordRecentTool(toolId)
        val spec = toolId.spec()
        val prev = uiState.value.workspace
        val oldToolPaths = prev.toolStagedFiles.mapNotNull { it.cachedPath } +
            listOfNotNull(prev.toolPdfSignImagePath.takeIf { it.isNotBlank() })
        cancelActiveWorkspaceProbesAndClearCaches(oldToolPaths)
        val oldPipelinePaths = uiState.value.pipeline.pipelineStagedFiles.mapNotNull { it.cachedPath }
        val targets = spec.resolveTargets(emptyList())
        val defaultTarget = spec.defaultTarget?.takeIf { t -> t in targets } ?: targets.firstOrNull()
        updateAndSyncSavedState { current ->
            current.copy(
                selectedTab = OmniTab.TOOLS,
                secondaryRoutes = OmniBackStack.push(
                    current.secondaryRoutes.filterNot {
                        it is OmniRoute.ToolWorkspace || it is OmniRoute.About ||
                            it is OmniRoute.Appearance || it is OmniRoute.Licenses ||
                            it is OmniRoute.PipelineRunner || it is OmniRoute.PipelineEditor
                    },
                    OmniRoute.ToolWorkspace(toolId)
                ),
                pipeline = current.pipeline.copy(
                    showPipelineBuilder = false,
                    editingPipeline = null,
                    isForkingPipeline = false,
                    activePipelineForRun = null,
                    pipelineStagedFiles = emptyList()
                ),
                recentToolIds = updated,
                workspace = resetWorkspaceState(
                    current = current,
                    toolId = toolId,
                    targets = targets,
                    defaultTarget = defaultTarget
                )
            )
        }
        deleteUnreferencedStaged(oldToolPaths + oldPipelinePaths)
    }

    fun openRecipe(recipe: ConversionRecipe) {
        if (!AppDistribution.hasOfflineOcr && recipe.toolId == ToolWorkspaceId.WORKFLOW_OCR) {
            notifyOcrUnavailable()
            return
        }
        workspaceSessionId.incrementAndGet()
        activeToolImportCount.set(0)
        val updatedRecent = userPreferencesRepository.recordRecentTool(recipe.toolId)
        val spec = recipe.toolId.spec()
        val prev = uiState.value.workspace
        val oldToolPaths = prev.toolStagedFiles.mapNotNull { it.cachedPath } +
            listOfNotNull(prev.toolPdfSignImagePath.takeIf { it.isNotBlank() })
        cancelActiveWorkspaceProbesAndClearCaches(oldToolPaths)
        val oldPipelinePaths = uiState.value.pipeline.pipelineStagedFiles.mapNotNull { it.cachedPath }
        val targets = spec.resolveTargets(
            stagedFiles = emptyList(),
            allowSameImageFormat = recipe.imageEditOptions.hasAnyTransform
        )
        val resolvedTarget = recipe.targetFormat.takeIf { it in targets }
            ?: spec.defaultTarget?.takeIf { it in targets }
            ?: targets.firstOrNull()
        val wmDefault = strings().track1.pdfWatermarkDefaultText
        updateAndSyncSavedState { state ->
            state.copy(
                selectedTab = OmniTab.TOOLS,
                secondaryRoutes = OmniBackStack.push(
                    state.secondaryRoutes.filterNot {
                        it is OmniRoute.ToolWorkspace || it is OmniRoute.About ||
                            it is OmniRoute.Appearance || it is OmniRoute.Licenses ||
                            it is OmniRoute.PipelineRunner || it is OmniRoute.PipelineEditor
                    },
                    OmniRoute.ToolWorkspace(recipe.toolId)
                ),
                pipeline = state.pipeline.copy(
                    showPipelineBuilder = false,
                    editingPipeline = null,
                    isForkingPipeline = false,
                    activePipelineForRun = null,
                    pipelineStagedFiles = emptyList()
                ),
                recentToolIds = updatedRecent,
                workspace = ToolWorkspaceTaskBuilder.applyRecipeToWorkspace(
                    baseWorkspace = resetWorkspaceState(
                        current = state,
                        toolId = recipe.toolId,
                        targets = targets,
                        defaultTarget = resolvedTarget
                    ),
                    recipe = recipe,
                    resolvedTarget = resolvedTarget,
                    defaultWatermarkText = wmDefault
                )
            )
        }
        deleteUnreferencedStaged(oldToolPaths + oldPipelinePaths)
    }

    fun openPendingQuickShareInRecipe(recipe: ConversionRecipe) {
        if (!AppDistribution.hasOfflineOcr && recipe.toolId == ToolWorkspaceId.WORKFLOW_OCR) {
            notifyOcrUnavailable()
            return
        }
        cancelHomeImport()
        val incoming = uiState.value.quickImport.pendingImportFiles
        if (incoming.isEmpty()) {
            openRecipe(recipe)
            return
        }
        uiState.update {
            it.copy(
                quickImport = it.quickImport.copy(
                    isImporting = false,
                    showQuickShareSheet = false,
                    showConfigSheet = false,
                    pendingImportFiles = emptyList(),
                    extractArchiveSelected = false,
                    customOutputName = "",
                    homeArchivePassword = "",
                    homeImageEditOptions = ImageEditOptions(),
                    homeEnableScannedPdfOcr = false
                )
            )
        }
        openRecipe(recipe)
        val sessionId = workspaceSessionId.get()
        val spec = recipe.toolId.spec()
        scope.launch {
            mergeToolStagedBatch(
                sessionId = sessionId,
                spec = spec,
                result = ImportBatchResult(incoming, emptyList()),
                allowAnyForArchivePack = spec.isArchivePackWorkspace
            )
        }
    }

    fun openRecipeById(recipeId: String) {
        scope.launch {
            val found = recipeRepository.findByIdAwait(recipeId)
                ?: uiState.value.recipes.firstOrNull { it.id == recipeId }
                ?: return@launch
            openRecipe(found)
        }
    }

    fun saveCurrentWorkspaceAsRecipe(rawName: String) {
        val ws = uiState.value.workspace
        val toolId = ws.activeToolWorkspace ?: return
        val target = ws.toolSelectedTarget ?: toolId.spec().defaultTarget ?: return
        val cleanName = rawName.trim().take(28)
        if (cleanName.isEmpty()) return
        val recipe = ToolWorkspaceTaskBuilder.buildRecipeFromWorkspace(
            ws = ws,
            toolId = toolId,
            target = target,
            cleanName = cleanName
        )
        scope.launch {
            recipeRepository.saveCustomRecipe(recipe)
            uiState.update {
                BannerQueue.enqueue(
                    it,
                    newBanner(
                        strings().track2.recipesSavedBanner(cleanName),
                        BannerSeverity.SUCCESS,
                        null
                    )
                )
            }
        }
    }

    fun deleteCustomRecipe(recipeId: String) {
        val target = uiState.value.recipes.firstOrNull { it.id == recipeId && !it.isBuiltIn } ?: return
        val deletedMsg = strings().track2.recipesDeletedBanner(target.name)
        scope.launch {
            recipeRepository.deleteCustomRecipe(recipeId)
            withContext(Dispatchers.IO) {
                OmniShortcutManager.disableRecipeShortcut(appContext, recipeId, deletedMsg)
            }
            uiState.update {
                BannerQueue.enqueue(it, newBanner(deletedMsg, BannerSeverity.INFO, null))
            }
        }
    }

    fun closeToolWorkspace() {
        workspaceSessionId.incrementAndGet()
        activeToolImportCount.set(0)
        val ws = uiState.value.workspace
        val dropped = ws.toolStagedFiles.mapNotNull { it.cachedPath } +
            listOfNotNull(ws.toolPdfSignImagePath.takeIf { it.isNotBlank() })
        cancelActiveWorkspaceProbesAndClearCaches(dropped)
        updateAndSyncSavedState { current ->
            current.copy(
                secondaryRoutes = current.secondaryRoutes.filterNot { it is OmniRoute.ToolWorkspace },
                workspace = resetWorkspaceState(current)
            )
        }
        deleteUnreferencedStaged(dropped)
    }

    // ---- File / folder import & ordering ----

    fun appendToolUris(uris: List<Uri>, allowInternalFileProvider: Boolean = false) {
        if (uris.isEmpty()) return
        val toolId = uiState.value.workspace.activeToolWorkspace ?: return
        val spec = toolId.spec()
        val sessionId = workspaceSessionId.get()

        scope.launch {
            activeToolImportCount.incrementAndGet()
            updateWorkspace { if (workspaceSessionId.get() == sessionId) it.copy(isToolImporting = true) else it }
            try {
                val result = uriCacheRepository.stageUris(
                    uris,
                    allowInternalFileProvider = allowInternalFileProvider
                )
                mergeToolStagedBatch(sessionId, spec, result, allowAnyForArchivePack = false)
            } finally {
                val remaining = activeToolImportCount.decrementAndGet().coerceAtLeast(0)
                if (remaining == 0 && workspaceSessionId.get() == sessionId) {
                    updateWorkspace { it.copy(isToolImporting = false) }
                }
            }
        }
    }

    fun appendToolFolder(treeUri: Uri) {
        val toolId = uiState.value.workspace.activeToolWorkspace ?: return
        val spec = toolId.spec()
        val isCategoryWorkspace = toolId.name.startsWith("CATEGORY_")
        if (!spec.isArchivePackWorkspace && !isCategoryWorkspace) return
        val sessionId = workspaceSessionId.get()

        scope.launch {
            activeToolImportCount.incrementAndGet()
            updateWorkspace { if (workspaceSessionId.get() == sessionId) it.copy(isToolImporting = true) else it }
            try {
                val result = uriCacheRepository.stageFolderTree(treeUri)
                mergeToolStagedBatch(
                    sessionId = sessionId,
                    spec = spec,
                    result = result,
                    allowAnyForArchivePack = spec.isArchivePackWorkspace
                )
            } finally {
                val remaining = activeToolImportCount.decrementAndGet().coerceAtLeast(0)
                if (remaining == 0 && workspaceSessionId.get() == sessionId) {
                    updateWorkspace { it.copy(isToolImporting = false) }
                }
            }
        }
    }

    private suspend fun mergeToolStagedBatch(
        sessionId: Long,
        spec: ToolWorkspaceSpec,
        result: ImportBatchResult,
        allowAnyForArchivePack: Boolean
    ) {
        if (workspaceSessionId.get() != sessionId) {
            deleteUnreferencedStaged(result.imported.mapNotNull { it.cachedPath })
            return
        }

        val accepted = if (allowAnyForArchivePack && spec.isArchivePackWorkspace) {
            result.imported
        } else {
            result.imported.filter { spec.accepts(it.format) }
        }
        val rejected = result.imported - accepted.toSet()
        val rejectedCount = rejected.size + result.unsupportedNames.size

        if (accepted.isEmpty()) {
            deleteUnreferencedStaged(rejected.mapNotNull { it.cachedPath })
            val s = strings()
            val bannerText = when {
                result.storageIssue != null -> s.v150.storageInsufficientShort(
                    uriCacheRepository.formatBytesPublic(result.storageIssue.availableBytes)
                )
                result.folderTreeError == com.omniformat.app.data.io.FolderTreeError.INVALID_TREE_URI ->
                    s.v150.uriInvalidTreeNotice
                result.folderTreeError == com.omniformat.app.data.io.FolderTreeError.FORBIDDEN_SYSTEM_TREE ->
                    s.v150.uriForbiddenTreeNotice
                else -> {
                    val names = (result.unsupportedNames + rejected.map { it.displayName })
                        .ifEmpty { listOf(s.emptyFolderLabel) }
                        .joinToString(", ")
                    s.bannerUnsupported(names)
                }
            }
            val cacheText = uriCacheRepository.getCacheSizeText()
            if (workspaceSessionId.get() != sessionId) return
            uiState.update {
                BannerQueue.enqueue(
                    it.copy(appearance = it.appearance.copy(cacheSizeText = cacheText)),
                    newBanner(bannerText, BannerSeverity.ERROR, null)
                )
            }
            return
        }

        deleteUnreferencedStaged(rejected.mapNotNull { it.cachedPath })

        val wsSnapshot = uiState.value.workspace
        val needsPdfProbe = (spec.id == ToolWorkspaceId.WORKFLOW_PDF_SPLIT && wsSnapshot.toolPdfPageCount == null) ||
            spec.id == ToolWorkspaceId.WORKFLOW_PDF_ORGANIZE ||
            spec.id == ToolWorkspaceId.WORKFLOW_PDF_SIGN ||
            (spec.id == ToolWorkspaceId.WORKFLOW_PRIVACY_REDACT && accepted.firstOrNull()?.format == FileFormat.PDF)
        var invalidPdfCount = 0
        val probedPdfPairs = if (spec.isPdfOrganizeWorkspace) {
            accepted.map { item ->
                val count = item.cachedPath?.let { path ->
                    runCatchingCancellable { pdfToolbox.probePageCount(File(path)) }.getOrNull()
                } ?: 0
                item to count
            }
        } else {
            emptyList()
        }
        val validPdfPairs = probedPdfPairs.filter { it.second > 0 }
        val invalidPdfs = probedPdfPairs.filter { it.second <= 0 }.map { it.first }
        if (invalidPdfs.isNotEmpty()) {
            invalidPdfCount = invalidPdfs.size
            deleteUnreferencedStaged(invalidPdfs.mapNotNull { it.cachedPath })
        }
        val effectiveAccepted = if (spec.isPdfOrganizeWorkspace) validPdfPairs.map { it.first } else accepted
        val probedPdfDocCounts = if (spec.isPdfOrganizeWorkspace) validPdfPairs.map { it.second } else emptyList()
        if (spec.isPdfOrganizeWorkspace && effectiveAccepted.isEmpty()) {
            val totalRejected = rejectedCount + invalidPdfCount
            if (totalRejected > 0) {
                updateWorkspace { it.copy() }
                uiState.update { st ->
                    BannerQueue.enqueue(st, newBanner(strings().bannerSkipped(totalRejected), BannerSeverity.ERROR, null))
                }
            }
            return
        }
        val probedOutlines = if (spec.isPdfOrganizeWorkspace && wsSnapshot.toolStagedFiles.isEmpty()) {
            effectiveAccepted.firstOrNull()?.cachedPath?.let { path ->
                runCatchingCancellable { pdfToolbox.readOutlineBookmarks(File(path)) }.getOrNull()
            }
        } else {
            null
        }
        val probedPages = if (spec.isPdfOrganizeWorkspace) {
            probedPdfDocCounts.sum().takeIf { it > 0 }
        } else if (needsPdfProbe) {
            val probeSource = if (spec.id == ToolWorkspaceId.WORKFLOW_PDF_SIGN ||
                spec.id == ToolWorkspaceId.WORKFLOW_PRIVACY_REDACT
            ) {
                effectiveAccepted.first()
            } else {
                wsSnapshot.toolStagedFiles.firstOrNull() ?: effectiveAccepted.first()
            }
            probeSource.cachedPath?.let { path ->
                runCatchingCancellable { pdfToolbox.probePageCount(File(path)) }.getOrNull()
            }
        } else {
            null
        }

        val probedDurationMs = if (spec.isMediaTrimWorkspace || spec.isVideoFramesWorkspace) {
            val probeSource = effectiveAccepted.first()
            probeSource.cachedPath?.let { path ->
                runCatchingCancellable { videoToolbox.probeMediaDurationMs(File(path)) }.getOrNull()
            }
        } else {
            null
        }

        if (workspaceSessionId.get() != sessionId) {
            deleteUnreferencedStaged(effectiveAccepted.mapNotNull { it.cachedPath })
            return
        }

        val cacheText = uriCacheRepository.getCacheSizeText()
        val totalRejected = rejectedCount + invalidPdfCount
        val skippedNotice = if (totalRejected > 0) strings().bannerSkipped(totalRejected) else null
        var rejectedIncompatible = false
        var discardedSession = false

        updateAndSyncSavedState { state ->
            rejectedIncompatible = false
            discardedSession = false
            val ws = state.workspace
            if (workspaceSessionId.get() != sessionId || ws.activeToolWorkspace != spec.id) {
                discardedSession = true
                return@updateAndSyncSavedState state
            }
            val combined = if (spec.isMediaTrimWorkspace ||
                spec.isPdfSignWorkspace ||
                spec.isPrivacyRedactWorkspace ||
                spec.isQrBarcodeWorkspace
            ) {
                listOf(effectiveAccepted.first())
            } else {
                ws.toolStagedFiles + effectiveAccepted
            }
            val newTargets = spec.resolveTargets(
                stagedFiles = combined,
                allowSameImageFormat = ws.toolImageEditOptions.hasAnyTransform
            )
            if (newTargets.isEmpty()) {
                rejectedIncompatible = true
                return@updateAndSyncSavedState BannerQueue.enqueue(
                    state.copy(appearance = state.appearance.copy(cacheSizeText = cacheText)),
                    newBanner(strings().bannerIncompatibleBatch, BannerSeverity.ERROR, null)
                )
            }
            val resolvedSelected = when {
                spec.isQrBarcodeWorkspace -> FileFormat.TXT
                spec.isPrivacyRedactWorkspace || spec.isMetadataScrubWorkspace -> newTargets.firstOrNull()
                else -> ws.toolSelectedTarget?.takeIf { it in newTargets }
                    ?: spec.defaultTarget?.takeIf { it in newTargets }
                    ?: newTargets.firstOrNull()
            }
            val nextDocPageCounts = if (spec.isPdfOrganizeWorkspace && probedPdfDocCounts.isNotEmpty()) {
                ws.toolPdfDocPageCounts + probedPdfDocCounts
            } else {
                ws.toolPdfDocPageCounts
            }
            val nextPagePlan = if (spec.isPdfOrganizeWorkspace && probedPdfDocCounts.isNotEmpty()) {
                val baseDocIdx = ws.toolStagedFiles.size
                val added = probedPdfDocCounts.flatMapIndexed { offset, cnt ->
                    List(cnt) { idx ->
                        PdfPagePlanItem(
                            originalPageIndex = idx,
                            rotationDegrees = 0,
                            sourceDocIndex = baseDocIdx + offset
                        )
                    }
                }
                ws.toolPdfPagePlan + added
            } else {
                ws.toolPdfPagePlan
            }
            val nextDur = probedDurationMs?.takeIf { it > 0L } ?: ws.toolMediaDurationMs
            val nextEnd = if (probedDurationMs != null && probedDurationMs > 0L) probedDurationMs else ws.toolMediaTrimEndMs
            val nextStart = if (probedDurationMs != null && probedDurationMs > 0L) 0L else ws.toolMediaTrimStartMs
            BannerQueue.enqueue(
                state.copy(
                    appearance = state.appearance.copy(cacheSizeText = cacheText),
                    workspace = ws.copy(
                    toolStagedFiles = combined,
                    toolAvailableTargets = newTargets,
                    toolSelectedTarget = resolvedSelected,
                    toolPdfDocPageCounts = nextDocPageCounts,
                    toolPdfOutlineBookmarks = if (spec.isPdfOrganizeWorkspace && ws.toolStagedFiles.isEmpty() && probedOutlines != null) {
                        probedOutlines
                    } else {
                        ws.toolPdfOutlineBookmarks
                    },
                    toolPdfPageCount = if (spec.isPdfOrganizeWorkspace && nextDocPageCounts.isNotEmpty()) {
                        nextDocPageCounts.sum()
                    } else {
                        probedPages ?: if (spec.isPrivacyRedactWorkspace) 1 else ws.toolPdfPageCount
                    },
                    toolPdfSplitRange = if (probedPages != null && ws.toolPdfSplitRange.isBlank()) "1-$probedPages" else ws.toolPdfSplitRange,
                    toolPdfPagePlan = nextPagePlan,
                    toolPdfSignPageIndex = if (spec.isPdfSignWorkspace && probedPages != null) 0 else ws.toolPdfSignPageIndex,
                    toolRedactionOps = if (spec.isPrivacyRedactWorkspace) emptyList() else ws.toolRedactionOps,
                    toolRedactionPageIndex = if (spec.isPrivacyRedactWorkspace) 0 else ws.toolRedactionPageIndex,
                    toolArchiveEntries = if (spec.isArchiveExtractWorkspace && combined.size != 1) emptyList() else ws.toolArchiveEntries,
                    toolArchiveSelectedPaths = if (spec.isArchiveExtractWorkspace && combined.size != 1) emptySet() else ws.toolArchiveSelectedPaths,
                    toolArchiveBrowserError = if (spec.isArchiveExtractWorkspace && combined.size != 1) null else ws.toolArchiveBrowserError,
                    toolArchivePreview = if (spec.isArchiveExtractWorkspace) null else ws.toolArchivePreview,
                    toolMediaDurationMs = nextDur,
                    toolMediaTrimStartMs = nextStart,
                    toolMediaTrimEndMs = nextEnd,
                    toolVideoFrameTimestampMs = if (spec.isVideoFramesWorkspace && probedDurationMs != null) 0L else ws.toolVideoFrameTimestampMs,
                    toolBarcodeDecodeMode = if (spec.isQrBarcodeWorkspace) true else ws.toolBarcodeDecodeMode,
                    toolBarcodeDecodedText = if (spec.isQrBarcodeWorkspace) null else ws.toolBarcodeDecodedText,
                    toolBarcodeDecodedFormat = if (spec.isQrBarcodeWorkspace) null else ws.toolBarcodeDecodedFormat
                    )
                ),
                skippedNotice?.let { newBanner(it, BannerSeverity.INFO, null) }
            )
        }

        if (rejectedIncompatible || discardedSession) {
            deleteUnreferencedStaged(effectiveAccepted.mapNotNull { it.cachedPath })
        } else if (spec.isQrBarcodeWorkspace) {
            decodeStagedBarcodeIfNeeded(sessionId)
        } else if (spec.isArchiveExtractWorkspace && uiState.value.workspace.toolStagedFiles.size == 1) {
            refreshToolArchiveEntries()
        } else if (spec.isMetadataScrubWorkspace) {
            inspectStagedPrivacyMetadata()
        }
    }

    fun removeToolStagedFile(fileId: String) {
        val ws = uiState.value.workspace
        val toolId = ws.activeToolWorkspace ?: return
        val targetItem = ws.toolStagedFiles.firstOrNull { it.id == fileId } ?: return
        val wasFirstPdf = (toolId == ToolWorkspaceId.WORKFLOW_PDF_SPLIT ||
            toolId == ToolWorkspaceId.WORKFLOW_PDF_ORGANIZE ||
            toolId == ToolWorkspaceId.WORKFLOW_PDF_SIGN) &&
            ws.toolStagedFiles.firstOrNull()?.id == fileId
        val remaining = ws.toolStagedFiles.filterNot { it.id == fileId }
        val spec = toolId.spec()
        val newTargets = spec.resolveTargets(
            stagedFiles = remaining,
            allowSameImageFormat = ws.toolImageEditOptions.hasAnyTransform
        )
        val resolvedSelected = ws.toolSelectedTarget?.takeIf { it in newTargets }
            ?: spec.defaultTarget?.takeIf { it in newTargets }
            ?: newTargets.firstOrNull()

        targetItem.cachedPath?.let { WorkspaceThumbnailCache.evict(listOf(it)) }
        val removedIdx = ws.toolStagedFiles.indexOfFirst { it.id == fileId }
        val resetPdfMeta = if (toolId == ToolWorkspaceId.WORKFLOW_PDF_ORGANIZE) remaining.isEmpty() else (remaining.isEmpty() || wasFirstPdf)
        val resetTrimMeta = (toolId == ToolWorkspaceId.WORKFLOW_MEDIA_TRIM || toolId == ToolWorkspaceId.WORKFLOW_VIDEO_FRAMES) && remaining.isEmpty()
        val resetScanQuad = toolId == ToolWorkspaceId.WORKFLOW_DOC_SCAN_ENHANCE &&
            (remaining.isEmpty() || ws.toolStagedFiles.firstOrNull()?.id == fileId)
        if (toolId == ToolWorkspaceId.WORKFLOW_QR_BARCODE && remaining.isEmpty()) {
            barcodeDecodeJob?.cancel()
        }
        updateAndSyncSavedState { state ->
            val cur = state.workspace
            val remappedCounts = if (toolId == ToolWorkspaceId.WORKFLOW_PDF_ORGANIZE && !resetPdfMeta && removedIdx in cur.toolPdfDocPageCounts.indices) {
                cur.toolPdfDocPageCounts.toMutableList().apply { removeAt(removedIdx) }
            } else if (resetPdfMeta) {
                emptyList()
            } else {
                cur.toolPdfDocPageCounts
            }
            val remappedPlan = if (toolId == ToolWorkspaceId.WORKFLOW_PDF_ORGANIZE && !resetPdfMeta && removedIdx >= 0) {
                cur.toolPdfPagePlan.mapNotNull { item ->
                    when {
                        !item.isBlank && item.sourceDocIndex == removedIdx -> null
                        !item.isBlank && item.sourceDocIndex > removedIdx -> item.copy(sourceDocIndex = item.sourceDocIndex - 1)
                        else -> item
                    }
                }
            } else if (resetPdfMeta) {
                emptyList()
            } else {
                cur.toolPdfPagePlan
            }
            val remappedBookmarks = when {
                resetPdfMeta -> emptyList()
                toolId == ToolWorkspaceId.WORKFLOW_PDF_ORGANIZE && (removedIdx == 0 || remappedPlan.isEmpty()) -> emptyList()
                toolId == ToolWorkspaceId.WORKFLOW_PDF_ORGANIZE -> cur.toolPdfOutlineBookmarks.mapNotNull { bm ->
                    if (bm.pageIndex in remappedPlan.indices) bm else null
                }
                else -> cur.toolPdfOutlineBookmarks
            }
            state.copy(
                workspace = cur.copy(
                    toolStagedFiles = remaining,
                    toolAvailableTargets = newTargets,
                    toolSelectedTarget = resolvedSelected,
                    toolPdfDocPageCounts = remappedCounts,
                    toolPdfOutlineBookmarks = remappedBookmarks,
                    toolPdfPageCount = if (toolId == ToolWorkspaceId.WORKFLOW_PDF_ORGANIZE && !resetPdfMeta) remappedCounts.sum().takeIf { it > 0 } else if (resetPdfMeta) null else cur.toolPdfPageCount,
                    toolPdfSplitRange = if (resetPdfMeta) "" else cur.toolPdfSplitRange,
                    toolPdfPagePlan = remappedPlan,
                    toolMediaDurationMs = if (resetTrimMeta) 0L else cur.toolMediaDurationMs,
                    toolMediaTrimStartMs = if (resetTrimMeta) 0L else cur.toolMediaTrimStartMs,
                    toolMediaTrimEndMs = if (resetTrimMeta) 0L else cur.toolMediaTrimEndMs,
                    toolMediaSplitSegments = if (resetTrimMeta) emptyList() else cur.toolMediaSplitSegments,
                    toolVideoFrameTimestampMs = if (resetTrimMeta) 0L else cur.toolVideoFrameTimestampMs,
                    toolBarcodeDecodedText = if (toolId == ToolWorkspaceId.WORKFLOW_QR_BARCODE && remaining.isEmpty()) null else cur.toolBarcodeDecodedText,
                    toolBarcodeDecodedFormat = if (toolId == ToolWorkspaceId.WORKFLOW_QR_BARCODE && remaining.isEmpty()) null else cur.toolBarcodeDecodedFormat,
                    toolBarcodeDecoding = if (toolId == ToolWorkspaceId.WORKFLOW_QR_BARCODE && remaining.isEmpty()) false else cur.toolBarcodeDecoding,
                    toolScanPerspectiveQuad = if (resetScanQuad) PerspectiveQuad.FULL else cur.toolScanPerspectiveQuad,
                    toolRedactionOps = if (toolId == ToolWorkspaceId.WORKFLOW_PRIVACY_REDACT) emptyList() else cur.toolRedactionOps,
                    toolRedactionPageIndex = if (toolId == ToolWorkspaceId.WORKFLOW_PRIVACY_REDACT) 0 else cur.toolRedactionPageIndex,
                    toolPrivacyReports = if (toolId == ToolWorkspaceId.WORKFLOW_STRIP_EXIF) cur.toolPrivacyReports.filterNot { r -> r.fileId == fileId } else cur.toolPrivacyReports,
                    toolArchiveEntries = if (toolId == ToolWorkspaceId.WORKFLOW_EXTRACT_ARCHIVE) emptyList() else cur.toolArchiveEntries,
                    toolArchiveSelectedPaths = if (toolId == ToolWorkspaceId.WORKFLOW_EXTRACT_ARCHIVE) emptySet() else cur.toolArchiveSelectedPaths,
                    toolArchiveBrowserError = if (toolId == ToolWorkspaceId.WORKFLOW_EXTRACT_ARCHIVE) null else cur.toolArchiveBrowserError,
                    toolArchivePreview = if (toolId == ToolWorkspaceId.WORKFLOW_EXTRACT_ARCHIVE) null else cur.toolArchivePreview
                )
            )
        }
        deleteUnreferencedStaged(listOfNotNull(targetItem.cachedPath))
        if (toolId == ToolWorkspaceId.WORKFLOW_EXTRACT_ARCHIVE && remaining.size == 1) {
            refreshToolArchiveEntries()
        }
        if (wasFirstPdf && remaining.isNotEmpty() &&
            (toolId == ToolWorkspaceId.WORKFLOW_PDF_SPLIT || toolId == ToolWorkspaceId.WORKFLOW_PDF_SIGN)
        ) {
            val sessionId = workspaceSessionId.get()
            val nextFirst = remaining.first()
            nextFirst.cachedPath?.let { path ->
                scope.launch {
                    val pages = runCatchingCancellable { pdfToolbox.probePageCount(File(path)) }.getOrNull()
                    if (pages != null && workspaceSessionId.get() == sessionId) {
                        updateAndSyncSavedState { st ->
                            if (st.workspace.toolStagedFiles.firstOrNull()?.id == nextFirst.id) {
                                st.copy(
                                    workspace = st.workspace.copy(
                                        toolPdfPageCount = pages,
                                        toolPdfSplitRange = "1-$pages"
                                    )
                                )
                            } else {
                                st
                            }
                        }
                    }
                }
            }
        }
    }

    fun moveToolStagedFile(fromIndex: Int, toIndex: Int) {
        val list = uiState.value.workspace.toolStagedFiles
        if (fromIndex !in list.indices || toIndex !in list.indices || fromIndex == toIndex) return
        val mutable = list.toMutableList()
        val moved = mutable.removeAt(fromIndex)
        mutable.add(toIndex, moved)
        val firstChanged = fromIndex == 0 || toIndex == 0
        updateWorkspace { ws ->
            ws.copy(
                toolStagedFiles = mutable,
                toolScanPerspectiveQuad = if (firstChanged && ws.activeToolWorkspace == ToolWorkspaceId.WORKFLOW_DOC_SCAN_ENHANCE) {
                    PerspectiveQuad.FULL
                } else {
                    ws.toolScanPerspectiveQuad
                }
            )
        }
    }

    fun clearToolStagedFiles() {
        val ws = uiState.value.workspace
        val toolId = ws.activeToolWorkspace ?: return
        val dropped = ws.toolStagedFiles.mapNotNull { it.cachedPath }
        WorkspaceThumbnailCache.evict(dropped)
        val spec = toolId.spec()
        val resetTargets = spec.resolveTargets(emptyList())
        updateAndSyncSavedState { state ->
            state.copy(
                workspace = state.workspace.copy(
                    toolStagedFiles = emptyList(),
                    toolAvailableTargets = resetTargets,
                    toolSelectedTarget = spec.defaultTarget?.takeIf { t -> t in resetTargets } ?: resetTargets.firstOrNull(),
                    toolPdfPageCount = null,
                    toolPdfDocPageCounts = emptyList(),
                    toolPdfOutlineBookmarks = emptyList(),
                    toolPdfSplitRange = "",
                    toolPdfPagePlan = emptyList(),
                    toolMediaDurationMs = 0L,
                    toolMediaTrimStartMs = 0L,
                    toolMediaTrimEndMs = 0L,
                    toolMediaSplitSegments = emptyList(),
                    toolVideoFrameTimestampMs = 0L,
                    toolBarcodeDecodedText = null,
                    toolBarcodeDecodedFormat = null,
                    toolBarcodeDecoding = false,
                    toolScanPerspectiveQuad = PerspectiveQuad.FULL,
                    toolRedactionOps = emptyList(),
                    toolRedactionPageIndex = 0,
                    toolPrivacyReports = emptyList(),
                    toolPrivacyInspecting = false,
                    toolArchiveEntries = emptyList(),
                    toolArchiveSelectedPaths = emptySet(),
                    toolArchiveBrowserError = null,
                    toolArchivePreview = null,
                    toolArchivePreviewLoading = false
                )
            )
        }
        archiveProbeJob?.cancel()
        archivePreviewJob?.cancel()
        metadataInspectJob?.cancel()
        barcodeDecodeJob?.cancel()
        deleteUnreferencedStaged(dropped)
    }

    // ---- Basic & image / PDF / media / scan / A4 controls ----

    fun updateToolCustomOutputName(name: String) = updateWorkspace { it.copy(toolCustomOutputName = name) }
    fun updateToolArchivePassword(password: String) = updateWorkspace { it.copy(toolArchivePassword = password) }

    fun updateToolImageEditOptions(transform: (ImageEditOptions) -> ImageEditOptions) {
        updateWorkspace { ws ->
            val toolId = ws.activeToolWorkspace ?: return@updateWorkspace ws
            val updated = transform(ws.toolImageEditOptions)
            val allImages = ws.toolStagedFiles.isNotEmpty() &&
                ws.toolStagedFiles.all { it.format.category == MediaCategory.IMAGE }
            val targets = if (allImages && toolId == ToolWorkspaceId.CATEGORY_IMAGE) {
                FormatRouter.commonTargetsFor(
                    sources = ws.toolStagedFiles.map { it.format },
                    allowSameImageFormat = updated.hasAnyTransform
                )
            } else {
                ws.toolAvailableTargets
            }
            val justEnabledTransform = updated.hasAnyTransform && !ws.toolImageEditOptions.hasAnyTransform
            val nextSelected = if (justEnabledTransform) {
                ws.toolStagedFiles.firstOrNull()?.format?.takeIf { it in targets }
                    ?: ws.toolSelectedTarget?.takeIf { it in targets }
                    ?: targets.firstOrNull()
            } else {
                ws.toolSelectedTarget?.takeIf { it in targets } ?: targets.firstOrNull()
            }
            ws.copy(
                toolImageEditOptions = updated,
                toolAvailableTargets = targets,
                toolSelectedTarget = nextSelected
            )
        }
    }

    fun selectToolStitchOrientation(orientation: StitchOrientation) =
        updateWorkspace { it.copy(toolStitchOrientation = orientation) }

    fun selectToolPdfSplitMode(byChunks: Boolean) {
        updateAndSyncSavedState { state ->
            val ws = state.workspace
            val nextTarget = if (byChunks) FileFormat.ZIP else FileFormat.PDF
            state.copy(
                workspace = ws.copy(
                    toolPdfSplitByChunks = byChunks,
                    toolSelectedTarget = nextTarget.takeIf { it in ws.toolAvailableTargets } ?: ws.toolSelectedTarget
                )
            )
        }
    }

    fun updateToolPdfSplitRange(range: String) =
        updateAndSyncSavedState { it.copy(workspace = it.workspace.copy(toolPdfSplitRange = range)) }

    fun updateToolPdfSplitChunkSize(size: Int) =
        updateWorkspace { it.copy(toolPdfSplitChunkSize = size.coerceAtLeast(1)) }

    fun rotateToolPdfPage(listIndex: Int) {
        updateWorkspace { ws ->
            if (listIndex !in ws.toolPdfPagePlan.indices) return@updateWorkspace ws
            val mutable = ws.toolPdfPagePlan.toMutableList()
            val cur = mutable[listIndex]
            mutable[listIndex] = cur.copy(rotationDegrees = (cur.rotationDegrees + 90) % 360)
            ws.copy(toolPdfPagePlan = mutable)
        }
    }

    fun moveToolPdfPage(fromIndex: Int, toIndex: Int) {
        updateWorkspace { ws ->
            val plan = ws.toolPdfPagePlan
            if (fromIndex !in plan.indices || toIndex !in plan.indices || fromIndex == toIndex) return@updateWorkspace ws
            val mutable = plan.toMutableList()
            val moved = mutable.removeAt(fromIndex)
            mutable.add(toIndex, moved)
            ws.copy(toolPdfPagePlan = mutable)
        }
    }

    fun deleteToolPdfPage(listIndex: Int) {
        updateWorkspace { ws ->
            if (listIndex !in ws.toolPdfPagePlan.indices || ws.toolPdfPagePlan.size <= 1) return@updateWorkspace ws
            val mutable = ws.toolPdfPagePlan.toMutableList()
            mutable.removeAt(listIndex)
            val updatedBookmarks = ws.toolPdfOutlineBookmarks.mapNotNull { bm ->
                when {
                    bm.pageIndex == listIndex -> null
                    bm.pageIndex > listIndex -> bm.copy(pageIndex = bm.pageIndex - 1)
                    else -> bm
                }
            }
            ws.copy(toolPdfPagePlan = mutable, toolPdfOutlineBookmarks = updatedBookmarks)
        }
    }

    fun restoreAllToolPdfPages() {
        updateWorkspace { ws ->
            val docCounts = ws.toolPdfDocPageCounts
            if (docCounts.isNotEmpty()) {
                val rebuilt = docCounts.flatMapIndexed { docIdx, count ->
                    List(count) { idx ->
                        PdfPagePlanItem(originalPageIndex = idx, rotationDegrees = 0, sourceDocIndex = docIdx)
                    }
                }
                return@updateWorkspace ws.copy(toolPdfPagePlan = rebuilt)
            }
            val total = ws.toolPdfPageCount ?: return@updateWorkspace ws
            if (total <= 0) return@updateWorkspace ws
            ws.copy(
                toolPdfPagePlan = List(total) { idx -> PdfPagePlanItem(originalPageIndex = idx, rotationDegrees = 0) }
            )
        }
    }

    private fun insertBlankPdfPage(afterListIndex: Int) {
        updateWorkspace { ws ->
            val blank = PdfPagePlanItem(
                originalPageIndex = -1,
                rotationDegrees = 0,
                sourceDocIndex = 0,
                isBlank = true
            )
            val mutable = ws.toolPdfPagePlan.toMutableList()
            val insertAt = if (afterListIndex in mutable.indices) afterListIndex + 1 else mutable.size
            mutable.add(insertAt, blank)
            val updatedBookmarks = ws.toolPdfOutlineBookmarks.map { bm ->
                if (bm.pageIndex >= insertAt) bm.copy(pageIndex = bm.pageIndex + 1) else bm
            }
            ws.copy(toolPdfPagePlan = mutable, toolPdfOutlineBookmarks = updatedBookmarks)
        }
    }

    private fun addPdfOutlineBookmark(title: String, pageIndex: Int) {
        val clean = title.trim().take(120)
        if (clean.isEmpty()) return
        updateWorkspace { ws ->
            if (ws.toolPdfOutlineBookmarks.size >= 100) return@updateWorkspace ws
            val maxPage = (ws.toolPdfPagePlan.size - 1).coerceAtLeast(0)
            val item = PdfOutlineBookmark(title = clean, pageIndex = pageIndex.coerceIn(0, maxPage))
            ws.copy(toolPdfOutlineBookmarks = ws.toolPdfOutlineBookmarks + item)
        }
    }

    private fun removePdfOutlineBookmark(index: Int) {
        updateWorkspace { ws ->
            if (index !in ws.toolPdfOutlineBookmarks.indices) return@updateWorkspace ws
            val mutable = ws.toolPdfOutlineBookmarks.toMutableList().apply { removeAt(index) }
            ws.copy(toolPdfOutlineBookmarks = mutable)
        }
    }

    private fun toggleMediaSplitMode(enabled: Boolean) {
        updateWorkspace { ws ->
            val initialSegs = if (enabled && ws.toolMediaSplitSegments.isEmpty() && ws.toolMediaDurationMs >= 200L) {
                VideoToolbox.buildEqualSplitSegments(ws.toolMediaDurationMs, 2)
            } else {
                ws.toolMediaSplitSegments
            }
            ws.copy(toolMediaSplitMode = enabled, toolMediaSplitSegments = initialSegs)
        }
    }

    private fun addMediaSplitSegment(startMs: Long, endMs: Long) {
        if (endMs <= startMs) return
        updateWorkspace { ws ->
            if (ws.toolMediaSplitSegments.size >= 20) return@updateWorkspace ws
            ws.copy(toolMediaSplitSegments = ws.toolMediaSplitSegments + (startMs.coerceAtLeast(0L) to endMs))
        }
    }

    private fun removeMediaSplitSegment(index: Int) {
        updateWorkspace { ws ->
            if (index !in ws.toolMediaSplitSegments.indices) return@updateWorkspace ws
            val mutable = ws.toolMediaSplitSegments.toMutableList().apply { removeAt(index) }
            ws.copy(toolMediaSplitSegments = mutable)
        }
    }

    private fun applyEqualMediaSplit(parts: Int) {
        updateWorkspace { ws ->
            if (ws.toolMediaDurationMs < 200L) return@updateWorkspace ws
            ws.copy(toolMediaSplitSegments = VideoToolbox.buildEqualSplitSegments(ws.toolMediaDurationMs, parts))
        }
    }

    private fun toggleVideoFrameSingleMode(single: Boolean) {
        updateWorkspace { ws ->
            val target = if (single) {
                if (ws.toolVideoFrameOutputPng) FileFormat.PNG else FileFormat.JPG
            } else {
                FileFormat.ZIP
            }
            ws.copy(toolVideoFrameSingleMode = single, toolSelectedTarget = target)
        }
    }

    private fun updateVideoFrameTimestampMs(ms: Long) {
        updateWorkspace { ws ->
            val maxDur = ws.toolMediaDurationMs.coerceAtLeast(ms).coerceAtLeast(0L)
            ws.copy(toolVideoFrameTimestampMs = ms.coerceIn(0L, maxDur))
        }
    }

    private fun updateVideoFrameIntervalSec(sec: Float) {
        updateWorkspace { ws ->
            ws.copy(toolVideoFrameIntervalSec = sec.coerceIn(0.5f, 30f))
        }
    }

    private fun selectVideoFrameOutputPng(png: Boolean) {
        updateWorkspace { ws ->
            val target = if (ws.toolVideoFrameSingleMode) {
                if (png) FileFormat.PNG else FileFormat.JPG
            } else {
                ws.toolSelectedTarget
            }
            ws.copy(toolVideoFrameOutputPng = png, toolSelectedTarget = target)
        }
    }

    private fun toggleBarcodeDecodeMode(decode: Boolean) {
        val sessionId = workspaceSessionId.get()
        updateWorkspace { ws ->
            val nextTarget = if (decode) {
                FileFormat.TXT
            } else {
                ws.toolSelectedTarget?.takeIf { it in setOf(FileFormat.PNG, FileFormat.SVG, FileFormat.PDF) }
                    ?: FileFormat.PNG
            }
            ws.copy(toolBarcodeDecodeMode = decode, toolSelectedTarget = nextTarget)
        }
        if (decode) {
            decodeStagedBarcodeIfNeeded(sessionId)
        } else {
            barcodeDecodeJob?.cancel()
            updateWorkspace { it.copy(toolBarcodeDecoding = false) }
        }
    }

    private fun decodeStagedBarcodeIfNeeded(sessionId: Long) {
        val path = uiState.value.workspace.toolStagedFiles.firstOrNull()?.cachedPath ?: return
        barcodeDecodeJob?.cancel()
        updateWorkspace { it.copy(toolBarcodeDecoding = true, toolBarcodeDecodedText = null, toolBarcodeDecodedFormat = null) }
        barcodeDecodeJob = scope.launch {
            val result = try {
                barcodeCodecEngine.decodeFromFile(File(path))
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (_: Throwable) {
                null
            }
            if (workspaceSessionId.get() != sessionId) return@launch
            updateWorkspace { ws ->
                if (!ws.toolBarcodeDecodeMode || ws.toolStagedFiles.firstOrNull()?.cachedPath != path) {
                    return@updateWorkspace ws
                }
                ws.copy(
                    toolBarcodeDecoding = false,
                    toolBarcodeDecodedText = result?.text,
                    toolBarcodeDecodedFormat = result?.formatName
                )
            }
        }
    }

    fun selectToolPdfUnlockMode(unlock: Boolean) = updateWorkspace { it.copy(toolPdfUnlockMode = unlock) }

    fun updateToolPdfWatermarkOptions(transform: (PdfWatermarkOptions) -> PdfWatermarkOptions) =
        updateWorkspace { it.copy(toolPdfWatermarkOptions = transform(it.toolPdfWatermarkOptions)) }

    fun selectToolVideoTargetHeight(height: Int) =
        updateWorkspace { it.copy(toolVideoTargetHeight = height.coerceIn(360, 2160)) }

    fun updateToolVideoTargetSizeMb(sizeMb: Float) =
        updateWorkspace { it.copy(toolVideoTargetSizeMb = sizeMb.coerceIn(0f, 4096f)) }

    fun selectToolVideoSubtitleBurnIn(burnIn: Boolean) =
        updateWorkspace { it.copy(toolVideoSubtitleBurnIn = burnIn) }

    fun updateToolMediaTrimRange(startMs: Long, endMs: Long) {
        updateWorkspace { ws ->
            val maxDur = if (ws.toolMediaDurationMs > 0L) ws.toolMediaDurationMs.coerceAtLeast(1000L) else 86_400_000L
            val safeStart = startMs.coerceIn(0L, (maxDur - 100L).coerceAtLeast(0L))
            val safeEnd = endMs.coerceIn(safeStart + 100L, maxDur)
            ws.copy(toolMediaTrimStartMs = safeStart, toolMediaTrimEndMs = safeEnd)
        }
    }

    fun selectToolMediaTrimAccurate(accurate: Boolean) = updateWorkspace { it.copy(toolMediaTrimAccurate = accurate) }
    fun updateToolAnimatedFps(fps: Int) = updateWorkspace { it.copy(toolAnimatedFps = fps.coerceIn(5, 24)) }
    fun updateToolAnimatedMaxWidth(width: Int) = updateWorkspace { it.copy(toolAnimatedMaxWidth = width.coerceIn(240, 1080)) }
    fun updateToolMediaSpeed(speed: Float) = updateWorkspace { it.copy(toolMediaSpeed = speed.coerceIn(0.5f, 2.0f)) }
    fun updateToolMediaVolumePercent(percent: Int) = updateWorkspace { it.copy(toolMediaVolumePercent = percent.coerceIn(0, 200)) }
    fun updateToolAudioFadeInSec(sec: Float) = updateWorkspace { it.copy(toolAudioFadeInSec = sec.coerceIn(0f, 5f)) }
    fun updateToolAudioFadeOutSec(sec: Float) = updateWorkspace { it.copy(toolAudioFadeOutSec = sec.coerceIn(0f, 5f)) }
    fun toggleToolAudioNormalizeLoudness(enabled: Boolean) = updateWorkspace { it.copy(toolAudioNormalizeLoudness = enabled) }
    fun toggleToolAudioDenoise(enabled: Boolean) = updateWorkspace { it.copy(toolAudioDenoise = enabled) }
    fun selectToolVideoRotation(rotation: VideoRotationOption) = updateWorkspace { it.copy(toolVideoRotation = rotation) }
    fun selectToolVideoCropAspect(aspect: VideoCropAspect) = updateWorkspace { it.copy(toolVideoCropAspect = aspect) }

    fun selectToolPdfPageNumberFormat(format: PdfPageNumberFormat) =
        updateAndSyncSavedState { it.copy(workspace = it.workspace.copy(toolPdfPageNumberFormat = format)) }

    fun selectToolPdfPageNumberPosition(position: PdfPageNumberPosition) =
        updateAndSyncSavedState { it.copy(workspace = it.workspace.copy(toolPdfPageNumberPosition = position)) }

    fun updateToolPdfPageNumberFontSize(pt: Float) =
        updateWorkspace { it.copy(toolPdfPageNumberFontSize = pt.coerceIn(8f, 20f)) }

    fun updateToolPdfPageNumberMarginPt(pt: Float) =
        updateWorkspace { it.copy(toolPdfPageNumberMarginPt = pt.coerceIn(12f, 48f)) }

    fun toggleToolPdfPageNumberSkipFirst(skip: Boolean) =
        updateAndSyncSavedState { it.copy(workspace = it.workspace.copy(toolPdfPageNumberSkipFirst = skip)) }

    fun selectToolImageGridMode(mode: ImageGridMode) =
        updateAndSyncSavedState { it.copy(workspace = it.workspace.copy(toolImageGridMode = mode)) }

    fun toggleToolScannedPdfOcr(enabled: Boolean) =
        updateWorkspace { it.copy(toolEnableScannedPdfOcr = enabled) }

    fun selectToolOcrScript(script: OcrScript) =
        updateAndSyncSavedState { it.copy(workspace = it.workspace.copy(toolOcrScript = script)) }

    fun selectToolScanEnhanceMode(mode: ScanEnhanceMode) =
        updateAndSyncSavedState { it.copy(workspace = it.workspace.copy(toolScanEnhanceMode = mode)) }

    fun updateToolScanContrastBoost(boost: Float) =
        updateWorkspace { it.copy(toolScanContrastBoost = boost.coerceIn(0.65f, 1.45f)) }

    fun updateToolScanPerspectiveQuad(quad: PerspectiveQuad) =
        updateWorkspace { it.copy(toolScanPerspectiveQuad = quad) }

    fun selectToolA4LayoutMode(mode: A4LayoutMode) =
        updateAndSyncSavedState { it.copy(workspace = it.workspace.copy(toolA4LayoutMode = mode)) }

    fun selectToolA4MarginPreset(preset: A4MarginPreset) =
        updateWorkspace { it.copy(toolA4MarginPreset = preset) }

    fun toggleToolA4ShowCutLines(show: Boolean) =
        updateWorkspace { it.copy(toolA4ShowCutLines = show) }

    fun updateToolA4WatermarkText(text: String) =
        updateWorkspace { it.copy(toolA4WatermarkText = text.take(48)) }

    fun selectToolTarget(format: FileFormat) {
        updateAndSyncSavedState { state ->
            val ws = state.workspace
            val nextWs = when (ws.activeToolWorkspace) {
                ToolWorkspaceId.WORKFLOW_PDF_SPLIT ->
                    ws.copy(toolSelectedTarget = format, toolPdfSplitByChunks = (format == FileFormat.ZIP))
                ToolWorkspaceId.WORKFLOW_VIDEO_FRAMES -> when (format) {
                    FileFormat.PNG -> ws.copy(toolSelectedTarget = format, toolVideoFrameSingleMode = true, toolVideoFrameOutputPng = true)
                    FileFormat.JPG -> ws.copy(toolSelectedTarget = format, toolVideoFrameSingleMode = true, toolVideoFrameOutputPng = false)
                    else -> ws.copy(toolSelectedTarget = format, toolVideoFrameSingleMode = false)
                }
                else -> ws.copy(toolSelectedTarget = format)
            }
            state.copy(workspace = nextWs)
        }
    }

    fun selectToolQuality(quality: QualityPreset) =
        updateAndSyncSavedState { it.copy(workspace = it.workspace.copy(toolSelectedQuality = quality)) }

    // ---- PDF signing & saved signatures ----

    fun updateToolPdfSignPageIndex(index: Int) {
        updateWorkspace { ws ->
            val maxIdx = ((ws.toolPdfPageCount ?: 1) - 1).coerceAtLeast(0)
            ws.copy(toolPdfSignPageIndex = index.coerceIn(0, maxIdx))
        }
    }

    fun selectToolPdfSignScope(scope: PdfSignPageScope) = updateWorkspace { it.copy(toolPdfSignPageScope = scope) }
    fun selectToolPdfSignDateFormat(format: PdfSignDateFormat) = updateWorkspace { it.copy(toolPdfSignDateFormat = format) }

    fun updateToolPdfSignPlacement(centerXRatio: Float, centerYRatio: Float) {
        updateWorkspace {
            it.copy(
                toolPdfSignCenterXRatio = centerXRatio.coerceIn(0.05f, 0.95f),
                toolPdfSignCenterYRatio = centerYRatio.coerceIn(0.05f, 0.95f)
            )
        }
    }

    fun updateToolPdfSignWidthRatio(widthRatio: Float) =
        updateWorkspace { it.copy(toolPdfSignWidthRatio = widthRatio.coerceIn(0.10f, 0.65f)) }

    fun setToolPdfSignImagePath(path: String) {
        if (path.isBlank()) return
        val sessionId = workspaceSessionId.get()
        scope.launch {
            val savedItem = savedSignatureRepository.saveSignatureFromFile(File(path))
            val finalPath = savedItem?.path ?: path
            if (savedItem != null && finalPath != path) {
                deleteUnreferencedStaged(listOf(path))
            }
            if (workspaceSessionId.get() != sessionId) return@launch
            val oldPath = uiState.value.workspace.toolPdfSignImagePath
            updateWorkspace { it.copy(toolPdfSignImagePath = finalPath) }
            if (oldPath.isNotBlank() && oldPath != finalPath) {
                deleteUnreferencedStaged(listOf(oldPath))
            }
        }
    }

    fun selectSavedSignature(path: String) {
        if (path.isBlank()) return
        val sessionId = workspaceSessionId.get()
        scope.launch {
            val exists = withContext(Dispatchers.IO) { File(path).exists() }
            if (!exists || workspaceSessionId.get() != sessionId) return@launch
            val oldPath = uiState.value.workspace.toolPdfSignImagePath
            updateWorkspace { it.copy(toolPdfSignImagePath = path) }
            if (oldPath.isNotBlank() && oldPath != path) {
                deleteUnreferencedStaged(listOf(oldPath))
            }
        }
    }

    fun deleteSavedSignature(id: String) {
        val targetPath = uiState.value.savedSignatures.firstOrNull { it.id == id }?.path
        scope.launch {
            savedSignatureRepository.deleteSignature(id)
            if (targetPath != null && uiState.value.workspace.toolPdfSignImagePath == targetPath) {
                val fallback = savedSignatureRepository.signatures.value.firstOrNull()?.path.orEmpty()
                updateWorkspace { it.copy(toolPdfSignImagePath = fallback) }
            }
        }
    }

    fun importSignaturePhoto(uri: Uri) {
        val sessionId = workspaceSessionId.get()
        scope.launch {
            updateWorkspace { if (workspaceSessionId.get() == sessionId) it.copy(isToolImporting = true) else it }
            try {
                val staged = uriCacheRepository.stageUris(listOf(uri))
                val item = staged.imported.firstOrNull()
                val rawPath = item?.cachedPath
                if (rawPath == null) {
                    uiState.update {
                        BannerQueue.enqueue(
                            it,
                            newBanner(
                                strings().routeB.signCutoutFailedBanner,
                                BannerSeverity.ERROR,
                                null
                            )
                        )
                    }
                    return@launch
                }
                val tempSigPath = withContext(Dispatchers.Default) {
                    val bmp = documentSuiteEngine.decodePreviewBitmap(
                        File(rawPath),
                        item.format,
                        maxSidePx = 1200
                    ) ?: return@withContext null
                    val cutout = try {
                        documentSuiteEngine.extractTransparentSignatureBitmap(bmp)
                    } finally {
                        bmp.recycle()
                    } ?: return@withContext null
                    try {
                        val dir = File(appContext.cacheDir, "signatures").apply { mkdirs() }
                        val out = File(dir, "sig_${UUID.randomUUID()}.png")
                        out.outputStream().buffered().use { os ->
                            cutout.compress(Bitmap.CompressFormat.PNG, 100, os)
                        }
                        out.absolutePath
                    } finally {
                        cutout.recycle()
                    }
                }
                deleteUnreferencedStaged(listOf(rawPath))
                if (workspaceSessionId.get() != sessionId) {
                    tempSigPath?.let { deleteUnreferencedStaged(listOf(it)) }
                    return@launch
                }
                if (tempSigPath != null) {
                    setToolPdfSignImagePath(tempSigPath)
                } else {
                    uiState.update {
                        BannerQueue.enqueue(
                            it,
                            newBanner(
                                strings().routeB.signCutoutFailedBanner,
                                BannerSeverity.ERROR,
                                null
                            )
                        )
                    }
                }
            } finally {
                if (workspaceSessionId.get() == sessionId) {
                    updateWorkspace { it.copy(isToolImporting = false) }
                }
            }
        }
    }

    // ---- Privacy redaction & metadata inspection ----

    fun selectToolRedactionStyle(style: RedactionStyle) = updateWorkspace { it.copy(toolRedactionStyle = style) }
    fun selectToolRedactionToolMode(mode: RedactionToolMode) = updateWorkspace { it.copy(toolRedactionToolMode = mode) }
    fun selectToolRedactionBrushWidth(widthRatio: Float) =
        updateWorkspace { it.copy(toolRedactionBrushWidth = widthRatio.coerceIn(0.015f, 0.14f)) }

    fun updateToolRedactionPageIndex(index: Int) {
        updateWorkspace { ws ->
            val maxIdx = ((ws.toolPdfPageCount ?: 1) - 1).coerceAtLeast(0)
            ws.copy(toolRedactionPageIndex = index.coerceIn(0, maxIdx))
        }
    }

    fun addToolRedactionBox(box: RedactionBox) {
        val clean = box.normalized()
        if (!clean.isMeaningful) return
        updateWorkspace { ws ->
            ws.copy(toolRedactionOps = (ws.toolRedactionOps + RedactionOp.BoxOp(clean)).takeLast(140))
        }
    }

    fun addToolRedactionStroke(stroke: RedactionStroke) {
        if (!stroke.isMeaningful) return
        updateWorkspace { ws ->
            ws.copy(toolRedactionOps = (ws.toolRedactionOps + RedactionOp.StrokeOp(stroke)).takeLast(140))
        }
    }

    fun undoToolRedactionOp() {
        updateWorkspace { ws ->
            if (ws.toolRedactionOps.isEmpty()) ws
            else ws.copy(toolRedactionOps = ws.toolRedactionOps.dropLast(1))
        }
    }

    fun clearToolRedactionPageOps(pageIndex: Int) {
        updateWorkspace { ws ->
            ws.copy(toolRedactionOps = ws.toolRedactionOps.filterNot { it.pageIndex == pageIndex })
        }
    }

    private fun inspectStagedPrivacyMetadata() {
        val ws = uiState.value.workspace
        if (ws.activeToolWorkspace != ToolWorkspaceId.WORKFLOW_STRIP_EXIF) return
        val files = ws.toolStagedFiles
        if (files.isEmpty()) {
            updateWorkspace { it.copy(toolPrivacyReports = emptyList(), toolPrivacyInspecting = false) }
            return
        }
        val sessionId = workspaceSessionId.get()
        metadataInspectJob?.cancel()
        metadataInspectJob = scope.launch {
            updateWorkspace { if (workspaceSessionId.get() == sessionId) it.copy(toolPrivacyInspecting = true) else it }
            val reports = files.take(12).mapNotNull { item ->
                val p = item.cachedPath ?: return@mapNotNull null
                privacySecurityEngine.inspectMetadata(
                    sourceFile = File(p),
                    sourceFormat = item.format,
                    fileId = item.id,
                    fileName = item.displayName
                )
            }
            if (workspaceSessionId.get() != sessionId) return@launch
            updateWorkspace { it.copy(toolPrivacyReports = reports, toolPrivacyInspecting = false) }
        }
    }

    // ---- Archive browser & preview ----

    fun toggleToolArchiveEntry(path: String) {
        updateWorkspace { ws ->
            val next = ws.toolArchiveSelectedPaths.toMutableSet()
            if (!next.add(path)) next.remove(path)
            ws.copy(toolArchiveSelectedPaths = next)
        }
    }

    fun selectAllToolArchiveEntries() {
        updateWorkspace { ws ->
            ws.copy(toolArchiveSelectedPaths = ws.toolArchiveEntries.mapTo(LinkedHashSet()) { it.path })
        }
    }

    fun clearAllToolArchiveEntries() = updateWorkspace { it.copy(toolArchiveSelectedPaths = emptySet()) }

    fun refreshToolArchiveEntries() {
        val ws = uiState.value.workspace
        if (ws.activeToolWorkspace != ToolWorkspaceId.WORKFLOW_EXTRACT_ARCHIVE) return
        val item = ws.toolStagedFiles.singleOrNull() ?: return
        val path = item.cachedPath ?: return
        val password = ws.toolArchivePassword
        val sessionId = workspaceSessionId.get()
        archiveProbeJob?.cancel()
        archiveProbeJob = scope.launch {
            updateWorkspace {
                if (workspaceSessionId.get() == sessionId) {
                    it.copy(toolArchiveBrowserLoading = true, toolArchiveBrowserError = null)
                } else {
                    it
                }
            }
            val result = runCatchingCancellable {
                archiveConverter.listArchiveEntries(
                    sourceFile = File(path),
                    sourceFormat = item.format,
                    sourceDisplayName = item.displayName,
                    password = password
                )
            }
            if (workspaceSessionId.get() != sessionId) return@launch
            result.onSuccess { entries ->
                updateWorkspace { st ->
                    st.copy(
                        toolArchiveEntries = entries,
                        toolArchiveSelectedPaths = entries.mapTo(LinkedHashSet()) { it.path },
                        toolArchiveBrowserLoading = false,
                        toolArchiveBrowserError = null
                    )
                }
            }.onFailure { err ->
                val localized = com.omniformat.app.ui.theme.ConversionErrorFormatter
                    .localizeException(err, uiState.value.appearance.appLanguage)
                    .takeIf { it.isNotBlank() } ?: strings().routeC.archiveBrowserEncryptedHint
                updateWorkspace { st ->
                    st.copy(
                        toolArchiveEntries = emptyList(),
                        toolArchiveSelectedPaths = emptySet(),
                        toolArchiveBrowserLoading = false,
                        toolArchiveBrowserError = localized
                    )
                }
            }
        }
    }

    fun previewToolArchiveEntry(entryPath: String) {
        val ws = uiState.value.workspace
        if (ws.activeToolWorkspace != ToolWorkspaceId.WORKFLOW_EXTRACT_ARCHIVE) return
        val item = ws.toolStagedFiles.singleOrNull() ?: return
        val path = item.cachedPath ?: return
        val password = ws.toolArchivePassword
        val sessionId = workspaceSessionId.get()
        archivePreviewJob?.cancel()
        archivePreviewJob = scope.launch {
            updateWorkspace {
                if (workspaceSessionId.get() == sessionId) {
                    it.copy(toolArchivePreview = null, toolArchivePreviewLoading = true)
                } else {
                    it
                }
            }
            val rawPreview = runCatching {
                archiveConverter.readEntryPreview(
                    sourceFile = File(path),
                    sourceFormat = item.format,
                    sourceDisplayName = item.displayName,
                    targetEntryPath = entryPath,
                    password = password
                )
            }.getOrElse { err ->
                if (err is CancellationException) throw err
                val localized = com.omniformat.app.ui.theme.ConversionErrorFormatter
                    .localizeException(err, uiState.value.appearance.appLanguage)
                com.omniformat.app.data.engine.ArchiveEntryPreview.Error(entryPath, localized)
            }
            val preview = if (rawPreview is com.omniformat.app.data.engine.ArchiveEntryPreview.Error && rawPreview.error != null) {
                rawPreview.copy(
                    message = com.omniformat.app.ui.theme.ConversionErrorFormatter
                        .format(rawPreview.error, uiState.value.appearance.appLanguage)
                )
            } else {
                rawPreview
            }
            if (workspaceSessionId.get() != sessionId) return@launch
            updateWorkspace { it.copy(toolArchivePreview = preview, toolArchivePreviewLoading = false) }
        }
    }

    fun dismissToolArchivePreview() {
        archivePreviewJob?.cancel()
        updateWorkspace { it.copy(toolArchivePreview = null, toolArchivePreviewLoading = false) }
    }

    private inline fun <T> runCatchingCancellable(block: () -> T): Result<T> = try {
        Result.success(block())
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (err: Error) {
        throw err
    } catch (t: Throwable) {
        Result.failure(t)
    }

    // ---- Conversion dispatch ----

    fun startActiveConversion() {
        val state = uiState.value
        if (state.quickImport.showConfigSheet || state.quickImport.showQuickShareSheet) {
            startConversion()
        } else if (state.workspace.activeToolWorkspace != null) {
            startToolWorkspaceConversion()
        } else {
            startConversion()
        }
    }

    fun startToolWorkspaceConversion() {
        val ws = uiState.value.workspace
        val toolId = ws.activeToolWorkspace ?: return
        val spec = toolId.spec()
        val target = ws.toolSelectedTarget ?: return
        val files = ws.toolStagedFiles
        if (spec.isQrBarcodeWorkspace) {
            if (ws.toolBarcodeDecodeMode) {
                if (files.isEmpty()) return
            } else if (!BarcodeCodecEngine.validatePayload(ws.toolBarcodePayload, ws.toolBarcodeFormat, ws.toolBarcodeQrEcc)) {
                return
            }
        } else if (files.size < spec.minFileCount) {
            return
        }
        if (spec.isVideoSubtitleWorkspace && files.none { it.format.category == MediaCategory.VIDEO }) return
        if (spec.isPdfSignWorkspace) {
            val sigPath = ws.toolPdfSignImagePath
            if (sigPath.isBlank()) {
                uiState.update {
                    BannerQueue.enqueue(it, newBanner(strings().routeB.signMissingBanner, BannerSeverity.ERROR, null))
                }
                return
            }
            val sessionId = workspaceSessionId.get()
            scope.launch {
                val exists = withContext(Dispatchers.IO) { File(sigPath).exists() }
                if (workspaceSessionId.get() != sessionId) return@launch
                if (!exists) {
                    uiState.update {
                        BannerQueue.enqueue(it, newBanner(strings().routeB.signMissingBanner, BannerSeverity.ERROR, null))
                    }
                    return@launch
                }
                enqueueConversion(files = files, target = target, quality = ws.toolSelectedQuality, fromToolWorkspace = true)
            }
            return
        }
        if (spec.isPrivacyRedactWorkspace && ws.toolRedactionOps.isEmpty()) {
            uiState.update {
                BannerQueue.enqueue(it, newBanner(strings().routeC.redactMissingBanner, BannerSeverity.ERROR, null))
            }
            return
        }
        if (spec.isArchiveExtractWorkspace &&
            files.size == 1 &&
            ws.toolArchiveEntries.isNotEmpty() &&
            ws.toolArchiveSelectedPaths.isEmpty()
        ) {
            uiState.update {
                BannerQueue.enqueue(
                    it,
                    newBanner(
                        strings().routeC.archiveBrowserEmptySelectionBanner,
                        BannerSeverity.ERROR,
                        null
                    )
                )
            }
            return
        }
        enqueueConversion(files = files, target = target, quality = ws.toolSelectedQuality, fromToolWorkspace = true)
    }

    fun startConversion() {
        val qi = uiState.value.quickImport
        val files = qi.pendingImportFiles
        if (files.isEmpty()) return
        val target = if (qi.extractArchiveSelected) files.first().format else qi.selectedTargetFormat ?: return
        enqueueConversion(files = files, target = target, quality = qi.selectedQuality, fromToolWorkspace = false)
    }

    private fun enqueueConversion(
        files: List<ImportedFileItem>,
        target: FileFormat,
        quality: QualityPreset,
        fromToolWorkspace: Boolean
    ) {
        val state = uiState.value
        val jobId = UUID.randomUUID().toString()
        val newTasks = ToolWorkspaceTaskBuilder.buildConversionTasks(
            ws = state.workspace,
            qi = state.quickImport,
            files = files,
            target = target,
            quality = quality,
            fromToolWorkspace = fromToolWorkspace,
            outputSubfolder = userPreferencesRepository.getOutputSubfolder(),
            strings = strings(),
            jobId = jobId
        )

        if (fromToolWorkspace) {
            workspaceSessionId.incrementAndGet()
            activeToolImportCount.set(0)
            cancelActiveWorkspaceProbesAndClearCaches()
        }

        updateAndSyncSavedState { current ->
            if (fromToolWorkspace) {
                BannerQueue.enqueue(
                    current.copy(
                        selectedTab = OmniTab.HOME,
                        secondaryRoutes = current.secondaryRoutes.filterNot { it is OmniRoute.ToolWorkspace },
                        workspace = resetWorkspaceState(current)
                    ),
                    newBanner(strings().toolWsEnqueuedBanner, BannerSeverity.INFO, null)
                )
            } else {
                current.copy(
                    quickImport = current.quickImport.copy(
                        showConfigSheet = false,
                        showQuickShareSheet = false,
                        pendingImportFiles = emptyList(),
                        extractArchiveSelected = false,
                        customOutputName = "",
                        homeArchivePassword = "",
                        homeImageEditOptions = ImageEditOptions(),
                        homeEnableScannedPdfOcr = false,
                        homeOcrScript = OcrScript.CHINESE
                    )
                )
            }
        }

        scope.launch {
            taskRepository.insertAll(newTasks)
            workScheduler.enqueue(jobId)
        }
    }
}
