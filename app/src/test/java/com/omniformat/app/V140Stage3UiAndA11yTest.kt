package com.omniformat.app

import androidx.compose.ui.graphics.Color
import com.omniformat.app.domain.model.AccentPreset
import com.omniformat.app.domain.model.AppLanguage
import com.omniformat.app.domain.model.ColorStyle
import com.omniformat.app.domain.model.DuotonePreset
import com.omniformat.app.domain.model.MediaCategory
import com.omniformat.app.domain.model.ToolWorkspaceId
import com.omniformat.app.system.PerAppLocaleSync
import com.omniformat.app.ui.components.resolveOmniWindowMetrics
import com.omniformat.app.ui.home.OmniBackStack
import com.omniformat.app.ui.home.OmniRoute
import com.omniformat.app.ui.theme.buildDuotonePalette
import com.omniformat.app.ui.theme.buildStyledPalette
import com.omniformat.app.ui.theme.contrastRatio
import com.omniformat.app.ui.theme.stringsForLanguage
import com.omniformat.app.ui.tools.ToolUiRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class V140Stage3UiAndA11yTest {

    private fun resolveProjectFile(relativePath: String): File {
        val candidates = listOf(
            File(relativePath),
            File("app/$relativePath"),
            File("../$relativePath")
        )
        return candidates.firstOrNull { it.exists() }
            ?: error("Could not locate project file '$relativePath' from ${File("").absolutePath}")
    }

    @Test
    fun uiSources_haveZeroRoundedCornerShapeAndIncludeAccessibilitySemantics() {
        val uiRoot = resolveProjectFile("src/main/java/com/omniformat/app/ui")
        val ktFiles = uiRoot.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
        assertTrue(ktFiles.isNotEmpty())

        val roundedViolations = mutableListOf<String>()
        var roleSwitchCount = 0
        var roleTabCount = 0
        var roleRadioCount = 0
        var headingCount = 0
        var minTouchCount = 0
        var reducedMotionCount = 0

        for (file in ktFiles) {
            val src = file.readText(Charsets.UTF_8)
            val rel = file.relativeTo(uiRoot).invariantSeparatorsPath
            if (src.contains("RoundedCornerShape(")) {
                roundedViolations += rel
            }
            if (src.contains("Role.Switch")) roleSwitchCount++
            if (src.contains("Role.Tab")) roleTabCount++
            if (src.contains("Role.RadioButton")) roleRadioCount++
            if (src.contains("heading()") || src.contains("omniHeading()")) headingCount++
            if (src.contains("minimumInteractiveComponentSize") || src.contains("omniMinTouchTarget()")) minTouchCount++
            if (src.contains("ANIMATOR_DURATION_SCALE")) reducedMotionCount++
        }

        assertTrue(
            "Stage 3 requires 0 RoundedCornerShape( in ui/, found in:\n${roundedViolations.joinToString("\n")}",
            roundedViolations.isEmpty()
        )
        assertTrue("Expected Role.Switch accessibility semantics", roleSwitchCount >= 1)
        assertTrue("Expected Role.Tab accessibility semantics", roleTabCount >= 2)
        assertTrue("Expected Role.RadioButton accessibility semantics", roleRadioCount >= 1)
        assertTrue("Expected heading() semantics across screens", headingCount >= 3)
        assertTrue("Expected minimumInteractiveComponentSize / omniMinTouchTarget usage", minTouchCount >= 4)
        assertTrue("Expected ANIMATOR_DURATION_SCALE reduced-motion check", reducedMotionCount >= 1)
    }

    @Test
    fun perAppLocaleConfigAndSyncRoundTripSupportAllFiveLanguages() {
        val manifest = resolveProjectFile("src/main/AndroidManifest.xml").readText(Charsets.UTF_8)
        assertTrue(
            "AndroidManifest must declare android:localeConfig=\"@xml/locales_config\"",
            manifest.contains("""android:localeConfig="@xml/locales_config"""")
        )
        val localesXml = resolveProjectFile("src/main/res/xml/locales_config.xml").readText(Charsets.UTF_8)
        for (lang in AppLanguage.entries) {
            val tag = PerAppLocaleSync.toBcp47Tag(lang)
            assertTrue("locales_config.xml missing $tag", localesXml.contains(tag))
            assertEquals(lang, PerAppLocaleSync.fromLocaleTag(tag))
        }
        assertEquals(AppLanguage.ZH_TW, PerAppLocaleSync.fromLocaleTag("zh-Hant-TW"))
        assertEquals(AppLanguage.ZH_CN, PerAppLocaleSync.fromLocaleTag("zh-Hans-CN"))
        assertEquals(AppLanguage.EN, PerAppLocaleSync.fromLocaleTag("en-US"))
        assertNull(PerAppLocaleSync.fromLocaleTag(null))
        assertNull(PerAppLocaleSync.fromLocaleTag(""))
    }

    @Test
    fun semanticTokensMeetContrastAcrossStyledAndDuotonePalettes() {
        for (style in ColorStyle.entries) {
            for (preset in AccentPreset.entries) {
                for (dark in listOf(false, true)) {
                    val seed = Color(if (dark) preset.darkPrimaryArgb else preset.lightPrimaryArgb)
                    val palette = buildStyledPalette(seed, darkTheme = dark, style = style)
                    val ext = palette.extendedColors
                    assertTrue(
                        "accentInk contrast too low for $style/$preset/dark=$dark",
                        contrastRatio(ext.accentInk, ext.cardBackground) >= 3.0f
                    )
                    assertTrue(
                        "dangerInk contrast too low for $style/$preset/dark=$dark",
                        contrastRatio(ext.dangerInk, ext.cardBackground) >= 3.5f
                    )
                }
            }
        }
        for (preset in DuotonePreset.entries) {
            for (swapped in listOf(false, true)) {
                val base = Color(preset.resolvedBaseArgb(swapped))
                val clash = Color(preset.resolvedClashArgb(swapped))
                val palette = buildDuotonePalette(base = base, clash = clash)
                val ext = palette.extendedColors
                assertTrue(ext.isDuotoneTheme)
                assertTrue(
                    "Duotone accentInk contrast too low for $preset/$swapped",
                    contrastRatio(ext.accentInk, ext.cardBackground) >= 2.8f
                )
                assertEquals(
                    "Duotone colorScheme.error must match dangerInk for $preset/$swapped",
                    ext.dangerInk,
                    palette.colorScheme.error
                )
                assertEquals(
                    "Duotone colorScheme.errorContainer must match dangerContainer for $preset/$swapped",
                    ext.dangerContainer,
                    palette.colorScheme.errorContainer
                )
            }
        }
    }

    @Test
    fun toolRegistryGroupsAreBalancedAndSemanticallyAccurate() {
        for (group in ToolUiRegistry.workflowGroups) {
            val size = ToolUiRegistry.workflowDescriptors(group).size
            assertTrue("Group $group must have 5..9 items (got $size)", size in 5..9)
        }
        assertEquals(MediaCategory.IMAGE, ToolUiRegistry.domainCategoryFor(ToolWorkspaceId.WORKFLOW_LIVE_PHOTO))
        assertEquals(MediaCategory.VIDEO, ToolUiRegistry.domainCategoryFor(ToolWorkspaceId.WORKFLOW_VIDEO_MUTE))
        assertEquals(MediaCategory.VIDEO, ToolUiRegistry.domainCategoryFor(ToolWorkspaceId.WORKFLOW_VIDEO_COMPRESS))
        assertEquals(MediaCategory.DOCUMENT, ToolUiRegistry.domainCategoryFor(ToolWorkspaceId.WORKFLOW_OCR))
        assertEquals(MediaCategory.ARCHIVE, ToolUiRegistry.domainCategoryFor(ToolWorkspaceId.WORKFLOW_EXTRACT_ARCHIVE))
    }

    @Test
    fun windowMetricsAndAppearanceRouteStackBehaveCorrectly() {
        val compactLandscape = resolveOmniWindowMetrics(widthDp = 780f, heightDp = 360f)
        assertTrue(compactLandscape.isCompactHeight)
        val normalTablet = resolveOmniWindowMetrics(widthDp = 960f, heightDp = 800f)
        assertFalse(normalTablet.isCompactHeight)

        val stack = OmniBackStack.push(emptyList(), OmniRoute.Appearance)
        assertEquals(listOf(OmniRoute.Appearance), stack)
        assertEquals(emptyList<OmniRoute>(), OmniBackStack.pop(stack))
    }

    @Test
    fun stage3AuditRegressions_slidersNavTagsHistoryHoistAndUtilityWording() {
        val sliderSrc = resolveProjectFile("src/main/java/com/omniformat/app/ui/components/OmniSlider.kt")
            .readText(Charsets.UTF_8)
        assertTrue(sliderSrc.contains("progressBarRangeInfo"))
        assertTrue(sliderSrc.contains("setProgress"))

        val glassSrc = resolveProjectFile("src/main/java/com/omniformat/app/ui/components/GlassSurface.kt")
            .readText(Charsets.UTF_8)
        val railSrc = resolveProjectFile("src/main/java/com/omniformat/app/ui/components/AdaptiveLayout.kt")
            .readText(Charsets.UTF_8)
        assertTrue(glassSrc.contains("nav_tab_"))
        assertTrue(railSrc.contains("nav_tab_"))

        val homeScreenSrc = resolveProjectFile("src/main/java/com/omniformat/app/ui/home/HomeScreen.kt")
            .readText(Charsets.UTF_8)
        assertTrue(homeScreenSrc.contains("historySearchQuery"))
        assertTrue(homeScreenSrc.contains("selectedHistoryFilter"))

        val forbiddenPrivacyTerms = listOf("隐私", "隱私", "Privacy", "プライバシー", "개인정보")
        for (lang in AppLanguage.entries) {
            val v140 = stringsForLanguage(lang).v140
            for (term in forbiddenPrivacyTerms) {
                assertFalse(
                    "toolsGroupTabUtility in $lang must not contain '$term'",
                    v140.toolsGroupTabUtility.contains(term, ignoreCase = true)
                )
                assertFalse(
                    "toolsGroupUtilityTitle in $lang must not contain '$term'",
                    v140.toolsGroupUtilityTitle.contains(term, ignoreCase = true)
                )
            }
        }
    }
}
