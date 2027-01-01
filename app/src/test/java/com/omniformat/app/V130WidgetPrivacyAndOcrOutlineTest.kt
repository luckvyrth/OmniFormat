package com.omniformat.app

import com.omniformat.app.data.engine.OcrLayoutBuilder
import com.omniformat.app.data.engine.OfflineBackupEngine
import com.omniformat.app.data.engine.OfflineOcrEngine
import com.omniformat.app.data.history.SavedSignatureItem
import com.omniformat.app.data.preferences.AppearanceBackupSnapshot
import com.omniformat.app.domain.model.AccentPreset
import com.omniformat.app.domain.model.AppLanguage
import com.omniformat.app.domain.model.ColorStyle
import com.omniformat.app.domain.model.ConversionPipeline
import com.omniformat.app.domain.model.ConversionRecipe
import com.omniformat.app.domain.model.DuotonePreset
import com.omniformat.app.domain.model.LiquidGlassLevel
import com.omniformat.app.domain.model.SliderStyle
import com.omniformat.app.domain.model.ThemeMode
import com.omniformat.app.domain.model.TileStyle
import com.omniformat.app.system.OmniQuickWidgetProvider
import com.omniformat.app.ui.theme.stringsForLanguage
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageXYZDestination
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
import java.io.File
import java.io.IOException

class V130WidgetPrivacyAndOcrOutlineTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun resolveProjectFile(relativePath: String): File {
        val candidates = listOf(
            File(relativePath),
            File("app/$relativePath"),
            File("../$relativePath")
        )
        return candidates.firstOrNull { it.exists() }
            ?: error("Could not locate '$relativePath' from ${File("").absolutePath}")
    }

    private fun baseSnapshot(
        widgetHideFilename: Boolean = false,
        hasExplicitWidgetHideFilename: Boolean = false
    ) = AppearanceBackupSnapshot(
        appLanguage = AppLanguage.ZH_CN,
        themeMode = ThemeMode.SYSTEM,
        dynamicColorEnabled = false,
        accentPreset = AccentPreset.IOS_BLUE,
        colorStyle = ColorStyle.VIVID,
        customAccentEnabled = false,
        customAccentArgb = 0xFF0A84FFL,
        hasSavedCustomAccent = false,
        duotonePreset = DuotonePreset.EBONY_TEA_ROSE,
        lastDuotonePreset = DuotonePreset.EBONY_TEA_ROSE,
        duotoneSwapped = true,
        duotoneSwappedPresets = setOf(DuotonePreset.EBONY_TEA_ROSE),
        liquidGlassLevel = LiquidGlassLevel.STANDARD,
        cornerRadiusDp = 28f,
        tileStyle = TileStyle.STAMP_SLOT,
        sliderStyle = SliderStyle.SEA_WAVE,
        outputSubfolder = "OmniFormat",
        widgetHideFilename = widgetHideFilename,
        hasExplicitWidgetHideFilename = hasExplicitWidgetHideFilename
    )

    private class FakeStores(
        var prefs: AppearanceBackupSnapshot,
        var failOnPipeline: Boolean = false
    ) : OfflineBackupEngine.RestoreTransactionStores {
        private var recipes: List<ConversionRecipe> = emptyList()
        private var pipelines: List<ConversionPipeline> = emptyList()

        override suspend fun capturePrefs(): AppearanceBackupSnapshot = prefs

        override suspend fun applyPrefs(snapshot: AppearanceBackupSnapshot): Boolean {
            prefs = snapshot
            return true
        }

        override suspend fun captureRecipes(): List<ConversionRecipe> = recipes

        override suspend fun replaceRecipes(recipes: List<ConversionRecipe>) {
            this.recipes = recipes
        }

        override suspend fun capturePipelines(): List<ConversionPipeline> = pipelines

        override suspend fun replacePipelines(pipelines: List<ConversionPipeline>) {
            if (failOnPipeline) throw IOException("Injected pipeline failure")
            this.pipelines = pipelines
        }

        override suspend fun captureSignatures(): List<SavedSignatureItem> = emptyList()

        override suspend fun replaceSignatures(signatures: List<Pair<String, File>>): Int = 0
    }

    private fun sampleOcrPage(pageIndex: Int, text: String) = OcrLayoutBuilder.OcrPageResult(
        pageIndex = pageIndex,
        widthPx = 1000,
        heightPx = 1400,
        lines = listOf(
            OcrLayoutBuilder.OcrLine(
                text = text,
                left = 80f,
                top = 120f,
                right = 900f,
                bottom = 160f
            )
        )
    )

    @Test
    fun resolveDisplayStatus_respectsPrivacyFlagAcrossAllFiveLanguages() {
        val rawWithFilename = "✓ Secret_Contract_2027.pdf"
        val redactedTexts = mutableSetOf<String>()

        for (lang in AppLanguage.entries) {
            // Unredacted mode preserves trimmed raw summary
            assertEquals(
                rawWithFilename,
                OmniQuickWidgetProvider.resolveDisplayStatus(
                    rawStatus = rawWithFilename,
                    hideFilename = false,
                    language = lang
                )
            )
            assertEquals(
                rawWithFilename,
                OmniQuickWidgetProvider.resolveDisplayStatus(
                    rawStatus = "  $rawWithFilename  ",
                    hideFilename = false,
                    language = lang
                )
            )

            // Redacted mode hides filename completely and returns localized status
            val hidden = OmniQuickWidgetProvider.resolveDisplayStatus(
                rawStatus = rawWithFilename,
                hideFilename = true,
                language = lang
            )
            assertTrue("Redacted status for $lang must be non-blank", hidden.isNotBlank())
            assertFalse("Redacted status for $lang leaked filename", hidden.contains("Secret_Contract_2027"))
            assertFalse("Redacted status for $lang leaked extension", hidden.contains(".pdf"))
            redactedTexts += hidden

            // Empty or blank records keep idle onboarding prompt regardless of toggle
            val expectedIdle = stringsForLanguage(lang).uiCraft.heroTrustBadge
            assertEquals(
                expectedIdle,
                OmniQuickWidgetProvider.resolveDisplayStatus("", hideFilename = false, language = lang)
            )
            assertEquals(
                expectedIdle,
                OmniQuickWidgetProvider.resolveDisplayStatus("", hideFilename = true, language = lang)
            )
            assertEquals(
                expectedIdle,
                OmniQuickWidgetProvider.resolveDisplayStatus("   ", hideFilename = true, language = lang)
            )
        }

        assertEquals(
            "All 5 languages must have distinct redacted status strings",
            AppLanguage.entries.size,
            redactedTexts.size
        )
    }

    @Test
    fun widgetHideFilename_snapshotMergeRestoreAndRollback() = runBlocking {
        // Default constructor compatibility
        val defaultSnap = baseSnapshot()
        assertFalse(defaultSnap.widgetHideFilename)
        assertFalse(defaultSnap.hasExplicitWidgetHideFilename)

        // Merge: null (missing / invalid JSON value) preserves prior state & explicit flag
        val preservedTrue = OfflineBackupEngine.mergeWidgetHideFilenamePreference(
            base = baseSnapshot(widgetHideFilename = true, hasExplicitWidgetHideFilename = true),
            parsedWidgetHideFilename = null
        )
        assertTrue(preservedTrue.widgetHideFilename)
        assertTrue(preservedTrue.hasExplicitWidgetHideFilename)

        val preservedFalseImplicit = OfflineBackupEngine.mergeWidgetHideFilenamePreference(
            base = baseSnapshot(widgetHideFilename = false, hasExplicitWidgetHideFilename = false),
            parsedWidgetHideFilename = null
        )
        assertFalse(preservedFalseImplicit.widgetHideFilename)
        assertFalse(preservedFalseImplicit.hasExplicitWidgetHideFilename)

        // Merge: explicit true / false updates value and marks explicit
        val enabled = OfflineBackupEngine.mergeWidgetHideFilenamePreference(defaultSnap, true)
        assertTrue(enabled.widgetHideFilename)
        assertTrue(enabled.hasExplicitWidgetHideFilename)

        val disabled = OfflineBackupEngine.mergeWidgetHideFilenamePreference(enabled, false)
        assertFalse(disabled.widgetHideFilename)
        assertTrue(disabled.hasExplicitWidgetHideFilename)

        // Transaction: successful restore applies new widgetHideFilename
        val successStores = FakeStores(
            prefs = baseSnapshot(widgetHideFilename = false, hasExplicitWidgetHideFilename = false)
        )
        OfflineBackupEngine.commitRestoreWithRollback(
            stores = successStores,
            buildTargetPrefs = { old -> OfflineBackupEngine.mergeWidgetHideFilenamePreference(old, true) },
            parsedRecipes = emptyList(),
            parsedPipelines = emptyList(),
            includeSignatures = false,
            validatedSignatures = emptyList(),
            rollbackDir = null
        )
        assertTrue(successStores.prefs.widgetHideFilename)
        assertTrue(successStores.prefs.hasExplicitWidgetHideFilename)

        // Transaction: failure rolls back both value and explicit presence flag
        val rollbackStores = FakeStores(
            prefs = baseSnapshot(widgetHideFilename = false, hasExplicitWidgetHideFilename = false),
            failOnPipeline = true
        )
        try {
            OfflineBackupEngine.commitRestoreWithRollback(
                stores = rollbackStores,
                buildTargetPrefs = { old -> OfflineBackupEngine.mergeWidgetHideFilenamePreference(old, true) },
                parsedRecipes = emptyList(),
                parsedPipelines = emptyList(),
                includeSignatures = false,
                validatedSignatures = emptyList(),
                rollbackDir = null
            )
            fail("Expected IOException")
        } catch (_: IOException) {
            // Expected
        }
        assertFalse(rollbackStores.prefs.widgetHideFilename)
        assertFalse(rollbackStores.prefs.hasExplicitWidgetHideFilename)

        // Static contract checks for prefs atomic commit & backup engine JSON sync
        val prefsSrc = resolveProjectFile("src/main/java/com/omniformat/app/data/preferences/UserPreferencesRepository.kt")
            .readText(Charsets.UTF_8)
        assertTrue(prefsSrc.contains("KEY_WIDGET_HIDE_FILENAME"))
        assertTrue(prefsSrc.contains("fun isWidgetHideFilename()"))
        assertTrue(prefsSrc.contains("fun setWidgetHideFilename("))
        val restoreBody = prefsSrc.substringAfter("fun restoreBackupSnapshot(").substringBefore("companion object")
        assertTrue(restoreBody.contains("KEY_WIDGET_HIDE_FILENAME"))
        assertTrue(restoreBody.contains("return editor.commit()"))
        assertFalse(restoreBody.contains(".apply()"))

        val backupSrc = resolveProjectFile("src/main/java/com/omniformat/app/data/engine/OfflineBackupEngine.kt")
            .readText(Charsets.UTF_8)
        assertTrue(backupSrc.contains("""put("widgetHideFilename", preferencesRepository.isWidgetHideFilename())"""))
        assertTrue(backupSrc.contains("mergeWidgetHideFilenamePreference("))
    }

    @Test
    fun attachSourceDocumentOutline_createsBookmarksOnlyForMultipleSourcesAndRoundTrips() {
        // Single source must not produce redundant outline
        PDDocument(MemoryUsageSetting.setupTempFileOnly()).use { singleDoc ->
            val p0 = PDPage(PDRectangle.A4)
            singleDoc.addPage(p0)
            val outline = OfflineOcrEngine.attachSourceDocumentOutline(singleDoc, listOf("SingleScan" to p0))
            assertNull(outline)
            assertNull(singleDoc.documentCatalog.documentOutline)
        }

        // Multiple sources attach valid XYZ outline destinations pointing to each landing page
        val outFile = tmp.newFile("ocr_outline_test.pdf")
        PDDocument(MemoryUsageSetting.setupTempFileOnly()).use { doc ->
            val p0 = PDPage(PDRectangle.A4)
            val p1 = PDPage(PDRectangle.A4)
            val p2 = PDPage(PDRectangle.LETTER)
            doc.addPage(p0)
            doc.addPage(p1)
            doc.addPage(p2)

            val outline = OfflineOcrEngine.attachSourceDocumentOutline(
                doc,
                listOf(
                    "Invoice\r\n01\tFinal" to p0,
                    "   " to p2
                )
            )
            assertNotNull(outline)
            assertNotNull(doc.documentCatalog.documentOutline)
            assertNotNull(doc.documentCatalog.documentOutline.firstChild)

            val first = doc.documentCatalog.documentOutline.firstChild
            val second = first.nextSibling
            assertEquals("Invoice 01 Final", first.title)
            assertEquals("Document 2", second.title)
            assertNull(second.nextSibling)

            val firstDest = first.destination as PDPageXYZDestination
            val secondDest = second.destination as PDPageXYZDestination
            assertEquals(p0, firstDest.page)
            assertEquals(p2, secondDest.page)
            doc.save(outFile)
        }

        // Reload saved PDF and verify outline persists
        PDDocument.load(outFile, MemoryUsageSetting.setupTempFileOnly()).use { reloaded ->
            val outline = reloaded.documentCatalog.documentOutline
            assertNotNull(outline)
            val first = outline.firstChild
            assertNotNull(first)
            assertEquals("Invoice 01 Final", first.title)
            val second = first.nextSibling
            assertNotNull(second)
            assertEquals("Document 2", second.title)
            assertEquals(reloaded.getPage(0), (first.destination as PDPageXYZDestination).page)
            assertEquals(reloaded.getPage(2), (second.destination as PDPageXYZDestination).page)
        }
    }

    @Test
    fun multiSourceMarkdownAndDocxBlocks_addH1HeadingsOnlyWhenMultipleSources() {
        val pageA = sampleOcrPage(0, "合同甲方与乙方签署条款")
        val pageB = sampleOcrPage(1, "附加补充说明第二份文件")
        val emptyPage = OcrLayoutBuilder.OcrPageResult(2, 1000, 1400, emptyList())

        // Single source: no extra filename heading
        val singleMd = OfflineOcrEngine.buildMultiSourceMarkdown(listOf("OnlyDoc" to listOf(pageA)))
        assertFalse("Single-source Markdown must not prepend filename heading", singleMd.startsWith("# OnlyDoc"))
        assertEquals(OcrLayoutBuilder.buildMarkdown(listOf(pageA)), singleMd)

        val singleDocx = OfflineOcrEngine.buildMultiSourceDocxBlocks(listOf("OnlyDoc" to listOf(pageA)))
        assertEquals(OcrLayoutBuilder.buildDocxBlocks(listOf(pageA)), singleDocx)

        // Multi-source Markdown: H1 headings inserted before each non-empty source; blank source skipped
        val multiMd = OfflineOcrEngine.buildMultiSourceMarkdown(
            listOf(
                "合同扫描件" to listOf(pageA),
                "空白页" to listOf(emptyPage),
                "补充协议" to listOf(pageB)
            )
        )
        assertTrue(multiMd.contains("# 合同扫描件\n\n"))
        assertTrue(multiMd.contains("\n\n---\n\n# 补充协议\n\n"))
        assertFalse("Blank source must not emit empty section heading", multiMd.contains("# 空白页"))

        // All-blank multi-source stays blank so upstream throws readable empty-OCR error
        assertEquals(
            "",
            OfflineOcrEngine.buildMultiSourceMarkdown(
                listOf("A" to listOf(emptyPage), "B" to listOf(emptyPage))
            )
        )

        // Multi-source DOCX blocks: H1 heading with keepNext=true and pageBreakBetween sources
        val multiDocx = OfflineOcrEngine.buildMultiSourceDocxBlocks(
            listOf(
                "合同扫描件" to listOf(pageA),
                "空白页" to listOf(emptyPage),
                "补充协议" to listOf(pageB)
            )
        )
        val h1s = multiDocx.filter { it.headingLevel == 1 && (it.text == "合同扫描件" || it.text == "补充协议") }
        assertEquals(2, h1s.size)
        assertFalse("First source heading must not trigger leading blank page break", h1s[0].pageBreakBefore)
        assertTrue("Second source heading must start on a fresh page", h1s[1].pageBreakBefore)
        assertTrue(h1s.all { it.isBold && it.keepNext })
        assertFalse("Body block right after heading must not insert blank break", multiDocx[1].pageBreakBefore)
        assertFalse(multiDocx.any { it.text == "空白页" })

        // Source display title sanitization
        assertEquals("report_v2", OfflineOcrEngine.resolveSourceDisplayTitle(File("report_v2.png"), 0))
        assertEquals("scan_no_ext", OfflineOcrEngine.resolveSourceDisplayTitle(File("scan_no_ext"), 1))
        assertEquals(".hidden", OfflineOcrEngine.resolveSourceDisplayTitle(File(".hidden"), 2))
    }

    @Test
    fun resolveSourceDisplayTitle_stripsUuidStagedPrefixAndPreservesNormalNames() {
        assertEquals(
            "Contract_2027",
            OfflineOcrEngine.resolveSourceDisplayTitle(
                File("9f2b7c1a-3d4e-4b5a-8c9d-0123456789ab_Contract_2027.jpg"),
                0
            )
        )
        assertEquals(
            "Invoice_01",
            OfflineOcrEngine.resolveSourceDisplayTitle(
                File("9f2b7c1a-3d4e-4b5a-8c9d-0123456789ab_Invoice_01.jpg"),
                0
            )
        )
        assertEquals(
            "Document 1",
            OfflineOcrEngine.resolveSourceDisplayTitle(
                File("9f2b7c1a-3d4e-4b5a-8c9d-0123456789ab_.png"),
                0
            )
        )
        assertEquals(
            "2027_report",
            OfflineOcrEngine.resolveSourceDisplayTitle(File("2027_report.png"), 0)
        )
        assertEquals(
            "multi_underscore",
            OfflineOcrEngine.resolveSourceDisplayTitle(
                File("9F2B7C1A-3D4E-4B5A-8C9D-0123456789AB___multi_underscore.pdf"),
                1
            )
        )
    }

    @Test
    fun widgetRefresh_invokedByPrivacyToggleAndBackupRestore() {
        val prefsSrc = resolveProjectFile("src/main/java/com/omniformat/app/data/preferences/UserPreferencesRepository.kt")
            .readText(Charsets.UTF_8)
        val setHideBody = prefsSrc
            .substringAfter("fun setWidgetHideFilename(")
            .substringBefore("fun getTotalConvertedCount(")
        assertTrue(
            "setWidgetHideFilename must call OmniQuickWidgetProvider.requestRefresh",
            setHideBody.contains("OmniQuickWidgetProvider.requestRefresh(context)")
        )

        val backupSrc = resolveProjectFile("src/main/java/com/omniformat/app/data/engine/OfflineBackupEngine.kt")
            .readText(Charsets.UTF_8)
        val restoreBody = backupSrc
            .substringAfter("suspend fun restoreBackup(")
            .substringBefore("private fun buildPreferencesJson(")
        assertTrue(
            "restoreBackup must call OmniQuickWidgetProvider.requestRefresh inside runCatching after commit",
            restoreBody.contains("runCatching { OmniQuickWidgetProvider.requestRefresh(context) }")
        )
        val commitIdx = restoreBody.indexOf("commitRestoreWithRollback(")
        val refreshIdx = restoreBody.indexOf("OmniQuickWidgetProvider.requestRefresh(context)")
        assertTrue("commitRestoreWithRollback must appear before requestRefresh", commitIdx in 0 until refreshIdx)
    }

    @Test
    fun baselineProfile_existsNonEmptyCoversCoreClassesAndUsesValidArtHrfSyntax() {
        val profileFile = resolveProjectFile("src/main/baseline-prof.txt")
        assertTrue("baseline-prof.txt must exist", profileFile.isFile)
        val content = profileFile.readText(Charsets.UTF_8)
        assertTrue("baseline-prof.txt must be non-empty", content.isNotBlank())

        val classRuleRegex = Regex("""^L[a-zA-Z0-9_/$]+;$""")
        val methodRuleRegex = Regex(
            """^[HSP]{1,3}L[a-zA-Z0-9_/$]+;->(?:<init>|<clinit>|[a-zA-Z0-9_$]+)\((?:\[*[ZBCSIJFD]|\[*L[a-zA-Z0-9_/$]+;)*\)(?:V|\[*[ZBCSIJFD]|\[*L[a-zA-Z0-9_/$]+;)$"""
        )

        val ruleLines = content.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .toList()
        assertTrue("Expected substantial ART HRF rule entries", ruleLines.size >= 30)

        for (line in ruleLines) {
            val valid = classRuleRegex.matches(line) || methodRuleRegex.matches(line)
            assertTrue("Invalid ART HRF rule line: '$line'", valid)
        }

        val requiredTokens = listOf(
            "MainActivity",
            "OmniFormatApp",
            "HomeScreen",
            "ToolsScreen",
            "GlassSurface",
            "LiquidGlassShader",
            "FormatRouter",
            "RoutePlanner",
            "OmniStrings"
        )
        for (token in requiredTokens) {
            assertTrue(
                "baseline-prof.txt must cover core component '$token'",
                ruleLines.any { it.contains(token) }
            )
        }

        val buildGradle = resolveProjectFile("build.gradle.kts").readText(Charsets.UTF_8)
        assertFalse(
            "Must not introduce extra baselineprofile Gradle plugin dependency",
            buildGradle.contains("baselineprofile")
        )
    }
}
