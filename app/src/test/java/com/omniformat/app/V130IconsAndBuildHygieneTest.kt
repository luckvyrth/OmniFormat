package com.omniformat.app

import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorPath
import com.omniformat.app.ui.components.OmniUiIcons
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Guardrail tests for v1.3.0 removal of `material-icons-extended`, handcrafted `OmniUiIcons`
 * hygiene, version bump, and datatransport manifest component stripping.
 */
class V130IconsAndBuildHygieneTest {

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
    fun mainSources_haveZeroMaterialIconsReferences() {
        val javaRoot = resolveProjectFile("src/main/java")
        val ktFiles = javaRoot.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
        assertTrue("Expected Kotlin source files under src/main/java", ktFiles.isNotEmpty())

        val violations = mutableListOf<String>()
        val importPattern = Regex("""androidx\.compose\.material\.icons""")
        val symbolPattern = Regex("""\bIcons\.(?:AutoMirrored\.)?(?:Rounded|Filled|Outlined|Sharp|TwoTone)\.\w+""")

        for (file in ktFiles) {
            val content = file.readText(Charsets.UTF_8)
            val relPath = file.relativeTo(javaRoot).invariantSeparatorsPath
            if (importPattern.containsMatchIn(content)) {
                violations.add("$relPath retains androidx.compose.material.icons reference")
            }
            for (match in symbolPattern.findAll(content)) {
                violations.add("$relPath retains Material icon symbol '${match.value}'")
            }
        }

        assertTrue(
            "Found residual Material icons references in app/src/main/java:\n${violations.joinToString("\n")}",
            violations.isEmpty()
        )
    }

