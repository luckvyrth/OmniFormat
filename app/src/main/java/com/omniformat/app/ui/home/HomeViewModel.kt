package com.omniformat.app.ui.home

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.omniformat.app.data.engine.ArchiveConverter
import com.omniformat.app.data.engine.ArchiveEntryInfo
import com.omniformat.app.data.engine.ArchiveEntryPreview
import com.omniformat.app.data.engine.DocumentSuiteEngine
import com.omniformat.app.data.engine.FileInspectionReport
import com.omniformat.app.data.engine.FilePrivacyReport
import com.omniformat.app.data.engine.MediaFileInspector
import com.omniformat.app.data.engine.OfflineBackupEngine
import com.omniformat.app.data.engine.PdfToolbox
import com.omniformat.app.data.engine.PrivacySecurityEngine
import com.omniformat.app.data.engine.VideoToolbox
import com.omniformat.app.data.history.PipelineRepository
import com.omniformat.app.data.history.RecipeRepository
import com.omniformat.app.data.history.SavedSignatureItem
import com.omniformat.app.data.history.SavedSignatureRepository
import com.omniformat.app.data.history.TaskRepository
import com.omniformat.app.data.io.ImportBatchResult
import com.omniformat.app.data.io.MediaStoreOutputWriter
import com.omniformat.app.data.io.UriCacheRepository
import com.omniformat.app.data.preferences.UserPreferencesRepository
import com.omniformat.app.domain.model.A4LayoutMode
import com.omniformat.app.domain.model.A4MarginPreset
import com.omniformat.app.domain.model.AccentPreset
import com.omniformat.app.domain.model.AppLanguage
import com.omniformat.app.domain.model.ColorStyle
import com.omniformat.app.domain.model.ConversionPipeline
import com.omniformat.app.domain.model.ConversionRecipe
import com.omniformat.app.domain.model.ConversionTask
import com.omniformat.app.domain.model.DuotonePreset
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.ImageEditOptions
import com.omniformat.app.domain.model.ImageGridMode
import com.omniformat.app.domain.model.ImportedFileItem
import com.omniformat.app.domain.model.LiquidGlassLevel
import com.omniformat.app.domain.model.MediaCategory
import com.omniformat.app.domain.model.OcrScript
import com.omniformat.app.domain.model.OmniTab
import com.omniformat.app.domain.model.OutputNameTemplate
import com.omniformat.app.domain.model.PdfPageNumberFormat
import com.omniformat.app.domain.model.PdfPageNumberPosition
import com.omniformat.app.domain.model.PdfPagePlanItem
import com.omniformat.app.domain.model.PdfSignDateFormat
import com.omniformat.app.domain.model.PdfSignPageScope
import com.omniformat.app.domain.model.PdfTaskAction
import com.omniformat.app.domain.model.PdfWatermarkOptions
import com.omniformat.app.domain.model.PerspectiveQuad
import com.omniformat.app.domain.model.QualityPreset
import com.omniformat.app.domain.model.RedactionBox
import com.omniformat.app.domain.model.RedactionOp
import com.omniformat.app.domain.model.RedactionStroke
import com.omniformat.app.domain.model.RedactionStyle
import com.omniformat.app.domain.model.RedactionToolMode
import com.omniformat.app.domain.model.ScanEnhanceMode
import com.omniformat.app.domain.model.SliderStyle
import com.omniformat.app.domain.model.StitchOrientation
import com.omniformat.app.domain.model.TaskStatus
import com.omniformat.app.domain.model.ThemeMode
import com.omniformat.app.domain.model.TileStyle
import com.omniformat.app.domain.model.ToolWorkspaceId
import com.omniformat.app.domain.model.ToolWorkspaceSpec
import com.omniformat.app.domain.model.VideoCropAspect
import com.omniformat.app.domain.model.VideoRotationOption
import com.omniformat.app.domain.model.VideoTaskAction
import com.omniformat.app.domain.model.spec
import com.omniformat.app.domain.routing.FormatRouter
import com.omniformat.app.system.OmniQuickWidgetProvider
import com.omniformat.app.system.OmniShortcutManager
import com.omniformat.app.ui.components.PDF_OCR_ELIGIBLE_TARGETS
import com.omniformat.app.ui.components.RouteBPreviewCache
import com.omniformat.app.ui.components.RouteCPreviewCache
import com.omniformat.app.ui.components.resolveQuickShareTargets
import com.omniformat.app.ui.theme.OmniStrings
import com.omniformat.app.ui.theme.OmniThemeState
import com.omniformat.app.ui.theme.stringsForLanguage
import com.omniformat.app.ui.tools.WorkspaceThumbnailCache
import com.omniformat.app.work.ConversionWorkScheduler
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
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
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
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
    val homeImageEditOptions: ImageEditOptions = ImageEditOptions(),
    val homeEnableScannedPdfOcr: Boolean = false,
    val homeOcrScript: OcrScript = OcrScript.CHINESE,
    val selectedQuality: QualityPreset = QualityPreset.RECOMMENDED,
    val isImporting: Boolean = false,
    val showConfigSheet: Boolean = false,
    val showQuickShareSheet: Boolean = false,
    val pipelines: List<ConversionPipeline> = ConversionPipeline.BUILT_IN_PIPELINES,
    val activePipelineForRun: ConversionPipeline? = null,
    val pipelineStagedFiles: List<ImportedFileItem> = emptyList(),
    val showPipelineBuilder: Boolean = false,
    val editingPipeline: ConversionPipeline? = null,
    val isForkingPipeline: Boolean = false,
    val showBackupExportSheet: Boolean = false,
    val pendingBackupRestorePath: String? = null,
    val backupPasswordError: String? = null,
    val isBackupBusy: Boolean = false,
    val appLanguage: AppLanguage = AppLanguage.ZH_CN,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColorEnabled: Boolean = false,
    val accentPreset: AccentPreset = AccentPreset.IOS_BLUE,
    val colorStyle: ColorStyle = ColorStyle.VIVID,
    val customAccentEnabled: Boolean = false,
    val customAccentArgb: Long = UserPreferencesRepository.DEFAULT_CUSTOM_ACCENT_ARGB,
    val hasSavedCustomAccent: Boolean = false,
    val duotonePreset: DuotonePreset? = UserPreferencesRepository.DEFAULT_DUOTONE_PRESET,
    val duotoneSwapped: Boolean = UserPreferencesRepository.DEFAULT_DUOTONE_SWAPPED,
    val duotoneSwappedPresets: Set<DuotonePreset> = setOf(UserPreferencesRepository.DEFAULT_DUOTONE_PRESET),
    val lastDuotonePreset: DuotonePreset = UserPreferencesRepository.DEFAULT_DUOTONE_PRESET,
    val liquidGlassLevel: LiquidGlassLevel = LiquidGlassLevel.STANDARD,
    val cornerRadiusDp: Float = UserPreferencesRepository.DEFAULT_CORNER_RADIUS_DP,
    val tileStyle: TileStyle = TileStyle.STAMP_SLOT,
    val sliderStyle: SliderStyle = SliderStyle.SEA_WAVE,
    val outputSubfolder: String = UserPreferencesRepository.DEFAULT_OUTPUT_SUBFOLDER,
    val widgetHideFilename: Boolean = false,
    val cacheSizeText: String = "0 B",
    val bannerEvent: BannerEvent? = null,
    val activeInspectionReport: FileInspectionReport? = null,
    val isInspectingFile: Boolean = false,
    val activeToolWorkspace: ToolWorkspaceId? = null,
    val toolStagedFiles: List<ImportedFileItem> = emptyList(),
    val toolAvailableTargets: List<FileFormat> = emptyList(),
    val toolSelectedTarget: FileFormat? = null,
    val toolCustomOutputName: String = "",
    val homeArchivePassword: String = "",
    val toolArchivePassword: String = "",
    val toolSelectedQuality: QualityPreset = QualityPreset.RECOMMENDED,
    val toolImageEditOptions: ImageEditOptions = ImageEditOptions(),
    val toolStitchOrientation: StitchOrientation = StitchOrientation.VERTICAL,
    val toolPdfPageCount: Int? = null,
    val toolPdfSplitByChunks: Boolean = false,
    val toolPdfSplitRange: String = "",
    val toolPdfSplitChunkSize: Int = 1,
    val toolPdfPagePlan: List<PdfPagePlanItem> = emptyList(),
    val toolPdfUnlockMode: Boolean = false,
    val toolPdfWatermarkOptions: PdfWatermarkOptions = PdfWatermarkOptions(),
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
    val toolVideoRotation: VideoRotationOption = VideoRotationOption.NONE,
    val toolVideoCropAspect: VideoCropAspect = VideoCropAspect.NONE,
    val toolPdfPageNumberFormat: PdfPageNumberFormat = PdfPageNumberFormat.PAGE_OF_TOTAL,
    val toolPdfPageNumberPosition: PdfPageNumberPosition = PdfPageNumberPosition.BOTTOM_CENTER,
    val toolPdfPageNumberFontSize: Float = 11f,
    val toolPdfPageNumberMarginPt: Float = 24f,
    val toolPdfPageNumberSkipFirst: Boolean = false,
    val toolImageGridMode: ImageGridMode = ImageGridMode.GRID_3X3,
    val toolEnableScannedPdfOcr: Boolean = false,
    val toolOcrScript: OcrScript = OcrScript.CHINESE,
    val toolScanEnhanceMode: ScanEnhanceMode = ScanEnhanceMode.BW_DOCUMENT,
    val toolScanContrastBoost: Float = 1.0f,
    val toolScanPerspectiveQuad: PerspectiveQuad = PerspectiveQuad.FULL,
    val toolA4LayoutMode: A4LayoutMode = A4LayoutMode.INVOICE_2UP,
    val toolA4MarginPreset: A4MarginPreset = A4MarginPreset.STANDARD,
    val toolA4ShowCutLines: Boolean = true,
    val toolA4WatermarkText: String = "",
    val toolPdfSignImagePath: String = "",
    val toolPdfSignPageIndex: Int = 0,
    val toolPdfSignPageScope: PdfSignPageScope = PdfSignPageScope.CURRENT_PAGE,
    val toolPdfSignDateFormat: PdfSignDateFormat = PdfSignDateFormat.NONE,
    val toolPdfSignCenterXRatio: Float = 0.72f,
    val toolPdfSignCenterYRatio: Float = 0.82f,
    val toolPdfSignWidthRatio: Float = 0.28f,
    val savedSignatures: List<SavedSignatureItem> = emptyList(),
    val toolRedactionStyle: RedactionStyle = RedactionStyle.MOSAIC,
    val toolRedactionToolMode: RedactionToolMode = RedactionToolMode.RECTANGLE,
    val toolRedactionBrushWidth: Float = 0.050f,
    val toolRedactionOps: List<RedactionOp> = emptyList(),
    val toolRedactionPageIndex: Int = 0,
    val toolPrivacyReports: List<FilePrivacyReport> = emptyList(),
    val toolPrivacyInspecting: Boolean = false,
    val toolArchiveEntries: List<ArchiveEntryInfo> = emptyList(),
    val toolArchiveSelectedPaths: Set<String> = emptySet(),
    val toolArchiveBrowserLoading: Boolean = false,
    val toolArchiveBrowserError: String? = null,
    val toolArchivePreview: ArchiveEntryPreview? = null,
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

    internal fun applyColorStyle(style: ColorStyle): HomeUiState = copy(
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
        return copy(
            duotonePreset = preset,
            duotoneSwapped = preset in nextSet,
            duotoneSwappedPresets = nextSet,
            lastDuotonePreset = preset,
            dynamicColorEnabled = false,
            customAccentEnabled = false
        )
    }

    internal fun applyDuotoneSwap(): HomeUiState {
        val active = duotonePreset ?: return this
        val nextSet = if (active in duotoneSwappedPresets) duotoneSwappedPresets - active else duotoneSwappedPresets + active
        return copy(duotoneSwapped = active in nextSet, duotoneSwappedPresets = nextSet)
    }

    internal fun applySwitchToSingleColorMode(): HomeUiState = copy(duotonePreset = null)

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
    private val savedStateHandle: SavedStateHandle,
    private val uriCacheRepository: UriCacheRepository,
    private val taskRepository: TaskRepository,
    private val recipeRepository: RecipeRepository,
    private val pipelineRepository: PipelineRepository,
    private val workScheduler: ConversionWorkScheduler,
    private val userPreferencesRepository: UserPreferencesRepository,
    private val mediaStoreOutputWriter: MediaStoreOutputWriter,
    private val pdfToolbox: PdfToolbox,
    private val videoToolbox: VideoToolbox,
    private val documentSuiteEngine: DocumentSuiteEngine,
    private val privacySecurityEngine: PrivacySecurityEngine,
    private val archiveConverter: ArchiveConverter,
    private val savedSignatureRepository: SavedSignatureRepository,
    private val offlineBackupEngine: OfflineBackupEngine,
    private val mediaFileInspector: MediaFileInspector
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        HomeSavedStateBridge.restore(
            savedStateHandle,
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
                widgetHideFilename = userPreferencesRepository.isWidgetHideFilename(),
                lifetimeConvertedCount = userPreferencesRepository.getTotalConvertedCount(),
                lifetimeSavedBytes = userPreferencesRepository.getTotalSavedBytes()
            )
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

    private val settingsAppearanceController = SettingsAppearanceController(
        uiState = _uiState,
        userPreferencesRepository = userPreferencesRepository,
        newBanner = ::newBanner,
        strings = ::strings,
        onLanguageChanged = { language, recipes ->
            val s = stringsForLanguage(language)
            viewModelScope.launch(Dispatchers.IO) {
                OmniShortcutManager.syncDynamicShortcuts(appContext, s, recipes)
                OmniQuickWidgetProvider.requestRefresh(appContext)
            }
        }
    )

    private val pipelineFlowController = PipelineFlowController(
        uiState = _uiState,
        scope = viewModelScope,
        pipelineRepository = pipelineRepository,
        taskRepository = taskRepository,
        uriCacheRepository = uriCacheRepository,
        userPreferencesRepository = userPreferencesRepository,
        workScheduler = workScheduler,
        pipelineSessionId = pipelineSessionId,
        cancelHomeImport = ::cancelHomeImport,
        deleteUnreferencedStaged = ::deleteUnreferencedStaged,
        showBannerMessage = ::showBannerMessage,
        newBanner = ::newBanner,
        strings = ::strings,
        onSavedStateChanged = ::syncSavedState
    )

    private val historyTaskController = HistoryTaskController(
        appContext = appContext,
        uiState = _uiState,
        scope = viewModelScope,
        taskRepository = taskRepository,
        uriCacheRepository = uriCacheRepository,
        workScheduler = workScheduler,
        mediaStoreOutputWriter = mediaStoreOutputWriter,
        mediaFileInspector = mediaFileInspector,
        pipelineSessionId = pipelineSessionId,
        cancelHomeImport = ::cancelHomeImport,
        deleteUnreferencedStaged = ::deleteUnreferencedStaged,
        importUris = { uris, fromExternalShare -> importUris(uris, fromExternalShare = fromExternalShare) },
        openToolWorkspace = ::openToolWorkspace,
        appendToolUris = ::appendToolUris,
        showBannerMessage = ::showBannerMessage,
        newBanner = ::newBanner,
        strings = ::strings
    )

    private fun strings(): OmniStrings =
        stringsForLanguage(userPreferencesRepository.getAppLanguage())

    private fun newBanner(message: String?): BannerEvent? =
        message?.let { BannerEvent(id = bannerCounter.incrementAndGet(), message = it) }

    private fun cancelHomeImport() {
        homeImportToken.incrementAndGet()
        homeImportJob?.cancel()
    }

    private fun syncSavedState() {
        HomeSavedStateBridge.save(savedStateHandle, _uiState.value)
    }

    private inline fun updateAndSyncSavedState(transform: (HomeUiState) -> HomeUiState) {
        val next = _uiState.updateAndGet(transform)
        HomeSavedStateBridge.save(savedStateHandle, next)
    }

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

    // ---- Pipeline delegation ----
    fun openPipelineRunner(pipeline: ConversionPipeline) = pipelineFlowController.openPipelineRunner(pipeline)
    fun dismissPipelineRunner() = pipelineFlowController.dismissPipelineRunner()
    fun openPipelineBuilder(initialPipeline: ConversionPipeline? = null, fork: Boolean = false) =
        pipelineFlowController.openPipelineBuilder(initialPipeline, fork)
    fun dismissPipelineBuilder() = pipelineFlowController.dismissPipelineBuilder()
    fun saveCustomPipeline(pipeline: ConversionPipeline) = pipelineFlowController.saveCustomPipeline(pipeline)
    fun deleteCustomPipeline(pipelineId: String) = pipelineFlowController.deleteCustomPipeline(pipelineId)
    fun removePipelineStagedFile(index: Int) = pipelineFlowController.removePipelineStagedFile(index)
    fun stagePipelineUris(uris: List<Uri>) = pipelineFlowController.stagePipelineUris(uris)
    fun runActivePipeline(watermarkOverride: String, pdfPassword: String, zipPassword: String) =
        pipelineFlowController.runActivePipeline(watermarkOverride, pdfPassword, zipPassword)
    fun applyQuickSharePipeline(pipeline: ConversionPipeline) =
        pipelineFlowController.applyQuickSharePipeline(pipeline)

    // ---- Offline backup ----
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
            val tempZip = File(appContext.cacheDir, "omni_backup_tmp_${UUID.randomUUID()}.zip")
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
            val tempZip = File(appContext.cacheDir, "omni_restore_in_${UUID.randomUUID()}.zip")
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
                    val prevPath = _uiState.value.pendingBackupRestorePath
                    if (!prevPath.isNullOrBlank()) runCatching { File(prevPath).delete() }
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
        val file = File(path)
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
            runCatching { File(oldPath).delete() }
        }
    }

    private suspend fun executeRestoreFromStagedZip(
        backupFile: File,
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
                _uiState.update { it.copy(isBackupBusy = false, backupPasswordError = msg) }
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

    private fun reloadAppearancePreferencesIntoState() =
        settingsAppearanceController.reloadAppearancePreferencesIntoState()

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
                        resolveQuickShareTargets(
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

                updateAndSyncSavedState {
                    it.copy(
                        isImporting = false,
                        pendingImportFiles = result.imported,
                        availableTargetFormats = targets,
                        selectedTargetFormat = defaultTarget,
                        extractArchiveSelected = allArchives && preferredTarget == null,
                        homeImageEditOptions = ImageEditOptions(),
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
                homeImageEditOptions = ImageEditOptions(),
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
                result = ImportBatchResult(incoming, emptyList()),
                allowAnyForArchivePack = spec.isArchivePackWorkspace
            )
        }
    }

    fun selectTab(tab: OmniTab) {
        updateAndSyncSavedState { it.copy(selectedTab = tab) }
        if (tab == OmniTab.SETTINGS) {
            viewModelScope.launch { refreshCacheSize() }
        }
    }

    fun selectTargetFormat(format: FileFormat) = _uiState.update { it.copy(selectedTargetFormat = format, extractArchiveSelected = false) }
    fun selectHomeExtractArchive(selected: Boolean) = _uiState.update { it.copy(extractArchiveSelected = selected) }
    fun updateHomeCustomOutputName(name: String) = _uiState.update { it.copy(customOutputName = name) }
    fun updateToolCustomOutputName(name: String) = _uiState.update { it.copy(toolCustomOutputName = name) }
    fun updateHomeArchivePassword(password: String) = _uiState.update { it.copy(homeArchivePassword = password) }
    fun updateToolArchivePassword(password: String) = _uiState.update { it.copy(toolArchivePassword = password) }

    fun updateHomeImageEditOptions(transform: (ImageEditOptions) -> ImageEditOptions) {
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

    fun updateToolImageEditOptions(transform: (ImageEditOptions) -> ImageEditOptions) {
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

    fun selectToolStitchOrientation(orientation: StitchOrientation) = _uiState.update { it.copy(toolStitchOrientation = orientation) }

    fun selectToolPdfSplitMode(byChunks: Boolean) {
        updateAndSyncSavedState { state ->
            val nextTarget = if (byChunks) FileFormat.ZIP else FileFormat.PDF
            state.copy(
                toolPdfSplitByChunks = byChunks,
                toolSelectedTarget = nextTarget.takeIf { it in state.toolAvailableTargets } ?: state.toolSelectedTarget
            )
        }
    }

    fun updateToolPdfSplitRange(range: String) = updateAndSyncSavedState { it.copy(toolPdfSplitRange = range) }
    fun updateToolPdfSplitChunkSize(size: Int) = _uiState.update { it.copy(toolPdfSplitChunkSize = size.coerceAtLeast(1)) }
    fun selectQuality(quality: QualityPreset) = updateAndSyncSavedState { it.copy(selectedQuality = quality) }
    fun selectToolVideoTargetHeight(height: Int) = _uiState.update { it.copy(toolVideoTargetHeight = height.coerceIn(360, 2160)) }
    fun updateToolVideoTargetSizeMb(sizeMb: Float) = _uiState.update { it.copy(toolVideoTargetSizeMb = sizeMb.coerceIn(0f, 4096f)) }
    fun selectToolVideoSubtitleBurnIn(burnIn: Boolean) = _uiState.update { it.copy(toolVideoSubtitleBurnIn = burnIn) }
    fun toggleHomeScannedPdfOcr(enabled: Boolean) = _uiState.update { it.copy(homeEnableScannedPdfOcr = enabled) }
    fun selectHomeOcrScript(script: OcrScript) = _uiState.update { it.copy(homeOcrScript = script) }
    fun toggleToolScannedPdfOcr(enabled: Boolean) = _uiState.update { it.copy(toolEnableScannedPdfOcr = enabled) }
    fun selectToolOcrScript(script: OcrScript) = updateAndSyncSavedState { it.copy(toolOcrScript = script) }

    fun dismissConfigSheet() {
        cancelHomeImport()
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
                homeImageEditOptions = ImageEditOptions(),
                homeEnableScannedPdfOcr = false,
                homeOcrScript = OcrScript.CHINESE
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

    // ---- Appearance & Settings delegation ----
    fun toggleDynamicColor(enabled: Boolean) = settingsAppearanceController.toggleDynamicColor(enabled)
    fun selectLiquidGlassLevel(level: LiquidGlassLevel) = settingsAppearanceController.selectLiquidGlassLevel(level)
    fun selectAppLanguage(language: AppLanguage) = settingsAppearanceController.selectAppLanguage(language)
    fun selectThemeMode(mode: ThemeMode) = settingsAppearanceController.selectThemeMode(mode)
    fun selectAccentPreset(preset: AccentPreset) = settingsAppearanceController.selectAccentPreset(preset)
    fun selectColorStyle(style: ColorStyle) = settingsAppearanceController.selectColorStyle(style)
    fun selectCustomAccentColor(argb: Long) = settingsAppearanceController.selectCustomAccentColor(argb)
    fun selectDuotonePreset(preset: DuotonePreset) = settingsAppearanceController.selectDuotonePreset(preset)
    fun toggleDuotoneSwap() = settingsAppearanceController.toggleDuotoneSwap()
    fun switchToSingleColorTheme() = settingsAppearanceController.switchToSingleColorTheme()
    fun switchToDuotoneTheme() = settingsAppearanceController.switchToDuotoneTheme()
    fun updateCornerRadius(radiusDp: Float) = settingsAppearanceController.updateCornerRadius(radiusDp)
    fun selectTileStyle(style: TileStyle) = settingsAppearanceController.selectTileStyle(style)
    fun selectSliderStyle(style: SliderStyle) = settingsAppearanceController.selectSliderStyle(style)
    fun saveOutputSubfolder(rawFolder: String) = settingsAppearanceController.saveOutputSubfolder(rawFolder)
    fun setWidgetHideFilename(hide: Boolean) = settingsAppearanceController.setWidgetHideFilename(hide)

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

    fun clearBannerMessage() = _uiState.update { it.copy(bannerEvent = null) }
    fun showBannerMessage(message: String) = _uiState.update { it.copy(bannerEvent = newBanner(message)) }

    // ---- History, handoffs & inspection delegation ----
    fun cancelActiveTask(task: ConversionTask) = historyTaskController.cancelActiveTask(task)
    fun deleteHistoryTask(taskId: String) = historyTaskController.deleteHistoryTask(taskId)
    fun retryFailedTask(task: ConversionTask) = historyTaskController.retryFailedTask(task)
    fun continueTaskToGeneralConvert(task: ConversionTask) = historyTaskController.continueTaskToGeneralConvert(task)
    fun continueTaskToWorkspace(task: ConversionTask, toolId: ToolWorkspaceId) =
        historyTaskController.continueTaskToWorkspace(task, toolId)
    fun continueTaskToPipeline(task: ConversionTask, pipeline: ConversionPipeline) =
        historyTaskController.continueTaskToPipeline(task, pipeline)
    fun renameCompletedTask(task: ConversionTask, newBaseName: String) =
        historyTaskController.renameCompletedTask(task, newBaseName)
    fun clearHistoryRecords() = historyTaskController.clearHistoryRecords()
    fun deleteHistoryTasks(ids: Set<String>) = historyTaskController.deleteHistoryTasks(ids)
    fun inspectTaskFile(task: ConversionTask) = historyTaskController.inspectTaskFile(task)
    fun dismissFileInspection() = historyTaskController.dismissFileInspection()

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
            ImageEditOptions(stripExif = true)
        } else {
            ImageEditOptions()
        },
        toolStitchOrientation = StitchOrientation.VERTICAL,
        toolPdfPageCount = null,
        toolPdfSplitByChunks = false,
        toolPdfSplitRange = "",
        toolPdfSplitChunkSize = 1,
        toolPdfPagePlan = emptyList(),
        toolPdfUnlockMode = false,
        toolPdfWatermarkOptions = PdfWatermarkOptions(text = strings().track1.pdfWatermarkDefaultText),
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
        toolVideoRotation = VideoRotationOption.NONE,
        toolVideoCropAspect = VideoCropAspect.NONE,
        toolPdfPageNumberFormat = PdfPageNumberFormat.PAGE_OF_TOTAL,
        toolPdfPageNumberPosition = PdfPageNumberPosition.BOTTOM_CENTER,
        toolPdfPageNumberFontSize = 11f,
        toolPdfPageNumberMarginPt = 24f,
        toolPdfPageNumberSkipFirst = false,
        toolImageGridMode = ImageGridMode.GRID_3X3,
        toolEnableScannedPdfOcr = false,
        toolOcrScript = OcrScript.CHINESE,
        toolScanEnhanceMode = ScanEnhanceMode.BW_DOCUMENT,
        toolScanContrastBoost = 1.0f,
        toolScanPerspectiveQuad = PerspectiveQuad.FULL,
        toolA4LayoutMode = A4LayoutMode.INVOICE_2UP,
        toolA4MarginPreset = A4MarginPreset.STANDARD,
        toolA4ShowCutLines = true,
        toolA4WatermarkText = "",
        toolPdfSignImagePath = if (toolId == ToolWorkspaceId.WORKFLOW_PDF_SIGN) {
            savedSignatures.firstOrNull()?.path.orEmpty()
        } else {
            ""
        },
        toolPdfSignPageIndex = 0,
        toolPdfSignPageScope = PdfSignPageScope.CURRENT_PAGE,
        toolPdfSignDateFormat = PdfSignDateFormat.NONE,
        toolPdfSignCenterXRatio = 0.72f,
        toolPdfSignCenterYRatio = 0.82f,
        toolPdfSignWidthRatio = 0.28f,
        toolRedactionStyle = RedactionStyle.MOSAIC,
        toolRedactionToolMode = RedactionToolMode.RECTANGLE,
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
        updateAndSyncSavedState {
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
        updateAndSyncSavedState { state ->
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
                toolPdfWatermarkOptions = PdfWatermarkOptions(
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
            _uiState.update { it.copy(bannerEvent = newBanner(deletedMsg)) }
        }
    }

    fun closeToolWorkspace() {
        workspaceSessionId.incrementAndGet()
        activeToolImportCount.set(0)
        val dropped = _uiState.value.toolStagedFiles.mapNotNull { it.cachedPath } +
            listOfNotNull(_uiState.value.toolPdfSignImagePath.takeIf { it.isNotBlank() })
        WorkspaceThumbnailCache.evict(dropped)
        RouteBPreviewCache.clear()
        RouteCPreviewCache.clear()
        archiveProbeJob?.cancel()
        archivePreviewJob?.cancel()
        metadataInspectJob?.cancel()
        updateAndSyncSavedState { it.resetToolWorkspace() }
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
                runCatching { pdfToolbox.probePageCount(File(path)) }.getOrNull()
            }
        } else null

        val probedDurationMs = if (spec.id == ToolWorkspaceId.WORKFLOW_MEDIA_TRIM) {
            val probeSource = accepted.first()
            probeSource.cachedPath?.let { path ->
                runCatching { videoToolbox.probeMediaDurationMs(File(path)) }.getOrNull()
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

        updateAndSyncSavedState { state ->
            if (workspaceSessionId.get() != sessionId || state.activeToolWorkspace != spec.id) {
                discardedSession = true
                return@updateAndSyncSavedState state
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
                return@updateAndSyncSavedState state.copy(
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
                List(probedPages) { idx -> PdfPagePlanItem(originalPageIndex = idx, rotationDegrees = 0) }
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
        updateAndSyncSavedState {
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
                toolScanPerspectiveQuad = if (resetScanQuad) PerspectiveQuad.FULL else it.toolScanPerspectiveQuad,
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
                    val pages = runCatching { pdfToolbox.probePageCount(File(path)) }.getOrNull()
                    if (pages != null && workspaceSessionId.get() == sessionId) {
                        updateAndSyncSavedState { st ->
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
                    PerspectiveQuad.FULL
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
        updateAndSyncSavedState {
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
                toolPdfPagePlan = List(total) { idx -> PdfPagePlanItem(originalPageIndex = idx, rotationDegrees = 0) }
            )
        }
    }

    fun selectToolPdfUnlockMode(unlock: Boolean) = _uiState.update { it.copy(toolPdfUnlockMode = unlock) }

    fun updateToolPdfWatermarkOptions(transform: (PdfWatermarkOptions) -> PdfWatermarkOptions) =
        _uiState.update { it.copy(toolPdfWatermarkOptions = transform(it.toolPdfWatermarkOptions)) }

    fun updateToolMediaTrimRange(startMs: Long, endMs: Long) {
        _uiState.update { state ->
            val maxDur = if (state.toolMediaDurationMs > 0L) state.toolMediaDurationMs.coerceAtLeast(1000L) else 86_400_000L
            val safeStart = startMs.coerceIn(0L, (maxDur - 100L).coerceAtLeast(0L))
            val safeEnd = endMs.coerceIn(safeStart + 100L, maxDur)
            state.copy(toolMediaTrimStartMs = safeStart, toolMediaTrimEndMs = safeEnd)
        }
    }

    fun selectToolMediaTrimAccurate(accurate: Boolean) = _uiState.update { it.copy(toolMediaTrimAccurate = accurate) }
    fun updateToolAnimatedFps(fps: Int) = _uiState.update { it.copy(toolAnimatedFps = fps.coerceIn(5, 24)) }
    fun updateToolAnimatedMaxWidth(width: Int) = _uiState.update { it.copy(toolAnimatedMaxWidth = width.coerceIn(240, 1080)) }
    fun updateToolMediaSpeed(speed: Float) = _uiState.update { it.copy(toolMediaSpeed = speed.coerceIn(0.5f, 2.0f)) }
    fun updateToolMediaVolumePercent(percent: Int) = _uiState.update { it.copy(toolMediaVolumePercent = percent.coerceIn(0, 200)) }
    fun updateToolAudioFadeInSec(sec: Float) = _uiState.update { it.copy(toolAudioFadeInSec = sec.coerceIn(0f, 5f)) }
    fun updateToolAudioFadeOutSec(sec: Float) = _uiState.update { it.copy(toolAudioFadeOutSec = sec.coerceIn(0f, 5f)) }
    fun toggleToolAudioNormalizeLoudness(enabled: Boolean) = _uiState.update { it.copy(toolAudioNormalizeLoudness = enabled) }
    fun toggleToolAudioDenoise(enabled: Boolean) = _uiState.update { it.copy(toolAudioDenoise = enabled) }
    fun selectToolVideoRotation(rotation: VideoRotationOption) = _uiState.update { it.copy(toolVideoRotation = rotation) }
    fun selectToolVideoCropAspect(aspect: VideoCropAspect) = _uiState.update { it.copy(toolVideoCropAspect = aspect) }
    fun selectToolPdfPageNumberFormat(format: PdfPageNumberFormat) = updateAndSyncSavedState { it.copy(toolPdfPageNumberFormat = format) }
    fun selectToolPdfPageNumberPosition(position: PdfPageNumberPosition) = updateAndSyncSavedState { it.copy(toolPdfPageNumberPosition = position) }
    fun updateToolPdfPageNumberFontSize(pt: Float) = _uiState.update { it.copy(toolPdfPageNumberFontSize = pt.coerceIn(8f, 20f)) }
    fun updateToolPdfPageNumberMarginPt(pt: Float) = _uiState.update { it.copy(toolPdfPageNumberMarginPt = pt.coerceIn(12f, 48f)) }
    fun toggleToolPdfPageNumberSkipFirst(skip: Boolean) = updateAndSyncSavedState { it.copy(toolPdfPageNumberSkipFirst = skip) }
    fun selectToolImageGridMode(mode: ImageGridMode) = updateAndSyncSavedState { it.copy(toolImageGridMode = mode) }
    fun selectToolScanEnhanceMode(mode: ScanEnhanceMode) = updateAndSyncSavedState { it.copy(toolScanEnhanceMode = mode) }
    fun updateToolScanContrastBoost(boost: Float) = _uiState.update { it.copy(toolScanContrastBoost = boost.coerceIn(0.65f, 1.45f)) }
    fun updateToolScanPerspectiveQuad(quad: PerspectiveQuad) = _uiState.update { it.copy(toolScanPerspectiveQuad = quad) }
    fun selectToolA4LayoutMode(mode: A4LayoutMode) = updateAndSyncSavedState { it.copy(toolA4LayoutMode = mode) }
    fun selectToolA4MarginPreset(preset: A4MarginPreset) = _uiState.update { it.copy(toolA4MarginPreset = preset) }
    fun toggleToolA4ShowCutLines(show: Boolean) = _uiState.update { it.copy(toolA4ShowCutLines = show) }
    fun updateToolA4WatermarkText(text: String) = _uiState.update { it.copy(toolA4WatermarkText = text.take(48)) }

    fun updateToolPdfSignPageIndex(index: Int) {
        _uiState.update { state ->
            val maxIdx = ((state.toolPdfPageCount ?: 1) - 1).coerceAtLeast(0)
            state.copy(toolPdfSignPageIndex = index.coerceIn(0, maxIdx))
        }
    }

    fun selectToolPdfSignScope(scope: PdfSignPageScope) = _uiState.update { it.copy(toolPdfSignPageScope = scope) }
    fun selectToolPdfSignDateFormat(format: PdfSignDateFormat) = _uiState.update { it.copy(toolPdfSignDateFormat = format) }

    fun updateToolPdfSignPlacement(centerXRatio: Float, centerYRatio: Float) {
        _uiState.update {
            it.copy(
                toolPdfSignCenterXRatio = centerXRatio.coerceIn(0.05f, 0.95f),
                toolPdfSignCenterYRatio = centerYRatio.coerceIn(0.05f, 0.95f)
            )
        }
    }

    fun updateToolPdfSignWidthRatio(widthRatio: Float) =
        _uiState.update { it.copy(toolPdfSignWidthRatio = widthRatio.coerceIn(0.10f, 0.65f)) }

    fun setToolPdfSignImagePath(path: String) {
        if (path.isBlank()) return
        val sessionId = workspaceSessionId.get()
        viewModelScope.launch {
            val savedItem = savedSignatureRepository.saveSignatureFromFile(File(path))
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
        if (path.isBlank() || !File(path).exists()) return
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

    fun selectToolRedactionStyle(style: RedactionStyle) = _uiState.update { it.copy(toolRedactionStyle = style) }
    fun selectToolRedactionToolMode(mode: RedactionToolMode) = _uiState.update { it.copy(toolRedactionToolMode = mode) }
    fun selectToolRedactionBrushWidth(widthRatio: Float) =
        _uiState.update { it.copy(toolRedactionBrushWidth = widthRatio.coerceIn(0.015f, 0.14f)) }

    fun updateToolRedactionPageIndex(index: Int) {
        _uiState.update { state ->
            val maxIdx = ((state.toolPdfPageCount ?: 1) - 1).coerceAtLeast(0)
            state.copy(toolRedactionPageIndex = index.coerceIn(0, maxIdx))
        }
    }

    fun addToolRedactionBox(box: RedactionBox) {
        val clean = box.normalized()
        if (!clean.isMeaningful) return
        _uiState.update { state ->
            state.copy(toolRedactionOps = (state.toolRedactionOps + RedactionOp.BoxOp(clean)).takeLast(140))
        }
    }

    fun addToolRedactionStroke(stroke: RedactionStroke) {
        if (!stroke.isMeaningful) return
        _uiState.update { state ->
            state.copy(toolRedactionOps = (state.toolRedactionOps + RedactionOp.StrokeOp(stroke)).takeLast(140))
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
                    sourceFile = File(p),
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

    fun clearAllToolArchiveEntries() = _uiState.update { it.copy(toolArchiveSelectedPaths = emptySet()) }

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
                    sourceFile = File(path),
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
                sourceFile = File(path),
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
        updateAndSyncSavedState { state ->
            if (state.activeToolWorkspace == ToolWorkspaceId.WORKFLOW_PDF_SPLIT) {
                state.copy(toolSelectedTarget = format, toolPdfSplitByChunks = (format == FileFormat.ZIP))
            } else {
                state.copy(toolSelectedTarget = format)
            }
        }
    }

    fun selectToolQuality(quality: QualityPreset) = updateAndSyncSavedState { it.copy(toolSelectedQuality = quality) }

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
            if (sigPath.isBlank() || !File(sigPath).exists()) {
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
        enqueueConversion(files = files, target = target, quality = state.toolSelectedQuality, fromToolWorkspace = true)
    }

    fun startConversion() {
        val state = _uiState.value
        val files = state.pendingImportFiles
        if (files.isEmpty()) return
        val target = if (state.extractArchiveSelected) files.first().format else state.selectedTargetFormat ?: return
        enqueueConversion(files = files, target = target, quality = state.selectedQuality, fromToolWorkspace = false)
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
            isVideoSubtitleMerge -> VideoTaskAction.MERGE_SUBTITLE
            activeTool == ToolWorkspaceId.WORKFLOW_VIDEO_MUTE -> VideoTaskAction.MUTE
            activeTool == ToolWorkspaceId.WORKFLOW_VIDEO_COMPRESS -> VideoTaskAction.COMPRESS
            activeTool == ToolWorkspaceId.WORKFLOW_VIDEO_FRAMES -> VideoTaskAction.EXTRACT_FRAMES
            activeTool == ToolWorkspaceId.WORKFLOW_MEDIA_TRIM -> VideoTaskAction.TRIM_MEDIA
            activeTool == ToolWorkspaceId.WORKFLOW_MEDIA_CONCAT -> VideoTaskAction.CONCAT_MEDIA
            else -> VideoTaskAction.NONE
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
        val isStitchImage = activeTool == ToolWorkspaceId.WORKFLOW_STITCH_IMAGE && files.isNotEmpty()
        val isPdfMerge = !isExtractArchive && !isScanEnhance && !isA4Layout && !isPdfSign && !isPrivacyRedact && !isMetadataScrub &&
            (activeTool == ToolWorkspaceId.WORKFLOW_PDF_MERGE ||
                (files.size > 1 && target == FileFormat.PDF && files.all { it.format == FileFormat.PDF }))
        val isPdfSplit = activeTool == ToolWorkspaceId.WORKFLOW_PDF_SPLIT && files.isNotEmpty()
        val isPdfLongImage = activeTool == ToolWorkspaceId.WORKFLOW_PDF_LONG_IMAGE && files.isNotEmpty()
        val isOcrWorkspace = activeTool == ToolWorkspaceId.WORKFLOW_OCR && files.isNotEmpty()
        val isMultiImageToPdf = !isExtractArchive && !isOcrWorkspace && !isScanEnhance && !isA4Layout && !isStitchImage && !isPdfMerge &&
            files.size > 1 && target == FileFormat.PDF && files.all { it.format.category == MediaCategory.IMAGE }
        val hasFolderEntries = files.any { !it.relativePath.isNullOrBlank() }
        val isArchivePack = !isExtractArchive && !isLivePhotoExtract &&
            videoAction != VideoTaskAction.EXTRACT_FRAMES &&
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

        fun baseTask(
            sourceName: String,
            sourceFormat: FileFormat,
            targetFormat: FileFormat,
            fileSizeText: String,
            sourcePaths: List<String>,
            outputBaseName: String,
            sourceSizeBytes: Long = 0L
        ) = ConversionTask(
            id = UUID.randomUUID().toString(),
            sourceName = sourceName,
            sourceFormat = sourceFormat,
            targetFormat = targetFormat,
            quality = quality,
            fileSizeText = fileSizeText,
            sourceSizeBytes = sourceSizeBytes,
            progress = 0f,
            status = TaskStatus.QUEUED,
            outputDisplayPath = "Download/$subfolder/...",
            timestampText = queuedLabel,
            jobId = jobId,
            sourcePaths = sourcePaths,
            outputBaseName = outputBaseName
        )

        fun resolveBatchBase(
            file: ImportedFileItem,
            targetFmt: FileFormat,
            idx: Int,
            totalCount: Int,
            defaultBase: String
        ): String = if (cleanCustomName.isNotBlank()) {
            OutputNameTemplate.resolveBaseName(
                templateOrCustomName = cleanCustomName,
                originalDisplayName = file.displayName,
                targetFormat = targetFmt,
                indexOneBased = idx + 1,
                totalCount = totalCount,
                dateStamp = OutputNameTemplate.todayDateStamp()
            )
        } else {
            defaultBase
        }

        val totalSize = files.sumOf { it.sizeBytes }
        val firstBase = files.first().displayName.substringBeforeLast('.')
        val batchDateStamp = OutputNameTemplate.todayDateStamp()
        val newTasks = when {
            isOcrWorkspace -> {
                val sourceLabel = if (files.size == 1) files.first().displayName
                else s.ocr.batchOcrSourceName(files.first().displayName, files.size)
                listOf(
                    baseTask(sourceLabel, files.first().format, target, UriCacheRepository.formatBytes(totalSize),
                        files.mapNotNull { it.cachedPath }, cleanCustomName.ifBlank { "${firstBase}_ocr" })
                        .copy(isOcrTask = true, ocrScript = ocrScript)
                )
            }

            isVideoSubtitleMerge -> {
                val videoItem = files.first { it.format.category == MediaCategory.VIDEO }
                val subItem = files.first { it.format.category == MediaCategory.SUBTITLE }
                val videoBase = videoItem.displayName.substringBeforeLast('.')
                listOf(
                    baseTask("${videoItem.displayName} + ${subItem.displayName}", videoItem.format, target,
                        UriCacheRepository.formatBytes(videoItem.sizeBytes + subItem.sizeBytes),
                        listOfNotNull(videoItem.cachedPath, subItem.cachedPath), cleanCustomName.ifBlank { "${videoBase}_sub" })
                        .copy(videoAction = VideoTaskAction.MERGE_SUBTITLE, videoSubtitleBurnIn = state.toolVideoSubtitleBurnIn)
                )
            }

            isStitchImage -> listOf(
                baseTask(s.batchStitchSourceName(files.first().displayName, files.size), files.first().format, target,
                    UriCacheRepository.formatBytes(totalSize), files.mapNotNull { it.cachedPath },
                    cleanCustomName.ifBlank { "${firstBase}_stitch_${files.size}" })
                    .copy(isStitchImage = true, stitchOrientation = state.toolStitchOrientation)
            )

            isPdfMerge -> listOf(
                baseTask(s.batchPdfMergeSourceName(files.first().displayName, files.size), FileFormat.PDF, FileFormat.PDF,
                    UriCacheRepository.formatBytes(totalSize), files.mapNotNull { it.cachedPath },
                    cleanCustomName.ifBlank { "${firstBase}_merged_${files.size}" })
                    .copy(pdfAction = PdfTaskAction.MERGE_PDFS)
            )

            isPdfSplit -> files.map { file ->
                val action = if (state.toolPdfSplitByChunks) PdfTaskAction.SPLIT_CHUNKS else PdfTaskAction.SPLIT_RANGE
                baseTask(file.displayName, FileFormat.PDF, if (state.toolPdfSplitByChunks) FileFormat.ZIP else FileFormat.PDF,
                    file.sizeFormatted, listOfNotNull(file.cachedPath),
                    cleanCustomName.ifBlank { "${file.displayName.substringBeforeLast('.')}_split" })
                    .copy(pdfAction = action, pdfSplitSpec = state.toolPdfSplitRange, pdfSplitChunkSize = state.toolPdfSplitChunkSize)
            }

            isPdfLongImage -> files.map { file ->
                baseTask(file.displayName, FileFormat.PDF, target, file.sizeFormatted, listOfNotNull(file.cachedPath),
                    cleanCustomName.ifBlank { "${file.displayName.substringBeforeLast('.')}_long" })
                    .copy(pdfAction = PdfTaskAction.LONG_IMAGE)
            }

            isPdfOrganize -> {
                val file = files.first()
                listOf(
                    baseTask(file.displayName, FileFormat.PDF, FileFormat.PDF, file.sizeFormatted,
                        listOfNotNull(file.cachedPath), cleanCustomName.ifBlank { "${file.displayName.substringBeforeLast('.')}_organized" })
                        .copy(pdfAction = PdfTaskAction.ORGANIZE_PAGES, pdfPagePlanSpec = PdfToolbox.encodePagePlan(state.toolPdfPagePlan))
                )
            }

            isPdfProtect -> files.map { file ->
                val suffix = if (state.toolPdfUnlockMode) "_unlocked" else "_locked"
                val action = if (state.toolPdfUnlockMode) PdfTaskAction.UNLOCK_PDF else PdfTaskAction.ENCRYPT_PDF
                baseTask(file.displayName, FileFormat.PDF, FileFormat.PDF, file.sizeFormatted,
                    listOfNotNull(file.cachedPath), cleanCustomName.ifBlank { "${file.displayName.substringBeforeLast('.')}$suffix" })
                    .copy(pdfAction = action, archivePassword = archivePassword)
            }

            isPdfWatermark -> files.map { file ->
                val wm = state.toolPdfWatermarkOptions
                baseTask(file.displayName, FileFormat.PDF, FileFormat.PDF, file.sizeFormatted,
                    listOfNotNull(file.cachedPath), cleanCustomName.ifBlank { "${file.displayName.substringBeforeLast('.')}_watermark" })
                    .copy(pdfAction = PdfTaskAction.WATERMARK_PDF,
                        pdfWatermarkText = wm.text.ifBlank { s.track1.pdfWatermarkDefaultText },
                        pdfWatermarkOpacity = wm.opacity, pdfWatermarkAngle = wm.angleDegrees,
                        pdfWatermarkFontSize = wm.fontSizeSp, pdfWatermarkTiled = wm.tiled)
            }

            isImageWatermark -> {
                val wm = state.toolPdfWatermarkOptions
                files.mapIndexed { idx, file ->
                    val defaultBase = "${file.displayName.substringBeforeLast('.')}_watermark"
                    baseTask(file.displayName, file.format, target, file.sizeFormatted, listOfNotNull(file.cachedPath),
                        resolveBatchBase(file, target, idx, files.size, defaultBase), file.sizeBytes)
                        .copy(isImageWatermark = true,
                            pdfWatermarkText = wm.text.ifBlank { s.track1.pdfWatermarkDefaultText },
                            pdfWatermarkOpacity = wm.opacity, pdfWatermarkAngle = wm.angleDegrees,
                            pdfWatermarkFontSize = wm.fontSizeSp, pdfWatermarkTiled = wm.tiled,
                            pdfWatermarkColorArgb = wm.colorArgb)
                }
            }

            isPdfPageNumber -> files.mapIndexed { idx, file ->
                val defaultBase = "${file.displayName.substringBeforeLast('.')}_numbered"
                baseTask(file.displayName, FileFormat.PDF, FileFormat.PDF, file.sizeFormatted, listOfNotNull(file.cachedPath),
                    resolveBatchBase(file, FileFormat.PDF, idx, files.size, defaultBase), file.sizeBytes)
                    .copy(pdfAction = PdfTaskAction.ADD_PAGE_NUMBERS,
                        pdfPageNumberFormat = state.toolPdfPageNumberFormat,
                        pdfPageNumberPosition = state.toolPdfPageNumberPosition,
                        pdfPageNumberFontSize = state.toolPdfPageNumberFontSize,
                        pdfPageNumberMarginPt = state.toolPdfPageNumberMarginPt,
                        pdfPageNumberSkipFirst = state.toolPdfPageNumberSkipFirst)
            }

            isImageGridSplit -> files.mapIndexed { idx, file ->
                val defaultBase = file.displayName.substringBeforeLast('.')
                baseTask(file.displayName, file.format, target, file.sizeFormatted, listOfNotNull(file.cachedPath),
                    resolveBatchBase(file, FileFormat.ZIP, idx, files.size, defaultBase), file.sizeBytes)
                    .copy(isImageGridSplit = true, imageGridMode = state.toolImageGridMode)
            }

            isScanEnhance -> if (target == FileFormat.PDF) {
                val srcLabel = if (files.size == 1) files.first().displayName
                else s.batchImagePdfSourceName(files.first().displayName, files.size)
                listOf(
                    baseTask(srcLabel, files.first().format, FileFormat.PDF, UriCacheRepository.formatBytes(totalSize),
                        files.mapNotNull { it.cachedPath }, cleanCustomName.ifBlank { "${firstBase}_scan" }, totalSize)
                        .copy(pdfAction = PdfTaskAction.SCAN_ENHANCE, scanEnhanceMode = state.toolScanEnhanceMode,
                            scanContrastBoost = state.toolScanContrastBoost,
                            scanPerspectiveQuadSpec = state.toolScanPerspectiveQuad.encode(),
                            enableScannedPdfOcr = scannedPdfOcr, ocrScript = ocrScript)
                )
            } else {
                files.mapIndexed { idx, file ->
                    val defaultBase = "${file.displayName.substringBeforeLast('.')}_scan"
                    baseTask(file.displayName, file.format, target, file.sizeFormatted, listOfNotNull(file.cachedPath),
                        resolveBatchBase(file, target, idx, files.size, defaultBase), file.sizeBytes)
                        .copy(pdfAction = PdfTaskAction.SCAN_ENHANCE, scanEnhanceMode = state.toolScanEnhanceMode,
                            scanContrastBoost = state.toolScanContrastBoost,
                            scanPerspectiveQuadSpec = if (idx == 0) state.toolScanPerspectiveQuad.encode() else "")
                }
            }

            isA4Layout -> {
                val srcLabel = if (files.size == 1) files.first().displayName
                else s.batchImagePdfSourceName(files.first().displayName, files.size)
                listOf(
                    baseTask(srcLabel, files.first().format, target, UriCacheRepository.formatBytes(totalSize),
                        files.mapNotNull { it.cachedPath }, cleanCustomName.ifBlank { "${firstBase}_a4" }, totalSize)
                        .copy(pdfAction = PdfTaskAction.A4_LAYOUT, a4LayoutMode = state.toolA4LayoutMode,
                            a4MarginPreset = state.toolA4MarginPreset, a4ShowCutLines = state.toolA4ShowCutLines,
                            a4WatermarkText = state.toolA4WatermarkText.trim())
                )
            }

            isPdfSign -> {
                val file = files.first()
                listOf(
                    baseTask(file.displayName, FileFormat.PDF, FileFormat.PDF, file.sizeFormatted,
                        listOfNotNull(file.cachedPath), cleanCustomName.ifBlank { "${file.displayName.substringBeforeLast('.')}_signed" },
                        file.sizeBytes)
                        .copy(pdfAction = PdfTaskAction.SIGN_PDF, pdfSignImagePath = state.toolPdfSignImagePath,
                            pdfSignPageIndex = state.toolPdfSignPageIndex, pdfSignPageScope = state.toolPdfSignPageScope,
                            pdfSignDateFormat = state.toolPdfSignDateFormat, pdfSignCenterXRatio = state.toolPdfSignCenterXRatio,
                            pdfSignCenterYRatio = state.toolPdfSignCenterYRatio, pdfSignWidthRatio = state.toolPdfSignWidthRatio)
                )
            }

            isPrivacyRedact -> {
                val file = files.first()
                val boxes = state.toolRedactionOps.mapNotNull { (it as? RedactionOp.BoxOp)?.box }
                val strokes = state.toolRedactionOps.mapNotNull { (it as? RedactionOp.StrokeOp)?.stroke }
                listOf(
                    baseTask(file.displayName, file.format, target, file.sizeFormatted,
                        listOfNotNull(file.cachedPath), cleanCustomName.ifBlank { "${file.displayName.substringBeforeLast('.')}_redacted" },
                        file.sizeBytes)
                        .copy(pdfAction = PdfTaskAction.PRIVACY_REDACT,
                            redactionSpec = RedactionBox.encodeList(boxes),
                            redactionStrokesSpec = RedactionStroke.encodeList(strokes))
                )
            }

            isMetadataScrub -> {
                val allImages = files.all { it.format.category == MediaCategory.IMAGE }
                files.mapIndexed { idx, file ->
                    val effectiveTarget = if (allImages && target.category == MediaCategory.IMAGE) target else file.format
                    val defaultBase = "${file.displayName.substringBeforeLast('.')}_clean"
                    baseTask(file.displayName, file.format, effectiveTarget, file.sizeFormatted, listOfNotNull(file.cachedPath),
                        resolveBatchBase(file, effectiveTarget, idx, files.size, defaultBase), file.sizeBytes)
                        .copy(isMetadataScrub = true)
                }
            }

            isMediaConcat -> listOf(
                baseTask(s.track1.batchMediaConcatSourceName(files.first().displayName, files.size), files.first().format, target,
                    UriCacheRepository.formatBytes(totalSize), files.mapNotNull { it.cachedPath },
                    cleanCustomName.ifBlank { "${firstBase}_concat_${files.size}" })
                    .copy(videoAction = VideoTaskAction.CONCAT_MEDIA)
            )

            isMultiImageToPdf -> listOf(
                baseTask(s.batchImagePdfSourceName(files.first().displayName, files.size), files.first().format, FileFormat.PDF,
                    UriCacheRepository.formatBytes(totalSize), files.mapNotNull { it.cachedPath },
                    cleanCustomName.ifBlank { "${firstBase}_merged_${files.size}p" })
                    .copy(isMergedPdf = true, imageEditOptions = imageEditOptions)
            )

            isArchivePack -> {
                val folderRoot = files.firstNotNullOfOrNull { it.relativePath?.substringBefore('/') }
                val packSourceLabel = if (!folderRoot.isNullOrBlank()) s.batchFolderArchiveSourceName(folderRoot, files.size)
                else s.batchFilesArchiveSourceName(files.first().displayName, files.size)
                listOf(
                    baseTask(packSourceLabel, files.first().format, target, UriCacheRepository.formatBytes(totalSize),
                        files.mapNotNull { it.cachedPath }, cleanCustomName.ifBlank { folderRoot ?: "${firstBase}_pack_${files.size}" })
                        .copy(archiveEntryNames = files.map { it.relativePath ?: it.displayName },
                            isArchivePack = true, archivePassword = archivePassword)
                )
            }

            else -> {
                val targetList = if (isVideoSubtitleExtract) files.filter { it.format.category == MediaCategory.VIDEO } else files
                val animTools = setOf(FileFormat.GIF, FileFormat.APNG, FileFormat.WEBP)
                val avSpeedTools = setOf(
                    ToolWorkspaceId.CATEGORY_AUDIO, ToolWorkspaceId.CATEGORY_VIDEO,
                    ToolWorkspaceId.WORKFLOW_EXTRACT_AUDIO, ToolWorkspaceId.WORKFLOW_MEDIA_TRIM
                )
                val audioTools = setOf(
                    ToolWorkspaceId.CATEGORY_AUDIO, ToolWorkspaceId.WORKFLOW_EXTRACT_AUDIO, ToolWorkspaceId.WORKFLOW_MEDIA_TRIM
                )
                val videoGeoTools = setOf(
                    ToolWorkspaceId.CATEGORY_VIDEO, ToolWorkspaceId.WORKFLOW_VIDEO_COMPRESS, ToolWorkspaceId.WORKFLOW_MEDIA_TRIM
                )
                targetList.mapIndexed { idx, file ->
                    val effectiveTarget = if (isExtractArchive) file.format else target
                    val resolvedBaseName = OutputNameTemplate.resolveBaseName(
                        templateOrCustomName = cleanCustomName,
                        originalDisplayName = file.displayName,
                        targetFormat = effectiveTarget,
                        indexOneBased = idx + 1,
                        totalCount = targetList.size,
                        isExtractArchive = isExtractArchive,
                        dateStamp = batchDateStamp
                    )
                    val isAnim = fromToolWorkspace && effectiveTarget in animTools &&
                        (activeTool == ToolWorkspaceId.WORKFLOW_VIDEO_GIF || file.format.category == MediaCategory.VIDEO)
                    val isAvTarget = effectiveTarget.category in setOf(MediaCategory.AUDIO, MediaCategory.VIDEO)
                    val applyAvSpeed = fromToolWorkspace && activeTool in avSpeedTools && isAvTarget
                    val applyAudioFx = fromToolWorkspace && activeTool in audioTools && isAvTarget
                    val applyVideoGeo = fromToolWorkspace && activeTool in videoGeoTools &&
                        effectiveTarget.category == MediaCategory.VIDEO
                    baseTask(file.displayName, file.format, effectiveTarget, file.sizeFormatted,
                        listOfNotNull(file.cachedPath), resolvedBaseName, file.sizeBytes).copy(
                        isExtractArchive = isExtractArchive,
                        archiveSelectedEntries = if (isExtractArchive && targetList.size == 1 &&
                            state.toolArchiveEntries.isNotEmpty() && state.toolArchiveSelectedPaths.size < state.toolArchiveEntries.size
                        ) state.toolArchiveSelectedPaths.toList() else emptyList(),
                        isLivePhotoExtract = isLivePhotoExtract,
                        videoAction = videoAction,
                        videoTargetHeight = state.toolVideoTargetHeight,
                        videoTargetSizeMb = if (activeTool == ToolWorkspaceId.WORKFLOW_VIDEO_COMPRESS) state.toolVideoTargetSizeMb else 0f,
                        videoSubtitleBurnIn = state.toolVideoSubtitleBurnIn,
                        mediaTrimStartMs = if (activeTool == ToolWorkspaceId.WORKFLOW_MEDIA_TRIM) state.toolMediaTrimStartMs else 0L,
                        mediaTrimEndMs = if (activeTool == ToolWorkspaceId.WORKFLOW_MEDIA_TRIM) state.toolMediaTrimEndMs else 0L,
                        mediaTrimAccurate = activeTool == ToolWorkspaceId.WORKFLOW_MEDIA_TRIM && state.toolMediaTrimAccurate,
                        animatedFps = if (isAnim) state.toolAnimatedFps else 0,
                        animatedMaxWidth = if (isAnim) state.toolAnimatedMaxWidth else 0,
                        mediaSpeed = if (applyAvSpeed) state.toolMediaSpeed else 1.0f,
                        mediaVolumePercent = if (applyAvSpeed) state.toolMediaVolumePercent else 100,
                        audioFadeInSec = if (applyAudioFx) state.toolAudioFadeInSec else 0f,
                        audioFadeOutSec = if (applyAudioFx) state.toolAudioFadeOutSec else 0f,
                        audioNormalizeLoudness = applyAudioFx && state.toolAudioNormalizeLoudness,
                        audioDenoise = applyAvSpeed && state.toolAudioDenoise,
                        videoRotation = if (applyVideoGeo) state.toolVideoRotation else VideoRotationOption.NONE,
                        videoCropAspect = if (applyVideoGeo) state.toolVideoCropAspect else VideoCropAspect.NONE,
                        archivePassword = archivePassword,
                        enableScannedPdfOcr = !isExtractArchive && file.format == FileFormat.PDF &&
                            target in PDF_OCR_ELIGIBLE_TARGETS && scannedPdfOcr,
                        ocrScript = ocrScript,
                        imageEditOptions = if (!isExtractArchive && file.format.category == MediaCategory.IMAGE) {
                            imageEditOptions
                        } else ImageEditOptions()
                    )
                }
            }
        }

        if (fromToolWorkspace) {
            workspaceSessionId.incrementAndGet()
            activeToolImportCount.set(0)
        }

        updateAndSyncSavedState { current ->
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
                    homeImageEditOptions = ImageEditOptions(),
                    homeEnableScannedPdfOcr = false,
                    homeOcrScript = OcrScript.CHINESE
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
