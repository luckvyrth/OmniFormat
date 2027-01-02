package com.omniformat.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * Guardrail tests for Stage 4-3 Android 16 (targetSdk 36), Predictive Back,
 * AGP 9 newDsl (no legacy fallback flags), Gradle Configuration Cache,
 * CI dual-flavor coverage, and release verification script enforcement.
 */
class V140Stage4BuildModernizationTest {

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
    fun buildGradle_targetsAndroid16AndUsesConfigCacheSafeProviders() {
        val buildGradle = resolveProjectFile("build.gradle.kts").readText(Charsets.UTF_8)
        assertTrue("compileSdk must be 36", Regex("""compileSdk\s*=\s*36""").containsMatchIn(buildGradle))
        assertTrue("targetSdk must be 36", Regex("""targetSdk\s*=\s*36""").containsMatchIn(buildGradle))

        for (envVar in listOf(
            "OMNI_KEYSTORE_PATH",
            "OMNI_KEYSTORE_PASSWORD",
            "OMNI_KEY_ALIAS",
            "OMNI_KEY_PASSWORD",
            "OMNI_ALLOW_DEBUG_RELEASE_SIGN"
        )) {
            assertTrue(
                "build.gradle.kts must read $envVar via providers.environmentVariable",
                buildGradle.contains("""providers.environmentVariable("$envVar")""")
            )
        }
        assertTrue(
            "build.gradle.kts must read keystore.properties via providers.fileContents(",
            buildGradle.contains("providers.fileContents(")
        )
        assertTrue(
            "build.gradle.kts must read allowDebugReleaseSign via providers.gradleProperty(",
            buildGradle.contains("""providers.gradleProperty("allowDebugReleaseSign")""")
        )
        assertTrue(
            "build.gradle.kts must check keystore existence via ValueSource",
            buildGradle.contains("ValueSource<Boolean")
        )
        assertFalse("build.gradle.kts must not call System.getenv(", buildGradle.contains("System.getenv("))
        assertFalse("build.gradle.kts must not call findProperty(", buildGradle.contains("findProperty("))
        assertFalse("build.gradle.kts must not call rootProject.file(", buildGradle.contains("rootProject.file("))
    }

