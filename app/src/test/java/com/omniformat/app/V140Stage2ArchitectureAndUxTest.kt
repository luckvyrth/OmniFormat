package com.omniformat.app

import androidx.compose.ui.unit.dp
import com.omniformat.app.domain.model.ToolWorkspaceId
import com.omniformat.app.ui.home.BannerAction
import com.omniformat.app.ui.home.BannerEvent
import com.omniformat.app.ui.home.BannerSeverity
import com.omniformat.app.ui.home.HomeUiState
import com.omniformat.app.ui.home.OmniBackStack
import com.omniformat.app.ui.home.OmniRoute
import com.omniformat.app.ui.home.resolveSnackbarBottomPadding
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Architecture, modularity, navigation back-stack, banner lifecycle, and line-budget
 * verification for OmniFormat Stage 2 (Wave 2B).
 */
class V140Stage2ArchitectureAndUxTest {

    private fun resolveProjectFile(relativePath: String): File {
        val candidates = listOf(
            File(relativePath),
            File("app/$relativePath"),
            File("../$relativePath")
        )
        return candidates.firstOrNull { it.exists() }
            ?: error("Could not locate project file '$relativePath' from ${File("").absolutePath}")
    }

    private fun countComposableParameters(source: String, functionName: String): Int {
        val signatureMatch = Regex("""fun\s+${Regex.escape(functionName)}\s*\(""")
            .find(source)
            ?: error("Could not locate fun $functionName(")
        val openIdx = signatureMatch.range.last
        var depth = 1
        var idx = openIdx + 1
        var angleDepth = 0
        var topLevelCommas = 0
        var hasContent = false
        while (idx < source.length && depth > 0) {
            val ch = source[idx]
            when (ch) {
                '(' -> depth++
                ')' -> depth--
                '<' -> if (depth == 1) angleDepth++
                '>' -> if (depth == 1 && angleDepth > 0) angleDepth--
                ',' -> if (depth == 1 && angleDepth == 0) topLevelCommas++
                else -> if (depth == 1 && !ch.isWhitespace()) hasContent = true
            }
            idx++
        }
        return if (!hasContent) 0 else topLevelCommas + 1
    }

    @Test
    fun omniBackStack_supportsPushDedupePopReplaceAndClear() {
        val ws = OmniRoute.ToolWorkspace(ToolWorkspaceId.WORKFLOW_PDF_SPLIT)
        val runner = OmniRoute.PipelineRunner("pipe_1")
        val editor = OmniRoute.PipelineEditor(editingPipelineId = "pipe_1", isForking = false)
        val about = OmniRoute.About

        val s1 = OmniBackStack.push(emptyList(), ws)
        assertEquals(listOf(ws), s1)

        // Pushing identical top route is a no-op
        assertEquals(s1, OmniBackStack.push(s1, ws))

        val s2 = OmniBackStack.push(s1, runner)
        assertEquals(listOf(ws, runner), s2)

        // Re-pushing existing route moves it to top without duplicates
        val s3 = OmniBackStack.push(s2, ws)
        assertEquals(listOf(runner, ws), s3)

        // Replace top swaps top route cleanly
        val s4 = OmniBackStack.replaceTop(s3, editor)
        assertEquals(listOf(runner, editor), s4)

        // Replace top on empty stack yields single-element stack
        assertEquals(listOf(about), OmniBackStack.replaceTop(emptyList(), about))

        // Pop removes top route and bottoms out at emptyList
        assertEquals(listOf(runner), OmniBackStack.pop(s4))
        assertEquals(emptyList<OmniRoute>(), OmniBackStack.pop(emptyList()))
        assertEquals(emptyList<OmniRoute>(), OmniBackStack.clear())
    }

    @Test
    fun bannerEvent_preservesSeverityAndUndoActionLifecycle() {
        val info = BannerEvent(id = 1L, message = "Info")
        assertEquals(BannerSeverity.INFO, info.severity)
        assertNull(info.action)

        val err = BannerEvent(id = 2L, message = "Failed", severity = BannerSeverity.ERROR)
        assertEquals(BannerSeverity.ERROR, err.severity)
        assertNull(err.action)

        val undo = BannerEvent(
            id = 3L,
            message = "Deleted task",
            severity = BannerSeverity.INFO,
            action = BannerAction.UndoDeleteTask("task_42")
        )
        assertEquals(BannerAction.UndoDeleteTask("task_42"), undo.action)
        assertNotEquals(undo.id, info.id)
    }

