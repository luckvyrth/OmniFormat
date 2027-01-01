package com.omniformat.app

import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorPath
import com.omniformat.app.ui.components.OmniBrandIcons
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Static guardrail preventing regression back to thin Material navigation/action
 * micro-icons in the unified v1.2.1 UI surface set, and validating the bold rounded
 * frameless OmniBrandIcons action vector specification.
 */
class V121IconConsistencyTest {

    private fun resolveProjectFile(relativePath: String): File {
        val candidates = listOf(
            File(relativePath),
            File("app/$relativePath"),
            File("../$relativePath")
        )
        return candidates.firstOrNull { it.exists() }
            ?: error("Could not locate project file '$relativePath' from ${File("").absolutePath}")
    }

    private val unifiedUiFiles = listOf(
        "src/main/java/com/omniformat/app/ui/components/RouteBWorkspacePanels.kt",
        "src/main/java/com/omniformat/app/ui/components/RouteCWorkspacePanels.kt",
        "src/main/java/com/omniformat/app/ui/components/Track1WorkspacePanels.kt",
        "src/main/java/com/omniformat/app/ui/components/TaskRecordCard.kt",
        "src/main/java/com/omniformat/app/ui/components/FormatGridComponents.kt",
        "src/main/java/com/omniformat/app/ui/components/BeforeAfterCompareDialog.kt",
        "src/main/java/com/omniformat/app/ui/components/SettingsAndStorageSheet.kt",
        "src/main/java/com/omniformat/app/ui/components/HeroImportCard.kt",
        "src/main/java/com/omniformat/app/ui/components/AboutScreen.kt",
        "src/main/java/com/omniformat/app/ui/components/QuickShareOverlaySheet.kt",
        "src/main/java/com/omniformat/app/ui/components/ContinueProcessingSheet.kt",
        "src/main/java/com/omniformat/app/ui/components/PipelineSheets.kt",
        "src/main/java/com/omniformat/app/ui/tools/ToolWorkspaceScreen.kt"
    )

    private val forbiddenSymbols = listOf(
        "ChevronRight" to Regex("""\bIcons\.(?:AutoMirrored\.)?Rounded\.ChevronRight\b"""),
        "KeyboardArrowRight" to Regex("""\bIcons\.(?:AutoMirrored\.)?Rounded\.KeyboardArrowRight\b"""),
        "KeyboardArrowLeft" to Regex("""\bIcons\.(?:AutoMirrored\.)?Rounded\.KeyboardArrowLeft\b"""),
        "Icons.Rounded.Close" to Regex("""\bIcons\.Rounded\.Close\b"""),
        "Icons.Rounded.Add" to Regex("""\bIcons\.Rounded\.Add\b"""),
        "ArrowUpward" to Regex("""\bIcons\.Rounded\.ArrowUpward\b"""),
        "ArrowDownward" to Regex("""\bIcons\.Rounded\.ArrowDownward\b"""),
        "KeyboardArrowUp" to Regex("""\bIcons\.Rounded\.KeyboardArrowUp\b"""),
        "KeyboardArrowDown" to Regex("""\bIcons\.Rounded\.KeyboardArrowDown\b"""),
        "AutoMirrored.Rounded.ArrowForward" to Regex("""\bIcons\.AutoMirrored\.Rounded\.ArrowForward\b"""),
        "AutoMirrored.Rounded.ArrowBack" to Regex("""\bIcons\.AutoMirrored\.Rounded\.ArrowBack\b""")
    )

    private val forbiddenImportRegex = Regex(
        """^\s*import\s+androidx\.compose\.material\.icons\.(?:automirrored\.)?rounded\.(?:ChevronRight|KeyboardArrowRight|KeyboardArrowLeft|Close|Add|ArrowUpward|ArrowDownward|KeyboardArrowUp|KeyboardArrowDown|ArrowForward|ArrowBack)\s*$""",
        RegexOption.MULTILINE
    )

    @Test
    fun unifiedUiFiles_containNoThinMaterialNavOrActionMicroIcons() {
        val violations = mutableListOf<String>()

        for (relPath in unifiedUiFiles) {
            val source = resolveProjectFile(relPath).readText(Charsets.UTF_8)
            assertTrue("Expected non-empty source file: $relPath", source.isNotBlank())

            for ((label, regex) in forbiddenSymbols) {
                if (regex.containsMatchIn(source)) {
                    violations.add("$relPath uses forbidden Material icon '$label'")
                }
            }
            for (match in forbiddenImportRegex.findAll(source)) {
                violations.add("$relPath retains forbidden import '${match.value.trim()}'")
            }
        }

        assertTrue(
            "Found thin Material icon regressions:\n${violations.joinToString("\n")}",
            violations.isEmpty()
        )
    }

