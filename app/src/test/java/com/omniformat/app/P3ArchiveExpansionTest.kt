package com.omniformat.app

import com.omniformat.app.data.engine.ArchiveConverter
import com.omniformat.app.data.io.FormatSniffer
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.QualityPreset
import com.omniformat.app.domain.routing.FormatRouter
import kotlinx.coroutines.runBlocking
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import org.apache.commons.compress.compressors.xz.XZCompressorOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipFile

class P3ArchiveExpansionTest {

    @Test
    fun `sniffer and router detect 7Z RAR BZ2 TBZ2 XZ and TXZ`() {
        val dir = Files.createTempDirectory("p3_arch_sniff").toFile()
        try {
            val f7z = File(dir, "pack.7z").apply { writeBytes(byteArrayOf(0x37, 0x7A, 0xBC.toByte(), 0xAF.toByte(), 0x27, 0x1C, 0, 0)) }
            assertEquals(FileFormat.SEVEN_Z, FormatSniffer.detect(f7z, "pack.7z", "application/octet-stream"))

            val fRar = File(dir, "pack.rar").apply { writeBytes(byteArrayOf(0x52, 0x61, 0x72, 0x21, 0x1A, 0x07, 0, 0)) }
            assertEquals(FileFormat.RAR, FormatSniffer.detect(fRar, "pack.rar", "application/octet-stream"))

            val fBz2 = File(dir, "note.txt.bz2").apply {
                BZip2CompressorOutputStream(outputStream()).use { it.write("hello bz2".toByteArray()) }
            }
            assertEquals(FileFormat.BZ2, FormatSniffer.detect(fBz2, "note.txt.bz2", "application/octet-stream"))

            val fTbz2 = File(dir, "bundle.tar.bz2").apply { writeBytes(fBz2.readBytes()) }
            assertEquals(FileFormat.TBZ2, FormatSniffer.detect(fTbz2, "bundle.tar.bz2", "application/octet-stream"))

            val fXz = File(dir, "note.txt.xz").apply {
                XZCompressorOutputStream(outputStream()).use { it.write("hello xz".toByteArray()) }
            }
            assertEquals(FileFormat.XZ, FormatSniffer.detect(fXz, "note.txt.xz", "application/octet-stream"))

            val fTxz = File(dir, "bundle.tar.xz").apply { writeBytes(fXz.readBytes()) }
            assertEquals(FileFormat.TXZ, FormatSniffer.detect(fTxz, "bundle.tar.xz", "application/octet-stream"))

            assertTrue(FileFormat.SEVEN_Z in FormatRouter.targetsFor(FileFormat.RAR))
            assertTrue(FileFormat.TBZ2 in FormatRouter.targetsFor(FileFormat.ZIP))
            assertTrue(FileFormat.TXZ in FormatRouter.targetsFor(FileFormat.ZIP))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `archive converter handles 7Z TBZ2 TXZ and AES encrypted ZIP round trips`() = runBlocking {
        val dir = Files.createTempDirectory("p3_arch_conv").toFile()
        try {
            val converter = ArchiveConverter()
            val srcA = File(dir, "alpha.txt").apply { writeText("Hello 7Z & Encrypted ZIP 世界") }
            val srcB = File(dir, "beta.txt").apply { writeText("Second file payload") }

            // 1. Pack -> 7Z -> Repack to TXZ -> Repack to TBZ2 -> Repack to ZIP
            val out7z = File(dir, "out.7z")
            converter.packFiles(
                sources = listOf(srcA to "docs/alpha.txt", srcB to "beta.txt"),
                targetFormat = FileFormat.SEVEN_Z,
                quality = QualityPreset.RECOMMENDED,
                outputFile = out7z
            ) {}
            assertTrue(out7z.exists() && out7z.length() > 20)

            val outTxz = File(dir, "out.tar.xz")
            converter.repackArchive(out7z, FileFormat.SEVEN_Z, FileFormat.TXZ, QualityPreset.RECOMMENDED, outTxz, "out.7z") {}

            val outTbz2 = File(dir, "out.tar.bz2")
            converter.repackArchive(outTxz, FileFormat.TXZ, FileFormat.TBZ2, QualityPreset.RECOMMENDED, outTbz2, "out.tar.xz") {}

            val outZip = File(dir, "restored.zip")
            converter.repackArchive(outTbz2, FileFormat.TBZ2, FileFormat.ZIP, QualityPreset.RECOMMENDED, outZip, "out.tar.bz2") {}

            ZipFile(outZip).use { zip ->
                val alphaText = zip.getInputStream(zip.getEntry("docs/alpha.txt")).bufferedReader().readText()
                assertEquals("Hello 7Z & Encrypted ZIP 世界", alphaText)
            }

            // 2. AES-256 Encrypted ZIP -> decrypt with password -> plain ZIP
            val encZip = File(dir, "secret.zip")
            converter.packFiles(
                sources = listOf(srcA to "alpha.txt"),
                targetFormat = FileFormat.ZIP,
                quality = QualityPreset.RECOMMENDED,
                outputFile = encZip,
                password = "omni-pass-2026"
            ) {}
            val unlockedTxz = File(dir, "unlocked.tar.xz")
            converter.repackArchive(
                sourceFile = encZip,
                sourceFormat = FileFormat.ZIP,
                targetFormat = FileFormat.TXZ,
                quality = QualityPreset.RECOMMENDED,
                outputFile = unlockedTxz,
                sourceDisplayName = "secret.zip",
                password = "omni-pass-2026"
            ) {}
            val decryptedZip = File(dir, "plain.zip")
            converter.repackArchive(
                sourceFile = unlockedTxz,
                sourceFormat = FileFormat.TXZ,
                targetFormat = FileFormat.ZIP,
                quality = QualityPreset.RECOMMENDED,
                outputFile = decryptedZip,
                sourceDisplayName = "unlocked.tar.xz"
            ) {}
            ZipFile(decryptedZip).use { zip ->
                val restored = zip.getInputStream(zip.getEntry("alpha.txt")).bufferedReader().readText()
                assertEquals("Hello 7Z & Encrypted ZIP 世界", restored)
            }
        } finally {
            dir.deleteRecursively()
        }
    }
}
