package com.omniformat.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.omniformat.app.domain.model.AppLanguage
import com.omniformat.app.domain.model.AppUpdateReleaseInfo
import com.omniformat.app.domain.model.AppUpdateState
import com.omniformat.app.domain.model.ColorStyle
import com.omniformat.app.domain.model.ConversionPipeline
import com.omniformat.app.domain.model.ConversionTask
import com.omniformat.app.domain.model.DuotonePreset
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.LiquidGlassLevel
import com.omniformat.app.domain.model.OmniTab
import com.omniformat.app.domain.model.PipelineInputDomain
import com.omniformat.app.domain.model.PipelineStep
import com.omniformat.app.domain.model.PipelineStepKind
import com.omniformat.app.domain.model.QualityPreset
import com.omniformat.app.domain.model.SliderStyle
import com.omniformat.app.domain.model.TaskStatus
import com.omniformat.app.domain.model.ThemeMode
import com.omniformat.app.domain.model.TileStyle
import com.omniformat.app.ui.components.AppUpdateSheet
import com.omniformat.app.ui.components.FloatingGlassNavBar
import com.omniformat.app.ui.components.FloatingGlassNavRail
import com.omniformat.app.ui.components.FloatingLiquidGlassTopBar
import com.omniformat.app.ui.components.HeroImportCard
import com.omniformat.app.ui.components.OmniRangeSlider
import com.omniformat.app.ui.components.OmniSelectableTile
import com.omniformat.app.ui.components.OmniSlider
import com.omniformat.app.ui.components.TaskRecordCard
import com.omniformat.app.ui.components.isAllowedLicenseHttpsUrl
import com.omniformat.app.ui.home.HomeHistoryFilter
import com.omniformat.app.ui.home.HomePlatformActions
import com.omniformat.app.ui.home.HomeTabListContent
import com.omniformat.app.ui.home.OmniRoute
import com.omniformat.app.ui.home.buildHomeTopBarTrailing
import com.omniformat.app.ui.theme.OmniFormatTheme
import com.omniformat.app.ui.theme.stringsForLanguage
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class UiSnapshotRoborazziTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun sampleCompletedTask(): ConversionTask = ConversionTask(
        id = "task-ok-1",
        sourceName = "quarterly_report.pdf",
        sourceFormat = FileFormat.PDF,
        targetFormat = FileFormat.DOCX,
        quality = QualityPreset.RECOMMENDED,
        fileSizeText = "4.2 MB",
        outputSizeText = "2.9 MB",
        sourceSizeBytes = 4_200_000L,
        outputSizeBytes = 2_900_000L,
        progress = 1f,
        status = TaskStatus.COMPLETED,
        outputDisplayPath = "Download/OmniFormat/quarterly_report.docx",
        outputUriString = "content://media/external/downloads/1",
        timestampText = "21:18"
    )

    private fun sampleFailedTask(): ConversionTask = ConversionTask(
        id = "task-fail-1",
        sourceName = "locked_archive.zip",
        sourceFormat = FileFormat.ZIP,
        targetFormat = FileFormat.TAR,
        quality = QualityPreset.RECOMMENDED,
        fileSizeText = "12.5 MB",
        progress = 0.4f,
        status = TaskStatus.FAILED,
        outputDisplayPath = "",
        timestampText = "21:19",
        errorMessage = "Password required to extract encrypted archive"
    )

    private fun sampleUpdateState(): AppUpdateState.Available = AppUpdateState.Available(
        currentVersion = "1.4.0",
        release = AppUpdateReleaseInfo(
            tagName = "v1.4.1",
            versionName = "1.4.1",
            releaseNotes = "- Accessibility & large font polish\n- Smooth 220ms foreground theme transitions\n- Roborazzi golden visual snapshots",
            htmlUrl = "https://github.com/luckvyrth/OmniFormat/releases/tag/v1.4.1",
            apkAssetName = "OmniFormat-1.4.1-arm64-v8a.apk",
            apkDownloadUrl = "https://github.com/luckvyrth/OmniFormat/releases/download/v1.4.1/OmniFormat-1.4.1-arm64-v8a.apk",
            apkSizeBytes = 28_400_000L,
            matchedAbi = "arm64-v8a",
            expectedSha256 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
            sha256SumsUrl = null
        )
    )

    @Composable
    private fun SnapshotHost(
        themeMode: ThemeMode = ThemeMode.LIGHT,
        duotonePreset: DuotonePreset? = null,
        duotoneSwapped: Boolean = true,
        fontScale: Float = 1f,
        widthDp: Dp = 390.dp,
        paddingDp: Dp = 16.dp,
        language: AppLanguage = AppLanguage.ZH_CN,
        content: @Composable () -> Unit
    ) {
        val baseDensity = LocalDensity.current
        OmniFormatTheme(
            themeMode = themeMode,
            duotonePreset = duotonePreset,
            duotoneSwapped = duotoneSwapped,
            colorStyle = ColorStyle.VIVID,
            liquidGlassLevel = LiquidGlassLevel.NONE,
            appLanguage = language
        ) {
            CompositionLocalProvider(
                LocalDensity provides Density(
                    density = baseDensity.density,
                    fontScale = fontScale
                )
            ) {
                Box(
                    modifier = Modifier
                        .width(widthDp)
                        .background(MaterialTheme.colorScheme.background)
                        .padding(paddingDp)
                ) {
                    content()
                }
            }
        }
    }

    private fun settleAndCapture(fileName: String) {
        composeRule.mainClock.advanceTimeBy(400L)
        composeRule.waitForIdle()
        composeRule.onRoot().captureRoboImage(
            filePath = "src/test/snapshots/images/$fileName"
        )
    }

    @Test
    fun navBar_light_dark_duotone_and_fontScale1_5() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            SnapshotHost(themeMode = ThemeMode.LIGHT, paddingDp = 0.dp) {
                FloatingGlassNavBar(
                    selectedTab = OmniTab.HOME,
                    onSelectTab = {}
                )
            }
        }
        settleAndCapture("nav_bar_light.png")
    }

    @Test
    fun navBar_dark() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            SnapshotHost(themeMode = ThemeMode.DARK, paddingDp = 0.dp) {
                FloatingGlassNavBar(
                    selectedTab = OmniTab.TOOLS,
                    onSelectTab = {}
                )
            }
        }
        settleAndCapture("nav_bar_dark.png")
    }

    @Test
    fun navBar_duotoneEbonyTeaRose() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            SnapshotHost(duotonePreset = DuotonePreset.EBONY_TEA_ROSE, paddingDp = 0.dp) {
                FloatingGlassNavBar(
                    selectedTab = OmniTab.SETTINGS,
                    onSelectTab = {}
                )
            }
        }
        settleAndCapture("nav_bar_duotone_ebony_tea_rose.png")
    }

    @Test
    fun navBar_fontScale1_5_expandsWithoutClipping() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            SnapshotHost(themeMode = ThemeMode.LIGHT, fontScale = 1.5f, paddingDp = 0.dp) {
                FloatingGlassNavBar(
                    selectedTab = OmniTab.HOME,
                    onSelectTab = {}
                )
            }
        }
        composeRule.mainClock.advanceTimeBy(400L)
        composeRule.waitForIdle()
        val tabBounds = composeRule.onNodeWithTag("nav_tab_HOME").getUnclippedBoundsInRoot()
        val tabHeight = tabBounds.bottom - tabBounds.top
        assertTrue(
            "Expected nav tab height to expand for fontScale=1.5f, got $tabHeight",
            tabHeight >= 50.dp
        )
        composeRule.onRoot().captureRoboImage(
            filePath = "src/test/snapshots/images/nav_bar_font_scale_1_5.png"
        )
    }

    @Test
    fun heroImportCard_light_and_hasButtonRole() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            SnapshotHost(themeMode = ThemeMode.LIGHT) {
                HeroImportCard(onImportClick = {}, onCategoryClick = {})
            }
        }
        composeRule.mainClock.advanceTimeBy(300L)
        composeRule.waitForIdle()
        val audioRole = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)
        composeRule.onNode(
            audioRole.and(
                SemanticsMatcher("has text 音频") { node ->
                    node.config.contains(SemanticsProperties.Text) &&
                        node.config[SemanticsProperties.Text].any { it.text == "音频" }
                }
            )
        ).assertExists()
        composeRule.onRoot().captureRoboImage(
            filePath = "src/test/snapshots/images/hero_import_card_light.png"
        )
    }

    @Test
    fun heroImportCard_duotoneEbonyTeaRose() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            SnapshotHost(duotonePreset = DuotonePreset.EBONY_TEA_ROSE) {
                HeroImportCard(onImportClick = {}, onCategoryClick = {})
            }
        }
        settleAndCapture("hero_import_card_duotone.png")
    }

    @Test
    fun taskRecordCards_completedAndFailed_light() {
        composeRule.mainClock.autoAdvance = false
        val completed = sampleCompletedTask()
        val failed = sampleFailedTask()
        composeRule.setContent {
            SnapshotHost(themeMode = ThemeMode.LIGHT) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    TaskRecordCard(
                        task = completed,
                        onDelete = {},
                        onCancel = {},
                        onShare = {},
                        onOpen = {}
                    )
                    TaskRecordCard(
                        task = failed,
                        onDelete = {},
                        onCancel = {},
                        onShare = {},
                        onOpen = {}
                    )
                }
            }
        }
        composeRule.mainClock.advanceTimeBy(300L)
        composeRule.waitForIdle()
        // Failed card must NOT expose OnClick semantics when not in selectionMode
        composeRule.onNode(
            SemanticsMatcher("failed task card without OnClick") { node ->
                node.config.contains(SemanticsProperties.Text) &&
                    node.config[SemanticsProperties.Text].any { it.text == failed.sourceName } &&
                    !node.config.contains(SemanticsActions.OnClick)
            }
        ).assertExists()
        composeRule.onRoot().captureRoboImage(
            filePath = "src/test/snapshots/images/task_record_cards_light.png"
        )
    }

    @Test
    fun taskRecordCards_dark() {
        composeRule.mainClock.autoAdvance = false
        val completed = sampleCompletedTask()
        val failed = sampleFailedTask()
        composeRule.setContent {
            SnapshotHost(themeMode = ThemeMode.DARK) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    TaskRecordCard(
                        task = completed,
                        onDelete = {},
                        onCancel = {},
                        onShare = {},
                        onOpen = {}
                    )
                    TaskRecordCard(
                        task = failed,
                        onDelete = {},
                        onCancel = {},
                        onShare = {},
                        onOpen = {}
                    )
                }
            }
        }
        settleAndCapture("task_record_cards_dark.png")
    }

    @Test
    fun emptyRecentStateCard_light() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            SnapshotHost(themeMode = ThemeMode.LIGHT, paddingDp = 0.dp) {
                Box(modifier = Modifier.height(640.dp)) {
                    val activeTasks = remember { MutableStateFlow(emptyList<ConversionTask>()) }
                    HomeTabListContent(
                        activeTasksFlow = activeTasks,
                        recentTasks = emptyList(),
                        isImporting = false,
                        topContentPadding = 16.dp,
                        listState = rememberLazyListState(),
                        historyFilterExpanded = false,
                        onHistoryFilterExpandedChange = {},
                        historySearchQuery = "",
                        onHistorySearchQueryChange = {},
                        selectedHistoryFilter = HomeHistoryFilter.ALL,
                        onSelectHistoryFilter = {},
                        historySelectionMode = false,
                        onHistorySelectionModeChange = {},
                        selectedTaskIds = emptySet(),
                        onSelectedTaskIdsChange = {},
                        onAction = {},
                        platformActions = HomePlatformActions(),
                        onRequestRename = {},
                        onRequestOcrPreview = {},
                        onRequestCompareImages = {},
                        onRequestContinue = {}
                    )
                }
            }
        }
        settleAndCapture("empty_recent_state_light.png")
    }

    @Test
    fun selectableTiles_enforce48dpMinTouch_andShowAllStyles() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            SnapshotHost(duotonePreset = DuotonePreset.EBONY_TEA_ROSE) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OmniSelectableTile(
                            title = "STAMP",
                            selected = true,
                            onClick = {},
                            compact = true,
                            styleOverride = TileStyle.STAMP_SLOT,
                            modifier = Modifier.weight(1f)
                        )
                        OmniSelectableTile(
                            title = "POSTCARD",
                            selected = false,
                            onClick = {},
                            compact = true,
                            styleOverride = TileStyle.POSTCARD,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OmniSelectableTile(
                            title = "IVORY",
                            selected = true,
                            onClick = {},
                            compact = true,
                            styleOverride = TileStyle.STAMP_IVORY,
                            modifier = Modifier.weight(1f)
                        )
                        OmniSelectableTile(
                            title = "CLASSIC",
                            selected = false,
                            onClick = {},
                            compact = true,
                            styleOverride = TileStyle.CLASSIC,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
        composeRule.mainClock.advanceTimeBy(300L)
        composeRule.waitForIdle()
        val stampBounds = composeRule.onNodeWithText("STAMP").getUnclippedBoundsInRoot()
        val stampHeight = stampBounds.bottom - stampBounds.top
        assertTrue(
            "Expected compact OmniSelectableTile touch target height >= 48.dp, got $stampHeight",
            stampHeight >= 48.dp
        )
        composeRule.onRoot().captureRoboImage(
            filePath = "src/test/snapshots/images/selectable_tiles_duotone.png"
        )
    }

    @Test
    fun sliders_exposeDualRangeThumbA11y_andCaptureDark() {
        composeRule.mainClock.autoAdvance = false
        val zhStrings = stringsForLanguage(AppLanguage.ZH_CN)
        composeRule.setContent {
            SnapshotHost(themeMode = ThemeMode.DARK) {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    OmniSlider(
                        value = 0.62f,
                        onValueChange = {},
                        valueRange = 0f..1f,
                        styleOverride = SliderStyle.PRISM_CAPSULE,
                        snapPoints = listOf(0.25f, 0.5f, 0.75f)
                    )
                    OmniRangeSlider(
                        value = 2000f..8000f,
                        onValueChange = {},
                        valueRange = 0f..10000f,
                        minGap = 500f
                    )
                }
            }
        }
        composeRule.mainClock.advanceTimeBy(300L)
        composeRule.waitForIdle()
        composeRule.onAllNodesWithContentDescription(zhStrings.v140.rangeSliderStartDesc).assertCountEquals(1)
        composeRule.onAllNodesWithContentDescription(zhStrings.v140.rangeSliderEndDesc).assertCountEquals(1)
        composeRule.onRoot().captureRoboImage(
            filePath = "src/test/snapshots/images/sliders_dark.png"
        )
    }

    @Test
    fun appUpdateSheet_available_light() {
        composeRule.mainClock.autoAdvance = false
        val state = sampleUpdateState()
        composeRule.setContent {
            SnapshotHost(themeMode = ThemeMode.LIGHT) {
                AppUpdateSheet(
                    state = state,
                    onDismiss = {},
                    onStartDownload = {},
                    onCancelDownload = {},
                    onInstallApk = {},
                    onGrantInstallPermission = {},
                    onRetryCheck = {},
                    onOpenReleaseInBrowser = {}
                )
            }
        }
        composeRule.mainClock.advanceTimeBy(500L)
        composeRule.waitForIdle()
        composeRule.onNode(isDialog()).captureRoboImage(
            filePath = "src/test/snapshots/images/app_update_sheet_light.png"
        )
    }

    @Test
    @Config(qualifiers = "w900dp-h600dp-xhdpi")
    fun navRail_tabletW900dp_fontScale1_5() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            SnapshotHost(
                duotonePreset = DuotonePreset.EBONY_TEA_ROSE,
                fontScale = 1.5f,
                widthDp = 900.dp,
                paddingDp = 0.dp
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(480.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FloatingGlassNavRail(
                        selectedTab = OmniTab.TOOLS,
                        onSelectTab = {}
                    )
                    Box(modifier = Modifier.weight(1f).padding(24.dp)) {
                        HeroImportCard(onImportClick = {}, onCategoryClick = {})
                    }
                }
            }
        }
        composeRule.mainClock.advanceTimeBy(400L)
        composeRule.waitForIdle()
        composeRule.onRoot().captureRoboImage(
            filePath = "src/test/snapshots/images/tablet_w900dp_rail_font_scale_1_5.png"
        )
    }

    @Test
    fun pipelineRunnerHeader_light_uniformEditDelete() {
        composeRule.mainClock.autoAdvance = false
        val customPipe = ConversionPipeline(
            id = "custom_yy",
            name = "yy",
            inputDomain = PipelineInputDomain.IMAGE,
            steps = listOf(
                PipelineStep(PipelineStepKind.IMAGE_COMPRESS_KB, targetSizeKb = 200),
                PipelineStep(PipelineStepKind.IMAGE_TO_PDF)
            )
        )
        composeRule.setContent {
            SnapshotHost(language = AppLanguage.ZH_CN) {
                val trailing = buildHomeTopBarTrailing(
                    displayedSecondaryRoute = OmniRoute.PipelineRunner("custom_yy"),
                    selectedTab = OmniTab.TOOLS,
                    activePipelineForHeader = customPipe,
                    pipelineEditorCanSave = false,
                    backdropLayer = null,
                    onAction = {},
                    onRequestDeletePipeline = {},
                    onSavePipelineClick = {}
                )
                FloatingLiquidGlassTopBar(
                    title = "yy",
                    isSecondaryTitle = true,
                    showBackButton = true,
                    backDescription = "Back",
                    onBackClick = {},
                    backdropLayer = null,
                    isScrolled = false,
                    trailingContent = trailing
                )
            }
        }
        composeRule.mainClock.advanceTimeBy(400L)
        composeRule.waitForIdle()
        composeRule.onRoot().captureRoboImage(
            filePath = "src/test/snapshots/images/pipeline_runner_header_light.png"
        )
    }

    @Test
    fun navBar_fontScale2_0_doesNotClip() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            SnapshotHost(fontScale = 2.0f) {
                FloatingGlassNavBar(
                    selectedTab = OmniTab.TOOLS,
                    onSelectTab = {}
                )
            }
        }
        composeRule.mainClock.advanceTimeBy(400L)
        composeRule.waitForIdle()
        composeRule.onRoot().captureRoboImage(
            filePath = "src/test/snapshots/images/nav_bar_font_scale_2_0.png"
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp-xhdpi")
    fun taskRecordCard_narrow360dp_light() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            SnapshotHost(widthDp = 360.dp) {
                TaskRecordCard(
                    task = sampleCompletedTask(),
                    onCancel = {},
                    onShare = {},
                    onOpen = {},
                    onRename = {},
                    onDelete = {},
                    onRetry = {},
                    onCompareImages = {},
                    onPreviewOcrText = {},
                    onContinue = {}
                )
            }
        }
        composeRule.mainClock.advanceTimeBy(400L)
        composeRule.waitForIdle()
        composeRule.onRoot().captureRoboImage(
            filePath = "src/test/snapshots/images/narrow_360dp_task_card.png"
        )
    }

    @Test
    fun navBar_rtl_light() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                SnapshotHost(language = AppLanguage.EN) {
                    FloatingGlassNavBar(
                        selectedTab = OmniTab.HOME,
                        onSelectTab = {}
                    )
                }
            }
        }
        composeRule.mainClock.advanceTimeBy(400L)
        composeRule.waitForIdle()
        composeRule.onRoot().captureRoboImage(
            filePath = "src/test/snapshots/images/rtl_nav_bar_light.png"
        )
    }

    @Test
    fun licenseUrlAllowlist_acceptsOnlyGithubHttps() {
        assertTrue(isAllowedLicenseHttpsUrl("https://github.com/luckvyrth/OmniFormat"))
        assertFalse(isAllowedLicenseHttpsUrl("http://github.com/luckvyrth/OmniFormat"))
        assertFalse(isAllowedLicenseHttpsUrl("https://evil.example.com/luckvyrth/OmniFormat"))
        assertFalse(isAllowedLicenseHttpsUrl("https://user:pass@github.com/luckvyrth/OmniFormat"))
        assertFalse(isAllowedLicenseHttpsUrl("javascript:alert(1)"))
    }

    companion object {
        @org.junit.AfterClass
        @JvmStatic
        fun cleanupRobolectricSecurityProviders() {
            for (provider in java.security.Security.getProviders()) {
                val cls = provider.javaClass.name
                if (cls.contains("conscrypt", ignoreCase = true) ||
                    cls.contains("android", ignoreCase = true) ||
                    cls.contains("bouncycastle", ignoreCase = true)
                ) {
                    java.security.Security.removeProvider(provider.name)
                }
            }
        }
    }
}
