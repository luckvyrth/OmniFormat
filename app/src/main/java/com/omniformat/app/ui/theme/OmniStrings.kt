package com.omniformat.app.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import com.omniformat.app.domain.model.AppLanguage
import com.omniformat.app.domain.model.DuotonePreset
import com.omniformat.app.domain.model.LiquidGlassLevel
import com.omniformat.app.domain.model.MediaCategory
import com.omniformat.app.domain.model.QualityPreset
import com.omniformat.app.domain.model.ThemeMode

@Immutable
data class AppUpdateStrings(
    val autoCheckTitle: String,
    val statusLatestBadge: String,
    val upToDateBanner: (String) -> String,
    val sheetTitleAvailable: String,
    val sheetTitleDownloading: String,
    val sheetTitleVerifying: String,
    val sheetTitleReady: String,
    val sheetTitlePermission: String,
    val sheetTitleError: String,
    val packageSubtitle: (String) -> String,
    val changelogHeader: String,
    val changelogEmpty: String,
    val actionLater: String,
    val actionDownloadInstall: String,
    val actionCancelDownload: String,
    val actionOpenBrowser: String,
    val actionRetry: String,
    val actionInstallNow: String,
    val actionGrantInstallPermission: String,
    val verifyingHint: String,
    val verifiedSummary: String,
    val permissionRationale: String,
    val readyToInstallNote: String,
    val errorNetworkTimeout: String,
    val errorRateLimited: String,
    val errorNoCompatibleAsset: String,
    val errorHashMismatch: String,
    val errorInvalidPackage: String,
    val errorStorageOrIo: String,
    val errorUnknown: String
)

@Immutable
data class MediaToolExtraStrings(
    val toolWsVideoSubtitleTitle: String,
    val toolWsVideoSubtitleDesc: String,
    val videoCompressModeLabel: String,
    val videoCompressModeResolution: String,
    val videoCompressModeTargetSize: String,
    val videoTargetSizeMbLabel: String,
    val videoTargetSizeMbHint: String,
    val videoSubtitleModeLabel: String,
    val videoSubtitleSoftMux: String,
    val videoSubtitleBurnIn: String,
    val videoSubtitleExtractHint: String,
    val videoSubtitleMergeHint: String,
    val videoSubtitleNeedVideoHint: String,
    val imgOptMatteTitle: String,
    val imgOptMatteWhite: String,
    val imgOptMatteBlack: String,
    val imgOptMatteGray: String,
    val imgOptMatteCustom: String,
    val imgOptMultiSizeIco: String,
    val imgOptReset: String,
    val toolWsImageWatermarkTitle: String,
    val toolWsImageWatermarkDesc: String,
    val imageWatermarkAction: (String, Int) -> String,
    val watermarkColorLabel: String,
    val watermarkColorDark: String,
    val watermarkColorWhite: String,
    val watermarkColorGray: String,
    val animatedFpsLabel: String,
    val animatedWidthLabel: String,
    val mediaSpeedLabel: String,
    val mediaVolumeLabel: String,
    val historySelectToggleDesc: String,
    val historySelectedCount: (Int, Int) -> String,
    val historySelectAll: String,
    val historyDeselectAll: String,
    val historySelectDone: String,
    val historyBatchShare: String,
    val historyBatchZipShare: String,
    val historyBatchDelete: String,
    val historyBatchZipFailed: String,
    val imgOptWatermarkTitle: String,
    val imgOptWatermarkHint: String,
    val statsConvertedTitle: String,
    val statsSavedTitle: String,
    val statsFilesUnit: (Long) -> String,
    val toolWsPdfPageNumTitle: String,
    val toolWsPdfPageNumDesc: String,
    val pdfPageNumAction: (Int) -> String,
    val pdfPageNumStyleLabel: String,
    val pdfPageNumStyleOfTotal: String,
    val pdfPageNumStyleCjk: String,
    val pdfPageNumStyleNumber: String,
    val pdfPageNumPosLabel: String,
    val pdfPageNumPosBottomCenter: String,
    val pdfPageNumPosBottomRight: String,
    val pdfPageNumPosTopRight: String,
    val pdfPageNumMarginLabel: String,
    val pdfPageNumSkipFirstTitle: String,
    val pdfPageNumSkipFirstDesc: String,
    val audioFadeInLabel: String,
    val audioFadeOutLabel: String,
    val audioLoudnormTitle: String,
    val audioLoudnormDesc: String,
    val toolWsImageGridTitle: String,
    val toolWsImageGridDesc: String,
    val imageGridAction: (Int, Int) -> String,
    val imageGridModeLabel: String,
    val imageGrid3x3: String,
    val imageGrid3x2: String,
    val imageGrid3x1: String,
    val imageGridTilesSub: (Int) -> String,
    val settingsColorThemeTitle: String,
    val settingsThemeTabSingle: String,
    val settingsThemeTabDuotone: String,
    val toolsSearchHint: String,
    val toolsSearchEmpty: String,
    val toolsGroupTabMedia: String,
    val toolsGroupTabImage: String,
    val toolsGroupTabDocPdf: String,
    val toolsGroupTabArchive: String,
    val toolsGroupCountSub: (Int) -> String,
    val taskContinueAction: String,
    val taskContinueSheetTitle: String,
    val taskContinueGeneralTitle: String,
    val taskContinueGeneralSub: String,
    val taskContinueWorkflowsHeader: String,
    val taskContinueFileMissing: String,
    val taskRetryAction: String,
    val taskRetryStarted: String,
    val taskRetrySourceMissing: String,
    val taskRetryNeedsPassword: String,
    val settingsAboutTitle: String,
    val aboutTagline: String,
    val aboutSectionMore: String,
    val aboutProjectTitle: String,
    val aboutProjectPlaceholderSub: String,
    val aboutProjectComingSoonBanner: String,
    val aboutCheckUpdateTitle: String,
    val aboutCheckUpdateSub: String,
    val aboutNoBrowserBanner: String
)

@Immutable
data class OcrToolStrings(
    val toolWsOcrTitle: String,
    val toolWsOcrDesc: String,
    val toolWsOcrReorderHint: String,
    val toolWsOcrSearchablePdfNote: String,
    val toolWsOcrEditableNote: String,
    val toolWsOcrAction: (String, Int) -> String,
    val scannedPdfOcrSwitchTitle: String,
    val scannedPdfOcrSwitchSubtitle: String,
    val batchOcrSourceName: (String, Int) -> String,
    val ocrPreviewTitle: String,
    val ocrPreviewDesc: String,
    val ocrCopyAction: String,
    val ocrCopiedBanner: String,
    val ocrPreviewTruncatedNote: String,
    val ocrPreviewReadFailed: String,
    val ocrPreviewCloseAction: String,
    val ocrScriptLabel: String,
    val ocrScriptChinese: String,
    val ocrScriptJapanese: String,
    val ocrScriptKorean: String
)