    @Test
    fun manifests_enablePredictiveBackAndAvoidAndroid16Restrictions() {
        for (manifestPath in listOf(
            "src/main/AndroidManifest.xml",
            "src/full/AndroidManifest.xml",
            "src/foss/AndroidManifest.xml"
        )) {
            val manifest = resolveProjectFile(manifestPath).readText(Charsets.UTF_8)
            assertFalse("$manifestPath must not lock android:screenOrientation", manifest.contains("android:screenOrientation="))
            assertFalse("$manifestPath must not disable android:resizeableActivity", manifest.contains("""android:resizeableActivity="false""""))
            assertFalse("$manifestPath must not set android:maxAspectRatio", manifest.contains("android:maxAspectRatio="))
            assertFalse("$manifestPath must not set android:minAspectRatio", manifest.contains("android:minAspectRatio="))
            assertFalse("$manifestPath must not opt out of Edge-to-Edge", manifest.contains("android:windowOptOutEdgeToEdgeEnforcement"))
            assertFalse("$manifestPath must not disable Predictive Back", manifest.contains("""android:enableOnBackInvokedCallback="false""""))
        }

        val mainManifest = resolveProjectFile("src/main/AndroidManifest.xml").readText(Charsets.UTF_8)
        assertTrue(
            "AndroidManifest.xml must set android:enableOnBackInvokedCallback=\"true\"",
            mainManifest.contains("""android:enableOnBackInvokedCallback="true"""")
        )
        assertTrue(
            "AndroidManifest.xml must set android:allowBackup=\"false\"",
            mainManifest.contains("""android:allowBackup="false"""")
        )
        assertTrue(
            "AndroidManifest.xml must declare mediaProcessing|dataSync on SystemForegroundService",
            mainManifest.contains("""android:foregroundServiceType="mediaProcessing|dataSync"""")
        )
    }

    @Test
    fun gradlePropertiesAndCatalog_dropLegacyAgpWorkaroundsAndEnableConfigCache() {
        val activeLines = resolveProjectFile("../gradle.properties")
            .readLines(Charsets.UTF_8)
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") && !it.startsWith("!") }

        assertTrue(
            "gradle.properties must actively enable org.gradle.configuration-cache=true",
            activeLines.any { Regex("""^org\.gradle\.configuration-cache\s*=\s*true$""").matches(it) }
        )
        assertFalse(
            "gradle.properties must not set android.newDsl=false",
            activeLines.any { Regex("""^android\.newDsl\s*=\s*false$""").matches(it) }
        )
        assertFalse(
            "gradle.properties must not set android.disallowKotlinSourceSets=false",
            activeLines.any { Regex("""^android\.disallowKotlinSourceSets\s*=\s*false$""").matches(it) }
        )

        val libsCatalog = resolveProjectFile("../gradle/libs.versions.toml").readText(Charsets.UTF_8)
        assertFalse(
            "gradle/libs.versions.toml must not retain dead kotlin-android plugin",
            libsCatalog.contains("kotlin-android")
        )
        val rootBuild = resolveProjectFile("../build.gradle.kts").readText(Charsets.UTF_8)
        assertFalse("Root build.gradle.kts must not apply kotlin.android", rootBuild.contains("kotlin.android"))
    }

    @Test
    fun ciWorkflow_compilesAndroidTestForBothFullAndFossFlavors() {
        val ciYml = resolveProjectFile("../.github/workflows/ci.yml").readText(Charsets.UTF_8)
        assertTrue(
            "CI must compile androidTest for full flavor",
            ciYml.contains(":app:compileFullDebugAndroidTestKotlin")
        )
        assertTrue(
            "CI must compile androidTest for foss flavor",
            ciYml.contains(":app:compileFossDebugAndroidTestKotlin")
        )
    }

    @Test
    fun verifyReleaseApkScript_rejectsMissingUsesSdkAndTargetSdkBelow36AndDisabledBack() {
        val scriptFile = resolveProjectFile("../scripts/verify_release_apk.py")
        val tempDir = Files.createTempDirectory("omni_manifest_gate_test").toFile()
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

            fun runVerifyManifest(xmlContent: String): Pair<Int, String> {
                val manifestFile = File(tempDir, "AndroidManifest.xml").apply { writeText(xmlContent, Charsets.UTF_8) }
                val proc = ProcessBuilder(
                    pythonExe,
                    runnerFile.absolutePath,
                    scriptFile.absolutePath,
                    manifestFile.absolutePath
                ).redirectErrorStream(true).start()
                val output = proc.inputStream.bufferedReader().readText()
                return proc.waitFor() to output
            }

            // 1. Valid Android 16 manifest passes
            val validXml = """
                <manifest xmlns:android="http://schemas.android.com/apk/res/android">
                    <uses-sdk android:minSdkVersion="28" android:targetSdkVersion="36" />
                    <application android:allowBackup="false" android:enableOnBackInvokedCallback="true">
                        <activity android:name=".MainActivity" />
                        <service android:name="androidx.work.impl.foreground.SystemForegroundService" android:foregroundServiceType="mediaProcessing|dataSync" />
                    </application>
                </manifest>
            """.trimIndent()
            val (okExit, okOut) = runVerifyManifest(validXml)
            assertTrue("Expected valid manifest to pass, got exit=$okExit out=$okOut", okExit == 0)

            // 2. Missing <uses-sdk> must fail (P0-1 regression guard)
            val missingUsesSdk = validXml.replace("""<uses-sdk android:minSdkVersion="28" android:targetSdkVersion="36" />""", "")
            val (missExit, missOut) = runVerifyManifest(missingUsesSdk)
            assertNotEquals("Missing <uses-sdk> must fail", 0, missExit)
            assertTrue("Expected uses-sdk error, got: $missOut", missOut.contains("uses-sdk"))

            // 3. targetSdkVersion="35" must fail
            val oldTarget = validXml.replace("""android:targetSdkVersion="36"""", """android:targetSdkVersion="35"""")
            val (oldExit, oldOut) = runVerifyManifest(oldTarget)
            assertNotEquals("targetSdkVersion=35 must fail", 0, oldExit)
            assertTrue("Expected targetSdkVersion error, got: $oldOut", oldOut.contains("targetSdkVersion"))

            // 4. Activity-level enableOnBackInvokedCallback="false" must fail
            val disabledBack = validXml.replace(
                """<activity android:name=".MainActivity" />""",
                """<activity android:name=".MainActivity" android:enableOnBackInvokedCallback="false" />"""
            )
            val (backExit, backOut) = runVerifyManifest(disabledBack)
            assertNotEquals("Activity-level disabled Predictive Back must fail", 0, backExit)
            assertTrue("Expected enableOnBackInvokedCallback error, got: $backOut", backOut.contains("enableOnBackInvokedCallback"))
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
