package com.omniformat.app

import com.omniformat.app.data.engine.FontConverter
import com.omniformat.app.data.engine.OcrLayoutBuilder
import com.omniformat.app.data.engine.OfflineOcrEngine
import com.omniformat.app.data.io.FormatSniffer
import com.omniformat.app.domain.model.AppLanguage
import com.omniformat.app.domain.model.ConversionTask
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.MediaCategory
import com.omniformat.app.domain.model.OcrScript
import com.omniformat.app.domain.model.OutputNameTemplate
import com.omniformat.app.domain.model.QualityPreset
import com.omniformat.app.domain.model.TaskStatus
import com.omniformat.app.domain.model.ToolWorkspaceId
import com.omniformat.app.domain.model.spec
import com.omniformat.app.domain.routing.FormatRouter
import com.omniformat.app.ui.components.QualityUiMode
import com.omniformat.app.ui.components.resolveQualityUiMode
import com.omniformat.app.ui.home.HomeHistoryFilter
import com.omniformat.app.ui.home.filterRecentTasks
import com.omniformat.app.ui.theme.stringsForLanguage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File

class PackageBCFeatureTest {

    @get:Rule
    val tmp = TemporaryFolder()

    // ---------------------------------------------------------------- B1: Font Engine & Routing

    @Test
    fun `B1 font magic sniffing distinguishes TTF OTF WOFF WOFF2 TTC without colliding with ICO`() {
        assertEquals(93, FileFormat.entries.size)
        assertTrue(MediaCategory.FONT in MediaCategory.entries)

        val converter = FontConverter()
        val ttfBytes = buildMinimalSfnt(converter, FontConverter.SFNT_TRUETYPE)
        val otfBytes = buildMinimalSfnt(converter, FontConverter.SFNT_OTTO)
        val woffBytes = converter.encodeWoff1(converter.parseSfnt(ttfBytes), QualityPreset.RECOMMENDED)
        val ttcBytes = buildMinimalTtc(ttfBytes, otfBytes)
        val woff2Magic = "wOF2".toByteArray(Charsets.ISO_8859_1) + ByteArray(48)

        assertEquals(FileFormat.TTF, FormatSniffer.detectFromMagic(ttfBytes))
        assertEquals(FileFormat.OTF, FormatSniffer.detectFromMagic(otfBytes))
        assertEquals(FileFormat.WOFF, FormatSniffer.detectFromMagic(woffBytes))
        assertEquals(FileFormat.WOFF2, FormatSniffer.detectFromMagic(woff2Magic))
        assertEquals(FileFormat.TTC, FormatSniffer.detectFromMagic(ttcBytes))

        // ICO header (00 00 01 00, 1 image) must NEVER be misidentified as TTF
        val icoHeader = ByteArray(16).apply {
            this[2] = 1; this[4] = 1
        }
        assertEquals(FileFormat.ICO, FormatSniffer.detectFromMagic(icoHeader))

        // Router & workspace checks (bidirectional WOFF2 enabled in Track 3)
        assertEquals(listOf(FileFormat.WOFF2, FileFormat.WOFF), FormatRouter.targetsFor(FileFormat.TTF))
        assertEquals(listOf(FileFormat.WOFF2, FileFormat.WOFF), FormatRouter.targetsFor(FileFormat.OTF))
        assertEquals(listOf(FileFormat.WOFF2, FileFormat.TTF, FileFormat.OTF), FormatRouter.targetsFor(FileFormat.WOFF))
        assertEquals(listOf(FileFormat.TTF, FileFormat.OTF, FileFormat.WOFF), FormatRouter.targetsFor(FileFormat.WOFF2))
        assertEquals(listOf(FileFormat.TTF, FileFormat.OTF, FileFormat.WOFF2, FileFormat.WOFF), FormatRouter.targetsFor(FileFormat.TTC))
        assertTrue(ToolWorkspaceId.CATEGORY_FONT.spec().accepts(FileFormat.WOFF2))
        assertEquals(QualityUiMode.ARCHIVE, resolveQualityUiMode(FileFormat.WOFF, isExtractArchive = false, hasImageSlider = false))
        assertEquals(QualityUiMode.HIDDEN, resolveQualityUiMode(FileFormat.TTF, isExtractArchive = false, hasImageSlider = false))
    }

