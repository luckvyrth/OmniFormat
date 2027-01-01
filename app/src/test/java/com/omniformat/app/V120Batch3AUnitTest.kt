package com.omniformat.app

import com.omniformat.app.domain.model.ConversionPipeline
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.OcrScript
import com.omniformat.app.domain.model.PipelineInputDomain
import com.omniformat.app.domain.model.PipelineStep
import com.omniformat.app.domain.model.PipelineStepKind
import com.omniformat.app.domain.model.PipelineValidator
import com.omniformat.app.ui.components.OmniBrandIcons
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class V120Batch3AUnitTest {

    @Test
    fun builtInPipelines_allPassStrongValidationWithZeroWarnings() {
        assertEquals(4, ConversionPipeline.BUILT_IN_PIPELINES.size)
        ConversionPipeline.BUILT_IN_PIPELINES.forEach { pipe ->
            val res = PipelineValidator.validate(pipe)
            assertTrue("Built-in pipeline ${pipe.id} failed validation: ${res.errorReason}", res.isValid)
            assertNull("Built-in pipeline ${pipe.id} should not emit warnings: ${res.warningReason}", res.warningReason)
            assertNotNull(res.finalOutputFormat)
        }
        // Verify fixed logical order in KEY_GOV_IMAGE_PACK: Watermark BEFORE KB compression!
        val gov = ConversionPipeline.BUILT_IN_PIPELINES.first { it.builtInKey == ConversionPipeline.KEY_GOV_IMAGE_PACK }
        assertEquals(PipelineStepKind.IMAGE_WATERMARK, gov.steps[0].kind)
        assertEquals(PipelineStepKind.IMAGE_COMPRESS_KB, gov.steps[1].kind)
        assertEquals(PipelineStepKind.PACK_ARCHIVE, gov.steps[2].kind)
    }

    @Test
    fun validator_enforcesStepBoundsPdfTerminalLockDuplicatesAndWarnings() {
        // 1. Only 1 step -> rejected
        val oneStep = ConversionPipeline(
            id = "p1", name = "Short", inputDomain = PipelineInputDomain.IMAGE,
            steps = listOf(PipelineStep(PipelineStepKind.IMAGE_COMPRESS_KB, FileFormat.JPG))
        )
        assertFalse(PipelineValidator.validate(oneStep).isValid)

        // 2. 5 steps (== MAX_STEPS=5) -> accepted; 6 steps (> MAX_STEPS) -> rejected
        val fiveSteps = ConversionPipeline(
            id = "p5", name = "Five", inputDomain = PipelineInputDomain.DOCUMENT,
            steps = listOf(
                PipelineStep(PipelineStepKind.DOC_TO_PDF, FileFormat.PDF),
                PipelineStep(PipelineStepKind.PDF_PAGE_NUMBER, FileFormat.PDF),
                PipelineStep(PipelineStepKind.PDF_WATERMARK, FileFormat.PDF),
                PipelineStep(PipelineStepKind.PDF_PROTECT, FileFormat.PDF),
                PipelineStep(PipelineStepKind.PACK_ARCHIVE, FileFormat.ZIP)
            )
        )
        val fiveRes = PipelineValidator.validate(fiveSteps)
        assertTrue("5-step document-to-locked-ZIP flow must be valid: ${fiveRes.errorReason}", fiveRes.isValid)
        assertEquals(FileFormat.ZIP, fiveRes.finalOutputFormat)

        val sixSteps = fiveSteps.copy(
            id = "p6",
            steps = fiveSteps.steps.dropLast(1) + listOf(
                PipelineStep(PipelineStepKind.SCRUB_METADATA),
                PipelineStep(PipelineStepKind.PACK_ARCHIVE, FileFormat.ZIP)
            )
        )
        assertFalse(PipelineValidator.validate(sixSteps).isValid)

        // 3. PDF_PROTECT terminal lock: PDF_WATERMARK after PDF_PROTECT MUST be rejected!
        val lockedThenWatermark = ConversionPipeline(
            id = "p_lock_bad", name = "LockBad", inputDomain = PipelineInputDomain.PDF,
            steps = listOf(
                PipelineStep(PipelineStepKind.PDF_PROTECT, FileFormat.PDF),
                PipelineStep(PipelineStepKind.PDF_WATERMARK, FileFormat.PDF)
            )
        )
        assertFalse(PipelineValidator.validate(lockedThenWatermark).isValid)

        // 4. PDF_PROTECT followed by PACK_ARCHIVE MUST be accepted!
        val lockedThenZip = ConversionPipeline(
            id = "p_lock_ok", name = "LockOk", inputDomain = PipelineInputDomain.PDF,
            steps = listOf(
                PipelineStep(PipelineStepKind.PDF_PROTECT, FileFormat.PDF),
                PipelineStep(PipelineStepKind.PACK_ARCHIVE, FileFormat.ZIP)
            )
        )
        assertTrue(PipelineValidator.validate(lockedThenZip).isValid)

        // 5. Consecutive duplicate step rejected
        val dup = ConversionPipeline(
            id = "p_dup", name = "Dup", inputDomain = PipelineInputDomain.PDF,
            steps = listOf(
                PipelineStep(PipelineStepKind.SCRUB_METADATA),
                PipelineStep(PipelineStepKind.SCRUB_METADATA)
            )
        )
        assertFalse(PipelineValidator.validate(dup).isValid)

        // 6. Soft warning for KB-compress followed by lossy watermark (still allowed, warns user)
        val warnPipe = ConversionPipeline(
            id = "p_warn", name = "Warn", inputDomain = PipelineInputDomain.IMAGE,
            steps = listOf(
                PipelineStep(PipelineStepKind.IMAGE_COMPRESS_KB, FileFormat.JPG, targetSizeKb = 200),
                PipelineStep(PipelineStepKind.IMAGE_WATERMARK, FileFormat.JPG)
            )
        )
        val warnRes = PipelineValidator.validate(warnPipe)
        assertTrue(warnRes.isValid)
        assertNotNull("Expected order warning for KB compress -> watermark", warnRes.warningReason)
    }

    @Test
    fun all26StepsAnd5Domains_chainLegallyAndHaveCustomBrandIcons() {
        assertEquals(5, PipelineInputDomain.entries.size)
        assertEquals(26, PipelineStepKind.entries.size)
        PipelineStepKind.entries.forEach { kind ->
            assertTrue(
                "Step icon for $kind must be an OmniBrandIcons vector",
                OmniBrandIcons.forPipelineStep(kind).name.startsWith("Omni")
            )
        }
        for (domain in PipelineInputDomain.entries) {
            val initFmt = domain.representativeFormat()
            val firstChoices = PipelineValidator.nextAllowedKinds(initFmt)
            assertTrue("Domain $domain must offer valid first steps", firstChoices.isNotEmpty())
            firstChoices.filter { it != PipelineStepKind.PACK_ARCHIVE }.forEach { k1 ->
                val s1 = PipelineStep(kind = k1, targetFormat = k1.defaultTargetFormat(initFmt))
                val f1 = s1.resolvedOutputFormat(initFmt)
                val locked1 = k1 == PipelineStepKind.PDF_PROTECT
                val secondChoices = PipelineValidator.nextAllowedKinds(f1, previousKind = k1, pdfLocked = locked1)
                secondChoices.forEach { k2 ->
                    val s2 = PipelineStep(kind = k2, targetFormat = k2.defaultTargetFormat(f1))
                    val candidate = ConversionPipeline("t", "T", null, domain, listOf(s1, s2))
                    val v = PipelineValidator.validate(candidate, initFmt)
                    assertTrue("Chain $domain -> $k1($f1) -> $k2 must be valid, got ${v.errorReason}", v.isValid)
                }
            }
        }
    }

    @Test
    fun fiveDomains_enforceStrictInitialFormatSeparation() {
        val audioPipe = ConversionPipeline(
            id = "a_pipe", name = "Audio Clean", inputDomain = PipelineInputDomain.AUDIO,
            steps = listOf(
                PipelineStep(kind = PipelineStepKind.AUDIO_ENHANCE, targetFormat = FileFormat.FLAC),
                PipelineStep(kind = PipelineStepKind.SCRUB_METADATA)
            )
        )
        assertTrue(audioPipe.acceptsInitialFormat(FileFormat.MP3))
        assertFalse(audioPipe.acceptsInitialFormat(FileFormat.MP4))
        assertEquals(FileFormat.FLAC, audioPipe.resolvedFinalOutputFormat(FileFormat.MP3))

        val videoPipe = ConversionPipeline(
            id = "v_pipe", name = "Video Clean", inputDomain = PipelineInputDomain.VIDEO,
            steps = listOf(
                PipelineStep(kind = PipelineStepKind.VIDEO_COMPRESS, targetFormat = FileFormat.MP4),
                PipelineStep(kind = PipelineStepKind.SCRUB_METADATA)
            )
        )
        assertTrue(videoPipe.acceptsInitialFormat(FileFormat.MP4))
        assertFalse(videoPipe.acceptsInitialFormat(FileFormat.MP3))
        assertEquals(listOf("video/*"), videoPipe.effectivePickerMimeTypes().toList())

        val docPipe = ConversionPipeline(
            id = "d_pipe", name = "Doc Flow", inputDomain = PipelineInputDomain.DOCUMENT,
            steps = listOf(
                PipelineStep(kind = PipelineStepKind.DOC_TO_PDF, targetFormat = FileFormat.PDF),
                PipelineStep(kind = PipelineStepKind.PDF_WATERMARK, targetFormat = FileFormat.PDF),
                PipelineStep(kind = PipelineStepKind.OFFLINE_OCR, targetFormat = FileFormat.DOCX, ocrScript = OcrScript.JAPANESE)
            )
        )
        assertTrue(docPipe.acceptsInitialFormat(FileFormat.DOCX))
        assertTrue(docPipe.acceptsInitialFormat(FileFormat.MARKDOWN))
        assertFalse(docPipe.acceptsInitialFormat(FileFormat.PDF))
        assertEquals(FileFormat.DOCX, docPipe.resolvedFinalOutputFormat(FileFormat.DOCX))
    }
}