    @Test
    fun resolveSnackbarBottomPadding_coversAllRoutesAndFormFactors() {
        val ws = OmniRoute.ToolWorkspace(ToolWorkspaceId.CATEGORY_IMAGE)
        val runner = OmniRoute.PipelineRunner("p1")
        val editor = OmniRoute.PipelineEditor()

        assertEquals(88.dp, resolveSnackbarBottomPadding(runner, isExpandedTablet = false, isToolVisibleOnTablet = false))
        assertEquals(88.dp, resolveSnackbarBottomPadding(runner, isExpandedTablet = true, isToolVisibleOnTablet = true))
        assertEquals(24.dp, resolveSnackbarBottomPadding(editor, isExpandedTablet = false, isToolVisibleOnTablet = false))
        assertEquals(24.dp, resolveSnackbarBottomPadding(editor, isExpandedTablet = true, isToolVisibleOnTablet = false))
        assertEquals(84.dp, resolveSnackbarBottomPadding(null, isExpandedTablet = true, isToolVisibleOnTablet = true))
        assertEquals(20.dp, resolveSnackbarBottomPadding(null, isExpandedTablet = true, isToolVisibleOnTablet = false))
        assertEquals(24.dp, resolveSnackbarBottomPadding(OmniRoute.About, isExpandedTablet = false, isToolVisibleOnTablet = false))
        assertEquals(84.dp, resolveSnackbarBottomPadding(ws, isExpandedTablet = false, isToolVisibleOnTablet = false))
        assertEquals(92.dp, resolveSnackbarBottomPadding(null, isExpandedTablet = false, isToolVisibleOnTablet = false))
    }

    @Test
    fun stage2ScreenSignaturesAndHomeUiStateFieldCountStayCompact() {
        val homeScreenSrc = resolveProjectFile("src/main/java/com/omniformat/app/ui/home/HomeScreen.kt")
            .readText(Charsets.UTF_8)
        val workspaceScreenSrc = resolveProjectFile("src/main/java/com/omniformat/app/ui/tools/ToolWorkspaceScreen.kt")
            .readText(Charsets.UTF_8)

        val homeParams = countComposableParameters(homeScreenSrc, "HomeScreen")
        val workspaceParams = countComposableParameters(workspaceScreenSrc, "ToolWorkspaceContent")
        assertTrue("HomeScreen parameter count must be <= 8 (actual: $homeParams)", homeParams <= 8)
        assertTrue("ToolWorkspaceContent parameter count must be <= 8 (actual: $workspaceParams)", workspaceParams <= 8)
        assertEquals("HomeScreen should stay at 4 parameters", 4, homeParams)
        assertEquals("ToolWorkspaceContent should stay at 6 parameters", 6, workspaceParams)

        val homeStateFields = HomeUiState::class.java.declaredFields
            .count { !it.isSynthetic && !java.lang.reflect.Modifier.isStatic(it.modifiers) }
        assertTrue("HomeUiState top-level field count must be <= 20 (actual: $homeStateFields)", homeStateFields <= 20)

        // Ensure old anti-patterns stay eliminated
        assertFalse("ToolWorkspaceSnapshot must not return in HomeScreen.kt", homeScreenSrc.contains("ToolWorkspaceSnapshot"))
        val backHandlerCount = Regex("""\bBackHandler\s*\(""").findAll(homeScreenSrc).count()
        assertEquals("HomeScreen.kt must use a single unified BackHandler", 1, backHandlerCount)
        assertFalse("HomeScreen.kt must not import androidx.compose.material.icons", homeScreenSrc.contains("androidx.compose.material.icons"))
        assertFalse("ToolWorkspaceScreen.kt must not import androidx.compose.material.icons", workspaceScreenSrc.contains("androidx.compose.material.icons"))
    }

    @Test
    fun stage2CoreFilesRespectLineBudgets() {
        val budgets = listOf(
            "src/main/java/com/omniformat/app/ui/home/HomeViewModel.kt" to 900,
            "src/main/java/com/omniformat/app/ui/home/HomeScreen.kt" to 900,
            "src/main/java/com/omniformat/app/ui/tools/ToolWorkspaceScreen.kt" to 900,
            "src/main/java/com/omniformat/app/ui/components/GlassSurface.kt" to 900,
            "src/main/java/com/omniformat/app/ui/components/SettingsAndStorageSheet.kt" to 900
        )
        for ((relPath, maxLines) in budgets) {
            val lineCount = resolveProjectFile(relPath).readLines(Charsets.UTF_8).size
            assertTrue("$relPath must be <= $maxLines lines (actual: $lineCount)", lineCount <= maxLines)
        }
    }
}