    @Test
    fun `B1 TTF to WOFF to TTF roundtrip and TTC multi-face extraction are lossless`() = runBlocking {
        val converter = FontConverter()
        val origTtfBytes = buildMinimalSfnt(converter, FontConverter.SFNT_TRUETYPE)
        val origOtfBytes = buildMinimalSfnt(converter, FontConverter.SFNT_OTTO)

        val ttfFile = tmp.newFile("sample.ttf").apply { writeBytes(origTtfBytes) }
        val woffFile = tmp.newFile("sample.woff")
        val backTtfFile = tmp.newFile("back.ttf")

        converter.convert(ttfFile, FileFormat.TTF, FileFormat.WOFF, QualityPreset.RECOMMENDED, woffFile) {}
        assertEquals("wOFF", String(woffFile.readBytes(), 0, 4, Charsets.ISO_8859_1))

        converter.convert(woffFile, FileFormat.WOFF, FileFormat.TTF, QualityPreset.LOSSLESS, backTtfFile) {}
        val parsedOrig = converter.parseSfnt(origTtfBytes)
        val parsedBack = converter.parseSfnt(backTtfFile.readBytes())
        assertEquals(parsedOrig.flavor, parsedBack.flavor)
        assertEquals(parsedOrig.tables.keys, parsedBack.tables.keys)
        for ((tag, data) in parsedOrig.tables) {
            assertArrayEquals("Table $tag bytes differ after WOFF roundtrip", data, parsedBack.tables[tag])
        }

        // TTC containing face 0 (TTF) and face 1 (OTF/CFF) picks matching flavor per targetFormat
        val ttcFile = tmp.newFile("combo.ttc").apply { writeBytes(buildMinimalTtc(origTtfBytes, origOtfBytes)) }
        val extractedOtf = tmp.newFile("face_cff.otf")
        val extractedTtf = tmp.newFile("face_tt.ttf")
        converter.convert(ttcFile, FileFormat.TTC, FileFormat.OTF, QualityPreset.RECOMMENDED, extractedOtf) {}
        converter.convert(ttcFile, FileFormat.TTC, FileFormat.TTF, QualityPreset.RECOMMENDED, extractedTtf) {}

        assertEquals(FontConverter.SFNT_OTTO, converter.parseSfnt(extractedOtf.readBytes()).flavor)
        assertEquals(FontConverter.SFNT_TRUETYPE, converter.parseSfnt(extractedTtf.readBytes()).flavor)
    }

    // ---------------------------------------------------------------- B2: Multi-Script OCR Rules

    @Test
    fun `B2 Japanese preserves half-width Katakana while Chinese strips stroke artifacts and Korean keeps spaces`() {
        val mixedWithHalfKana = "ﾃｽﾄ日本語OCR"
        assertEquals("日本語OCR", OcrLayoutBuilder.sanitizeOcrLineText(mixedWithHalfKana, stripHalfWidthKatakana = true))
        assertEquals("ﾃｽﾄ日本語OCR", OcrLayoutBuilder.sanitizeOcrLineText(mixedWithHalfKana, stripHalfWidthKatakana = false))

        // Japanese page result preserves half-width Katakana end-to-end
        val jpPage = OcrLayoutBuilder.OcrPageResult(
            pageIndex = 0,
            widthPx = 800,
            heightPx = 600,
            lines = listOf(OcrLayoutBuilder.OcrLine("ﾃｽﾄ入力", 40f, 40f, 300f, 80f)),
            stripHalfWidthKatakana = false
        )
        assertEquals("ﾃｽﾄ入力", OcrLayoutBuilder.buildPlainText(listOf(jpPage)))

        // Readable text scorer gives full weight to Japanese Kana and Korean Hangul
        val jpScore = OfflineOcrEngine.scoreReadableText(listOf(OcrLayoutBuilder.OcrLine("オフライン認識", 0f, 0f, 100f, 30f)))
        val krScore = OfflineOcrEngine.scoreReadableText(listOf(OcrLayoutBuilder.OcrLine("오프라인 인식", 0f, 0f, 100f, 30f)))
        assertTrue("Japanese Kana should score >= 18, got $jpScore", jpScore >= 18)
        assertTrue("Korean Hangul should score >= 18, got $krScore", krScore >= 18)
        assertEquals(3, OcrScript.entries.size)
    }

    // ---------------------------------------------------------------- C1: Home History Filter

