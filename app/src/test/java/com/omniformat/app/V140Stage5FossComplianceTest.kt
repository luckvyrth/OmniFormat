package com.omniformat.app

import com.omniformat.app.domain.model.AppDistribution
import com.omniformat.app.domain.model.AppLanguage
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.ToolWorkspaceId
import com.omniformat.app.domain.model.spec
import com.omniformat.app.ui.components.splitSupportedInputSpecs
import com.omniformat.app.ui.theme.stringsForLanguage
import com.omniformat.app.ui.tools.ToolUiRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * Stage 5-1B guardrails covering FOSS RAR isolation, complete localized open-source license
 * notices across all 5 locales, build/signing/packaging hygiene, comment accuracy, manifest
 * receiver stripping validation, and dual-flavor androidTest guards.
 */
class V140Stage5FossComplianceTest {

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
    fun archiveWorkspacesAndRegistry_respectHasRarSupport() {
        val expectRar = AppDistribution.hasRarSupport
        val archiveHub = ToolWorkspaceId.CATEGORY_ARCHIVE.spec()
        assertEquals(expectRar, archiveHub.accepts(FileFormat.RAR))
        assertEquals(expectRar, "RAR" in archiveHub.supportedInputs)

        val extractWs = ToolWorkspaceId.WORKFLOW_EXTRACT_ARCHIVE.spec()
        assertEquals(expectRar, extractWs.accepts(FileFormat.RAR))
        assertEquals(expectRar, "RAR" in extractWs.supportedInputs)
        assertEquals(expectRar, "application/vnd.rar" in extractWs.mimeTypes)

        val keywords = ToolUiRegistry.descriptorFor(ToolWorkspaceId.CATEGORY_ARCHIVE).searchKeywords
        assertEquals(expectRar, keywords.contains("RAR"))
    }

    @Test
    fun splitSupportedInputSpecs_filtersRarOnlyOnFoss() {
        val (cells, notes) = splitSupportedInputSpecs(listOf("ZIP", "7Z", "RAR", "TAR", "* Any file"))
        assertEquals(AppDistribution.hasRarSupport, cells.any { it.code.equals("RAR", ignoreCase = true) })
        assertTrue(cells.any { it.code == "ZIP" })
        assertTrue(cells.any { it.code == "7Z" })
        assertEquals(listOf("* Any file"), notes)
    }

    @Test
    fun openSourceLicensesStrings_completeAcrossAllFiveLocalesAndEqualLineCount() {
        val hanRegex = Regex("[\\u4e00-\\u9fff\\u3400-\\u4dbf]")
        val jaKanaRegex = Regex("[\\u3040-\\u30ff]")

        for (lang in AppLanguage.entries) {
            val v140 = stringsForLanguage(lang).v140
            val fields = listOf(
                v140.licenseEditionSummaryFoss,
                v140.licenseEditionSummaryFull,
                v140.licenseCorrespondingSourceNote,
                v140.licenseDescOmniFormat,
                v140.licenseDescFfmpegKit,
                v140.licenseDescPdfBox,
                v140.licenseDescBouncyCastle,
                v140.licenseDescCommonMark,
                v140.licenseDescAndroidSvg,
                v140.licenseDescCommonsCompress,
                v140.licenseDescCommonsCodecLang,
                v140.licenseDescTukaaniXz,
                v140.licenseDescZip4j,
                v140.licenseDescBrotli,
                v140.licenseDescZxing,
                v140.licenseDescKotlin,
                v140.licenseDescAndroidX,
                v140.licenseDescMlKit,
                v140.licenseDescJunrar
            )
            assertTrue("Expected all 19 license strings non-blank in $lang", fields.all { it.isNotBlank() })
            assertNotEquals("FOSS and Full license summaries must differ in $lang", v140.licenseEditionSummaryFoss, v140.licenseEditionSummaryFull)
            assertTrue(
                "Corresponding source note must reference GitHub repo in $lang",
                v140.licenseCorrespondingSourceNote.contains("github.com/luckvyrth/OmniFormat")
            )
            if (lang == AppLanguage.EN || lang == AppLanguage.KO) {
                fields.forEach { text ->
                    assertFalse("Unexpected Han character in $lang license string: $text", hanRegex.containsMatchIn(text))
                }
            }
            if (lang == AppLanguage.JA) {
                assertTrue(
                    "JA license summary must contain Japanese kana",
                    jaKanaRegex.containsMatchIn(v140.licenseEditionSummaryFoss)
                )
            }
        }

        val lineCounts = listOf(
            "OmniStringsEn.kt",
            "OmniStringsZhCn.kt",
            "OmniStringsZhTw.kt",
            "OmniStringsJa.kt",
            "OmniStringsKo.kt"
        ).associateWith { name ->
            resolveProjectFile("src/main/java/com/omniformat/app/ui/theme/$name")
                .readLines(Charsets.UTF_8)
                .size
        }
        assertEquals(
            "All 5 OmniStrings*.kt files must keep identical line counts: $lineCounts",
            1,
            lineCounts.values.toSet().size
        )
    }

