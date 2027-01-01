package com.omniformat.app

import com.omniformat.app.domain.model.ConversionPipeline
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.PipelineInputDomain
import com.omniformat.app.domain.model.PipelineStep
import com.omniformat.app.domain.model.PipelineStepKind
import com.omniformat.app.ui.components.resolveNextPipelinesForFormat
import com.omniformat.app.ui.components.resolveQuickSharePipelines
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for v1.2.1 flow handoff matching rules:
 * - [resolveQuickSharePipelines]
 * - [resolveNextPipelinesForFormat]
 */
class V121FlowHandoffUnitTest {

    private fun customImagePipeline(id: String, name: String = id) = ConversionPipeline(
        id = id,
        name = name,
        builtInKey = null,
        inputDomain = PipelineInputDomain.IMAGE,
        steps = listOf(
            PipelineStep(kind = PipelineStepKind.IMAGE_WATERMARK, targetFormat = FileFormat.JPG),
            PipelineStep(kind = PipelineStepKind.IMAGE_COMPRESS_KB, targetFormat = FileFormat.JPG)
        )
    )

    private fun customPdfPipeline(id: String, name: String = id) = ConversionPipeline(
        id = id,
        name = name,
        builtInKey = null,
        inputDomain = PipelineInputDomain.PDF,
        steps = listOf(
            PipelineStep(kind = PipelineStepKind.PDF_PAGE_NUMBER, targetFormat = FileFormat.PDF),
            PipelineStep(kind = PipelineStepKind.PDF_COMPRESS, targetFormat = FileFormat.PDF)
        )
    )

    private fun customDocPipeline(id: String, name: String = id) = ConversionPipeline(
        id = id,
        name = name,
        builtInKey = null,
        inputDomain = PipelineInputDomain.DOCUMENT,
        steps = listOf(
            PipelineStep(kind = PipelineStepKind.DOC_TO_PDF, targetFormat = FileFormat.PDF),
            PipelineStep(kind = PipelineStepKind.PDF_COMPRESS, targetFormat = FileFormat.PDF)
        )
    )

    private fun customVideoPipeline(id: String, name: String = id) = ConversionPipeline(
        id = id,
        name = name,
        builtInKey = null,
        inputDomain = PipelineInputDomain.VIDEO,
        steps = listOf(
            PipelineStep(kind = PipelineStepKind.VIDEO_COMPRESS, targetFormat = FileFormat.MP4),
            PipelineStep(kind = PipelineStepKind.VIDEO_MUTE, targetFormat = FileFormat.MP4)
        )
    )

    private fun customAudioPipeline(id: String, name: String = id) = ConversionPipeline(
        id = id,
        name = name,
        builtInKey = null,
        inputDomain = PipelineInputDomain.AUDIO,
        steps = listOf(
            PipelineStep(kind = PipelineStepKind.AUDIO_ENHANCE, targetFormat = FileFormat.MP3),
            PipelineStep(kind = PipelineStepKind.SCRUB_METADATA)
        )
    )

    private val allFiveDomainPipelines: List<ConversionPipeline> by lazy {
        ConversionPipeline.BUILT_IN_PIPELINES + listOf(
            customImagePipeline("custom_img_1"),
            customPdfPipeline("custom_pdf_1"),
            customDocPipeline("custom_doc_1"),
            customVideoPipeline("custom_vid_1"),
            customAudioPipeline("custom_aud_1")
        )
    }

    @Test
    fun quickShare_emptyInputsAndNonPositiveMaxCount_returnEmpty() {
        assertTrue(resolveQuickSharePipelines(emptyList(), allFiveDomainPipelines).isEmpty())
        assertTrue(resolveQuickSharePipelines(listOf(FileFormat.PNG), emptyList()).isEmpty())
        assertTrue(resolveQuickSharePipelines(listOf(FileFormat.PNG), allFiveDomainPipelines, maxCount = 0).isEmpty())
        assertTrue(resolveQuickSharePipelines(listOf(FileFormat.PNG), allFiveDomainPipelines, maxCount = -3).isEmpty())
    }

