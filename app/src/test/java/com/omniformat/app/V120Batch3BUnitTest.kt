package com.omniformat.app

import com.omniformat.app.data.engine.OfflineBackupEngine
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class V120Batch3BUnitTest {

    @Test
    fun backupEntryWhitelist_allowsOnlyManifestAndSafeSignaturePngs() {
        assertTrue(OfflineBackupEngine.isValidBackupEntryPath("manifest.json"))
        assertTrue(OfflineBackupEngine.isValidBackupEntryPath("signatures/sig_1700000_a1b2c3.png"))
        assertTrue(OfflineBackupEngine.isValidBackupEntryPath("signatures/my-sig_01.png"))

        // Zip-Slip & path traversal attacks
        assertFalse(OfflineBackupEngine.isValidBackupEntryPath("../manifest.json"))
        assertFalse(OfflineBackupEngine.isValidBackupEntryPath("signatures/../../evil.png"))
        assertFalse(OfflineBackupEngine.isValidBackupEntryPath("signatures\\sig_01.png"))
        assertFalse(OfflineBackupEngine.isValidBackupEntryPath("/manifest.json"))
        assertFalse(OfflineBackupEngine.isValidBackupEntryPath("signatures/sub/sig_01.png"))

        // Disallowed file types & arbitrary entries
        assertFalse(OfflineBackupEngine.isValidBackupEntryPath("signatures/sig_01.jpg"))
        assertFalse(OfflineBackupEngine.isValidBackupEntryPath("signatures/sig 01.png"))
        assertFalse(OfflineBackupEngine.isValidBackupEntryPath("evil.dex"))
        assertFalse(OfflineBackupEngine.isValidBackupEntryPath(""))
        assertFalse(OfflineBackupEngine.isValidBackupEntryPath("signatures/" + "a".repeat(60) + ".png"))
    }

    @Test
    fun pngMagicHeader_distinguishesRealPngFromSpoofedPayloads() {
        val validPng = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
            0x00, 0x00, 0x00, 0x0D
        )
        assertTrue(OfflineBackupEngine.hasPngMagicHeader(validPng))
        assertFalse(OfflineBackupEngine.hasPngMagicHeader(ByteArray(0)))
        assertFalse(OfflineBackupEngine.hasPngMagicHeader(byteArrayOf(0x89.toByte(), 0x50, 0x4E)))
        assertFalse(OfflineBackupEngine.hasPngMagicHeader(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0, 0, 0, 0)))
        assertFalse(OfflineBackupEngine.hasPngMagicHeader("NOT_A_PNG_FILE".toByteArray()))
    }
}
