package com.omniformat.app

import androidx.compose.ui.unit.dp
import com.omniformat.app.data.update.AppUpdateManager
import com.omniformat.app.domain.model.AppDistribution
import com.omniformat.app.domain.model.AppLanguage
import com.omniformat.app.domain.model.ConversionError
import com.omniformat.app.ui.home.OmniBackStack
import com.omniformat.app.ui.home.OmniRoute
import com.omniformat.app.ui.home.resolveSnackbarBottomPadding
import com.omniformat.app.ui.theme.ConversionErrorFormatter
import com.omniformat.app.ui.theme.stringsForLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Stage 4 guardrails covering updater signing-certificate matching, FOSS feature-unavailable
 * localization across all 5 locales, flavor source isolation, manifest stripping,
 * `OmniRoute.Licenses` navigation stack, and Squircle-only license screen hygiene.
 */
class V140Stage4FlavorAndSecurityTest {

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
    fun appUpdateManager_hasMatchingSigningCertificate_enforcesExactNormalizedMatch() {
        val certA = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
        val certB = "fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210"

        assertTrue(AppUpdateManager.hasMatchingSigningCertificate(setOf(certA), setOf(certA)))
        assertTrue(
            AppUpdateManager.hasMatchingSigningCertificate(
                setOf("sha256:${certA.uppercase()}"),
                setOf(certA)
            )
        )
        assertTrue(
            AppUpdateManager.hasMatchingSigningCertificate(
                setOf(certB, certA),
                setOf(certA)
            )
        )

        assertFalse(AppUpdateManager.hasMatchingSigningCertificate(setOf(certA), setOf(certB)))
        assertFalse(AppUpdateManager.hasMatchingSigningCertificate(emptySet(), setOf(certA)))
        assertFalse(AppUpdateManager.hasMatchingSigningCertificate(setOf(certA), emptySet()))
        assertFalse(AppUpdateManager.hasMatchingSigningCertificate(setOf("not-hex"), setOf("not-hex")))
        assertFalse(AppUpdateManager.hasMatchingSigningCertificate(setOf("1234"), setOf("1234")))

        // Multi-signer mode requires exact set equality (rejects partial subset / rogue extra signer)
        assertTrue(
            AppUpdateManager.hasMatchingSigningCertificate(
                setOf(certA, certB),
                setOf(certB, certA),
                requireExactSetMatch = true
            )
        )
        assertFalse(
            AppUpdateManager.hasMatchingSigningCertificate(
                setOf(certA, certB),
                setOf(certA),
                requireExactSetMatch = true
            )
        )
    }

    @Test
    fun appUpdateManager_parseReleaseJson_picksMatchingFlavorEvenWhenFossListedFirst() {
        val json = """
            {
              "tag_name": "v9.9.9",
              "html_url": "https://github.com/luckvyrth/OmniFormat/releases/tag/v9.9.9",
              "assets": [
                {
                  "name": "app-foss-arm64-v8a-release.apk",
                  "browser_download_url": "https://github.com/luckvyrth/OmniFormat/releases/download/v9.9.9/app-foss-arm64-v8a-release.apk",
                  "size": 44000000
                },
                {
                  "name": "app-full-arm64-v8a-release.apk",
                  "browser_download_url": "https://github.com/luckvyrth/OmniFormat/releases/download/v9.9.9/app-full-arm64-v8a-release.apk",
                  "size": 59000000
                },
                {
                  "name": "SHA256SUMS.txt",
                  "browser_download_url": "https://github.com/luckvyrth/OmniFormat/releases/download/v9.9.9/SHA256SUMS.txt",
                  "size": 512
                }
              ]
            }
        """.trimIndent()
        val release = AppUpdateManager.parseReleaseJson(json, supportedAbis = listOf("arm64-v8a"))
        val expectedPrefix = if (AppDistribution.isFossFlavor) "app-foss-" else "app-full-"
        assertTrue(
            "Expected asset starting with $expectedPrefix, got ${release?.apkAssetName}",
            release?.apkAssetName?.startsWith(expectedPrefix) == true
        )
    }

    @Test
    fun featureUnavailableInFoss_formatsAcrossAllFiveLanguagesWithoutChineseLeakage() {
        val error = ConversionError.FeatureUnavailableInFoss("OCR")
        val simplifiedOnlyChars = listOf("仅", "纯", "净", "专", "组件", "依赖", "项")
        val hanRegex = Regex("[\\u4e00-\\u9fff\\u3400-\\u4dbf]")
        val jaKanaRegex = Regex("[\\u3040-\\u30ff]")

        val results = AppLanguage.entries.associateWith { lang ->
            val msg = ConversionErrorFormatter.format(error, lang)
            assertTrue("Blank message for $lang", msg.isNotBlank())
            assertTrue("Expected 'OCR' in message for $lang: $msg", msg.contains("OCR"))
            msg
        }

        // Verify distinct localized output across all 5 locales.
        assertEquals(5, results.values.toSet().size)

        // Non-ZH_CN locales must not leak Simplified-only phrasing.
        for (lang in listOf(AppLanguage.ZH_TW, AppLanguage.EN, AppLanguage.KO, AppLanguage.JA)) {
            val msg = results.getValue(lang)
            for (token in simplifiedOnlyChars) {
                assertFalse("Leaked Simplified token '$token' in $lang: $msg", msg.contains(token))
            }
        }
        assertFalse("EN must not contain Han characters", hanRegex.containsMatchIn(results.getValue(AppLanguage.EN)))
        assertFalse("KO must not contain Han characters", hanRegex.containsMatchIn(results.getValue(AppLanguage.KO)))
        assertTrue("JA must contain Japanese kana", jaKanaRegex.containsMatchIn(results.getValue(AppLanguage.JA)))

        // Simplified Chinese feature names must also be sanitized outside ZH_CN.
        val chineseNameError = ConversionError.FeatureUnavailableInFoss("离线识别")
        assertFalse(
            "EN must sanitize Simplified Chinese featureName",
            hanRegex.containsMatchIn(ConversionErrorFormatter.format(chineseNameError, AppLanguage.EN))
        )
        assertFalse(
            "KO must sanitize Simplified Chinese featureName",
            hanRegex.containsMatchIn(ConversionErrorFormatter.format(chineseNameError, AppLanguage.KO))
        )
    }