    @Test
    fun quickShare_singleFileMatchesAllFiveDomains() {
        val domainSamples = mapOf(
            FileFormat.PNG to PipelineInputDomain.IMAGE,
            FileFormat.PDF to PipelineInputDomain.PDF,
            FileFormat.DOCX to PipelineInputDomain.DOCUMENT,
            FileFormat.MP4 to PipelineInputDomain.VIDEO,
            FileFormat.MP3 to PipelineInputDomain.AUDIO
        )
        domainSamples.forEach { (format, expectedDomain) ->
            val matched = resolveQuickSharePipelines(listOf(format), allFiveDomainPipelines)
            assertTrue("Expected at least one pipeline for $format", matched.isNotEmpty())
            assertTrue(
                "All matched pipelines for $format must accept $format and belong to $expectedDomain",
                matched.all { it.acceptsInitialFormat(format) && it.inputDomain == expectedDomain }
            )
        }
        // Unsupported formats (LIVP, ZIP, JSON) yield no matches
        assertTrue(resolveQuickSharePipelines(listOf(FileFormat.LIVP), allFiveDomainPipelines).isEmpty())
        assertTrue(resolveQuickSharePipelines(listOf(FileFormat.ZIP), allFiveDomainPipelines).isEmpty())
        assertTrue(resolveQuickSharePipelines(listOf(FileFormat.JSON), allFiveDomainPipelines).isEmpty())
    }

    @Test
    fun quickShare_multiFileHomogeneousAllowed_mixedBatchBlocked() {
        // Homogeneous multi-file batches match cleanly
        val imgBatch = resolveQuickSharePipelines(listOf(FileFormat.PNG, FileFormat.JPG), allFiveDomainPipelines)
        assertTrue(imgBatch.isNotEmpty())
        assertTrue(imgBatch.all { it.acceptsInitialFormat(FileFormat.PNG) && it.acceptsInitialFormat(FileFormat.JPG) })

        val docBatch = resolveQuickSharePipelines(listOf(FileFormat.DOCX, FileFormat.TXT), allFiveDomainPipelines)
        assertEquals(listOf("custom_doc_1"), docBatch.map { it.id })

        val vidBatch = resolveQuickSharePipelines(listOf(FileFormat.MP4, FileFormat.MKV), allFiveDomainPipelines)
        assertEquals(listOf("custom_vid_1"), vidBatch.map { it.id })

        // Mixed-domain batches are strictly intercepted
        assertTrue(resolveQuickSharePipelines(listOf(FileFormat.PNG, FileFormat.PDF), allFiveDomainPipelines).isEmpty())
        assertTrue(resolveQuickSharePipelines(listOf(FileFormat.MP4, FileFormat.MP3), allFiveDomainPipelines).isEmpty())
        assertTrue(resolveQuickSharePipelines(listOf(FileFormat.DOCX, FileFormat.PDF), allFiveDomainPipelines).isEmpty())
        // LIVP inside an image batch must also block pipeline handoff
        assertTrue(resolveQuickSharePipelines(listOf(FileFormat.PNG, FileFormat.LIVP), allFiveDomainPipelines).isEmpty())
    }