@Immutable
data class WorkflowExtraStrings(
    val categoryFont: String,
    val toolsFontTitle: String,
    val toolWsFontDesc: String,
    val tagFont: String,
    val tagFontCollection: String,
    val historyFilterToggleDesc: String,
    val historySearchPlaceholder: String,
    val historyFilterAll: String,
    val historyFilterOther: String,
    val historyFilterEmptyTitle: String,
    val historyFilterResetAction: String,
    val batchTemplateHint: String,
    val batchTemplateTokenName: String,
    val batchTemplateTokenIndex: String,
    val batchTemplateTokenDate: String,
    val batchTemplateTokenExt: String,
    val batchTemplatePreviewLabel: String,
    val colorStyleTitle: String,
    val colorStyleVivid: String,
    val colorStyleTinted: String,
    val colorStyleSoft: String,
    val colorStyleMonochrome: String,
    val tileStyleTitle: String = "选项卡片样式",
    val tileStylePostcard: String = "海风明信片",
    val tileStyleStampSlot: String = "空白贴票框",
    val tileStyleStampIvory: String = "压纹白邮票",
    val tileStyleClassic: String = "经典圆角格",
    val sliderStyleTitle: String = "滑块样式",
    val sliderStyleDefault: String = "默认样式",
    val sliderStyleIosBall: String = "经典圆球",
    val sliderStyleFluidPill: String = "流体胶囊",
    val sliderStyleSwissRuler: String = "精密刻度",
    val sliderStylePrismCapsule: String = "极简手柄",
    val sliderStyleSeaWave: String = "海浪波纹"
)

@Immutable
data class Track1ToolkitStrings(
    val toolWsPdfOrganizeTitle: String,
    val toolWsPdfOrganizeDesc: String,
    val pdfOrganizeSummary: (Int, Int) -> String,
    val pdfOrganizeRestoreAll: String,
    val pdfOrganizeRotateDesc: String,
    val pdfOrganizeMovePrevDesc: String,
    val pdfOrganizeMoveNextDesc: String,
    val pdfOrganizeDeleteDesc: String,
    val pdfOrganizeAction: (Int) -> String,
    val toolWsPdfProtectTitle: String,
    val toolWsPdfProtectDesc: String,
    val pdfProtectModeLabel: String,
    val pdfProtectModeEncrypt: String,
    val pdfProtectModeUnlock: String,
    val pdfProtectPasswordLabel: String,
    val pdfProtectEncryptHint: String,
    val pdfProtectUnlockHint: String,
    val pdfProtectEncryptAction: String,
    val pdfProtectUnlockAction: String,
    val toolWsPdfWatermarkTitle: String,
    val toolWsPdfWatermarkDesc: String,
    val pdfWatermarkTextLabel: String,
    val pdfWatermarkDefaultText: String,
    val pdfWatermarkLayoutLabel: String,
    val pdfWatermarkTiled: String,
    val pdfWatermarkSingle: String,
    val pdfWatermarkOpacityLabel: String,
    val pdfWatermarkAngleLabel: String,
    val pdfWatermarkSizeLabel: String,
    val pdfWatermarkSizeSmall: String,
    val pdfWatermarkSizeMedium: String,
    val pdfWatermarkSizeLarge: String,
    val pdfWatermarkAction: String,
    val toolWsMediaTrimTitle: String,
    val toolWsMediaTrimDesc: String,
    val mediaTrimDurationBadge: (String) -> String,
    val mediaTrimRangeBadge: (String, String, String) -> String,
    val mediaTrimStartLabel: String,
    val mediaTrimEndLabel: String,
    val mediaTrimModeLabel: String,
    val mediaTrimModeFast: String,
    val mediaTrimModeAccurate: String,
    val mediaTrimAction: String,
    val toolWsMediaConcatTitle: String,
    val toolWsMediaConcatDesc: String,
    val mediaConcatHint: String,
    val mediaConcatNeedTwoHint: String,
    val mediaConcatAction: (Int) -> String,
    val batchMediaConcatSourceName: (String, Int) -> String
)

@Immutable
data class Track2FlowStrings(
    val recipesSectionTitle: String,
    val recipesSaveAction: String,
    val recipesDialogTitle: String,
    val recipesNameLabel: String,
    val recipesNameHint: String,
    val recipesSavedBanner: (String) -> String,
    val recipesDeletedBanner: (String) -> String,
    val recipesDeleteDesc: String,
    val recipesBuiltInBadge: String,
    val recipesCustomBadge: String,
    val builtInRecipeName: (String) -> String,
    val builtInRecipeSubtitle: (String) -> String,
    val shortcutQuickImport: String,
    val compareButtonDesc: String,
    val compareDialogTitle: String,
    val compareBeforeBadge: String,
    val compareAfterBadge: String,
    val compareUnavailable: String
)

@Immutable
data class RouteBDocSuiteStrings(
    val toolWsScanTitle: String,
    val toolWsScanDesc: String,
    val scanModeLabel: String,
    val scanModeBw: String,
    val scanModeBwSub: String,
    val scanModeColor: String,
    val scanModeColorSub: String,
    val scanModeGray: String,
    val scanModeGraySub: String,
    val scanContrastLabel: String,
    val scanPreviewEnhanced: String,
    val scanPreviewOriginal: String,
    val scanOcrSwitchTitle: String,
    val scanOcrSwitchSub: String,
    val scanAction: (String, Int) -> String,
    val toolWsA4Title: String,
    val toolWsA4Desc: String,
    val a4ModeLabel: String,
    val a4ModeIdCard: String,
    val a4ModeIdCardSub: String,
    val a4ModeInvoice2: String,
    val a4ModeInvoice2Sub: String,
    val a4ModeInvoice4: String,
    val a4ModeInvoice4Sub: String,
    val a4ModeGrid2x2: String,
    val a4ModeGrid2x2Sub: String,
    val a4CutLinesTitle: String,
    val a4CutLinesSub: String,
    val a4WatermarkLabel: String,
    val a4WatermarkHint: String,
    val a4Action: (String, Int) -> String,
    val toolWsSignTitle: String,
    val toolWsSignDesc: String,
    val signSourceDraw: String,
    val signSourcePhoto: String,
    val signPreviewHint: String,
    val signPageIndicator: (Int, Int) -> String,
    val signSizeLabel: String,
    val signScopeLabel: String,
    val signScopeCurrent: String,
    val signScopeLast: String,
    val signScopeAll: String,
    val signPadTitle: String,
    val signPadHint: String,
    val signInkBlack: String,
    val signInkBlue: String,
    val signInkRed: String,
    val signPadUndo: String,
    val signPadClear: String,
    val signPadConfirm: String,
    val signMissingBanner: String,
    val signCutoutFailedBanner: String,
    val signAction: String,
    // Route E upgrades
    val scanPreviewPerspective: String,
    val scanPerspectiveHint: String,
    val scanPerspectiveReset: String,
    val a4MarginLabel: String,
    val a4MarginCompact: String,
    val a4MarginStandard: String,
    val a4MarginWide: String,
    val a4PreviewPageBadge: (Int, Int) -> String,
    val signSavedLibraryLabel: String,
    val signDeleteSavedDesc: String,
    val signDateStampLabel: String,
    val signDateNone: String,
    val signDateCjkLabel: String,
    val prevPageDesc: String,
    val nextPageDesc: String
)