    @Test
    fun mainJavaSources_containZeroMlkitOrJunrarReferences() {
        val javaRoot = resolveProjectFile("src/main/java")
        val ktFiles = javaRoot.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
        assertTrue("Expected Kotlin source files under src/main/java", ktFiles.isNotEmpty())

        val violations = mutableListOf<String>()
        for (file in ktFiles) {
            val content = file.readText(Charsets.UTF_8)
            val rel = file.relativeTo(javaRoot).invariantSeparatorsPath
            if (content.contains("com.google.mlkit")) {
                violations += "$rel references com.google.mlkit"
            }
            if (content.contains("com.github.junrar")) {
                violations += "$rel references com.github.junrar"
            }
        }

        assertTrue(
            "Proprietary SDK references must not exist in app/src/main/java:\n${violations.joinToString("\n")}",
            violations.isEmpty()
        )
    }

    @Test
    fun fossManifest_explicitlyRemovesInternetAndInstallPermissions() {
        val fossManifest = resolveProjectFile("src/foss/AndroidManifest.xml").readText(Charsets.UTF_8)
        for (perm in listOf("android.permission.INTERNET", "android.permission.REQUEST_INSTALL_PACKAGES")) {
            val regex = Regex("""<uses-permission\b[^>]*${Regex.escape(perm)}[^>]*tools:node="remove"[^>]*>""")
            assertTrue(
                "src/foss/AndroidManifest.xml must remove $perm via tools:node=\"remove\"",
                regex.containsMatchIn(fossManifest)
            )
        }
    }

    @Test
    fun licensesRoute_pushesPopsAndResolvesSnackbarPadding() {
        val pushedAbout = OmniBackStack.push(emptyList(), OmniRoute.About)
        val pushedLicenses = OmniBackStack.push(pushedAbout, OmniRoute.Licenses)
        assertEquals(listOf(OmniRoute.About, OmniRoute.Licenses), pushedLicenses)
        // Re-pushing top route is idempotent.
        assertEquals(pushedLicenses, OmniBackStack.push(pushedLicenses, OmniRoute.Licenses))
        // Popping returns cleanly to About, then empty stack.
        assertEquals(listOf(OmniRoute.About), OmniBackStack.pop(pushedLicenses))
        assertEquals(emptyList<OmniRoute>(), OmniBackStack.pop(OmniBackStack.pop(pushedLicenses)))
        assertEquals(24.dp, resolveSnackbarBottomPadding(OmniRoute.Licenses, isExpandedTablet = false, isToolVisibleOnTablet = false))
    }

    @Test
    fun openSourceLicensesScreen_andNewStrings_followDesignGuardrails() {
        val screenSrc = resolveProjectFile("src/main/java/com/omniformat/app/ui/components/OpenSourceLicensesScreen.kt")
            .readText(Charsets.UTF_8)
        assertFalse(
            "OpenSourceLicensesScreen must not use RoundedCornerShape(",
            screenSrc.contains("RoundedCornerShape(")
        )
        assertTrue("OpenSourceLicensesScreen must use OmniCard", screenSrc.contains("OmniCard"))
        assertTrue("OpenSourceLicensesScreen must use SquircleShape", screenSrc.contains("SquircleShape"))
        assertTrue("OpenSourceLicensesScreen must mark section headings with omniHeading()", screenSrc.contains("omniHeading()"))

        for (lang in AppLanguage.entries) {
            val v140 = stringsForLanguage(lang).v140
            assertTrue("aboutLicensesTitle blank in $lang", v140.aboutLicensesTitle.isNotBlank())
            assertTrue("aboutLicensesSubtitle blank in $lang", v140.aboutLicensesSubtitle.isNotBlank())
            assertTrue("editionFullLabel blank in $lang", v140.editionFullLabel.isNotBlank())
            assertTrue("editionFossLabel blank in $lang", v140.editionFossLabel.isNotBlank())
            assertTrue("privacyNoticeTitle blank in $lang", v140.privacyNoticeTitle.isNotBlank())
            assertTrue("privacyNoticeFossBody blank in $lang", v140.privacyNoticeFossBody.isNotBlank())
            assertTrue("privacyNoticeFullBody blank in $lang", v140.privacyNoticeFullBody.isNotBlank())
            assertTrue("openSourceLicensesHeader blank in $lang", v140.openSourceLicensesHeader.isNotBlank())
            assertTrue("fossFeatureUnavailableNotice blank in $lang", v140.fossFeatureUnavailableNotice.isNotBlank())
        }
    }
}
