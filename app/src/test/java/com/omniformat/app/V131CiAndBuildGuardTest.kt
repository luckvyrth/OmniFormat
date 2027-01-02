package com.omniformat.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Guardrail tests for v1.3.1 release build signing safety, CI release gate wiring,
 * and release APK verification script coverage.
 */
class V131CiAndBuildGuardTest {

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
    fun ciWorkflow_runsAssembleReleaseAndVerifyReleaseApkScript() {
        val ciYml = resolveProjectFile("../.github/workflows/ci.yml").readText(Charsets.UTF_8)
        val debugIdx = ciYml.indexOf(":app:assembleFullDebug")
        val releaseIdx = ciYml.indexOf(":app:assembleFullRelease")
        val verifyIdx = ciYml.indexOf("scripts/verify_release_apk.py")

        assertTrue("CI must run :app:testFullDebugUnitTest", ciYml.contains(":app:testFullDebugUnitTest"))
        assertTrue("CI must run :app:testFossDebugUnitTest", ciYml.contains(":app:testFossDebugUnitTest"))
        assertTrue("CI must run :app:lintVitalFullRelease", ciYml.contains(":app:lintVitalFullRelease"))
        assertTrue("CI must run :app:lintVitalFossRelease", ciYml.contains(":app:lintVitalFossRelease"))
        assertTrue("CI must run :app:assembleFullDebug", debugIdx >= 0)
        assertTrue("CI must run :app:assembleFossDebug", ciYml.contains(":app:assembleFossDebug"))
        assertTrue("CI must run :app:assembleFullRelease after debug", releaseIdx > debugIdx)
        assertTrue("CI must run :app:assembleFossRelease", ciYml.contains(":app:assembleFossRelease"))
        assertTrue(
            "CI must run scripts/verify_release_apk.py --flavor all after release",
            verifyIdx > releaseIdx && ciYml.contains("scripts/verify_release_apk.py --flavor all")
        )
    }

    @Test
    fun buildGradle_blocksSilentDebugFallbackForReleaseSigning() {
        val buildGradle = resolveProjectFile("build.gradle.kts").readText(Charsets.UTF_8)

        assertTrue(
            "app/build.gradle.kts must define allowDebugReleaseSign opt-in",
            buildGradle.contains("val allowDebugReleaseSign")
        )
        assertTrue(
            "app/build.gradle.kts must support OMNI_ALLOW_DEBUG_RELEASE_SIGN env opt-in",
            buildGradle.contains("OMNI_ALLOW_DEBUG_RELEASE_SIGN")
        )

        val releaseBlock = buildGradle
            .substringAfter("buildTypes {")
            .substringAfter("release {")
            .substringBefore("proguardFiles(")

        assertTrue(
            "release signingConfig must use when { ... } branching",
            releaseBlock.contains("signingConfig = when {")
        )
        assertTrue(
            "release signingConfig must check hasReleaseSigning",
            releaseBlock.contains("""hasReleaseSigning -> signingConfigs.getByName("release")""")
        )
        assertTrue(
            "release signingConfig must require allowDebugReleaseSign before using debug keystore",
            releaseBlock.contains("""allowDebugReleaseSign -> signingConfigs.getByName("debug")""")
        )
        assertTrue(
            "release signingConfig must default to null when unsigned",
            releaseBlock.contains("else -> null")
        )
        assertFalse(
            "release signingConfig must not unconditionally fall back to debug signing",
            Regex("""else\s*\{\s*signingConfigs\.getByName\("debug"\)""").containsMatchIn(releaseBlock)
        )
    }

    @Test
    fun verifyReleaseApkScript_existsAndCoversCoreGates() {
        val scriptFile = resolveProjectFile("../scripts/verify_release_apk.py")
        assertTrue("scripts/verify_release_apk.py must exist", scriptFile.isFile)

        val script = scriptFile.readText(Charsets.UTF_8)
        assertTrue("Script must enforce 16384-byte alignment", script.contains("16384"))
        assertTrue("Script must verify baseline.prof", script.contains("baseline.prof"))
        assertTrue("Script must enforce permission allowlist", script.contains("ALLOWED_PERMISSIONS"))
        assertTrue("Script must enforce FOSS permission allowlist", script.contains("FOSS_ALLOWED_PERMISSIONS"))
        assertTrue("Script must allowlist android.permission.INTERNET", script.contains("android.permission.INTERNET"))
        assertTrue(
            "Script must allowlist android.permission.REQUEST_INSTALL_PACKAGES",
            script.contains("android.permission.REQUEST_INSTALL_PACKAGES")
        )
        assertTrue(
            "Script must allowlist DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION",
            script.contains("com.omniformat.app.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION")
        )
        assertTrue("Script must verify libffmpegkit.so", script.contains("libffmpegkit.so"))
        assertTrue("Script must verify libavcodec.so", script.contains("libavcodec.so"))
        assertTrue("Script must strip-check datatransport components", script.contains("TransportBackendDiscovery"))
        assertTrue("Script must enforce android:allowBackup=\"false\"", script.contains("allowBackup"))
        assertTrue("Script must support --require-release-cert", script.contains("--require-release-cert"))
    }
}