@Immutable
data class RouteCPrivacyStrings(
    val toolWsRedactTitle: String,
    val toolWsRedactDesc: String,
    val redactStyleLabel: String,
    val redactStyleMosaic: String,
    val redactStyleBlur: String,
    val redactStyleBlack: String,
    val redactStyleWhite: String,
    val redactCanvasHint: String,
    val redactCountBadge: (Int) -> String,
    val redactUndo: String,
    val redactClearPage: String,
    val redactMissingBanner: String,
    val redactAction: (String, Int) -> String,
    val redactPdfFlattenNote: String,
    val toolWsScrubTitle: String,
    val toolWsScrubDesc: String,
    val scrubScopeTitle: String,
    val scrubScopeDetail: String,
    val scrubLosslessBadge: String,
    val scrubAction: (Int) -> String,
    val archiveBrowserTitle: String,
    val archiveBrowserCountBadge: (Int, Int) -> String,
    val archiveBrowserSelectAll: String,
    val archiveBrowserClearAll: String,
    val archiveBrowserRefresh: String,
    val archiveBrowserSearchHint: String,
    val archiveBrowserLoading: String,
    val archiveBrowserEncryptedHint: String,
    val archiveBrowserEmptySelectionBanner: String,
    val archiveAes256Badge: String,
    val archiveExtractSelectedAction: (Int) -> String,
    val redactToolRect: String,
    val redactToolBrush: String,
    val redactBrushSizeLabel: String,
    val redactBrushThin: String,
    val redactBrushMedium: String,
    val redactBrushThick: String,
    val redactZoomReset: String,
    val redactZoomHint: String,
    val inspectScanning: String,
    val inspectCleanBadge: String,
    val inspectFindingsBadge: (Int) -> String,
    val inspectPreserveOriginalNote: String,
    val archivePreviewDesc: String,
    val archivePreviewLoading: String,
    val archivePreviewTruncatedNote: String,
    val archivePreviewCopy: String,
    val archivePreviewCopied: String,
    val archivePreviewUnsupported: String,
    val archivePreviewCheckThis: String,
    val archivePreviewUncheckThis: String
)

@Immutable
data class V110FeatureStrings(
    val imgCompressModeQuality: String,
    val imgCompressModeTargetKb: String,
    val imgTargetKbCustomLabel: String,
    val imgTargetKbHint: String,
    val longImagePdfSplitTitle: String,
    val longImagePdfSplitDesc: String,
    val audioDenoiseTitle: String,
    val audioDenoiseDesc: String,
    val videoTransformSection: String,
    val videoRotateLabel: String,
    val videoRotateOriginal: String,
    val videoRotateCw90: String,
    val videoRotateCcw90: String,
    val videoRotate180: String,
    val videoCropLabel: String,
    val videoCropOriginal: String,
    val quickShareTitle: String,
    val quickShareMoreOptions: String,
    val quickShareTargetsLabel: String,
    val quickShareRecipesLabel: String,
    val quickShareRecipeTapHint: String,
    val quickShareBatchSummary: (String, Int) -> String
)