    @Test
    fun `C1 filterRecentTasks filters by category bucket and search query`() {
        val tasks = listOf(
            fakeTask("1", "podcast.wav", FileFormat.WAV, FileFormat.MP3, "podcast_clean"),
            fakeTask("2", "contract.pdf", FileFormat.PDF, FileFormat.DOCX, "contract_2026"),
            fakeTask("3", "Roboto.ttf", FileFormat.TTF, FileFormat.WOFF, "Roboto_web"),
            fakeTask("4", "config.json", FileFormat.JSON, FileFormat.YAML, "app_cfg"),
            fakeTask("5", "movie_sub.srt", FileFormat.SRT, FileFormat.VTT, "movie_sub")
        )

        assertEquals(5, filterRecentTasks(tasks, "", HomeHistoryFilter.ALL).size)
        assertEquals(listOf("1"), filterRecentTasks(tasks, "", HomeHistoryFilter.AUDIO).map { it.id })
        assertEquals(listOf("2"), filterRecentTasks(tasks, "", HomeHistoryFilter.DOCUMENT).map { it.id })
        assertEquals(listOf("3"), filterRecentTasks(tasks, "", HomeHistoryFilter.FONT).map { it.id })
        assertEquals(listOf("4", "5"), filterRecentTasks(tasks, "", HomeHistoryFilter.OTHER).map { it.id })

        // Query matches outputBaseName, sourceName, and format label case-insensitively
        assertEquals(listOf("3"), filterRecentTasks(tasks, "woff", HomeHistoryFilter.ALL).map { it.id })
        assertEquals(listOf("2"), filterRecentTasks(tasks, "2026", HomeHistoryFilter.DOCUMENT).map { it.id })
        assertTrue(filterRecentTasks(tasks, "2026", HomeHistoryFilter.AUDIO).isEmpty())
    }

    // ---------------------------------------------------------------- C2: Batch Output Filename Templates

    @Test
    fun `C2 OutputNameTemplate expands tokens, pads index, sanitizes illegal chars, and preserves legacy prefix`() {
        // Template with all 4 tokens
        assertEquals(
            "report_01_20261214_pdf",
            OutputNameTemplate.resolveBaseName(
                templateOrCustomName = "{name}_{index}_{date}_{ext}",
                originalDisplayName = "report.docx",
                targetFormat = FileFormat.PDF,
                indexOneBased = 1,
                totalCount = 5,
                dateStamp = "20261214"
            )
        )

        // 3-digit zero padding for >= 100 files + compound .tar.gz stripping
        assertEquals(
            "007_backup_20261214",
            OutputNameTemplate.resolveBaseName(
                templateOrCustomName = "{index}_{name}_{date}",
                originalDisplayName = "backup.tar.gz",
                targetFormat = FileFormat.ZIP,
                indexOneBased = 7,
                totalCount = 120,
                dateStamp = "20261214"
            )
        )

        // Plain prefix (no tokens) keeps backwards-compatible `${prefix}_${origBase}` in batch mode
        assertEquals(
            "合同_报价单",
            OutputNameTemplate.resolveBaseName(
                templateOrCustomName = "合同",
                originalDisplayName = "报价单.pdf",
                targetFormat = FileFormat.DOCX,
                indexOneBased = 2,
                totalCount = 3,
                dateStamp = "20261214"
            )
        )

        // Single file plain custom name replaces base name directly
        assertEquals(
            "final_doc",
            OutputNameTemplate.resolveBaseName(
                templateOrCustomName = "final_doc",
                originalDisplayName = "draft.pdf",
                targetFormat = FileFormat.DOCX,
                indexOneBased = 1,
                totalCount = 1
            )
        )

        // Illegal filesystem characters sanitized cleanly
        assertEquals(
            "a_b_c_01",
            OutputNameTemplate.resolveBaseName(
                templateOrCustomName = "a/b:c*_{index}",
                originalDisplayName = "x.png",
                targetFormat = FileFormat.JPG,
                indexOneBased = 1,
                totalCount = 2
            )
        )

        // Preview & appendToken helper
        assertEquals(
            "photo_01.jpg",
            OutputNameTemplate.previewFirstOutput("{name}_{index}", "photo.png", FileFormat.JPG, totalCount = 4, dateStamp = "20261214")
        )
        assertEquals("{name}_{index}", OutputNameTemplate.appendToken("", OutputNameTemplate.TOKEN_INDEX))
        assertEquals("{name}_{index}_{date}", OutputNameTemplate.appendToken("{name}_{index}", OutputNameTemplate.TOKEN_DATE))
    }

