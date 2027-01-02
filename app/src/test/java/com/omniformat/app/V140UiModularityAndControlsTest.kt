package com.omniformat.app

import com.omniformat.app.ui.components.computeAnySegmentPressed
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Guardrail and unit tests for v1.4.0 Wave 1 UI modularity decomposition and
 * LiquidGlassCapsuleSelector press-state race fix.
 */
class V140UiModularityAndControlsTest {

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
    fun computeAnySegmentPressed_preventsSingleBooleanReleaseRace() {
        assertFalse("Empty state map must report unpressed", computeAnySegmentPressed(emptyMap()))
        assertFalse(
            "All released segments must report unpressed",
            computeAnySegmentPressed(mapOf(0 to false, 1 to false, 2 to false))
        )
        assertTrue(
            "Single pressed segment must report pressed",
            computeAnySegmentPressed(mapOf(0 to true, 1 to false))
        )

        // Core regression scenario: segment 0 released while segment 1 remains pressed
        val pressed = mutableMapOf<Int, Boolean>()
        pressed[0] = true
        assertTrue(computeAnySegmentPressed(pressed))
        pressed[1] = true
        assertTrue(computeAnySegmentPressed(pressed))
        pressed[0] = false
        assertTrue(
            "Releasing segment 0 must not clear active press on segment 1",
            computeAnySegmentPressed(pressed)
        )
        pressed[1] = false
        assertFalse(
            "All segments released must clear pressed state",
            computeAnySegmentPressed(pressed)
        )

        // Sparse index scenario
        assertTrue(
            "Non-contiguous pressed index must report pressed",
            computeAnySegmentPressed(mapOf(1 to false, 4 to true))
        )
    }

    @Test
    fun deadCodeGlassHelpers_areCompletelyRemoved() {
        val deadSymbols = listOf(
            "GlassContainer",
            "AmbientBlurGlow",
            "LiquidGlassFormatPill",
            "FrostedBackdropBlur"
        )
        val javaRoot = resolveProjectFile("src/main/java")
        val violations = mutableListOf<String>()

        javaRoot.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .forEach { file ->
                val content = file.readText(Charsets.UTF_8)
                val relPath = file.relativeTo(javaRoot).invariantSeparatorsPath
                for (symbol in deadSymbols) {
                    if (Regex("""\b${Regex.escape(symbol)}\b""").containsMatchIn(content)) {
                        violations += "$relPath still references dead symbol '$symbol'"
                    }
                }
            }

        assertTrue(
            "Removed dead glass helpers must have zero references in src/main/java:\n${violations.joinToString("\n")}",
            violations.isEmpty()
        )
    }

    @Test
    fun decomposedFiles_respectLineBudgetsAndPackageHygiene() {
        val glassSurfaceFile = resolveProjectFile("src/main/java/com/omniformat/app/ui/components/GlassSurface.kt")
        val settingsFile = resolveProjectFile("src/main/java/com/omniformat/app/ui/components/SettingsAndStorageSheet.kt")

        val glassLineCount = glassSurfaceFile.readLines(Charsets.UTF_8).size
        val settingsLineCount = settingsFile.readLines(Charsets.UTF_8).size
        assertTrue("GlassSurface.kt must be <= 750 lines (actual: $glassLineCount)", glassLineCount <= 750)
        assertTrue("SettingsAndStorageSheet.kt must be <= 750 lines (actual: $settingsLineCount)", settingsLineCount <= 750)

        val glassSrc = glassSurfaceFile.readText(Charsets.UTF_8)
        assertTrue("GlassSurface.kt must retain FloatingLiquidGlassTopBar", glassSrc.contains("fun FloatingLiquidGlassTopBar"))
        assertTrue("GlassSurface.kt must retain FloatingGlassNavBar", glassSrc.contains("fun FloatingGlassNavBar"))

        val settingsSrc = settingsFile.readText(Charsets.UTF_8)
        assertTrue("SettingsAndStorageSheet.kt must retain SettingsCardsColumn", settingsSrc.contains("fun SettingsCardsColumn"))
        assertTrue("SettingsAndStorageSheet.kt must retain CORNER_RADIUS_STOPS", settingsSrc.contains("val CORNER_RADIUS_STOPS"))
        assertTrue("SettingsAndStorageSheet.kt must retain snapCornerRadiusToStopIndex", settingsSrc.contains("fun snapCornerRadiusToStopIndex"))
        assertTrue("SettingsAndStorageSheet.kt must retain widgetPrivacyCopy", settingsSrc.contains("fun widgetPrivacyCopy"))

        val splitFiles = listOf(
            "src/main/java/com/omniformat/app/ui/components/OmniCardAndButtons.kt",
            "src/main/java/com/omniformat/app/ui/components/OmniPressModifiers.kt",
            "src/main/java/com/omniformat/app/ui/components/OmniGlassControls.kt",
            "src/main/java/com/omniformat/app/ui/components/SettingsAppearanceControls.kt",
            "src/main/java/com/omniformat/app/ui/components/SettingsStorageSection.kt"
        )
        for (relPath in splitFiles) {
            val file = resolveProjectFile(relPath)
            val content = file.readText(Charsets.UTF_8)
            assertTrue(
                "$relPath must remain in package com.omniformat.app.ui.components",
                content.contains("package com.omniformat.app.ui.components")
            )
            assertFalse(
                "$relPath must not introduce androidx.compose.material.icons",
                content.contains("androidx.compose.material.icons")
            )
        }

        val controlsSrc = resolveProjectFile("src/main/java/com/omniformat/app/ui/components/OmniGlassControls.kt")
            .readText(Charsets.UTF_8)
        assertTrue(
            "LiquidGlassCapsuleSelector must track per-index press states with mutableStateMapOf",
            controlsSrc.contains("mutableStateMapOf<Int, Boolean>()")
        )
        assertTrue(
            "LiquidGlassCapsuleSelector must derive press state via computeAnySegmentPressed",
            controlsSrc.contains("computeAnySegmentPressed(")
        )
    }
}