@Immutable
data class V120FeatureStrings(
    val pipelineSectionTitle: String,
    val pipelineCreateAction: String,
    val pipelineStepsBadge: (Int) -> String,
    val pipelineBuiltInScanOcrWmName: String,
    val pipelineBuiltInGovPackName: String,
    val pipelineBuiltInMeetingAudioName: String,
    val pipelineBuiltInPdfContractName: String,
    val pipelineDomainImage: String,
    val pipelineDomainPdf: String,
    val pipelineDomainDocument: String,
    val pipelineDomainVideo: String,
    val pipelineDomainAudio: String,
    val pipelineBuilderTitle: String,
    val pipelineEditTitle: String,
    val pipelineNameLabel: String,
    val pipelineNameHint: String,
    val pipelineDomainLabel: String,
    val pipelineStepsLabel: String,
    val pipelineAddStepAction: String,
    val pipelineAddStepSheetTitle: String,
    val pipelineRemoveStepDesc: String,
    val pipelineSaveAction: String,
    val pipelineDoneAction: String,
    val pipelineEditAction: String,
    val pipelineForkAction: String,
    val pipelineDeleteAction: String,
    val pipelineNewFlowCardTitle: String,
    val pipelineSectionMine: String,
    val pipelineSectionTemplates: String,
    val pipelineSavedBanner: String,
    val pipelineDeletedBanner: String,
    val pipelineRunnerSelectFiles: String,
    val pipelineRunnerSelectedCount: (Int) -> String,
    val pipelineRunnerWatermarkLabel: String,
    val pipelineRunnerPdfPassLabel: String,
    val pipelineRunnerPdfPassRequiredCta: String,
    val pipelineRunnerZipPassLabel: String,
    val pipelineRunnerRunAction: String,
    val pipelineTapStepToConfig: String,
    val pipelineStepNoParamsNote: String,
    val pipelineEmptyStepsHint: String,
    val pipelineEnqueuedBanner: String,
    val pipelineGroupImage: String,
    val pipelineGroupDocPdf: String,
    val pipelineGroupMedia: String,
    val pipelineGroupPrivacyArchive: String,
    val pipelineStepImageConvert: String,
    val pipelineStepImageTransform: String,
    val pipelineStepImageCompressKb: String,
    val pipelineStepImageWatermark: String,
    val pipelineStepImageStitch: String,
    val pipelineStepImageGridSplit: String,
    val pipelineStepImageToPdf: String,
    val pipelineStepA4Layout: String,
    val pipelineStepDocToPdf: String,
    val pipelineStepDocScan: String,
    val pipelineStepOcr: String,
    val pipelineStepPdfMerge: String,
    val pipelineStepPdfWatermark: String,
    val pipelineStepPdfPageNumber: String,
    val pipelineStepPdfCompress: String,
    val pipelineStepPdfProtect: String,
    val pipelineStepPdfToImages: String,
    val pipelineStepPdfToOffice: String,
    val pipelineStepVideoTransform: String,
    val pipelineStepVideoCompress: String,
    val pipelineStepVideoMute: String,
    val pipelineStepVideoToAnimated: String,
    val pipelineStepVideoExtractAudio: String,
    val pipelineStepAudioEnhance: String,
    val pipelineStepScrubMeta: String,
    val pipelineStepPackZip: String,
    val backupSectionTitle: String,
    val backupSectionSubtitle: String,
    val backupExportAction: String,
    val backupImportAction: String,
    val backupSheetTitle: String,
    val backupPasswordLabel: String,
    val backupPasswordHint: String,
    val backupIncludeSigsLabel: String,
    val backupExportSuccess: (String) -> String,
    val backupImportSuccess: (Int, Int, Int) -> String,
    val backupImportFailed: (String) -> String,
    val toolsTopTabFormats: String,
    val toolsTopTabWorkflows: String,
    val toolsTopTabFlows: String,
    val toolsGlobalSearchHint: String,
    val toolsMatrixEntrySub: String,
    val recipePresetDotLabel: String
) {
    fun builtInPipelineName(key: String): String = when (key) {
        com.omniformat.app.domain.model.ConversionPipeline.KEY_SCAN_OCR_WATERMARK -> pipelineBuiltInScanOcrWmName
        com.omniformat.app.domain.model.ConversionPipeline.KEY_GOV_IMAGE_PACK -> pipelineBuiltInGovPackName
        com.omniformat.app.domain.model.ConversionPipeline.KEY_MEETING_VOICE_CLEAN -> pipelineBuiltInMeetingAudioName
        com.omniformat.app.domain.model.ConversionPipeline.KEY_PDF_CONTRACT_POLISH -> pipelineBuiltInPdfContractName
        else -> pipelineBuiltInScanOcrWmName
    }

    fun stepGroupLabel(group: com.omniformat.app.domain.model.PipelineStepGroup): String = when (group) {
        com.omniformat.app.domain.model.PipelineStepGroup.IMAGE -> pipelineGroupImage
        com.omniformat.app.domain.model.PipelineStepGroup.DOCUMENT_PDF -> pipelineGroupDocPdf
        com.omniformat.app.domain.model.PipelineStepGroup.MEDIA -> pipelineGroupMedia
        com.omniformat.app.domain.model.PipelineStepGroup.PRIVACY_ARCHIVE -> pipelineGroupPrivacyArchive
    }

    fun stepKindLabel(kind: com.omniformat.app.domain.model.PipelineStepKind): String = when (kind) {
        com.omniformat.app.domain.model.PipelineStepKind.IMAGE_CONVERT -> pipelineStepImageConvert
        com.omniformat.app.domain.model.PipelineStepKind.IMAGE_TRANSFORM -> pipelineStepImageTransform
        com.omniformat.app.domain.model.PipelineStepKind.IMAGE_COMPRESS_KB -> pipelineStepImageCompressKb
        com.omniformat.app.domain.model.PipelineStepKind.IMAGE_WATERMARK -> pipelineStepImageWatermark
        com.omniformat.app.domain.model.PipelineStepKind.IMAGE_STITCH -> pipelineStepImageStitch
        com.omniformat.app.domain.model.PipelineStepKind.IMAGE_GRID_SPLIT -> pipelineStepImageGridSplit
        com.omniformat.app.domain.model.PipelineStepKind.IMAGE_TO_PDF -> pipelineStepImageToPdf
        com.omniformat.app.domain.model.PipelineStepKind.A4_LAYOUT -> pipelineStepA4Layout
        com.omniformat.app.domain.model.PipelineStepKind.DOC_TO_PDF -> pipelineStepDocToPdf
        com.omniformat.app.domain.model.PipelineStepKind.DOC_SCAN_ENHANCE -> pipelineStepDocScan
        com.omniformat.app.domain.model.PipelineStepKind.OFFLINE_OCR -> pipelineStepOcr
        com.omniformat.app.domain.model.PipelineStepKind.PDF_MERGE -> pipelineStepPdfMerge
        com.omniformat.app.domain.model.PipelineStepKind.PDF_WATERMARK -> pipelineStepPdfWatermark
        com.omniformat.app.domain.model.PipelineStepKind.PDF_PAGE_NUMBER -> pipelineStepPdfPageNumber
        com.omniformat.app.domain.model.PipelineStepKind.PDF_COMPRESS -> pipelineStepPdfCompress
        com.omniformat.app.domain.model.PipelineStepKind.PDF_PROTECT -> pipelineStepPdfProtect
        com.omniformat.app.domain.model.PipelineStepKind.PDF_TO_IMAGES -> pipelineStepPdfToImages
        com.omniformat.app.domain.model.PipelineStepKind.PDF_TO_OFFICE -> pipelineStepPdfToOffice
        com.omniformat.app.domain.model.PipelineStepKind.VIDEO_TRANSFORM -> pipelineStepVideoTransform
        com.omniformat.app.domain.model.PipelineStepKind.VIDEO_COMPRESS -> pipelineStepVideoCompress
        com.omniformat.app.domain.model.PipelineStepKind.VIDEO_MUTE -> pipelineStepVideoMute
        com.omniformat.app.domain.model.PipelineStepKind.VIDEO_TO_ANIMATED -> pipelineStepVideoToAnimated
        com.omniformat.app.domain.model.PipelineStepKind.VIDEO_EXTRACT_AUDIO -> pipelineStepVideoExtractAudio
        com.omniformat.app.domain.model.PipelineStepKind.AUDIO_ENHANCE -> pipelineStepAudioEnhance
        com.omniformat.app.domain.model.PipelineStepKind.SCRUB_METADATA -> pipelineStepScrubMeta
        com.omniformat.app.domain.model.PipelineStepKind.PACK_ARCHIVE -> pipelineStepPackZip
    }

    fun domainLabel(domain: com.omniformat.app.domain.model.PipelineInputDomain): String = when (domain) {
        com.omniformat.app.domain.model.PipelineInputDomain.IMAGE -> pipelineDomainImage
        com.omniformat.app.domain.model.PipelineInputDomain.PDF -> pipelineDomainPdf
        com.omniformat.app.domain.model.PipelineInputDomain.DOCUMENT -> pipelineDomainDocument
        com.omniformat.app.domain.model.PipelineInputDomain.VIDEO -> pipelineDomainVideo
        com.omniformat.app.domain.model.PipelineInputDomain.AUDIO -> pipelineDomainAudio
    }
}

@Immutable
data class V131FeatureStrings(
    val batchCancelAllAction: String,
    val batchCancelAllBanner: (Int) -> String,
    val batchRetryFailedAction: (Int) -> String,
    val batchRetryFailedBanner: (Int, Int) -> String,
    val inspectBeforeConvertDesc: String,
    val folderBatchHint: String,
    val folderBatchTitleSuffix: String,
    val ocrShareAction: String,
    val ocrSaveTxtAction: String,
    val ocrSaveMdAction: String,
    val ocrSavedBanner: (String) -> String,
    val ocrSaveFailedBanner: String,
    val passwordClearedOnRestartError: String
)

