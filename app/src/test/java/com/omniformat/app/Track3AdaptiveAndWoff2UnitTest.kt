package com.omniformat.app

import com.omniformat.app.data.engine.BrotliLiteEncoder
import com.omniformat.app.data.engine.FontConverter
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.QualityPreset
import com.omniformat.app.domain.model.ToolWorkspaceId
import com.omniformat.app.domain.model.spec
import com.omniformat.app.domain.routing.FormatRouter
import com.omniformat.app.ui.components.OmniWindowLayout
import com.omniformat.app.ui.components.resolveAdaptiveCategoryColumns
import com.omniformat.app.ui.components.resolveOmniWindowLayout
import kotlinx.coroutines.runBlocking
import org.brotli.dec.BrotliInputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.util.Random

class Track3AdaptiveAndWoff2UnitTest {

    @get:Rule
    val tmp = TemporaryFolder()

    // ---------------------------------------------------------------- Pillar 1: Foldable / Tablet Adaptive Layout

    @Test
    fun `window layout breakpoints classify phone foldable and tablet accurately`() {
        assertEquals(OmniWindowLayout.COMPACT, resolveOmniWindowLayout(360f))
        assertEquals(OmniWindowLayout.COMPACT, resolveOmniWindowLayout(412f))
        assertEquals(OmniWindowLayout.COMPACT, resolveOmniWindowLayout(599.9f))

        assertEquals(OmniWindowLayout.MEDIUM, resolveOmniWindowLayout(600f))
        assertEquals(OmniWindowLayout.MEDIUM, resolveOmniWindowLayout(720f))
        assertEquals(OmniWindowLayout.MEDIUM, resolveOmniWindowLayout(839.9f))

        assertEquals(OmniWindowLayout.EXPANDED, resolveOmniWindowLayout(840f))
        assertEquals(OmniWindowLayout.EXPANDED, resolveOmniWindowLayout(960f))
        assertEquals(OmniWindowLayout.EXPANDED, resolveOmniWindowLayout(1280f))

        assertEquals(2, resolveAdaptiveCategoryColumns(OmniWindowLayout.COMPACT))
        assertEquals(4, resolveAdaptiveCategoryColumns(OmniWindowLayout.MEDIUM))
        assertEquals(2, resolveAdaptiveCategoryColumns(OmniWindowLayout.EXPANDED))
    }

    // ---------------------------------------------------------------- Pillar 2: Pure-Kotlin RFC 7932 Brotli Encoder

    private fun brotliDecode(compressed: ByteArray): ByteArray =
        BrotliInputStream(ByteArrayInputStream(compressed)).use { it.readBytes() }

    @Test
    fun `BrotliLiteEncoder roundtrips empty tiny repetitive and CJK buffers bit-exact`() {
        val cases = listOf(
            "empty" to ByteArray(0),
            "single_byte" to byteArrayOf(0x42),
            "two_bytes" to byteArrayOf(0x01, 0x02),
            "three_symbols" to "ABACABABACABABACAB".toByteArray(),
            "four_symbols" to "ABCDABCDABCDABCDABCD".toByteArray(),
            "single_repeated_symbol" to ByteArray(4096) { 0x5A },
            "short_ascii" to "OmniFormat offline WOFF2 encoder test!".toByteArray(),
            "cjk_text" to "离线格式转换，支持真无损 WOFF2 字体压缩与双向互转。".repeat(40).toByteArray(Charsets.UTF_8)
        )

        for ((label, raw) in cases) {
            for (effort in listOf(1, 5, 9)) {
                val compressed = BrotliLiteEncoder.compress(raw, effort = effort)
                val decoded = brotliDecode(compressed)
                assertArrayEquals("Mismatch on $label (effort=$effort)", raw, decoded)
            }
        }
    }

    @Test
    fun `BrotliLiteEncoder achieves strong compression on structured font-like binary data`() {
        // Structured binary payload simulating SFNT tables (repeated 16-bit/32-bit patterns + name strings)
        val payload = buildString {
            repeat(500) { idx ->
                append("OmniFormat-GlyphTable-Entry-")
                append((idx % 16).toString().padStart(2, '0'))
                append("::00112233445566778899AABBCCDD\n")
            }
        }.toByteArray(Charsets.UTF_8)

        val compressed = BrotliLiteEncoder.compress(payload, effort = 5)
        val decoded = brotliDecode(compressed)
        assertArrayEquals(payload, decoded)
        assertTrue(
            "Expected strong Brotli compression (<20% of raw), got ${compressed.size}/${payload.size}",
            compressed.size < payload.size / 5
        )
    }

