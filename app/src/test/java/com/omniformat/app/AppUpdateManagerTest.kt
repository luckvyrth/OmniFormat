package com.omniformat.app

import com.omniformat.app.data.update.AppUpdateManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateManagerTest {

    private val sampleHashA = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
    private val sampleHashB = "fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210"

    @Test
    fun parseSemVer_parsesValidVersionsAndRejectsMalformedInputs() {
        assertEquals(AppUpdateManager.SemVer(1, 3, 0), AppUpdateManager.parseSemVer("1.3.0"))
        assertEquals(AppUpdateManager.SemVer(1, 3, 0), AppUpdateManager.parseSemVer("v1.3.0"))
        assertEquals(AppUpdateManager.SemVer(2, 10, 4), AppUpdateManager.parseSemVer("V2.10.4"))
        assertEquals(AppUpdateManager.SemVer(1, 4, 2), AppUpdateManager.parseSemVer("  v1.4.2  "))

        assertNull(AppUpdateManager.parseSemVer(""))
        assertNull(AppUpdateManager.parseSemVer("1.3"))
        assertNull(AppUpdateManager.parseSemVer("1.3.0-beta.1"))
        assertNull(AppUpdateManager.parseSemVer("v1.2.3.4"))
        assertNull(AppUpdateManager.parseSemVer("v-1.0.0"))
        assertNull(AppUpdateManager.parseSemVer("invalid"))
        assertNull(AppUpdateManager.parseSemVer("9999999999999.0.0"))
    }

    @Test
    fun isNewerVersion_comparesNumericSegmentsProperly() {
        assertTrue(AppUpdateManager.isNewerVersion("1.3.0", "v1.3.1"))
        assertTrue(AppUpdateManager.isNewerVersion("v1.3.9", "1.4.0"))
        assertTrue(AppUpdateManager.isNewerVersion("1.9.0", "v1.10.0"))
        assertTrue(AppUpdateManager.isNewerVersion("1.99.99", "2.0.0"))

        assertFalse(AppUpdateManager.isNewerVersion("1.3.0", "1.3.0"))
        assertFalse(AppUpdateManager.isNewerVersion("v1.3.0", "1.3.0"))
        assertFalse(AppUpdateManager.isNewerVersion("1.4.0", "v1.3.9"))
        assertFalse(AppUpdateManager.isNewerVersion("1.3.0", "v1.4.0-rc1"))
        assertFalse(AppUpdateManager.isNewerVersion("bad", "1.4.0"))
    }

    @Test
    fun isAllowedUpdateUrl_allowsOfficialHttpsAndBlocksBypassAttempts() {
        assertTrue(AppUpdateManager.isAllowedUpdateUrl(AppUpdateManager.LATEST_RELEASE_API_URL))
        assertTrue(
            AppUpdateManager.isAllowedUpdateUrl(
                "https://github.com/luckvyrth/OmniFormat/releases/download/v1.3.1/OmniFormat-v1.3.1-arm64-v8a-release.apk"
            )
        )
        assertTrue(
            AppUpdateManager.isAllowedUpdateUrl(
                "https://objects.githubusercontent.com/github-production-release-asset-2e65be/12345?sp=r&sv=2024"
            )
        )
        assertTrue(
            AppUpdateManager.isAllowedUpdateUrl(
                "https://release-assets.githubusercontent.com/github-production-release-asset/12345"
            )
        )
        assertTrue(
            AppUpdateManager.isAllowedUpdateUrl(
                "https://api.github.com:443/repos/luckvyrth/OmniFormat/releases/latest"
            )
        )

        // Downgrade schemes & unexpected schemes
        assertFalse(
            AppUpdateManager.isAllowedUpdateUrl(
                "http://api.github.com/repos/luckvyrth/OmniFormat/releases/latest"
            )
        )
        assertFalse(AppUpdateManager.isAllowedUpdateUrl("javascript:alert(1)"))
        assertFalse(AppUpdateManager.isAllowedUpdateUrl("file:///sdcard/update.apk"))

        // Spoofed domains & subdomains
        assertFalse(
            AppUpdateManager.isAllowedUpdateUrl(
                "https://api.github.com.evil.com/repos/luckvyrth/OmniFormat/releases/latest"
            )
        )
        assertFalse(
            AppUpdateManager.isAllowedUpdateUrl(
                "https://evil-github.com/luckvyrth/OmniFormat/releases/latest"
            )
        )
        assertFalse(
            AppUpdateManager.isAllowedUpdateUrl(
                "https://sub.github.com/luckvyrth/OmniFormat/releases/latest"
            )
        )

        // Wrong repository paths & traversal
        assertFalse(
            AppUpdateManager.isAllowedUpdateUrl(
                "https://api.github.com/repos/attacker/OmniFormat/releases/latest"
            )
        )
        assertFalse(
            AppUpdateManager.isAllowedUpdateUrl(
                "https://github.com/luckvyrth/OtherRepo/releases/download/v1.0.0/app.apk"
            )
        )
        assertFalse(
            AppUpdateManager.isAllowedUpdateUrl(
                "https://github.com/luckvyrth/OmniFormat/../../attacker/OmniFormat/releases/latest"
            )
        )
        assertFalse(
            AppUpdateManager.isAllowedUpdateUrl(
                "https://github.com/luckvyrth/OmniFormat/%2e%2e/other/repo"
            )
        )

        // Userinfo, non-443 ports, whitespace, backslash
        assertFalse(
            AppUpdateManager.isAllowedUpdateUrl(
                "https://api.github.com@evil.com/repos/luckvyrth/OmniFormat/releases/latest"
            )
        )
        assertFalse(
            AppUpdateManager.isAllowedUpdateUrl(
                "https://user:pass@github.com/luckvyrth/OmniFormat/releases/latest"
            )
        )
        assertFalse(
            AppUpdateManager.isAllowedUpdateUrl(
                "https://api.github.com:8443/repos/luckvyrth/OmniFormat/releases/latest"
            )
        )
        assertFalse(
            AppUpdateManager.isAllowedUpdateUrl(
                "https://github.com/luckvyrth/OmniFormat/releases/latest "
            )
        )
        assertFalse(
            AppUpdateManager.isAllowedUpdateUrl(
                "https://github.com/luckvyrth/OmniFormat/releases/download/v1/my apk.apk"
            )
        )
        assertFalse(
            AppUpdateManager.isAllowedUpdateUrl(
                "https://github.com\\@evil.com/luckvyrth/OmniFormat/releases/latest"
            )
        )
        assertFalse(AppUpdateManager.isAllowedUpdateUrl(""))
    }

    @Test
    fun parseReleaseJson_matchesAbiFallsBackToUniversalAndExtractsDigestAndSumsUrl() {
        val fullJson = """
            {
              "tag_name": "v1.4.0",
              "draft": false,
              "prerelease": false,
              "html_url": "https://github.com/luckvyrth/OmniFormat/releases/tag/v1.4.0",
              "body": "Fix \u4E2D\u6587 notes\n- Faster OCR",
              "assets": [
                {
                  "name": "OmniFormat-v1.4.0-arm64-v8a-release.apk",
                  "size": 45678901,
                  "digest": "sha256:${sampleHashA.uppercase()}",
                  "browser_download_url": "https://github.com/luckvyrth/OmniFormat/releases/download/v1.4.0/OmniFormat-v1.4.0-arm64-v8a-release.apk"
                },
                {
                  "name": "OmniFormat-v1.4.0-x86_64-release.apk",
                  "size": 46000000,
                  "browser_download_url": "https://github.com/luckvyrth/OmniFormat/releases/download/v1.4.0/OmniFormat-v1.4.0-x86_64-release.apk"
                },
                {
                  "name": "OmniFormat-v1.4.0-universal-release.apk",
                  "size": 78000000,
                  "digest": "sha256:$sampleHashB",
                  "browser_download_url": "https://github.com/luckvyrth/OmniFormat/releases/download/v1.4.0/OmniFormat-v1.4.0-universal-release.apk"
                },
                {
                  "name": "SHA256SUMS.txt",
                  "size": 512,
                  "browser_download_url": "https://github.com/luckvyrth/OmniFormat/releases/download/v1.4.0/SHA256SUMS.txt"
                }
              ]
            }
        """.trimIndent()

        // Prefers arm64-v8a over x86_64 and skips unsupported 32-bit ABI
        val arm64 = AppUpdateManager.parseReleaseJson(fullJson, listOf("armeabi-v7a", "arm64-v8a", "x86_64"))
        assertNotNull(arm64)
        assertEquals("v1.4.0", arm64!!.tagName)
        assertEquals("1.4.0", arm64.versionName)
        assertEquals("Fix 中文 notes\n- Faster OCR", arm64.releaseNotes)
        assertEquals("arm64-v8a", arm64.matchedAbi)
        assertEquals("OmniFormat-v1.4.0-arm64-v8a-release.apk", arm64.apkAssetName)
        assertEquals(45678901L, arm64.apkSizeBytes)
        assertEquals(sampleHashA, arm64.expectedSha256)
        assertEquals(
            "https://github.com/luckvyrth/OmniFormat/releases/download/v1.4.0/SHA256SUMS.txt",
            arm64.sha256SumsUrl
        )

        // x86_64 without digest still surfaces sha256SumsUrl for fallback verification
        val x8664 = AppUpdateManager.parseReleaseJson(fullJson, listOf("x86_64"))
        assertNotNull(x8664)
        assertEquals("x86_64", x8664!!.matchedAbi)
        assertNull(x8664.expectedSha256)
        assertNotNull(x8664.sha256SumsUrl)

        // Universal fallback when only universal asset is present
        val universalOnlyJson = """
            {
              "tag_name": "v1.4.1",
              "draft": false,
              "prerelease": false,
              "assets": [
                {
                  "name": "OmniFormat-v1.4.1-universal-release.apk",
                  "size": 70000000,
                  "digest": "sha256:$sampleHashB",
                  "browser_download_url": "https://github.com/luckvyrth/OmniFormat/releases/download/v1.4.1/OmniFormat-v1.4.1-universal-release.apk"
                }
              ]
            }
        """.trimIndent()
        val universal = AppUpdateManager.parseReleaseJson(universalOnlyJson, listOf("arm64-v8a"))
        assertNotNull(universal)
        assertEquals("universal", universal!!.matchedAbi)
        assertEquals("1.4.1", universal.versionName)
        assertEquals(sampleHashB, universal.expectedSha256)
    }

    @Test
    fun parseReleaseJson_rejectsDraftPrereleaseUntrustedUrlsAndInvalidJson() {
        val draftJson = """
            {
              "tag_name": "v1.5.0",
              "draft": true,
              "prerelease": false,
              "assets": [
                {
                  "name": "OmniFormat-v1.5.0-universal-release.apk",
                  "size": 1000,
                  "browser_download_url": "https://github.com/luckvyrth/OmniFormat/releases/download/v1.5.0/OmniFormat-v1.5.0-universal-release.apk"
                }
              ]
            }
        """.trimIndent()
        assertNull(AppUpdateManager.parseReleaseJson(draftJson, listOf("arm64-v8a")))

        val prereleaseJson = draftJson.replace("\"draft\": true", "\"draft\": false")
            .replace("\"prerelease\": false", "\"prerelease\": true")
        assertNull(AppUpdateManager.parseReleaseJson(prereleaseJson, listOf("arm64-v8a")))

        val evilUrlJson = """
            {
              "tag_name": "v1.5.0",
              "draft": false,
              "prerelease": false,
              "assets": [
                {
                  "name": "OmniFormat-v1.5.0-arm64-v8a-release.apk",
                  "size": 1000,
                  "browser_download_url": "https://evil.example.com/OmniFormat-v1.5.0-arm64-v8a-release.apk"
                }
              ]
            }
        """.trimIndent()
        assertNull(AppUpdateManager.parseReleaseJson(evilUrlJson, listOf("arm64-v8a")))

        val evilHtmlUrlJson = """
            {
              "tag_name": "v1.5.0",
              "draft": false,
              "prerelease": false,
              "html_url": "http://evil.example.com/release",
              "assets": [
                {
                  "name": "OmniFormat-v1.5.0-universal-release.apk",
                  "size": 1000,
                  "browser_download_url": "https://github.com/luckvyrth/OmniFormat/releases/download/v1.5.0/OmniFormat-v1.5.0-universal-release.apk"
                }
              ]
            }
        """.trimIndent()
        assertNull(AppUpdateManager.parseReleaseJson(evilHtmlUrlJson, listOf("arm64-v8a")))

        val oversizedJson = """
            {
              "tag_name": "v1.5.0",
              "draft": false,
              "prerelease": false,
              "assets": [
                {
                  "name": "OmniFormat-v1.5.0-universal-release.apk",
                  "size": ${AppUpdateManager.MAX_UPDATE_APK_BYTES + 1L},
                  "browser_download_url": "https://github.com/luckvyrth/OmniFormat/releases/download/v1.5.0/OmniFormat-v1.5.0-universal-release.apk"
                }
              ]
            }
        """.trimIndent()
        assertNull(AppUpdateManager.parseReleaseJson(oversizedJson, listOf("arm64-v8a")))

        val noCompatibleAbiJson = """
            {
              "tag_name": "v1.5.0",
              "draft": false,
              "prerelease": false,
              "assets": [
                {
                  "name": "OmniFormat-v1.5.0-armeabi-v7a-release.apk",
                  "size": 1000,
                  "browser_download_url": "https://github.com/luckvyrth/OmniFormat/releases/download/v1.5.0/OmniFormat-v1.5.0-armeabi-v7a-release.apk"
                }
              ]
            }
        """.trimIndent()
        assertNull(AppUpdateManager.parseReleaseJson(noCompatibleAbiJson, listOf("arm64-v8a")))

        assertNull(AppUpdateManager.parseReleaseJson("{not valid json", listOf("arm64-v8a")))
        assertNull(AppUpdateManager.parseReleaseJson("[]", listOf("arm64-v8a")))
        assertNull(AppUpdateManager.parseReleaseJson("{\"a\":1} trailing", listOf("arm64-v8a")))
        assertNull(
            AppUpdateManager.parseReleaseJson("[".repeat(40) + "]".repeat(40), listOf("arm64-v8a"))
        )
    }

    @Test
    fun parseReleaseJson_dropsDisallowedSha256SumsUrl() {
        val json = """
            {
              "tag_name": "v1.4.2",
              "draft": false,
              "prerelease": false,
              "assets": [
                {
                  "name": "OmniFormat-v1.4.2-arm64-v8a-release.apk",
                  "size": 12345,
                  "digest": "md5:notasha256",
                  "browser_download_url": "https://github.com/luckvyrth/OmniFormat/releases/download/v1.4.2/OmniFormat-v1.4.2-arm64-v8a-release.apk"
                },
                {
                  "name": "SHA256SUMS.txt",
                  "size": 128,
                  "browser_download_url": "https://evil.example.com/SHA256SUMS.txt"
                }
              ]
            }
        """.trimIndent()

        val release = AppUpdateManager.parseReleaseJson(json, listOf("arm64-v8a"))
        assertNotNull(release)
        assertNull(release!!.expectedSha256)
        assertNull(release.sha256SumsUrl)
    }

    @Test
    fun parseSha256Sums_parsesStandardAndBinaryLinesAndRejectsInvalidEntries() {
        val content = """
            # Release checksums
            ${sampleHashA.uppercase()}  OmniFormat-v1.4.0-arm64-v8a-release.apk
            $sampleHashB *./OmniFormat-v1.4.0-universal-release.apk
            zzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzz  OmniFormat-v1.4.0-badhex-release.apk
            ${sampleHashA.dropLast(1)}  OmniFormat-v1.4.0-short-release.apk
        """.trimIndent()

        assertEquals(
            sampleHashA,
            AppUpdateManager.parseSha256Sums(content, "OmniFormat-v1.4.0-arm64-v8a-release.apk")
        )
        assertEquals(
            sampleHashB,
            AppUpdateManager.parseSha256Sums(content, "OmniFormat-v1.4.0-universal-release.apk")
        )
        assertNull(AppUpdateManager.parseSha256Sums(content, "OmniFormat-v1.4.0-badhex-release.apk"))
        assertNull(AppUpdateManager.parseSha256Sums(content, "OmniFormat-v1.4.0-short-release.apk"))
        assertNull(AppUpdateManager.parseSha256Sums(content, "OmniFormat-v1.4.0-missing-release.apk"))
        assertNull(AppUpdateManager.parseSha256Sums("", "OmniFormat-v1.4.0-arm64-v8a-release.apk"))
    }
}