@Immutable
data class V140FeatureStrings(
    val undoAction: String,
    val bannerTaskDeleted: (String) -> String,
    val pipelineDeleteConfirmTitle: String,
    val pipelineDeleteConfirmDesc: String,
    val confirmClearHistoryTitle: String,
    val confirmClearHistoryDesc: String,
    val confirmClearCacheTitle: String,
    val confirmClearCacheDesc: String,
    val backupReadFailed: String,
    val backupInvalidFile: String,
    val backupTempExpired: String,
    val settingsAppearanceTitle: String,
    val settingsAppearanceSummarySingle: String,
    val settingsAppearanceSummaryDuotone: String,
    val settingsAppearanceSummaryDynamic: String,
    val settingsApplyThemeToSingleAction: String,
    val toolsRecentHeader: String,
    val toolsGroupTabUtility: String,
    val toolsGroupUtilityTitle: String,
    val formatMatrixOpenCategoryAction: (String) -> String,
    val imageEditMoreOptionsTitle: String,
    val imageEditLessOptionsTitle: String,
    val tabletEmptySelectToolTitle: String,
    val tabletEmptySelectToolSubtitle: String,
    val widgetPrivacyTitle: String,
    val widgetPrivacySubtitle: String,
    val widgetHiddenSummary: String,
    val inspectionTitle: String,
    val inspectionEmptyFields: String,
    val inspectionCopySummary: String,
    val inspectionCopied: String,
    val inspectionClose: String,
    val inspectionFormatLabel: String,
    val inspectionFileSizeLabel: String,
    val inspectionUnsafeBlocked: (String) -> String,
    val inspectionFieldLabels: Map<String, String>,
    val inspectionValueLabels: Map<String, String>,
    val aboutLicensesTitle: String,
    val aboutLicensesSubtitle: String,
    val editionFullLabel: String,
    val editionFossLabel: String,
    val privacyNoticeTitle: String,
    val privacyNoticeFossBody: String,
    val privacyNoticeFullBody: String,
    val openSourceLicensesHeader: String,
    val fossFeatureUnavailableNotice: String,
    val licenseEditionSummaryFoss: String,
    val licenseEditionSummaryFull: String,
    val licenseCorrespondingSourceNote: String,
    val licenseDescOmniFormat: String,
    val licenseDescFfmpegKit: String,
    val licenseDescPdfBox: String,
    val licenseDescBouncyCastle: String,
    val licenseDescCommonMark: String,
    val licenseDescAndroidSvg: String,
    val licenseDescCommonsCompress: String,
    val licenseDescCommonsCodecLang: String,
    val licenseDescTukaaniXz: String,
    val licenseDescZip4j: String,
    val licenseDescBrotli: String,
    val licenseDescZxing: String,
    val licenseDescKotlin: String,
    val licenseDescAndroidX: String,
    val licenseDescMlKit: String,
    val licenseDescJunrar: String,
    // Stage 4-4 Feature A: PDF Advanced Editing
    val pdfInsertBlankPage: String,
    val pdfBlankPageLabel: String,
    val pdfDocPageTag: (Int, Int) -> String,
    val pdfOutlineBookmarksTitle: String,
    val pdfOutlineAddAction: String,
    val pdfOutlineTitleHint: String,
    val pdfOutlinePageLabel: String,
    val pdfOutlineEmptyHint: String,
    // Stage 4-4 Feature B: Media Multi-Segment Split & Precision Frame Extraction
    val mediaSplitModeSingle: String,
    val mediaSplitModeMulti: String,
    val mediaSplitEqualAction: (Int) -> String,
    val mediaSplitAddSegment: String,
    val mediaSplitSegmentsCount: (Int) -> String,
    val videoFramesModeBatch: String,
    val videoFramesModeSingle: String,
    val videoFramesIntervalLabel: String,
    val videoFramesTimestampLabel: String,
    val videoFramesFormatLabel: String,
    val videoFramesNeedSingleTip: String,
    // Stage 4-4 Feature C: Offline QR & Barcode
    val toolWsQrBarcodeTitle: String,
    val toolWsQrBarcodeDesc: String,
    val barcodeModeGenerate: String,
    val barcodeModeScan: String,
    val barcodeFormatLabel: String,
    val barcodePayloadLabel: String,
    val barcodePayloadHint: String,
    val barcodeEccLabel: String,
    val barcodeSizeLabel: String,
    val barcodeColorLabel: String,
    val barcodeColorBlack: String,
    val barcodeColorNavy: String,
    val barcodeColorForest: String,
    val barcodeColorWine: String,
    val barcodePreviewLabel: String,
    val barcodeInvalidEan13: String,
    val barcodeInvalidPayload: String,
    val barcodeScanResultTitle: String,
    val barcodeScanEmptyHint: String,
    val barcodeScanNotFound: String,
    val barcodeScanCopyAction: String,
    val barcodeGenerateStartAction: String,
    val rangeSliderStartDesc: String,
    val rangeSliderEndDesc: String,
    val rangeSliderDecreaseStart: String,
    val rangeSliderIncreaseStart: String,
    val rangeSliderDecreaseEnd: String,
    val rangeSliderIncreaseEnd: String
)

@Immutable
data class V150Strings(
    val pipelineErrTooFewSteps: (Int) -> String,
    val pipelineErrTooManySteps: (Int) -> String,
    val pipelineErrInputMismatch: (String) -> String,
    val pipelineErrAfterPdfProtect: (Int) -> String,
    val pipelineErrStepIncompatible: (Int, String) -> String,
    val pipelineErrArchiveNotLast: String,
    val pipelineErrDuplicateStep: String,
    val pipelineErrInvalidTarget: (Int, String) -> String,
    val pipelineWarnCompressBeforeReencode: (Int) -> String,
    val pipelineWarnScrubBeforeReencode: String,
    val pipelineWarnScanPdfBeforeOcr: String,
    val pipelineDiscardTitle: String,
    val pipelineDiscardBody: String,
    val pipelineDiscardConfirm: String,
    val pipelineDiscardCancel: String,
    val backupTruncatedNotice: (Int, Int) -> String,
    val uriInvalidTreeNotice: String,
    val uriForbiddenTreeNotice: String,
    val storageInsufficientShort: (String) -> String,
    val storageInsufficientDetail: (String, String, String) -> String
)

@Immutable
data class UiCraftStrings(
    val heroTrustBadge: String,
    val emptyStateTitle: String,
    val emptyStateSubtitle: String,
    val emptyStatePrivacyNote: String,
    val settingsGroupDisplay: String,
    val settingsGroupAppearance: String,
    val settingsGroupStorage: String,
    val radiusCrisp: String,
    val radiusBalanced: String,
    val radiusSoft: String,
    val radiusPebble: String,
    val supportedInputCountHeader: (Int) -> String,
    val swipeHint: String,
    val expandFormats: String,
    val collapseFormats: String,
    val grayscaleSubtitle: String,
    val stripExifSubtitle: String,
    val startActionWithFormat: (String, Int) -> String,
    val tagLossless: String,
    val tagUniversal: String,
    val tagCompact: String,
    val tagEfficient: String,
    val tagBitmap: String,
    val tagIcon: String,
    val tagPrint: String,
    val tagDocument: String,
    val tagWord: String,
    val tagSheet: String,
    val tagSlide: String,
    val tagWeb: String,
    val tagEbook: String,
    val tagEmail: String,
    val tagSubtitle: String,
    val tagData: String,
    val tagConfig: String,
    val tagArchive: String,
    val tagAnimated: String,
    val tagVector: String,
    val tagContainer: String,
    val tagExtract: String,
    val settingsDuotoneTitle: String,
    val settingsDuotoneSwap: String,
    val settingsDuotoneOverridesMode: String,
    val duotoneLabels: Map<DuotonePreset, String>
)