    @Test
    fun `BrotliLiteEncoder handles incompressible random bytes and multi-meta-block streams safely`() {
        val rng = Random(20260329L)
        // Random incompressible 75 KB buffer (> 65,536 -> spans 2 meta-blocks, triggers uncompressed fallback)
        val randomBytes = ByteArray(75_000).also { rng.nextBytes(it) }
        val compressedRandom = BrotliLiteEncoder.compress(randomBytes, effort = 5)
        assertArrayEquals(randomBytes, brotliDecode(compressedRandom))
        // Uncompressed fallback guarantees near-zero bloat (< 32 bytes total header overhead)
        assertTrue(
            "Random buffer should not bloat: raw=${randomBytes.size}, comp=${compressedRandom.size}",
            compressedRandom.size <= randomBytes.size + 32
        )

        // Multi-meta-block mixed payload (150 KB: structured + random + structured, spans 3 meta-blocks)
        val partA = "GLYPH_CONTOUR_HEADER_0001_0002_0003_".repeat(1600).toByteArray()
        val partB = ByteArray(40_000).also { rng.nextBytes(it) }
        val partC = "END_SFNT_CMAP_SEGMENT_AABBCCDD_".repeat(1700).toByteArray()
        val mixed = partA + partB + partC
        val compressedMixed = BrotliLiteEncoder.compress(mixed, effort = 5)
        assertArrayEquals(mixed, brotliDecode(compressedMixed))
        assertTrue(
            "Mixed multi-chunk stream should shrink significantly: comp=${compressedMixed.size} vs raw=${mixed.size}",
            compressedMixed.size < mixed.size * 0.55
        )
    }

    @Test
    fun `BrotliLiteEncoder handles flat 256-symbol uniform distribution without CL tree ambiguity`() {
        // Every byte value 0..255 appears an equal number of times -> flat length-8 literal Huffman tree (single CL symbol `8`)
        val flat = ByteArray(256 * 20) { (it and 0xFF).toByte() }
        val compressed = BrotliLiteEncoder.compress(flat, effort = 5)
        assertArrayEquals(flat, brotliDecode(compressed))
    }

    // ---------------------------------------------------------------- Pillar 2: WOFF2 Reverse Encoding & Routing

