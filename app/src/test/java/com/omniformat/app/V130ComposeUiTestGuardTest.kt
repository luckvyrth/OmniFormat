package com.omniformat.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * JVM guardrail ensuring BOM-managed Compose UI test dependencies remain strictly test-scoped
 * and [V130ComposeUiFlowInstrumentedTest] stays wired to [MainActivity].
 */
class V130ComposeUiTestGuardTest {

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
    fun versionCatalogAndBuildGradle_declareBomManagedComposeUiTestDepsOutsideImplementation() {
        val libsCatalog = resolveProjectFile("../gradle/libs.versions.toml").readText(Charsets.UTF_8)
        val buildGradle = resolveProjectFile("build.gradle.kts").readText(Charsets.UTF_8)

        assertTrue(
            "libs.versions.toml must declare BOM-managed androidx-compose-ui-test-junit4",
            Regex("""androidx-compose-ui-test-junit4\s*=\s*\{\s*group\s*=\s*"androidx\.compose\.ui",\s*name\s*=\s*"ui-test-junit4"\s*}""")
                .containsMatchIn(libsCatalog)
        )
        assertTrue(
            "libs.versions.toml must declare BOM-managed androidx-compose-ui-test-manifest",
            Regex("""androidx-compose-ui-test-manifest\s*=\s*\{\s*group\s*=\s*"androidx\.compose\.ui",\s*name\s*=\s*"ui-test-manifest"\s*}""")
                .containsMatchIn(libsCatalog)
        )

        assertTrue(
            "app/build.gradle.kts must apply Compose BOM to androidTestImplementation",
            buildGradle.contains("androidTestImplementation(platform(libs.androidx.compose.bom))")
        )
        assertTrue(
            "app/build.gradle.kts must declare androidTestImplementation(libs.androidx.compose.ui.test.junit4)",
            buildGradle.contains("androidTestImplementation(libs.androidx.compose.ui.test.junit4)")
        )
        assertTrue(
            "app/build.gradle.kts must declare debugImplementation(libs.androidx.compose.ui.test.manifest)",
            buildGradle.contains("debugImplementation(libs.androidx.compose.ui.test.manifest)")
        )

        val implementationLines = buildGradle.lineSequence()
            .map { it.trim() }
            .filter { it.startsWith("implementation(") }
            .toList()
        assertTrue("Expected implementation dependencies in app/build.gradle.kts", implementationLines.isNotEmpty())
        val leakingLines = implementationLines.filter { line ->
            line.contains("ui.test", ignoreCase = true) || line.contains("ui-test", ignoreCase = true)
        }
        assertFalse(
            "Compose UI test artifacts must never appear in implementation(): ${leakingLines.joinToString()}",
            leakingLines.isNotEmpty()
        )
    }

    @Test
    fun composeUiFlowInstrumentedTest_existsAndUsesCreateAndroidComposeRuleForMainActivity() {
        val testFile = resolveProjectFile("src/androidTest/java/com/omniformat/app/V130ComposeUiFlowInstrumentedTest.kt")
        assertTrue("V130ComposeUiFlowInstrumentedTest.kt must exist", testFile.isFile)

        val source = testFile.readText(Charsets.UTF_8)
        assertTrue(
            "Test must run with AndroidJUnit4",
            source.contains("@RunWith(AndroidJUnit4::class)")
        )
        assertTrue(
            "Test must use createAndroidComposeRule<MainActivity>()",
            source.contains("createAndroidComposeRule<MainActivity>()")
        )
        assertTrue(
            "Test must resolve OmniStrings dynamically from UserPreferencesRepository",
            source.contains("UserPreferencesRepository") && source.contains("stringsForLanguage")
        )
        val expectedTests = listOf(
            "home_toolsThreeTabs_level2BackPreservesSelectedTab",
            "flowsTab_openNewFlowEditor_andAddStepSheet",
            "settingsTab_openOfflineBackupExportAndAboutScreen"
        )
        for (methodName in expectedTests) {
            assertTrue(
                "V130ComposeUiFlowInstrumentedTest.kt must declare test $methodName",
                source.contains("fun $methodName()")
            )
        }
    }
}
