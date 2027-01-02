package com.omniformat.app

import androidx.lifecycle.SavedStateHandle
import com.omniformat.app.data.engine.FileInspectionField
import com.omniformat.app.data.engine.FileInspectionReport
import com.omniformat.app.data.preferences.UserPreferencesRepository
import com.omniformat.app.domain.model.A4LayoutMode
import com.omniformat.app.domain.model.AccentPreset
import com.omniformat.app.domain.model.AppLanguage
import com.omniformat.app.domain.model.ColorStyle
import com.omniformat.app.domain.model.ConversionTask
import com.omniformat.app.domain.model.DuotonePreset
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.ImageGridMode
import com.omniformat.app.domain.model.ImportedFileItem
import com.omniformat.app.domain.model.LiquidGlassLevel
import com.omniformat.app.domain.model.OcrScript
import com.omniformat.app.domain.model.OmniTab
import com.omniformat.app.domain.model.PdfPageNumberFormat
import com.omniformat.app.domain.model.PdfPageNumberPosition
import com.omniformat.app.domain.model.QualityPreset
import com.omniformat.app.domain.model.ScanEnhanceMode
import com.omniformat.app.domain.model.SliderStyle
import com.omniformat.app.domain.model.TaskStatus
import com.omniformat.app.domain.model.ThemeMode
import com.omniformat.app.domain.model.TileStyle
import com.omniformat.app.domain.model.ToolWorkspaceId
import com.omniformat.app.ui.home.BackupUiState
import com.omniformat.app.ui.home.BannerAction
import com.omniformat.app.ui.home.BannerEvent
import com.omniformat.app.ui.home.BannerSeverity
import com.omniformat.app.ui.home.HistoryTaskController
import com.omniformat.app.ui.home.HomeSavedStateBridge
import com.omniformat.app.ui.home.HomeUiState
import com.omniformat.app.ui.home.OmniBackStack
import com.omniformat.app.ui.home.OmniRoute
import com.omniformat.app.ui.home.PipelineUiState
import com.omniformat.app.ui.home.QuickImportUiState
import com.omniformat.app.ui.home.SettingsAppearanceController
import com.omniformat.app.ui.home.StreamCopyResult
import com.omniformat.app.ui.home.WorkspaceUiState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong

class V130ViewModelAndSavedStateUnitTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun resolveProjectFile(relativePath: String): File {
        val candidates = listOf(
            File(relativePath),
            File("app/$relativePath"),
            File("../$relativePath")
        )
        return candidates.firstOrNull { it.exists() }
            ?: error("Could not locate '$relativePath' from ${File("").absolutePath}")
    }

    private fun sampleTask(
        id: String = "task-1",
        sourceName: String = "photo.jpg",
        sourceFormat: FileFormat = FileFormat.JPG,
        targetFormat: FileFormat = FileFormat.PDF,
        outputDisplayPath: String = "Download/OmniFormat/converted.pdf",
        outputBaseName: String = "converted",
        outputUriString: String? = "content://media/external/downloads/42"
    ) = ConversionTask(
        id = id,
        sourceName = sourceName,
        sourceFormat = sourceFormat,
        targetFormat = targetFormat,
        quality = QualityPreset.RECOMMENDED,
        fileSizeText = "1.2 MB",
        progress = 1f,
        status = TaskStatus.COMPLETED,
        outputDisplayPath = outputDisplayPath,
        outputUriString = outputUriString,
        timestampText = "01-01 12:00",
        outputBaseName = outputBaseName
    )

    @Test
    fun homeSavedStateBridge_roundTripPersistsNonSensitiveStateAndExcludesSecrets() {
        val handle = SavedStateHandle()
        val sensitiveItem = ImportedFileItem(
            id = "f1",
            displayName = "secret.pdf",
            format = FileFormat.PDF,
            sizeBytes = 1024L,
            sizeFormatted = "1 KB",
            cachedPath = "/data/cache/secret.pdf"
        )
        val sourceState = HomeUiState(
            selectedTab = OmniTab.TOOLS,
            quickImport = QuickImportUiState(
                pendingImportFiles = listOf(sensitiveItem),
                selectedQuality = QualityPreset.LOSSLESS,
                homeArchivePassword = "TOP_SECRET_HOME_PW"
            ),
            workspace = WorkspaceUiState(
                activeToolWorkspace = ToolWorkspaceId.WORKFLOW_PDF_SPLIT,
                toolStagedFiles = listOf(sensitiveItem),
                toolSelectedQuality = QualityPreset.FAST_COMPRESS,
                toolArchivePassword = "TOP_SECRET_TOOL_PW",
                toolPdfSplitByChunks = true,
                toolPdfSplitRange = "2-5,8",
                toolPdfPageNumberFormat = PdfPageNumberFormat.CJK_PAGE,
                toolPdfPageNumberPosition = PdfPageNumberPosition.TOP_RIGHT,
                toolPdfPageNumberSkipFirst = true,
                toolImageGridMode = ImageGridMode.GRID_3X2,
                toolOcrScript = OcrScript.JAPANESE,
                toolScanEnhanceMode = ScanEnhanceMode.GRAYSCALE_CLEAN,
                toolA4LayoutMode = A4LayoutMode.PHOTO_GRID_2X2,
                toolPdfSignImagePath = "/data/cache/signature.png"
            ),
            pipeline = PipelineUiState(
                pipelineStagedFiles = listOf(sensitiveItem)
            ),
            backup = BackupUiState(
                pendingBackupRestorePath = "/data/cache/restore.zip"
            )
        )

        HomeSavedStateBridge.save(handle, sourceState)

        // Exact allowlist check — zero password/secret/path keys allowed
        assertTrue(handle.keys().isNotEmpty())
        assertTrue(handle.keys().all { it in HomeSavedStateBridge.ALLOWED_KEYS })
        val forbiddenTokens = listOf("password", "secret", "backup", "sign", "source", "cache", "path", "uri")
        for (key in handle.keys()) {
            val lowerKey = key.lowercase()
            for (token in forbiddenTokens) {
                assertFalse("Forbidden key token '$token' found in SavedStateHandle key '$key'", lowerKey.contains(token))
            }
            val valueStr = handle.get<Any?>(key)?.toString().orEmpty()
            assertFalse(valueStr.contains("TOP_SECRET"))
            assertFalse(valueStr.contains("/data/cache/"))
        }

        // Simulate process death recovery onto fresh default HomeUiState
        val restored = HomeSavedStateBridge.restore(handle, HomeUiState())
        assertEquals(OmniTab.TOOLS, restored.selectedTab)
        assertEquals(ToolWorkspaceId.WORKFLOW_PDF_SPLIT, restored.workspace.activeToolWorkspace)
        assertTrue(restored.secondaryRoutes.contains(OmniRoute.ToolWorkspace(ToolWorkspaceId.WORKFLOW_PDF_SPLIT)))
        assertTrue(restored.workspace.toolAvailableTargets.isNotEmpty())
        assertEquals(FileFormat.ZIP, restored.workspace.toolSelectedTarget)
        assertEquals(QualityPreset.LOSSLESS, restored.quickImport.selectedQuality)
        assertEquals(QualityPreset.FAST_COMPRESS, restored.workspace.toolSelectedQuality)
        assertTrue(restored.workspace.toolPdfSplitByChunks)
        assertEquals("2-5,8", restored.workspace.toolPdfSplitRange)
        assertEquals(PdfPageNumberFormat.CJK_PAGE, restored.workspace.toolPdfPageNumberFormat)
        assertEquals(PdfPageNumberPosition.TOP_RIGHT, restored.workspace.toolPdfPageNumberPosition)
        assertTrue(restored.workspace.toolPdfPageNumberSkipFirst)
        assertEquals(ImageGridMode.GRID_3X2, restored.workspace.toolImageGridMode)
        assertEquals(OcrScript.JAPANESE, restored.workspace.toolOcrScript)
        assertEquals(ScanEnhanceMode.GRAYSCALE_CLEAN, restored.workspace.toolScanEnhanceMode)
        assertEquals(A4LayoutMode.PHOTO_GRID_2X2, restored.workspace.toolA4LayoutMode)

        // Sensitive state stays empty/null after restore
        assertEquals("", restored.quickImport.homeArchivePassword)
        assertEquals("", restored.workspace.toolArchivePassword)
        assertNull(restored.backup.pendingBackupRestorePath)
        assertEquals("", restored.workspace.toolPdfSignImagePath)
        assertTrue(restored.quickImport.pendingImportFiles.isEmpty())
        assertTrue(restored.workspace.toolStagedFiles.isEmpty())
        assertTrue(restored.pipeline.pipelineStagedFiles.isEmpty())

        // Clearing activeToolWorkspace removes its key cleanly
        HomeSavedStateBridge.save(
            handle,
            restored.copy(workspace = restored.workspace.copy(activeToolWorkspace = null))
        )
        assertFalse(handle.contains(HomeSavedStateBridge.KEY_ACTIVE_TOOL_WORKSPACE))
        val cleared = HomeSavedStateBridge.restore(handle, HomeUiState())
        assertNull(cleared.workspace.activeToolWorkspace)
        assertTrue(cleared.secondaryRoutes.isEmpty())
    }

    @Test
    fun homeSavedStateBridge_restoreStripExifWorkspaceEnablesStripExifOption() {
        val handle = SavedStateHandle()
        HomeSavedStateBridge.save(
            handle,
            HomeUiState(
                selectedTab = OmniTab.TOOLS,
                workspace = WorkspaceUiState(activeToolWorkspace = ToolWorkspaceId.WORKFLOW_STRIP_EXIF)
            )
        )

        val base = HomeUiState()
        assertFalse(base.workspace.toolImageEditOptions.stripExif)

        val restored = HomeSavedStateBridge.restore(handle, base)
        assertEquals(ToolWorkspaceId.WORKFLOW_STRIP_EXIF, restored.workspace.activeToolWorkspace)
        assertTrue(restored.workspace.toolImageEditOptions.stripExif)

        // Other workspaces leave stripExif untouched
        val otherHandle = SavedStateHandle()
        HomeSavedStateBridge.save(
            otherHandle,
            HomeUiState(
                selectedTab = OmniTab.TOOLS,
                workspace = WorkspaceUiState(activeToolWorkspace = ToolWorkspaceId.WORKFLOW_PDF_SPLIT)
            )
        )
        val restoredOther = HomeSavedStateBridge.restore(otherHandle, base)
        assertFalse(restoredOther.workspace.toolImageEditOptions.stripExif)
    }

    @Test
    fun homeSavedStateBridge_corruptedAndWrongTypedValuesFallbackSafely() {
        val handle = SavedStateHandle()
        handle[HomeSavedStateBridge.KEY_SELECTED_TAB] = "UNKNOWN_TAB"
        handle[HomeSavedStateBridge.KEY_ACTIVE_TOOL_WORKSPACE] = "NON_EXISTENT_TOOL"
        handle[HomeSavedStateBridge.KEY_SELECTED_QUALITY] = 999
        handle[HomeSavedStateBridge.KEY_TOOL_SELECTED_QUALITY] = "INVALID_QUALITY"
        handle[HomeSavedStateBridge.KEY_TOOL_PDF_SPLIT_BY_CHUNKS] = "not_a_boolean"
        handle[HomeSavedStateBridge.KEY_TOOL_PDF_SPLIT_RANGE] = "1-2,".repeat(120)
        handle[HomeSavedStateBridge.KEY_TOOL_PDF_PAGE_NUMBER_FORMAT] = "BROKEN"
        handle[HomeSavedStateBridge.KEY_TOOL_PDF_PAGE_NUMBER_POSITION] = "BROKEN"
        handle[HomeSavedStateBridge.KEY_TOOL_PDF_PAGE_NUMBER_SKIP_FIRST] = 42
        handle[HomeSavedStateBridge.KEY_TOOL_IMAGE_GRID_MODE] = "GRID_99X99"
        handle[HomeSavedStateBridge.KEY_TOOL_OCR_SCRIPT] = "MARTIAN"
        handle[HomeSavedStateBridge.KEY_TOOL_SCAN_ENHANCE_MODE] = "LASER"
        handle[HomeSavedStateBridge.KEY_TOOL_A4_LAYOUT_MODE] = "POSTER"

        val base = HomeUiState(
            selectedTab = OmniTab.SETTINGS,
            quickImport = QuickImportUiState(
                selectedQuality = QualityPreset.LOSSLESS
            ),
            workspace = WorkspaceUiState(
                activeToolWorkspace = null,
                toolSelectedQuality = QualityPreset.RECOMMENDED,
                toolPdfSplitByChunks = false,
                toolPdfPageNumberFormat = PdfPageNumberFormat.PAGE_ONLY,
                toolPdfPageNumberPosition = PdfPageNumberPosition.BOTTOM_RIGHT,
                toolPdfPageNumberSkipFirst = false,
                toolImageGridMode = ImageGridMode.GRID_3X1,
                toolOcrScript = OcrScript.KOREAN,
                toolScanEnhanceMode = ScanEnhanceMode.COLOR_ENHANCED,
                toolA4LayoutMode = A4LayoutMode.INVOICE_4UP
            )
        )

        val restored = HomeSavedStateBridge.restore(handle, base)
        assertEquals(OmniTab.SETTINGS, restored.selectedTab)
        assertNull(restored.workspace.activeToolWorkspace)
        assertEquals(QualityPreset.LOSSLESS, restored.quickImport.selectedQuality)
        assertEquals(QualityPreset.RECOMMENDED, restored.workspace.toolSelectedQuality)
        assertFalse(restored.workspace.toolPdfSplitByChunks)
        assertTrue(restored.workspace.toolPdfSplitRange.length <= 256)
        assertEquals(PdfPageNumberFormat.PAGE_ONLY, restored.workspace.toolPdfPageNumberFormat)
        assertEquals(PdfPageNumberPosition.BOTTOM_RIGHT, restored.workspace.toolPdfPageNumberPosition)
        assertFalse(restored.workspace.toolPdfPageNumberSkipFirst)
        assertEquals(ImageGridMode.GRID_3X1, restored.workspace.toolImageGridMode)
        assertEquals(OcrScript.KOREAN, restored.workspace.toolOcrScript)
        assertEquals(ScanEnhanceMode.COLOR_ENHANCED, restored.workspace.toolScanEnhanceMode)
        assertEquals(A4LayoutMode.INVOICE_4UP, restored.workspace.toolA4LayoutMode)
    }

    @Test
    fun settingsAppearanceController_pureTransitionsAndWidgetHideFilename() {
        val initial = HomeUiState()
        assertFalse(initial.appearance.widgetHideFilename)

        val hidden = SettingsAppearanceController.applyWidgetHideFilename(initial, true)
        assertTrue(hidden.appearance.widgetHideFilename)
        val shown = SettingsAppearanceController.applyWidgetHideFilename(hidden, false)
        assertFalse(shown.appearance.widgetHideFilename)

        val styled = SettingsAppearanceController.applyColorStyle(
            SettingsAppearanceController.applyAccentPreset(
                SettingsAppearanceController.applyAppLanguage(
                    SettingsAppearanceController.applyThemeMode(
                        SettingsAppearanceController.applyLiquidGlassLevel(initial, LiquidGlassLevel.ULTRA),
                        ThemeMode.DARK
                    ),
                    AppLanguage.EN
                ),
                AccentPreset.TERRACOTTA
            ),
            ColorStyle.TINTED
        )
        assertEquals(LiquidGlassLevel.ULTRA, styled.appearance.liquidGlassLevel)
        assertEquals(ThemeMode.DARK, styled.appearance.themeMode)
        assertEquals(AppLanguage.EN, styled.appearance.appLanguage)
        assertEquals(AccentPreset.TERRACOTTA, styled.appearance.accentPreset)
        assertEquals(ColorStyle.TINTED, styled.appearance.colorStyle)
        assertNull(styled.appearance.duotonePreset)
        assertFalse(styled.appearance.dynamicColorEnabled)

        val customAccent = SettingsAppearanceController.applyCustomAccentColor(styled, 0x123456L)
        assertEquals(0xFF123456L, customAccent.appearance.customAccentArgb)
        assertTrue(customAccent.appearance.customAccentEnabled)
        assertTrue(customAccent.appearance.hasSavedCustomAccent)

        val dynamic = SettingsAppearanceController.applyDynamicColor(
            SettingsAppearanceController.applyDuotonePreset(customAccent, DuotonePreset.SEA_SALT_COCOA),
            true
        )
        assertTrue(dynamic.appearance.dynamicColorEnabled)
        assertNull(dynamic.appearance.duotonePreset)

        // Duotone repeat-tap swaps palette direction and single<->duotone switch preserves last preset
        val duo1 = SettingsAppearanceController.applyDuotonePreset(initial, DuotonePreset.SEA_SALT_COCOA)
        assertEquals(DuotonePreset.SEA_SALT_COCOA, duo1.appearance.duotonePreset)
        assertFalse(duo1.appearance.duotoneSwapped)
        val duo2 = SettingsAppearanceController.applyDuotonePreset(duo1, DuotonePreset.SEA_SALT_COCOA)
        assertTrue(duo2.appearance.duotoneSwapped)
        val swappedBack = SettingsAppearanceController.applyDuotoneSwap(duo2)
        assertFalse(swappedBack.appearance.duotoneSwapped)
        val single = SettingsAppearanceController.applySwitchToSingleColorTheme(swappedBack)
        assertNull(single.appearance.duotonePreset)
        val backToDuo = SettingsAppearanceController.applySwitchToDuotoneTheme(single)
        assertEquals(DuotonePreset.SEA_SALT_COCOA, backToDuo.appearance.duotonePreset)

        // Corner radius clamping + invalid float safety
        assertEquals(
            UserPreferencesRepository.MIN_CORNER_RADIUS_DP,
            SettingsAppearanceController.applyCornerRadius(initial, 1f).appearance.cornerRadiusDp,
            1e-4f
        )
        assertEquals(
            UserPreferencesRepository.MAX_CORNER_RADIUS_DP,
            SettingsAppearanceController.applyCornerRadius(initial, 99f).appearance.cornerRadiusDp,
            1e-4f
        )
        assertEquals(
            UserPreferencesRepository.DEFAULT_CORNER_RADIUS_DP,
            SettingsAppearanceController.applyCornerRadius(initial, Float.NaN).appearance.cornerRadiusDp,
            1e-4f
        )

        val tileAndSlider = SettingsAppearanceController.applyOutputSubfolder(
            SettingsAppearanceController.applySliderStyle(
                SettingsAppearanceController.applyTileStyle(initial, TileStyle.CLASSIC),
                SliderStyle.DEFAULT_M3
            ),
            "CustomExports",
            BannerEvent(7L, "updated")
        )
        assertEquals(TileStyle.CLASSIC, tileAndSlider.appearance.tileStyle)
        assertEquals(SliderStyle.DEFAULT_M3, tileAndSlider.appearance.sliderStyle)
        assertEquals("CustomExports", tileAndSlider.appearance.outputSubfolder)
        assertEquals(7L, tileAndSlider.bannerEvent?.id)

        val reloaded = SettingsAppearanceController.applyReloadedPreferences(
            state = initial,
            appLanguage = AppLanguage.JA,
            themeMode = ThemeMode.LIGHT,
            dynamicColorEnabled = false,
            accentPreset = AccentPreset.IOS_BLUE,
            colorStyle = ColorStyle.MONOCHROME,
            customAccentEnabled = false,
            customAccentArgb = 0xFF00AAFFL,
            hasSavedCustomAccent = true,
            duotonePreset = DuotonePreset.SEA_SALT_COCOA,
            duotoneSwappedPresets = setOf(DuotonePreset.SEA_SALT_COCOA),
            lastDuotonePreset = DuotonePreset.SEA_SALT_COCOA,
            liquidGlassLevel = LiquidGlassLevel.NONE,
            cornerRadiusDp = 16f,
            tileStyle = TileStyle.STAMP_SLOT,
            sliderStyle = SliderStyle.SEA_WAVE,
            outputSubfolder = "Synced",
            widgetHideFilename = true
        )
        assertEquals(AppLanguage.JA, reloaded.appearance.appLanguage)
        assertEquals(ColorStyle.MONOCHROME, reloaded.appearance.colorStyle)
        assertTrue(reloaded.appearance.duotoneSwapped)
        assertTrue(reloaded.appearance.widgetHideFilename)
        assertEquals("Synced", reloaded.appearance.outputSubfolder)
    }

    @Test
    fun historyTaskController_inspectionLifecycleAndCancellationGuard() = runBlocking {
        val state = MutableStateFlow(HomeUiState())
        val tokenCounter = AtomicLong(1L)
        val report = FileInspectionReport(
            fileName = "converted.pdf",
            format = FileFormat.PDF,
            fileSizeBytes = 2048L,
            fields = listOf(FileInspectionField("pages", "4"))
        )
        val gate = CompletableDeferred<Unit>()
        val started = CompletableDeferred<Unit>()

        // 1. Inspecting -> Report -> Dismiss
        val job = async {
            HistoryTaskController.runInspectionLifecycle(
                task = sampleTask(),
                uiState = state,
                token = 1L,
                currentToken = tokenCounter::get,
                missingBanner = { BannerEvent(99L, "missing") },
                resolveAndInspect = {
                    started.complete(Unit)
                    gate.await()
                    report
                }
            )
        }
        started.await()
        assertTrue(state.value.isInspectingFile)
        assertNull(state.value.activeInspectionReport)

        gate.complete(Unit)
        job.await()
        assertFalse(state.value.isInspectingFile)
        assertEquals(report, state.value.activeInspectionReport)

        HistoryTaskController.dismissInspectionState(state)
        assertFalse(state.value.isInspectingFile)
        assertNull(state.value.activeInspectionReport)

        // 2. Missing file emits localized banner and clears spinner
        HistoryTaskController.runInspectionLifecycle(
            task = sampleTask(),
            uiState = state,
            token = 1L,
            currentToken = tokenCounter::get,
            missingBanner = { BannerEvent(100L, "file missing") },
            resolveAndInspect = { null }
        )
        assertFalse(state.value.isInspectingFile)
        assertNull(state.value.activeInspectionReport)
        assertEquals("file missing", state.value.bannerEvent?.message)
        state.value = state.value.copy(bannerEvent = null)

        // 3. Unexpected exception clears spinner and emits banner
        HistoryTaskController.runInspectionLifecycle(
            task = sampleTask(),
            uiState = state,
            token = 1L,
            currentToken = tokenCounter::get,
            missingBanner = { BannerEvent(101L, "error fallback") },
            resolveAndInspect = { throw IOException("boom") }
        )
        assertFalse(state.value.isInspectingFile)
        assertNull(state.value.activeInspectionReport)
        assertEquals("error fallback", state.value.bannerEvent?.message)

        // 4. Stale token completion must not overwrite newer in-flight inspection
        state.value = HomeUiState(isInspectingFile = true, activeInspectionReport = null)
        tokenCounter.set(2L)
        HistoryTaskController.runInspectionLifecycle(
            task = sampleTask(),
            uiState = state,
            token = 1L,
            currentToken = tokenCounter::get,
            missingBanner = { BannerEvent(102L, "stale") },
            resolveAndInspect = { report }
        )
        assertTrue("Stale token must not clear active newer inspection", state.value.isInspectingFile)
        assertNull(state.value.activeInspectionReport)

        // 5. CancellationException rethrows cleanly
        try {
            HistoryTaskController.runInspectionLifecycle(
                task = sampleTask(),
                uiState = state,
                token = 2L,
                currentToken = tokenCounter::get,
                missingBanner = { BannerEvent(103L, "unused") },
                resolveAndInspect = { throw CancellationException("cancelled") }
            )
            fail("Expected CancellationException to propagate")
        } catch (_: CancellationException) {
            assertFalse(state.value.isInspectingFile)
        }

        // 6. copyBoundedStream bounds check + empty rejection + display name & format resolution
        val okDest = tempFolder.newFile("ok.bin")
        assertEquals(
            StreamCopyResult.COPIED,
            HistoryTaskController.copyBoundedStream(ByteArrayInputStream(byteArrayOf(1, 2, 3, 4)), okDest, maxBytes = 4L)
        )
        assertEquals(4L, okDest.length())

        val emptyDest = tempFolder.newFile("empty.bin")
        assertEquals(
            StreamCopyResult.UNREADABLE,
            HistoryTaskController.copyBoundedStream(ByteArrayInputStream(ByteArray(0)), emptyDest, maxBytes = 64L)
        )

        val tooBigDest = tempFolder.newFile("big.bin")
        assertEquals(
            StreamCopyResult.TOO_LARGE,
            HistoryTaskController.copyBoundedStream(ByteArrayInputStream(ByteArray(32)), tooBigDest, maxBytes = 16L)
        )

        val jpgTask = sampleTask(targetFormat = FileFormat.JPG)
        assertEquals(FileFormat.ZIP, HistoryTaskController.resolveInspectionFormat(jpgTask, "pages_split.zip"))
        assertEquals(FileFormat.ZIP, HistoryTaskController.resolveInspectionFormat(jpgTask, "GRID_OUTPUT.ZIP"))
        assertEquals(FileFormat.TGZ, HistoryTaskController.resolveInspectionFormat(jpgTask, "bundle.tar.gz"))
        assertEquals(FileFormat.TBZ2, HistoryTaskController.resolveInspectionFormat(jpgTask, "bundle.tar.bz2"))
        assertEquals(FileFormat.TXZ, HistoryTaskController.resolveInspectionFormat(jpgTask, "bundle.tar.xz"))
        assertEquals(FileFormat.JPG, HistoryTaskController.resolveInspectionFormat(jpgTask, "no_extension"))
        assertEquals(FileFormat.JPG, HistoryTaskController.resolveInspectionFormat(jpgTask, "file.unknownext"))
        assertEquals(FileFormat.PDF, HistoryTaskController.resolveInspectionFormat(sampleTask(), "converted.pdf"))

        assertEquals("converted.pdf", HistoryTaskController.resolveInspectionDisplayName(sampleTask()))
        assertEquals(
            "report.pdf",
            HistoryTaskController.resolveInspectionDisplayName(
                sampleTask(outputDisplayPath = "Download/OmniFormat/...", outputBaseName = "report")
            )
        )
        assertEquals(
            "photo.jpg",
            HistoryTaskController.resolveInspectionDisplayName(
                sampleTask(outputDisplayPath = "...", outputBaseName = "")
            )
        )
        assertNotNull(HistoryTaskController.resolveInspectionDisplayName(sampleTask()))
    }

    @Test
    fun contracts_omniBackStackAndBannerEventDefaults() {
        val defaultBanner = BannerEvent(1L, "hello")
        assertEquals(BannerSeverity.INFO, defaultBanner.severity)
        assertNull(defaultBanner.action)

        val undoBanner = BannerEvent(
            id = 2L,
            message = "deleted",
            severity = BannerSeverity.INFO,
            action = BannerAction.UndoDeleteTask("task-42")
        )
        assertEquals(BannerAction.UndoDeleteTask("task-42"), undoBanner.action)

        var stack = OmniBackStack.clear()
        assertTrue(stack.isEmpty())
        assertTrue(OmniBackStack.pop(stack).isEmpty())

        val wsRoute = OmniRoute.ToolWorkspace(ToolWorkspaceId.WORKFLOW_PDF_SPLIT)
        val runnerRoute = OmniRoute.PipelineRunner("p1")
        val editorRoute = OmniRoute.PipelineEditor("p1", isForking = true)
        stack = OmniBackStack.push(stack, wsRoute)
        stack = OmniBackStack.push(stack, wsRoute) // duplicate top ignored
        assertEquals(listOf(wsRoute), stack)

        stack = OmniBackStack.push(stack, runnerRoute)
        stack = OmniBackStack.push(stack, wsRoute) // re-push moves to top without duplicating
        assertEquals(listOf(runnerRoute, wsRoute), stack)

        stack = OmniBackStack.replaceTop(stack, editorRoute)
        assertEquals(listOf(runnerRoute, editorRoute), stack)

        stack = OmniBackStack.pop(stack)
        assertEquals(listOf(runnerRoute), stack)
    }

    @Test
    fun architecture_homeViewModelShrunkAndDelegatesCleanly() {
        val vmFile = resolveProjectFile("src/main/java/com/omniformat/app/ui/home/HomeViewModel.kt")
        val contractsFile = resolveProjectFile("src/main/java/com/omniformat/app/ui/home/HomeContracts.kt")
        val workspaceCtrlFile = resolveProjectFile("src/main/java/com/omniformat/app/ui/home/ToolWorkspaceController.kt")
        val backupUpdateCtrlFile = resolveProjectFile("src/main/java/com/omniformat/app/ui/home/BackupAndUpdateController.kt")
        val settingsCtrlFile = resolveProjectFile("src/main/java/com/omniformat/app/ui/home/SettingsAppearanceController.kt")
        val pipelineCtrlFile = resolveProjectFile("src/main/java/com/omniformat/app/ui/home/PipelineFlowController.kt")
        val historyCtrlFile = resolveProjectFile("src/main/java/com/omniformat/app/ui/home/HistoryTaskController.kt")
        val bridgeFile = resolveProjectFile("src/main/java/com/omniformat/app/ui/home/HomeSavedStateBridge.kt")

        val vmLines = vmFile.readLines(Charsets.UTF_8)
        assertTrue(
            "HomeViewModel.kt must be <= 850 lines (actual=${vmLines.size})",
            vmLines.size <= 850
        )

        val vmSrc = vmFile.readText(Charsets.UTF_8)
        val contractsSrc = contractsFile.readText(Charsets.UTF_8)
        assertTrue(vmSrc.contains("private val savedStateHandle: SavedStateHandle"))
        assertTrue(vmSrc.contains("private val mediaFileInspector: MediaFileInspector"))
        assertTrue(contractsSrc.contains("val widgetHideFilename: Boolean = false"))
        assertTrue(contractsSrc.contains("val activeInspectionReport: FileInspectionReport? = null"))
        assertTrue(contractsSrc.contains("val isInspectingFile: Boolean = false"))
        assertTrue(contractsSrc.contains("sealed interface OmniUiAction"))
        assertTrue(contractsSrc.contains("sealed interface OmniRoute"))
        assertTrue(contractsSrc.contains("enum class BannerSeverity"))
        assertTrue(vmSrc.contains("HomeSavedStateBridge.restore("))
        assertTrue(vmSrc.contains("HomeSavedStateBridge.save("))
        assertTrue(vmSrc.contains("SettingsAppearanceController("))
        assertTrue(vmSrc.contains("PipelineFlowController("))
        assertTrue(vmSrc.contains("HistoryTaskController("))
        assertTrue(vmSrc.contains("ToolWorkspaceController("))
        assertTrue(vmSrc.contains("BackupAndUpdateController("))
        assertTrue(vmSrc.contains("fun dispatch(action: OmniUiAction)"))
        assertTrue(vmSrc.contains("fun setWidgetHideFilename(hide: Boolean)"))
        assertTrue(vmSrc.contains("fun inspectTaskFile(task: ConversionTask)"))
        assertTrue(vmSrc.contains("fun dismissFileInspection()"))
        assertTrue(vmSrc.contains("fun clearHistoryRecords()"))
        assertTrue(vmSrc.contains("fun deleteHistoryTasks(ids: Set<String>)"))
        assertTrue(vmSrc.contains("fun undoDeleteHistoryTask(taskId: String)"))
        assertTrue(vmSrc.contains("fun finalizePendingDelete(taskId: String)"))

        assertTrue(contractsFile.length() > 0L)
        assertTrue(workspaceCtrlFile.length() > 0L)
        assertTrue(backupUpdateCtrlFile.length() > 0L)
        assertTrue(settingsCtrlFile.length() > 0L)
        assertTrue(pipelineCtrlFile.length() > 0L)
        assertTrue(historyCtrlFile.length() > 0L)

        // Strip comments from HomeSavedStateBridge.kt and ensure zero references to sensitive state fields
        val bridgeCodeOnly = bridgeFile.readText(Charsets.UTF_8)
            .replace(Regex("""/\*[\s\S]*?\*/"""), "")
            .replace(Regex("""//.*"""), "")
        val forbiddenRefs = listOf(
            "homeArchivePassword",
            "toolArchivePassword",
            "pendingBackupRestorePath",
            "toolPdfSignImagePath",
            "sourcePaths",
            "cachedPath"
        )
        for (ref in forbiddenRefs) {
            assertFalse(
                "HomeSavedStateBridge.kt code must never reference sensitive field '$ref'",
                bridgeCodeOnly.contains(ref)
            )
        }
    }
}