@Immutable
class OmniStrings(
    val tabHome: String,
    val tabTools: String,
    val tabSettings: String,
    val navBackDesc: String,
    val heroPrompt: String,
    val importButton: String,
    val categoryAudio: String,
    val categoryVideo: String,
    val categoryImage: String,
    val categoryDocument: String,
    val categorySubtitle: String,
    val categoryData: String,
    val categoryArchive: String,
    val importingHint: String,
    val activeTasksHeader: String,
    val recentTasksHeader: String,
    val emptyRecentHint: String,
    val clearHistoryAction: String,
    val itemCountTemplate: (Int) -> String,
    val taskCompleted: String,
    val taskFailed: String,
    val taskFilePath: String,
    val taskExtractTargetLabel: String,
    val taskQueued: String,
    val taskConverting: String,
    val taskCancelDesc: String,
    val taskShareDesc: String,
    val taskRenameDesc: String,
    val taskDeleteDesc: String,
    val configSheetTitle: String,
    val configMultiTitle: (Int) -> String,
    val configTargetFormat: String,
    val configMultiImagePdfHint: String,
    val configMultiArchivePackHint: String,
    val configExtractActionPill: String,
    val configExtractActionButton: String,
    val configCustomNameLabel: String,
    val configCustomNameSingleHint: String,
    val configCustomNameBatchHint: String,
    val renameDialogTitle: String,
    val renameInputLabel: String,
    val bannerRenamed: (String) -> String,
    val bannerRenameFailed: (String) -> String,
    val configOutputQuality: String,
    val configStartAction: String,
    val toolsByCategoryTitle: String,
    val toolsQuickWorkflowsTitle: String,
    val toolsMatrixTitle: String,
    val toolsAudioTitle: String,
    val toolsVideoTitle: String,
    val toolsImageTitle: String,
    val toolsDocTitle: String,
    val toolsSubtitleTitle: String,
    val toolsDataTitle: String,
    val toolsArchiveTitle: String,
    val toolsVideoSub: String,
    val toolsImageSub: String,
    val toolsWfExtractTitle: String,
    val toolsWfExtractSub: String,
    val toolsWfGifTitle: String,
    val toolsWfGifSub: String,
    val toolsWfMergePdfTitle: String,
    val toolsWfMergePdfSub: String,
    val toolsWfStitchTitle: String,
    val toolsWfStitchSub: String,
    val toolWsStitchAction: (Int) -> String,
    val toolWsStitchDirectionLabel: String,
    val stitchVerticalLabel: String,
    val stitchHorizontalLabel: String,
    val imageEditSectionLabel: String,
    val imgOptHalfScale: String,
    val imgOptGrayscale: String,
    val imgOptStripExif: String,
    val imgOptCropAspect: String,
    val imgOptCropOriginal: String,
    val toolWsStripExifTitle: String,
    val toolWsStripExifDesc: String,
    val toolWsLivePhotoTitle: String,
    val toolWsLivePhotoDesc: String,
    val archivePasswordLabel: String,
    val archivePasswordHint: String,
    val toolWsVideoMuteTitle: String,
    val toolWsVideoMuteDesc: String,
    val toolWsVideoCompressTitle: String,
    val toolWsVideoCompressDesc: String,
    val toolWsVideoFramesTitle: String,
    val toolWsVideoFramesDesc: String,
    val videoTargetHeightLabel: String,
    val appUpdate: AppUpdateStrings,
    val v150: V150Strings,
    val mediaExtras: MediaToolExtraStrings,
    val ocr: OcrToolStrings,
    val workflowExtras: WorkflowExtraStrings,
    val track1: Track1ToolkitStrings,
    val track2: Track2FlowStrings,
    val routeB: RouteBDocSuiteStrings,
    val routeC: RouteCPrivacyStrings,
    val v110: V110FeatureStrings,
    val v120: V120FeatureStrings,
    val v131: V131FeatureStrings,
    val v140: V140FeatureStrings,
    val uiCraft: UiCraftStrings,
    val toolsGroupMediaTitle: String,
    val toolsGroupImageTitle: String,
    val toolsGroupPdfTitle: String,
    val toolsGroupArchiveTitle: String,
    val imgOptTrimAlpha: String,
    val imgOptCompress: String,
    val imgOptQualityTitle: String,
    val imgOptScaleTitle: String,
    val imgOptScaleOverall: String,
    val imgOptScaleWidth: String,
    val imgOptScaleHeight: String,
    val imgOptRotateLeft: String,
    val imgOptRotateRight: String,
    val imgOptRotate180: String,
    val imgOptFlipH: String,
    val imgOptFlipV: String,
    val toolsWfPdfImgTitle: String,
    val toolsWfPdfImgSub: String,
    val toolsWfPdfMergeTitle: String,
    val toolsWfPdfMergeSub: String,
    val toolsWfPdfSplitTitle: String,
    val toolsWfPdfSplitSub: String,
    val toolsWfPdfLongImgTitle: String,
    val toolsWfPdfLongImgSub: String,
    val toolWsPdfMergeAction: (Int) -> String,
    val toolWsPdfPageCountBadge: (Int) -> String,
    val toolWsPdfSplitModeLabel: String,
    val toolWsPdfSplitModeRange: String,
    val toolWsPdfSplitModeChunks: String,
    val toolWsPdfSplitRangeLabel: String,
    val toolWsPdfSplitChunkLabel: String,
    val toolWsPdfSplitAction: String,
    val toolWsPdfLongImgAction: String,
    val toolsWfPdfTxtTitle: String,
    val toolsWfPdfTxtSub: String,
    val toolsWfExtractArchiveTitle: String,
    val toolsWfExtractArchiveSub: String,
    val toolsMatrixInputsLabel: String,
    val toolsMatrixOutputsLabel: String,
    val toolsMatrixVideoOut: String,
    val toolsMatrixImageOut: String,
    val toolsMatrixDocOut: String,
    val settingsLanguageTitle: String,
    val settingsThemeModeTitle: String,
    val settingsThemeSystem: String,
    val settingsThemeLight: String,
    val settingsThemeDark: String,
    val settingsDynamicColor: String,
    val settingsDynamicColorDesc: String,
    val settingsLiquidGlassTitle: String,
    val settingsGlassNone: String,
    val settingsGlassNoneDesc: String,
    val settingsGlassStandard: String,
    val settingsGlassStandardDesc: String,
    val settingsGlassUltra: String,
    val settingsGlassUltraDesc: String,
    val qualityFast: String,
    val qualityFastDesc: String,
    val qualityRecommended: String,
    val qualityRecommendedDesc: String,
    val qualityLossless: String,
    val qualityLosslessDesc: String,
    val configAudioQualityTitle: String,
    val audioQualityFast: String,
    val audioQualityFastDesc: String,
    val audioQualityRecommended: String,
    val audioQualityRecommendedDesc: String,
    val audioQualityLossless: String,
    val audioQualityLosslessDesc: String,
    val configArchiveLevelTitle: String,
    val archiveLevelFast: String,
    val archiveLevelFastDesc: String,
    val archiveLevelRecommended: String,
    val archiveLevelRecommendedDesc: String,
    val archiveLevelBest: String,
    val archiveLevelBestDesc: String,
    val settingsAccentTitle: String,
    val settingsCustomColor: String,
    val customColorTitle: String,
    val customColorConfirm: String,
    val customColorCancel: String,
    val settingsCornerRadiusTitle: String,
    val settingsOutputDirTitle: String,
    val settingsOutputDirHint: String,
    val settingsCacheTitle: String,
    val settingsHistoryTitle: String,
    val settingsClearAction: String,
    val settingsClearHistoryButton: String,
    val settingsSaveAction: String,
    val historyCountTemplate: (Int) -> String,
    val bannerSavedTo: (String, String) -> String,
    val bannerFailedDefault: (String) -> String,
    val bannerUnsupported: (String) -> String,
    val bannerIncompatibleBatch: String,
    val bannerSkipped: (Int) -> String,
    val bannerOutputDirUpdated: (String) -> String,
    val bannerCacheCleared: String,
    val bannerCacheClearedActive: String,
    val bannerTaskCancelled: (String) -> String,
    val bannerHistoryCleared: String,
    val bannerNeedStoragePerm: String,
    val bannerNoOutputUri: String,
    val bannerCannotShare: String,
    val bannerShareChooserTitle: String,
    val bannerNoOpenApp: (String) -> String,
    val notifChannelProgressName: String,
    val notifChannelProgressDesc: String,
    val notifChannelResultName: String,
    val notifChannelResultDesc: String,
    val notifConvertingBatch: (Int, Int) -> String,
    val notifConvertingSingle: String,
    val notifQueuedLine: (String) -> String,
    val notifDoneTitle: String,
    val notifFailedTitle: String,
    val notifPartialFailTitle: String,
    val notifSingleSuccess: (String, String) -> String,
    val notifSingleFail: (String) -> String,
    val notifBatchSummary: (Int, Int, String) -> String,
    val toolWsAudioDesc: String,
    val toolWsVideoDesc: String,
    val toolWsImageDesc: String,
    val toolWsDocDesc: String,
    val toolWsSubtitleDesc: String,
    val toolWsDataDesc: String,
    val toolWsArchiveDesc: String,
    val toolWsPickFiles: String,
    val toolWsPickFolder: String,
    val toolWsPickMore: String,
    val toolWsSelectedFiles: (Int) -> String,
    val toolWsClearFiles: String,
    val toolWsEmptyHint: String,
    val toolWsReorderHint: String,
    val toolWsSupportedInputLabel: String,
    val toolWsStartActionCount: (Int) -> String,
    val toolWsMergePdfAction: (Int) -> String,
    val toolWsExtractActionCount: (Int) -> String,
    val toolWsEnqueuedBanner: String,
    val toolWsPdfMultiPageNote: String,
    val toolWsExtractArchiveNote: String,
    val toolWsMoveUpDesc: String,
    val toolWsMoveDownDesc: String,
    val toolWsRemoveFileDesc: String,
    val navClearCacheDesc: String,
    val taskCancelledReason: String,
    val taskInterruptedReason: String,
    val unknownErrorLabel: String,
    val emptyFolderLabel: String,
    val batchStitchSourceName: (String, Int) -> String,
    val batchPdfMergeSourceName: (String, Int) -> String,
    val batchImagePdfSourceName: (String, Int) -> String,
    val batchFolderArchiveSourceName: (String, Int) -> String,
    val batchFilesArchiveSourceName: (String, Int) -> String
) {
    val toolWsVideoSubtitleTitle: String get() = mediaExtras.toolWsVideoSubtitleTitle
    val toolWsVideoSubtitleDesc: String get() = mediaExtras.toolWsVideoSubtitleDesc
    val videoCompressModeLabel: String get() = mediaExtras.videoCompressModeLabel
    val videoCompressModeResolution: String get() = mediaExtras.videoCompressModeResolution
    val videoCompressModeTargetSize: String get() = mediaExtras.videoCompressModeTargetSize
    val videoTargetSizeMbLabel: String get() = mediaExtras.videoTargetSizeMbLabel
    val videoTargetSizeMbHint: String get() = mediaExtras.videoTargetSizeMbHint
    val videoSubtitleModeLabel: String get() = mediaExtras.videoSubtitleModeLabel
    val videoSubtitleSoftMux: String get() = mediaExtras.videoSubtitleSoftMux
    val videoSubtitleBurnIn: String get() = mediaExtras.videoSubtitleBurnIn
    val videoSubtitleExtractHint: String get() = mediaExtras.videoSubtitleExtractHint
    val videoSubtitleMergeHint: String get() = mediaExtras.videoSubtitleMergeHint
    val videoSubtitleNeedVideoHint: String get() = mediaExtras.videoSubtitleNeedVideoHint
    val imgOptMatteTitle: String get() = mediaExtras.imgOptMatteTitle
    val imgOptMatteWhite: String get() = mediaExtras.imgOptMatteWhite
    val imgOptMatteBlack: String get() = mediaExtras.imgOptMatteBlack
    val imgOptMatteGray: String get() = mediaExtras.imgOptMatteGray
    val imgOptMatteCustom: String get() = mediaExtras.imgOptMatteCustom
    val imgOptMultiSizeIco: String get() = mediaExtras.imgOptMultiSizeIco
    val settingsDuotoneTitle: String get() = uiCraft.settingsDuotoneTitle
    val settingsDuotoneSwap: String get() = uiCraft.settingsDuotoneSwap
    val settingsDuotoneOverridesMode: String get() = uiCraft.settingsDuotoneOverridesMode

    fun duotonePresetLabel(preset: DuotonePreset): String =
        uiCraft.duotoneLabels[preset] ?: preset.label

    fun themeModeLabel(mode: ThemeMode): String = when (mode) {
        ThemeMode.SYSTEM -> settingsThemeSystem
        ThemeMode.LIGHT -> settingsThemeLight
        ThemeMode.DARK -> settingsThemeDark
    }

    fun liquidGlassLabel(level: LiquidGlassLevel): String = when (level) {
        LiquidGlassLevel.NONE -> settingsGlassNone
        LiquidGlassLevel.STANDARD -> settingsGlassStandard
        LiquidGlassLevel.ULTRA -> settingsGlassUltra
    }

    fun liquidGlassDesc(level: LiquidGlassLevel): String = when (level) {
        LiquidGlassLevel.NONE -> settingsGlassNoneDesc
        LiquidGlassLevel.STANDARD -> settingsGlassStandardDesc
        LiquidGlassLevel.ULTRA -> settingsGlassUltraDesc
    }

    fun qualityLabel(preset: QualityPreset): String = when (preset) {
        QualityPreset.FAST_COMPRESS -> qualityFast
        QualityPreset.RECOMMENDED -> qualityRecommended
        QualityPreset.LOSSLESS -> qualityLossless
    }

    fun qualityDesc(preset: QualityPreset): String = when (preset) {
        QualityPreset.FAST_COMPRESS -> qualityFastDesc
        QualityPreset.RECOMMENDED -> qualityRecommendedDesc
        QualityPreset.LOSSLESS -> qualityLosslessDesc
    }

    fun categoryLabel(category: MediaCategory): String = when (category) {
        MediaCategory.AUDIO -> categoryAudio
        MediaCategory.VIDEO -> categoryVideo
        MediaCategory.IMAGE -> categoryImage
        MediaCategory.DOCUMENT -> categoryDocument
        MediaCategory.SUBTITLE -> categorySubtitle
        MediaCategory.DATA -> categoryData
        MediaCategory.ARCHIVE -> categoryArchive
        MediaCategory.FONT -> workflowExtras.categoryFont
    }

    fun ocrScriptLabel(script: com.omniformat.app.domain.model.OcrScript): String = when (script) {
        com.omniformat.app.domain.model.OcrScript.CHINESE -> ocr.ocrScriptChinese
        com.omniformat.app.domain.model.OcrScript.JAPANESE -> ocr.ocrScriptJapanese
        com.omniformat.app.domain.model.OcrScript.KOREAN -> ocr.ocrScriptKorean
    }

    fun colorStyleLabel(style: com.omniformat.app.domain.model.ColorStyle): String = when (style) {
        com.omniformat.app.domain.model.ColorStyle.VIVID -> workflowExtras.colorStyleVivid
        com.omniformat.app.domain.model.ColorStyle.TINTED -> workflowExtras.colorStyleTinted
        com.omniformat.app.domain.model.ColorStyle.SOFT -> workflowExtras.colorStyleSoft
        com.omniformat.app.domain.model.ColorStyle.MONOCHROME -> workflowExtras.colorStyleMonochrome
    }

    fun tileStyleLabel(style: com.omniformat.app.domain.model.TileStyle): String = when (style) {
        com.omniformat.app.domain.model.TileStyle.POSTCARD -> workflowExtras.tileStylePostcard
        com.omniformat.app.domain.model.TileStyle.STAMP_SLOT -> workflowExtras.tileStyleStampSlot
        com.omniformat.app.domain.model.TileStyle.STAMP_IVORY -> workflowExtras.tileStyleStampIvory
        com.omniformat.app.domain.model.TileStyle.CLASSIC -> workflowExtras.tileStyleClassic
    }

    fun sliderStyleLabel(style: com.omniformat.app.domain.model.SliderStyle): String = when (style) {
        com.omniformat.app.domain.model.SliderStyle.DEFAULT_M3 -> workflowExtras.sliderStyleDefault
        com.omniformat.app.domain.model.SliderStyle.IOS_BALL -> workflowExtras.sliderStyleIosBall
        com.omniformat.app.domain.model.SliderStyle.FLUID_PILL -> workflowExtras.sliderStyleFluidPill
        com.omniformat.app.domain.model.SliderStyle.SWISS_RULER -> workflowExtras.sliderStyleSwissRuler
        com.omniformat.app.domain.model.SliderStyle.PRISM_CAPSULE -> workflowExtras.sliderStylePrismCapsule
        com.omniformat.app.domain.model.SliderStyle.SEA_WAVE -> workflowExtras.sliderStyleSeaWave
    }

    fun formatPipelineValidationError(
        error: com.omniformat.app.domain.model.PipelineValidationError
    ): String = when (error) {
        is com.omniformat.app.domain.model.PipelineValidationError.TooFewSteps ->
            v150.pipelineErrTooFewSteps(error.minSteps)
        is com.omniformat.app.domain.model.PipelineValidationError.TooManySteps ->
            v150.pipelineErrTooManySteps(error.maxSteps)
        is com.omniformat.app.domain.model.PipelineValidationError.InputDomainMismatch ->
            v150.pipelineErrInputMismatch(error.formatLabel)
        is com.omniformat.app.domain.model.PipelineValidationError.StepAfterPdfProtect ->
            v150.pipelineErrAfterPdfProtect(error.stepNumber)
        is com.omniformat.app.domain.model.PipelineValidationError.StepInputIncompatible ->
            v150.pipelineErrStepIncompatible(error.stepNumber, error.formatLabel)
        com.omniformat.app.domain.model.PipelineValidationError.ArchiveMustBeLast ->
            v150.pipelineErrArchiveNotLast
        com.omniformat.app.domain.model.PipelineValidationError.DuplicateAdjacentStep ->
            v150.pipelineErrDuplicateStep
        is com.omniformat.app.domain.model.PipelineValidationError.InvalidTargetFormat ->
            v150.pipelineErrInvalidTarget(error.stepNumber, error.formatLabel)
    }

    fun formatPipelineValidationWarning(
        warning: com.omniformat.app.domain.model.PipelineValidationWarning
    ): String = when (warning) {
        is com.omniformat.app.domain.model.PipelineValidationWarning.CompressBeforeReencode ->
            v150.pipelineWarnCompressBeforeReencode(warning.targetSizeKb)
        com.omniformat.app.domain.model.PipelineValidationWarning.ScrubBeforeReencode ->
            v150.pipelineWarnScrubBeforeReencode
        com.omniformat.app.domain.model.PipelineValidationWarning.ScanPdfBeforeOcr ->
            v150.pipelineWarnScanPdfBeforeOcr
    }
}

private fun buildStringsForLanguage(language: AppLanguage): OmniStrings = when (language) {
    AppLanguage.ZH_CN -> buildZhCnStrings()
    AppLanguage.ZH_TW -> buildZhTwStrings()
    AppLanguage.EN -> buildEnStrings()
    AppLanguage.KO -> buildKoStrings()
    AppLanguage.JA -> buildJaStrings()
}

private val cachedStringsByLanguage =
    java.util.concurrent.ConcurrentHashMap<AppLanguage, OmniStrings>()

fun stringsForLanguage(language: AppLanguage): OmniStrings =
    cachedStringsByLanguage.computeIfAbsent(language, ::buildStringsForLanguage)

val LocalAppLanguage = staticCompositionLocalOf {
    AppLanguage.ZH_CN
}

val LocalOmniStrings = staticCompositionLocalOf {
    stringsForLanguage(AppLanguage.ZH_CN)
}
