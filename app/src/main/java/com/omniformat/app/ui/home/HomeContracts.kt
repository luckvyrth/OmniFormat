package com.omniformat.app.ui.home

import androidx.compose.runtime.Immutable
import com.omniformat.app.data.engine.ArchiveEntryInfo
import com.omniformat.app.data.engine.ArchiveEntryPreview
import com.omniformat.app.data.engine.FileInspectionReport
import com.omniformat.app.data.engine.FilePrivacyReport
import com.omniformat.app.data.history.SavedSignatureItem
import com.omniformat.app.data.preferences.UserPreferencesRepository
import com.omniformat.app.domain.model.A4LayoutMode
import com.omniformat.app.domain.model.A4MarginPreset
import com.omniformat.app.domain.model.AccentPreset
import com.omniformat.app.domain.model.AppLanguage
import com.omniformat.app.domain.model.AppUpdateReleaseInfo
import com.omniformat.app.domain.model.AppUpdateState
import com.omniformat.app.domain.model.BarcodeFormatOption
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
import com.omniformat.app.domain.model.SliderStyle
import com.omniformat.app.domain.model.StitchOrientation
import com.omniformat.app.domain.model.ThemeMode
import com.omniformat.app.domain.model.TileStyle
import com.omniformat.app.domain.model.ToolWorkspaceId
import com.omniformat.app.domain.model.VideoCropAspect
import com.omniformat.app.domain.model.VideoRotationOption
import com.omniformat.app.ui.theme.OmniThemeState

enum class BannerSeverity {
    SUCCESS,
    INFO,
    ERROR
}

sealed interface BannerAction {
    data class UndoDeleteTask(val taskId: String) : BannerAction
}

@Immutable
data class BannerEvent(
    val id: Long,
    val message: String,
    val severity: BannerSeverity = BannerSeverity.INFO,
    val action: BannerAction? = null
)

/**
 * Pure FIFO queue manager for [HomeUiState.bannerEvent] + [HomeUiState.bannerQueue].
 * Ensures arriving notifications never cancel an active Undo Snackbar or drop concurrent completions.
 */
internal object BannerQueue {
    private const val MAX_QUEUED_BANNERS = 16

    fun enqueue(state: HomeUiState, event: BannerEvent?): HomeUiState {
        if (event == null) return state
        return if (state.bannerEvent == null) {
            state.copy(bannerEvent = event)
        } else {
            val combined = state.bannerQueue + event
            val bounded = if (combined.size > MAX_QUEUED_BANNERS) {
                val undoItems = combined.filter { it.action is BannerAction.UndoDeleteTask }
                val keepNormal = (MAX_QUEUED_BANNERS - undoItems.size).coerceAtLeast(0)
                val normalItems = combined
                    .filterNot { it.action is BannerAction.UndoDeleteTask }
                    .takeLast(keepNormal)
                (undoItems + normalItems).sortedBy { it.id }
            } else {
                combined
            }
            state.copy(bannerQueue = bounded)
        }
    }

    fun enqueueAll(state: HomeUiState, events: List<BannerEvent>): HomeUiState =
        events.fold(state) { acc, event -> enqueue(acc, event) }

    fun dismiss(state: HomeUiState, bannerId: Long? = null): HomeUiState {
        val current = state.bannerEvent
        if (current == null) {
            val next = state.bannerQueue.firstOrNull() ?: return state
            return state.copy(bannerEvent = next, bannerQueue = state.bannerQueue.drop(1))
        }
        if (bannerId != null && current.id != bannerId) {
            return state.copy(bannerQueue = state.bannerQueue.filterNot { it.id == bannerId })
        }
        val next = state.bannerQueue.firstOrNull()
        return state.copy(
            bannerEvent = next,
            bannerQueue = if (next != null) state.bannerQueue.drop(1) else emptyList()
        )
    }

    fun removeUndoForTask(state: HomeUiState, taskId: String): HomeUiState {
        val targetAction = BannerAction.UndoDeleteTask(taskId)
        val filteredQueue = state.bannerQueue.filterNot { it.action == targetAction }
        return if (state.bannerEvent?.action == targetAction) {
            val next = filteredQueue.firstOrNull()
            state.copy(
                bannerEvent = next,
                bannerQueue = if (next != null) filteredQueue.drop(1) else emptyList()
            )
        } else if (filteredQueue.size != state.bannerQueue.size) {
            state.copy(bannerQueue = filteredQueue)
        } else {
            state
        }
    }
}

