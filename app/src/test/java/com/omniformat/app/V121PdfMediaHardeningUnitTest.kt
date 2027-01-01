package com.omniformat.app

import com.omniformat.app.data.engine.PrivacySecurityEngine
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSString
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDDocumentInformation
import com.tom_roush.pdfbox.pdmodel.PDDocumentNameDictionary
import com.tom_roush.pdfbox.pdmodel.PDEmbeddedFilesNameTreeNode
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDMetadata
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.common.filespecification.PDComplexFileSpecification
import com.tom_roush.pdfbox.pdmodel.common.filespecification.PDEmbeddedFile
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File

class V121PdfMediaHardeningUnitTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun resolveProjectFile(relativePath: String): File {
        val candidates = listOf(
            File(relativePath),
            File("app/$relativePath"),
            File("../$relativePath")
        )
        return candidates.firstOrNull { it.exists() }
            ?: error("Could not locate project file '$relativePath' from ${File("").absolutePath}")
    }

    private fun createVectorPdf(file: File, populateMetadata: Boolean = false) {
        PDDocument(MemoryUsageSetting.setupTempFileOnly()).use { doc ->
            val page = PDPage(PDRectangle.A4)
            doc.addPage(page)
            PDPageContentStream(doc, page).use { cs ->
                cs.setNonStrokingColor(0.2f, 0.4f, 0.8f)
                cs.addRect(36f, 36f, 120f, 80f)
                cs.fill()
            }
            if (populateMetadata) {
                doc.documentInformation = PDDocumentInformation().apply {
                    author = "OmniFormat Tester"
                    title = "Confidential Spec"
                    setCustomMetadataValue("InternalTracker", "SECRET-42")
                }
                val xmpBytes = "<x:xmpmeta xmlns:x=\"adobe:ns:meta/\"></x:xmpmeta>".toByteArray(Charsets.UTF_8)
                doc.documentCatalog.metadata = PDMetadata(doc, ByteArrayInputStream(xmpBytes))

                val outline = PDDocumentOutline().apply {
                    addLast(PDOutlineItem().apply { title = "Hidden Chapter" })
                }
                doc.documentCatalog.documentOutline = outline

                val ef = PDEmbeddedFile(doc, ByteArrayInputStream("secret payload".toByteArray(Charsets.UTF_8))).apply {
                    subtype = "text/plain"
                }
                val fs = PDComplexFileSpecification().apply {
                    setFile("secret.txt")
                    embeddedFile = ef
                }
                val efTree = PDEmbeddedFilesNameTreeNode().apply {
                    names = mapOf("secret.txt" to fs)
                }
                doc.documentCatalog.names = PDDocumentNameDictionary(doc.documentCatalog).apply {
                    embeddedFiles = efTree
                }
            }
            doc.save(file)
        }
    }

    @Test
    fun privacySecurityEngine_usesTempFileMemorySettingForAllPdDocumentLoads() {
        val source = resolveProjectFile("src/main/java/com/omniformat/app/data/engine/PrivacySecurityEngine.kt")
            .readText(Charsets.UTF_8)
        assertTrue(
            "PrivacySecurityEngine must import MemoryUsageSetting",
            source.contains("import com.tom_roush.pdfbox.io.MemoryUsageSetting")
        )
        val loadCalls = Regex("""PDDocument\.load\(([^)]*)\)""")
            .findAll(source)
            .map { it.value }
            .toList()
        assertTrue("Expected at least 3 PDDocument.load calls, found ${loadCalls.size}", loadCalls.size >= 3)
        for (call in loadCalls) {
            assertTrue(
                "PDDocument.load call must pass MemoryUsageSetting.setupTempFileOnly(): $call",
                call.contains("MemoryUsageSetting.setupTempFileOnly()")
            )
        }
    }

    @Test
    fun privacySecurityEngine_usesCancellableAsyncParameterizedFfmpeg() {
        val source = resolveProjectFile("src/main/java/com/omniformat/app/data/engine/PrivacySecurityEngine.kt")
            .readText(Charsets.UTF_8)
        assertFalse(
            "PrivacySecurityEngine must not use synchronous FFmpegKit.execute(",
            source.contains("FFmpegKit.execute(")
        )
        assertFalse(
            "PrivacySecurityEngine must not use synchronous FFmpegKit.executeWithArguments(",
            source.contains("FFmpegKit.executeWithArguments(")
        )
        assertFalse(
            "Legacy shell-quoting helper quoteFfmpegArg should be removed",
            source.contains("quoteFfmpegArg")
        )
        assertTrue(
            "stripMediaMetadataLossless must be suspend",
            Regex("""private\s+suspend\s+fun\s+stripMediaMetadataLossless\s*\(""").containsMatchIn(source)
        )
        assertTrue(source.contains("FFmpegKit.executeWithArgumentsAsync("))
        assertTrue(source.contains("suspendCancellableCoroutine"))
        assertTrue(source.contains("invokeOnCancellation"))
        assertTrue(source.contains("FFmpegKit.cancel(session.sessionId)"))
        assertTrue(source.contains("ReturnCode.isCancel("))
    }

    @Test
    fun videoToolbox_frameExtractionFallbackUsesCancellableAsyncFfmpeg() {
        val source = resolveProjectFile("src/main/java/com/omniformat/app/data/engine/VideoToolbox.kt")
            .readText(Charsets.UTF_8)
        assertFalse(
            "VideoToolbox must not use synchronous FFmpegKit.execute(",
            source.contains("FFmpegKit.execute(")
        )
        assertFalse(
            "VideoToolbox must not use synchronous FFmpegKit.executeWithArguments(",
            source.contains("FFmpegKit.executeWithArguments(")
        )
        val fallbackStart = source.indexOf("private suspend fun extractFramesViaFfmpegFallback(")
        assertTrue("extractFramesViaFfmpegFallback must exist", fallbackStart >= 0)
        val fallbackEnd = source.indexOf("suspend fun compressVideo(", startIndex = fallbackStart)
        assertTrue("Expected compressVideo after extractFramesViaFfmpegFallback", fallbackEnd > fallbackStart)
        val fallbackBody = source.substring(fallbackStart, fallbackEnd)

        assertTrue(fallbackBody.contains("FFmpegKit.executeWithArgumentsAsync("))
        assertTrue(fallbackBody.contains("suspendCancellableCoroutine"))
        assertTrue(fallbackBody.contains("invokeOnCancellation"))
        assertTrue(fallbackBody.contains("FFmpegKit.cancel(session.sessionId)"))
        assertTrue(fallbackBody.contains("ReturnCode.isCancel("))

        val extractStart = source.indexOf("suspend fun extractFramesToZip(")
        val extractBody = source.substring(extractStart, fallbackStart)
        assertTrue(
            "extractFramesToZip must rethrow CancellationException before fallback",
            extractBody.contains("catch (cancel: CancellationException)")
        )
    }

    @Test
    fun pdfToolbox_configuresStandardAes256Encryption() {
        val source = resolveProjectFile("src/main/java/com/omniformat/app/data/engine/PdfToolbox.kt")
            .readText(Charsets.UTF_8)
        assertTrue("PdfToolbox must configure encryptionKeyLength = 256", source.contains("encryptionKeyLength = 256"))
        assertTrue("PdfToolbox must prefer AES encryption", source.contains("isPreferAES = true"))
        assertFalse("PdfToolbox must not remain on 128-bit encryption", source.contains("encryptionKeyLength = 128"))
    }

    @Test
    fun realPdf_aes256EncryptWrongPasswordRejectedAndUnlockRoundtripSucceeds() {
        val sourceFile = tempFolder.newFile("source_aes256.pdf")
        val encryptedFile = tempFolder.newFile("encrypted_aes256.pdf")
        val unlockedFile = tempFolder.newFile("unlocked_aes256.pdf")
        val secret = "Omni#2027-AES256!"

        createVectorPdf(sourceFile)

        PDDocument.load(sourceFile, MemoryUsageSetting.setupTempFileOnly()).use { doc ->
            val policy = StandardProtectionPolicy(secret, secret, AccessPermission()).apply {
                encryptionKeyLength = 256
                isPreferAES = true
            }
            doc.protect(policy)
            doc.save(encryptedFile)
        }

        // Loading without password must fail with InvalidPasswordException
        try {
            PDDocument.load(encryptedFile, MemoryUsageSetting.setupTempFileOnly()).use {
                fail("Expected InvalidPasswordException when opening AES-256 PDF without password")
            }
        } catch (_: InvalidPasswordException) {
            // Expected
        }

        // Loading with wrong password must fail with InvalidPasswordException
        try {
            PDDocument.load(encryptedFile, "wrong-password", MemoryUsageSetting.setupTempFileOnly()).use {
                fail("Expected InvalidPasswordException when opening AES-256 PDF with wrong password")
            }
        } catch (_: InvalidPasswordException) {
            // Expected
        }

        // Loading with correct password verifies V5 AES-256 and unlocks cleanly
        PDDocument.load(encryptedFile, secret, MemoryUsageSetting.setupTempFileOnly()).use { doc ->
            assertTrue("Reloaded encrypted PDF must report isEncrypted=true", doc.isEncrypted)
            assertEquals("Expected AES-256 key length", 256, doc.encryption.length)
            assertEquals("Expected PDF Standard Security Handler V5 for AES-256", 5, doc.encryption.version)
            assertEquals(
                "Expected AESV3 crypt filter method for AES-256",
                COSName.AESV3,
                doc.encryption.stdCryptFilterDictionary?.cryptFilterMethod
            )
            doc.isAllSecurityToBeRemoved = true
            doc.save(unlockedFile)
        }

        PDDocument.load(unlockedFile, MemoryUsageSetting.setupTempFileOnly()).use { unlocked ->
            assertFalse("Unlocked PDF must not be encrypted", unlocked.isEncrypted)
            assertEquals(1, unlocked.numberOfPages)
            val streamText = unlocked.getPage(0).contents.readBytes().toString(Charsets.ISO_8859_1)
            assertTrue("Vector rectangle operator must survive AES-256 roundtrip", streamText.contains(" re"))
        }
    }

    @Test
    fun realPdf_aes128LegacyRemainsUnlockableWithTempFileOnlyLoad() {
        val sourceFile = tempFolder.newFile("source_aes128.pdf")
        val encryptedFile = tempFolder.newFile("encrypted_aes128.pdf")
        val unlockedFile = tempFolder.newFile("unlocked_aes128.pdf")
        val secret = "Legacy#128"

        createVectorPdf(sourceFile)

        PDDocument.load(sourceFile, MemoryUsageSetting.setupTempFileOnly()).use { doc ->
            val policy = StandardProtectionPolicy(secret, secret, AccessPermission()).apply {
                encryptionKeyLength = 128
                isPreferAES = true
            }
            doc.protect(policy)
            doc.save(encryptedFile)
        }

        try {
            PDDocument.load(encryptedFile, "bad-pass", MemoryUsageSetting.setupTempFileOnly()).use {
                fail("Expected InvalidPasswordException for wrong password on AES-128 PDF")
            }
        } catch (_: InvalidPasswordException) {
            // Expected
        }

        PDDocument.load(encryptedFile, secret, MemoryUsageSetting.setupTempFileOnly()).use { doc ->
            assertTrue(doc.isEncrypted)
            assertEquals(128, doc.encryption.length)
            assertEquals(
                "Expected AESV2 crypt filter method for legacy AES-128",
                COSName.AESV2,
                doc.encryption.stdCryptFilterDictionary?.cryptFilterMethod
            )
            doc.isAllSecurityToBeRemoved = true
            doc.save(unlockedFile)
        }

        PDDocument.load(unlockedFile, MemoryUsageSetting.setupTempFileOnly()).use { unlocked ->
            assertFalse(unlocked.isEncrypted)
            assertEquals(1, unlocked.numberOfPages)
        }
    }

    @Test
    fun realPdf_clearPdfMetadataCompletelyRemovesInfoXmpOutlineAndEmbeddedFiles() {
        val sourceFile = tempFolder.newFile("dirty.pdf")
        val cleanFile = tempFolder.newFile("clean.pdf")
        createVectorPdf(sourceFile, populateMetadata = true)

        // Confirm metadata exists before clearing
        PDDocument.load(sourceFile, MemoryUsageSetting.setupTempFileOnly()).use { doc ->
            assertEquals("OmniFormat Tester", doc.documentInformation.author)
            assertNotNull(doc.documentCatalog.metadata)
            assertNotNull(doc.documentCatalog.documentOutline)
            assertNotNull(doc.documentCatalog.names?.embeddedFiles)

            PrivacySecurityEngine.clearPdfMetadataCompletely(doc)
            doc.save(cleanFile)
        }

        // Reload and verify all sensitive metadata/outlines/attachments are purged while vectors remain
        PDDocument.load(cleanFile, MemoryUsageSetting.setupTempFileOnly()).use { clean ->
            assertNull(clean.document.trailer.getDictionaryObject(COSName.INFO))
            assertNull(clean.documentInformation.author)
            assertNull(clean.documentInformation.title)
            assertTrue(clean.documentInformation.metadataKeys.isEmpty())
            assertNull(clean.documentCatalog.metadata)
            assertNull(clean.documentCatalog.documentOutline)
            assertNull(clean.documentCatalog.names?.embeddedFiles)
            assertEquals(1, clean.numberOfPages)
            val streamText = clean.getPage(0).contents.readBytes().toString(Charsets.ISO_8859_1)
            assertTrue("Vector drawing must remain intact after metadata scrubbing", streamText.contains(" re"))
        }

        // Minimal PDF without outline or /Names must stay clean without creating /Names
        val minimalFile = tempFolder.newFile("minimal.pdf")
        createVectorPdf(minimalFile, populateMetadata = false)
        PDDocument.load(minimalFile, MemoryUsageSetting.setupTempFileOnly()).use { doc ->
            PrivacySecurityEngine.clearPdfMetadataCompletely(doc)
            assertNull(doc.documentCatalog.documentOutline)
            assertNull(doc.documentCatalog.cosObject.getDictionaryObject(COSName.NAMES))
            assertEquals(1, doc.numberOfPages)
        }

        // Malformed non-dictionary /Names entry must not crash clearPdfMetadataCompletely
        PDDocument(MemoryUsageSetting.setupTempFileOnly()).use { doc ->
            doc.addPage(PDPage(PDRectangle.A4))
            doc.documentCatalog.cosObject.setItem(COSName.NAMES, COSString("malformed"))
            PrivacySecurityEngine.clearPdfMetadataCompletely(doc)
            assertNull(doc.documentCatalog.documentOutline)
        }
    }

    @Test
    fun pdfToolbox_unlockAndEncryptCleanPartialOutputOnSaveFailure() {
        val source = resolveProjectFile("src/main/java/com/omniformat/app/data/engine/PdfToolbox.kt")
            .readText(Charsets.UTF_8)

        val encryptStart = source.indexOf("suspend fun encryptPdf(")
        val unlockStart = source.indexOf("suspend fun unlockPdf(")
        val watermarkStart = source.indexOf("suspend fun watermarkPdf(")
        assertTrue(encryptStart >= 0 && unlockStart > encryptStart && watermarkStart > unlockStart)

        val encryptBody = source.substring(encryptStart, unlockStart)
        val unlockBody = source.substring(unlockStart, watermarkStart)

        for ((name, body) in listOf("encryptPdf" to encryptBody, "unlockPdf" to unlockBody)) {
            val saveGuardPattern = Regex(
                """try\s*\{\s*pd\.save\(outputFile\)\s*\}\s*catch\s*\(t:\s*Throwable\)\s*\{\s*if\s*\(runCatching\s*\{\s*outputFile\.canonicalPath\s*!=\s*sourceFile\.canonicalPath\s*\}\.getOrDefault\(false\)\)\s*\{\s*outputFile\.delete\(\)\s*\}\s*throw\s+t\s*\}"""
            )
            assertTrue(
                "$name must delete partial outputFile (unless same canonical path as sourceFile) on save failure",
                saveGuardPattern.containsMatchIn(body)
            )
        }
    }

    @Test
    fun privacySecurityEngine_stripPdfMetadataLosslessIsSuspendWithCancellableSaveCleanup() {
        val source = resolveProjectFile("src/main/java/com/omniformat/app/data/engine/PrivacySecurityEngine.kt")
            .readText(Charsets.UTF_8)

        val fnStart = source.indexOf("suspend fun stripPdfMetadataLossless(")
        assertTrue("stripPdfMetadataLossless must be suspend", fnStart >= 0)
        val fnEnd = source.indexOf("private suspend fun stripMediaMetadataLossless(", startIndex = fnStart)
        assertTrue("Expected stripMediaMetadataLossless after stripPdfMetadataLossless", fnEnd > fnStart)
        val fnBody = source.substring(fnStart, fnEnd)

        assertTrue(
            "stripPdfMetadataLossless must reuse clearPdfMetadataCompletely(doc)",
            fnBody.contains("clearPdfMetadataCompletely(doc)")
        )
        val saveGuardPattern = Regex(
            """try\s*\{\s*currentCoroutineContext\(\)\.ensureActive\(\)\s*doc\.save\(outputFile\)\s*currentCoroutineContext\(\)\.ensureActive\(\)\s*\}\s*catch\s*\(t:\s*Throwable\)\s*\{\s*if\s*\(runCatching\s*\{\s*outputFile\.canonicalPath\s*!=\s*sourceFile\.canonicalPath\s*\}\.getOrDefault\(false\)\)\s*\{\s*outputFile\.delete\(\)\s*\}\s*throw\s+t\s*\}"""
        )
        assertTrue(
            "stripPdfMetadataLossless must check cancellation before/after save and clean partial outputFile safely",
            saveGuardPattern.containsMatchIn(fnBody)
        )
    }

    @Test
    fun privacySecurityEngine_redactPdfReusesClearMetadataAndCleansOutputOnSaveFailure() {
        val source = resolveProjectFile("src/main/java/com/omniformat/app/data/engine/PrivacySecurityEngine.kt")
            .readText(Charsets.UTF_8)

        val fnStart = source.indexOf("private suspend fun redactPdf(")
        assertTrue("redactPdf must exist", fnStart >= 0)
        val fnEnd = source.indexOf("private fun renderPdfPageForRedaction(", startIndex = fnStart)
        assertTrue("Expected renderPdfPageForRedaction after redactPdf", fnEnd > fnStart)
        val fnBody = source.substring(fnStart, fnEnd)

        assertTrue(
            "redactPdf must directly reuse clearPdfMetadataCompletely(outDoc)",
            fnBody.contains("clearPdfMetadataCompletely(outDoc)")
        )
        assertFalse(
            "redactPdf must not hand-roll documentInformation wiping instead of clearPdfMetadataCompletely",
            fnBody.contains("documentInformation =")
        )
        assertFalse(
            "redactPdf must not hand-roll catalog metadata wiping instead of clearPdfMetadataCompletely",
            fnBody.contains("catalog.metadata =")
        )
        val saveGuardPattern = Regex(
            """try\s*\{\s*currentCoroutineContext\(\)\.ensureActive\(\)\s*outDoc\.save\(outputFile\)\s*currentCoroutineContext\(\)\.ensureActive\(\)\s*\}\s*catch\s*\(t:\s*Throwable\)\s*\{\s*if\s*\(runCatching\s*\{\s*outputFile\.canonicalPath\s*!=\s*sourceFile\.canonicalPath\s*\}\.getOrDefault\(false\)\)\s*\{\s*outputFile\.delete\(\)\s*\}\s*throw\s+t\s*\}"""
        )
        assertTrue(
            "redactPdf must check cancellation before/after save and clean partial outputFile safely",
            saveGuardPattern.containsMatchIn(fnBody)
        )
    }

    @Test
    fun videoToolbox_ffmpegFallbackDeletesPartialZipOnAnyThrowable() {
        val source = resolveProjectFile("src/main/java/com/omniformat/app/data/engine/VideoToolbox.kt")
            .readText(Charsets.UTF_8)

        val fallbackStart = source.indexOf("private suspend fun extractFramesViaFfmpegFallback(")
        val fallbackEnd = source.indexOf("suspend fun compressVideo(", startIndex = fallbackStart)
        assertTrue(fallbackStart >= 0 && fallbackEnd > fallbackStart)
        val fallbackBody = source.substring(fallbackStart, fallbackEnd)

        val zipTryIdx = fallbackBody.indexOf("try {\n                ZipOutputStream(")
            .takeIf { it >= 0 }
            ?: fallbackBody.indexOf("try {\r\n                ZipOutputStream(")
        assertTrue(
            "extractFramesViaFfmpegFallback must wrap ZipOutputStream write phase in try/catch",
            zipTryIdx >= 0
        )
        val zipPhase = fallbackBody.substring(zipTryIdx)
        val catchThrowablePattern = Regex("""\}\s*catch\s*\(t:\s*Throwable\)\s*\{\s*outputZip\.delete\(\)\s*throw\s+t\s*\}""")
        assertTrue(
            "extractFramesViaFfmpegFallback must delete partial outputZip on any Throwable during ZipOutputStream writing",
            catchThrowablePattern.containsMatchIn(zipPhase)
        )
    }
}
