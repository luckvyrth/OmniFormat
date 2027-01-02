package com.omniformat.app

import com.omniformat.app.data.engine.ImageConverter
import com.omniformat.app.data.history.TaskPasswordVault
import com.omniformat.app.data.history.TaskRepository
import com.omniformat.app.data.history.TaskSecrets
import com.omniformat.app.data.io.UriCacheRepository
import com.omniformat.app.domain.model.ConversionTask
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.QualityPreset
import com.omniformat.app.domain.model.TaskStatus
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile

class V131SecurityHardeningTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun resolveProjectFile(relativePath: String): File {
        val candidates = listOf(
            File(relativePath),
            File("app/$relativePath"),
            File("../$relativePath")
        )
        return candidates.firstOrNull { it.exists() }
            ?: error("Could not locate '$relativePath' from ${File("").absolutePath}")
    }

    @Test
    fun isSafeExternalSharedUri_allowsExternalContentAndBlocksFileSelfAndPrivatePaths() {
        val pkg = "com.omniformat.app"

        // Valid external content:// URIs
        assertTrue(
            UriCacheRepository.isSafeExternalSharedUri(
                scheme = "content",
                authority = "media",
                path = "/external/images/media/42",
                packageName = pkg
            )
        )
        assertTrue(
            UriCacheRepository.isSafeExternalSharedUri(
                scheme = "CONTENT",
                authority = "com.android.providers.downloads.documents",
                path = "/document/123",
                packageName = pkg
            )
        )
        assertTrue(
            UriCacheRepository.isSafeExternalSharedUri(
                scheme = "content",
                authority = "com.android.externalstorage.documents",
                path = null,
                packageName = pkg
            )
        )

        // Rejected non-content schemes
        assertFalse(
            UriCacheRepository.isSafeExternalSharedUri(
                scheme = "file",
                authority = null,
                path = "/data/data/$pkg/files/conversion_history.json",
                packageName = pkg
            )
        )
        assertFalse(
            UriCacheRepository.isSafeExternalSharedUri(
                scheme = "file",
                authority = "",
                path = "/sdcard/Download/a.pdf",
                packageName = pkg
            )
        )
        assertFalse(
            UriCacheRepository.isSafeExternalSharedUri(
                scheme = "https",
                authority = "example.com",
                path = "/a.pdf",
                packageName = pkg
            )
        )
        assertFalse(
            UriCacheRepository.isSafeExternalSharedUri(
                scheme = null,
                authority = "media",
                path = "/external/file/1",
                packageName = pkg
            )
        )

        // Rejected blank/own-package authorities (including FileProvider and userinfo spoofing)
        assertFalse(
            UriCacheRepository.isSafeExternalSharedUri(
                scheme = "content",
                authority = null,
                path = "/downloads/a.pdf",
                packageName = pkg
            )
        )
        assertFalse(
            UriCacheRepository.isSafeExternalSharedUri(
                scheme = "content",
                authority = pkg,
                path = "/files/a.pdf",
                packageName = pkg
            )
        )
        assertFalse(
            UriCacheRepository.isSafeExternalSharedUri(
                scheme = "content",
                authority = "$pkg.fileprovider",
                path = "/downloads/a.pdf",
                packageName = pkg
            )
        )
        assertFalse(
            UriCacheRepository.isSafeExternalSharedUri(
                scheme = "content",
                authority = "COM.OMNIFORMAT.APP.FILEPROVIDER",
                path = "/import_staging/secret.bin",
                packageName = pkg
            )
        )
        assertFalse(
            UriCacheRepository.isSafeExternalSharedUri(
                scheme = "content",
                authority = "0@$pkg.fileprovider",
                path = "/downloads/a.pdf",
                packageName = pkg
            )
        )
        assertFalse(
            UriCacheRepository.isSafeExternalSharedUri(
                scheme = "content",
                authority = "$pkg.customprovider",
                path = "/x",
                packageName = pkg
            )
        )

        // Rejected paths pointing into app private storage
        assertFalse(
            UriCacheRepository.isSafeExternalSharedUri(
                scheme = "content",
                authority = "evil.provider",
                path = "/data/data/$pkg/files/conversion_history.json",
                packageName = pkg
            )
        )
        assertFalse(
            UriCacheRepository.isSafeExternalSharedUri(
                scheme = "content",
                authority = "evil.provider",
                path = "/data/user/0/$pkg/cache/import_staging/foo.pdf",
                packageName = pkg
            )
        )
        assertFalse(
            UriCacheRepository.isSafeExternalSharedUri(
                scheme = "content",
                authority = "evil.provider",
                path = "/data/user/10/$pkg/shared_prefs/prefs.xml",
                packageName = pkg
            )
        )
        assertFalse(
            UriCacheRepository.isSafeExternalSharedUri(
                scheme = "content",
                authority = "evil.provider",
                path = "\\data\\data\\$pkg\\files\\secret",
                packageName = pkg
            )
        )
    }

    @Test
    fun isPathInsidePrivateDirs_matchesExactAndDescendantsWithoutSiblingFalsePositives() {
        val privateDirs = listOf(
            "/data/user/0/com.omniformat.app",
            "/storage/emulated/0/Android/data/com.omniformat.app/cache/",
            "C:\\app\\private\\cache"
        )

        assertTrue(UriCacheRepository.isPathInsidePrivateDirs("/data/user/0/com.omniformat.app", privateDirs))
        assertTrue(UriCacheRepository.isPathInsidePrivateDirs("/data/user/0/com.omniformat.app/files/history.json", privateDirs))
        assertTrue(UriCacheRepository.isPathInsidePrivateDirs("/storage/emulated/0/Android/data/com.omniformat.app/cache/a.tmp", privateDirs))
        assertTrue(UriCacheRepository.isPathInsidePrivateDirs("C:\\app\\private\\cache\\sig.png", privateDirs))

        assertFalse(UriCacheRepository.isPathInsidePrivateDirs("/data/user/0/com.omniformat.app_evil/files/a.json", privateDirs))
        assertFalse(UriCacheRepository.isPathInsidePrivateDirs("/storage/emulated/0/Download/report.pdf", privateDirs))
        assertFalse(UriCacheRepository.isPathInsidePrivateDirs("", privateDirs))
        assertFalse(UriCacheRepository.isPathInsidePrivateDirs("/data/user/0/com.omniformat.app", emptyList()))
    }

    @Test
    fun isForbiddenTreeDocumentId_blocksRootsAndAndroidDirsOnPrimaryAndSdCard() {
        assertTrue(UriCacheRepository.isForbiddenTreeDocumentId(""))
        assertTrue(UriCacheRepository.isForbiddenTreeDocumentId("   "))
        assertTrue(UriCacheRepository.isForbiddenTreeDocumentId("primary:"))
        assertTrue(UriCacheRepository.isForbiddenTreeDocumentId("1234-5678:"))
        assertTrue(UriCacheRepository.isForbiddenTreeDocumentId("primary:android"))
        assertTrue(UriCacheRepository.isForbiddenTreeDocumentId("primary:Android"))
        assertTrue(UriCacheRepository.isForbiddenTreeDocumentId("primary:Android/data"))
        assertTrue(UriCacheRepository.isForbiddenTreeDocumentId("primary:android/obb/com.example"))
        assertTrue(UriCacheRepository.isForbiddenTreeDocumentId("1234-5678:android"))
        assertTrue(UriCacheRepository.isForbiddenTreeDocumentId("ABCD-EF01:Android/data/com.omniformat.app"))

        assertFalse(UriCacheRepository.isForbiddenTreeDocumentId("primary:Download"))
        assertFalse(UriCacheRepository.isForbiddenTreeDocumentId("primary:Documents/android"))
        assertFalse(UriCacheRepository.isForbiddenTreeDocumentId("primary:Android2"))
        assertFalse(UriCacheRepository.isForbiddenTreeDocumentId("1234-5678:DCIM/Camera"))
    }

    @Test
    fun taskPasswordVault_storesRetrievesAndPurgesSecretsInMemoryOnly() {
        val vault = TaskPasswordVault()

        vault.put("task-1", "zip-pw", "pdf-pw")
        assertEquals(TaskSecrets("zip-pw", "pdf-pw"), vault.get("task-1"))

        // Blank passwords must not be stored and must clear any prior entry for that task.
        vault.put("task-1", "   ", "")
        assertNull(vault.get("task-1"))

        vault.put("", "zip-pw", "pdf-pw")
        assertNull(vault.get(""))

        vault.put("task-2", "zip-2", "")
        vault.put("task-3", "", "pdf-3")
        vault.clear("task-2")
        assertNull(vault.get("task-2"))
        assertNotNull(vault.get("task-3"))

        vault.clearAll()
        assertNull(vault.get("task-3"))
    }

    @Test
    fun conversionTaskDefaults_andTaskRepositoryZeroDiskPasswordContracts() {
        val defaultTask = ConversionTask(
            id = "t1",
            sourceName = "doc.pdf",
            sourceFormat = FileFormat.PDF,
            targetFormat = FileFormat.PDF,
            quality = QualityPreset.RECOMMENDED,
            fileSizeText = "10 KB",
            progress = 0f,
            status = TaskStatus.QUEUED,
            outputDisplayPath = "",
            timestampText = "12:00"
        )
        assertFalse(defaultTask.requiresPassword)
        assertFalse(defaultTask.isFolderBatchConvert)

        // Existing companion invariants remain intact.
        val scrubbed = TaskRepository.scrubInactiveTaskPasswords(
            defaultTask.copy(status = TaskStatus.FAILED, archivePassword = "secret", pdfProtectPassword = "secret2")
        )
        assertEquals("", scrubbed.archivePassword)
        assertEquals("", scrubbed.pdfProtectPassword)

        val repoSrc = resolveProjectFile("src/main/java/com/omniformat/app/data/history/TaskRepository.kt")
            .readText(Charsets.UTF_8)
        assertTrue(repoSrc.contains("private val passwordVault: TaskPasswordVault = TaskPasswordVault()"))
        assertTrue(repoSrc.contains("suspend fun findForExecution(id: String): ConversionTask?"))
        assertTrue(repoSrc.contains("suspend fun cancelAllActive(reason: String, timestamp: String): List<ConversionTask>"))
        assertTrue(repoSrc.contains("suspend fun cancelActiveByJobId("))
        assertTrue(repoSrc.contains("fun getRetryableFailedTasks(): List<ConversionTask>"))

        val toJsonBody = repoSrc.substringAfter("private fun toJson(").substringBefore("companion object")
        assertTrue(toJsonBody.contains("""put("archivePassword", "")"""))
        assertTrue(toJsonBody.contains("""put("pdfProtectPassword", "")"""))
        assertTrue(toJsonBody.contains("""put("requiresPassword", task.requiresPassword)"""))
        assertTrue(toJsonBody.contains("""put("isFolderBatchConvert", task.isFolderBatchConvert)"""))

        val parseBody = repoSrc.substringAfter("private fun parse(").substringBefore("private fun toJson(")
        assertTrue(parseBody.contains("archivePassword = \"\""))
        assertTrue(parseBody.contains("pdfProtectPassword = \"\""))
        assertTrue(parseBody.contains("requiresPassword ="))
        assertTrue(parseBody.contains("isFolderBatchConvert ="))
    }

    @Test
    fun svgValidation_rejectsEntityDeclarationsAndEnforcesMaxSize() {
        assertEquals(16L * 1024L * 1024L, ImageConverter.MAX_SVG_BYTES)

        val validSvg = tmp.newFile("valid.svg").apply {
            writeText("""<svg xmlns="http://www.w3.org/2000/svg" width="10" height="10"><rect width="10" height="10"/></svg>""", Charsets.UTF_8)
        }
        val read = ImageConverter.readAndValidateSvgBytes(validSvg)
        assertArrayEquals(validSvg.readBytes(), read)

        val xxeSvg = tmp.newFile("xxe.svg").apply {
            writeText(
                """<?xml version="1.0"?><!DOCTYPE svg [<!ENTITY xxe SYSTEM "file:///etc/passwd">]><svg>&xxe;</svg>""",
                Charsets.UTF_8
            )
        }
        try {
            ImageConverter.readAndValidateSvgBytes(xxeSvg)
            fail("Expected SVG <!ENTITY> payload to be rejected")
        } catch (_: IllegalArgumentException) {
            // Expected
        }

        val oversizedSvg = tmp.newFile("oversized.svg")
        RandomAccessFile(oversizedSvg, "rw").use { raf ->
            raf.setLength(ImageConverter.MAX_SVG_BYTES + 1L)
        }
        try {
            ImageConverter.readAndValidateSvgBytes(oversizedSvg)
            fail("Expected SVG exceeding 16 MB limit to be rejected")
        } catch (_: IllegalArgumentException) {
            // Expected
        }

        val customLimitSvg = tmp.newFile("limit.svg").apply {
            writeBytes(ByteArray(128) { 'a'.code.toByte() })
        }
        try {
            ImageConverter.readAndValidateSvgBytes(customLimitSvg, maxBytes = 64L)
            fail("Expected SVG exceeding custom limit to be rejected")
        } catch (_: IllegalArgumentException) {
            // Expected
        }

        val imgSrc = resolveProjectFile("src/main/java/com/omniformat/app/data/engine/ImageConverter.kt")
            .readText(Charsets.UTF_8)
        assertTrue(imgSrc.contains("SVG.registerExternalFileResolver(denyAllSvgResolver)"))
        assertTrue(imgSrc.contains("readAndValidateSvgBytes(file)"))
    }

    @Test
    fun staticHardeningContracts_filePathsProguardWorkerAndUriCache() {
        val filePathsXml = resolveProjectFile("src/main/res/xml/file_paths.xml").readText(Charsets.UTF_8)
        assertFalse("file_paths.xml must not expose import_staging", filePathsXml.contains("import_staging"))
        assertTrue(filePathsXml.contains("export_temp/"))
        assertTrue(filePathsXml.contains("downloads"))

        val proguardRules = resolveProjectFile("proguard-rules.pro").readText(Charsets.UTF_8)
        assertTrue(proguardRules.contains("-assumenosideeffects class android.util.Log"))
        assertTrue(proguardRules.contains("public static int v(...);"))
        assertTrue(proguardRules.contains("public static int d(...);"))
        assertTrue(proguardRules.contains("public static int i(...);"))
        assertTrue(proguardRules.contains("public static boolean isLoggable(java.lang.String, int);"))

        val workerSrc = resolveProjectFile("src/main/java/com/omniformat/app/work/ConversionWorker.kt")
            .readText(Charsets.UTF_8)
        assertTrue(workerSrc.contains("taskRepository.findForExecution(currentTask.id)"))
        assertTrue(workerSrc.contains("passwordClearedOnRestartError"))
        assertFalse(workerSrc.contains("task.sourceName}\")"))
        assertFalse(workerSrc.contains("Log.w(TAG, \"Conversion failed:"))
        assertTrue(workerSrc.contains("Log.i(TAG, \"Task \${task.id.take(8)} cancelled (\${cancel.javaClass.simpleName})\")"))
        assertTrue(workerSrc.contains("Log.w(TAG, \"Task \${task.id.take(8)} failed (\${t.javaClass.simpleName})\")"))

        val uriRepoSrc = resolveProjectFile("src/main/java/com/omniformat/app/data/io/UriCacheRepository.kt")
            .readText(Charsets.UTF_8)
        assertTrue(uriRepoSrc.contains("allowInternalFileProvider: Boolean = false"))
        assertTrue(uriRepoSrc.contains("isForbiddenTreeDocumentId(rootDocId)"))
        assertTrue(uriRepoSrc.contains("isSafeExternalSharedUri(uri.scheme, uri.authority, uri.path, context.packageName)"))
        assertTrue(uriRepoSrc.contains("isPathInsidePrivateDirs("))
    }
}