    @Test
    fun `all 5 languages provide complete B1 B2 C1 C2 strings`() {
        for (lang in AppLanguage.entries) {
            val s = stringsForLanguage(lang)
            assertTrue("${lang.name} missing categoryFont", s.categoryLabel(MediaCategory.FONT).isNotBlank())
            assertTrue("${lang.name} missing toolsFontTitle", s.workflowExtras.toolsFontTitle.isNotBlank())
            assertTrue("${lang.name} missing ocrScriptJapanese", s.ocrScriptLabel(OcrScript.JAPANESE).isNotBlank())
            assertTrue("${lang.name} missing ocrScriptKorean", s.ocrScriptLabel(OcrScript.KOREAN).isNotBlank())
            assertTrue("${lang.name} missing historySearchPlaceholder", s.workflowExtras.historySearchPlaceholder.isNotBlank())
            assertTrue("${lang.name} missing batchTemplatePreviewLabel", s.workflowExtras.batchTemplatePreviewLabel.isNotBlank())
        }
    }

    // ---------------------------------------------------------------- Helpers

    private fun buildMinimalSfnt(converter: FontConverter, flavor: Int): ByteArray {
        val head = ByteArray(54).apply {
            // version 1.0, magicNumber = 0x5F0F3CF5 at offset 12
            this[1] = 1
            this[12] = 0x5F; this[13] = 0x0F; this[14] = 0x3C; this[15] = 0xF5.toByte()
            this[18] = 0x04; this[19] = 0x00 // unitsPerEm = 1024
        }
        val maxp = ByteArray(32).apply { this[1] = 1; this[5] = 1 }
        val name = "OmniFormat Test Font Payload 2026".repeat(8).toByteArray(Charsets.UTF_8)
        val tables = linkedMapOf(
            "head" to head,
            "maxp" to maxp,
            "name" to name
        )
        return converter.encodeSfnt(FontConverter.SfntFont(flavor = flavor, tables = tables))
    }

    private fun buildMinimalTtc(face0: ByteArray, face1: ByteArray): ByteArray {
        val headerSize = 12 + 2 * 4 // ttcf + version(4) + numFonts(4) + 2 offsets(8)
        val out = ByteArrayOutputStream()
        fun writeU32(v: Int) {
            out.write((v ushr 24) and 0xFF)
            out.write((v ushr 16) and 0xFF)
            out.write((v ushr 8) and 0xFF)
            out.write(v and 0xFF)
        }
        // Rewrite each face's table offsets relative to its position inside the TTC
        val f0Off = headerSize
        val f1Off = headerSize + face0.size
        fun relocateSfnt(sfnt: ByteArray, baseOffset: Int): ByteArray {
            val copy = sfnt.copyOf()
            val numTables = ((copy[4].toInt() and 0xFF) shl 8) or (copy[5].toInt() and 0xFF)
            for (i in 0 until numTables) {
                val rec = 12 + i * 16 + 8
                val oldOff = ((copy[rec].toInt() and 0xFF) shl 24) or
                    ((copy[rec + 1].toInt() and 0xFF) shl 16) or
                    ((copy[rec + 2].toInt() and 0xFF) shl 8) or
                    (copy[rec + 3].toInt() and 0xFF)
                val newOff = oldOff + baseOffset
                copy[rec] = ((newOff ushr 24) and 0xFF).toByte()
                copy[rec + 1] = ((newOff ushr 16) and 0xFF).toByte()
                copy[rec + 2] = ((newOff ushr 8) and 0xFF).toByte()
                copy[rec + 3] = (newOff and 0xFF).toByte()
            }
            return copy
        }
        out.write("ttcf".toByteArray(Charsets.ISO_8859_1))
        writeU32(0x00010000)
        writeU32(2)
        writeU32(f0Off)
        writeU32(f1Off)
        out.write(relocateSfnt(face0, f0Off))
        out.write(relocateSfnt(face1, f1Off))
        return out.toByteArray()
    }

    private fun fakeTask(
        id: String,
        sourceName: String,
        source: FileFormat,
        target: FileFormat,
        outputBaseName: String
    ) = ConversionTask(
        id = id,
        sourceName = sourceName,
        sourceFormat = source,
        targetFormat = target,
        quality = QualityPreset.RECOMMENDED,
        fileSizeText = "12 KB",
        progress = 1f,
        status = TaskStatus.COMPLETED,
        outputDisplayPath = "Download/OmniFormat/$outputBaseName.${target.extension}",
        timestampText = "15:00",
        outputBaseName = outputBaseName
    )
}
