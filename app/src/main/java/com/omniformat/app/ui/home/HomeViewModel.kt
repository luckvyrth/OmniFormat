package com.omniformat.app.ui.home

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.omniformat.app.data.history.RecipeRepository
import com.omniformat.app.data.history.SavedSignatureItem
import com.omniformat.app.data.history.SavedSignatureRepository
import com.omniformat.app.data.history.TaskRepository
import com.omniformat.app.data.io.MediaStoreOutputWriter
import com.omniformat.app.data.io.UriCacheRepository
import com.omniformat.app.data.preferences.UserPreferencesRepository
import com.omniformat.app.domain.model.AccentPreset
import com.omniformat.app.domain.model.AppLanguage
import com.omniformat.app.domain.model.ConversionRecipe
import com.omniformat.app.domain.model.ConversionTask
import com.omniformat.app.system.OmniShortcutManager
import dagger.hilt.android.qualifiers.ApplicationContext
import com.omniformat.app.domain.model.DuotonePreset
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.ImportedFileItem
import com.omniformat.app.domain.model.LiquidGlassLevel
import com.omniformat.app.domain.model.MediaCategory
import com.omniformat.app.domain.model.OmniTab
import com.omniformat.app.domain.model.QualityPreset
import com.omniformat.app.domain.model.TaskStatus
import com.omniformat.app.domain.model.ThemeMode
import com.omniformat.app.domain.model.ToolWorkspaceId
import com.omniformat.app.domain.model.spec
import com.omniformat.app.domain.routing.FormatRouter
import com.omniformat.app.ui.theme.OmniStrings
import com.omniformat.app.ui.theme.OmniThemeState
import com.omniformat.app.ui.theme.stringsForLanguage
import com.omniformat.app.ui.tools.WorkspaceThumbnailCache
import com.omniformat.app.work.ConversionWorkScheduler
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject

@Immutable
data class BannerEvent(
    val id: Long,
    val message: String
)

@Immutable
data class HomeUiState(
    val selectedTab: OmniTab = OmniTab.HOME,
    val recentTasks: List<ConversionTask> = emptyList(),
    val pendingImportFiles: List<ImportedFileItem> = emptyList(),
    val availableTargetFormats: List<FileFormat> = emptyList(),
    val selectedTargetFormat: FileFormat? = null,
    val extractArchiveSelected: Boolean = false,
    val customOutputName: String = "",
    val homeImageEditOptions: com.omniformat.app.domain.model.ImageEditOptions =
        com.omniformat.app.domain.model.ImageEditOptions(),
    val homeEnableScannedPdfOcr: Boolean = false,
    val homeOcrScript: com.omniformat.app.domain.model.OcrScript = com.omniformat.app.domain.model.OcrScript.CHINESE,
    val selectedQuality: QualityPreset = QualityPreset.RECOMMENDED,
    val isImporting: Boolean = false,
    val showConfigSheet: Boolean = false,
    val showQuickShareSheet: Boolean = false,
    val pipelines: List<com.omniformat.app.domain.model.ConversionPipeline> =
        com.omniformat.app.domain.model.ConversionPipeline.BUILT_IN_PIPELINES,
    val activePipelineForRun: com.omniformat.app.domain.model.ConversionPipeline? = null,
    val pipelineStagedFiles: List<ImportedFileItem> = emptyList(),
    val showPipelineBuilder: Boolean = false,
    val editingPipeline: com.omniformat.app.domain.model.ConversionPipeline? = null,
    val isForkingPipeline: Boolean = false,
    val showBackupExportSheet: Boolean = false,
    val pendingBackupRestorePath: String? = null,
    val backupPasswordError: String? = null,
    val isBackupBusy: Boolean = false,
    val appLanguage: AppLanguage = AppLanguage.ZH_CN,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColorEnabled: Boolean = false,
    val accentPreset: AccentPreset = AccentPreset.IOS_BLUE,
    val colorStyle: com.omniformat.app.domain.model.ColorStyle = com.omniformat.app.domain.model.ColorStyle.VIVID,
    val customAccentEnabled: Boolean = false,
    val customAccentArgb: Long = UserPreferencesRepository.DEFAULT_CUSTOM_ACCENT_ARGB,
    val hasSavedCustomAccent: Boolean = false,
    val duotonePreset: DuotonePreset? = UserPreferencesRepository.DEFAULT_DUOTONE_PRESET,
    val duotoneSwapped: Boolean = UserPreferencesRepository.DEFAULT_DUOTONE_SWAPPED,
    val duotoneSwappedPresets: Set<DuotonePreset> = setOf(UserPreferencesRepository.DEFAULT_DUOTONE_PRESET),
    val lastDuotonePreset: DuotonePreset = UserPreferencesRepository.DEFAULT_DUOTONE_PRESET,
    val liquidGlassLevel: LiquidGlassLevel = LiquidGlassLevel.STANDARD,
    val cornerRadiusDp: Float = UserPreferencesRepository.DEFAULT_CORNER_RADIUS_DP,
    val tileStyle: com.omniformat.app.domain.model.TileStyle = com.omniformat.app.domain.model.TileStyle.STAMP_SLOT,
    val sliderStyle: com.omniformat.app.domain.model.SliderStyle = com.omniformat.app.domain.model.SliderStyle.SEA_WAVE,
    val outputSubfolder: String = UserPreferencesRepository.DEFAULT_OUTPUT_SUBFOLDER,
    val cacheSizeText: String = "0 B",
    val bannerEvent: BannerEvent? = null,
    val activeToolWorkspace: ToolWorkspaceId? = null,
    val toolStagedFiles: List<ImportedFileItem> = emptyList(),
    val toolAvailableTargets: List<FileFormat> = emptyList(),
    val toolSelectedTarget: FileFormat? = null,
    val toolCustomOutputName: String = "",
    val homeArchivePassword: String = "",
    val toolArchivePassword: String = "",
    val toolSelectedQuality: QualityPreset = QualityPreset.RECOMMENDED,
    val toolImageEditOptions: com.omniformat.app.domain.model.ImageEditOptions =
        com.omniformat.app.domain.model.ImageEditOptions(),
    val toolStitchOrientation: com.omniformat.app.domain.model.StitchOrientation =
        com.omniformat.app.domain.model.StitchOrientation.VERTICAL,
    val toolPdfPageCount: Int? = null,
    val toolPdfSplitByChunks: Boolean = false,
    val toolPdfSplitRange: String = "",
    val toolPdfSplitChunkSize: Int = 1,
    val toolPdfPagePlan: List<com.omniformat.app.domain.model.PdfPagePlanItem> = emptyList(),
    val toolPdfUnlockMode: Boolean = false,
    val toolPdfWatermarkOptions: com.omniformat.app.domain.model.PdfWatermarkOptions =
        com.omniformat.app.domain.model.PdfWatermarkOptions(),
    val toolVideoTargetHeight: Int = 720,
    val toolVideoTargetSizeMb: Float = 0f,
    val toolVideoSubtitleBurnIn: Boolean = false,
    val toolMediaDurationMs: Long = 0L,
    val toolMediaTrimStartMs: Long = 0L,
    val toolMediaTrimEndMs: Long = 0L,
    val toolMediaTrimAccurate: Boolean = false,
    val toolAnimatedFps: Int = 12,
    val toolAnimatedMaxWidth: Int = 480,
    val toolMediaSpeed: Float = 1.0f,
    val toolMediaVolumePercent: Int = 100,
    val toolAudioFadeInSec: Float = 0f,
    val toolAudioFadeOutSec: Float = 0f,
    val toolAudioNormalizeLoudness: Boolean = false,
    val toolAudioDenoise: Boolean = false,
    val toolVideoRotation: com.omniformat.app.domain.model.VideoRotationOption =
        com.omniformat.app.domain.model.VideoRotationOption.NONE,
    val toolVideoCropAspect: com.omniformat.app.domain.model.VideoCropAspect =
        com.omniformat.app.domain.model.VideoCropAspect.NONE,
    val toolPdfPageNumberFormat: com.omniformat.app.domain.model.PdfPageNumberFormat =
        com.omniformat.app.domain.model.PdfPageNumberFormat.PAGE_OF_TOTAL,
    val toolPdfPageNumberPosition: com.omniformat.app.domain.model.PdfPageNumberPosition =
        com.omniformat.app.domain.model.PdfPageNumberPosition.BOTTOM_CENTER,
    val toolPdfPageNumberFontSize: Float = 11f,
    val toolPdfPageNumberMarginPt: Float = 24f,
    val toolPdfPageNumberSkipFirst: Boolean = false,
    val toolImageGridMode: com.omniformat.app.domain.model.ImageGridMode =
        com.omniformat.app.domain.model.ImageGridMode.GRID_3X3,
    val toolEnableScannedPdfOcr: Boolean = false,
    val toolOcrScript: com.omniformat.app.domain.model.OcrScript = com.omniformat.app.domain.model.OcrScript.CHINESE,
    val toolScanEnhanceMode: com.omniformat.app.domain.model.ScanEnhanceMode =
        com.omniformat.app.domain.model.ScanEnhanceMode.BW_DOCUMENT,
    val toolScanContrastBoost: Float = 1.0f,
    val toolScanPerspectiveQuad: com.omniformat.app.domain.model.PerspectiveQuad =
        com.omniformat.app.domain.model.PerspectiveQuad.FULL,
    val toolA4LayoutMode: com.omniformat.app.domain.model.A4LayoutMode =
        com.omniformat.app.domain.model.A4LayoutMode.INVOICE_2UP,
    val toolA4MarginPreset: com.omniformat.app.domain.model.A4MarginPreset =
        com.omniformat.app.domain.model.A4MarginPreset.STANDARD,
    val toolA4ShowCutLines: Boolean = true,
    val toolA4WatermarkText: String = "",
    val toolPdfSignImagePath: String = "",
    val toolPdfSignPageIndex: Int = 0,
    val toolPdfSignPageScope: com.omniformat.app.domain.model.PdfSignPageScope =
        com.omniformat.app.domain.model.PdfSignPageScope.CURRENT_PAGE,
    val toolPdfSignDateFormat: com.omniformat.app.domain.model.PdfSignDateFormat =
        com.omniformat.app.domain.model.PdfSignDateFormat.NONE,
    val toolPdfSignCenterXRatio: Float = 0.72f,
    val toolPdfSignCenterYRatio: Float = 0.82f,
    val toolPdfSignWidthRatio: Float = 0.28f,
    val savedSignatures: List<SavedSignatureItem> = emptyList(),
    val toolRedactionStyle: com.omniformat.app.domain.model.RedactionStyle =
        com.omniformat.app.domain.model.RedactionStyle.MOSAIC,
    val toolRedactionToolMode: com.omniformat.app.domain.model.RedactionToolMode =
        com.omniformat.app.domain.model.RedactionToolMode.RECTANGLE,
    val toolRedactionBrushWidth: Float = 0.050f,
    val toolRedactionOps: List<com.omniformat.app.domain.model.RedactionOp> = emptyList(),
    val toolRedactionPageIndex: Int = 0,
    val toolPrivacyReports: List<com.omniformat.app.data.engine.FilePrivacyReport> = emptyList(),
    val toolPrivacyInspecting: Boolean = false,
    val toolArchiveEntries: List<com.omniformat.app.data.engine.ArchiveEntryInfo> = emptyList(),
    val toolArchiveSelectedPaths: Set<String> = emptySet(),
    val toolArchiveBrowserLoading: Boolean = false,
    val toolArchiveBrowserError: String? = null,
    val toolArchivePreview: com.omniformat.app.data.engine.ArchiveEntryPreview? = null,
    val toolArchivePreviewLoading: Boolean = false,
    val isToolImporting: Boolean = false,
    val recipes: List<ConversionRecipe> = ConversionRecipe.BUILT_IN_PRESETS,
    val lifetimeConvertedCount: Long = 0L,
    val lifetimeSavedBytes: Long = 0L
) {
    fun toThemeState(): OmniThemeState = OmniThemeState(
        appLanguage = appLanguage,
        themeMode = themeMode,
        dynamicColorEnabled = dynamicColorEnabled,
        accentPreset = accentPreset,
        colorStyle = colorStyle,
        customAccentEnabled = customAccentEnabled,
        customAccentArgb = customAccentArgb,
        duotonePreset = duotonePreset,
        duotoneSwapped = duotoneSwapped,
        liquidGlassLevel = liquidGlassLevel,
        cornerRadiusDp = cornerRadiusDp,
        tileStyle = tileStyle,
        sliderStyle = sliderStyle
    )

    internal fun applyDynamicColor(enabled: Boolean): HomeUiState = copy(
        dynamicColorEnabled = enabled,
        duotonePreset = if (enabled) null else duotonePreset
    )

    internal fun applyAccentPreset(preset: AccentPreset): HomeUiState = copy(
        accentPreset = preset,
        customAccentEnabled = false,
        dynamicColorEnabled = false,
        duotonePreset = null
    )

    internal fun applyColorStyle(style: com.omniformat.app.domain.model.ColorStyle): HomeUiState = copy(
        colorStyle = style,
        dynamicColorEnabled = false,
        duotonePreset = null
    )

    internal fun applyCustomAccentColor(argb: Long): HomeUiState = copy(
        customAccentArgb = 0xFF000000L or (argb and 0xFFFFFFL),
        customAccentEnabled = true,
        hasSavedCustomAccent = true,
        dynamicColorEnabled = false,
        duotonePreset = null
    )

    internal fun applyDuotonePreset(preset: DuotonePreset): HomeUiState {
        val nextSet = if (duotonePreset == preset) {
            if (preset in duotoneSwappedPresets) duotoneSwappedPresets - preset else duotoneSwappedPresets + preset
        } else {
            duotoneSwappedPresets
        }
        val nextSwapped = preset in nextSet
        return copy(
            duotonePreset = preset,
            duotoneSwapped = nextSwapped,
            duotoneSwappedPresets = nextSet,
            lastDuotonePreset = preset,
            dynamicColorEnabled = false,
            customAccentEnabled = false
        )
    }

    internal fun applyDuotoneSwap(): HomeUiState {
        val active = duotonePreset ?: return this
        val nextSet = if (active in duotoneSwappedPresets) duotoneSwappedPresets - active else duotoneSwappedPresets + active
        return copy(
            duotoneSwapped = active in nextSet,
            duotoneSwappedPresets = nextSet
        )
    }

    internal fun applySwitchToSingleColorMode(): HomeUiState = copy(
        duotonePreset = null
    )

    internal fun applySwitchToDuotoneMode(): HomeUiState {
        val target = duotonePreset ?: lastDuotonePreset
        return copy(
            duotonePreset = target,
            duotoneSwapped = target in duotoneSwappedPresets,
            lastDuotonePreset = target,
            dynamicColorEnabled = false,
            customAccentEnabled = false
        )
    }
}