    @Test
    fun openSourceLicensesScreen_listsVersionsCopyrightsAndLocalizedDescriptions() {
        val src = resolveProjectFile("src/main/java/com/omniformat/app/ui/components/OpenSourceLicensesScreen.kt")
            .readText(Charsets.UTF_8)
        for (token in listOf(
            "BouncyCastle",
            "1.72",
            "Kotlin stdlib & Coroutines",
            "2.2.10 / 1.10.2",
            "Apache Commons Codec & Lang3",
            "1.17.1 / 3.16.0",
            "FFmpegKit",
            "8.1.9",
            "PDFBox-Android",
            "2.0.27.0",
            "Google ML Kit Text Recognition",
            "16.0.1",
            "Junrar",
            "7.5.5",
            "v140.licenseEditionSummaryFoss",
            "v140.licenseEditionSummaryFull",
            "v140.licenseCorrespondingSourceNote",
            "v140.licenseDescBouncyCastle",
            "v140.licenseDescKotlin"
        )) {
            assertTrue("OpenSourceLicensesScreen.kt missing '$token'", src.contains(token))
        }
        assertFalse("OpenSourceLicensesScreen must not use RoundedCornerShape(", src.contains("RoundedCornerShape("))
    }

    @Test
    fun buildGradle_signingV2V3AndPackagingExcludes_andOcrCommentClean() {
        val buildGradle = resolveProjectFile("build.gradle.kts").readText(Charsets.UTF_8)
        assertTrue(buildGradle.contains("enableV1Signing = false"))
        assertTrue(buildGradle.contains("enableV2Signing = true"))
        assertTrue(buildGradle.contains("enableV3Signing = true"))
        assertTrue(buildGradle.contains("""excludes += "org/apache/commons/codec/language/bm/**""""))
        assertTrue(buildGradle.contains("""excludes += "DebugProbesKt.bin""""))

        val ocrBackend = resolveProjectFile("src/full/java/com/omniformat/app/data/engine/OcrPlatformBackend.kt")
            .readText(Charsets.UTF_8)
        assertFalse(
            "OcrPlatformBackend.kt must not contain inaccurate 'zero GMS' claim",
            ocrBackend.contains("zero GMS", ignoreCase = true)
        )
    }

    @Test
    fun rarAndOcrGuards_presentInUiAndAndroidTests() {
        for (relPath in listOf(
            "src/main/java/com/omniformat/app/ui/tools/ToolsScreen.kt",
            "src/main/java/com/omniformat/app/ui/components/FormatGridComponents.kt",
            "src/main/java/com/omniformat/app/ui/home/HomeDialogs.kt"
        )) {
            val content = resolveProjectFile(relPath).readText(Charsets.UTF_8)
            assertTrue("$relPath must guard FileFormat.RAR with AppDistribution.hasRarSupport",
                content.contains("AppDistribution.hasRarSupport") && content.contains("FileFormat.RAR"))
        }

        for (relPath in listOf(
            "src/androidTest/java/com/omniformat/app/OfflineOcrInstrumentedTest.kt",
            "src/androidTest/java/com/omniformat/app/RouteBDocSuiteInstrumentedTest.kt",
            "src/androidTest/java/com/omniformat/app/Stage2DevilSampleInstrumentedTest.kt",
            "src/androidTest/java/com/omniformat/app/V120Batch3AInstrumentedTest.kt"
        )) {
            val content = resolveProjectFile(relPath).readText(Charsets.UTF_8)
            assertTrue(
                "$relPath must guard OCR tests with Assume.assumeTrue(..., AppDistribution.hasOfflineOcr)",
                content.contains("""Assume.assumeTrue("Requires full flavor with offline OCR", AppDistribution.hasOfflineOcr)""")
            )
        }

        val uiFlowTest = resolveProjectFile("src/androidTest/java/com/omniformat/app/V130ComposeUiFlowInstrumentedTest.kt")
            .readText(Charsets.UTF_8)
        assertTrue(uiFlowTest.contains("AppDistribution.hasInAppUpdater"))
        assertTrue(uiFlowTest.contains("strings.v140.aboutLicensesTitle"))
    }

    @Test
    fun verifyReleaseApkScript_rejectsAlarmManagerSchedulerBroadcastReceiver() {
        val scriptFile = resolveProjectFile("../scripts/verify_release_apk.py")
        val tempDir = Files.createTempDirectory("omni_alarm_receiver_gate_test").toFile()
        try {
            val pythonExe = if (System.getProperty("os.name").orEmpty().lowercase().contains("win")) "python" else "python3"
            val runnerFile = File(tempDir, "run_verify.py").apply {
                writeText(
                    """
                    import importlib.util, sys
                    spec = importlib.util.spec_from_file_location("v", sys.argv[1])
                    mod = importlib.util.module_from_spec(spec)
                    spec.loader.exec_module(mod)
                    errs = mod.verify_merged_manifest(sys.argv[2], flavor="foss")
                    print("\n".join(errs))
                    sys.exit(0 if not errs else 1)
                    """.trimIndent(),
                    Charsets.UTF_8
                )
            }

            val validXml = """
                <manifest xmlns:android="http://schemas.android.com/apk/res/android">
                    <uses-sdk android:minSdkVersion="28" android:targetSdkVersion="36" />
                    <application android:allowBackup="false" android:enableOnBackInvokedCallback="true">
                        <activity android:name=".MainActivity" />
                        <service android:name="androidx.work.impl.foreground.SystemForegroundService" android:foregroundServiceType="mediaProcessing|dataSync" />
                    </application>
                </manifest>
            """.trimIndent()
            val badXml = validXml.replace(
                """<activity android:name=".MainActivity" />""",
                """<activity android:name=".MainActivity" />
                   <receiver android:name="com.google.android.datatransport.runtime.scheduling.jobscheduling.AlarmManagerSchedulerBroadcastReceiver" />"""
            )

            val validFile = File(tempDir, "valid.xml").apply { writeText(validXml, Charsets.UTF_8) }
            val validProc = ProcessBuilder(pythonExe, runnerFile.absolutePath, scriptFile.absolutePath, validFile.absolutePath)
                .redirectErrorStream(true).start()
            val validOut = validProc.inputStream.bufferedReader().readText()
            assertEquals("Expected clean manifest to pass: $validOut", 0, validProc.waitFor())

            val badFile = File(tempDir, "bad.xml").apply { writeText(badXml, Charsets.UTF_8) }
            val badProc = ProcessBuilder(pythonExe, runnerFile.absolutePath, scriptFile.absolutePath, badFile.absolutePath)
                .redirectErrorStream(true).start()
            val badOut = badProc.inputStream.bufferedReader().readText()
            assertNotEquals("Manifest retaining AlarmManagerSchedulerBroadcastReceiver must fail", 0, badProc.waitFor())
            assertTrue("Expected AlarmManagerSchedulerBroadcastReceiver error, got: $badOut", badOut.contains("AlarmManagerSchedulerBroadcastReceiver"))
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