    @Test
    fun `FontConverter encodes valid WOFF2 and roundtrips TTF OTF WOFF to WOFF2 losslessly`() = runBlocking {
        val converter = FontConverter()
        val origTtf = buildRichSyntheticSfnt(converter, FontConverter.SFNT_TRUETYPE)
        val origOtf = buildRichSyntheticSfnt(converter, FontConverter.SFNT_OTTO)

        val ttfFile = tmp.newFile("demo.ttf").apply { writeBytes(origTtf) }
        val woff2File = tmp.newFile("demo.woff2")
        val backTtfFile = tmp.newFile("demo_back.ttf")
        val woffFile = tmp.newFile("demo.woff")
        val woffToWoff2File = tmp.newFile("from_woff.woff2")

        // 1. TTF -> WOFF2
        converter.convert(ttfFile, FileFormat.TTF, FileFormat.WOFF2, QualityPreset.RECOMMENDED, woff2File) {}
        val woff2Bytes = woff2File.readBytes()
        assertEquals("wOF2", String(woff2Bytes, 0, 4, Charsets.ISO_8859_1))
        assertEquals(0, woff2Bytes.size % 4)
        assertTrue(
            "WOFF2 should compress synthetic TTF significantly: woff2=${woff2Bytes.size} vs ttf=${origTtf.size}",
            woff2Bytes.size < origTtf.size / 2
        )

        // 2. WOFF2 -> TTF (bit-exact SFNT table equality)
        converter.convert(woff2File, FileFormat.WOFF2, FileFormat.TTF, QualityPreset.LOSSLESS, backTtfFile) {}
        val origParsed = converter.parseSfnt(origTtf)
        val backParsed = converter.parseSfnt(backTtfFile.readBytes())
        assertEquals(origParsed.flavor, backParsed.flavor)
        assertEquals(origParsed.tables.keys, backParsed.tables.keys)
        for ((tag, expectedData) in origParsed.tables) {
            assertArrayEquals("Table $tag mismatch after TTF->WOFF2->TTF", expectedData, backParsed.tables[tag])
        }

        // 3. WOFF -> WOFF2 -> TTF
        converter.convert(ttfFile, FileFormat.TTF, FileFormat.WOFF, QualityPreset.RECOMMENDED, woffFile) {}
        converter.convert(woffFile, FileFormat.WOFF, FileFormat.WOFF2, QualityPreset.LOSSLESS, woffToWoff2File) {}
        assertEquals("wOF2", String(woffToWoff2File.readBytes(), 0, 4, Charsets.ISO_8859_1))
        val decodedFromWoff2 = converter.decodeWoff2(woffToWoff2File.readBytes())
        assertArrayEquals(origParsed.tables["glyf"], decodedFromWoff2.tables["glyf"])
        assertArrayEquals(origParsed.tables["loca"], decodedFromWoff2.tables["loca"])
        assertArrayEquals(origParsed.tables["CUST"], decodedFromWoff2.tables["CUST"])

        // 4. OTF -> WOFF2 -> OTF
        val otfFile = tmp.newFile("demo.otf").apply { writeBytes(origOtf) }
        val otfWoff2 = tmp.newFile("demo_otf.woff2")
        converter.convert(otfFile, FileFormat.OTF, FileFormat.WOFF2, QualityPreset.FAST_COMPRESS, otfWoff2) {}
        val decodedOtf = converter.decodeWoff2(otfWoff2.readBytes(), preferCff = true)
        assertEquals(FontConverter.SFNT_OTTO, decodedOtf.flavor)
        assertArrayEquals(converter.parseSfnt(origOtf).tables["CFF "], decodedOtf.tables["CFF "])

        // 5. Bidirectional FormatRouter & ToolWorkspace check
        assertTrue(FileFormat.WOFF2 in FormatRouter.targetsFor(FileFormat.TTF))
        assertTrue(FileFormat.WOFF2 in FormatRouter.targetsFor(FileFormat.OTF))
        assertTrue(FileFormat.WOFF2 in FormatRouter.targetsFor(FileFormat.WOFF))
        assertTrue(FileFormat.WOFF2 in FormatRouter.targetsFor(FileFormat.TTC))
        assertEquals(FileFormat.WOFF2, ToolWorkspaceId.CATEGORY_FONT.spec().defaultTarget)
    }

    private fun buildRichSyntheticSfnt(converter: FontConverter, flavor: Int): ByteArray {
        val head = ByteArray(54).apply {
            this[1] = 1; this[5] = 2 // version 1.0, fontRevision 2.0
            this[12] = 0x5F; this[13] = 0x0F; this[14] = 0x3C; this[15] = 0xF5.toByte()
        }
        val glyf = ByteArray(4096) { idx -> ((idx / 4) and 0x1F).toByte() }
        val loca = ByteArray(512) { idx -> ((idx * 2) and 0xFF).toByte() }
        val hmtx = ByteArray(512) { idx -> (if (idx % 4 < 2) 0x02 else 0x00).toByte() }
        val name = "OmniFormat WOFF2 Pure Kotlin Encoder 2026 — ".repeat(64).toByteArray(Charsets.UTF_8)
        val customUnknownTag = "CUSTOM_NON_STANDARD_FONT_TABLE_PAYLOAD_".repeat(32).toByteArray(Charsets.UTF_8)

        val tables = linkedMapOf(
            "head" to head,
            "name" to name,
            "hmtx" to hmtx,
            "CUST" to customUnknownTag // Exercises tagIndex == 63 (arbitrary 4-byte tag)
        )
        if (flavor == FontConverter.SFNT_TRUETYPE) {
            tables["glyf"] = glyf // Exercises transformVersion == 3 (null transform)
            tables["loca"] = loca
        } else {
            tables["CFF "] = ByteArray(2048) { idx -> ((idx % 24) + 32).toByte() }
        }
        return converter.encodeSfnt(FontConverter.SfntFont(flavor = flavor, tables = tables))
    }
}