@HiltViewModel
class HomeViewModel @Inject constructor(
    @param:ApplicationContext private val appContext: Context,
    private val uriCacheRepository: UriCacheRepository,
    private val taskRepository: TaskRepository,
    private val recipeRepository: RecipeRepository,
    private val pipelineRepository: com.omniformat.app.data.history.PipelineRepository,
    private val workScheduler: ConversionWorkScheduler,
    private val userPreferencesRepository: UserPreferencesRepository,
    private val mediaStoreOutputWriter: MediaStoreOutputWriter,
    private val pdfToolbox: com.omniformat.app.data.engine.PdfToolbox,
    private val videoToolbox: com.omniformat.app.data.engine.VideoToolbox,
    private val documentSuiteEngine: com.omniformat.app.data.engine.DocumentSuiteEngine,
    private val privacySecurityEngine: com.omniformat.app.data.engine.PrivacySecurityEngine,
    private val archiveConverter: com.omniformat.app.data.engine.ArchiveConverter,
    private val savedSignatureRepository: SavedSignatureRepository,
    private val offlineBackupEngine: com.omniformat.app.data.engine.OfflineBackupEngine
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        HomeUiState(
            appLanguage = userPreferencesRepository.getAppLanguage(),
            themeMode = userPreferencesRepository.getThemeMode(),
            dynamicColorEnabled = userPreferencesRepository.isDynamicColorEnabled(),
            accentPreset = userPreferencesRepository.getAccentPreset(),
            colorStyle = userPreferencesRepository.getColorStyle(),
            customAccentEnabled = userPreferencesRepository.isCustomAccentEnabled(),
            customAccentArgb = userPreferencesRepository.getCustomAccentArgb(),
            hasSavedCustomAccent = userPreferencesRepository.hasSavedCustomAccent(),
            duotonePreset = userPreferencesRepository.getDuotonePreset(),
            duotoneSwappedPresets = userPreferencesRepository.getDuotoneSwappedPresets(),
            duotoneSwapped = userPreferencesRepository.getDuotonePreset()?.let {
                it in userPreferencesRepository.getDuotoneSwappedPresets()
            } ?: false,
            lastDuotonePreset = userPreferencesRepository.getLastDuotonePreset(),
            liquidGlassLevel = userPreferencesRepository.getLiquidGlassLevel(),
            cornerRadiusDp = userPreferencesRepository.getCornerRadiusDp(),
            tileStyle = userPreferencesRepository.getTileStyle(),
            sliderStyle = userPreferencesRepository.getSliderStyle(),
            outputSubfolder = userPreferencesRepository.getOutputSubfolder(),
            lifetimeConvertedCount = userPreferencesRepository.getTotalConvertedCount(),
            lifetimeSavedBytes = userPreferencesRepository.getTotalSavedBytes()
        )
    )
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    private val _activeTasks = MutableStateFlow<List<ConversionTask>>(emptyList())
    val activeTasks: StateFlow<List<ConversionTask>> = _activeTasks.asStateFlow()

    val themeState: StateFlow<OmniThemeState> = _uiState
        .map { it.toThemeState() }
        .distinctUntilChanged()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = _uiState.value.toThemeState()
        )

    private var seenActiveTaskIds = emptySet<String>()
    private var pendingPreferredTarget: FileFormat? = null
    private val bannerCounter = AtomicLong(0L)
    private val homeImportToken = AtomicLong(0L)
    private var homeImportJob: Job? = null
    private var archiveProbeJob: Job? = null
    private var archivePreviewJob: Job? = null
    private var metadataInspectJob: Job? = null
    private val workspaceSessionId = AtomicLong(0L)
    private val pipelineSessionId = AtomicLong(0L)
    private val activeToolImportCount = AtomicInteger(0)

    private fun strings(): OmniStrings =
        stringsForLanguage(userPreferencesRepository.getAppLanguage())

    private fun newBanner(message: String?): BannerEvent? =
        message?.let { BannerEvent(id = bannerCounter.incrementAndGet(), message = it) }

    private fun activeTaskSourcePaths(): Set<String> =
        taskRepository.tasks.value
            .asSequence()
            .filter { it.status.isActive }
            .flatMap { t ->
                t.sourcePaths.asSequence() +
                    sequenceOf(t.pdfSignImagePath).filter { it.isNotBlank() }
            }
            .toHashSet()

    private fun retainedTaskSourcePaths(): Set<String> =
        taskRepository.tasks.value
            .asSequence()
            .filter { it.status.isActive || it.status == TaskStatus.FAILED }
            .flatMap { t ->
                t.sourcePaths.asSequence() +
                    sequenceOf(t.pdfSignImagePath).filter { it.isNotBlank() }
            }
            .toHashSet()

    init {
        observeTasks()
        observeRecipes()
        observePipelines()
        observeSavedSignatures()
        viewModelScope.launch {
            workScheduler.reconcileOrphanedTasks()
            val retainedPaths = retainedTaskSourcePaths()
            uriCacheRepository.sweepOrphanedCache(
                keepPaths = retainedPaths,
                hasActiveTasks = taskRepository.tasks.value.any { it.status.isActive }
            )
            refreshCacheSize()
        }
    }

    private fun observeRecipes() {
        viewModelScope.launch {
            recipeRepository.recipes.collect { list ->
                _uiState.update { it.copy(recipes = list) }
                val s = strings()
                withContext(Dispatchers.IO) {
                    OmniShortcutManager.syncDynamicShortcuts(appContext, s, list)
                }
            }
        }
    }

    private fun observePipelines() {
        viewModelScope.launch {
            pipelineRepository.pipelines.collect { list ->
                _uiState.update { it.copy(pipelines = list) }
            }
        }
    }

    fun openPipelineRunner(pipeline: com.omniformat.app.domain.model.ConversionPipeline) {
        pipelineSessionId.incrementAndGet()
        var oldPaths: List<String> = emptyList()
        _uiState.update {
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
        _uiState.update {
            dropped = it.pipelineStagedFiles.mapNotNull { f -> f.cachedPath }
            it.copy(
                activePipelineForRun = null,
                pipelineStagedFiles = emptyList()
            )
        }
        deleteUnreferencedStaged(dropped)
    }

    fun openPipelineBuilder(
        initialPipeline: com.omniformat.app.domain.model.ConversionPipeline? = null,
        fork: Boolean = false
    ) {
        pipelineSessionId.incrementAndGet()
        var dropped: List<String> = emptyList()
        _uiState.update {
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
        _uiState.update {
            it.copy(
                showPipelineBuilder = false,
                editingPipeline = null,
                isForkingPipeline = false
            )
        }
    }

    fun saveCustomPipeline(pipeline: com.omniformat.app.domain.model.ConversionPipeline) {
        val validation = com.omniformat.app.domain.model.PipelineValidator.validate(pipeline)
        if (!validation.isValid) {
            showBannerMessage(validation.errorReason ?: "流程配置无效")
            return
        }
        viewModelScope.launch {
            pipelineRepository.saveCustomPipeline(pipeline)
            _uiState.update {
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
        if (_uiState.value.activePipelineForRun?.id == pipelineId) {
            pipelineSessionId.incrementAndGet()
        }
        viewModelScope.launch {
            pipelineRepository.deleteCustomPipeline(pipelineId)
            var dropped: List<String> = emptyList()
            _uiState.update { state ->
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
        val current = _uiState.value.pipelineStagedFiles
        if (index !in current.indices) return
        val removedPath = current[index].cachedPath
        _uiState.update { state ->
            val updated = state.pipelineStagedFiles.toMutableList().also {
                if (index in it.indices) it.removeAt(index)
            }
            state.copy(pipelineStagedFiles = updated)
        }
        if (removedPath != null) deleteUnreferencedStaged(listOf(removedPath))
    }

    fun stagePipelineUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val pipeline = _uiState.value.activePipelineForRun ?: return
        val sessionId = pipelineSessionId.get()
        viewModelScope.launch {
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
            _uiState.update { state ->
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
        val state = _uiState.value
        val pipeline = state.activePipelineForRun ?: return
        val files = state.pipelineStagedFiles
        if (files.isEmpty()) return
        // Validate EVERY staged file before enqueueing
        for (file in files) {
            val check = com.omniformat.app.domain.model.PipelineValidator.validate(pipeline, file.format)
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
        val validation = com.omniformat.app.domain.model.PipelineValidator.validate(pipeline, firstFmt)
        val effectivePipeline = if (watermarkOverride.isNotBlank()) {
            pipeline.copy(
                steps = pipeline.steps.map { step ->
                    if (step.kind == com.omniformat.app.domain.model.PipelineStepKind.IMAGE_WATERMARK ||
                        step.kind == com.omniformat.app.domain.model.PipelineStepKind.PDF_WATERMARK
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
            pipelineSpecJson = com.omniformat.app.domain.model.ConversionPipeline.toJson(effectivePipeline).toString()
        )
        pipelineSessionId.incrementAndGet()
        _uiState.update {
            it.copy(
                activePipelineForRun = null,
                pipelineStagedFiles = emptyList(),
                selectedTab = OmniTab.HOME,
                bannerEvent = newBanner(s.v120.pipelineEnqueuedBanner)
            )
        }
        viewModelScope.launch {
            taskRepository.insertAll(listOf(task))
            workScheduler.enqueue(jobId)
        }
    }

    fun openBackupExportSheet() {
        _uiState.update { it.copy(showBackupExportSheet = true) }
    }

    fun dismissBackupExportSheet() {
        _uiState.update { it.copy(showBackupExportSheet = false) }
    }

    fun exportOfflineBackup(password: String, includeSignatures: Boolean) {
        if (_uiState.value.isBackupBusy) return
        _uiState.update { it.copy(isBackupBusy = true) }
        viewModelScope.launch {
            val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
            val tempZip = java.io.File(appContext.cacheDir, "omni_backup_tmp_${UUID.randomUUID()}.zip")
            try {
                offlineBackupEngine.exportBackup(
                    outputZip = tempZip,
                    password = password,
                    includeSignatures = includeSignatures
                )
                val saved = mediaStoreOutputWriter.saveToPublicDownloads(
                    sourceTempFile = tempZip,
                    baseName = "OmniFormat_Backup_$stamp",
                    targetFormat = FileFormat.ZIP,
                    extensionOverride = "zip",
                    mimeTypeOverride = "application/zip"
                )
                _uiState.update {
                    it.copy(
                        isBackupBusy = false,
                        showBackupExportSheet = false,
                        bannerEvent = newBanner(strings().v120.backupExportSuccess(saved.displayPath))
                    )
                }
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(
                        isBackupBusy = false,
                        bannerEvent = newBanner(t.message ?: "导出备份失败")
                    )
                }
            } finally {
                runCatching { tempZip.delete() }
            }
        }
    }

    fun importOfflineBackupUri(uri: Uri) {
        if (_uiState.value.isBackupBusy) return
        _uiState.update { it.copy(isBackupBusy = true, backupPasswordError = null) }
        viewModelScope.launch {
            val tempZip = java.io.File(appContext.cacheDir, "omni_restore_in_${UUID.randomUUID()}.zip")
            try {
                val copied = withContext(Dispatchers.IO) {
                    appContext.contentResolver.openInputStream(uri)?.use { inp ->
                        var total = 0L
                        val buf = ByteArray(32 * 1024)
                        tempZip.outputStream().buffered().use { out ->
                            while (true) {
                                val read = inp.read(buf)
                                if (read <= 0) break
                                total += read
                                require(total <= 32L * 1024L * 1024L) { "备份文件体积超过 32 MB 上限" }
                                out.write(buf, 0, read)
                            }
                            out.flush()
                        }
                        total > 22L
                    } ?: false
                }
                if (!copied) {
                    tempZip.delete()
                    _uiState.update {
                        it.copy(
                            isBackupBusy = false,
                            bannerEvent = newBanner(strings().v120.backupImportFailed("无法读取所选备份文件"))
                        )
                    }
                    return@launch
                }
                if (offlineBackupEngine.isBackupEncrypted(tempZip)) {
                    // Keep staged copy briefly until user supplies password or cancels dialog
                    val prevPath = _uiState.value.pendingBackupRestorePath
                    if (!prevPath.isNullOrBlank()) runCatching { java.io.File(prevPath).delete() }
                    _uiState.update {
                        it.copy(
                            isBackupBusy = false,
                            pendingBackupRestorePath = tempZip.absolutePath,
                            backupPasswordError = null
                        )
                    }
                    return@launch
                }
                executeRestoreFromStagedZip(tempZip, password = "", deleteAfter = true)
            } catch (t: Throwable) {
                runCatching { tempZip.delete() }
                _uiState.update {
                    it.copy(
                        isBackupBusy = false,
                        bannerEvent = newBanner(strings().v120.backupImportFailed(t.message ?: "文件无效"))
                    )
                }
            }
        }
    }

    fun confirmEncryptedBackupRestore(password: String) {
        val path = _uiState.value.pendingBackupRestorePath ?: return
        if (_uiState.value.isBackupBusy) return
        val file = java.io.File(path)
        if (!file.exists()) {
            dismissBackupPasswordDialog()
            showBannerMessage(strings().v120.backupImportFailed("临时备份文件已失效，请重新选择"))
            return
        }
        _uiState.update { it.copy(isBackupBusy = true, backupPasswordError = null) }
        viewModelScope.launch {
            executeRestoreFromStagedZip(file, password = password, deleteAfter = false)
        }
    }

    fun dismissBackupPasswordDialog() {
        val oldPath = _uiState.value.pendingBackupRestorePath
        _uiState.update {
            it.copy(
                pendingBackupRestorePath = null,
                backupPasswordError = null,
                isBackupBusy = false
            )
        }
        if (!oldPath.isNullOrBlank()) {
            runCatching { java.io.File(oldPath).delete() }
        }
    }

    private suspend fun executeRestoreFromStagedZip(
        backupFile: java.io.File,
        password: String,
        deleteAfter: Boolean
    ) {
        try {
            val summary = offlineBackupEngine.restoreBackup(backupFile, password)
            runCatching { backupFile.delete() }
            reloadAppearancePreferencesIntoState()
            val s = strings()
            _uiState.update {
                it.copy(
                    isBackupBusy = false,
                    pendingBackupRestorePath = null,
                    backupPasswordError = null,
                    bannerEvent = newBanner(
                        s.v120.backupImportSuccess(
                            summary.restoredRecipes,
                            summary.restoredPipelines,
                            summary.restoredSignatures
                        )
                    )
                )
            }
        } catch (t: Throwable) {
            val msg = t.message ?: "恢复失败"
            if (!deleteAfter && msg.contains("密码")) {
                _uiState.update {
                    it.copy(
                        isBackupBusy = false,
                        backupPasswordError = msg
                    )
                }
            } else {
                runCatching { backupFile.delete() }
                _uiState.update {
                    it.copy(
                        isBackupBusy = false,
                        pendingBackupRestorePath = null,
                        backupPasswordError = null,
                        bannerEvent = newBanner(strings().v120.backupImportFailed(msg))
                    )
                }
            }
        }
    }

    private fun reloadAppearancePreferencesIntoState() {
        val activeDuotone = userPreferencesRepository.getDuotonePreset()
        val swappedSet = userPreferencesRepository.getDuotoneSwappedPresets()
        _uiState.update {
            it.copy(
                appLanguage = userPreferencesRepository.getAppLanguage(),
                themeMode = userPreferencesRepository.getThemeMode(),
                dynamicColorEnabled = userPreferencesRepository.isDynamicColorEnabled(),
                accentPreset = userPreferencesRepository.getAccentPreset(),
                colorStyle = userPreferencesRepository.getColorStyle(),
                customAccentEnabled = userPreferencesRepository.isCustomAccentEnabled(),
                customAccentArgb = userPreferencesRepository.getCustomAccentArgb(),
                hasSavedCustomAccent = userPreferencesRepository.hasSavedCustomAccent(),
                duotonePreset = activeDuotone,
                duotoneSwappedPresets = swappedSet,
                duotoneSwapped = activeDuotone != null && activeDuotone in swappedSet,
                lastDuotonePreset = userPreferencesRepository.getLastDuotonePreset(),
                liquidGlassLevel = userPreferencesRepository.getLiquidGlassLevel(),
                cornerRadiusDp = userPreferencesRepository.getCornerRadiusDp(),
                tileStyle = userPreferencesRepository.getTileStyle(),
                sliderStyle = userPreferencesRepository.getSliderStyle(),
                outputSubfolder = userPreferencesRepository.getOutputSubfolder()
            )
        }
    }

    private fun observeSavedSignatures() {
        viewModelScope.launch {
            savedSignatureRepository.signatures.collect { list ->
                _uiState.update { state ->
                    val currentPath = state.toolPdfSignImagePath
                    val nextPath = if (currentPath.isBlank() &&
                        state.activeToolWorkspace == ToolWorkspaceId.WORKFLOW_PDF_SIGN &&
                        list.isNotEmpty()
                    ) {
                        list.first().path
                    } else {
                        currentPath
                    }
                    state.copy(savedSignatures = list, toolPdfSignImagePath = nextPath)
                }
            }
        }
    }

    private fun observeTasks() {
        viewModelScope.launch {
            taskRepository.tasks
                .map { allTasks ->
                    val active = ArrayList<ConversionTask>()
                    val recent = ArrayList<ConversionTask>()
                    allTasks.forEach { task ->
                        if (task.status.isActive) active.add(task) else recent.add(task)
                    }
                    active to recent
                }
                .flowOn(Dispatchers.Default)
                .collect { (active, recent) ->
                    _activeTasks.value = active

                    val justFinished = recent.firstOrNull {
                        it.id in seenActiveTaskIds && it.status == TaskStatus.COMPLETED
                    }
                    val justFailed = recent.firstOrNull {
                        it.id in seenActiveTaskIds && it.status == TaskStatus.FAILED
                    }
                    seenActiveTaskIds = active.mapTo(HashSet(active.size)) { it.id }

                    val banner = if (justFinished != null || justFailed != null) {
                        val subfolder = userPreferencesRepository.getOutputSubfolder()
                        val s = strings()
                        when {
                            justFinished != null -> s.bannerSavedTo(justFinished.sourceName, subfolder)
                            justFailed != null -> justFailed.errorMessage ?: s.bannerFailedDefault(justFailed.sourceName)
                            else -> null
                        }
                    } else {
                        null
                    }

                    if (banner != null || recent != _uiState.value.recentTasks) {
                        val completedRecent = recent.filter { it.status == TaskStatus.COMPLETED }
                        val historyCount = completedRecent.size.toLong()
                        val historySaved = completedRecent.sumOf { t ->
                            if (t.sourceSizeBytes > 0L && t.outputSizeBytes > 0L && t.sourceSizeBytes > t.outputSizeBytes) {
                                t.sourceSizeBytes - t.outputSizeBytes
                            } else {
                                0L
                            }
                        }
                        val prefCount = userPreferencesRepository.getTotalConvertedCount()
                        val prefSaved = userPreferencesRepository.getTotalSavedBytes()
                        _uiState.update { state ->
                            val stableRecent = if (recent == state.recentTasks) state.recentTasks else recent
                            state.copy(
                                recentTasks = stableRecent,
                                bannerEvent = newBanner(banner) ?: state.bannerEvent,
                                lifetimeConvertedCount = maxOf(prefCount, historyCount, state.lifetimeConvertedCount),
                                lifetimeSavedBytes = maxOf(prefSaved, historySaved, state.lifetimeSavedBytes)
                            )
                        }
                    }

                    if (justFinished != null || justFailed != null) {
                        refreshCacheSize()
                    }
                }
        }
    }

    fun setPendingPreferredTarget(target: FileFormat?) {
        pendingPreferredTarget = target
    }

    fun importUris(
        uris: List<Uri>,
        fromExternalShare: Boolean = false,
        useQuickShareOverlay: Boolean = false
    ) {
        if (uris.isEmpty()) {
            pendingPreferredTarget = null
            return
        }
        if (fromExternalShare && _uiState.value.activeToolWorkspace != null) {
            closeToolWorkspace()
        }
        val preferredTarget = pendingPreferredTarget
        pendingPreferredTarget = null
        val token = homeImportToken.incrementAndGet()
        homeImportJob?.cancel()

        homeImportJob = viewModelScope.launch {
            try {
                val stalePendingPaths = _uiState.value.pendingImportFiles.mapNotNull { it.cachedPath }
                if (stalePendingPaths.isNotEmpty()) {
                    val activePaths = activeTaskSourcePaths()
                    uriCacheRepository.deleteStaged(stalePendingPaths.filterNot { it in activePaths })
                }

                _uiState.update { it.copy(isImporting = true) }
                val result = uriCacheRepository.stageUris(uris)

                if (homeImportToken.get() != token) {
                    deleteUnreferencedStaged(result.imported.mapNotNull { it.cachedPath })
                    return@launch
                }

                if (result.imported.isEmpty()) {
                    val names = result.unsupportedNames.joinToString(", ")
                    val cacheText = uriCacheRepository.getCacheSizeText()
                    if (homeImportToken.get() != token) return@launch
                    _uiState.update {
                        it.copy(
                            isImporting = false,
                            cacheSizeText = cacheText,
                            bannerEvent = newBanner(strings().bannerUnsupported(names))
                        )
                    }
                    return@launch
                }

                val formats = result.imported.map { it.format }
                val allArchives = formats.isNotEmpty() && formats.all { it.category == MediaCategory.ARCHIVE }
                val strictTargets = FormatRouter.commonTargetsFor(formats)
                val targets = when {
                    formats.size > 1 -> (strictTargets + listOf(FileFormat.ZIP, FileFormat.TGZ, FileFormat.TAR)).distinct()
                    else -> strictTargets.ifEmpty { FormatRouter.fallbackArchiveTargetsFor(formats) }
                }
                if (targets.isEmpty() && !allArchives) {
                    val activePaths = activeTaskSourcePaths()
                    val stagedToDrop = result.imported.mapNotNull { it.cachedPath }.filterNot { it in activePaths }
                    uriCacheRepository.deleteStaged(stagedToDrop)
                    val cacheText = uriCacheRepository.getCacheSizeText()
                    if (homeImportToken.get() != token) return@launch
                    _uiState.update {
                        it.copy(
                            isImporting = false,
                            pendingImportFiles = emptyList(),
                            cacheSizeText = cacheText,
                            bannerEvent = newBanner(strings().bannerIncompatibleBatch)
                        )
                    }
                    return@launch
                }

                val defaultTarget = preferredTarget?.takeIf { it in targets }
                    ?: if (useQuickShareOverlay) {
                        com.omniformat.app.ui.components.resolveQuickShareTargets(
                            sourceFormats = formats,
                            availableTargets = targets,
                            maxCount = if (allArchives) 7 else 8
                        ).firstOrNull() ?: targets.firstOrNull()
                    } else {
                        targets.firstOrNull()
                    }
                val cacheText = uriCacheRepository.getCacheSizeText()
                val skippedNotice = if (result.unsupportedNames.isNotEmpty()) {
                    strings().bannerSkipped(result.unsupportedNames.size)
                } else null

                if (homeImportToken.get() != token) {
                    deleteUnreferencedStaged(result.imported.mapNotNull { it.cachedPath })
                    return@launch
                }

                _uiState.update {
                    it.copy(
                        isImporting = false,
                        pendingImportFiles = result.imported,
                        availableTargetFormats = targets,
                        selectedTargetFormat = defaultTarget,
                        extractArchiveSelected = allArchives && preferredTarget == null,
                        homeImageEditOptions = com.omniformat.app.domain.model.ImageEditOptions(),
                        homeEnableScannedPdfOcr = false,
                        customOutputName = "",
                        homeArchivePassword = "",
                        selectedQuality = QualityPreset.RECOMMENDED,
                        showConfigSheet = !useQuickShareOverlay,
                        showQuickShareSheet = useQuickShareOverlay,
                        cacheSizeText = cacheText,
                        bannerEvent = newBanner(skippedNotice) ?: it.bannerEvent
                    )
                }
            } catch (cancel: CancellationException) {
                if (homeImportToken.get() == token) {
                    _uiState.update { it.copy(isImporting = false) }
                }
                throw cancel
            }
        }
    }

    fun expandQuickShareToFullConfig() {
        _uiState.update { state ->
            if (!state.showQuickShareSheet) state
            else state.copy(showQuickShareSheet = false, showConfigSheet = true)
        }
    }

    /**
     * Hands externally shared staged files directly into a matching recipe's workspace
     * without re-reading expiring external URIs or deleting the transferred cache copies.
     */
    fun openPendingQuickShareInRecipe(recipe: ConversionRecipe) {
        val incoming = _uiState.value.pendingImportFiles
        if (incoming.isEmpty()) {
            openRecipe(recipe)
            return
        }
        _uiState.update {
            it.copy(
                showQuickShareSheet = false,
                showConfigSheet = false,
                pendingImportFiles = emptyList(),
                extractArchiveSelected = false,
                customOutputName = "",
                homeArchivePassword = "",
                homeImageEditOptions = com.omniformat.app.domain.model.ImageEditOptions(),
                homeEnableScannedPdfOcr = false
            )
        }
        openRecipe(recipe)
        val sessionId = workspaceSessionId.get()
        val spec = recipe.toolId.spec()
        viewModelScope.launch {
            mergeToolStagedBatch(
                sessionId = sessionId,
                spec = spec,
                result = com.omniformat.app.data.io.ImportBatchResult(incoming, emptyList()),
                allowAnyForArchivePack = spec.isArchivePackWorkspace
            )
        }
    }

    /**
     * Hands externally shared staged files straight into a compatible multi-step pipeline runner
     * without re-reading expiring external URIs. Cancels any in-flight share import and bumps
     * [pipelineSessionId] so late async staging cannot overwrite or reopen sheets.
     */
    fun applyQuickSharePipeline(pipeline: com.omniformat.app.domain.model.ConversionPipeline) {
        homeImportToken.incrementAndGet()
        homeImportJob?.cancel()
        pipelineSessionId.incrementAndGet()

        var pathsToClean: List<String> = emptyList()
        _uiState.update { state ->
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
                    homeImageEditOptions = com.omniformat.app.domain.model.ImageEditOptions(),
                    homeEnableScannedPdfOcr = false,
                    homeOcrScript = com.omniformat.app.domain.model.OcrScript.CHINESE,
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
                    homeImageEditOptions = com.omniformat.app.domain.model.ImageEditOptions(),
                    homeEnableScannedPdfOcr = false,
                    homeOcrScript = com.omniformat.app.domain.model.OcrScript.CHINESE,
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

    fun selectTab(tab: OmniTab) {
        _uiState.update { it.copy(selectedTab = tab) }
        if (tab == OmniTab.SETTINGS) {
            viewModelScope.launch { refreshCacheSize() }
        }
    }

    fun selectTargetFormat(format: FileFormat) {
        _uiState.update { it.copy(selectedTargetFormat = format, extractArchiveSelected = false) }
    }

    fun selectHomeExtractArchive(selected: Boolean) {
        _uiState.update { it.copy(extractArchiveSelected = selected) }
    }

    fun updateHomeCustomOutputName(name: String) {
        _uiState.update { it.copy(customOutputName = name) }
    }

    fun updateToolCustomOutputName(name: String) {
        _uiState.update { it.copy(toolCustomOutputName = name) }
    }

    fun updateHomeArchivePassword(password: String) {
        _uiState.update { it.copy(homeArchivePassword = password) }
    }

    fun updateToolArchivePassword(password: String) {
        _uiState.update { it.copy(toolArchivePassword = password) }
    }

    fun updateHomeImageEditOptions(
        transform: (com.omniformat.app.domain.model.ImageEditOptions) -> com.omniformat.app.domain.model.ImageEditOptions
    ) {
        _uiState.update { state ->
            val updated = transform(state.homeImageEditOptions)
            val allImages = state.pendingImportFiles.isNotEmpty() &&
                state.pendingImportFiles.all { it.format.category == MediaCategory.IMAGE }
            if (!allImages) return@update state.copy(homeImageEditOptions = updated)

            val baseTargets = FormatRouter.commonTargetsFor(
                sources = state.pendingImportFiles.map { it.format },
                allowSameImageFormat = updated.hasAnyTransform
            )
            val targets = (baseTargets + FormatRouter.fallbackArchiveTargetsFor(state.pendingImportFiles.map { it.format })).distinct()
            val justEnabledTransform = updated.hasAnyTransform && !state.homeImageEditOptions.hasAnyTransform
            val nextSelected = if (justEnabledTransform) {
                state.pendingImportFiles.firstOrNull()?.format?.takeIf { it in targets }
                    ?: state.selectedTargetFormat?.takeIf { it in targets }
                    ?: targets.firstOrNull()
            } else {
                state.selectedTargetFormat?.takeIf { it in targets } ?: targets.firstOrNull()
            }
            state.copy(
                homeImageEditOptions = updated,
                availableTargetFormats = targets,
                selectedTargetFormat = nextSelected
            )
        }
    }

    fun updateToolImageEditOptions(
        transform: (com.omniformat.app.domain.model.ImageEditOptions) -> com.omniformat.app.domain.model.ImageEditOptions
    ) {
        _uiState.update { state ->
            val toolId = state.activeToolWorkspace ?: return@update state
            val updated = transform(state.toolImageEditOptions)
            val allImages = state.toolStagedFiles.isNotEmpty() &&
                state.toolStagedFiles.all { it.format.category == MediaCategory.IMAGE }
            val targets = if (allImages && toolId == ToolWorkspaceId.CATEGORY_IMAGE) {
                FormatRouter.commonTargetsFor(
                    sources = state.toolStagedFiles.map { it.format },
                    allowSameImageFormat = updated.hasAnyTransform
                )
            } else {
                state.toolAvailableTargets
            }
            val justEnabledTransform = updated.hasAnyTransform && !state.toolImageEditOptions.hasAnyTransform
            val nextSelected = if (justEnabledTransform) {
                state.toolStagedFiles.firstOrNull()?.format?.takeIf { it in targets }
                    ?: state.toolSelectedTarget?.takeIf { it in targets }
                    ?: targets.firstOrNull()
            } else {
                state.toolSelectedTarget?.takeIf { it in targets } ?: targets.firstOrNull()
            }
            state.copy(
                toolImageEditOptions = updated,
                toolAvailableTargets = targets,
                toolSelectedTarget = nextSelected
            )
        }
    }

    fun selectToolStitchOrientation(orientation: com.omniformat.app.domain.model.StitchOrientation) {
        _uiState.update { it.copy(toolStitchOrientation = orientation) }
    }

    fun selectToolPdfSplitMode(byChunks: Boolean) {
        _uiState.update { state ->
            val nextTarget = if (byChunks) FileFormat.ZIP else FileFormat.PDF
            state.copy(
                toolPdfSplitByChunks = byChunks,
                toolSelectedTarget = nextTarget.takeIf { it in state.toolAvailableTargets } ?: state.toolSelectedTarget
            )
        }
    }

    fun updateToolPdfSplitRange(range: String) {
        _uiState.update { it.copy(toolPdfSplitRange = range) }
    }

    fun updateToolPdfSplitChunkSize(size: Int) {
        _uiState.update { it.copy(toolPdfSplitChunkSize = size.coerceAtLeast(1)) }
    }

    fun selectQuality(quality: QualityPreset) {
        _uiState.update { it.copy(selectedQuality = quality) }
    }

    fun selectToolVideoTargetHeight(height: Int) {
        _uiState.update { it.copy(toolVideoTargetHeight = height.coerceIn(360, 2160)) }
    }

    fun updateToolVideoTargetSizeMb(sizeMb: Float) {
        _uiState.update { it.copy(toolVideoTargetSizeMb = sizeMb.coerceIn(0f, 4096f)) }
    }

    fun selectToolVideoSubtitleBurnIn(burnIn: Boolean) {
        _uiState.update { it.copy(toolVideoSubtitleBurnIn = burnIn) }
    }

    fun toggleHomeScannedPdfOcr(enabled: Boolean) {
        _uiState.update { it.copy(homeEnableScannedPdfOcr = enabled) }
    }

    fun selectHomeOcrScript(script: com.omniformat.app.domain.model.OcrScript) {
        _uiState.update { it.copy(homeOcrScript = script) }
    }

    fun toggleToolScannedPdfOcr(enabled: Boolean) {
        _uiState.update { it.copy(toolEnableScannedPdfOcr = enabled) }
    }

    fun selectToolOcrScript(script: com.omniformat.app.domain.model.OcrScript) {
        _uiState.update { it.copy(toolOcrScript = script) }
    }

    fun dismissConfigSheet() {
        homeImportToken.incrementAndGet()
        homeImportJob?.cancel()
        val droppedPaths = _uiState.value.pendingImportFiles.mapNotNull { it.cachedPath }
        _uiState.update {
            it.copy(
                isImporting = false,
                showConfigSheet = false,
                showQuickShareSheet = false,
                pendingImportFiles = emptyList(),
                extractArchiveSelected = false,
                customOutputName = "",
                homeArchivePassword = "",
                homeImageEditOptions = com.omniformat.app.domain.model.ImageEditOptions(),
                homeEnableScannedPdfOcr = false,
                homeOcrScript = com.omniformat.app.domain.model.OcrScript.CHINESE
            )
        }
        if (droppedPaths.isNotEmpty()) {
            viewModelScope.launch {
                val activePaths = activeTaskSourcePaths()
                uriCacheRepository.deleteStaged(droppedPaths.filterNot { it in activePaths })
                refreshCacheSize()
            }
        }
    }

    fun toggleDynamicColor(enabled: Boolean) {
        userPreferencesRepository.setDynamicColorEnabled(enabled)
        if (enabled) {
            userPreferencesRepository.setDuotonePreset(null)
        }
        _uiState.update { it.applyDynamicColor(enabled) }
    }

    fun selectLiquidGlassLevel(level: LiquidGlassLevel) {
        userPreferencesRepository.setLiquidGlassLevel(level)
        _uiState.update { it.copy(liquidGlassLevel = level) }
    }

    fun selectAppLanguage(language: AppLanguage) {
        userPreferencesRepository.setAppLanguage(language)
        _uiState.update { it.copy(appLanguage = language) }
        val recipes = _uiState.value.recipes
        val s = stringsForLanguage(language)
        viewModelScope.launch(Dispatchers.IO) {
            OmniShortcutManager.syncDynamicShortcuts(appContext, s, recipes)
            com.omniformat.app.system.OmniQuickWidgetProvider.requestRefresh(appContext)
        }
    }

    fun selectThemeMode(mode: ThemeMode) {
        userPreferencesRepository.setThemeMode(mode)
        _uiState.update { it.copy(themeMode = mode) }
    }

    fun selectAccentPreset(preset: AccentPreset) {
        userPreferencesRepository.setAccentPreset(preset)
        userPreferencesRepository.setCustomAccentEnabled(false)
        userPreferencesRepository.setDynamicColorEnabled(false)
        userPreferencesRepository.setDuotonePreset(null)
        _uiState.update { it.applyAccentPreset(preset) }
    }

    fun selectColorStyle(style: com.omniformat.app.domain.model.ColorStyle) {
        userPreferencesRepository.setColorStyle(style)
        userPreferencesRepository.setDynamicColorEnabled(false)
        userPreferencesRepository.setDuotonePreset(null)
        _uiState.update { it.applyColorStyle(style) }
    }

    fun selectCustomAccentColor(argb: Long) {
        userPreferencesRepository.setCustomAccentArgb(argb)
        userPreferencesRepository.setCustomAccentEnabled(true)
        userPreferencesRepository.setDynamicColorEnabled(false)
        userPreferencesRepository.setDuotonePreset(null)
        _uiState.update { it.applyCustomAccentColor(argb) }
    }

    fun selectDuotonePreset(preset: DuotonePreset) {
        lateinit var updated: HomeUiState
        _uiState.update { it.applyDuotonePreset(preset).also { next -> updated = next } }
        userPreferencesRepository.setDuotonePreset(updated.duotonePreset)
        userPreferencesRepository.setDuotoneSwappedPresets(updated.duotoneSwappedPresets)
        userPreferencesRepository.setDynamicColorEnabled(false)
        userPreferencesRepository.setCustomAccentEnabled(false)
    }

    fun toggleDuotoneSwap() {
        val current = _uiState.value
        if (current.duotonePreset == null) return
        lateinit var updated: HomeUiState
        _uiState.update { it.applyDuotoneSwap().also { next -> updated = next } }
        userPreferencesRepository.setDuotoneSwappedPresets(updated.duotoneSwappedPresets)
    }

    fun switchToSingleColorTheme() {
        if (_uiState.value.duotonePreset == null) return
        userPreferencesRepository.setDuotonePreset(null)
        _uiState.update { it.applySwitchToSingleColorMode() }
    }

    fun switchToDuotoneTheme() {
        if (_uiState.value.duotonePreset != null) return
        lateinit var updated: HomeUiState
        _uiState.update { it.applySwitchToDuotoneMode().also { next -> updated = next } }
        userPreferencesRepository.setDuotonePreset(updated.duotonePreset)
        userPreferencesRepository.setDuotoneSwappedPresets(updated.duotoneSwappedPresets)
        userPreferencesRepository.setDynamicColorEnabled(false)
        userPreferencesRepository.setCustomAccentEnabled(false)
    }

    fun updateCornerRadius(radiusDp: Float) {
        userPreferencesRepository.setCornerRadiusDp(radiusDp)
        _uiState.update { it.copy(cornerRadiusDp = radiusDp) }
    }

    fun selectTileStyle(style: com.omniformat.app.domain.model.TileStyle) {
        userPreferencesRepository.setTileStyle(style)
        _uiState.update { it.copy(tileStyle = style) }
    }

    fun selectSliderStyle(style: com.omniformat.app.domain.model.SliderStyle) {
        userPreferencesRepository.setSliderStyle(style)
        _uiState.update { it.copy(sliderStyle = style) }
    }

    fun saveOutputSubfolder(rawFolder: String) {
        val saved = userPreferencesRepository.setOutputSubfolder(rawFolder)
        _uiState.update {
            it.copy(
                outputSubfolder = saved,
                bannerEvent = newBanner(strings().bannerOutputDirUpdated(saved))
            )
        }
    }

    fun clearCache() {
        viewModelScope.launch {
            WorkspaceThumbnailCache.clear()
            val pendingPaths = _uiState.value.pendingImportFiles.mapNotNull { it.cachedPath }
            val toolPaths = _uiState.value.toolStagedFiles.mapNotNull { it.cachedPath }
            val pipelinePaths = _uiState.value.pipelineStagedFiles.mapNotNull { it.cachedPath }
            val activePaths = activeTaskSourcePaths()
            val keepPaths = (activePaths + pendingPaths + toolPaths + pipelinePaths).toSet()
            val remainingText = uriCacheRepository.clearCache(keepPaths)
            val s = strings()
            _uiState.update {
                it.copy(
                    cacheSizeText = remainingText,
                    bannerEvent = newBanner(
                        if (keepPaths.isEmpty()) s.bannerCacheCleared else s.bannerCacheClearedActive
                    )
                )
            }
        }
    }

    fun clearBannerMessage() {
        _uiState.update { it.copy(bannerEvent = null) }
    }

    fun showBannerMessage(message: String) {
        _uiState.update { it.copy(bannerEvent = newBanner(message)) }
    }

    fun cancelActiveTask(task: ConversionTask) {
        viewModelScope.launch {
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
                // Re-enqueue remaining queued siblings if an in-flight batch worker had to be stopped.
                if (previous.status == TaskStatus.CONVERTING && siblingActive.isNotEmpty()) {
                    val newJobId = UUID.randomUUID().toString()
                    siblingActive.forEach { sibling ->
                        taskRepository.update(sibling.id) { it.copy(jobId = newJobId, progress = 0f) }
                    }
                    workScheduler.enqueue(newJobId)
                }
            }
            _uiState.update { it.copy(bannerEvent = newBanner(s.bannerTaskCancelled(previous.sourceName))) }
        }
    }

    fun deleteHistoryTask(taskId: String) {
        viewModelScope.launch {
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
                com.omniformat.app.system.OmniQuickWidgetProvider.clearLatestTaskSummary(appContext)
            } else {
                val shortOut = latestCompleted.outputDisplayPath.trimEnd('/').substringAfterLast('/')
                    .ifBlank { latestCompleted.sourceName }
                com.omniformat.app.system.OmniQuickWidgetProvider.recordLatestTaskSummary(
                    appContext,
                    "✓ $shortOut"
                )
            }
        }
    }

    /** A3 One-tap retry for a failed task using its retained staged source copy. */
    fun retryFailedTask(task: ConversionTask) {
        if (task.status != TaskStatus.FAILED) return
        viewModelScope.launch {
            val s = strings()
            val needsPassword = task.pdfAction == com.omniformat.app.domain.model.PdfTaskAction.ENCRYPT_PDF ||
                task.pdfAction == com.omniformat.app.domain.model.PdfTaskAction.UNLOCK_PDF
            if (needsPassword) {
                _uiState.update { it.copy(bannerEvent = newBanner(s.mediaExtras.taskRetryNeedsPassword)) }
                return@launch
            }
            val filesReady = withContext(Dispatchers.IO) {
                task.sourcePaths.isNotEmpty() &&
                    task.sourcePaths.all { path -> java.io.File(path).let { it.exists() && it.length() > 0L } } &&
                    (task.pdfSignImagePath.isBlank() || java.io.File(task.pdfSignImagePath).exists())
            }
            if (!filesReady) {
                _uiState.update { it.copy(bannerEvent = newBanner(s.mediaExtras.taskRetrySourceMissing)) }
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
            _uiState.update { it.copy(bannerEvent = newBanner(s.mediaExtras.taskRetryStarted)) }
        }
    }

    /** A1 Seamless output handoff: re-stage a completed task's output into General Format Conversion. */
    fun continueTaskToGeneralConvert(task: ConversionTask) {
        val uriStr = task.outputUriString
        if (uriStr.isNullOrBlank()) {
            showBannerMessage(strings().mediaExtras.taskContinueFileMissing)
            return
        }
        viewModelScope.launch {
            val uri = Uri.parse(uriStr)
            val readable = withContext(Dispatchers.IO) {
                runCatching { appContext.contentResolver.openInputStream(uri)?.use { true } ?: false }.getOrDefault(false)
            }
            if (!readable) {
                showBannerMessage(strings().mediaExtras.taskContinueFileMissing)
                return@launch
            }
            importUris(listOf(uri), fromExternalShare = true)
        }
    }

    /** A1 Seamless output handoff: open target specialized workspace with the completed output pre-staged. */
    fun continueTaskToWorkspace(task: ConversionTask, toolId: ToolWorkspaceId) {
        val uriStr = task.outputUriString
        if (uriStr.isNullOrBlank()) {
            showBannerMessage(strings().mediaExtras.taskContinueFileMissing)
            return
        }
        viewModelScope.launch {
            val uri = Uri.parse(uriStr)
            val readable = withContext(Dispatchers.IO) {
                runCatching { appContext.contentResolver.openInputStream(uri)?.use { true } ?: false }.getOrDefault(false)
            }
            if (!readable) {
                showBannerMessage(strings().mediaExtras.taskContinueFileMissing)
                return@launch
            }
            openToolWorkspace(toolId)
            appendToolUris(listOf(uri))
        }
    }

    /** A1 Seamless output handoff: safely probe & stage a completed output into a compatible pipeline runner. */
    fun continueTaskToPipeline(
        task: ConversionTask,
        pipeline: com.omniformat.app.domain.model.ConversionPipeline
    ) {
        val uriStr = task.outputUriString
        if (uriStr.isNullOrBlank()) {
            showBannerMessage(strings().mediaExtras.taskContinueFileMissing)
            return
        }
        val sessionId = pipelineSessionId.incrementAndGet()
        viewModelScope.launch {
            val uri = Uri.parse(uriStr)
            val readable = withContext(Dispatchers.IO) {
                try {
                    appContext.contentResolver.openInputStream(uri)?.use { true } ?: false
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Throwable) {
                    false
                }
            }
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

            homeImportToken.incrementAndGet()
            homeImportJob?.cancel()

            var pathsToClean: List<String> = emptyList()
            var committed = false
            _uiState.update { state ->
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
        viewModelScope.launch {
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
                    com.omniformat.app.system.OmniQuickWidgetProvider.recordLatestTaskSummary(
                        appContext,
                        "✓ ${renamed.finalFileName}"
                    )
                }
                _uiState.update {
                    it.copy(bannerEvent = newBanner(strings().bannerRenamed(renamed.finalFileName)))
                }
            }.onFailure { err ->
                _uiState.update {
                    val s = strings()
                    it.copy(bannerEvent = newBanner(s.bannerRenameFailed(err.message ?: s.unknownErrorLabel)))
                }
            }
        }
    }

    fun clearHistoryRecords() {
        if (_uiState.value.recentTasks.isEmpty()) return
        viewModelScope.launch {
            val failedPaths = taskRepository.tasks.value
                .filter { it.status == TaskStatus.FAILED }
                .flatMap { t -> t.sourcePaths + listOfNotNull(t.pdfSignImagePath.takeIf { it.isNotBlank() }) }
            taskRepository.clearFinished()
            if (failedPaths.isNotEmpty()) {
                deleteUnreferencedStaged(failedPaths)
            }
            com.omniformat.app.system.OmniQuickWidgetProvider.clearLatestTaskSummary(appContext)
            _uiState.update {
                it.copy(bannerEvent = newBanner(strings().bannerHistoryCleared))
            }
        }
    }

    fun deleteHistoryTasks(ids: Set<String>) {
        if (ids.isEmpty()) return
        viewModelScope.launch {
            val failedPaths = taskRepository.tasks.value
                .filter { it.status == TaskStatus.FAILED && it.id in ids }
                .flatMap { t -> t.sourcePaths + listOfNotNull(t.pdfSignImagePath.takeIf { it.isNotBlank() }) }
            taskRepository.deleteFinishedByIds(ids)
            if (failedPaths.isNotEmpty()) {
                deleteUnreferencedStaged(failedPaths)
            }
            val remaining = taskRepository.tasks.value.any { !it.status.isActive }
            if (!remaining) {
                com.omniformat.app.system.OmniQuickWidgetProvider.clearLatestTaskSummary(appContext)
            }
        }
    }

    private fun HomeUiState.resetToolWorkspace(
        toolId: ToolWorkspaceId? = null,
        targets: List<FileFormat> = emptyList(),
        defaultTarget: FileFormat? = null
    ): HomeUiState = copy(
        activeToolWorkspace = toolId,
        toolStagedFiles = emptyList(),
        toolAvailableTargets = targets,
        toolSelectedTarget = defaultTarget,
        toolCustomOutputName = "",
        toolArchivePassword = "",
        toolSelectedQuality = QualityPreset.RECOMMENDED,
        toolImageEditOptions = if (toolId == ToolWorkspaceId.WORKFLOW_STRIP_EXIF) {
            com.omniformat.app.domain.model.ImageEditOptions(stripExif = true)
        } else {
            com.omniformat.app.domain.model.ImageEditOptions()
        },
        toolStitchOrientation = com.omniformat.app.domain.model.StitchOrientation.VERTICAL,
        toolPdfPageCount = null,
        toolPdfSplitByChunks = false,
        toolPdfSplitRange = "",
        toolPdfSplitChunkSize = 1,
        toolPdfPagePlan = emptyList(),
        toolPdfUnlockMode = false,
        toolPdfWatermarkOptions = com.omniformat.app.domain.model.PdfWatermarkOptions(
            text = strings().track1.pdfWatermarkDefaultText
        ),
        toolVideoTargetHeight = 720,
        toolVideoTargetSizeMb = 0f,
        toolVideoSubtitleBurnIn = false,
        toolMediaDurationMs = 0L,
        toolMediaTrimStartMs = 0L,
        toolMediaTrimEndMs = 0L,
        toolMediaTrimAccurate = false,
        toolAnimatedFps = 12,
        toolAnimatedMaxWidth = 480,
        toolMediaSpeed = 1.0f,
        toolMediaVolumePercent = 100,
        toolAudioFadeInSec = 0f,
        toolAudioFadeOutSec = 0f,
        toolAudioNormalizeLoudness = false,
        toolAudioDenoise = false,
        toolVideoRotation = com.omniformat.app.domain.model.VideoRotationOption.NONE,
        toolVideoCropAspect = com.omniformat.app.domain.model.VideoCropAspect.NONE,
        toolPdfPageNumberFormat = com.omniformat.app.domain.model.PdfPageNumberFormat.PAGE_OF_TOTAL,
        toolPdfPageNumberPosition = com.omniformat.app.domain.model.PdfPageNumberPosition.BOTTOM_CENTER,
        toolPdfPageNumberFontSize = 11f,
        toolPdfPageNumberMarginPt = 24f,
        toolPdfPageNumberSkipFirst = false,
        toolImageGridMode = com.omniformat.app.domain.model.ImageGridMode.GRID_3X3,
        toolEnableScannedPdfOcr = false,
        toolOcrScript = com.omniformat.app.domain.model.OcrScript.CHINESE,
        toolScanEnhanceMode = com.omniformat.app.domain.model.ScanEnhanceMode.BW_DOCUMENT,
        toolScanContrastBoost = 1.0f,
        toolScanPerspectiveQuad = com.omniformat.app.domain.model.PerspectiveQuad.FULL,
        toolA4LayoutMode = com.omniformat.app.domain.model.A4LayoutMode.INVOICE_2UP,
        toolA4MarginPreset = com.omniformat.app.domain.model.A4MarginPreset.STANDARD,
        toolA4ShowCutLines = true,
        toolA4WatermarkText = "",
        toolPdfSignImagePath = if (toolId == ToolWorkspaceId.WORKFLOW_PDF_SIGN) {
            savedSignatures.firstOrNull()?.path.orEmpty()
        } else {
            ""
        },
        toolPdfSignPageIndex = 0,
        toolPdfSignPageScope = com.omniformat.app.domain.model.PdfSignPageScope.CURRENT_PAGE,
        toolPdfSignDateFormat = com.omniformat.app.domain.model.PdfSignDateFormat.NONE,
        toolPdfSignCenterXRatio = 0.72f,
        toolPdfSignCenterYRatio = 0.82f,
        toolPdfSignWidthRatio = 0.28f,
        toolRedactionStyle = com.omniformat.app.domain.model.RedactionStyle.MOSAIC,
        toolRedactionToolMode = com.omniformat.app.domain.model.RedactionToolMode.RECTANGLE,
        toolRedactionBrushWidth = 0.050f,
        toolRedactionOps = emptyList(),
        toolRedactionPageIndex = 0,
        toolPrivacyReports = emptyList(),
        toolPrivacyInspecting = false,
        toolArchiveEntries = emptyList(),
        toolArchiveSelectedPaths = emptySet(),
        toolArchiveBrowserLoading = false,
        toolArchiveBrowserError = null,
        toolArchivePreview = null,
        toolArchivePreviewLoading = false,
        isToolImporting = false
    )

    fun openToolWorkspace(toolId: ToolWorkspaceId) {
        workspaceSessionId.incrementAndGet()
        activeToolImportCount.set(0)
        val spec = toolId.spec()
        val oldToolPaths = _uiState.value.toolStagedFiles.mapNotNull { it.cachedPath } +
            listOfNotNull(_uiState.value.toolPdfSignImagePath.takeIf { it.isNotBlank() })
        val targets = spec.resolveTargets(emptyList())
        val defaultTarget = spec.defaultTarget?.takeIf { t -> t in targets } ?: targets.firstOrNull()
        _uiState.update {
            it.resetToolWorkspace(toolId = toolId, targets = targets, defaultTarget = defaultTarget)
                .copy(selectedTab = OmniTab.TOOLS)
        }
        deleteUnreferencedStaged(oldToolPaths)
    }

    fun openRecipe(recipe: ConversionRecipe) {
        workspaceSessionId.incrementAndGet()
        activeToolImportCount.set(0)
        val spec = recipe.toolId.spec()
        val oldToolPaths = _uiState.value.toolStagedFiles.mapNotNull { it.cachedPath } +
            listOfNotNull(_uiState.value.toolPdfSignImagePath.takeIf { it.isNotBlank() })
        val targets = spec.resolveTargets(
            stagedFiles = emptyList(),
            allowSameImageFormat = recipe.imageEditOptions.hasAnyTransform
        )
        val resolvedTarget = recipe.targetFormat.takeIf { it in targets }
            ?: spec.defaultTarget?.takeIf { it in targets }
            ?: targets.firstOrNull()
        val wmDefault = strings().track1.pdfWatermarkDefaultText
        val splitByChunks = if (recipe.toolId == ToolWorkspaceId.WORKFLOW_PDF_SPLIT) {
            recipe.pdfSplitByChunks || resolvedTarget == FileFormat.ZIP
        } else {
            false
        }
        _uiState.update { state ->
            state.resetToolWorkspace(
                toolId = recipe.toolId,
                targets = targets,
                defaultTarget = resolvedTarget
            ).copy(
                selectedTab = OmniTab.TOOLS,
                toolSelectedQuality = recipe.quality,
                toolImageEditOptions = recipe.imageEditOptions,
                toolOcrScript = recipe.ocrScript,
                toolVideoTargetHeight = recipe.videoTargetHeight,
                toolVideoTargetSizeMb = recipe.videoTargetSizeMb,
                toolPdfSplitByChunks = splitByChunks,
                toolPdfSplitChunkSize = recipe.pdfSplitChunkSize.coerceIn(1, 500),
                toolPdfSplitRange = recipe.pdfSplitRange,
                toolStitchOrientation = recipe.stitchOrientation,
                toolVideoSubtitleBurnIn = recipe.videoSubtitleBurnIn,
                toolMediaTrimAccurate = recipe.mediaTrimAccurate,
                toolEnableScannedPdfOcr = recipe.enableScannedPdfOcr,
                toolPdfUnlockMode = recipe.pdfUnlockMode,
                toolScanEnhanceMode = recipe.scanEnhanceMode,
                toolScanContrastBoost = recipe.scanContrastBoost,
                toolA4LayoutMode = recipe.a4LayoutMode,
                toolA4MarginPreset = recipe.a4MarginPreset,
                toolA4ShowCutLines = recipe.a4ShowCutLines,
                toolA4WatermarkText = recipe.a4WatermarkText,
                toolPdfSignPageScope = recipe.pdfSignPageScope,
                toolPdfSignDateFormat = recipe.pdfSignDateFormat,
                toolPdfSignWidthRatio = recipe.pdfSignWidthRatio,
                toolPdfWatermarkOptions = com.omniformat.app.domain.model.PdfWatermarkOptions(
                    text = recipe.pdfWatermarkText.ifBlank { wmDefault },
                    opacity = recipe.pdfWatermarkOpacity,
                    angleDegrees = recipe.pdfWatermarkAngle,
                    fontSizeSp = recipe.pdfWatermarkFontSize,
                    tiled = recipe.pdfWatermarkTiled,
                    colorArgb = recipe.pdfWatermarkColorArgb
                ),
                toolAnimatedFps = recipe.animatedFps.coerceIn(5, 24),
                toolAnimatedMaxWidth = recipe.animatedMaxWidth.coerceIn(240, 1080),
                toolMediaSpeed = recipe.mediaSpeed.coerceIn(0.5f, 2.0f),
                toolMediaVolumePercent = recipe.mediaVolumePercent.coerceIn(0, 200),
                toolAudioFadeInSec = recipe.audioFadeInSec.coerceIn(0f, 5f),
                toolAudioFadeOutSec = recipe.audioFadeOutSec.coerceIn(0f, 5f),
                toolAudioNormalizeLoudness = recipe.audioNormalizeLoudness,
                toolAudioDenoise = recipe.audioDenoise,
                toolVideoRotation = recipe.videoRotation,
                toolVideoCropAspect = recipe.videoCropAspect,
                toolPdfPageNumberFormat = recipe.pdfPageNumberFormat,
                toolPdfPageNumberPosition = recipe.pdfPageNumberPosition,
                toolPdfPageNumberFontSize = recipe.pdfPageNumberFontSize.coerceIn(8f, 20f),
                toolPdfPageNumberMarginPt = recipe.pdfPageNumberMarginPt.coerceIn(12f, 48f),
                toolPdfPageNumberSkipFirst = recipe.pdfPageNumberSkipFirst,
                toolImageGridMode = recipe.imageGridMode
            )
        }
        deleteUnreferencedStaged(oldToolPaths)
    }

    fun openRecipeById(recipeId: String) {
        viewModelScope.launch {
            val found = recipeRepository.findByIdAwait(recipeId)
                ?: _uiState.value.recipes.firstOrNull { it.id == recipeId }
                ?: return@launch
            openRecipe(found)
        }
    }

    fun saveCurrentWorkspaceAsRecipe(rawName: String) {
        val state = _uiState.value
        val toolId = state.activeToolWorkspace ?: return
        val target = state.toolSelectedTarget ?: toolId.spec().defaultTarget ?: return
        val cleanName = rawName.trim().take(28)
        if (cleanName.isEmpty()) return
        val recipe = ConversionRecipe(
            id = "custom_${UUID.randomUUID().toString().take(8)}",
            name = cleanName,
            builtInKey = null,
            toolId = toolId,
            targetFormat = target,
            quality = state.toolSelectedQuality,
            imageEditOptions = state.toolImageEditOptions,
            ocrScript = state.toolOcrScript,
            videoTargetHeight = state.toolVideoTargetHeight,
            videoTargetSizeMb = state.toolVideoTargetSizeMb,
            pdfWatermarkText = state.toolPdfWatermarkOptions.text,
            pdfWatermarkOpacity = state.toolPdfWatermarkOptions.opacity,
            pdfWatermarkAngle = state.toolPdfWatermarkOptions.angleDegrees,
            pdfWatermarkFontSize = state.toolPdfWatermarkOptions.fontSizeSp,
            pdfWatermarkTiled = state.toolPdfWatermarkOptions.tiled,
            pdfWatermarkColorArgb = state.toolPdfWatermarkOptions.colorArgb,
            animatedFps = state.toolAnimatedFps,
            animatedMaxWidth = state.toolAnimatedMaxWidth,
            mediaSpeed = state.toolMediaSpeed,
            mediaVolumePercent = state.toolMediaVolumePercent,
            audioFadeInSec = state.toolAudioFadeInSec,
            audioFadeOutSec = state.toolAudioFadeOutSec,
            audioNormalizeLoudness = state.toolAudioNormalizeLoudness,
            audioDenoise = state.toolAudioDenoise,
            videoRotation = state.toolVideoRotation,
            videoCropAspect = state.toolVideoCropAspect,
            pdfPageNumberFormat = state.toolPdfPageNumberFormat,
            pdfPageNumberPosition = state.toolPdfPageNumberPosition,
            pdfPageNumberFontSize = state.toolPdfPageNumberFontSize,
            pdfPageNumberMarginPt = state.toolPdfPageNumberMarginPt,
            pdfPageNumberSkipFirst = state.toolPdfPageNumberSkipFirst,
            imageGridMode = state.toolImageGridMode,
            pdfSplitByChunks = state.toolPdfSplitByChunks,
            pdfSplitChunkSize = state.toolPdfSplitChunkSize,
            pdfSplitRange = state.toolPdfSplitRange,
            stitchOrientation = state.toolStitchOrientation,
            videoSubtitleBurnIn = state.toolVideoSubtitleBurnIn,
            mediaTrimAccurate = state.toolMediaTrimAccurate,
            enableScannedPdfOcr = state.toolEnableScannedPdfOcr,
            pdfUnlockMode = state.toolPdfUnlockMode,
            scanEnhanceMode = state.toolScanEnhanceMode,
            scanContrastBoost = state.toolScanContrastBoost,
            a4LayoutMode = state.toolA4LayoutMode,
            a4MarginPreset = state.toolA4MarginPreset,
            a4ShowCutLines = state.toolA4ShowCutLines,
            a4WatermarkText = state.toolA4WatermarkText,
            pdfSignPageScope = state.toolPdfSignPageScope,
            pdfSignDateFormat = state.toolPdfSignDateFormat,
            pdfSignWidthRatio = state.toolPdfSignWidthRatio
        )
        viewModelScope.launch {
            recipeRepository.saveCustomRecipe(recipe)
            _uiState.update {
                it.copy(bannerEvent = newBanner(strings().track2.recipesSavedBanner(cleanName)))
            }
        }
    }

    fun deleteCustomRecipe(recipeId: String) {
        val target = _uiState.value.recipes.firstOrNull { it.id == recipeId && !it.isBuiltIn } ?: return
        val deletedMsg = strings().track2.recipesDeletedBanner(target.name)
        viewModelScope.launch {
            recipeRepository.deleteCustomRecipe(recipeId)
            withContext(Dispatchers.IO) {
                OmniShortcutManager.disableRecipeShortcut(appContext, recipeId, deletedMsg)
            }
            _uiState.update {
                it.copy(bannerEvent = newBanner(deletedMsg))
            }
        }
    }

    fun closeToolWorkspace() {
        workspaceSessionId.incrementAndGet()
        activeToolImportCount.set(0)
        val dropped = _uiState.value.toolStagedFiles.mapNotNull { it.cachedPath } +
            listOfNotNull(_uiState.value.toolPdfSignImagePath.takeIf { it.isNotBlank() })
        WorkspaceThumbnailCache.evict(dropped)
        com.omniformat.app.ui.components.RouteBPreviewCache.clear()
        com.omniformat.app.ui.components.RouteCPreviewCache.clear()
        archiveProbeJob?.cancel()
        archivePreviewJob?.cancel()
        metadataInspectJob?.cancel()
        _uiState.update { it.resetToolWorkspace() }
        deleteUnreferencedStaged(dropped)
    }

    fun appendToolUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val toolId = _uiState.value.activeToolWorkspace ?: return
        val spec = toolId.spec()
        val sessionId = workspaceSessionId.get()

        viewModelScope.launch {
            activeToolImportCount.incrementAndGet()
            _uiState.update { if (workspaceSessionId.get() == sessionId) it.copy(isToolImporting = true) else it }
            try {
                val result = uriCacheRepository.stageUris(uris)
                mergeToolStagedBatch(sessionId, spec, result, allowAnyForArchivePack = false)
            } finally {
                val remaining = activeToolImportCount.decrementAndGet().coerceAtLeast(0)
                if (remaining == 0 && workspaceSessionId.get() == sessionId) {
                    _uiState.update { it.copy(isToolImporting = false) }
                }
            }
        }
    }

    fun appendToolFolder(treeUri: Uri) {
        val toolId = _uiState.value.activeToolWorkspace ?: return
        val spec = toolId.spec()
        if (!spec.isArchivePackWorkspace) return
        val sessionId = workspaceSessionId.get()

        viewModelScope.launch {
            activeToolImportCount.incrementAndGet()
            _uiState.update { if (workspaceSessionId.get() == sessionId) it.copy(isToolImporting = true) else it }
            try {
                val result = uriCacheRepository.stageFolderTree(treeUri)
                mergeToolStagedBatch(sessionId, spec, result, allowAnyForArchivePack = true)
            } finally {
                val remaining = activeToolImportCount.decrementAndGet().coerceAtLeast(0)
                if (remaining == 0 && workspaceSessionId.get() == sessionId) {
                    _uiState.update { it.copy(isToolImporting = false) }
                }
            }
        }
    }

    private suspend fun mergeToolStagedBatch(
        sessionId: Long,
        spec: com.omniformat.app.domain.model.ToolWorkspaceSpec,
        result: com.omniformat.app.data.io.ImportBatchResult,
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
            val names = (result.unsupportedNames + rejected.map { it.displayName })
                .ifEmpty { listOf(s.emptyFolderLabel) }
                .joinToString(", ")
            val cacheText = uriCacheRepository.getCacheSizeText()
            if (workspaceSessionId.get() != sessionId) return
            _uiState.update {
                it.copy(
                    cacheSizeText = cacheText,
                    bannerEvent = newBanner(s.bannerUnsupported(names))
                )
            }
            return
        }

        deleteUnreferencedStaged(rejected.mapNotNull { it.cachedPath })

        val needsPdfProbe = (spec.id == ToolWorkspaceId.WORKFLOW_PDF_SPLIT && _uiState.value.toolPdfPageCount == null) ||
            spec.id == ToolWorkspaceId.WORKFLOW_PDF_ORGANIZE ||
            spec.id == ToolWorkspaceId.WORKFLOW_PDF_SIGN ||
            (spec.id == ToolWorkspaceId.WORKFLOW_PRIVACY_REDACT && accepted.firstOrNull()?.format == FileFormat.PDF)
        val probedPages = if (needsPdfProbe) {
            val probeSource = if (spec.id == ToolWorkspaceId.WORKFLOW_PDF_ORGANIZE ||
                spec.id == ToolWorkspaceId.WORKFLOW_PDF_SIGN ||
                spec.id == ToolWorkspaceId.WORKFLOW_PRIVACY_REDACT
            ) {
                accepted.first()
            } else {
                _uiState.value.toolStagedFiles.firstOrNull() ?: accepted.first()
            }
            probeSource.cachedPath?.let { path ->
                runCatching { pdfToolbox.probePageCount(java.io.File(path)) }.getOrNull()
            }
        } else null

        val probedDurationMs = if (spec.id == ToolWorkspaceId.WORKFLOW_MEDIA_TRIM) {
            val probeSource = accepted.first()
            probeSource.cachedPath?.let { path ->
                runCatching { videoToolbox.probeMediaDurationMs(java.io.File(path)) }.getOrNull()
            }
        } else null

        if (workspaceSessionId.get() != sessionId) {
            deleteUnreferencedStaged(accepted.mapNotNull { it.cachedPath })
            return
        }

        val cacheText = uriCacheRepository.getCacheSizeText()
        val skippedNotice = if (rejectedCount > 0) strings().bannerSkipped(rejectedCount) else null
        var rejectedIncompatible = false
        var discardedSession = false

        _uiState.update { state ->
            if (workspaceSessionId.get() != sessionId || state.activeToolWorkspace != spec.id) {
                discardedSession = true
                return@update state
            }
            val combined = if (spec.isPdfOrganizeWorkspace ||
                spec.isMediaTrimWorkspace ||
                spec.isPdfSignWorkspace ||
                spec.isPrivacyRedactWorkspace
            ) {
                listOf(accepted.first())
            } else {
                state.toolStagedFiles + accepted
            }
            val newTargets = spec.resolveTargets(
                stagedFiles = combined,
                allowSameImageFormat = state.toolImageEditOptions.hasAnyTransform
            )
            if (newTargets.isEmpty()) {
                rejectedIncompatible = true
                return@update state.copy(
                    cacheSizeText = cacheText,
                    bannerEvent = newBanner(strings().bannerIncompatibleBatch)
                )
            }
            val resolvedSelected = if (spec.isPrivacyRedactWorkspace || spec.isMetadataScrubWorkspace) {
                newTargets.firstOrNull()
            } else {
                state.toolSelectedTarget?.takeIf { it in newTargets }
                    ?: spec.defaultTarget?.takeIf { it in newTargets }
                    ?: newTargets.firstOrNull()
            }
            val nextPagePlan = if (spec.isPdfOrganizeWorkspace && probedPages != null && probedPages > 0) {
                List(probedPages) { idx ->
                    com.omniformat.app.domain.model.PdfPagePlanItem(originalPageIndex = idx, rotationDegrees = 0)
                }
            } else {
                state.toolPdfPagePlan
            }
            val nextDur = probedDurationMs?.takeIf { it > 0L } ?: state.toolMediaDurationMs
            val nextEnd = if (probedDurationMs != null && probedDurationMs > 0L) probedDurationMs else state.toolMediaTrimEndMs
            val nextStart = if (probedDurationMs != null && probedDurationMs > 0L) 0L else state.toolMediaTrimStartMs
            state.copy(
                toolStagedFiles = combined,
                toolAvailableTargets = newTargets,
                toolSelectedTarget = resolvedSelected,
                toolPdfPageCount = probedPages ?: if (spec.isPrivacyRedactWorkspace) 1 else state.toolPdfPageCount,
                toolPdfSplitRange = if (probedPages != null && state.toolPdfSplitRange.isBlank()) "1-$probedPages" else state.toolPdfSplitRange,
                toolPdfPagePlan = nextPagePlan,
                toolPdfSignPageIndex = if (spec.isPdfSignWorkspace && probedPages != null) 0 else state.toolPdfSignPageIndex,
                toolRedactionOps = if (spec.isPrivacyRedactWorkspace) emptyList() else state.toolRedactionOps,
                toolRedactionPageIndex = if (spec.isPrivacyRedactWorkspace) 0 else state.toolRedactionPageIndex,
                toolArchiveEntries = if (spec.isArchiveExtractWorkspace && combined.size != 1) emptyList() else state.toolArchiveEntries,
                toolArchiveSelectedPaths = if (spec.isArchiveExtractWorkspace && combined.size != 1) emptySet() else state.toolArchiveSelectedPaths,
                toolArchiveBrowserError = if (spec.isArchiveExtractWorkspace && combined.size != 1) null else state.toolArchiveBrowserError,
                toolArchivePreview = if (spec.isArchiveExtractWorkspace) null else state.toolArchivePreview,
                toolMediaDurationMs = nextDur,
                toolMediaTrimStartMs = nextStart,
                toolMediaTrimEndMs = nextEnd,
                cacheSizeText = cacheText,
                bannerEvent = newBanner(skippedNotice) ?: state.bannerEvent
            )
        }

        if (rejectedIncompatible || discardedSession) {
            deleteUnreferencedStaged(accepted.mapNotNull { it.cachedPath })
        } else if (spec.isArchiveExtractWorkspace && _uiState.value.toolStagedFiles.size == 1) {
            refreshToolArchiveEntries()
        } else if (spec.isMetadataScrubWorkspace) {
            inspectStagedPrivacyMetadata()
        }
    }

    fun removeToolStagedFile(fileId: String) {
        val state = _uiState.value
        val toolId = state.activeToolWorkspace ?: return
        val targetItem = state.toolStagedFiles.firstOrNull { it.id == fileId } ?: return
        val wasFirstPdf = (toolId == ToolWorkspaceId.WORKFLOW_PDF_SPLIT ||
            toolId == ToolWorkspaceId.WORKFLOW_PDF_ORGANIZE ||
            toolId == ToolWorkspaceId.WORKFLOW_PDF_SIGN) &&
            state.toolStagedFiles.firstOrNull()?.id == fileId
        val remaining = state.toolStagedFiles.filterNot { it.id == fileId }
        val spec = toolId.spec()
        val newTargets = spec.resolveTargets(
            stagedFiles = remaining,
            allowSameImageFormat = state.toolImageEditOptions.hasAnyTransform
        )
        val resolvedSelected = state.toolSelectedTarget?.takeIf { it in newTargets }
            ?: spec.defaultTarget?.takeIf { it in newTargets }
            ?: newTargets.firstOrNull()

        targetItem.cachedPath?.let { WorkspaceThumbnailCache.evict(listOf(it)) }
        val resetPdfMeta = remaining.isEmpty() || wasFirstPdf
        val resetTrimMeta = toolId == ToolWorkspaceId.WORKFLOW_MEDIA_TRIM && remaining.isEmpty()
        val resetScanQuad = toolId == ToolWorkspaceId.WORKFLOW_DOC_SCAN_ENHANCE &&
            (remaining.isEmpty() || state.toolStagedFiles.firstOrNull()?.id == fileId)
        _uiState.update {
            it.copy(
                toolStagedFiles = remaining,
                toolAvailableTargets = newTargets,
                toolSelectedTarget = resolvedSelected,
                toolPdfPageCount = if (resetPdfMeta) null else it.toolPdfPageCount,
                toolPdfSplitRange = if (resetPdfMeta) "" else it.toolPdfSplitRange,
                toolPdfPagePlan = if (resetPdfMeta) emptyList() else it.toolPdfPagePlan,
                toolMediaDurationMs = if (resetTrimMeta) 0L else it.toolMediaDurationMs,
                toolMediaTrimStartMs = if (resetTrimMeta) 0L else it.toolMediaTrimStartMs,
                toolMediaTrimEndMs = if (resetTrimMeta) 0L else it.toolMediaTrimEndMs,
                toolScanPerspectiveQuad = if (resetScanQuad) {
                    com.omniformat.app.domain.model.PerspectiveQuad.FULL
                } else {
                    it.toolScanPerspectiveQuad
                },
                toolRedactionOps = if (toolId == ToolWorkspaceId.WORKFLOW_PRIVACY_REDACT) emptyList() else it.toolRedactionOps,
                toolRedactionPageIndex = if (toolId == ToolWorkspaceId.WORKFLOW_PRIVACY_REDACT) 0 else it.toolRedactionPageIndex,
                toolPrivacyReports = if (toolId == ToolWorkspaceId.WORKFLOW_STRIP_EXIF) it.toolPrivacyReports.filterNot { r -> r.fileId == fileId } else it.toolPrivacyReports,
                toolArchiveEntries = if (toolId == ToolWorkspaceId.WORKFLOW_EXTRACT_ARCHIVE) emptyList() else it.toolArchiveEntries,
                toolArchiveSelectedPaths = if (toolId == ToolWorkspaceId.WORKFLOW_EXTRACT_ARCHIVE) emptySet() else it.toolArchiveSelectedPaths,
                toolArchiveBrowserError = if (toolId == ToolWorkspaceId.WORKFLOW_EXTRACT_ARCHIVE) null else it.toolArchiveBrowserError,
                toolArchivePreview = if (toolId == ToolWorkspaceId.WORKFLOW_EXTRACT_ARCHIVE) null else it.toolArchivePreview
            )
        }
        deleteUnreferencedStaged(listOfNotNull(targetItem.cachedPath))
        if (toolId == ToolWorkspaceId.WORKFLOW_EXTRACT_ARCHIVE && remaining.size == 1) {
            refreshToolArchiveEntries()
        }
        if (wasFirstPdf && remaining.isNotEmpty()) {
            val sessionId = workspaceSessionId.get()
            val nextFirst = remaining.first()
            nextFirst.cachedPath?.let { path ->
                viewModelScope.launch {
                    val pages = runCatching { pdfToolbox.probePageCount(java.io.File(path)) }.getOrNull()
                    if (pages != null && workspaceSessionId.get() == sessionId) {
                        _uiState.update { st ->
                            if (st.toolStagedFiles.firstOrNull()?.id == nextFirst.id) {
                                st.copy(toolPdfPageCount = pages, toolPdfSplitRange = "1-$pages")
                            } else st
                        }
                    }
                }
            }
        }
    }

    fun moveToolStagedFile(fromIndex: Int, toIndex: Int) {
        val list = _uiState.value.toolStagedFiles
        if (fromIndex !in list.indices || toIndex !in list.indices || fromIndex == toIndex) return
        val mutable = list.toMutableList()
        val moved = mutable.removeAt(fromIndex)
        mutable.add(toIndex, moved)
        val firstChanged = fromIndex == 0 || toIndex == 0
        _uiState.update {
            it.copy(
                toolStagedFiles = mutable,
                toolScanPerspectiveQuad = if (firstChanged && it.activeToolWorkspace == ToolWorkspaceId.WORKFLOW_DOC_SCAN_ENHANCE) {
                    com.omniformat.app.domain.model.PerspectiveQuad.FULL
                } else {
                    it.toolScanPerspectiveQuad
                }
            )
        }
    }

    fun clearToolStagedFiles() {
        val state = _uiState.value
        val toolId = state.activeToolWorkspace ?: return
        val dropped = state.toolStagedFiles.mapNotNull { it.cachedPath }
        WorkspaceThumbnailCache.evict(dropped)
        val spec = toolId.spec()
        val resetTargets = spec.resolveTargets(emptyList())
        _uiState.update {
            it.copy(
                toolStagedFiles = emptyList(),
                toolAvailableTargets = resetTargets,
                toolSelectedTarget = spec.defaultTarget?.takeIf { t -> t in resetTargets } ?: resetTargets.firstOrNull(),
                toolPdfPageCount = null,
                toolPdfSplitRange = "",
                toolPdfPagePlan = emptyList(),
                toolMediaDurationMs = 0L,
                toolMediaTrimStartMs = 0L,
                toolMediaTrimEndMs = 0L,
                toolScanPerspectiveQuad = com.omniformat.app.domain.model.PerspectiveQuad.FULL,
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
        }
        archiveProbeJob?.cancel()
        archivePreviewJob?.cancel()
        metadataInspectJob?.cancel()
        deleteUnreferencedStaged(dropped)
    }

    fun rotateToolPdfPage(listIndex: Int) {
        _uiState.update { state ->
            if (listIndex !in state.toolPdfPagePlan.indices) return@update state
            val mutable = state.toolPdfPagePlan.toMutableList()
            val cur = mutable[listIndex]
            mutable[listIndex] = cur.copy(rotationDegrees = (cur.rotationDegrees + 90) % 360)
            state.copy(toolPdfPagePlan = mutable)
        }
    }

    fun moveToolPdfPage(fromIndex: Int, toIndex: Int) {
        _uiState.update { state ->
            val plan = state.toolPdfPagePlan
            if (fromIndex !in plan.indices || toIndex !in plan.indices || fromIndex == toIndex) return@update state
            val mutable = plan.toMutableList()
            val moved = mutable.removeAt(fromIndex)
            mutable.add(toIndex, moved)
            state.copy(toolPdfPagePlan = mutable)
        }
    }

    fun deleteToolPdfPage(listIndex: Int) {
        _uiState.update { state ->
            if (listIndex !in state.toolPdfPagePlan.indices || state.toolPdfPagePlan.size <= 1) return@update state
            val mutable = state.toolPdfPagePlan.toMutableList()
            mutable.removeAt(listIndex)
            state.copy(toolPdfPagePlan = mutable)
        }
    }

    fun restoreAllToolPdfPages() {
        _uiState.update { state ->
            val total = state.toolPdfPageCount ?: return@update state
            if (total <= 0) return@update state
            state.copy(
                toolPdfPagePlan = List(total) { idx ->
                    com.omniformat.app.domain.model.PdfPagePlanItem(originalPageIndex = idx, rotationDegrees = 0)
                }
            )
        }
    }

    fun selectToolPdfUnlockMode(unlock: Boolean) {
        _uiState.update { it.copy(toolPdfUnlockMode = unlock) }
    }

    fun updateToolPdfWatermarkOptions(
        transform: (com.omniformat.app.domain.model.PdfWatermarkOptions) -> com.omniformat.app.domain.model.PdfWatermarkOptions
    ) {
        _uiState.update { it.copy(toolPdfWatermarkOptions = transform(it.toolPdfWatermarkOptions)) }
    }

    fun updateToolMediaTrimRange(startMs: Long, endMs: Long) {
        _uiState.update { state ->
            val maxDur = if (state.toolMediaDurationMs > 0L) {
                state.toolMediaDurationMs.coerceAtLeast(1000L)
            } else {
                86_400_000L // Unknown duration: allow manual entry up to 24 hours
            }
            val safeStart = startMs.coerceIn(0L, (maxDur - 100L).coerceAtLeast(0L))
            val safeEnd = endMs.coerceIn(safeStart + 100L, maxDur)
            state.copy(toolMediaTrimStartMs = safeStart, toolMediaTrimEndMs = safeEnd)
        }
    }

    fun selectToolMediaTrimAccurate(accurate: Boolean) {
        _uiState.update { it.copy(toolMediaTrimAccurate = accurate) }
    }

    fun updateToolAnimatedFps(fps: Int) {
        _uiState.update { it.copy(toolAnimatedFps = fps.coerceIn(5, 24)) }
    }

    fun updateToolAnimatedMaxWidth(width: Int) {
        _uiState.update { it.copy(toolAnimatedMaxWidth = width.coerceIn(240, 1080)) }
    }

    fun updateToolMediaSpeed(speed: Float) {
        _uiState.update { it.copy(toolMediaSpeed = speed.coerceIn(0.5f, 2.0f)) }
    }

    fun updateToolMediaVolumePercent(percent: Int) {
        _uiState.update { it.copy(toolMediaVolumePercent = percent.coerceIn(0, 200)) }
    }

    fun updateToolAudioFadeInSec(sec: Float) {
        _uiState.update { it.copy(toolAudioFadeInSec = sec.coerceIn(0f, 5f)) }
    }

    fun updateToolAudioFadeOutSec(sec: Float) {
        _uiState.update { it.copy(toolAudioFadeOutSec = sec.coerceIn(0f, 5f)) }
    }

    fun toggleToolAudioNormalizeLoudness(enabled: Boolean) {
        _uiState.update { it.copy(toolAudioNormalizeLoudness = enabled) }
    }

    fun toggleToolAudioDenoise(enabled: Boolean) {
        _uiState.update { it.copy(toolAudioDenoise = enabled) }
    }

    fun selectToolVideoRotation(rotation: com.omniformat.app.domain.model.VideoRotationOption) {
        _uiState.update { it.copy(toolVideoRotation = rotation) }
    }

    fun selectToolVideoCropAspect(aspect: com.omniformat.app.domain.model.VideoCropAspect) {
        _uiState.update { it.copy(toolVideoCropAspect = aspect) }
    }

    fun selectToolPdfPageNumberFormat(format: com.omniformat.app.domain.model.PdfPageNumberFormat) {
        _uiState.update { it.copy(toolPdfPageNumberFormat = format) }
    }

    fun selectToolPdfPageNumberPosition(position: com.omniformat.app.domain.model.PdfPageNumberPosition) {
        _uiState.update { it.copy(toolPdfPageNumberPosition = position) }
    }

    fun updateToolPdfPageNumberFontSize(pt: Float) {
        _uiState.update { it.copy(toolPdfPageNumberFontSize = pt.coerceIn(8f, 20f)) }
    }

    fun updateToolPdfPageNumberMarginPt(pt: Float) {
        _uiState.update { it.copy(toolPdfPageNumberMarginPt = pt.coerceIn(12f, 48f)) }
    }

    fun toggleToolPdfPageNumberSkipFirst(skip: Boolean) {
        _uiState.update { it.copy(toolPdfPageNumberSkipFirst = skip) }
    }

    fun selectToolImageGridMode(mode: com.omniformat.app.domain.model.ImageGridMode) {
        _uiState.update { it.copy(toolImageGridMode = mode) }
    }

    fun selectToolScanEnhanceMode(mode: com.omniformat.app.domain.model.ScanEnhanceMode) {
        _uiState.update { it.copy(toolScanEnhanceMode = mode) }
    }

    fun updateToolScanContrastBoost(boost: Float) {
        _uiState.update { it.copy(toolScanContrastBoost = boost.coerceIn(0.65f, 1.45f)) }
    }

    fun updateToolScanPerspectiveQuad(quad: com.omniformat.app.domain.model.PerspectiveQuad) {
        _uiState.update { it.copy(toolScanPerspectiveQuad = quad) }
    }

    fun selectToolA4LayoutMode(mode: com.omniformat.app.domain.model.A4LayoutMode) {
        _uiState.update { it.copy(toolA4LayoutMode = mode) }
    }

    fun selectToolA4MarginPreset(preset: com.omniformat.app.domain.model.A4MarginPreset) {
        _uiState.update { it.copy(toolA4MarginPreset = preset) }
    }

    fun toggleToolA4ShowCutLines(show: Boolean) {
        _uiState.update { it.copy(toolA4ShowCutLines = show) }
    }

    fun updateToolA4WatermarkText(text: String) {
        _uiState.update { it.copy(toolA4WatermarkText = text.take(48)) }
    }

    fun updateToolPdfSignPageIndex(index: Int) {
        _uiState.update { state ->
            val maxIdx = ((state.toolPdfPageCount ?: 1) - 1).coerceAtLeast(0)
            state.copy(toolPdfSignPageIndex = index.coerceIn(0, maxIdx))
        }
    }

    fun selectToolPdfSignScope(scope: com.omniformat.app.domain.model.PdfSignPageScope) {
        _uiState.update { it.copy(toolPdfSignPageScope = scope) }
    }

    fun selectToolPdfSignDateFormat(format: com.omniformat.app.domain.model.PdfSignDateFormat) {
        _uiState.update { it.copy(toolPdfSignDateFormat = format) }
    }

    fun updateToolPdfSignPlacement(centerXRatio: Float, centerYRatio: Float) {
        _uiState.update {
            it.copy(
                toolPdfSignCenterXRatio = centerXRatio.coerceIn(0.05f, 0.95f),
                toolPdfSignCenterYRatio = centerYRatio.coerceIn(0.05f, 0.95f)
            )
        }
    }

    fun updateToolPdfSignWidthRatio(widthRatio: Float) {
        _uiState.update { it.copy(toolPdfSignWidthRatio = widthRatio.coerceIn(0.10f, 0.65f)) }
    }

    fun setToolPdfSignImagePath(path: String) {
        if (path.isBlank()) return
        val sessionId = workspaceSessionId.get()
        viewModelScope.launch {
            val savedItem = savedSignatureRepository.saveSignatureFromFile(java.io.File(path))
            val finalPath = savedItem?.path ?: path
            if (savedItem != null && finalPath != path) {
                deleteUnreferencedStaged(listOf(path))
            }
            if (workspaceSessionId.get() != sessionId) return@launch
            val oldPath = _uiState.value.toolPdfSignImagePath
            _uiState.update { it.copy(toolPdfSignImagePath = finalPath) }
            if (oldPath.isNotBlank() && oldPath != finalPath) {
                deleteUnreferencedStaged(listOf(oldPath))
            }
        }
    }

    fun selectSavedSignature(path: String) {
        if (path.isBlank() || !java.io.File(path).exists()) return
        val oldPath = _uiState.value.toolPdfSignImagePath
        _uiState.update { it.copy(toolPdfSignImagePath = path) }
        if (oldPath.isNotBlank() && oldPath != path) {
            deleteUnreferencedStaged(listOf(oldPath))
        }
    }

    fun deleteSavedSignature(id: String) {
        val targetPath = _uiState.value.savedSignatures.firstOrNull { it.id == id }?.path
        viewModelScope.launch {
            savedSignatureRepository.deleteSignature(id)
            if (targetPath != null && _uiState.value.toolPdfSignImagePath == targetPath) {
                val fallback = savedSignatureRepository.signatures.value.firstOrNull()?.path.orEmpty()
                _uiState.update { it.copy(toolPdfSignImagePath = fallback) }
            }
        }
    }

    fun selectToolRedactionStyle(style: com.omniformat.app.domain.model.RedactionStyle) {
        _uiState.update { it.copy(toolRedactionStyle = style) }
    }

    fun selectToolRedactionToolMode(mode: com.omniformat.app.domain.model.RedactionToolMode) {
        _uiState.update { it.copy(toolRedactionToolMode = mode) }
    }

    fun selectToolRedactionBrushWidth(widthRatio: Float) {
        _uiState.update { it.copy(toolRedactionBrushWidth = widthRatio.coerceIn(0.015f, 0.14f)) }
    }

    fun updateToolRedactionPageIndex(index: Int) {
        _uiState.update { state ->
            val maxIdx = ((state.toolPdfPageCount ?: 1) - 1).coerceAtLeast(0)
            state.copy(toolRedactionPageIndex = index.coerceIn(0, maxIdx))
        }
    }

    fun addToolRedactionBox(box: com.omniformat.app.domain.model.RedactionBox) {
        val clean = box.normalized()
        if (!clean.isMeaningful) return
        _uiState.update { state ->
            state.copy(
                toolRedactionOps = (state.toolRedactionOps + com.omniformat.app.domain.model.RedactionOp.BoxOp(clean)).takeLast(140)
            )
        }
    }

    fun addToolRedactionStroke(stroke: com.omniformat.app.domain.model.RedactionStroke) {
        if (!stroke.isMeaningful) return
        _uiState.update { state ->
            state.copy(
                toolRedactionOps = (state.toolRedactionOps + com.omniformat.app.domain.model.RedactionOp.StrokeOp(stroke)).takeLast(140)
            )
        }
    }

    fun undoToolRedactionOp() {
        _uiState.update { state ->
            if (state.toolRedactionOps.isEmpty()) state
            else state.copy(toolRedactionOps = state.toolRedactionOps.dropLast(1))
        }
    }

    fun clearToolRedactionPageOps(pageIndex: Int) {
        _uiState.update { state ->
            state.copy(toolRedactionOps = state.toolRedactionOps.filterNot { it.pageIndex == pageIndex })
        }
    }

    private fun inspectStagedPrivacyMetadata() {
        val state = _uiState.value
        if (state.activeToolWorkspace != ToolWorkspaceId.WORKFLOW_STRIP_EXIF) return
        val files = state.toolStagedFiles
        if (files.isEmpty()) {
            _uiState.update { it.copy(toolPrivacyReports = emptyList(), toolPrivacyInspecting = false) }
            return
        }
        val sessionId = workspaceSessionId.get()
        metadataInspectJob?.cancel()
        metadataInspectJob = viewModelScope.launch {
            _uiState.update { if (workspaceSessionId.get() == sessionId) it.copy(toolPrivacyInspecting = true) else it }
            val reports = files.take(12).mapNotNull { item ->
                val p = item.cachedPath ?: return@mapNotNull null
                privacySecurityEngine.inspectMetadata(
                    sourceFile = java.io.File(p),
                    sourceFormat = item.format,
                    fileId = item.id,
                    fileName = item.displayName
                )
            }
            if (workspaceSessionId.get() != sessionId) return@launch
            _uiState.update { it.copy(toolPrivacyReports = reports, toolPrivacyInspecting = false) }
        }
    }

    fun toggleToolArchiveEntry(path: String) {
        _uiState.update { state ->
            val next = state.toolArchiveSelectedPaths.toMutableSet()
            if (!next.add(path)) next.remove(path)
            state.copy(toolArchiveSelectedPaths = next)
        }
    }

    fun selectAllToolArchiveEntries() {
        _uiState.update { state ->
            state.copy(toolArchiveSelectedPaths = state.toolArchiveEntries.mapTo(LinkedHashSet()) { it.path })
        }
    }

    fun clearAllToolArchiveEntries() {
        _uiState.update { it.copy(toolArchiveSelectedPaths = emptySet()) }
    }

    fun refreshToolArchiveEntries() {
        val state = _uiState.value
        if (state.activeToolWorkspace != ToolWorkspaceId.WORKFLOW_EXTRACT_ARCHIVE) return
        val item = state.toolStagedFiles.singleOrNull() ?: return
        val path = item.cachedPath ?: return
        val password = state.toolArchivePassword
        val sessionId = workspaceSessionId.get()
        archiveProbeJob?.cancel()
        archiveProbeJob = viewModelScope.launch {
            _uiState.update {
                if (workspaceSessionId.get() == sessionId) {
                    it.copy(toolArchiveBrowserLoading = true, toolArchiveBrowserError = null)
                } else it
            }
            val result = runCatching {
                archiveConverter.listArchiveEntries(
                    sourceFile = java.io.File(path),
                    sourceFormat = item.format,
                    sourceDisplayName = item.displayName,
                    password = password
                )
            }
            if (workspaceSessionId.get() != sessionId) return@launch
            result.onSuccess { entries ->
                _uiState.update { st ->
                    st.copy(
                        toolArchiveEntries = entries,
                        toolArchiveSelectedPaths = entries.mapTo(LinkedHashSet()) { it.path },
                        toolArchiveBrowserLoading = false,
                        toolArchiveBrowserError = null
                    )
                }
            }.onFailure { err ->
                val msg = err.message?.takeIf { it.isNotBlank() } ?: strings().routeC.archiveBrowserEncryptedHint
                _uiState.update { st ->
                    st.copy(
                        toolArchiveEntries = emptyList(),
                        toolArchiveSelectedPaths = emptySet(),
                        toolArchiveBrowserLoading = false,
                        toolArchiveBrowserError = msg
                    )
                }
            }
        }
    }

    fun previewToolArchiveEntry(entryPath: String) {
        val state = _uiState.value
        if (state.activeToolWorkspace != ToolWorkspaceId.WORKFLOW_EXTRACT_ARCHIVE) return
        val item = state.toolStagedFiles.singleOrNull() ?: return
        val path = item.cachedPath ?: return
        val password = state.toolArchivePassword
        val sessionId = workspaceSessionId.get()
        archivePreviewJob?.cancel()
        archivePreviewJob = viewModelScope.launch {
            _uiState.update {
                if (workspaceSessionId.get() == sessionId) {
                    it.copy(toolArchivePreview = null, toolArchivePreviewLoading = true)
                } else it
            }
            val preview = archiveConverter.readEntryPreview(
                sourceFile = java.io.File(path),
                sourceFormat = item.format,
                sourceDisplayName = item.displayName,
                targetEntryPath = entryPath,
                password = password
            )
            if (workspaceSessionId.get() != sessionId) return@launch
            _uiState.update { it.copy(toolArchivePreview = preview, toolArchivePreviewLoading = false) }
        }
    }

    fun dismissToolArchivePreview() {
        archivePreviewJob?.cancel()
        _uiState.update { it.copy(toolArchivePreview = null, toolArchivePreviewLoading = false) }
    }

    /**
     * Imports a user-chosen photo of a handwritten signature or red stamp, automatically strips
     * the paper background into a crisp transparent PNG, saves it into the persistent library,
     * and places it on the PDF preview.
     */
    fun importSignaturePhoto(uri: Uri) {
        val sessionId = workspaceSessionId.get()
        viewModelScope.launch {
            _uiState.update { if (workspaceSessionId.get() == sessionId) it.copy(isToolImporting = true) else it }
            try {
                val staged = uriCacheRepository.stageUris(listOf(uri))
                val item = staged.imported.firstOrNull()
                val rawPath = item?.cachedPath
                if (rawPath == null) {
                    _uiState.update { it.copy(bannerEvent = newBanner(strings().routeB.signCutoutFailedBanner)) }
                    return@launch
                }
                val tempSigPath = withContext(Dispatchers.Default) {
                    val bmp = documentSuiteEngine.decodePreviewBitmap(
                        java.io.File(rawPath),
                        item.format,
                        maxSidePx = 1200
                    ) ?: return@withContext null
                    val cutout = try {
                        documentSuiteEngine.extractTransparentSignatureBitmap(bmp)
                    } finally {
                        bmp.recycle()
                    } ?: return@withContext null
                    try {
                        val dir = java.io.File(appContext.cacheDir, "signatures").apply { mkdirs() }
                        val out = java.io.File(dir, "sig_${UUID.randomUUID()}.png")
                        out.outputStream().buffered().use { os ->
                            cutout.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, os)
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
                    _uiState.update { it.copy(bannerEvent = newBanner(strings().routeB.signCutoutFailedBanner)) }
                }
            } finally {
                if (workspaceSessionId.get() == sessionId) {
                    _uiState.update { it.copy(isToolImporting = false) }
                }
            }
        }
    }

    fun selectToolTarget(format: FileFormat) {
        _uiState.update { state ->
            if (state.activeToolWorkspace == ToolWorkspaceId.WORKFLOW_PDF_SPLIT) {
                state.copy(
                    toolSelectedTarget = format,
                    toolPdfSplitByChunks = (format == FileFormat.ZIP)
                )
            } else {
                state.copy(toolSelectedTarget = format)
            }
        }
    }

    fun selectToolQuality(quality: QualityPreset) {
        _uiState.update { it.copy(toolSelectedQuality = quality) }
    }

    fun startActiveConversion() {
        val state = _uiState.value
        if (state.showConfigSheet || state.showQuickShareSheet) {
            startConversion()
        } else if (state.activeToolWorkspace != null) {
            startToolWorkspaceConversion()
        } else {
            startConversion()
        }
    }

    fun startToolWorkspaceConversion() {
        val state = _uiState.value
        val toolId = state.activeToolWorkspace ?: return
        val spec = toolId.spec()
        val target = state.toolSelectedTarget ?: return
        val files = state.toolStagedFiles
        if (files.size < spec.minFileCount) return
        if (spec.isVideoSubtitleWorkspace && files.none { it.format.category == MediaCategory.VIDEO }) return
        if (spec.isPdfSignWorkspace) {
            val sigPath = state.toolPdfSignImagePath
            if (sigPath.isBlank() || !java.io.File(sigPath).exists()) {
                _uiState.update { it.copy(bannerEvent = newBanner(strings().routeB.signMissingBanner)) }
                return
            }
        }
        if (spec.isPrivacyRedactWorkspace && state.toolRedactionOps.isEmpty()) {
            _uiState.update { it.copy(bannerEvent = newBanner(strings().routeC.redactMissingBanner)) }
            return
        }
        if (spec.isArchiveExtractWorkspace &&
            files.size == 1 &&
            state.toolArchiveEntries.isNotEmpty() &&
            state.toolArchiveSelectedPaths.isEmpty()
        ) {
            _uiState.update { it.copy(bannerEvent = newBanner(strings().routeC.archiveBrowserEmptySelectionBanner)) }
            return
        }

        enqueueConversion(
            files = files,
            target = target,
            quality = state.toolSelectedQuality,
            fromToolWorkspace = true
        )
    }

    fun startConversion() {
        val state = _uiState.value
        val files = state.pendingImportFiles
        if (files.isEmpty()) return
        val target = if (state.extractArchiveSelected) {
            files.first().format
        } else {
            state.selectedTargetFormat ?: return
        }

        enqueueConversion(
            files = files,
            target = target,
            quality = state.selectedQuality,
            fromToolWorkspace = false
        )
    }

    private fun enqueueConversion(
        files: List<ImportedFileItem>,
        target: FileFormat,
        quality: QualityPreset,
        fromToolWorkspace: Boolean
    ) {
        val state = _uiState.value
        val jobId = UUID.randomUUID().toString()
        val activeTool = if (fromToolWorkspace) state.activeToolWorkspace else null
        val isExtractArchive = activeTool == ToolWorkspaceId.WORKFLOW_EXTRACT_ARCHIVE ||
            (!fromToolWorkspace && state.extractArchiveSelected)
        val rawCustomName = if (fromToolWorkspace) state.toolCustomOutputName else state.customOutputName
        val cleanCustomName = MediaStoreOutputWriter.sanitizeFileName(rawCustomName)
        val isLivePhotoExtract = activeTool == ToolWorkspaceId.WORKFLOW_LIVE_PHOTO && files.isNotEmpty()
        val isVideoSubtitleMerge = activeTool == ToolWorkspaceId.WORKFLOW_VIDEO_SUBTITLE &&
            files.any { it.format.category == MediaCategory.VIDEO } &&
            files.any { it.format.category == MediaCategory.SUBTITLE } &&
            target.category == MediaCategory.VIDEO
        val isVideoSubtitleExtract = activeTool == ToolWorkspaceId.WORKFLOW_VIDEO_SUBTITLE && !isVideoSubtitleMerge
        val videoAction = when {
            isVideoSubtitleMerge -> com.omniformat.app.domain.model.VideoTaskAction.MERGE_SUBTITLE
            activeTool == ToolWorkspaceId.WORKFLOW_VIDEO_MUTE -> com.omniformat.app.domain.model.VideoTaskAction.MUTE
            activeTool == ToolWorkspaceId.WORKFLOW_VIDEO_COMPRESS -> com.omniformat.app.domain.model.VideoTaskAction.COMPRESS
            activeTool == ToolWorkspaceId.WORKFLOW_VIDEO_FRAMES -> com.omniformat.app.domain.model.VideoTaskAction.EXTRACT_FRAMES
            activeTool == ToolWorkspaceId.WORKFLOW_MEDIA_TRIM -> com.omniformat.app.domain.model.VideoTaskAction.TRIM_MEDIA
            activeTool == ToolWorkspaceId.WORKFLOW_MEDIA_CONCAT -> com.omniformat.app.domain.model.VideoTaskAction.CONCAT_MEDIA
            else -> com.omniformat.app.domain.model.VideoTaskAction.NONE
        }
        val isMediaConcat = activeTool == ToolWorkspaceId.WORKFLOW_MEDIA_CONCAT && files.size >= 2
        val isPdfOrganize = activeTool == ToolWorkspaceId.WORKFLOW_PDF_ORGANIZE && files.isNotEmpty()
        val isPdfProtect = activeTool == ToolWorkspaceId.WORKFLOW_PDF_PROTECT && files.isNotEmpty()
        val isPdfWatermark = activeTool == ToolWorkspaceId.WORKFLOW_PDF_WATERMARK && files.isNotEmpty()
        val isPdfPageNumber = activeTool == ToolWorkspaceId.WORKFLOW_PDF_PAGE_NUMBER && files.isNotEmpty()
        val isImageWatermark = activeTool == ToolWorkspaceId.WORKFLOW_IMAGE_WATERMARK && files.isNotEmpty()
        val isImageGridSplit = activeTool == ToolWorkspaceId.WORKFLOW_IMAGE_GRID && files.isNotEmpty()
        val isScanEnhance = activeTool == ToolWorkspaceId.WORKFLOW_DOC_SCAN_ENHANCE && files.isNotEmpty()
        val isA4Layout = activeTool == ToolWorkspaceId.WORKFLOW_A4_LAYOUT && files.isNotEmpty()
        val isPdfSign = activeTool == ToolWorkspaceId.WORKFLOW_PDF_SIGN && files.isNotEmpty()
        val isPrivacyRedact = activeTool == ToolWorkspaceId.WORKFLOW_PRIVACY_REDACT && files.isNotEmpty()
        val isMetadataScrub = activeTool == ToolWorkspaceId.WORKFLOW_STRIP_EXIF && files.isNotEmpty()
        val isStitchImage =
            activeTool == ToolWorkspaceId.WORKFLOW_STITCH_IMAGE &&
                files.isNotEmpty()
        val isPdfMerge =
            !isExtractArchive &&
                !isScanEnhance &&
                !isA4Layout &&
                !isPdfSign &&
                !isPrivacyRedact &&
                !isMetadataScrub &&
                (activeTool == ToolWorkspaceId.WORKFLOW_PDF_MERGE ||
                    (files.size > 1 && target == FileFormat.PDF && files.all { it.format == FileFormat.PDF }))
        val isPdfSplit = activeTool == ToolWorkspaceId.WORKFLOW_PDF_SPLIT && files.isNotEmpty()
        val isPdfLongImage = activeTool == ToolWorkspaceId.WORKFLOW_PDF_LONG_IMAGE && files.isNotEmpty()
        val isOcrWorkspace = activeTool == ToolWorkspaceId.WORKFLOW_OCR && files.isNotEmpty()
        val isMultiImageToPdf =
            !isExtractArchive &&
                !isOcrWorkspace &&
                !isScanEnhance &&
                !isA4Layout &&
                !isStitchImage &&
                !isPdfMerge &&
                files.size > 1 &&
                target == FileFormat.PDF &&
                files.all { it.format.category == MediaCategory.IMAGE }
        val hasFolderEntries = files.any { !it.relativePath.isNullOrBlank() }
        val isArchivePack =
            !isExtractArchive &&
                !isLivePhotoExtract &&
                videoAction != com.omniformat.app.domain.model.VideoTaskAction.EXTRACT_FRAMES &&
                target.category == MediaCategory.ARCHIVE &&
                (files.size > 1 || hasFolderEntries ||
                    (activeTool == ToolWorkspaceId.CATEGORY_ARCHIVE &&
                        files.firstOrNull()?.format?.category != MediaCategory.ARCHIVE))

        val archivePassword = if (fromToolWorkspace) state.toolArchivePassword else state.homeArchivePassword
        val scannedPdfOcr = if (fromToolWorkspace) state.toolEnableScannedPdfOcr else state.homeEnableScannedPdfOcr
        val ocrScript = if (fromToolWorkspace) state.toolOcrScript else state.homeOcrScript
        val subfolder = userPreferencesRepository.getOutputSubfolder()
        val imageEditOptions = if (fromToolWorkspace) state.toolImageEditOptions else state.homeImageEditOptions
        val s = strings()
        val queuedLabel = s.taskQueued
        val newTasks = when {
            isOcrWorkspace -> {
                val totalSize = files.sumOf { it.sizeBytes }
                val firstBase = files.first().displayName.substringBeforeLast('.')
                val sourceLabel = if (files.size == 1) {
                    files.first().displayName
                } else {
                    s.ocr.batchOcrSourceName(files.first().displayName, files.size)
                }
                listOf(
                    ConversionTask(
                        id = UUID.randomUUID().toString(),
                        sourceName = sourceLabel,
                        sourceFormat = files.first().format,
                        targetFormat = target,
                        quality = quality,
                        fileSizeText = UriCacheRepository.formatBytes(totalSize),
                        progress = 0f,
                        status = TaskStatus.QUEUED,
                        outputDisplayPath = "Download/$subfolder/...",
                        timestampText = queuedLabel,
                        jobId = jobId,
                        sourcePaths = files.mapNotNull { it.cachedPath },
                        outputBaseName = cleanCustomName.ifBlank { "${firstBase}_ocr" },
                        isOcrTask = true,
                        ocrScript = ocrScript
                    )
                )
            }

            isVideoSubtitleMerge -> {
                val videoItem = files.first { it.format.category == MediaCategory.VIDEO }
                val subItem = files.first { it.format.category == MediaCategory.SUBTITLE }
                val videoBase = videoItem.displayName.substringBeforeLast('.')
                val totalSize = videoItem.sizeBytes + subItem.sizeBytes
                listOf(
                    ConversionTask(
                        id = UUID.randomUUID().toString(),
                        sourceName = "${videoItem.displayName} + ${subItem.displayName}",
                        sourceFormat = videoItem.format,
                        targetFormat = target,
                        quality = quality,
                        fileSizeText = UriCacheRepository.formatBytes(totalSize),
                        progress = 0f,
                        status = TaskStatus.QUEUED,
                        outputDisplayPath = "Download/$subfolder/...",
                        timestampText = queuedLabel,
                        jobId = jobId,
                        sourcePaths = listOfNotNull(videoItem.cachedPath, subItem.cachedPath),
                        outputBaseName = cleanCustomName.ifBlank { "${videoBase}_sub" },
                        videoAction = com.omniformat.app.domain.model.VideoTaskAction.MERGE_SUBTITLE,
                        videoSubtitleBurnIn = state.toolVideoSubtitleBurnIn
                    )
                )
            }

            isStitchImage -> {
                val totalSize = files.sumOf { it.sizeBytes }
                val firstBase = files.first().displayName.substringBeforeLast('.')
                listOf(
                    ConversionTask(
                        id = UUID.randomUUID().toString(),
                        sourceName = s.batchStitchSourceName(files.first().displayName, files.size),
                        sourceFormat = files.first().format,
                        targetFormat = target,
                        quality = quality,
                        fileSizeText = UriCacheRepository.formatBytes(totalSize),
                        progress = 0f,
                        status = TaskStatus.QUEUED,
                        outputDisplayPath = "Download/$subfolder/...",
                        timestampText = queuedLabel,
                        jobId = jobId,
                        sourcePaths = files.mapNotNull { it.cachedPath },
                        outputBaseName = cleanCustomName.ifBlank { "${firstBase}_stitch_${files.size}" },
                        isStitchImage = true,
                        stitchOrientation = state.toolStitchOrientation
                    )
                )
            }

            isPdfMerge -> {
                val totalSize = files.sumOf { it.sizeBytes }
                val firstBase = files.first().displayName.substringBeforeLast('.')
                listOf(
                    ConversionTask(
                        id = UUID.randomUUID().toString(),
                        sourceName = s.batchPdfMergeSourceName(files.first().displayName, files.size),
                        sourceFormat = FileFormat.PDF,
                        targetFormat = FileFormat.PDF,
                        quality = quality,
                        fileSizeText = UriCacheRepository.formatBytes(totalSize),
                        progress = 0f,
                        status = TaskStatus.QUEUED,
                        outputDisplayPath = "Download/$subfolder/...",
                        timestampText = queuedLabel,
                        jobId = jobId,
                        sourcePaths = files.mapNotNull { it.cachedPath },
                        outputBaseName = cleanCustomName.ifBlank { "${firstBase}_merged_${files.size}" },
                        pdfAction = com.omniformat.app.domain.model.PdfTaskAction.MERGE_PDFS
                    )
                )
            }

            isPdfSplit -> files.map { file ->
                val baseName = file.displayName.substringBeforeLast('.')
                val action = if (state.toolPdfSplitByChunks) {
                    com.omniformat.app.domain.model.PdfTaskAction.SPLIT_CHUNKS
                } else {
                    com.omniformat.app.domain.model.PdfTaskAction.SPLIT_RANGE
                }
                ConversionTask(
                    id = UUID.randomUUID().toString(),
                    sourceName = file.displayName,
                    sourceFormat = FileFormat.PDF,
                    targetFormat = if (state.toolPdfSplitByChunks) FileFormat.ZIP else FileFormat.PDF,
                    quality = quality,
                    fileSizeText = file.sizeFormatted,
                    progress = 0f,
                    status = TaskStatus.QUEUED,
                    outputDisplayPath = "Download/$subfolder/...",
                    timestampText = queuedLabel,
                    jobId = jobId,
                    sourcePaths = listOfNotNull(file.cachedPath),
                    outputBaseName = cleanCustomName.ifBlank { "${baseName}_split" },
                    pdfAction = action,
                    pdfSplitSpec = state.toolPdfSplitRange,
                    pdfSplitChunkSize = state.toolPdfSplitChunkSize
                )
            }

            isPdfLongImage -> files.map { file ->
                val baseName = file.displayName.substringBeforeLast('.')
                ConversionTask(
                    id = UUID.randomUUID().toString(),
                    sourceName = file.displayName,
                    sourceFormat = FileFormat.PDF,
                    targetFormat = target,
                    quality = quality,
                    fileSizeText = file.sizeFormatted,
                    progress = 0f,
                    status = TaskStatus.QUEUED,
                    outputDisplayPath = "Download/$subfolder/...",
                    timestampText = queuedLabel,
                    jobId = jobId,
                    sourcePaths = listOfNotNull(file.cachedPath),
                    outputBaseName = cleanCustomName.ifBlank { "${baseName}_long" },
                    pdfAction = com.omniformat.app.domain.model.PdfTaskAction.LONG_IMAGE
                )
            }

            isPdfOrganize -> {
                val file = files.first()
                val baseName = file.displayName.substringBeforeLast('.')
                val planSpec = com.omniformat.app.data.engine.PdfToolbox.encodePagePlan(state.toolPdfPagePlan)
                listOf(
                    ConversionTask(
                        id = UUID.randomUUID().toString(),
                        sourceName = file.displayName,
                        sourceFormat = FileFormat.PDF,
                        targetFormat = FileFormat.PDF,
                        quality = quality,
                        fileSizeText = file.sizeFormatted,
                        progress = 0f,
                        status = TaskStatus.QUEUED,
                        outputDisplayPath = "Download/$subfolder/...",
                        timestampText = queuedLabel,
                        jobId = jobId,
                        sourcePaths = listOfNotNull(file.cachedPath),
                        outputBaseName = cleanCustomName.ifBlank { "${baseName}_organized" },
                        pdfAction = com.omniformat.app.domain.model.PdfTaskAction.ORGANIZE_PAGES,
                        pdfPagePlanSpec = planSpec
                    )
                )
            }

            isPdfProtect -> files.map { file ->
                val baseName = file.displayName.substringBeforeLast('.')
                val suffix = if (state.toolPdfUnlockMode) "_unlocked" else "_locked"
                val action = if (state.toolPdfUnlockMode) {
                    com.omniformat.app.domain.model.PdfTaskAction.UNLOCK_PDF
                } else {
                    com.omniformat.app.domain.model.PdfTaskAction.ENCRYPT_PDF
                }
                ConversionTask(
                    id = UUID.randomUUID().toString(),
                    sourceName = file.displayName,
                    sourceFormat = FileFormat.PDF,
                    targetFormat = FileFormat.PDF,
                    quality = quality,
                    fileSizeText = file.sizeFormatted,
                    progress = 0f,
                    status = TaskStatus.QUEUED,
                    outputDisplayPath = "Download/$subfolder/...",
                    timestampText = queuedLabel,
                    jobId = jobId,
                    sourcePaths = listOfNotNull(file.cachedPath),
                    outputBaseName = cleanCustomName.ifBlank { "$baseName$suffix" },
                    pdfAction = action,
                    archivePassword = archivePassword
                )
            }

            isPdfWatermark -> files.map { file ->
                val baseName = file.displayName.substringBeforeLast('.')
                val wm = state.toolPdfWatermarkOptions
                ConversionTask(
                    id = UUID.randomUUID().toString(),
                    sourceName = file.displayName,
                    sourceFormat = FileFormat.PDF,
                    targetFormat = FileFormat.PDF,
                    quality = quality,
                    fileSizeText = file.sizeFormatted,
                    progress = 0f,
                    status = TaskStatus.QUEUED,
                    outputDisplayPath = "Download/$subfolder/...",
                    timestampText = queuedLabel,
                    jobId = jobId,
                    sourcePaths = listOfNotNull(file.cachedPath),
                    outputBaseName = cleanCustomName.ifBlank { "${baseName}_watermark" },
                    pdfAction = com.omniformat.app.domain.model.PdfTaskAction.WATERMARK_PDF,
                    pdfWatermarkText = wm.text.ifBlank { s.track1.pdfWatermarkDefaultText },
                    pdfWatermarkOpacity = wm.opacity,
                    pdfWatermarkAngle = wm.angleDegrees,
                    pdfWatermarkFontSize = wm.fontSizeSp,
                    pdfWatermarkTiled = wm.tiled
                )
            }

            isImageWatermark -> {
                val wm = state.toolPdfWatermarkOptions
                val batchDateStamp = com.omniformat.app.domain.model.OutputNameTemplate.todayDateStamp()
                files.mapIndexed { idx, file ->
                    val baseName = file.displayName.substringBeforeLast('.')
                    val resolvedBase = if (cleanCustomName.isNotBlank()) {
                        com.omniformat.app.domain.model.OutputNameTemplate.resolveBaseName(
                            templateOrCustomName = cleanCustomName,
                            originalDisplayName = file.displayName,
                            targetFormat = target,
                            indexOneBased = idx + 1,
                            totalCount = files.size,
                            dateStamp = batchDateStamp
                        )
                    } else {
                        "${baseName}_watermark"
                    }
                    ConversionTask(
                        id = UUID.randomUUID().toString(),
                        sourceName = file.displayName,
                        sourceFormat = file.format,
                        targetFormat = target,
                        quality = quality,
                        fileSizeText = file.sizeFormatted,
                        sourceSizeBytes = file.sizeBytes,
                        progress = 0f,
                        status = TaskStatus.QUEUED,
                        outputDisplayPath = "Download/$subfolder/...",
                        timestampText = queuedLabel,
                        jobId = jobId,
                        sourcePaths = listOfNotNull(file.cachedPath),
                        outputBaseName = resolvedBase,
                        isImageWatermark = true,
                        pdfWatermarkText = wm.text.ifBlank { s.track1.pdfWatermarkDefaultText },
                        pdfWatermarkOpacity = wm.opacity,
                        pdfWatermarkAngle = wm.angleDegrees,
                        pdfWatermarkFontSize = wm.fontSizeSp,
                        pdfWatermarkTiled = wm.tiled,
                        pdfWatermarkColorArgb = wm.colorArgb
                    )
                }
            }

            isPdfPageNumber -> {
                val batchDateStamp = com.omniformat.app.domain.model.OutputNameTemplate.todayDateStamp()
                files.mapIndexed { idx, file ->
                    val baseName = file.displayName.substringBeforeLast('.')
                    val resolvedBase = if (cleanCustomName.isNotBlank()) {
                        com.omniformat.app.domain.model.OutputNameTemplate.resolveBaseName(
                            templateOrCustomName = cleanCustomName,
                            originalDisplayName = file.displayName,
                            targetFormat = FileFormat.PDF,
                            indexOneBased = idx + 1,
                            totalCount = files.size,
                            dateStamp = batchDateStamp
                        )
                    } else {
                        "${baseName}_numbered"
                    }
                    ConversionTask(
                        id = UUID.randomUUID().toString(),
                        sourceName = file.displayName,
                        sourceFormat = FileFormat.PDF,
                        targetFormat = FileFormat.PDF,
                        quality = quality,
                        fileSizeText = file.sizeFormatted,
                        sourceSizeBytes = file.sizeBytes,
                        progress = 0f,
                        status = TaskStatus.QUEUED,
                        outputDisplayPath = "Download/$subfolder/...",
                        timestampText = queuedLabel,
                        jobId = jobId,
                        sourcePaths = listOfNotNull(file.cachedPath),
                        outputBaseName = resolvedBase,
                        pdfAction = com.omniformat.app.domain.model.PdfTaskAction.ADD_PAGE_NUMBERS,
                        pdfPageNumberFormat = state.toolPdfPageNumberFormat,
                        pdfPageNumberPosition = state.toolPdfPageNumberPosition,
                        pdfPageNumberFontSize = state.toolPdfPageNumberFontSize,
                        pdfPageNumberMarginPt = state.toolPdfPageNumberMarginPt,
                        pdfPageNumberSkipFirst = state.toolPdfPageNumberSkipFirst
                    )
                }
            }

            isImageGridSplit -> {
                val batchDateStamp = com.omniformat.app.domain.model.OutputNameTemplate.todayDateStamp()
                files.mapIndexed { idx, file ->
                    val baseName = file.displayName.substringBeforeLast('.')
                    val resolvedBase = if (cleanCustomName.isNotBlank()) {
                        com.omniformat.app.domain.model.OutputNameTemplate.resolveBaseName(
                            templateOrCustomName = cleanCustomName,
                            originalDisplayName = file.displayName,
                            targetFormat = FileFormat.ZIP,
                            indexOneBased = idx + 1,
                            totalCount = files.size,
                            dateStamp = batchDateStamp
                        )
                    } else {
                        baseName
                    }
                    ConversionTask(
                        id = UUID.randomUUID().toString(),
                        sourceName = file.displayName,
                        sourceFormat = file.format,
                        targetFormat = target,
                        quality = quality,
                        fileSizeText = file.sizeFormatted,
                        sourceSizeBytes = file.sizeBytes,
                        progress = 0f,
                        status = TaskStatus.QUEUED,
                        outputDisplayPath = "Download/$subfolder/...",
                        timestampText = queuedLabel,
                        jobId = jobId,
                        sourcePaths = listOfNotNull(file.cachedPath),
                        outputBaseName = resolvedBase,
                        isImageGridSplit = true,
                        imageGridMode = state.toolImageGridMode
                    )
                }
            }

            isScanEnhance -> {
                if (target == FileFormat.PDF) {
                    val totalSize = files.sumOf { it.sizeBytes }
                    val firstBase = files.first().displayName.substringBeforeLast('.')
                    val srcLabel = if (files.size == 1) {
                        files.first().displayName
                    } else {
                        s.batchImagePdfSourceName(files.first().displayName, files.size)
                    }
                    listOf(
                        ConversionTask(
                            id = UUID.randomUUID().toString(),
                            sourceName = srcLabel,
                            sourceFormat = files.first().format,
                            targetFormat = FileFormat.PDF,
                            quality = quality,
                            fileSizeText = UriCacheRepository.formatBytes(totalSize),
                            sourceSizeBytes = totalSize,
                            progress = 0f,
                            status = TaskStatus.QUEUED,
                            outputDisplayPath = "Download/$subfolder/...",
                            timestampText = queuedLabel,
                            jobId = jobId,
                            sourcePaths = files.mapNotNull { it.cachedPath },
                            outputBaseName = cleanCustomName.ifBlank { "${firstBase}_scan" },
                            pdfAction = com.omniformat.app.domain.model.PdfTaskAction.SCAN_ENHANCE,
                            scanEnhanceMode = state.toolScanEnhanceMode,
                            scanContrastBoost = state.toolScanContrastBoost,
                            scanPerspectiveQuadSpec = state.toolScanPerspectiveQuad.encode(),
                            enableScannedPdfOcr = scannedPdfOcr,
                            ocrScript = ocrScript
                        )
                    )
                } else {
                    val batchDateStamp = com.omniformat.app.domain.model.OutputNameTemplate.todayDateStamp()
                    files.mapIndexed { idx, file ->
                        val baseName = file.displayName.substringBeforeLast('.')
                        val resolvedBase = if (cleanCustomName.isNotBlank()) {
                            com.omniformat.app.domain.model.OutputNameTemplate.resolveBaseName(
                                templateOrCustomName = cleanCustomName,
                                originalDisplayName = file.displayName,
                                targetFormat = target,
                                indexOneBased = idx + 1,
                                totalCount = files.size,
                                dateStamp = batchDateStamp
                            )
                        } else {
                            "${baseName}_scan"
                        }
                        ConversionTask(
                            id = UUID.randomUUID().toString(),
                            sourceName = file.displayName,
                            sourceFormat = file.format,
                            targetFormat = target,
                            quality = quality,
                            fileSizeText = file.sizeFormatted,
                            sourceSizeBytes = file.sizeBytes,
                            progress = 0f,
                            status = TaskStatus.QUEUED,
                            outputDisplayPath = "Download/$subfolder/...",
                            timestampText = queuedLabel,
                            jobId = jobId,
                            sourcePaths = listOfNotNull(file.cachedPath),
                            outputBaseName = resolvedBase,
                            pdfAction = com.omniformat.app.domain.model.PdfTaskAction.SCAN_ENHANCE,
                            scanEnhanceMode = state.toolScanEnhanceMode,
                            scanContrastBoost = state.toolScanContrastBoost,
                            scanPerspectiveQuadSpec = if (idx == 0) state.toolScanPerspectiveQuad.encode() else ""
                        )
                    }
                }
            }

            isA4Layout -> {
                val totalSize = files.sumOf { it.sizeBytes }
                val firstBase = files.first().displayName.substringBeforeLast('.')
                val srcLabel = if (files.size == 1) {
                    files.first().displayName
                } else {
                    s.batchImagePdfSourceName(files.first().displayName, files.size)
                }
                listOf(
                    ConversionTask(
                        id = UUID.randomUUID().toString(),
                        sourceName = srcLabel,
                        sourceFormat = files.first().format,
                        targetFormat = target,
                        quality = quality,
                        fileSizeText = UriCacheRepository.formatBytes(totalSize),
                        sourceSizeBytes = totalSize,
                        progress = 0f,
                        status = TaskStatus.QUEUED,
                        outputDisplayPath = "Download/$subfolder/...",
                        timestampText = queuedLabel,
                        jobId = jobId,
                        sourcePaths = files.mapNotNull { it.cachedPath },
                        outputBaseName = cleanCustomName.ifBlank { "${firstBase}_a4" },
                        pdfAction = com.omniformat.app.domain.model.PdfTaskAction.A4_LAYOUT,
                        a4LayoutMode = state.toolA4LayoutMode,
                        a4MarginPreset = state.toolA4MarginPreset,
                        a4ShowCutLines = state.toolA4ShowCutLines,
                        a4WatermarkText = state.toolA4WatermarkText.trim()
                    )
                )
            }

            isPdfSign -> {
                val file = files.first()
                val baseName = file.displayName.substringBeforeLast('.')
                listOf(
                    ConversionTask(
                        id = UUID.randomUUID().toString(),
                        sourceName = file.displayName,
                        sourceFormat = FileFormat.PDF,
                        targetFormat = FileFormat.PDF,
                        quality = quality,
                        fileSizeText = file.sizeFormatted,
                        sourceSizeBytes = file.sizeBytes,
                        progress = 0f,
                        status = TaskStatus.QUEUED,
                        outputDisplayPath = "Download/$subfolder/...",
                        timestampText = queuedLabel,
                        jobId = jobId,
                        sourcePaths = listOfNotNull(file.cachedPath),
                        outputBaseName = cleanCustomName.ifBlank { "${baseName}_signed" },
                        pdfAction = com.omniformat.app.domain.model.PdfTaskAction.SIGN_PDF,
                        pdfSignImagePath = state.toolPdfSignImagePath,
                        pdfSignPageIndex = state.toolPdfSignPageIndex,
                        pdfSignPageScope = state.toolPdfSignPageScope,
                        pdfSignDateFormat = state.toolPdfSignDateFormat,
                        pdfSignCenterXRatio = state.toolPdfSignCenterXRatio,
                        pdfSignCenterYRatio = state.toolPdfSignCenterYRatio,
                        pdfSignWidthRatio = state.toolPdfSignWidthRatio
                    )
                )
            }

            isPrivacyRedact -> {
                val file = files.first()
                val baseName = file.displayName.substringBeforeLast('.')
                val boxes = state.toolRedactionOps.mapNotNull { (it as? com.omniformat.app.domain.model.RedactionOp.BoxOp)?.box }
                val strokes = state.toolRedactionOps.mapNotNull { (it as? com.omniformat.app.domain.model.RedactionOp.StrokeOp)?.stroke }
                listOf(
                    ConversionTask(
                        id = UUID.randomUUID().toString(),
                        sourceName = file.displayName,
                        sourceFormat = file.format,
                        targetFormat = target,
                        quality = quality,
                        fileSizeText = file.sizeFormatted,
                        sourceSizeBytes = file.sizeBytes,
                        progress = 0f,
                        status = TaskStatus.QUEUED,
                        outputDisplayPath = "Download/$subfolder/...",
                        timestampText = queuedLabel,
                        jobId = jobId,
                        sourcePaths = listOfNotNull(file.cachedPath),
                        outputBaseName = cleanCustomName.ifBlank { "${baseName}_redacted" },
                        pdfAction = com.omniformat.app.domain.model.PdfTaskAction.PRIVACY_REDACT,
                        redactionSpec = com.omniformat.app.domain.model.RedactionBox.encodeList(boxes),
                        redactionStrokesSpec = com.omniformat.app.domain.model.RedactionStroke.encodeList(strokes)
                    )
                )
            }

            isMetadataScrub -> {
                val allImages = files.all { it.format.category == MediaCategory.IMAGE }
                val batchDateStamp = com.omniformat.app.domain.model.OutputNameTemplate.todayDateStamp()
                files.mapIndexed { idx, file ->
                    val effectiveTarget = if (allImages && target.category == MediaCategory.IMAGE) target else file.format
                    val baseName = file.displayName.substringBeforeLast('.')
                    val resolvedBase = if (cleanCustomName.isNotBlank()) {
                        com.omniformat.app.domain.model.OutputNameTemplate.resolveBaseName(
                            templateOrCustomName = cleanCustomName,
                            originalDisplayName = file.displayName,
                            targetFormat = effectiveTarget,
                            indexOneBased = idx + 1,
                            totalCount = files.size,
                            dateStamp = batchDateStamp
                        )
                    } else {
                        "${baseName}_clean"
                    }
                    ConversionTask(
                        id = UUID.randomUUID().toString(),
                        sourceName = file.displayName,
                        sourceFormat = file.format,
                        targetFormat = effectiveTarget,
                        quality = quality,
                        fileSizeText = file.sizeFormatted,
                        sourceSizeBytes = file.sizeBytes,
                        progress = 0f,
                        status = TaskStatus.QUEUED,
                        outputDisplayPath = "Download/$subfolder/...",
                        timestampText = queuedLabel,
                        jobId = jobId,
                        sourcePaths = listOfNotNull(file.cachedPath),
                        outputBaseName = resolvedBase,
                        isMetadataScrub = true
                    )
                }
            }

            isMediaConcat -> {
                val totalSize = files.sumOf { it.sizeBytes }
                val firstBase = files.first().displayName.substringBeforeLast('.')
                listOf(
                    ConversionTask(
                        id = UUID.randomUUID().toString(),
                        sourceName = s.track1.batchMediaConcatSourceName(files.first().displayName, files.size),
                        sourceFormat = files.first().format,
                        targetFormat = target,
                        quality = quality,
                        fileSizeText = UriCacheRepository.formatBytes(totalSize),
                        progress = 0f,
                        status = TaskStatus.QUEUED,
                        outputDisplayPath = "Download/$subfolder/...",
                        timestampText = queuedLabel,
                        jobId = jobId,
                        sourcePaths = files.mapNotNull { it.cachedPath },
                        outputBaseName = cleanCustomName.ifBlank { "${firstBase}_concat_${files.size}" },
                        videoAction = com.omniformat.app.domain.model.VideoTaskAction.CONCAT_MEDIA
                    )
                )
            }

            isMultiImageToPdf -> {
                val totalSize = files.sumOf { it.sizeBytes }
                val firstBase = files.first().displayName.substringBeforeLast('.')
                listOf(
                    ConversionTask(
                        id = UUID.randomUUID().toString(),
                        sourceName = s.batchImagePdfSourceName(files.first().displayName, files.size),
                        sourceFormat = files.first().format,
                        targetFormat = FileFormat.PDF,
                        quality = quality,
                        fileSizeText = UriCacheRepository.formatBytes(totalSize),
                        progress = 0f,
                        status = TaskStatus.QUEUED,
                        outputDisplayPath = "Download/$subfolder/...",
                        timestampText = queuedLabel,
                        jobId = jobId,
                        sourcePaths = files.mapNotNull { it.cachedPath },
                        outputBaseName = cleanCustomName.ifBlank { "${firstBase}_merged_${files.size}p" },
                        isMergedPdf = true,
                        imageEditOptions = imageEditOptions
                    )
                )
            }

            isArchivePack -> {
                val totalSize = files.sumOf { it.sizeBytes }
                val firstBase = files.first().displayName.substringBeforeLast('.')
                val folderRoot = files.firstNotNullOfOrNull { it.relativePath?.substringBefore('/') }
                val packSourceLabel = if (!folderRoot.isNullOrBlank()) {
                    s.batchFolderArchiveSourceName(folderRoot, files.size)
                } else {
                    s.batchFilesArchiveSourceName(files.first().displayName, files.size)
                }
                listOf(
                    ConversionTask(
                        id = UUID.randomUUID().toString(),
                        sourceName = packSourceLabel,
                        sourceFormat = files.first().format,
                        targetFormat = target,
                        quality = quality,
                        fileSizeText = UriCacheRepository.formatBytes(totalSize),
                        progress = 0f,
                        status = TaskStatus.QUEUED,
                        outputDisplayPath = "Download/$subfolder/...",
                        timestampText = queuedLabel,
                        jobId = jobId,
                        sourcePaths = files.mapNotNull { it.cachedPath },
                        archiveEntryNames = files.map { it.relativePath ?: it.displayName },
                        outputBaseName = cleanCustomName.ifBlank {
                            folderRoot ?: "${firstBase}_pack_${files.size}"
                        },
                        isArchivePack = true,
                        archivePassword = archivePassword
                    )
                )
            }

            else -> {
                val targetList = if (isVideoSubtitleExtract) files.filter { it.format.category == MediaCategory.VIDEO } else files
                val batchDateStamp = com.omniformat.app.domain.model.OutputNameTemplate.todayDateStamp()
                targetList.mapIndexed { idx, file ->
                    val effectiveTarget = if (isExtractArchive) file.format else target
                    val resolvedBaseName = com.omniformat.app.domain.model.OutputNameTemplate.resolveBaseName(
                        templateOrCustomName = cleanCustomName,
                        originalDisplayName = file.displayName,
                        targetFormat = effectiveTarget,
                        indexOneBased = idx + 1,
                        totalCount = targetList.size,
                        isExtractArchive = isExtractArchive,
                        dateStamp = batchDateStamp
                    )
                    ConversionTask(
                        id = UUID.randomUUID().toString(),
                        sourceName = file.displayName,
                        sourceFormat = file.format,
                        targetFormat = effectiveTarget,
                        quality = quality,
                        fileSizeText = file.sizeFormatted,
                        sourceSizeBytes = file.sizeBytes,
                        progress = 0f,
                        status = TaskStatus.QUEUED,
                        outputDisplayPath = "Download/$subfolder/...",
                        timestampText = queuedLabel,
                        jobId = jobId,
                        sourcePaths = listOfNotNull(file.cachedPath),
                        outputBaseName = resolvedBaseName,
                        isExtractArchive = isExtractArchive,
                        archiveSelectedEntries = if (isExtractArchive &&
                            targetList.size == 1 &&
                            state.toolArchiveEntries.isNotEmpty() &&
                            state.toolArchiveSelectedPaths.size < state.toolArchiveEntries.size
                        ) {
                            state.toolArchiveSelectedPaths.toList()
                        } else {
                            emptyList()
                        },
                        isLivePhotoExtract = isLivePhotoExtract,
                        videoAction = videoAction,
                        videoTargetHeight = state.toolVideoTargetHeight,
                        videoTargetSizeMb = if (activeTool == ToolWorkspaceId.WORKFLOW_VIDEO_COMPRESS) state.toolVideoTargetSizeMb else 0f,
                        videoSubtitleBurnIn = state.toolVideoSubtitleBurnIn,
                        mediaTrimStartMs = if (activeTool == ToolWorkspaceId.WORKFLOW_MEDIA_TRIM) state.toolMediaTrimStartMs else 0L,
                        mediaTrimEndMs = if (activeTool == ToolWorkspaceId.WORKFLOW_MEDIA_TRIM) state.toolMediaTrimEndMs else 0L,
                        mediaTrimAccurate = activeTool == ToolWorkspaceId.WORKFLOW_MEDIA_TRIM && state.toolMediaTrimAccurate,
                        animatedFps = if (fromToolWorkspace &&
                            effectiveTarget in setOf(FileFormat.GIF, FileFormat.APNG, FileFormat.WEBP) &&
                            (activeTool == ToolWorkspaceId.WORKFLOW_VIDEO_GIF || file.format.category == MediaCategory.VIDEO)
                        ) {
                            state.toolAnimatedFps
                        } else {
                            0
                        },
                        animatedMaxWidth = if (fromToolWorkspace &&
                            effectiveTarget in setOf(FileFormat.GIF, FileFormat.APNG, FileFormat.WEBP) &&
                            (activeTool == ToolWorkspaceId.WORKFLOW_VIDEO_GIF || file.format.category == MediaCategory.VIDEO)
                        ) {
                            state.toolAnimatedMaxWidth
                        } else {
                            0
                        },
                        mediaSpeed = if (fromToolWorkspace &&
                            activeTool in setOf(
                                ToolWorkspaceId.CATEGORY_AUDIO,
                                ToolWorkspaceId.CATEGORY_VIDEO,
                                ToolWorkspaceId.WORKFLOW_EXTRACT_AUDIO,
                                ToolWorkspaceId.WORKFLOW_MEDIA_TRIM
                            ) &&
                            effectiveTarget.category in setOf(MediaCategory.AUDIO, MediaCategory.VIDEO)
                        ) {
                            state.toolMediaSpeed
                        } else {
                            1.0f
                        },
                        mediaVolumePercent = if (fromToolWorkspace &&
                            activeTool in setOf(
                                ToolWorkspaceId.CATEGORY_AUDIO,
                                ToolWorkspaceId.CATEGORY_VIDEO,
                                ToolWorkspaceId.WORKFLOW_EXTRACT_AUDIO,
                                ToolWorkspaceId.WORKFLOW_MEDIA_TRIM
                            ) &&
                            effectiveTarget.category in setOf(MediaCategory.AUDIO, MediaCategory.VIDEO)
                        ) {
                            state.toolMediaVolumePercent
                        } else {
                            100
                        },
                        audioFadeInSec = if (fromToolWorkspace &&
                            activeTool in setOf(
                                ToolWorkspaceId.CATEGORY_AUDIO,
                                ToolWorkspaceId.WORKFLOW_EXTRACT_AUDIO,
                                ToolWorkspaceId.WORKFLOW_MEDIA_TRIM
                            ) &&
                            effectiveTarget.category in setOf(MediaCategory.AUDIO, MediaCategory.VIDEO)
                        ) {
                            state.toolAudioFadeInSec
                        } else {
                            0f
                        },
                        audioFadeOutSec = if (fromToolWorkspace &&
                            activeTool in setOf(
                                ToolWorkspaceId.CATEGORY_AUDIO,
                                ToolWorkspaceId.WORKFLOW_EXTRACT_AUDIO,
                                ToolWorkspaceId.WORKFLOW_MEDIA_TRIM
                            ) &&
                            effectiveTarget.category in setOf(MediaCategory.AUDIO, MediaCategory.VIDEO)
                        ) {
                            state.toolAudioFadeOutSec
                        } else {
                            0f
                        },
                        audioNormalizeLoudness = fromToolWorkspace &&
                            activeTool in setOf(
                                ToolWorkspaceId.CATEGORY_AUDIO,
                                ToolWorkspaceId.WORKFLOW_EXTRACT_AUDIO,
                                ToolWorkspaceId.WORKFLOW_MEDIA_TRIM
                            ) &&
                            effectiveTarget.category in setOf(MediaCategory.AUDIO, MediaCategory.VIDEO) &&
                            state.toolAudioNormalizeLoudness,
                        audioDenoise = fromToolWorkspace &&
                            activeTool in setOf(
                                ToolWorkspaceId.CATEGORY_AUDIO,
                                ToolWorkspaceId.CATEGORY_VIDEO,
                                ToolWorkspaceId.WORKFLOW_EXTRACT_AUDIO,
                                ToolWorkspaceId.WORKFLOW_MEDIA_TRIM
                            ) &&
                            effectiveTarget.category in setOf(MediaCategory.AUDIO, MediaCategory.VIDEO) &&
                            state.toolAudioDenoise,
                        videoRotation = if (fromToolWorkspace &&
                            activeTool in setOf(
                                ToolWorkspaceId.CATEGORY_VIDEO,
                                ToolWorkspaceId.WORKFLOW_VIDEO_COMPRESS,
                                ToolWorkspaceId.WORKFLOW_MEDIA_TRIM
                            ) &&
                            effectiveTarget.category == MediaCategory.VIDEO
                        ) {
                            state.toolVideoRotation
                        } else {
                            com.omniformat.app.domain.model.VideoRotationOption.NONE
                        },
                        videoCropAspect = if (fromToolWorkspace &&
                            activeTool in setOf(
                                ToolWorkspaceId.CATEGORY_VIDEO,
                                ToolWorkspaceId.WORKFLOW_VIDEO_COMPRESS,
                                ToolWorkspaceId.WORKFLOW_MEDIA_TRIM
                            ) &&
                            effectiveTarget.category == MediaCategory.VIDEO
                        ) {
                            state.toolVideoCropAspect
                        } else {
                            com.omniformat.app.domain.model.VideoCropAspect.NONE
                        },
                        archivePassword = archivePassword,
                        enableScannedPdfOcr = !isExtractArchive &&
                            file.format == FileFormat.PDF &&
                            target in com.omniformat.app.ui.components.PDF_OCR_ELIGIBLE_TARGETS &&
                            scannedPdfOcr,
                        ocrScript = ocrScript,
                        imageEditOptions = if (!isExtractArchive && file.format.category == MediaCategory.IMAGE) {
                            imageEditOptions
                        } else {
                            com.omniformat.app.domain.model.ImageEditOptions()
                        }
                    )
                }
            }
        }

        if (fromToolWorkspace) {
            workspaceSessionId.incrementAndGet()
            activeToolImportCount.set(0)
        }

        _uiState.update { current ->
            if (fromToolWorkspace) {
                current.resetToolWorkspace().copy(
                    selectedTab = OmniTab.HOME,
                    bannerEvent = newBanner(strings().toolWsEnqueuedBanner)
                )
            } else {
                current.copy(
                    showConfigSheet = false,
                    showQuickShareSheet = false,
                    pendingImportFiles = emptyList(),
                    extractArchiveSelected = false,
                    customOutputName = "",
                    homeArchivePassword = "",
                    homeImageEditOptions = com.omniformat.app.domain.model.ImageEditOptions(),
                    homeEnableScannedPdfOcr = false,
                    homeOcrScript = com.omniformat.app.domain.model.OcrScript.CHINESE
                )
            }
        }

        viewModelScope.launch {
            taskRepository.insertAll(newTasks)
            workScheduler.enqueue(jobId)
        }
    }

    private fun deleteUnreferencedStaged(paths: List<String>) {
        if (paths.isEmpty()) return
        viewModelScope.launch {
            val state = _uiState.value
            val protectedPaths = (
                retainedTaskSourcePaths() +
                    state.pendingImportFiles.mapNotNull { it.cachedPath } +
                    state.toolStagedFiles.mapNotNull { it.cachedPath } +
                    state.pipelineStagedFiles.mapNotNull { it.cachedPath } +
                    listOfNotNull(state.toolPdfSignImagePath.takeIf { it.isNotBlank() })
                ).toSet()
            uriCacheRepository.deleteStaged(paths.filterNot { it in protectedPaths })
            refreshCacheSize()
        }
    }

    private suspend fun refreshCacheSize() {
        val text = uriCacheRepository.getCacheSizeText()
        _uiState.update { it.copy(cacheSizeText = text) }
    }
}
