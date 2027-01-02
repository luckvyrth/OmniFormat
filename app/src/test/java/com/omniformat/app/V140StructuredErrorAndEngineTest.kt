package com.omniformat.app

import android.content.ContextWrapper
import com.omniformat.app.data.engine.OfflineBackupEngine
import com.omniformat.app.data.history.PipelineRepository
import com.omniformat.app.data.history.RecipeRepository
import com.omniformat.app.data.history.SavedSignatureRepository
import com.omniformat.app.data.preferences.UserPreferencesRepository
import com.omniformat.app.domain.model.AppLanguage
import com.omniformat.app.domain.model.ConversionError
import com.omniformat.app.domain.model.ConversionException
import com.omniformat.app.ui.theme.ConversionErrorFormatter
import kotlinx.coroutines.runBlocking
import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.AesKeyStrength
import net.lingala.zip4j.model.enums.CompressionLevel
import net.lingala.zip4j.model.enums.CompressionMethod
import net.lingala.zip4j.model.enums.EncryptionMethod
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class V140StructuredErrorAndEngineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val hanRegex = Regex("[\\u4e00-\\u9fff\\u3400-\\u4dbf]")

    private fun resolveProjectFile(relativePath: String): File {
        val candidates = listOf(
            File(relativePath),
            File("app/$relativePath"),
            File("../$relativePath")
        )
        return candidates.firstOrNull { it.exists() }
            ?: error("Could not locate project file '$relativePath' from ${File("").absolutePath}")
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> allocateWithoutInit(clazz: Class<T>): T {
        val unsafeClass = Class.forName("sun.misc.Unsafe")
        val field = unsafeClass.getDeclaredField("theUnsafe").apply { isAccessible = true }
        val unsafe = field.get(null)
        val allocate = unsafeClass.getMethod("allocateInstance", Class::class.java)
        return allocate.invoke(unsafe, clazz) as T
    }

    private fun newBackupEngine(cacheRoot: File): OfflineBackupEngine {
        val ctx = object : ContextWrapper(null) {
            override fun getCacheDir(): File = cacheRoot
        }
        return OfflineBackupEngine(
            context = ctx,
            preferencesRepository = allocateWithoutInit(UserPreferencesRepository::class.java),
            recipeRepository = allocateWithoutInit(RecipeRepository::class.java),
            pipelineRepository = allocateWithoutInit(PipelineRepository::class.java),
            savedSignatureRepository = allocateWithoutInit(SavedSignatureRepository::class.java)
        )
    }

    private fun createEncryptedBackupZip(target: File, password: String): File {
        val manifest = tempFolder.newFile("manifest.json").apply {
            writeText("""{"app":"omniformat","schemaVersion":1,"preferences":{}}""", Charsets.UTF_8)
        }
        val zf = ZipFile(target, password.toCharArray())
        zf.use { zip ->
            val params = ZipParameters().apply {
                compressionMethod = CompressionMethod.DEFLATE
                compressionLevel = CompressionLevel.NORMAL
                isEncryptFiles = true
                encryptionMethod = EncryptionMethod.AES
                aesKeyStrength = AesKeyStrength.KEY_STRENGTH_256
                fileNameInZip = "manifest.json"
            }
            zip.addFile(manifest, params)
        }
        return target
    }

    @Test
    fun dataEngines_containZeroRawChineseThrowStatements() {
        val engineDir = resolveProjectFile("src/main/java/com/omniformat/app/data/engine")
        val ktFiles = engineDir.listFiles { f -> f.isFile && f.extension == "kt" }?.sortedBy { it.name }.orEmpty()
        assertTrue("Expected engine kt files", ktFiles.isNotEmpty())

        val throwStmtRegex = Regex(
            """\bthrow\s+(?:IllegalArgumentException|IllegalStateException|RuntimeException|IOException|UnsupportedOperationException|EOFException|CancellationException)\b"""
        )
        val guardCallRegex = Regex("""\b(?:require|check|error|requireNotNull|checkNotNull)\s*\(""")
        val violations = mutableListOf<String>()

        for (file in ktFiles) {
            val lines = file.readLines(Charsets.UTF_8)
            for (i in lines.indices) {
                val trimmed = lines[i].trim()
                if (trimmed.startsWith("//") || trimmed.startsWith("*") || trimmed.startsWith("/*")) continue
                val window = lines.subList(i, (i + 4).coerceAtMost(lines.size)).joinToString(" ")
                if (throwStmtRegex.containsMatchIn(lines[i]) && hanRegex.containsMatchIn(window)) {
                    violations += "${file.name}:${i + 1}: $trimmed"
                } else if (guardCallRegex.containsMatchIn(lines[i])) {
                    val braceMsg = window.substringAfter('{', "").substringBefore('}', "")
                    val parenErr = if (Regex("""\berror\s*\(""").containsMatchIn(lines[i])) {
                        window.substringAfter("error(", "").substringBefore(')', "")
                    } else {
                        ""
                    }
                    if (hanRegex.containsMatchIn(braceMsg) || hanRegex.containsMatchIn(parenErr)) {
                        violations += "${file.name}:${i + 1}: $trimmed"
                    }
                }
            }
        }

        assertTrue(
            "Found raw Chinese throw/guard statements in data/engine:\n${violations.joinToString("\n")}",
            violations.isEmpty()
        )
    }

    @Test
    fun newConversionErrors_formatAllFiveLanguagesWithoutHanLeakageInEnKo() {
        val addedErrors: List<ConversionError> = listOf(
            ConversionError.BackupInvalid("manifest.json"),
            ConversionError.BackupInvalid(null),
            ConversionError.BackupWriteFailed,
            ConversionError.UnsupportedBackupSchema(9),
            ConversionError.DuplicateArchiveEntry("signatures/sig_1.png"),
            ConversionError.DuplicateArchiveEntry(null),
            ConversionError.SignatureInvalid("sig_1.png"),
            ConversionError.SignatureInvalid(null),
            ConversionError.SameSourceAndTarget,
            ConversionError.NotEnoughInputs,
            ConversionError.MissingRequiredContent("word/document.xml"),
            ConversionError.MissingRequiredContent(null),
            ConversionError.OutputGenerationFailed("FFmpeg image"),
            ConversionError.OutputGenerationFailed(null),
            ConversionError.InvalidFontFile("WOFF2 numTables=999"),
            ConversionError.InvalidFontFile(null),
            ConversionError.InvalidSubtitleData("SRT"),
            ConversionError.InvalidSubtitleData(null),
            ConversionError.InvalidTimeRange("end <= start"),
            ConversionError.InvalidTimeRange(null),
            ConversionError.InvalidDataSyntax("JSON unclosed object"),
            ConversionError.InvalidDataSyntax(null)
        )

        for (error in addedErrors) {
            val byLang = AppLanguage.entries.associateWith { lang ->
                ConversionErrorFormatter.format(error, lang)
            }
            for ((lang, text) in byLang) {
                assertTrue("Blank text for $error in $lang", text.isNotBlank())
                assertFalse("Replacement char for $error in $lang: $text", text.contains('\uFFFD'))
            }
            assertFalse(
                "EN leaked Han for $error: ${byLang[AppLanguage.EN]}",
                hanRegex.containsMatchIn(byLang.getValue(AppLanguage.EN))
            )
            assertFalse(
                "KO leaked Han for $error: ${byLang[AppLanguage.KO]}",
                hanRegex.containsMatchIn(byLang.getValue(AppLanguage.KO))
            )
            assertNotEquals("EN collided with ZH_CN for $error", byLang[AppLanguage.ZH_CN], byLang[AppLanguage.EN])
            assertNotEquals("KO collided with ZH_CN for $error", byLang[AppLanguage.ZH_CN], byLang[AppLanguage.KO])
            assertNotEquals("JA collided with ZH_CN for $error", byLang[AppLanguage.ZH_CN], byLang[AppLanguage.JA])
        }

        // Wrapped IOException carrying ConversionException must localize cleanly.
        val wrapped = IOException("disk write failed", ConversionException(ConversionError.BackupWriteFailed))
        val enWrapped = ConversionErrorFormatter.localizeException(wrapped, AppLanguage.EN)
        assertEquals(ConversionErrorFormatter.format(ConversionError.BackupWriteFailed, AppLanguage.EN), enWrapped)
        assertFalse(hanRegex.containsMatchIn(enWrapped))
    }

    @Test
    fun splitEngines_coordinatorsAreCompactAndHelperFilesExist() {
        val engineDir = resolveProjectFile("src/main/java/com/omniformat/app/data/engine")

        val specLines = File(engineDir, "SpecializedDocumentEngine.kt").readLines(Charsets.UTF_8).size
        val officeLines = File(engineDir, "OfficeDocumentEngine.kt").readLines(Charsets.UTF_8).size
        assertTrue("SpecializedDocumentEngine.kt must be <= 600 lines (actual $specLines)", specLines <= 600)
        assertTrue("OfficeDocumentEngine.kt must be <= 600 lines (actual $officeLines)", officeLines <= 600)

        val expectedFiles = listOf(
            "FfmpegExecutionSupport.kt",
            "OfdDocumentEngine.kt",
            "EpubDocumentEngine.kt",
            "EmailArchiveDocumentEngine.kt",
            "OdfRtfDocumentEngine.kt",
            "DocxDocumentEngine.kt",
            "XlsxDocumentEngine.kt",
            "PptxDocumentEngine.kt"
        )
        for (name in expectedFiles) {
            assertTrue("Missing extracted engine file: $name", File(engineDir, name).isFile)
        }
    }

    @Test
    fun offlineBackupEngine_throwsStructuredErrorsForPasswordAndInvalidArchive() = runBlocking {
        val cacheDir = tempFolder.newFolder("backup_cache")
        val engine = newBackupEngine(cacheDir)
        val encryptedZip = createEncryptedBackupZip(File(tempFolder.root, "enc_backup.zip"), "secret-123")

        try {
            engine.restoreBackup(encryptedZip, password = "")
            fail("Expected ConversionException(PasswordRequired)")
        } catch (e: ConversionException) {
            assertEquals(ConversionError.PasswordRequired, e.error)
        }

        try {
            engine.restoreBackup(encryptedZip, password = "wrong-password")
            fail("Expected ConversionException(WrongPassword)")
        } catch (e: ConversionException) {
            assertEquals(ConversionError.WrongPassword, e.error)
        }

        val badZip = File(tempFolder.root, "not_a_zip.zip").apply {
            writeText("this is definitely not a zip archive payload", Charsets.UTF_8)
        }
        try {
            engine.restoreBackup(badZip, password = "")
            fail("Expected ConversionException(BackupInvalid)")
        } catch (e: ConversionException) {
            assertTrue("Expected BackupInvalid, got ${e.error}", e.error is ConversionError.BackupInvalid)
        }

        try {
            OfflineBackupEngine.validateBackupHeaders(emptyList())
            fail("Expected ConversionException(FileSizeLimitExceeded)")
        } catch (e: ConversionException) {
            assertTrue(e.error is ConversionError.FileSizeLimitExceeded)
        }
    }
}
