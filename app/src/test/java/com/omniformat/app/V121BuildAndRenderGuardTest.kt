package com.omniformat.app

import com.omniformat.app.data.io.ImportBatchResult
import com.omniformat.app.data.io.MediaStoreOutputWriter
import com.omniformat.app.data.io.UriCacheRepository
import com.omniformat.app.ui.components.OmniLiquidGlassShader
import com.omniformat.app.ui.components.OpticalRenderEffectCache
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * Guardrail and behavioral unit tests for v1.2.1 build packaging, CI checks,
 * AGSL shader cleanup & RenderEffect caching, batch ZIP TTL pruning, and import
 * storage preflight checks.
 */
class V121BuildAndRenderGuardTest {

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
    fun buildGradle_bumpsVersionRemoves32BitAbiAndCleansDeadDependency() {
        val buildGradle = resolveProjectFile("build.gradle.kts").readText(Charsets.UTF_8)
        val libsCatalog = resolveProjectFile("../gradle/libs.versions.toml").readText(Charsets.UTF_8)

        val versionCode = Regex("""\bversionCode\s*=\s*(\d+)\b""").find(buildGradle)?.groupValues?.get(1)?.toInt()
            ?: error("versionCode missing in build.gradle.kts")
        val verMatch = Regex("""\bversionName\s*=\s*"(\d+)\.(\d+)\.(\d+)"""").find(buildGradle)
            ?: error("SemVer versionName missing in build.gradle.kts")
        val expectedCode = verMatch.groupValues[1].toInt() * 10_000 +
            verMatch.groupValues[2].toInt() * 100 +
            verMatch.groupValues[3].toInt()
        assertEquals("versionCode must match SemVer formula", expectedCode, versionCode)
        assertTrue("versionCode must be >= 10300", versionCode >= 10300)

        assertTrue(
            "splits.abi must include only arm64-v8a and x86_64",
            Regex("""include\(\s*"arm64-v8a"\s*,\s*"x86_64"\s*\)""").containsMatchIn(buildGradle)
        )
        assertTrue("isUniversalApk must stay true", buildGradle.contains("isUniversalApk = true"))

        val splitsBlock = buildGradle.substringAfter("splits {").substringBefore("val keystorePropsFile")
        assertFalse("splits.abi must not include armeabi-v7a", splitsBlock.contains("armeabi-v7a"))

        assertTrue(
            "packaging.jniLibs.excludes must exclude lib/x86/**",
            buildGradle.contains("""excludes += "lib/x86/**"""")
        )
        assertTrue(
            "packaging.jniLibs.excludes must exclude lib/armeabi-v7a/**",
            buildGradle.contains("""excludes += "lib/armeabi-v7a/**"""")
        )

        assertFalse("Dead dependency hilt.navigation.compose must be removed from app/build.gradle.kts",
            buildGradle.contains("hilt.navigation.compose") || buildGradle.contains("hilt-navigation-compose"))
        assertFalse("Dead dependency hilt-navigation-compose must be removed from libs.versions.toml",
            libsCatalog.contains("hilt-navigation-compose"))
    }

    @Test
    fun ciWorkflow_runsUnitTestsLintAssembleAndAbiVerification() {
        val ciYml = resolveProjectFile("../.github/workflows/ci.yml").readText(Charsets.UTF_8)
        val testIdx = ciYml.indexOf(":app:testFullDebugUnitTest")
        val lintIdx = ciYml.indexOf(":app:lintVitalFullRelease")
        val assembleIdx = ciYml.indexOf(":app:assembleFullDebug")

        assertTrue("CI must run :app:testFullDebugUnitTest and :app:testFossDebugUnitTest", testIdx >= 0 && ciYml.contains(":app:testFossDebugUnitTest"))
        assertTrue("CI must run :app:lintVitalFullRelease and :app:lintVitalFossRelease after tests", lintIdx > testIdx && ciYml.contains(":app:lintVitalFossRelease"))
        assertTrue("CI must run :app:assembleFullDebug and :app:assembleFossDebug after lint", assembleIdx > lintIdx && ciYml.contains(":app:assembleFossDebug"))
        assertTrue("CI must verify ABI .so integrity", ciYml.contains("libffmpegkit.so") && ciYml.contains("armeabi-v7a"))
    }

    @Test
    fun liquidGlassShader_removesDeadDispersionAndUsesRenderEffectCache() {
        val shaderSrc = resolveProjectFile("src/main/java/com/omniformat/app/ui/components/LiquidGlassShader.kt")
            .readText(Charsets.UTF_8)

        assertFalse("AGSL_SOURCE must not contain uDispersionPx", OmniLiquidGlassShader.AGSL_SOURCE.contains("uDispersionPx"))
        assertFalse("LiquidGlassShader.kt must not contain uDispersionPx", shaderSrc.contains("uDispersionPx"))
        assertFalse("createOpticalRenderEffect must not accept dispersionPx", shaderSrc.contains("dispersionPx"))
        assertTrue(
            "OpticalLiquidGlassBackdrop must keep default dispersionScale parameter for caller compatibility",
            shaderSrc.contains("dispersionScale: Float = 1.0f")
        )
        assertTrue(
            "OpticalLiquidGlassBackdrop must remember RenderEffect cache",
            shaderSrc.contains("remember(runtimeShader)") && shaderSrc.contains("OpticalRenderEffectCache")
        )
        assertFalse(
            "LiquidGlassShader.kt must eliminate OpticalRenderEffectCacheKey allocations",
            shaderSrc.contains("OpticalRenderEffectCacheKey")
        )
        val graphicsLayerBlock = shaderSrc.substringAfter(".graphicsLayer {").substringBefore(".drawWithContent")
        assertTrue(
            "graphicsLayer hot path must compare directly via matches() without lambda allocation",
            graphicsLayerBlock.contains("renderEffectCache.matches(") &&
                graphicsLayerBlock.contains("renderEffectCache.cachedEffect") &&
                graphicsLayerBlock.contains("renderEffectCache.store(")
        )
        assertFalse(
            "graphicsLayer hot path must not call getOrCreate lambda",
            graphicsLayerBlock.contains("getOrCreate(")
        )
    }

    @Test
    fun opticalRenderEffectCache_usesPrimitiveFieldsWithZeroKeyObjectAndRebuildsOnAnyChange() {
        val refFields = OpticalRenderEffectCache::class.java.declaredFields.filterNot { it.type.isPrimitive }
        assertEquals(
            "OpticalRenderEffectCache must hold only cachedEffect as a reference field (no key wrapper)",
            listOf("cachedEffect"),
            refFields.map { it.name }
        )

        val cache = OpticalRenderEffectCache<Any>()
        var creations = 0

        fun getOrStore(
            widthInt: Int = 320,
            heightInt: Int = 64,
            cornerPx: Float = 28f,
            bevelPx: Float = 14f,
            blurPx: Float = 10f,
            refractPx: Float = 4f,
            rimIntensity: Float = 0.2f,
            magnify: Float = 1.02f,
            saturation: Float = 1.12f,
            fresnelPx: Float = 1.5f,
            isDark: Boolean = true,
            tintArgb: Int = 0x33FFFFFF
        ): Any {
            return if (cache.matches(
                    widthInt = widthInt,
                    heightInt = heightInt,
                    cornerPx = cornerPx,
                    bevelPx = bevelPx,
                    blurPx = blurPx,
                    refractPx = refractPx,
                    rimIntensity = rimIntensity,
                    magnify = magnify,
                    saturation = saturation,
                    fresnelPx = fresnelPx,
                    isDark = isDark,
                    tintArgb = tintArgb
                )
            ) {
                cache.cachedEffect!!
            } else {
                creations++
                cache.store(
                    widthInt = widthInt,
                    heightInt = heightInt,
                    cornerPx = cornerPx,
                    bevelPx = bevelPx,
                    blurPx = blurPx,
                    refractPx = refractPx,
                    rimIntensity = rimIntensity,
                    magnify = magnify,
                    saturation = saturation,
                    fresnelPx = fresnelPx,
                    isDark = isDark,
                    tintArgb = tintArgb,
                    effect = Any()
                )
            }
        }

        assertFalse("Empty cache must not match before first store", cache.matches(
            widthInt = 0, heightInt = 0, cornerPx = 0f, bevelPx = 0f, blurPx = 0f, refractPx = 0f,
            rimIntensity = 0f, magnify = 0f, saturation = 0f, fresnelPx = 0f, isDark = false, tintArgb = 0
        ))

        val first = getOrStore()
        val hit = getOrStore()
        assertSame(first, hit)
        assertEquals(1, creations)

        val rebuildCalls = listOf<() -> Any>(
            { getOrStore(widthInt = 321) },
            { getOrStore(heightInt = 65) },
            { getOrStore(cornerPx = 24f) },
            { getOrStore(bevelPx = 12f) },
            { getOrStore(blurPx = 12f) },
            { getOrStore(refractPx = 0f) },
            { getOrStore(rimIntensity = 0.1f) },
            { getOrStore(magnify = 1.0f) },
            { getOrStore(saturation = 1.0f) },
            { getOrStore(fresnelPx = 2.0f) },
            { getOrStore(isDark = false) },
            { getOrStore(tintArgb = 0x22000000) }
        )

        var previous = first
        for ((idx, call) in rebuildCalls.withIndex()) {
            val rebuilt = call()
            assertNotSame("Expected rebuild for field mutation #$idx", previous, rebuilt)
            previous = rebuilt
        }
        assertEquals(1 + rebuildCalls.size, creations)
    }

    @Test
    fun mediaStoreOutputWriter_prunesOnlyExpiredBatchZipsWith30MinuteTtl() {
        val writerSrc = resolveProjectFile("src/main/java/com/omniformat/app/data/io/MediaStoreOutputWriter.kt")
            .readText(Charsets.UTF_8)
        assertTrue("MediaStoreOutputWriter must prune via TTL helper", writerSrc.contains("pruneExpiredBatchZips(exportDir)"))
        assertEquals(30L * 60L * 1000L, MediaStoreOutputWriter.BATCH_ZIP_TTL_MS)

        val tempDir = Files.createTempDirectory("omni_batch_ttl_test").toFile()
        try {
            val nowMs = 1_700_000_000_000L
            val ttlMs = MediaStoreOutputWriter.BATCH_ZIP_TTL_MS

            val expired = File(tempDir, "OmniFormat_batch_old.zip").apply {
                writeText("old")
                setLastModified(nowMs - ttlMs - 1_000L)
            }
            val exactBoundary = File(tempDir, "OmniFormat_batch_edge.zip").apply {
                writeText("edge")
                setLastModified(nowMs - ttlMs)
            }
            val recent = File(tempDir, "OmniFormat_batch_new.zip").apply {
                writeText("new")
                setLastModified(nowMs - ttlMs + 60_000L)
            }
            val unrelated = File(tempDir, "keep_me.zip").apply {
                writeText("keep")
                setLastModified(nowMs - ttlMs - 60_000L)
            }
            val batchNamedDir = File(tempDir, "OmniFormat_batch_dir.zip").apply {
                mkdir()
                setLastModified(nowMs - ttlMs - 60_000L)
            }

            val deletedCount = MediaStoreOutputWriter.pruneExpiredBatchZips(tempDir, nowMs = nowMs, ttlMs = ttlMs)
            assertEquals(1, deletedCount)
            assertFalse("Expired batch zip must be deleted", expired.exists())
            assertTrue("Exact boundary batch zip should be retained", exactBoundary.exists())
            assertTrue("Recent batch zip must be retained", recent.exists())
            assertTrue("Unrelated zip must never be deleted", unrelated.exists())
            assertTrue("Directory matching prefix/suffix must never be deleted", batchNamedDir.exists())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun uriCacheRepository_storagePreflightChecks32MbMarginWithoutOverflow() {
        val repoSrc = resolveProjectFile("src/main/java/com/omniformat/app/data/io/UriCacheRepository.kt")
            .readText(Charsets.UTF_8)
        assertTrue("UriCacheRepository must check StatFs(stagingDir.path).availableBytes",
            repoSrc.contains("StatFs(stagingDir.path).availableBytes"))
        assertEquals(32L * 1024L * 1024L, UriCacheRepository.MIN_FREE_STORAGE_MARGIN_BYTES)

        val margin = UriCacheRepository.MIN_FREE_STORAGE_MARGIN_BYTES
        val file10Mb = 10L * 1024L * 1024L

        assertTrue(UriCacheRepository.hasSufficientFreeSpace(availableBytes = 0L, fileSize = -1L))
        assertTrue(UriCacheRepository.hasSufficientFreeSpace(availableBytes = 0L, fileSize = 0L))
        assertTrue(UriCacheRepository.hasSufficientFreeSpace(availableBytes = file10Mb + margin, fileSize = file10Mb))
        assertFalse(UriCacheRepository.hasSufficientFreeSpace(availableBytes = file10Mb + margin - 1L, fileSize = file10Mb))
        assertFalse(UriCacheRepository.hasSufficientFreeSpace(availableBytes = margin - 1L, fileSize = 1L))
        assertFalse(UriCacheRepository.hasSufficientFreeSpace(availableBytes = -100L, fileSize = 1L))
        assertFalse(UriCacheRepository.hasSufficientFreeSpace(availableBytes = Long.MAX_VALUE, fileSize = Long.MAX_VALUE))
    }

    @Test
    fun uriCacheRepository_lowStorageReturnsBatchResultWithoutThrowingAndCleansUp() {
        val repoSrc = resolveProjectFile("src/main/java/com/omniformat/app/data/io/UriCacheRepository.kt")
            .readText(Charsets.UTF_8)
        assertFalse("UriCacheRepository must not throw raw IOException to callers", repoSrc.contains("throw IOException("))
        assertTrue("UriCacheRepository must guard stageUris/stageFolderTree with runWithStorageGuard",
            Regex("""runWithStorageGuard\(""").findAll(repoSrc).count() >= 3)

        val compatResult = ImportBatchResult(imported = emptyList(), unsupportedNames = listOf("a.bin"))
        assertNull(compatResult.storageErrorMessage)

        val tempDir = Files.createTempDirectory("omni_storage_guard_test").toFile()
        try {
            val stagedFile = File(tempDir, "already_staged.tmp").apply { writeText("partial") }
            val result = UriCacheRepository.runWithStorageGuard(
                onCleanup = { stagedFile.delete() }
            ) {
                UriCacheRepository.checkSufficientStorageSpace(
                    availableBytes = 10L * 1024L * 1024L,
                    fileSize = 20L * 1024L * 1024L
                )
                ImportBatchResult(imported = emptyList(), unsupportedNames = emptyList())
            }

            assertFalse("Staged files from the aborted batch must be cleaned up", stagedFile.exists())
            assertTrue("Imported list must be empty on storage failure", result.imported.isEmpty())
            assertEquals(1, result.unsupportedNames.size)
            assertTrue("Short notice must explain insufficient storage", result.unsupportedNames.first().contains("存储空间不足"))
            assertNotNull("storageErrorMessage must carry full diagnostic detail", result.storageErrorMessage)
            assertTrue(result.storageErrorMessage!!.contains("安全余量"))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun uriCacheRepository_nonStorageFailureStillCleansUpAndRethrows() {
        var cleanedUp = false
        var threw = false
        try {
            UriCacheRepository.runWithStorageGuard(onCleanup = { cleanedUp = true }) {
                throw IllegalStateException("boom")
            }
        } catch (_: IllegalStateException) {
            threw = true
        }
        assertTrue("Cleanup must run before rethrowing non-storage failures", cleanedUp)
        assertTrue("Non-storage failures must still propagate", threw)
    }
}