    @Test
    fun unifiedUiFiles_cleanUnusedMaterialIconImports() {
        val formatGrid = resolveProjectFile("src/main/java/com/omniformat/app/ui/components/FormatGridComponents.kt")
            .readText(Charsets.UTF_8)
        assertFalse(
            "FormatGridComponents.kt should not retain androidx.compose.material.icons imports",
            formatGrid.contains("androidx.compose.material.icons")
        )

        val heroCard = resolveProjectFile("src/main/java/com/omniformat/app/ui/components/HeroImportCard.kt")
            .readText(Charsets.UTF_8)
        assertFalse(
            "HeroImportCard.kt should not retain androidx.compose.material.icons imports",
            heroCard.contains("androidx.compose.material.icons")
        )

        val compareDialog = resolveProjectFile("src/main/java/com/omniformat/app/ui/components/BeforeAfterCompareDialog.kt")
            .readText(Charsets.UTF_8)
        assertFalse(
            "BeforeAfterCompareDialog.kt should not retain unused UnfoldMore import",
            compareDialog.contains("material.icons.rounded.UnfoldMore")
        )
    }

    @Test
    fun actionVectors_followBoldRoundedFramelessSpecAndRtlAutoMirror() {
        data class VectorExpectation(
            val label: String,
            val vector: androidx.compose.ui.graphics.vector.ImageVector,
            val expectAutoMirror: Boolean
        )

        val expectations = listOf(
            VectorExpectation("NavBackArrow", OmniBrandIcons.NavBackArrow, expectAutoMirror = true),
            VectorExpectation("ActionArrowForward", OmniBrandIcons.ActionArrowForward, expectAutoMirror = true),
            VectorExpectation("ActionChevronLeft", OmniBrandIcons.ActionChevronLeft, expectAutoMirror = true),
            VectorExpectation("ActionChevronRight", OmniBrandIcons.ActionChevronRight, expectAutoMirror = true),
            VectorExpectation("ActionChevronDown", OmniBrandIcons.ActionChevronDown, expectAutoMirror = false),
            VectorExpectation("ActionChevronUp", OmniBrandIcons.ActionChevronUp, expectAutoMirror = false),
            VectorExpectation("ActionArrowUp", OmniBrandIcons.ActionArrowUp, expectAutoMirror = false),
            VectorExpectation("ActionArrowDown", OmniBrandIcons.ActionArrowDown, expectAutoMirror = false),
            VectorExpectation("ActionClose", OmniBrandIcons.ActionClose, expectAutoMirror = false),
            VectorExpectation("ActionPlus", OmniBrandIcons.ActionPlus, expectAutoMirror = false)
        )

        val seenNames = mutableSetOf<String>()
        for (item in expectations) {
            val v = item.vector
            assertTrue("${item.label} name must start with Omni", v.name.startsWith("Omni"))
            assertTrue("${item.label} name must be unique (${v.name})", seenNames.add(v.name))
            assertEquals("${item.label} viewportWidth", 24f, v.viewportWidth, 0.001f)
            assertEquals("${item.label} viewportHeight", 24f, v.viewportHeight, 0.001f)
            assertEquals("${item.label} autoMirror", item.expectAutoMirror, v.autoMirror)

            val paths = collectPaths(v.root)
            assertTrue("${item.label} must contain at least one VectorPath", paths.isNotEmpty())
            for (p in paths) {
                assertNull("${item.label} must be frameless unfilled stroke", p.fill)
                assertNotNull("${item.label} must specify a stroke brush", p.stroke)
                assertEquals("${item.label} strokeLineCap", StrokeCap.Round, p.strokeLineCap)
                assertEquals("${item.label} strokeLineJoin", StrokeJoin.Round, p.strokeLineJoin)
                assertTrue(
                    "${item.label} strokeLineWidth ${p.strokeLineWidth} must be in 2.45f..2.55f",
                    p.strokeLineWidth in 2.45f..2.55f
                )
            }
        }
    }

    private fun collectPaths(group: VectorGroup): List<VectorPath> {
        val result = mutableListOf<VectorPath>()
        for (node in group) {
            when (node) {
                is VectorPath -> result.add(node)
                is VectorGroup -> result.addAll(collectPaths(node))
            }
        }
        return result
    }
}