sealed interface OmniRoute {
    data class ToolWorkspace(val toolId: ToolWorkspaceId) : OmniRoute
    data class PipelineRunner(val pipelineId: String) : OmniRoute
    data class PipelineEditor(
        val editingPipelineId: String? = null,
        val isForking: Boolean = false
    ) : OmniRoute
    data object About : OmniRoute
    data object Appearance : OmniRoute
    data object Licenses : OmniRoute
}

object OmniBackStack {
    fun push(stack: List<OmniRoute>, route: OmniRoute): List<OmniRoute> {
        if (stack.lastOrNull() == route) return stack
        return stack.filterNot { it == route } + route
    }

    fun pop(stack: List<OmniRoute>): List<OmniRoute> =
        if (stack.isEmpty()) emptyList() else stack.dropLast(1)

    fun replaceTop(stack: List<OmniRoute>, route: OmniRoute): List<OmniRoute> {
        if (stack.isEmpty()) return listOf(route)
        val withoutTop = stack.dropLast(1).filterNot { it == route }
        return withoutTop + route
    }

    fun clear(): List<OmniRoute> = emptyList()
}

@Immutable
data class WorkspaceUiState(
    val activeToolWorkspace: ToolWorkspaceId? = null,
    val toolStagedFiles: List<ImportedFileItem> = emptyList(),
    val toolAvailableTargets: List<FileFormat> = emptyList(),
    val toolSelectedTarget: FileFormat? = null,
    val toolCustomOutputName: String = "",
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
    val toolPdfDocPageCounts: List<Int> = emptyList(),
    val toolPdfOutlineBookmarks: List<PdfOutlineBookmark> = emptyList(),
    val toolMediaSplitMode: Boolean = false,
    val toolMediaSplitSegments: List<Pair<Long, Long>> = emptyList(),
    val toolVideoFrameSingleMode: Boolean = false,
    val toolVideoFrameTimestampMs: Long = 0L,
    val toolVideoFrameIntervalSec: Float = 1.0f,
    val toolVideoFrameOutputPng: Boolean = false,
    val toolBarcodeDecodeMode: Boolean = false,
    val toolBarcodeFormat: BarcodeFormatOption = BarcodeFormatOption.QR_CODE,
    val toolBarcodePayload: String = "",
    val toolBarcodeQrEcc: QrEccLevel = QrEccLevel.M,
    val toolBarcodeSizePx: Int = 1024,
    val toolBarcodeFgArgb: Long = 0xFF000000L,
    val toolBarcodeBgArgb: Long = 0xFFFFFFFFL,
    val toolBarcodeDecodedText: String? = null,
    val toolBarcodeDecodedFormat: String? = null,
    val toolBarcodeDecoding: Boolean = false
)

@Immutable
data class QuickImportUiState(
    val pendingImportFiles: List<ImportedFileItem> = emptyList(),
    val availableTargetFormats: List<FileFormat> = emptyList(),
    val selectedTargetFormat: FileFormat? = null,
    val extractArchiveSelected: Boolean = false,
    val customOutputName: String = "",
    val homeArchivePassword: String = "",
    val homeImageEditOptions: ImageEditOptions = ImageEditOptions(),
    val homeEnableScannedPdfOcr: Boolean = false,
    val homeOcrScript: OcrScript = OcrScript.CHINESE,
    val selectedQuality: QualityPreset = QualityPreset.RECOMMENDED,
    val isImporting: Boolean = false,
    val showConfigSheet: Boolean = false,
    val showQuickShareSheet: Boolean = false
)

@Immutable
data class PipelineUiState(
    val pipelines: List<ConversionPipeline> = ConversionPipeline.BUILT_IN_PIPELINES,
    val pipelinesLoaded: Boolean = false,
    val activePipelineForRun: ConversionPipeline? = null,
    val pipelineStagedFiles: List<ImportedFileItem> = emptyList(),
    val showPipelineBuilder: Boolean = false,
    val editingPipeline: ConversionPipeline? = null,
    val isForkingPipeline: Boolean = false
)

