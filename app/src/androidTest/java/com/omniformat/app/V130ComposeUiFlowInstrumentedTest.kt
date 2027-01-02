package com.omniformat.app

import android.view.KeyEvent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.omniformat.app.data.preferences.UserPreferencesRepository
import com.omniformat.app.domain.model.AppDistribution
import com.omniformat.app.domain.model.OmniTab
import com.omniformat.app.ui.theme.OmniStrings
import com.omniformat.app.ui.theme.stringsForLanguage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Real Compose UI instrumented flow tests for OmniFormat v1.3.0.
 * Resolves labels dynamically from [UserPreferencesRepository.getAppLanguage] so assertions
 * pass across Chinese, English, and all supported app languages.
 */
@RunWith(AndroidJUnit4::class)
class V130ComposeUiFlowInstrumentedTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    private fun activeStrings(): OmniStrings {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val language = UserPreferencesRepository(context).getAppLanguage()
        return stringsForLanguage(language)
    }

    private fun navTabMatcher(tab: OmniTab): SemanticsMatcher =
        hasTestTag("nav_tab_${tab.name}") and hasClickAction()

    private fun toolsTopTabMatcher(label: String): SemanticsMatcher =
        hasText(label) and hasClickAction() and hasTestTag("nav_tab_TOOLS").not()

    private fun backButtonMatcher(strings: OmniStrings): SemanticsMatcher =
        hasContentDescription(strings.navBackDesc) and hasClickAction()

    private fun waitForExists(matcher: SemanticsMatcher) {
        composeRule.waitUntil(timeoutMillis = WAIT_TIMEOUT_MS) {
            composeRule.onAllNodes(matcher, useUnmergedTree = false)
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
        composeRule.waitForIdle()
    }

    private fun waitForGone(matcher: SemanticsMatcher) {
        composeRule.waitUntil(timeoutMillis = WAIT_TIMEOUT_MS) {
            composeRule.onAllNodes(matcher, useUnmergedTree = false)
                .fetchSemanticsNodes()
                .isEmpty()
        }
        composeRule.waitForIdle()
    }

    private fun verticalLazyListMatcher(): SemanticsMatcher =
        hasScrollToNodeAction() and
            SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)

    private fun scrollLazyListTo(matcher: SemanticsMatcher) {
        val scrollable = composeRule.onAllNodes(verticalLazyListMatcher(), useUnmergedTree = false)
        if (scrollable.fetchSemanticsNodes().isNotEmpty()) {
            scrollable.onFirst().performScrollToNode(matcher)
            composeRule.waitForIdle()
        }
    }

    private fun swipeUpVerticalList() {
        val scrollable = composeRule.onAllNodes(verticalLazyListMatcher(), useUnmergedTree = false)
        if (scrollable.fetchSemanticsNodes().isNotEmpty()) {
            scrollable.onFirst().performTouchInput {
                swipeUp(startY = bottom * 0.72f, endY = top + height * 0.25f)
            }
            composeRule.waitForIdle()
        }
    }

    private fun dismissModalSheet(sheetTitleMatcher: SemanticsMatcher) {
        val dismissMatcher = SemanticsMatcher.keyIsDefined(SemanticsActions.Dismiss) and
            (isDialog() or hasAnyAncestor(isDialog()))
        val dismissNodes = composeRule.onAllNodes(dismissMatcher, useUnmergedTree = false)
        if (dismissNodes.fetchSemanticsNodes().isNotEmpty()) {
            dismissNodes.onFirst().performSemanticsAction(SemanticsActions.Dismiss)
            composeRule.waitForIdle()
            val closed = runCatching {
                composeRule.waitUntil(timeoutMillis = 2_000L) {
                    composeRule.onAllNodes(sheetTitleMatcher, useUnmergedTree = false)
                        .fetchSemanticsNodes()
                        .isEmpty()
                }
                true
            }.getOrDefault(false)
            if (closed) return
        }
        val dialogs = composeRule.onAllNodes(isDialog(), useUnmergedTree = false)
        if (dialogs.fetchSemanticsNodes().isNotEmpty()) {
            dialogs.onFirst().performTouchInput { click(Offset(centerX, 24f)) }
        } else {
            InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        }
        composeRule.waitForIdle()
    }

    private fun navigateBack(strings: OmniStrings) {
        val backNodes = composeRule.onAllNodes(backButtonMatcher(strings), useUnmergedTree = false)
        if (backNodes.fetchSemanticsNodes().isNotEmpty()) {
            backNodes.onFirst().performClick()
        } else {
            composeRule.runOnUiThread {
                composeRule.activity.onBackPressedDispatcher.onBackPressed()
            }
        }
        composeRule.waitForIdle()
    }

    @Test
    fun home_toolsThreeTabs_level2BackPreservesSelectedTab() {
        val strings = activeStrings()

        waitForExists(hasText(strings.importButton))
        composeRule.onNode(hasText(strings.importButton)).assertIsDisplayed()

        // Navigate to Tools tab via bottom nav bar / nav rail
        composeRule.onNode(navTabMatcher(OmniTab.TOOLS)).performClick()
        waitForGone(hasText(strings.importButton))

        // Verify all 3 top selector tab labels render
        val formatsTab = toolsTopTabMatcher(strings.v120.toolsTopTabFormats)
        val workflowsTab = toolsTopTabMatcher(strings.v120.toolsTopTabWorkflows)
        val flowsTab = toolsTopTabMatcher(strings.v120.toolsTopTabFlows)
        waitForExists(formatsTab)
        composeRule.onNode(formatsTab).assertIsDisplayed()
        composeRule.onNode(workflowsTab).assertIsDisplayed()
        composeRule.onNode(flowsTab).assertIsDisplayed()

        // Switch to Tools / Workflows tab
        composeRule.onNode(workflowsTab).performClick()
        val mediaGroupTab = hasText(strings.mediaExtras.toolsGroupTabMedia)
        waitForExists(mediaGroupTab)
        composeRule.onNode(mediaGroupTab).assertIsDisplayed()

        // Enter a Level-2 tool workspace card
        val extractCard = hasText(strings.toolsWfExtractTitle) and hasClickAction()
        scrollLazyListTo(extractCard)
        waitForExists(extractCard)
        composeRule.onAllNodes(extractCard).onFirst().assertIsDisplayed().performClick()

        // Confirm Level-2 workspace opened
        val workspaceDesc = hasText(strings.toolsWfExtractSub)
        waitForExists(workspaceDesc)
        composeRule.onNode(workspaceDesc).assertIsDisplayed()

        // Navigate back and confirm Tools / Workflows tab remains selected (no reset to Tab 0)
        navigateBack(strings)
        waitForGone(workspaceDesc)
        waitForExists(mediaGroupTab)
        composeRule.onNode(mediaGroupTab).assertIsDisplayed()
        composeRule.onNode(hasText(strings.mediaExtras.toolsGroupTabImage)).assertIsDisplayed()
        composeRule.onNode(hasText(strings.toolsMatrixTitle)).assertDoesNotExist()
        composeRule.onNode(hasText(strings.v120.pipelineNewFlowCardTitle)).assertDoesNotExist()
    }

    @Test
    fun flowsTab_openNewFlowEditor_andAddStepSheet() {
        val strings = activeStrings()

        waitForExists(hasText(strings.importButton))
        composeRule.onNode(navTabMatcher(OmniTab.TOOLS)).performClick()
        waitForGone(hasText(strings.importButton))

        // Switch to Flows tab
        val flowsTab = toolsTopTabMatcher(strings.v120.toolsTopTabFlows)
        waitForExists(flowsTab)
        composeRule.onNode(flowsTab).performClick()

        // Open New Automation Flow editor
        val newFlowCard = hasText(strings.v120.pipelineNewFlowCardTitle) and hasClickAction()
        waitForExists(newFlowCard)
        composeRule.onNode(newFlowCard).assertIsDisplayed().performClick()

        // Verify Editor renders
        val editorTitle = hasText(strings.v120.pipelineBuilderTitle)
        val addStepButton = hasText(strings.v120.pipelineAddStepAction) and hasClickAction()
        waitForExists(editorTitle)
        composeRule.onNode(editorTitle).assertIsDisplayed()
        composeRule.onNode(addStepButton).assertIsDisplayed().performClick()

        // Verify AddPipelineStepSheet displays step groups for default IMAGE domain (PNG input)
        val sheetTitle = hasText(strings.v120.pipelineAddStepSheetTitle)
        waitForExists(sheetTitle)
        composeRule.onNode(sheetTitle).assertIsDisplayed()
        composeRule.onNode(hasText(strings.v120.pipelineGroupImage)).assertIsDisplayed()
        composeRule.onNode(hasText(strings.v120.pipelineGroupDocPdf))
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNode(hasText(strings.v120.pipelineGroupPrivacyArchive))
            .performScrollTo()
            .assertIsDisplayed()

        // Close sheet cleanly and navigate back out of editor
        dismissModalSheet(sheetTitle)
        waitForGone(sheetTitle)
        composeRule.onNode(editorTitle).assertIsDisplayed()

        navigateBack(strings)
        waitForGone(editorTitle)
        waitForExists(newFlowCard)
        composeRule.onNode(newFlowCard).assertIsDisplayed()
    }

    @Test
    fun settingsTab_openOfflineBackupExportAndAboutScreen() {
        val strings = activeStrings()

        waitForExists(hasText(strings.importButton))
        composeRule.onNode(navTabMatcher(OmniTab.SETTINGS)).performClick()
        waitForGone(hasText(strings.importButton))
        waitForExists(hasText(strings.uiCraft.settingsGroupDisplay))

        // Scroll to bottom and swipe up so Offline Backup Export and About row clear FloatingGlassNavBar
        val exportButton = hasText(strings.v120.backupExportAction) and hasClickAction()
        val aboutRow = hasText(strings.mediaExtras.settingsAboutTitle) and hasClickAction()
        scrollLazyListTo(aboutRow)
        swipeUpVerticalList()
        if (composeRule.onAllNodes(exportButton, useUnmergedTree = false).fetchSemanticsNodes().isEmpty()) {
            scrollLazyListTo(exportButton)
            swipeUpVerticalList()
        }
        waitForExists(exportButton)
        composeRule.onNode(exportButton).assertIsDisplayed().performClick()

        // Verify OfflineBackupExportSheet renders
        val backupSheetTitle = hasText(strings.v120.backupSheetTitle)
        waitForExists(backupSheetTitle)
        composeRule.onNode(backupSheetTitle).assertIsDisplayed()
        composeRule.onNode(hasText(strings.v120.backupIncludeSigsLabel)).assertIsDisplayed()

        // Dismiss sheet cleanly
        dismissModalSheet(backupSheetTitle)
        waitForGone(backupSheetTitle)

        // Scroll to About row, swipe up clear of FloatingGlassNavBar, and open AboutScreen
        scrollLazyListTo(aboutRow)
        swipeUpVerticalList()
        waitForExists(aboutRow)
        composeRule.onNode(aboutRow).assertIsDisplayed().performClick()

        // Verify AboutScreen shows active versionName and flavor-appropriate action row
        val appContext = InstrumentationRegistry.getInstrumentation().targetContext
        val expectedVersion = appContext.packageManager.getPackageInfo(appContext.packageName, 0).versionName ?: "1.3.0"
        val aboutActionTitle = hasText(
            if (AppDistribution.hasInAppUpdater) {
                strings.mediaExtras.aboutCheckUpdateTitle
            } else {
                strings.v140.aboutLicensesTitle
            }
        )
        waitForExists(aboutActionTitle)
        composeRule.onNode(hasText(expectedVersion, substring = true)).assertIsDisplayed()
        composeRule.onNode(aboutActionTitle).assertIsDisplayed()

        // Navigate back cleanly to Settings
        navigateBack(strings)
        waitForGone(aboutActionTitle)
        waitForExists(aboutRow)
        composeRule.onNode(aboutRow).assertIsDisplayed()
    }

    @Test
    fun settingsTab_openAppearanceLevel2AndToolsFormatMatrixJump() {
        val strings = activeStrings()

        waitForExists(hasText(strings.importButton))

        // 1. Settings -> Appearance Level-2 page
        composeRule.onNode(navTabMatcher(OmniTab.SETTINGS)).performClick()
        waitForGone(hasText(strings.importButton))

        val appearanceRow = hasText(strings.v140.settingsAppearanceTitle) and hasClickAction()
        scrollLazyListTo(appearanceRow)
        waitForExists(appearanceRow)
        composeRule.onNode(appearanceRow).assertIsDisplayed().performClick()

        val liquidGlassTitle = hasText(strings.settingsLiquidGlassTitle)
        waitForExists(liquidGlassTitle)
        composeRule.onNode(liquidGlassTitle).assertIsDisplayed()

        navigateBack(strings)
        waitForGone(liquidGlassTitle)
        waitForExists(appearanceRow)

        // 2. Tools -> Balanced 4th group (Utility) + Format Matrix jump to Category Hub
        composeRule.onNode(navTabMatcher(OmniTab.TOOLS)).performClick()
        val workflowsTab = toolsTopTabMatcher(strings.v120.toolsTopTabWorkflows)
        waitForExists(workflowsTab)
        composeRule.onNode(workflowsTab).performClick()

        val utilityGroupTab = hasText(strings.v140.toolsGroupTabUtility) and hasClickAction()
        waitForExists(utilityGroupTab)
        composeRule.onNode(utilityGroupTab).performClick()
        val scanCard = hasText(strings.routeB.toolWsScanTitle) and hasClickAction()
        waitForExists(scanCard)
        composeRule.onAllNodes(scanCard).onFirst().assertIsDisplayed()

        val formatsTab = toolsTopTabMatcher(strings.v120.toolsTopTabFormats)
        composeRule.onNode(formatsTab).performClick()
        val matrixRow = hasText(strings.toolsMatrixTitle) and hasClickAction()
        scrollLazyListTo(matrixRow)
        waitForExists(matrixRow)
        composeRule.onNode(matrixRow).assertIsDisplayed().performClick()

        val matrixOutputHeader = hasText(strings.toolsMatrixOutputsLabel)
        waitForExists(matrixOutputHeader)
        val openCategoryBtn = hasText(
            strings.v140.formatMatrixOpenCategoryAction(strings.categoryAudio)
        ) and hasClickAction()
        composeRule.onNode(openCategoryBtn).assertIsDisplayed().performClick()
        waitForGone(matrixOutputHeader)
        waitForExists(hasText(strings.toolWsPickFiles))
    }

    private companion object {
        const val WAIT_TIMEOUT_MS = 8_000L
    }
}