    @Test
    fun buildFiles_removeExtendedIconsAndBumpVersionTo130() {
        val buildGradle = resolveProjectFile("build.gradle.kts").readText(Charsets.UTF_8)
        val libsCatalog = resolveProjectFile("../gradle/libs.versions.toml").readText(Charsets.UTF_8)
        val gradleProps = resolveProjectFile("../gradle.properties").readText(Charsets.UTF_8)

        assertFalse(
            "app/build.gradle.kts must not depend on material-icons-extended",
            buildGradle.contains("material-icons-extended") || buildGradle.contains("material.icons.extended")
        )
        assertFalse(
            "gradle/libs.versions.toml must not declare material-icons-extended",
            libsCatalog.contains("material-icons-extended") || libsCatalog.contains("material.icons.extended")
        )
        val versionCode = Regex("""\bversionCode\s*=\s*(\d+)\b""").find(buildGradle)?.groupValues?.get(1)?.toInt()
            ?: error("versionCode missing in build.gradle.kts")
        val verMatch = Regex("""\bversionName\s*=\s*"(\d+)\.(\d+)\.(\d+)"""").find(buildGradle)
            ?: error("SemVer versionName missing in build.gradle.kts")
        val expectedCode = verMatch.groupValues[1].toInt() * 10_000 +
            verMatch.groupValues[2].toInt() * 100 +
            verMatch.groupValues[3].toInt()
        assertEquals("versionCode must match SemVer formula", expectedCode, versionCode)
        assertTrue("versionCode must be >= 10300", versionCode >= 10300)
        assertTrue("gradle.properties must enable parallel execution", gradleProps.contains("org.gradle.parallel=true"))
        assertTrue("gradle.properties must enable build caching", gradleProps.contains("org.gradle.caching=true"))
    }

    @Test
    fun manifest_removesDatatransportComponentsAndSplitsFlavorPermissions() {
        val mainManifest = resolveProjectFile("src/main/AndroidManifest.xml").readText(Charsets.UTF_8)
        assertFalse(
            "src/main/AndroidManifest.xml must not declare INTERNET permission",
            Regex("""<uses-permission\b[^>]*android\.permission\.INTERNET[^>]*>""").containsMatchIn(mainManifest)
        )
        assertFalse(
            "src/main/AndroidManifest.xml must not declare REQUEST_INSTALL_PACKAGES permission",
            Regex("""<uses-permission\b[^>]*android\.permission\.REQUEST_INSTALL_PACKAGES[^>]*>""").containsMatchIn(mainManifest)
        )

        val expectedRemovals = listOf(
            "service" to "com.google.android.datatransport.runtime.backends.TransportBackendDiscovery",
            "service" to "com.google.android.datatransport.runtime.scheduling.jobscheduling.JobInfoSchedulerService",
            "receiver" to "com.google.android.datatransport.runtime.scheduling.jobscheduling.AlarmManagerSchedulerBroadcastReceiver"
        )
        for ((tag, componentName) in expectedRemovals) {
            val regex = Regex("""<$tag[^>]*android:name="${Regex.escape(componentName)}"[^>]*tools:node="remove"[^>]*/>""")
            assertTrue(
                "AndroidManifest.xml must remove <$tag android:name=\"$componentName\" tools:node=\"remove\" />",
                regex.containsMatchIn(mainManifest)
            )
        }

        // WorkManager requires ACCESS_NETWORK_STATE; ensure we do not strip it.
        assertFalse(
            "ACCESS_NETWORK_STATE must not be stripped from AndroidManifest.xml",
            Regex("""<uses-permission[^>]*ACCESS_NETWORK_STATE[^>]*tools:node="remove"""").containsMatchIn(mainManifest)
        )

        val fullManifest = resolveProjectFile("src/full/AndroidManifest.xml").readText(Charsets.UTF_8)
        for (perm in listOf("android.permission.INTERNET", "android.permission.REQUEST_INSTALL_PACKAGES")) {
            val matches = Regex("""<uses-permission\b[^>]*${Regex.escape(perm)}[^>]*>""")
                .findAll(fullManifest)
                .map { it.value }
                .toList()
            assertEquals("src/full/AndroidManifest.xml must declare exactly one $perm", 1, matches.size)
            assertFalse(
                "src/full/AndroidManifest.xml must not strip $perm",
                matches.single().contains("""tools:node="remove"""")
            )
        }

        val fossManifest = resolveProjectFile("src/foss/AndroidManifest.xml").readText(Charsets.UTF_8)
        for (perm in listOf("android.permission.INTERNET", "android.permission.REQUEST_INSTALL_PACKAGES")) {
            val regex = Regex("""<uses-permission\b[^>]*${Regex.escape(perm)}[^>]*tools:node="remove"[^>]*>""")
            assertTrue(
                "src/foss/AndroidManifest.xml must explicitly remove $perm with tools:node=\"remove\"",
                regex.containsMatchIn(fossManifest)
            )
        }
    }

    @Test
    fun omniUiIcons_allVectorsAreUniqueNamedOmniNonEmptyAndAutoMirrored() {
        val getters = OmniUiIcons::class.java.declaredMethods
            .filter {
                it.parameterCount == 0 &&
                    it.returnType == ImageVector::class.java &&
                    it.name.startsWith("get")
            }
            .sortedBy { it.name }

        assertEquals("Expected all 50 OmniUiIcons vectors", 50, getters.size)

        val seenNames = mutableSetOf<String>()
        val expectedAutoMirror = setOf("getOpenInNew", "getShortcut", "getUndo")

        for (getter in getters) {
            val vector = getter.invoke(OmniUiIcons) as ImageVector
            assertTrue(
                "${getter.name} vector name '${vector.name}' must start with 'Omni'",
                vector.name.startsWith("Omni")
            )
            assertTrue(
                "${getter.name} vector name '${vector.name}' must be unique",
                seenNames.add(vector.name)
            )
            assertEquals("${getter.name} viewportWidth", 24f, vector.viewportWidth, 0.001f)
            assertEquals("${getter.name} viewportHeight", 24f, vector.viewportHeight, 0.001f)
            assertEquals(
                "${getter.name} autoMirror mismatch",
                getter.name in expectedAutoMirror,
                vector.autoMirror
            )

            val paths = collectPaths(vector.root)
            assertTrue("${getter.name} must contain at least one VectorPath", paths.isNotEmpty())
            for (path in paths) {
                assertTrue("${getter.name} pathData must be non-empty", path.pathData.isNotEmpty())
                if (path.stroke != null) {
                    assertEquals("${getter.name} strokeLineCap", StrokeCap.Round, path.strokeLineCap)
                    assertEquals("${getter.name} strokeLineJoin", StrokeJoin.Round, path.strokeLineJoin)
                }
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

    @Test
    fun navIcons_filledVariantsUseEvenOddAndAreWiredInBarAndRail() {
        val filledIcons = mapOf(
            "HomeFilled" to OmniUiIcons.HomeFilled,
            "SettingsFilled" to OmniUiIcons.SettingsFilled
        )
        for ((label, vector) in filledIcons) {
            val paths = collectPaths(vector.root)
            assertTrue("$label must contain at least one VectorPath", paths.isNotEmpty())
            assertTrue(
                "$label must use PathFillType.EvenOdd with non-empty pathData",
                paths.any { it.pathFillType == PathFillType.EvenOdd && it.pathData.isNotEmpty() }
            )
        }

        val navFiles = listOf(
            "src/main/java/com/omniformat/app/ui/components/GlassSurface.kt",
            "src/main/java/com/omniformat/app/ui/components/AdaptiveLayout.kt"
        )
        for (relPath in navFiles) {
            val source = resolveProjectFile(relPath).readText(Charsets.UTF_8)
            assertTrue("$relPath must reference HomeFilled", source.contains("OmniUiIcons.HomeFilled"))
            assertTrue("$relPath must reference SettingsFilled", source.contains("OmniUiIcons.SettingsFilled"))
        }
    }
}
