package com.omniformat.app.data.engine

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min

/**
 * Minimal read-only Microsoft Compound Binary File Format (`[MS-CFB]` / OLE2) container reader
 * shared by legacy Word (`.doc`), Excel (`.xls`), and PowerPoint (`.ppt`) parsers.
 */
internal class Ole2CompoundFile private constructor(
    private val fileBytes: ByteArray,
    private val entries: List<Entry>,
    private val fat: IntArray,
    private val miniFat: IntArray,
    private val miniContainer: ByteArray,
    private val sectorSize: Int,
    private val miniSectorSize: Int,
    private val miniStreamCutoff: Long
) {
    data class Entry(
        val name: String,
        val type: Int,
        val startSector: Int,
        val streamSize: Long
    )

    fun hasStream(name: String): Boolean = entries.any {
        it.type == DIR_TYPE_STREAM && it.name.equals(name, ignoreCase = true)
    }

    fun readStream(name: String): ByteArray? {
        val entry = entries.firstOrNull {
            it.type == DIR_TYPE_STREAM && it.name.equals(name, ignoreCase = true)
        } ?: return null
        if (entry.startSector < 0 || entry.streamSize <= 0L) return ByteArray(0)
        if (entry.streamSize < miniStreamCutoff && miniContainer.isNotEmpty()) {
            val chain = collectChainSectorIds(miniFat, entry.startSector)
            val targetLen = minOf(
                entry.streamSize.coerceAtLeast(0L),
                chain.size.toLong() * miniSectorSize.toLong(),
                miniContainer.size.toLong()
            ).coerceAtLeast(0L).toInt()
            val out = ByteArray(targetLen)
            var written = 0
            for (miniId in chain) {
                val srcOffsetLong = miniId.toLong() * miniSectorSize.toLong()
                if (srcOffsetLong < 0L || srcOffsetLong >= miniContainer.size.toLong()) break
                val srcOffset = srcOffsetLong.toInt()
                val copyLen = min(min(miniSectorSize, miniContainer.size - srcOffset), targetLen - written)
                if (copyLen <= 0) break
                System.arraycopy(miniContainer, srcOffset, out, written, copyLen)
                written += copyLen
                if (written >= targetLen) break
            }
            return if (written == out.size) out else out.copyOf(written)
        }
        return readFatChainBytes(fileBytes, fat, sectorSize, entry.startSector, entry.streamSize)
    }

    companion object {
        private val OLE2_MAGIC = byteArrayOf(
            0xD0.toByte(), 0xCF.toByte(), 0x11.toByte(), 0xE0.toByte(),
            0xA1.toByte(), 0xB1.toByte(), 0x1A.toByte(), 0xE1.toByte()
        )
        private const val END_OF_CHAIN = -2
        private const val FREE_SECT = -1
        private const val DIR_TYPE_ROOT = 5
        private const val DIR_TYPE_STREAM = 2
        private const val MAX_CHAIN_SECTORS = 262_144
        private const val MAX_PEEK_FAT_SECTORS = 128
        private const val MAX_PEEK_DIR_SECTORS = 64
        internal const val MAX_DIFAT_SECTORS = 256
        internal const val MAX_FAT_SECTORS = 16_384

        /**
         * Lightweight partial reader for format sniffing: reads only the 512-byte header,
         * FAT sectors, and directory chain via [RandomAccessFile] instead of loading up to 32 MB.
         */
        fun peekStreamNames(file: File): Set<String>? = runCatching {
            if (!file.exists() || file.length() < 512L) return null
            RandomAccessFile(file, "r").use { raf ->
                val fileLen = raf.length()
                val header = ByteArray(512)
                raf.readFully(header)
                if (!hasMagic(header)) return null
                val hBuf = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
                val sectorShift = hBuf.getShort(0x1E).toInt() and 0xFFFF
                val sectorSize = 1 shl sectorShift.coerceIn(9, 12)
                val firstDirSector = hBuf.getInt(0x30)
                val firstDifatSector = hBuf.getInt(0x44)
                val numDifatSectors = hBuf.getInt(0x48).coerceIn(0, 64)

                fun readSector(sectId: Int): ByteArray? {
                    if (sectId < 0) return null
                    val off = (sectId.toLong() + 1L) * sectorSize.toLong()
                    if (off < 0L || off + sectorSize > fileLen) return null
                    val out = ByteArray(sectorSize)
                    raf.seek(off)
                    raf.readFully(out)
                    return out
                }

                val fatSectIds = mutableListOf<Int>()
                for (i in 0 until 109) {
                    val sect = hBuf.getInt(0x4C + i * 4)
                    if (sect >= 0) fatSectIds += sect
                }
                var difatSect = firstDifatSector
                var remainingDifat = numDifatSectors
                val seenDifat = HashSet<Int>()
                val entriesPerDifat = (sectorSize / 4) - 1
                while (difatSect >= 0 && remainingDifat > 0 && seenDifat.add(difatSect) && fatSectIds.size < MAX_PEEK_FAT_SECTORS) {
                    val sectBytes = readSector(difatSect) ?: break
                    val sb = ByteBuffer.wrap(sectBytes).order(ByteOrder.LITTLE_ENDIAN)
                    for (i in 0 until entriesPerDifat) {
                        val s = sb.getInt(i * 4)
                        if (s >= 0 && fatSectIds.size < MAX_PEEK_FAT_SECTORS) fatSectIds += s
                    }
                    difatSect = sb.getInt(entriesPerDifat * 4)
                    remainingDifat--
                }

                val perSect = sectorSize / 4
                val fat = IntArray(fatSectIds.size * perSect) { FREE_SECT }
                var fatPos = 0
                for (sectId in fatSectIds) {
                    val sectBytes = readSector(sectId)
                    if (sectBytes == null) {
                        fatPos += perSect
                        continue
                    }
                    val sb = ByteBuffer.wrap(sectBytes).order(ByteOrder.LITTLE_ENDIAN)
                    for (i in 0 until perSect) fat[fatPos++] = sb.getInt(i * 4)
                }

                val names = HashSet<String>()
                val seen = HashSet<Int>()
                var dirSect = firstDirSector
                var count = 0
                while (dirSect >= 0 && count < MAX_PEEK_DIR_SECTORS && seen.add(dirSect)) {
                    val sectBytes = readSector(dirSect) ?: break
                    parseDirectoryEntries(sectBytes, sectorSize).forEach { entry ->
                        if (entry.type == DIR_TYPE_STREAM) names += entry.name.lowercase()
                    }
                    dirSect = if (dirSect in fat.indices) fat[dirSect] else END_OF_CHAIN
                    count++
                }
                names
            }
        }.getOrNull()

        fun hasMagic(bytes: ByteArray): Boolean {
            if (bytes.size < OLE2_MAGIC.size) return false
            for (i in OLE2_MAGIC.indices) {
                if (bytes[i] != OLE2_MAGIC[i]) return false
            }
            return true
        }

        fun open(fileBytes: ByteArray): Ole2CompoundFile? = runCatching {
            if (fileBytes.size < 512 || !hasMagic(fileBytes)) return null
            val buf = ByteBuffer.wrap(fileBytes).order(ByteOrder.LITTLE_ENDIAN)
            val sectorShift = buf.getShort(0x1E).toInt() and 0xFFFF
            val miniSectorShift = buf.getShort(0x20).toInt() and 0xFFFF
            val sectorSize = 1 shl sectorShift.coerceIn(9, 12)
            val miniSectorSize = 1 shl miniSectorShift.coerceIn(5, 8)
            val firstDirSector = buf.getInt(0x30)
            val miniStreamCutoff = buf.getInt(0x38).toLong() and 0xFFFF_FFFFL
            val firstMiniFatSector = buf.getInt(0x3C)
            val firstDifatSector = buf.getInt(0x44)
            val numDifatSectors = buf.getInt(0x48).coerceAtLeast(0)

            val fatSectorIds = collectFatSectorIds(fileBytes, buf, sectorSize, firstDifatSector, numDifatSectors)
            val fat = buildChainTable(fileBytes, buf, sectorSize, fatSectorIds)
            val miniFatSectorIds = collectChainSectorIds(fat, firstMiniFatSector)
            val miniFat = buildChainTable(fileBytes, buf, sectorSize, miniFatSectorIds)

            val dirBytes = readFatChainBytes(fileBytes, fat, sectorSize, firstDirSector)
            val entries = parseDirectoryEntries(dirBytes, sectorSize)
            val rootEntry = entries.firstOrNull { it.type == DIR_TYPE_ROOT }
            val miniContainer = if (rootEntry != null && rootEntry.startSector >= 0) {
                readFatChainBytes(fileBytes, fat, sectorSize, rootEntry.startSector, rootEntry.streamSize)
            } else {
                ByteArray(0)
            }

            Ole2CompoundFile(
                fileBytes = fileBytes,
                entries = entries,
                fat = fat,
                miniFat = miniFat,
                miniContainer = miniContainer,
                sectorSize = sectorSize,
                miniSectorSize = miniSectorSize,
                miniStreamCutoff = miniStreamCutoff
            )
        }.getOrNull()

        internal fun collectFatSectorIds(
            fileBytes: ByteArray,
            buf: ByteBuffer,
            sectorSize: Int,
            firstDifatSector: Int,
            numDifatSectors: Int
        ): List<Int> {
            val ids = mutableListOf<Int>()
            for (i in 0 until 109) {
                val sect = buf.getInt(0x4C + i * 4)
                if (sect >= 0) ids += sect
            }
            var difatSect = firstDifatSector
            var remaining = numDifatSectors.coerceIn(0, MAX_DIFAT_SECTORS)
            val seenDifat = HashSet<Int>()
            val entriesPerDifat = (sectorSize / 4) - 1
            while (difatSect >= 0 && remaining > 0 && seenDifat.add(difatSect) && ids.size < MAX_FAT_SECTORS) {
                val offsetLong = (difatSect.toLong() + 1L) * sectorSize.toLong()
                if (offsetLong < 0L || offsetLong + sectorSize > fileBytes.size.toLong()) break
                val offset = offsetLong.toInt()
                for (i in 0 until entriesPerDifat) {
                    val sect = buf.getInt(offset + i * 4)
                    if (sect >= 0 && ids.size < MAX_FAT_SECTORS) ids += sect
                }
                difatSect = buf.getInt(offset + entriesPerDifat * 4)
                remaining--
            }
            return ids
        }

        private fun buildChainTable(
            fileBytes: ByteArray,
            buf: ByteBuffer,
            sectorSize: Int,
            sectorIds: List<Int>
        ): IntArray {
            val perSect = sectorSize / 4
            val table = IntArray(sectorIds.size * perSect) { FREE_SECT }
            var outIdx = 0
            for (sectId in sectorIds) {
                val offsetLong = (sectId.toLong() + 1L) * sectorSize.toLong()
                if (offsetLong < 0L || offsetLong + sectorSize > fileBytes.size.toLong()) {
                    outIdx += perSect
                    continue
                }
                val offset = offsetLong.toInt()
                for (i in 0 until perSect) {
                    table[outIdx++] = buf.getInt(offset + i * 4)
                }
            }
            return table
        }

        private fun collectChainSectorIds(fat: IntArray, startSector: Int): List<Int> {
            val chain = mutableListOf<Int>()
            val seen = HashSet<Int>()
            var current = startSector
            while (current in fat.indices && current != END_OF_CHAIN && chain.size < MAX_CHAIN_SECTORS && seen.add(current)) {
                chain += current
                current = fat[current]
            }
            return chain
        }

        private fun readFatChainBytes(
            fileBytes: ByteArray,
            fat: IntArray,
            sectorSize: Int,
            startSector: Int,
            limitBytes: Long = Long.MAX_VALUE
        ): ByteArray {
            val chain = collectChainSectorIds(fat, startSector)
            if (chain.isEmpty()) return ByteArray(0)
            val maxWanted = minOf(
                limitBytes.coerceAtLeast(0L),
                chain.size.toLong() * sectorSize.toLong(),
                fileBytes.size.toLong()
            ).coerceAtLeast(0L).toInt()
            val out = ByteArray(maxWanted)
            var written = 0
            for (sectId in chain) {
                val srcOffsetLong = (sectId.toLong() + 1L) * sectorSize.toLong()
                if (srcOffsetLong < 0L || srcOffsetLong >= fileBytes.size.toLong()) break
                val srcOffset = srcOffsetLong.toInt()
                val copyLen = min(min(sectorSize, fileBytes.size - srcOffset), maxWanted - written)
                if (copyLen <= 0) break
                System.arraycopy(fileBytes, srcOffset, out, written, copyLen)
                written += copyLen
                if (written >= maxWanted) break
            }
            return if (written == out.size) out else out.copyOf(written)
        }

        private fun parseDirectoryEntries(dirBytes: ByteArray, sectorSize: Int): List<Entry> {
            val entries = mutableListOf<Entry>()
            val buf = ByteBuffer.wrap(dirBytes).order(ByteOrder.LITTLE_ENDIAN)
            var offset = 0
            while (offset + 128 <= dirBytes.size) {
                val type = dirBytes[offset + 0x42].toInt() and 0xFF
                val nameLen = (buf.getShort(offset + 0x40).toInt() and 0xFFFF).coerceIn(0, 64)
                if (type != 0 && nameLen >= 2) {
                    val name = String(dirBytes, offset, nameLen - 2, Charsets.UTF_16LE).trimEnd('\u0000')
                    val startSector = buf.getInt(offset + 0x74)
                    val lowSize = buf.getInt(offset + 0x78).toLong() and 0xFFFF_FFFFL
                    val highSize = if (sectorSize >= 4096) (buf.getInt(offset + 0x7C).toLong() and 0xFFFF_FFFFL) shl 32 else 0L
                    entries += Entry(name = name, type = type, startSector = startSector, streamSize = lowSize or highSize)
                }
                offset += 128
            }
            return entries
        }
    }
}
