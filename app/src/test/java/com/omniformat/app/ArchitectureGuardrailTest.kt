package com.omniformat.app

import com.omniformat.app.domain.model.AppLanguage
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.ToolWorkspaceId
import com.omniformat.app.domain.model.spec
import com.omniformat.app.domain.routing.FormatRouter
import com.omniformat.app.ui.components.OmniAboutConfig
import com.omniformat.app.ui.components.OmniBrandIcons
import com.omniformat.app.ui.components.resolveNextWorkflowsForFormat
import com.omniformat.app.ui.theme.stringsForLanguage
import com.omniformat.app.ui.tools.icon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Zero-runtime-cost static architecture guardrails (replaces risky big-file refactoring).
 * Enforces privacy invariants, 5-language completeness, format/tool routing integrity,
 * and iconography consistency on every JVM test run.
 */
class ArchitectureGuardrailTest {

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
    fun guardrail1_manifestStripsInternetPermissionCompletely() {
        val manifest = resolveProjectFile("src/main/AndroidManifest.xml").readText(Charsets.UTF_8)
        // Must explicitly strip transitive INTERNET permission (e.g. from ML Kit)
        assertTrue(
            "AndroidManifest.xml must explicitly remove android.permission.INTERNET with tools:node=\"remove\"",
            Regex("""<uses-permission[^>]*android\.permission\.INTERNET[^>]*tools:node="remove"""").containsMatchIn(manifest)
        )
        // Must NOT declare any active INTERNET permission without tools:node="remove"
        val internetDeclarations = Regex("""<uses-permission[^>]*android\.permission\.INTERNET[^>]*>""")
            .findAll(manifest)
            .map { it.value }
            .toList()
        assertEquals("Expected exactly one INTERNET declaration (the removal directive)", 1, internetDeclarations.size)
        assertTrue(internetDeclarations.single().contains("tools:node=\"remove\""))
        assertTrue("allowBackup must remain false for offline privacy", manifest.contains("android:allowBackup=\"false\""))
    }

    @Test
    fun guardrail2_allFiveLanguagesHaveZeroBlankStringFields() {
        for (lang in AppLanguage.entries) {
            val root = stringsForLanguage(lang)
            val containers = listOf(
                "OmniStrings" to root,
                "MediaToolExtraStrings" to root.mediaExtras,
                "OcrToolStrings" to root.ocr,
                "WorkflowExtraStrings" to root.workflowExtras,
                "UiCraftStrings" to root.uiCraft,
                "Track1ToolkitStrings" to root.track1,
                "Track2FlowStrings" to root.track2,
                "RouteBDocSuiteStrings" to root.routeB,
                "RouteCPrivacyStrings" to root.routeC,
                "V110FeatureStrings" to root.v110,
                "V120FeatureStrings" to root.v120
            )
            for ((groupName, obj) in containers) {
                var checkedFields = 0
                for (field in obj.javaClass.declaredFields) {
                    if (field.type == String::class.java) {
                        field.isAccessible = true
                        val value = field.get(obj) as? String
                        assertFalse(
                            "Blank string in $lang / $groupName.${field.name}",
                            value.isNullOrBlank()
                        )
                        checkedFields++
                    }
                }
                assertTrue("Expected String fields in $groupName", checkedFields > 0)
            }
        }
    }

    @Test
    fun guardrail3_allFormatsToolsAndContinueHandoffsStayConsistent() {
        // 1. Format catalog integrity (93 formats)
        assertTrue("Format count should be >= 93", FileFormat.entries.size >= 93)
        for (fmt in FileFormat.entries) {
            assertTrue("Format ${fmt.name} label blank", fmt.label.isNotBlank())
            assertTrue("Format ${fmt.name} extension blank", fmt.extension.isNotBlank())
            assertTrue(
                "Format ${fmt.name} must have at least one valid conversion target or archive capability",
                FormatRouter.targetsFor(fmt).isNotEmpty() || fmt.category == com.omniformat.app.domain.model.MediaCategory.ARCHIVE
            )
        }

        // 2. Every ToolWorkspaceId maps to a unique handcrafted OmniBrandIcons vector
        val workspaceNames = ToolWorkspaceId.entries.map { it.icon().name }
        assertEquals(ToolWorkspaceId.entries.size, workspaceNames.toSet().size)
        workspaceNames.forEach { name ->
            assertTrue("Workspace icon '$name' must be a custom OmniBrandIcons vector", name.startsWith("Omni"))
        }

        // 3. A1 Continue-Processing next-workflow recommendations are unique & format-compatible
        for (fmt in FileFormat.entries) {
            val recommended = resolveNextWorkflowsForFormat(fmt)
            assertEquals("Duplicate handoff workflow for ${fmt.name}", recommended.size, recommended.toSet().size)
            recommended.forEach { toolId ->
                val spec = toolId.spec()
                assertTrue(
                    "Recommended workflow $toolId must accept format $fmt",
                    spec.accepts(fmt)
                )
            }
        }
        // Key everyday formats must offer curated specialized follow-up workflows
        assertTrue(resolveNextWorkflowsForFormat(FileFormat.PDF).contains(ToolWorkspaceId.WORKFLOW_PDF_WATERMARK))
        assertTrue(resolveNextWorkflowsForFormat(FileFormat.JPG).contains(ToolWorkspaceId.WORKFLOW_PRIVACY_REDACT))
        assertTrue(resolveNextWorkflowsForFormat(FileFormat.MP4).contains(ToolWorkspaceId.WORKFLOW_MEDIA_TRIM))
        assertTrue(resolveNextWorkflowsForFormat(FileFormat.MP3).contains(ToolWorkspaceId.WORKFLOW_MEDIA_TRIM))
        assertTrue(resolveNextWorkflowsForFormat(FileFormat.ZIP).contains(ToolWorkspaceId.WORKFLOW_EXTRACT_ARCHIVE))
        assertTrue(OmniBrandIcons.MultiFileStack.root.size > 0)
    }

    @Test
    fun guardrail4_noRegressedLegacyMaterialWorkflowIconsInWorkspace() {
        val workspaceSrc = resolveProjectFile("src/main/java/com/omniformat/app/ui/tools/ToolWorkspaceScreen.kt")
            .readText(Charsets.UTF_8)
        val forbiddenImports = listOf(
            "Icons.Rounded.GifBox",
            "Icons.Rounded.MusicNote",
            "Icons.Rounded.BurstMode",
            "Icons.Rounded.JoinFull",
            "Icons.Rounded.PictureAsPdf",
            "Icons.Rounded.BlurOn",
            "Icons.Rounded.AutoFixHigh"
        )
        forbiddenImports.forEach { symbol ->
            assertFalse(
                "Regressed legacy Material icon '$symbol' detected in ToolWorkspaceScreen.kt; use OmniBrandIcons instead",
                workspaceSrc.contains(symbol)
            )
        }
        // Status bar & adaptive monochrome icons must use the V8 emblem (not the legacy SwapHoriz arrow)
        val statIcon = resolveProjectFile("src/main/res/drawable/ic_stat_omniformat.xml").readText(Charsets.UTF_8)
        assertTrue("ic_stat_omniformat.xml must use the V8 emblem", statIcon.contains("V8 Double-Layer Wave Diamond"))
        assertFalse("Legacy SwapHoriz path must not remain in ic_stat_omniformat.xml", statIcon.contains("M6.99,11L3,15"))
        val adaptiveIcon = resolveProjectFile("src/main/res/mipmap-anydpi-v26/ic_launcher.xml").readText(Charsets.UTF_8)
        assertTrue("ic_launcher.xml must declare <monochrome> themed layer", adaptiveIcon.contains("ic_launcher_monochrome"))
    }

    @Test
    fun guardrail5_openSourceDistributionHygiene() {
        val gradle = resolveProjectFile("build.gradle.kts").readText(Charsets.UTF_8)
        assertTrue(
            "build.gradle.kts must disable APK dependenciesInfo block for clean open-source distribution",
            gradle.contains("includeInApk = false") && gradle.contains("includeInBundle = false")
        )
        assertTrue(
            "OmniAboutConfig.GITHUB_REPO_URL must be a valid HTTPS URL",
            OmniAboutConfig.GITHUB_REPO_URL.startsWith("https://github.com/")
        )
        assertTrue(
            "OmniAboutConfig.GITHUB_RELEASES_URL must point to GitHub latest release",
            OmniAboutConfig.GITHUB_RELEASES_URL == "${OmniAboutConfig.GITHUB_REPO_URL}/releases/latest"
        )
        assertTrue(OmniAboutConfig.isSafeExternalHttpsUrl(OmniAboutConfig.GITHUB_REPO_URL))
        assertTrue(OmniAboutConfig.isSafeExternalHttpsUrl(OmniAboutConfig.GITHUB_RELEASES_URL))
        assertFalse(OmniAboutConfig.isSafeExternalHttpsUrl("http://example.com"))
        assertFalse(OmniAboutConfig.isSafeExternalHttpsUrl("javascript:alert(1)"))
        assertFalse(OmniAboutConfig.isSafeExternalHttpsUrl("file:///etc/passwd"))
        assertFalse(OmniAboutConfig.isSafeExternalHttpsUrl("https://github.com/a b"))
        assertTrue("OmniBrandIcons.ReleaseUpdate must be non-empty", OmniBrandIcons.ReleaseUpdate.root.size > 0)
    }

    @Test
    fun guardrail6_versionCodeFollowsSemVerEncodingAndMatchesFastlaneChangelogs() {
        val gradle = resolveProjectFile("build.gradle.kts").readText(Charsets.UTF_8)
        val versionNameMatch = Regex("""\bversionName\s*=\s*"(\d+)\.(\d+)\.(\d+)"""")
            .find(gradle)
            ?: error("versionName must follow SemVer MAJOR.MINOR.PATCH in app/build.gradle.kts")
        val versionCodeMatch = Regex("""\bversionCode\s*=\s*(\d+)\b""")
            .find(gradle)
            ?: error("versionCode must be declared in app/build.gradle.kts")

        val major = versionNameMatch.groupValues[1].toInt()
        val minor = versionNameMatch.groupValues[2].toInt()
        val patch = versionNameMatch.groupValues[3].toInt()
        val versionName = "$major.$minor.$patch"
        val versionCode = versionCodeMatch.groupValues[1].toInt()

        assertTrue("major version must be >= 1", major >= 1)
        assertTrue("minor version must be in 0..99", minor in 0..99)
        assertTrue("patch version must be in 0..99", patch in 0..99)
        assertEquals(
            "versionCode must equal MAJOR * 10000 + MINOR * 100 + PATCH",
            major * 10_000 + minor * 100 + patch,
            versionCode
        )

        for (locale in listOf("en-US", "zh-CN")) {
            val changelogFile = resolveProjectFile("../fastlane/metadata/android/$locale/changelogs/$versionCode.txt")
            assertTrue("Missing fastlane changelog for $locale/$versionCode.txt", changelogFile.isFile)
            val content = changelogFile.readText(Charsets.UTF_8).trim()
            assertTrue("Fastlane changelog $locale/$versionCode.txt must be non-blank", content.isNotBlank())
            assertTrue(
                "Fastlane changelog $locale/$versionCode.txt exceeds 500 chars (${content.length})",
                content.length <= 500
            )
        }

        val rootChangelog = resolveProjectFile("../CHANGELOG.md").readText(Charsets.UTF_8)
        assertTrue("CHANGELOG.md must keep ## [Unreleased] section", rootChangelog.contains("## [Unreleased]"))
        assertTrue("CHANGELOG.md must document current version ## [$versionName]", rootChangelog.contains("## [$versionName]"))
    }
}
