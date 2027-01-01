package com.omniformat.app

import com.omniformat.app.data.engine.PdfToolbox
import com.omniformat.app.domain.model.AppLanguage
import com.omniformat.app.domain.model.PdfPageNumberFormat
import com.omniformat.app.ui.components.resolvePdfPageNumberPreviewLabels
import com.omniformat.app.ui.components.widgetPrivacyCopy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Wave-2 Round-1 unit tests and static guardrails for v1.3.0 UI components:
 * TaskRecordCard file inspection entry, Settings widget filename privacy toggle,
 * and dual-sheet A4 portrait PDF page number preview.
 */
class V130UiComponentsUnitTest {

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
    fun resolvePdfPageNumberPreviewLabels_matchesPdfToolboxAcrossAllFormatsAndSkipModes() {
        for (format in PdfPageNumberFormat.entries) {
            // Default 12-page sample, cover numbered
            val (p1Normal, p2Normal) = resolvePdfPageNumberPreviewLabels(
                format = format,
                skipFirstPage = false
            )
            assertEquals(
                "P1 label mismatch for $format (skipFirstPage=false)",
                PdfToolbox.formatPageNumberLabel(1, 12, format),
                p1Normal
            )
            assertEquals(
                "P2 label mismatch for $format (skipFirstPage=false)",
                PdfToolbox.formatPageNumberLabel(2, 12, format),
                p2Normal
            )

            // Default 12-page sample, cover skipped (P1 unnumbered, P2 starts at 1 / 11)
            val (p1Skipped, p2Skipped) = resolvePdfPageNumberPreviewLabels(
                format = format,
                skipFirstPage = true
            )
            assertNull("P1 must be unnumbered when skipFirstPage=true ($format)", p1Skipped)
            assertEquals(
                "P2 label mismatch for $format (skipFirstPage=true)",
                PdfToolbox.formatPageNumberLabel(1, 11, format),
                p2Skipped
            )

            // Edge case: 1-page sample with skipFirstPage=true clamps denominator safely to 1
            val (p1Single, p2Single) = resolvePdfPageNumberPreviewLabels(
                format = format,
                skipFirstPage = true,
                sampleTotalPages = 1
            )
            assertNull(p1Single)
            assertEquals(
                PdfToolbox.formatPageNumberLabel(1, 1, format),
                p2Single
            )
        }
    }

    @Test
    fun widgetPrivacyCopy_allFiveLanguagesNonBlankDistinctAndZeroHanInEnKo() {
        val titles = mutableSetOf<String>()
        val subtitles = mutableSetOf<String>()
        val hanRegex = Regex("\\p{IsHan}")

        for (lang in AppLanguage.entries) {
            val copy = widgetPrivacyCopy(lang)
            assertTrue("Widget privacy title blank for $lang", copy.title.isNotBlank())
            assertTrue("Widget privacy subtitle blank for $lang", copy.subtitle.isNotBlank())
            titles += copy.title
            subtitles += copy.subtitle

            if (lang == AppLanguage.EN || lang == AppLanguage.KO) {
                assertFalse(
                    "Widget privacy title for $lang must contain 0 Han characters: '${copy.title}'",
                    hanRegex.containsMatchIn(copy.title)
                )
                assertFalse(
                    "Widget privacy subtitle for $lang must contain 0 Han characters: '${copy.subtitle}'",
                    hanRegex.containsMatchIn(copy.subtitle)
                )
            }
        }

        assertEquals("All 5 languages must have distinct titles", AppLanguage.entries.size, titles.size)
        assertEquals("All 5 languages must have distinct subtitles", AppLanguage.entries.size, subtitles.size)
    }

    @Test
    fun uiComponents_staticGuardrailsAndContracts() {
        val componentPaths = listOf(
            "src/main/java/com/omniformat/app/ui/components/TaskRecordCard.kt",
            "src/main/java/com/omniformat/app/ui/components/SettingsAndStorageSheet.kt",
            "src/main/java/com/omniformat/app/ui/components/Track1WorkspacePanels.kt"
        )
        val forbiddenImport = Regex("""androidx\.compose\.material\.icons""")
        val sources = componentPaths.associateWith { path ->
            val text = resolveProjectFile(path).readText(Charsets.UTF_8)
            assertFalse(
                "$path must not import androidx.compose.material.icons",
                forbiddenImport.containsMatchIn(text)
            )
            text
        }

        val taskCardSrc = sources.getValue(componentPaths[0])
        assertTrue("TaskRecordCard.kt must expose onInspectFile parameter", taskCardSrc.contains("onInspectFile"))
        assertTrue("TaskRecordCard.kt must render OmniUiIcons.Info", taskCardSrc.contains("OmniUiIcons.Info"))
        assertTrue(
            "TaskRecordCard.kt must localize inspection contentDescription",
            taskCardSrc.contains("inspectionDialogCopy(resolveInspectionAppLanguage(strings)).title")
        )
        assertTrue(
            "TaskRecordCard.kt Info button must enforce widthIn(min = 28.dp)",
            taskCardSrc.contains("widthIn(min = 28.dp)")
        )
        assertTrue(
            "TaskRecordCard.kt Info button must use horizontal = 7.dp, vertical = 3.dp padding",
            taskCardSrc.contains("padding(horizontal = 7.dp, vertical = 3.dp)")
        )

        val settingsSrc = sources.getValue(componentPaths[1])
        assertTrue("SettingsAndStorageSheet.kt must expose widgetHideFilename", settingsSrc.contains("widgetHideFilename"))
        assertTrue(
            "SettingsAndStorageSheet.kt must expose onToggleWidgetHideFilename",
            settingsSrc.contains("onToggleWidgetHideFilename")
        )
        assertTrue("SettingsAndStorageSheet.kt must render LiquidGlassSwitch", settingsSrc.contains("LiquidGlassSwitch"))

        val track1Src = sources.getValue(componentPaths[2])
        assertTrue(
            "Track1WorkspacePanels.kt must define and use resolvePdfPageNumberPreviewLabels",
            track1Src.contains("resolvePdfPageNumberPreviewLabels")
        )
        assertTrue(
            "Track1WorkspacePanels.kt dual-sheet preview must use tabular numerals",
            track1Src.contains("tnum")
        )
        assertTrue(
            "Track1WorkspacePanels.kt non-cover sheet must pad body lines horizontally 10.dp and vertically 22.dp",
            track1Src.contains("padding(horizontal = 10.dp, vertical = 22.dp)")
        )
        assertTrue(
            "Track1WorkspacePanels.kt non-cover sheet must render 5 spaced faux body lines",
            track1Src.contains("listOf(0.84f, 0.94f, 0.76f, 0.90f, 0.62f)") &&
                track1Src.contains("Arrangement.spacedBy(5.5.dp)")
        )
    }
}