    @Test
    fun quickShare_customPrioritized_deduplicatedById_andRespectsMaxCount() {
        val duplicateBuiltInId = ConversionPipeline.BUILT_IN_PIPELINES.first {
            it.inputDomain == PipelineInputDomain.IMAGE
        }.id
        val customOverride = customImagePipeline(id = duplicateBuiltInId, name = "Custom Override")
        val input = ConversionPipeline.BUILT_IN_PIPELINES + listOf(
            customImagePipeline("c1"),
            customImagePipeline("c2"),
            customImagePipeline("c1"), // duplicate custom ID
            customOverride,            // custom colliding with built-in ID
            customImagePipeline("c3"),
            customImagePipeline("c4")
        )

        val limited = resolveQuickSharePipelines(listOf(FileFormat.JPG), input, maxCount = 4)
        assertEquals(4, limited.size)
        assertEquals(listOf("c1", "c2", duplicateBuiltInId, "c3"), limited.map { it.id })
        assertTrue("All top 4 must be custom pipelines", limited.all { !it.isBuiltIn })
        assertEquals("Custom Override", limited.first { it.id == duplicateBuiltInId }.name)

        // Expanded cap confirms built-in duplicate was dropped and remaining built-in follows custom ones
        val all = resolveQuickSharePipelines(listOf(FileFormat.JPG), input, maxCount = 10)
        assertEquals(all.size, all.map { it.id }.toSet().size)
        assertEquals("Custom Override", all.first { it.id == duplicateBuiltInId }.name)
        assertTrue("Built-in pipelines must come after all custom pipelines", all.last().isBuiltIn)
    }

    @Test
    fun quickShare_emptyStepPipelineIsExcluded() {
        val emptySteps = ConversionPipeline(
            id = "empty_img_pipe",
            name = "Empty",
            builtInKey = null,
            inputDomain = PipelineInputDomain.IMAGE,
            steps = emptyList()
        )
        val matched = resolveQuickSharePipelines(listOf(FileFormat.PNG), listOf(emptySteps))
        assertTrue(matched.isEmpty())
    }

    @Test
    fun nextPipelines_coversAllFiveDomains_emptyAndMaxCount() {
        assertTrue(resolveNextPipelinesForFormat(FileFormat.PDF, emptyList()).isEmpty())
        assertTrue(resolveNextPipelinesForFormat(FileFormat.PDF, allFiveDomainPipelines, maxCount = 0).isEmpty())
        assertTrue(resolveNextPipelinesForFormat(FileFormat.PDF, allFiveDomainPipelines, maxCount = -1).isEmpty())

        val cases = listOf(
            FileFormat.JPG to "custom_img_1",
            FileFormat.PDF to "custom_pdf_1",
            FileFormat.DOCX to "custom_doc_1",
            FileFormat.MOV to "custom_vid_1",
            FileFormat.WAV to "custom_aud_1"
        )
        cases.forEach { (fmt, expectedTopCustomId) ->
            val matched = resolveNextPipelinesForFormat(fmt, allFiveDomainPipelines)
            assertTrue("Expected non-empty matches for $fmt", matched.isNotEmpty())
            assertEquals("Expected custom pipeline first for $fmt", expectedTopCustomId, matched.first().id)
            assertTrue("Every returned pipeline must accept $fmt", matched.all { it.acceptsInitialFormat(fmt) })
        }

        // Cross-check every single FileFormat enum entry yields unique, compatible matches
        for (fmt in FileFormat.entries) {
            val matched = resolveNextPipelinesForFormat(fmt, allFiveDomainPipelines, maxCount = 20)
            assertEquals("Duplicate IDs for $fmt", matched.size, matched.map { it.id }.toSet().size)
            matched.forEach { pipe ->
                assertTrue("Pipeline ${pipe.id} must accept $fmt", pipe.acceptsInitialFormat(fmt))
            }
        }
    }

    @Test
    fun nextPipelines_deduplicatesAndLimitsCustomFirst() {
        val builtInPdf = ConversionPipeline.BUILT_IN_PIPELINES.first {
            it.inputDomain == PipelineInputDomain.PDF
        }
        val list = listOf(
            builtInPdf,
            customPdfPipeline("pdf_a"),
            customPdfPipeline("pdf_b"),
            customPdfPipeline("pdf_a"),
            customPdfPipeline(builtInPdf.id, name = "PDF Override"),
            customPdfPipeline("pdf_c")
        )
        val result = resolveNextPipelinesForFormat(FileFormat.PDF, list, maxCount = 3)
        assertEquals(listOf("pdf_a", "pdf_b", builtInPdf.id), result.map { it.id })
        assertEquals("PDF Override", result.last().name)
        assertTrue(result.all { !it.isBuiltIn })
    }
}
