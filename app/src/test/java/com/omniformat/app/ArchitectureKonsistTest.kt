package com.omniformat.app

import com.lemonappdev.konsist.api.Konsist
import com.lemonappdev.konsist.api.ext.list.imports
import com.lemonappdev.konsist.api.verify.assertFalse
import org.junit.Assert.assertFalse as junitAssertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * AST-based architectural guardrails powered by Konsist.
 */
class ArchitectureKonsistTest {

    private fun resolveProjectFile(relativePath: String): File {
        val candidates = listOf(
            File(relativePath),
            File("app", relativePath),
            File("..", relativePath)
        )
        return candidates.firstOrNull { it.exists() }
            ?: error("Could not locate '$relativePath' from ${File("").absolutePath}")
    }

    @Test
    fun domainLayer_doesNotImportUiOrBuildConfig() {
        Konsist.scopeFromPackage("com.omniformat.app.domain..")
            .files
            .assertFalse { file ->
                file.imports.any { imp ->
                    imp.name.startsWith("com.omniformat.app.ui.") ||
                        imp.name == "com.omniformat.app.BuildConfig"
                }
            }
    }

    @Test
    fun uiLayer_usesZeroMaterialIconsAndZeroRoundedCornerShape() {
        Konsist.scopeFromPackage("com.omniformat.app.ui..")
            .files
            .assertFalse { file ->
                file.imports.any { imp ->
                    imp.name.startsWith("androidx.compose.material.icons.") ||
                        imp.name == "androidx.compose.foundation.shape.RoundedCornerShape"
                }
            }
    }

    @Test
    fun networkApis_areStrictlyIsolatedToAppUpdateManager() {
        val networkPrefixes = listOf(
            "java.net.HttpURLConnection",
            "javax.net.ssl.HttpsURLConnection",
            "java.net.URL",
            "java.net.Socket",
            "java.net.http.HttpClient",
            "okhttp3.",
            "retrofit2."
        )
        Konsist.scopeFromProduction()
            .files
            .filter { file ->
                !(file.name == "AppUpdateManager" && file.packagee?.name == "com.omniformat.app.data.update")
            }
            .assertFalse { file ->
                file.imports.any { imp ->
                    networkPrefixes.any { prefix -> imp.name.startsWith(prefix) }
                }
            }
    }

    @Test
    fun ciWorkflow_quotesStepNamesContainingColons() {
        val ciFile = resolveProjectFile("../.github/workflows/ci.yml")
        val lines = ciFile.readLines(Charsets.UTF_8)
        assertTrue("ci.yml must not be empty", lines.isNotEmpty())
        val unquotedColonStep = lines.firstOrNull { line ->
            val trimmed = line.trimStart()
            trimmed.startsWith("- name:") &&
                !trimmed.removePrefix("- name:").trimStart().startsWith("\"") &&
                !trimmed.removePrefix("- name:").trimStart().startsWith("'") &&
                trimmed.removePrefix("- name:").contains(": ")
        }
        junitAssertFalse("Unquoted ': ' in CI step name: $unquotedColonStep", unquotedColonStep != null)
    }
}