@Immutable
data class AppearanceUiState(
    val appLanguage: AppLanguage = UserPreferencesRepository.resolveDefaultLanguage(),
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColorEnabled: Boolean = false,
    val accentPreset: AccentPreset = AccentPreset.IOS_BLUE,
    val colorStyle: ColorStyle = ColorStyle.VIVID,
    val customAccentEnabled: Boolean = false,
    val customAccentArgb: Long = UserPreferencesRepository.DEFAULT_CUSTOM_ACCENT_ARGB,
    val hasSavedCustomAccent: Boolean = false,
    val duotonePreset: DuotonePreset? = null,
    val duotoneSwapped: Boolean = false,
    val duotoneSwappedPresets: Set<DuotonePreset> = setOf(UserPreferencesRepository.DEFAULT_DUOTONE_PRESET),
    val lastDuotonePreset: DuotonePreset = UserPreferencesRepository.DEFAULT_DUOTONE_PRESET,
    val liquidGlassLevel: LiquidGlassLevel = LiquidGlassLevel.STANDARD,
    val cornerRadiusDp: Float = UserPreferencesRepository.DEFAULT_CORNER_RADIUS_DP,
    val tileStyle: TileStyle = TileStyle.STAMP_SLOT,
    val sliderStyle: SliderStyle = SliderStyle.SEA_WAVE,
    val outputSubfolder: String = UserPreferencesRepository.DEFAULT_OUTPUT_SUBFOLDER,
    val widgetHideFilename: Boolean = false,
    val cacheSizeText: String = "0 B",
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

    internal fun applyDynamicColor(enabled: Boolean): AppearanceUiState = copy(
        dynamicColorEnabled = enabled,
        duotonePreset = if (enabled) null else duotonePreset
    )

    internal fun applyAccentPreset(preset: AccentPreset): AppearanceUiState = copy(
        accentPreset = preset,
        customAccentEnabled = false,
        dynamicColorEnabled = false,
        duotonePreset = null
    )

    internal fun applyColorStyle(style: ColorStyle): AppearanceUiState = copy(
        colorStyle = style,
        dynamicColorEnabled = false,
        duotonePreset = null
    )

    internal fun applyCustomAccentColor(argb: Long): AppearanceUiState = copy(
        customAccentArgb = 0xFF000000L or (argb and 0xFFFFFFL),
        customAccentEnabled = true,
        hasSavedCustomAccent = true,
        dynamicColorEnabled = false,
        duotonePreset = null
    )

    internal fun applyDuotonePreset(preset: DuotonePreset): AppearanceUiState {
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

    internal fun applyDuotoneSwap(): AppearanceUiState {
        val active = duotonePreset ?: return this
        val nextSet = if (active in duotoneSwappedPresets) duotoneSwappedPresets - active else duotoneSwappedPresets + active
        return copy(duotoneSwapped = active in nextSet, duotoneSwappedPresets = nextSet)
    }

    internal fun applySwitchToSingleColorMode(): AppearanceUiState = copy(duotonePreset = null)

    internal fun applySwitchToDuotoneMode(): AppearanceUiState {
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

@Immutable
data class BackupUiState(
    val showBackupExportSheet: Boolean = false,
    val pendingBackupRestorePath: String? = null,
    val backupPasswordError: String? = null,
    val isBackupBusy: Boolean = false
)

@Immutable
data class UpdateUiState(
    val autoCheckUpdates: Boolean = false,
    val appUpdateState: AppUpdateState = AppUpdateState.Idle,
    val showAppUpdateSheet: Boolean = false
)

@Immutable
data class HomeUiState(
    val selectedTab: OmniTab = OmniTab.HOME,
    val secondaryRoutes: List<OmniRoute> = emptyList(),
    val recentToolIds: List<ToolWorkspaceId> = emptyList(),
    val recentTasks: List<ConversionTask> = emptyList(),
    val recipes: List<ConversionRecipe> = ConversionRecipe.BUILT_IN_PRESETS,
    val savedSignatures: List<SavedSignatureItem> = emptyList(),
    val bannerEvent: BannerEvent? = null,
    val bannerQueue: List<BannerEvent> = emptyList(),
    val activeInspectionReport: FileInspectionReport? = null,
    val isInspectingFile: Boolean = false,
    val workspace: WorkspaceUiState = WorkspaceUiState(),
    val quickImport: QuickImportUiState = QuickImportUiState(),
    val pipeline: PipelineUiState = PipelineUiState(),
    val appearance: AppearanceUiState = AppearanceUiState(),
    val backup: BackupUiState = BackupUiState(),
    val update: UpdateUiState = UpdateUiState()
) {
    fun toThemeState(): OmniThemeState = appearance.toThemeState()

    internal fun applyDynamicColor(enabled: Boolean): HomeUiState =
        copy(appearance = appearance.applyDynamicColor(enabled))

    internal fun applyAccentPreset(preset: AccentPreset): HomeUiState =
        copy(appearance = appearance.applyAccentPreset(preset))

    internal fun applyColorStyle(style: ColorStyle): HomeUiState =
        copy(appearance = appearance.applyColorStyle(style))

    internal fun applyCustomAccentColor(argb: Long): HomeUiState =
        copy(appearance = appearance.applyCustomAccentColor(argb))

    internal fun applyDuotonePreset(preset: DuotonePreset): HomeUiState =
        copy(appearance = appearance.applyDuotonePreset(preset))

    internal fun applyDuotoneSwap(): HomeUiState =
        copy(appearance = appearance.applyDuotoneSwap())

    internal fun applySwitchToSingleColorMode(): HomeUiState =
        copy(appearance = appearance.applySwitchToSingleColorMode())

    internal fun applySwitchToDuotoneMode(): HomeUiState =
        copy(appearance = appearance.applySwitchToDuotoneMode())
}

sealed interface OmniUiAction

sealed interface HomeAction : OmniUiAction {
    data class SelectTab(val tab: OmniTab) : HomeAction
    data object OpenAbout : HomeAction
    data object OpenLicenses : HomeAction
    data object PopSecondaryRoute : HomeAction
    data class SelectTargetFormat(val format: FileFormat) : HomeAction
    data class SelectExtractArchive(val selected: Boolean) : HomeAction
    data class UpdateCustomOutputName(val name: String) : HomeAction
    data class UpdateArchivePassword(val password: String) : HomeAction
    data class UpdateImageEditOptions(val transform: (ImageEditOptions) -> ImageEditOptions) : HomeAction
    data class ToggleScannedPdfOcr(val enabled: Boolean) : HomeAction
    data class SelectOcrScript(val script: OcrScript) : HomeAction
    data class SelectQuality(val quality: QualityPreset) : HomeAction
    data object StartConversion : HomeAction
    data object StartActiveConversion : HomeAction
    data object DismissConfigSheet : HomeAction
    data object ExpandQuickShareToFullConfig : HomeAction
    data class ApplyQuickShareRecipe(val recipe: ConversionRecipe) : HomeAction
    data class ApplyQuickSharePipeline(val pipeline: ConversionPipeline) : HomeAction
    data class DeleteTask(val taskId: String) : HomeAction
    data class UndoDeleteTask(val taskId: String) : HomeAction
    data class FinalizePendingDelete(val taskId: String) : HomeAction
    data class BatchDeleteTasks(val ids: Set<String>) : HomeAction
    data class CancelTask(val task: ConversionTask) : HomeAction
    data object CancelAllActiveTasks : HomeAction
    data class RenameTask(val task: ConversionTask, val newBaseName: String) : HomeAction
    data class RetryTask(val task: ConversionTask) : HomeAction
    data object RetryAllFailedTasks : HomeAction
    data class ContinueTaskGeneral(val task: ConversionTask) : HomeAction
    data class ContinueTaskWorkspace(val task: ConversionTask, val toolId: ToolWorkspaceId) : HomeAction
    data class ContinueTaskPipeline(val task: ConversionTask, val pipeline: ConversionPipeline) : HomeAction
    data class InspectTaskFile(val task: ConversionTask) : HomeAction
    data class InspectStagedFile(val item: ImportedFileItem) : HomeAction
    data object DismissFileInspection : HomeAction
    data class ExportOcrTextCopy(val baseName: String, val text: String, val asMarkdown: Boolean) : HomeAction
    data object ClearBanner : HomeAction
    data class DismissBanner(val bannerId: Long) : HomeAction
    data class ShowBanner(val message: String, val severity: BannerSeverity = BannerSeverity.INFO) : HomeAction
}

sealed interface WorkspaceAction : OmniUiAction {
    data class Open(val toolId: ToolWorkspaceId) : WorkspaceAction
    data class OpenRecipe(val recipe: ConversionRecipe) : WorkspaceAction
    data class OpenRecipeById(val recipeId: String) : WorkspaceAction
    data class SaveAsRecipe(val rawName: String) : WorkspaceAction
    data class DeleteRecipe(val recipeId: String) : WorkspaceAction
    data object Close : WorkspaceAction
    data class RemoveStagedFile(val fileId: String) : WorkspaceAction
    data class MoveStagedFile(val fromIndex: Int, val toIndex: Int) : WorkspaceAction
    data object ClearStagedFiles : WorkspaceAction
    data class SelectTarget(val format: FileFormat) : WorkspaceAction
    data class SelectQuality(val quality: QualityPreset) : WorkspaceAction
    data class UpdateCustomOutputName(val name: String) : WorkspaceAction
    data class UpdateArchivePassword(val password: String) : WorkspaceAction
    data class UpdateImageEditOptions(val transform: (ImageEditOptions) -> ImageEditOptions) : WorkspaceAction
    data class SelectStitchOrientation(val orientation: StitchOrientation) : WorkspaceAction
    data class SelectPdfSplitMode(val byChunks: Boolean) : WorkspaceAction
    data class UpdatePdfSplitRange(val range: String) : WorkspaceAction
    data class UpdatePdfSplitChunkSize(val size: Int) : WorkspaceAction
    data class RotatePdfPage(val listIndex: Int) : WorkspaceAction
    data class MovePdfPage(val fromIndex: Int, val toIndex: Int) : WorkspaceAction
    data class DeletePdfPage(val listIndex: Int) : WorkspaceAction
    data object RestoreAllPdfPages : WorkspaceAction
    data class SelectPdfUnlockMode(val unlock: Boolean) : WorkspaceAction
    data class UpdatePdfWatermarkOptions(val transform: (PdfWatermarkOptions) -> PdfWatermarkOptions) : WorkspaceAction
    data class SelectVideoTargetHeight(val height: Int) : WorkspaceAction
    data class UpdateVideoTargetSizeMb(val sizeMb: Float) : WorkspaceAction
    data class SelectVideoSubtitleBurnIn(val burnIn: Boolean) : WorkspaceAction
    data class UpdateMediaTrimRange(val startMs: Long, val endMs: Long) : WorkspaceAction
    data class SelectMediaTrimAccurate(val accurate: Boolean) : WorkspaceAction
    data class UpdateAnimatedFps(val fps: Int) : WorkspaceAction
    data class UpdateAnimatedMaxWidth(val width: Int) : WorkspaceAction
    data class UpdateMediaSpeed(val speed: Float) : WorkspaceAction
    data class UpdateMediaVolumePercent(val percent: Int) : WorkspaceAction
    data class UpdateAudioFadeInSec(val sec: Float) : WorkspaceAction
    data class UpdateAudioFadeOutSec(val sec: Float) : WorkspaceAction
    data class ToggleAudioNormalizeLoudness(val enabled: Boolean) : WorkspaceAction
    data class ToggleAudioDenoise(val enabled: Boolean) : WorkspaceAction
    data class SelectVideoRotation(val rotation: VideoRotationOption) : WorkspaceAction
    data class SelectVideoCropAspect(val aspect: VideoCropAspect) : WorkspaceAction
    data class SelectPdfPageNumberFormat(val format: PdfPageNumberFormat) : WorkspaceAction
    data class SelectPdfPageNumberPosition(val position: PdfPageNumberPosition) : WorkspaceAction
    data class UpdatePdfPageNumberFontSize(val pt: Float) : WorkspaceAction
    data class UpdatePdfPageNumberMarginPt(val pt: Float) : WorkspaceAction
    data class TogglePdfPageNumberSkipFirst(val skip: Boolean) : WorkspaceAction
    data class SelectImageGridMode(val mode: ImageGridMode) : WorkspaceAction
    data class ToggleScannedPdfOcr(val enabled: Boolean) : WorkspaceAction
    data class SelectOcrScript(val script: OcrScript) : WorkspaceAction
    data class SelectScanEnhanceMode(val mode: ScanEnhanceMode) : WorkspaceAction
    data class UpdateScanContrastBoost(val boost: Float) : WorkspaceAction
    data class UpdateScanPerspectiveQuad(val quad: PerspectiveQuad) : WorkspaceAction
    data class SelectA4LayoutMode(val mode: A4LayoutMode) : WorkspaceAction
    data class SelectA4MarginPreset(val preset: A4MarginPreset) : WorkspaceAction
    data class ToggleA4ShowCutLines(val show: Boolean) : WorkspaceAction
    data class UpdateA4WatermarkText(val text: String) : WorkspaceAction
    data class UpdatePdfSignPageIndex(val index: Int) : WorkspaceAction
    data class SelectPdfSignScope(val scope: PdfSignPageScope) : WorkspaceAction
    data class SelectPdfSignDateFormat(val format: PdfSignDateFormat) : WorkspaceAction
    data class UpdatePdfSignPlacement(val centerXRatio: Float, val centerYRatio: Float) : WorkspaceAction
    data class UpdatePdfSignWidthRatio(val widthRatio: Float) : WorkspaceAction
    data class SetPdfSignImagePath(val path: String) : WorkspaceAction
    data class SelectSavedSignature(val path: String) : WorkspaceAction
    data class DeleteSavedSignature(val id: String) : WorkspaceAction
    data class SelectRedactionStyle(val style: RedactionStyle) : WorkspaceAction
    data class SelectRedactionToolMode(val mode: RedactionToolMode) : WorkspaceAction
    data class SelectRedactionBrushWidth(val widthRatio: Float) : WorkspaceAction
    data class UpdateRedactionPageIndex(val index: Int) : WorkspaceAction
    data class AddRedactionBox(val box: RedactionBox) : WorkspaceAction
    data class AddRedactionStroke(val stroke: RedactionStroke) : WorkspaceAction
    data object UndoRedactionOp : WorkspaceAction
    data class ClearRedactionPageOps(val pageIndex: Int) : WorkspaceAction
    data class ToggleArchiveEntry(val path: String) : WorkspaceAction
    data object SelectAllArchiveEntries : WorkspaceAction
    data object ClearAllArchiveEntries : WorkspaceAction
    data object RefreshArchiveEntries : WorkspaceAction
    data class PreviewArchiveEntry(val entryPath: String) : WorkspaceAction
    data object DismissArchivePreview : WorkspaceAction
    data class InsertBlankPdfPage(val afterListIndex: Int = -1) : WorkspaceAction
    data class AddPdfOutlineBookmark(val title: String, val pageIndex: Int) : WorkspaceAction
    data class RemovePdfOutlineBookmark(val index: Int) : WorkspaceAction
    data class ToggleMediaSplitMode(val enabled: Boolean) : WorkspaceAction
    data class AddMediaSplitSegment(val startMs: Long, val endMs: Long) : WorkspaceAction
    data class RemoveMediaSplitSegment(val index: Int) : WorkspaceAction
    data class ApplyEqualMediaSplit(val parts: Int) : WorkspaceAction
    data class ToggleVideoFrameSingleMode(val single: Boolean) : WorkspaceAction
    data class UpdateVideoFrameTimestampMs(val ms: Long) : WorkspaceAction
    data class UpdateVideoFrameIntervalSec(val sec: Float) : WorkspaceAction
    data class SelectVideoFrameOutputPng(val png: Boolean) : WorkspaceAction
    data class ToggleBarcodeDecodeMode(val decode: Boolean) : WorkspaceAction
    data class SelectBarcodeFormat(val format: BarcodeFormatOption) : WorkspaceAction
    data class UpdateBarcodePayload(val payload: String) : WorkspaceAction
    data class SelectBarcodeQrEcc(val ecc: QrEccLevel) : WorkspaceAction
    data class SelectBarcodeSizePx(val sizePx: Int) : WorkspaceAction
    data class SelectBarcodeFgArgb(val argb: Long) : WorkspaceAction
    data object StartConversion : WorkspaceAction
}

sealed interface PipelineAction : OmniUiAction {
    data class OpenRunner(val pipeline: ConversionPipeline) : PipelineAction
    data object DismissRunner : PipelineAction
    data class OpenBuilder(
        val initialPipeline: ConversionPipeline? = null,
        val fork: Boolean = false
    ) : PipelineAction
    data object DismissBuilder : PipelineAction
    data class SaveCustom(val pipeline: ConversionPipeline) : PipelineAction
    data class DeleteCustom(val pipelineId: String) : PipelineAction
    data class RemoveStagedFile(val index: Int) : PipelineAction
    data class RunActive(
        val watermarkOverride: String,
        val pdfPassword: String,
        val zipPassword: String
    ) : PipelineAction
}

sealed interface SettingsAction : OmniUiAction {
    data class SelectLanguage(val language: AppLanguage) : SettingsAction
    data class SelectThemeMode(val mode: ThemeMode) : SettingsAction
    data class ToggleDynamicColor(val enabled: Boolean) : SettingsAction
    data class SelectAccentPreset(val preset: AccentPreset) : SettingsAction
    data class SelectColorStyle(val style: ColorStyle) : SettingsAction
    data class SelectCustomAccentColor(val argb: Long) : SettingsAction
    data class SelectDuotonePreset(val preset: DuotonePreset) : SettingsAction
    data object ToggleDuotoneSwap : SettingsAction
    data object SwitchToSingleColorTheme : SettingsAction
    data object SwitchToDuotoneTheme : SettingsAction
    data class SelectLiquidGlassLevel(val level: LiquidGlassLevel) : SettingsAction
    data class UpdateCornerRadius(val radiusDp: Float) : SettingsAction
    data class SelectTileStyle(val style: TileStyle) : SettingsAction
    data class SelectSliderStyle(val style: SliderStyle) : SettingsAction
    data class SaveOutputSubfolder(val rawFolder: String) : SettingsAction
    data class SetWidgetHideFilename(val hide: Boolean) : SettingsAction
    data object ClearCache : SettingsAction
    data object ClearHistory : SettingsAction
    data object OpenBackupExport : SettingsAction
    data object DismissBackupExport : SettingsAction
    data class ConfirmBackupExport(val password: String, val includeSignatures: Boolean) : SettingsAction
    data class ConfirmBackupPassword(val password: String) : SettingsAction
    data object DismissBackupPassword : SettingsAction
    data object OpenAppearance : SettingsAction
}

sealed interface UpdateAction : OmniUiAction {
    data class SetAutoCheckUpdates(val enabled: Boolean) : UpdateAction
    data class CheckForUpdates(val userInitiated: Boolean = true) : UpdateAction
    data class StartDownload(val release: AppUpdateReleaseInfo) : UpdateAction
    data object CancelDownload : UpdateAction
    data object DismissSheet : UpdateAction
}

@Immutable
data class HomePlatformActions(
    val onImportClick: () -> Unit = {},
    val onImportWithMimeTypes: (Array<String>, FileFormat?) -> Unit = { _, _ -> },
    val onStartConversion: () -> Unit = {},
    val onShareTask: (ConversionTask) -> Unit = {},
    val onOpenTask: (ConversionTask) -> Unit = {},
    val onBatchShareTasks: (List<ConversionTask>) -> Unit = {},
    val onBatchZipShareTasks: (List<ConversionTask>, () -> Unit) -> Unit = { _, done -> done() },
    val onShareOcrText: (String, String) -> Unit = { _, _ -> },
    val onPickToolFiles: (Array<String>) -> Unit = {},
    val onPickToolFolder: () -> Unit = {},
    val onPickToolSignaturePhoto: () -> Unit = {},
    val onPickPipelineFiles: (Array<String>) -> Unit = {},
    val onPickBackupImport: () -> Unit = {},
    val onInstallUpdateApk: (AppUpdateState.ReadyToInstall) -> Unit = {},
    val onGrantUpdateInstallPermission: () -> Unit = {},
    val onOpenUpdateReleaseInBrowser: (String?) -> Unit = {}
)

@Immutable
data class WorkspacePlatformActions(
    val onPickToolFiles: (Array<String>) -> Unit = {},
    val onPickToolFolder: () -> Unit = {},
    val onPickToolSignaturePhoto: () -> Unit = {},
    val onStartToolConversion: () -> Unit = {},
    val onInspectStagedFile: (ImportedFileItem) -> Unit = {}
)
