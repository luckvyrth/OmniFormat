package com.omniformat.app.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.group
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp
import com.omniformat.app.domain.model.MediaCategory
import com.omniformat.app.domain.model.PipelineInputDomain
import com.omniformat.app.domain.model.PipelineStepKind

/**
 * Custom-crafted OmniFormat vector iconography:
 * - **I2 Architectural Precision Monoline** 8-category media icons + 29 specialized workflow icons
 *   (consistent 1.65dp architectural monoline geometry, zero third-party asset bloat, infinite DPI,
 *   100% automatic tinting across Light, Dark, ColorStyle, and all 32 Duotone polarities).
 * - **T1 Precision 4-Module Tools Grid** (3 rounded squares + 45° diamond) for Bottom Nav & Tablet Rail
 *   with crisp filled/outlined states matching Home & Settings optical weight.
 */
object OmniBrandIcons {

    private val Ink = SolidColor(Color.Black)

    fun forCategory(category: MediaCategory): ImageVector = when (category) {
        MediaCategory.AUDIO -> AudioWave
        MediaCategory.VIDEO -> VideoFilm
        MediaCategory.IMAGE -> ImageFocus
        MediaCategory.DOCUMENT -> DocumentSheet
        MediaCategory.SUBTITLE -> SubtitleBubble
        MediaCategory.DATA -> DataNodes
        MediaCategory.ARCHIVE -> ArchiveCube
        MediaCategory.FONT -> FontSpecimen
    }

    fun forPipelineDomain(domain: PipelineInputDomain): ImageVector = when (domain) {
        PipelineInputDomain.IMAGE -> ImageFocus
        PipelineInputDomain.PDF -> DocumentSheet
        PipelineInputDomain.DOCUMENT -> WfPdfText
        PipelineInputDomain.VIDEO -> VideoFilm
        PipelineInputDomain.AUDIO -> AudioWave
    }

    fun forPipelineStep(kind: PipelineStepKind): ImageVector = when (kind) {
        PipelineStepKind.IMAGE_CONVERT -> ImageFocus
        PipelineStepKind.IMAGE_TRANSFORM -> WfPdfOrganize
        PipelineStepKind.IMAGE_WATERMARK -> WfImageWatermark
        PipelineStepKind.IMAGE_COMPRESS_KB -> WfVideoCompress
        PipelineStepKind.IMAGE_STITCH -> WfStitchImage
        PipelineStepKind.IMAGE_GRID_SPLIT -> WfImageGrid
        PipelineStepKind.IMAGE_TO_PDF -> WfMergePdf
        PipelineStepKind.A4_LAYOUT -> WfA4Layout
        PipelineStepKind.DOC_TO_PDF -> DocumentSheet
        PipelineStepKind.DOC_SCAN_ENHANCE -> WfDocScan
        PipelineStepKind.OFFLINE_OCR -> WfOcr
        PipelineStepKind.PDF_MERGE -> WfPdfMerge
        PipelineStepKind.PDF_PAGE_NUMBER -> WfPdfPageNumber
        PipelineStepKind.PDF_WATERMARK -> WfPdfWatermark
        PipelineStepKind.PDF_COMPRESS -> WfVideoCompress
        PipelineStepKind.PDF_PROTECT -> WfPdfProtect
        PipelineStepKind.PDF_TO_IMAGES -> WfPdfImages
        PipelineStepKind.PDF_TO_OFFICE -> WfPdfText
        PipelineStepKind.VIDEO_TRANSFORM -> WfMediaTrim
        PipelineStepKind.VIDEO_COMPRESS -> WfVideoCompress
        PipelineStepKind.VIDEO_MUTE -> WfVideoMute
        PipelineStepKind.VIDEO_TO_ANIMATED -> WfVideoGif
        PipelineStepKind.VIDEO_EXTRACT_AUDIO -> WfExtractAudio
        PipelineStepKind.AUDIO_ENHANCE -> AudioWave
        PipelineStepKind.SCRUB_METADATA -> WfStripExif
        PipelineStepKind.PACK_ARCHIVE -> ArchiveCube
    }

    // ==================== 8 Category Icons (I2 Monoline) ====================

    /** I2-1 Audio: 5 balanced architectural waveform bars. */
    val AudioWave: ImageVector by lazy {
        icon24("OmniAudioWave") {
            strokePath(width = 1.85f) {
                vBar(4.5f, 10.0f, 14.0f)
                vBar(8.2f, 7.0f, 17.0f)
                vBar(12.0f, 4.5f, 19.5f)
                vBar(15.8f, 7.8f, 16.2f)
                vBar(19.5f, 10.5f, 13.5f)
            }
        }
    }

    /** I2-2 Video: Minimalist cinema filmstrip frame with sprocket rails and crisp center play mark. */
    val VideoFilm: ImageVector by lazy {
        icon24("OmniVideoFilm") {
            strokePath(width = 1.65f) {
                roundedRect(3.5f, 5.0f, 20.5f, 19.0f, 2.8f)
            }
            strokePath(width = 1.45f) {
                vBar(7.5f, 5.0f, 19.0f)
                vBar(16.5f, 5.0f, 19.0f)
                hBar(3.5f, 7.5f, 9.5f)
                hBar(16.5f, 20.5f, 9.5f)
                hBar(3.5f, 7.5f, 14.5f)
                hBar(16.5f, 20.5f, 14.5f)
            }
            fillPath {
                moveTo(10.6f, 9.9f)
                lineTo(14.1f, 12.0f)
                lineTo(10.6f, 14.1f)
                close()
            }
        }
    }

    /** I2-3 Image: Precision optical viewfinder corner brackets + centered aperture ring & focus point. */
    val ImageFocus: ImageVector by lazy {
        icon24("OmniImageFocus") {
            strokePath(width = 1.65f) {
                viewfinderBrackets(4.0f, 20.0f, 4.5f, 2.2f)
                circle(12.0f, 12.0f, 3.4f)
            }
            fillPath {
                circle(12.0f, 12.0f, 1.25f)
            }
        }
    }

    /** I2-4 Document: Chamfered editorial manuscript sheet with 3 calibrated text rules. */
    val DocumentSheet: ImageVector by lazy {
        icon24("OmniDocumentSheet") {
            strokePath(width = 1.65f) {
                chamferedSheet(5.0f, 4.0f, 18.5f, 21.0f, 4.2f, 1.6f)
            }
            strokePath(width = 1.55f) {
                hBar(8.4f, 15.4f, 10.6f)
                hBar(8.4f, 15.4f, 14.0f)
                hBar(8.4f, 12.6f, 17.3f)
            }
        }
    }

    /** I2-5 Subtitle: Crisp editorial caption speech bubble with dual dialogue lines. */
    val SubtitleBubble: ImageVector by lazy {
        icon24("OmniSubtitleBubble") {
            strokePath(width = 1.65f) {
                moveTo(5.1f, 6.3f)
                lineTo(18.9f, 6.3f)
                quadTo(20.5f, 6.3f, 20.5f, 7.9f)
                lineTo(20.5f, 15.4f)
                quadTo(20.5f, 17.0f, 18.9f, 17.0f)
                lineTo(13.6f, 17.0f)
                lineTo(9.8f, 20.1f)
                lineTo(9.8f, 17.0f)
                lineTo(5.1f, 17.0f)
                quadTo(3.5f, 17.0f, 3.5f, 15.4f)
                lineTo(3.5f, 7.9f)
                quadTo(3.5f, 6.3f, 5.1f, 6.3f)
                close()
            }
            strokePath(width = 1.55f) {
                hBar(7.4f, 12.5f, 10.4f)
                hBar(14.5f, 16.6f, 10.4f)
                hBar(7.4f, 15.6f, 13.7f)
            }
        }
    }

    /** I2-6 Data: 3 structured relational nodes joined by fine architectural links. */
    val DataNodes: ImageVector by lazy {
        icon24("OmniDataNodes") {
            strokePath(width = 1.65f) {
                circle(6.5f, 7.0f, 2.05f)
                circle(17.5f, 7.0f, 2.05f)
                circle(12.0f, 17.5f, 2.05f)
            }
            strokePath(width = 1.55f) {
                hBar(8.6f, 15.4f, 7.0f)
                moveTo(7.7f, 8.7f)
                lineTo(10.9f, 15.7f)
                moveTo(16.3f, 8.7f)
                lineTo(13.1f, 15.7f)
            }
        }
    }

    /** I2-7 Archive: Precision isometric parcel cube with centered fold edges. */
    val ArchiveCube: ImageVector by lazy {
        icon24("OmniArchiveCube") {
            strokePath(width = 1.65f) {
                moveTo(12.0f, 3.5f)
                lineTo(19.5f, 7.7f)
                lineTo(19.5f, 16.3f)
                lineTo(12.0f, 20.5f)
                lineTo(4.5f, 16.3f)
                lineTo(4.5f, 7.7f)
                close()
            }
            strokePath(width = 1.55f) {
                moveTo(4.8f, 7.9f)
                lineTo(12.0f, 12.0f)
                lineTo(19.2f, 7.9f)
                vBar(12.0f, 12.0f, 20.2f)
            }
        }
    }

    /** I2-8 Font: Architectural Aa typographic specimen. */
    val FontSpecimen: ImageVector by lazy {
        icon24("OmniFontSpecimen") {
            strokePath(width = 1.65f) {
                // Uppercase A
                moveTo(4.8f, 18.0f)
                lineTo(9.3f, 6.0f)
                lineTo(13.8f, 18.0f)
                hBar(6.4f, 12.2f, 14.0f)
                // Lowercase a arch + stem + bowl
                moveTo(15.6f, 12.3f)
                quadTo(17.1f, 11.1f, 18.6f, 11.9f)
                quadTo(19.4f, 12.3f, 19.4f, 13.5f)
                lineTo(19.4f, 18.0f)
                moveTo(19.4f, 15.1f)
                quadTo(17.4f, 14.6f, 16.2f, 15.4f)
                quadTo(15.3f, 16.0f, 15.5f, 17.0f)
                quadTo(15.8f, 18.1f, 17.4f, 18.0f)
                quadTo(18.6f, 17.9f, 19.4f, 17.1f)
            }
        }
    }

    /** Multi-file stack monoline icon for batch conversion summary. */
    val MultiFileStack: ImageVector by lazy {
        icon24("OmniMultiFileStack") {
            strokePath(width = 1.65f) {
                roundedRect(4.5f, 7.5f, 16.5f, 20.0f, 2.2f)
                moveTo(8.0f, 7.5f)
                lineTo(8.0f, 5.7f)
                quadTo(8.0f, 4.0f, 9.7f, 4.0f)
                lineTo(17.8f, 4.0f)
                quadTo(19.5f, 4.0f, 19.5f, 5.7f)
                lineTo(19.5f, 15.0f)
                quadTo(19.5f, 16.5f, 18.0f, 16.5f)
                lineTo(16.5f, 16.5f)
            }
            strokePath(width = 1.5f) {
                hBar(7.8f, 13.2f, 12.0f)
                hBar(7.8f, 11.8f, 15.5f)
            }
        }
    }

    // ==================== 29 Specialized Workflow Icons (I2 Monoline) ====================

    // --- Media Group (8) ---

    /** W1 Extract Audio: Beamed architectural eighth-notes with subtle sound crest. */
    val WfExtractAudio: ImageVector by lazy {
        icon24("OmniWfExtractAudio") {
            strokePath(width = 1.65f) {
                circle(7.4f, 17.4f, 2.3f)
                circle(16.4f, 15.6f, 2.3f)
                moveTo(9.7f, 17.2f)
                lineTo(9.7f, 6.8f)
                lineTo(18.7f, 4.8f)
                lineTo(18.7f, 15.4f)
                moveTo(9.7f, 10.2f)
                lineTo(18.7f, 8.2f)
            }
        }
    }

    /** W2 Video to GIF/Animated: Circular motion loop arcs framing a minimalist play triangle. */
    val WfVideoGif: ImageVector by lazy {
        icon24("OmniWfVideoGif") {
            strokePath(width = 1.65f) {
                // Top clockwise arc
                moveTo(5.2f, 10.6f)
                quadTo(6.2f, 5.2f, 12.0f, 5.0f)
                quadTo(16.2f, 4.9f, 18.4f, 8.0f)
                // Top-right arrowhead
                moveTo(15.6f, 8.2f)
                lineTo(18.7f, 8.3f)
                lineTo(18.8f, 5.2f)
                // Bottom clockwise arc
                moveTo(18.8f, 13.4f)
                quadTo(17.8f, 18.8f, 12.0f, 19.0f)
                quadTo(7.8f, 19.1f, 5.6f, 16.0f)
                // Bottom-left arrowhead
                moveTo(8.4f, 15.8f)
                lineTo(5.3f, 15.7f)
                lineTo(5.2f, 18.8f)
            }
            fillPath {
                moveTo(10.3f, 9.6f)
                lineTo(14.6f, 12.0f)
                lineTo(10.3f, 14.4f)
                close()
            }
        }
    }

    /** W3 Video Mute: Clean monoline speaker cone + diagonal mute bar. */
    val WfVideoMute: ImageVector by lazy {
        icon24("OmniWfVideoMute") {
            strokePath(width = 1.65f) {
                moveTo(4.0f, 9.5f)
                lineTo(7.8f, 9.5f)
                lineTo(13.0f, 5.5f)
                lineTo(13.0f, 18.5f)
                lineTo(7.8f, 14.5f)
                lineTo(4.0f, 14.5f)
                close()
                // Crisp X cross on right
                moveTo(16.4f, 9.6f)
                lineTo(20.2f, 14.4f)
                moveTo(20.2f, 9.6f)
                lineTo(16.4f, 14.4f)
            }
        }
    }

    /** W4 Video Compress: Opposing inward compression arrows flanking a calibrated horizon bar. */
    val WfVideoCompress: ImageVector by lazy {
        icon24("OmniWfVideoCompress") {
            strokePath(width = 1.65f) {
                // Top arrow pointing down
                vBar(12.0f, 3.8f, 9.4f)
                moveTo(9.0f, 6.8f)
                lineTo(12.0f, 9.6f)
                lineTo(15.0f, 6.8f)
                // Center precision clamp rail
                hBar(4.5f, 19.5f, 12.0f)
                // Bottom arrow pointing up
                vBar(12.0f, 20.2f, 14.6f)
                moveTo(9.0f, 17.2f)
                lineTo(12.0f, 14.4f)
                lineTo(15.0f, 17.2f)
            }
        }
    }

    /** W5 Video Frames: Burst sequence of cascading film frames with minimalist mountain inside. */
    val WfVideoFrames: ImageVector by lazy {
        icon24("OmniWfVideoFrames") {
            strokePath(width = 1.65f) {
                vBar(3.8f, 7.0f, 17.0f)
                vBar(6.8f, 5.8f, 18.2f)
                roundedRect(9.8f, 5.2f, 20.4f, 18.8f, 2.2f)
            }
            strokePath(width = 1.45f) {
                moveTo(10.8f, 16.0f)
                lineTo(13.8f, 12.5f)
                lineTo(16.1f, 14.8f)
                lineTo(17.7f, 13.2f)
                lineTo(19.6f, 15.6f)
            }
            fillPath {
                circle(16.8f, 9.2f, 1.05f)
            }
        }
    }

    /** W6 Video Subtitle: Wide cinema display frame with crisp dual caption tracks at bottom. */
    val WfVideoSubtitle: ImageVector by lazy {
        icon24("OmniWfVideoSubtitle") {
            strokePath(width = 1.65f) {
                roundedRect(3.4f, 5.2f, 20.6f, 18.8f, 2.6f)
            }
            strokePath(width = 1.55f) {
                hBar(6.6f, 13.0f, 12.6f)
                hBar(15.2f, 17.4f, 12.6f)
                hBar(6.6f, 9.2f, 15.6f)
                hBar(11.4f, 17.4f, 15.6f)
            }
        }
    }

    /** W7 Media Trim: Precision editorial scissors with dual circular rings & crossed blades. */
    val WfMediaTrim: ImageVector by lazy {
        icon24("OmniWfMediaTrim") {
            strokePath(width = 1.65f) {
                circle(6.8f, 7.2f, 2.5f)
                circle(6.8f, 16.8f, 2.5f)
                moveTo(8.8f, 8.9f)
                lineTo(19.4f, 17.6f)
                moveTo(8.8f, 15.1f)
                lineTo(19.4f, 6.4f)
            }
        }
    }

    /** W8 Media Concat: Two interlocked timeline clips seamlessly joined at center seam. */
    val WfMediaConcat: ImageVector by lazy {
        icon24("OmniWfMediaConcat") {
            strokePath(width = 1.65f) {
                roundedRect(3.4f, 6.8f, 13.6f, 17.2f, 2.6f)
                roundedRect(10.4f, 6.8f, 20.6f, 17.2f, 2.6f)
            }
            strokePath(width = 1.5f) {
                vBar(12.0f, 10.0f, 14.0f)
            }
        }
    }

    // --- Image Group (7) ---

    /** W9 Images to PDF: Architectural stacked page & photo frame merge silhouette. */
    val WfMergePdf: ImageVector by lazy {
        icon24("OmniWfMergePdf") {
            strokePath(width = 1.65f) {
                chamferedSheet(6.8f, 3.8f, 19.6f, 18.2f, 3.8f, 1.8f)
                moveTo(15.6f, 20.4f)
                lineTo(6.2f, 20.4f)
                quadTo(4.4f, 20.4f, 4.4f, 18.6f)
                lineTo(4.4f, 7.6f)
            }
            strokePath(width = 1.45f) {
                moveTo(9.4f, 14.5f)
                lineTo(12.2f, 11.4f)
                lineTo(14.5f, 13.6f)
                lineTo(16.0f, 12.1f)
                lineTo(17.6f, 14.0f)
            }
        }
    }

    /** W10 Stitch Image: Two vertical stacked frames joined by an architectural seam mark. */
    val WfStitchImage: ImageVector by lazy {
        icon24("OmniWfStitchImage") {
            strokePath(width = 1.65f) {
                roundedRect(5.0f, 3.8f, 19.0f, 10.2f, 2.0f)
                roundedRect(5.0f, 13.8f, 19.0f, 20.2f, 2.0f)
            }
            strokePath(width = 1.55f) {
                vBar(12.0f, 10.2f, 13.8f)
                hBar(9.2f, 14.8f, 12.0f)
            }
        }
    }

    /** W11 Image Watermark: Framed picture plane crossed by an angled editorial watermark ribbon. */
    val WfImageWatermark: ImageVector by lazy {
        icon24("OmniWfImageWatermark") {
            strokePath(width = 1.65f) {
                roundedRect(3.8f, 4.8f, 20.2f, 19.2f, 2.5f)
                moveTo(6.5f, 16.5f)
                lineTo(17.5f, 7.5f)
                moveTo(10.5f, 17.2f)
                lineTo(18.0f, 11.0f)
            }
            fillPath {
                circle(8.2f, 9.0f, 1.15f)
            }
        }
    }

    /** W12 Image Grid (9/6/3 Split): Precision 3×3 architectural grid frame. */
    val WfImageGrid: ImageVector by lazy {
        icon24("OmniWfImageGrid") {
            strokePath(width = 1.65f) {
                roundedRect(4.0f, 4.0f, 20.0f, 20.0f, 2.5f)
            }
            strokePath(width = 1.45f) {
                vBar(9.33f, 4.0f, 20.0f)
                vBar(14.67f, 4.0f, 20.0f)
                hBar(4.0f, 20.0f, 9.33f)
                hBar(4.0f, 20.0f, 14.67f)
            }
        }
    }

    /** W13 Privacy Redact: Minimalist checkerboard mosaic shield frame (clean, unmistakable redaction). */
    val WfPrivacyRedact: ImageVector by lazy {
        icon24("OmniWfPrivacyRedact") {
            strokePath(width = 1.65f) {
                roundedRect(4.0f, 4.0f, 20.0f, 20.0f, 2.6f)
            }
            fillPath {
                roundedRect(7.0f, 7.0f, 10.6f, 10.6f, 0.7f)
                roundedRect(13.4f, 7.0f, 17.0f, 10.6f, 0.7f)
                roundedRect(10.2f, 10.2f, 13.8f, 13.8f, 0.7f)
                roundedRect(7.0f, 13.4f, 10.6f, 17.0f, 0.7f)
                roundedRect(13.4f, 13.4f, 17.0f, 17.0f, 0.7f)
            }
        }
    }

    /** W14 Strip EXIF / Metadata Scrub: Architectural privacy shield with calibrated checkmark. */
    val WfStripExif: ImageVector by lazy {
        icon24("OmniWfStripExif") {
            strokePath(width = 1.65f) {
                moveTo(12.0f, 3.6f)
                lineTo(19.2f, 6.4f)
                lineTo(19.2f, 12.1f)
                quadTo(19.2f, 17.4f, 12.0f, 20.4f)
                quadTo(4.8f, 17.4f, 4.8f, 12.1f)
                lineTo(4.8f, 6.4f)
                close()
                // Clean check
                moveTo(8.8f, 12.0f)
                lineTo(11.1f, 14.3f)
                lineTo(15.5f, 9.7f)
            }
        }
    }

    /** W15 Live Photo: Concentric aperture ring + broken outer motion ring + center dot. */
    val WfLivePhoto: ImageVector by lazy {
        icon24("OmniWfLivePhoto") {
            strokePath(width = 1.65f) {
                circle(12.0f, 12.0f, 4.3f)
                // Four crisp outer arc segments
                moveTo(12.0f, 3.8f)
                arcTo(8.2f, 8.2f, 0f, isMoreThanHalf = false, isPositiveArc = true, 17.8f, 6.2f)
                moveTo(20.2f, 12.0f)
                arcTo(8.2f, 8.2f, 0f, isMoreThanHalf = false, isPositiveArc = true, 17.8f, 17.8f)
                moveTo(12.0f, 20.2f)
                arcTo(8.2f, 8.2f, 0f, isMoreThanHalf = false, isPositiveArc = true, 6.2f, 17.8f)
                moveTo(3.8f, 12.0f)
                arcTo(8.2f, 8.2f, 0f, isMoreThanHalf = false, isPositiveArc = true, 6.2f, 6.2f)
            }
            fillPath {
                circle(12.0f, 12.0f, 1.35f)
            }
        }
    }

    // --- Document & PDF Group (13) ---

    /** W16 Document Scan Enhance: Viewfinder corner brackets with crisp sheet & horizontal laser scan bar. */
    val WfDocScan: ImageVector by lazy {
        icon24("OmniWfDocScan") {
            strokePath(width = 1.65f) {
                viewfinderBrackets(3.8f, 20.2f, 4.2f, 2.0f)
                hBar(6.2f, 17.8f, 12.0f)
            }
            strokePath(width = 1.45f) {
                hBar(8.2f, 15.8f, 8.5f)
                hBar(8.2f, 13.8f, 15.5f)
            }
        }
    }

    /** W17 A4 Layout (Invoice/ID Card): Vertical A4 sheet partitioned into balanced collage slots. */
    val WfA4Layout: ImageVector by lazy {
        icon24("OmniWfA4Layout") {
            strokePath(width = 1.65f) {
                roundedRect(4.8f, 3.5f, 19.2f, 20.5f, 2.0f)
            }
            strokePath(width = 1.45f) {
                roundedRect(7.4f, 6.2f, 16.6f, 10.8f, 1.1f)
                roundedRect(7.4f, 13.2f, 16.6f, 17.8f, 1.1f)
            }
        }
    }

    /** W18 PDF Sign: Sleek monoline pen nib writing a fluid cursive signature line. */
    val WfPdfSign: ImageVector by lazy {
        icon24("OmniWfPdfSign") {
            strokePath(width = 1.65f) {
                // Angled architectural stylus/pen
                moveTo(15.6f, 4.4f)
                lineTo(19.2f, 8.0f)
                lineTo(11.4f, 15.8f)
                lineTo(7.4f, 16.4f)
                lineTo(8.0f, 12.4f)
                close()
                // Flowing cursive baseline signature
                moveTo(4.0f, 19.8f)
                quadTo(7.2f, 17.8f, 10.2f, 19.6f)
                quadTo(13.2f, 21.2f, 16.2f, 19.2f)
                lineTo(20.0f, 19.2f)
            }
        }
    }

    /** W19 Offline OCR: Viewfinder corner brackets framing a crisp letter 'A' & recognized text rule. */
    val WfOcr: ImageVector by lazy {
        icon24("OmniWfOcr") {
            strokePath(width = 1.65f) {
                viewfinderBrackets(3.8f, 20.2f, 4.2f, 2.0f)
                // Crisp centered letter A
                moveTo(8.8f, 15.6f)
                lineTo(12.0f, 7.8f)
                lineTo(15.2f, 15.6f)
                hBar(9.9f, 14.1f, 13.1f)
            }
        }
    }

    /** W20 PDF Merge: Dual stacked sheets with crisp center '+' join mark. */
    val WfPdfMerge: ImageVector by lazy {
        icon24("OmniWfPdfMerge") {
            strokePath(width = 1.65f) {
                roundedRect(4.2f, 7.2f, 16.2f, 20.2f, 2.0f)
                moveTo(7.8f, 7.2f)
                lineTo(7.8f, 5.4f)
                quadTo(7.8f, 3.8f, 9.4f, 3.8f)
                lineTo(18.2f, 3.8f)
                quadTo(19.8f, 3.8f, 19.8f, 5.4f)
                lineTo(19.8f, 15.2f)
                quadTo(19.8f, 16.8f, 18.2f, 16.8f)
                lineTo(16.2f, 16.8f)
                // Crisp plus join inside front page
                hBar(7.8f, 12.6f, 13.7f)
                vBar(10.2f, 11.3f, 16.1f)
            }
        }
    }

    /** W21 PDF Split: Page cleanly parted into upper and lower sections along a crisp horizontal cut line. */
    val WfPdfSplit: ImageVector by lazy {
        icon24("OmniWfPdfSplit") {
            strokePath(width = 1.65f) {
                // Upper sheet half
                moveTo(5.6f, 9.6f)
                lineTo(5.6f, 5.4f)
                quadTo(5.6f, 3.8f, 7.2f, 3.8f)
                lineTo(16.8f, 3.8f)
                quadTo(18.4f, 3.8f, 18.4f, 5.4f)
                lineTo(18.4f, 9.6f)
                // Lower sheet half
                moveTo(5.6f, 14.4f)
                lineTo(5.6f, 18.6f)
                quadTo(5.6f, 20.2f, 7.2f, 20.2f)
                lineTo(16.8f, 20.2f)
                quadTo(18.4f, 20.2f, 18.4f, 18.6f)
                lineTo(18.4f, 14.4f)
                // Dashed perforation cut line
                hBar(3.6f, 6.8f, 12.0f)
                hBar(10.2f, 13.8f, 12.0f)
                hBar(17.2f, 20.4f, 12.0f)
            }
        }
    }

    /** W22 PDF Organize: 2×2 miniature page tiles with bottom-right rotated card motif. */
    val WfPdfOrganize: ImageVector by lazy {
        icon24("OmniWfPdfOrganize") {
            strokePath(width = 1.65f) {
                roundedRect(4.0f, 4.0f, 10.6f, 10.6f, 1.8f)
                roundedRect(13.4f, 4.0f, 20.0f, 10.6f, 1.8f)
                roundedRect(4.0f, 13.4f, 10.6f, 20.0f, 1.8f)
                // Reorder circular arc on bottom-right slot
                moveTo(14.2f, 15.6f)
                quadTo(16.8f, 13.4f, 19.2f, 15.6f)
                quadTo(20.4f, 17.6f, 18.6f, 19.4f)
                quadTo(16.4f, 20.6f, 14.4f, 18.8f)
                moveTo(18.8f, 13.4f)
                lineTo(19.4f, 15.8f)
                lineTo(17.0f, 16.0f)
            }
        }
    }

    /** W23 PDF Protect: Minimalist architectural padlock with clean shackle and keyhole dot. */
    val WfPdfProtect: ImageVector by lazy {
        icon24("OmniWfPdfProtect") {
            strokePath(width = 1.65f) {
                roundedRect(5.2f, 10.6f, 18.8f, 20.2f, 2.5f)
                moveTo(8.2f, 10.6f)
                lineTo(8.2f, 7.6f)
                arcTo(3.8f, 3.8f, 0f, isMoreThanHalf = false, isPositiveArc = true, 15.8f, 7.6f)
                lineTo(15.8f, 10.6f)
            }
            fillPath {
                circle(12.0f, 15.4f, 1.35f)
            }
        }
    }

    /** W24 PDF Watermark: Chamfered manuscript sheet with bold diagonal watermark stripe across center. */
    val WfPdfWatermark: ImageVector by lazy {
        icon24("OmniWfPdfWatermark") {
            strokePath(width = 1.65f) {
                chamferedSheet(5.0f, 3.8f, 19.0f, 20.2f, 4.0f, 1.8f)
                moveTo(7.8f, 16.2f)
                lineTo(16.2f, 9.8f)
                moveTo(10.8f, 17.0f)
                lineTo(16.4f, 12.8f)
            }
        }
    }

    /** W25 PDF Page Number: Manuscript sheet with clean '#' folio stamp inside. */
    val WfPdfPageNumber: ImageVector by lazy {
        icon24("OmniWfPdfPageNumber") {
            strokePath(width = 1.65f) {
                chamferedSheet(5.0f, 3.8f, 19.0f, 20.2f, 4.0f, 1.8f)
            }
            strokePath(width = 1.45f) {
                vBar(10.4f, 9.8f, 16.6f)
                vBar(13.8f, 9.8f, 16.6f)
                hBar(8.4f, 15.6f, 11.9f)
                hBar(8.4f, 15.6f, 14.5f)
            }
        }
    }

    /** W26 PDF Long Image: Tall continuous vertical scroll strip with subtle page break seams. */
    val WfPdfLongImage: ImageVector by lazy {
        icon24("OmniWfPdfLongImage") {
            strokePath(width = 1.65f) {
                roundedRect(6.2f, 3.6f, 17.8f, 20.4f, 2.2f)
            }
            strokePath(width = 1.45f) {
                hBar(6.2f, 17.8f, 9.2f)
                hBar(6.2f, 17.8f, 14.8f)
                hBar(9.2f, 14.8f, 6.4f)
                hBar(9.2f, 14.8f, 12.0f)
                hBar(9.2f, 14.8f, 17.6f)
            }
        }
    }

    /** W27 PDF Extract Images: Overlapping picture frame lifting out of a clean sheet. */
    val WfPdfImages: ImageVector by lazy {
        icon24("OmniWfPdfImages") {
            strokePath(width = 1.65f) {
                roundedRect(4.0f, 6.2f, 16.8f, 19.0f, 2.2f)
                moveTo(8.2f, 6.2f)
                lineTo(8.2f, 5.2f)
                quadTo(8.2f, 4.0f, 9.4f, 4.0f)
                lineTo(18.6f, 4.0f)
                quadTo(20.0f, 4.0f, 20.0f, 5.4f)
                lineTo(20.0f, 14.4f)
                quadTo(20.0f, 15.6f, 18.8f, 15.6f)
                lineTo(16.8f, 15.6f)
            }
            strokePath(width = 1.45f) {
                moveTo(5.4f, 16.2f)
                lineTo(9.0f, 12.2f)
                lineTo(11.8f, 14.8f)
                lineTo(13.6f, 13.0f)
                lineTo(15.6f, 15.2f)
            }
            fillPath {
                circle(13.2f, 9.6f, 1.05f)
            }
        }
    }

    /** W28 PDF Extract Text: Clean open editorial lines with vertical typographic I-beam cursor. */
    val WfPdfText: ImageVector by lazy {
        icon24("OmniWfPdfText") {
            strokePath(width = 1.65f) {
                hBar(4.2f, 19.8f, 6.4f)
                hBar(4.2f, 16.4f, 10.4f)
                hBar(4.2f, 13.6f, 14.4f)
                hBar(4.2f, 11.4f, 18.4f)
                // Precision I-beam cursor on right
                vBar(17.8f, 13.0f, 19.6f)
                hBar(16.2f, 19.4f, 13.0f)
                hBar(16.2f, 19.4f, 19.6f)
            }
        }
    }

    // --- Archive Group (1) ---

    /** W29 Extract Archive: Open architectural parcel tray with upward extraction arrow. */
    val WfExtractArchive: ImageVector by lazy {
        icon24("OmniWfExtractArchive") {
            strokePath(width = 1.65f) {
                // Open bottom tray
                moveTo(4.2f, 12.6f)
                lineTo(4.2f, 17.6f)
                quadTo(4.2f, 19.6f, 6.2f, 19.6f)
                lineTo(17.8f, 19.6f)
                quadTo(19.8f, 19.6f, 19.8f, 17.6f)
                lineTo(19.8f, 12.6f)
                // Upward extraction arrow
                vBar(12.0f, 14.8f, 4.4f)
                moveTo(8.4f, 8.0f)
                lineTo(12.0f, 4.4f)
                lineTo(15.6f, 8.0f)
            }
        }
    }

    /** I2 Code Slash (`</>`) monoline icon for About -> Project repository row. */
    val CodeSlash: ImageVector by lazy {
        icon24("OmniCodeSlash") {
            strokePath(width = 1.75f) {
                // Left chevron '<'
                moveTo(8.4f, 7.6f)
                lineTo(4.0f, 12.0f)
                lineTo(8.4f, 16.4f)
                // Right chevron '>'
                moveTo(15.6f, 7.6f)
                lineTo(20.0f, 12.0f)
                lineTo(15.6f, 16.4f)
                // Center diagonal '/'
                moveTo(13.6f, 6.2f)
                lineTo(10.4f, 17.8f)
            }
        }
    }

    /** I2 Release Update monoline icon for About -> Check for updates row. */
    val ReleaseUpdate: ImageVector by lazy {
        icon24("OmniReleaseUpdate") {
            strokePath(width = 1.75f) {
                // Upward release arrow inside open ring tray
                moveTo(12.0f, 16.0f)
                lineTo(12.0f, 5.2f)
                moveTo(8.2f, 9.0f)
                lineTo(12.0f, 5.2f)
                lineTo(15.8f, 9.0f)
                // Bottom tray cradle
                moveTo(5.0f, 14.5f)
                lineTo(5.0f, 17.4f)
                quadTo(5.0f, 19.2f, 6.8f, 19.2f)
                lineTo(17.2f, 19.2f)
                quadTo(19.0f, 19.2f, 19.0f, 17.4f)
                lineTo(19.0f, 14.5f)
            }
        }
    }

    // ==================== Bottom Nav & Rail Tools Icon (T1) ====================

    /** T1 Bottom-Nav Tools (Selected): 3 solid rounded modules + 1 tilted 45° diamond at top-right. */
    val NavToolsGridFilled: ImageVector by lazy {
        icon24("OmniNavToolsFilled") {
            fillPath {
                roundedRect(3.4f, 3.4f, 10.6f, 10.6f, 2.2f)
                roundedRect(3.4f, 13.4f, 10.6f, 20.6f, 2.2f)
                roundedRect(13.4f, 13.4f, 20.6f, 20.6f, 2.2f)
            }
            group(
                rotate = 45f,
                pivotX = 17.0f,
                pivotY = 7.0f
            ) {
                path(fill = Ink) {
                    roundedRect(14.0f, 4.0f, 20.0f, 10.0f, 1.7f)
                }
            }
        }
    }

    /** T1 Bottom-Nav Tools (Unselected): Crisp outlined 3 rounded modules + 1 tilted 45° diamond. */
    val NavToolsGridOutlined: ImageVector by lazy {
        icon24("OmniNavToolsOutlined") {
            strokePath(width = 1.85f) {
                roundedRect(3.6f, 3.6f, 10.4f, 10.4f, 2.0f)
                roundedRect(3.6f, 13.6f, 10.4f, 20.4f, 2.0f)
                roundedRect(13.6f, 13.6f, 20.4f, 20.4f, 2.0f)
            }
            group(
                rotate = 45f,
                pivotX = 17.0f,
                pivotY = 7.0f
            ) {
                path(
                    stroke = Ink,
                    strokeLineWidth = 1.85f,
                    strokeLineCap = StrokeCap.Round,
                    strokeLineJoin = StrokeJoin.Round
                ) {
                    roundedRect(14.2f, 4.2f, 19.8f, 9.8f, 1.5f)
                }
            }
        }
    }

    /** Bold, softly rounded frameless navigation back arrow for all Level-2 top bars. */
    val NavBackArrow: ImageVector by lazy {
        icon24("OmniNavBackArrow", autoMirror = true) {
            strokePath(width = 2.45f) {
                hBar(5.8f, 19.2f, 12.0f)
                moveTo(11.4f, 5.8f)
                lineTo(5.2f, 12.0f)
                lineTo(11.4f, 18.2f)
            }
        }
    }

    /** Bold, softly rounded frameless forward arrow mirroring NavBackArrow. */
    val ActionArrowForward: ImageVector by lazy {
        icon24("OmniActionArrowForward", autoMirror = true) {
            strokePath(width = 2.45f) {
                hBar(4.8f, 18.2f, 12.0f)
                moveTo(12.6f, 5.8f)
                lineTo(18.8f, 12.0f)
                lineTo(12.6f, 18.2f)
            }
        }
    }

    /** Bold, softly rounded frameless left chevron mirroring ActionChevronRight. */
    val ActionChevronLeft: ImageVector by lazy {
        icon24("OmniActionChevronLeft", autoMirror = true) {
            strokePath(width = 2.45f) {
                moveTo(14.8f, 5.8f)
                lineTo(8.6f, 12.0f)
                lineTo(14.8f, 18.2f)
            }
        }
    }

    /** Bold, softly rounded frameless right chevron matching NavBackArrow stroke weight. */
    val ActionChevronRight: ImageVector by lazy {
        icon24("OmniActionChevronRight", autoMirror = true) {
            strokePath(width = 2.45f) {
                moveTo(9.2f, 5.8f)
                lineTo(15.4f, 12.0f)
                lineTo(9.2f, 18.2f)
            }
        }
    }

    /** Bold, softly rounded frameless down chevron for dropdowns and expand toggles. */
    val ActionChevronDown: ImageVector by lazy {
        icon24("OmniActionChevronDown") {
            strokePath(width = 2.45f) {
                moveTo(5.8f, 8.9f)
                lineTo(12.0f, 15.1f)
                lineTo(18.2f, 8.9f)
            }
        }
    }

    /** Bold, softly rounded frameless up chevron for collapse toggles. */
    val ActionChevronUp: ImageVector by lazy {
        icon24("OmniActionChevronUp") {
            strokePath(width = 2.45f) {
                moveTo(5.8f, 15.1f)
                lineTo(12.0f, 8.9f)
                lineTo(18.2f, 15.1f)
            }
        }
    }

    /** Bold, softly rounded frameless up arrow for pipeline step reordering. */
    val ActionArrowUp: ImageVector by lazy {
        icon24("OmniActionArrowUp") {
            strokePath(width = 2.45f) {
                vBar(12.0f, 5.4f, 18.8f)
                moveTo(6.4f, 11.0f)
                lineTo(12.0f, 5.4f)
                lineTo(17.6f, 11.0f)
            }
        }
    }

    /** Bold, softly rounded frameless down arrow for pipeline step reordering. */
    val ActionArrowDown: ImageVector by lazy {
        icon24("OmniActionArrowDown") {
            strokePath(width = 2.45f) {
                vBar(12.0f, 5.2f, 18.6f)
                moveTo(6.4f, 13.0f)
                lineTo(12.0f, 18.6f)
                lineTo(17.6f, 13.0f)
            }
        }
    }

    /** Bold, softly rounded frameless close X for step removal and sheet dismissal. */
    val ActionClose: ImageVector by lazy {
        icon24("OmniActionClose") {
            strokePath(width = 2.45f) {
                moveTo(6.4f, 6.4f)
                lineTo(17.6f, 17.6f)
                moveTo(17.6f, 6.4f)
                lineTo(6.4f, 17.6f)
            }
        }
    }

    /** Bold, softly rounded frameless plus sign for adding pipeline steps or creating flows. */
    val ActionPlus: ImageVector by lazy {
        icon24("OmniActionPlus") {
            strokePath(width = 2.55f) {
                hBar(5.4f, 18.6f, 12.0f)
                vBar(12.0f, 5.4f, 18.6f)
            }
        }
    }

    // ---------- Vector Builder Helpers ----------

    private inline fun icon24(
        name: String,
        autoMirror: Boolean = false,
        block: ImageVector.Builder.() -> Unit
    ): ImageVector = ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
        autoMirror = autoMirror
    ).apply(block).build()

    private inline fun ImageVector.Builder.strokePath(
        width: Float,
        block: PathBuilder.() -> Unit
    ) {
        path(
            fill = null,
            stroke = Ink,
            strokeLineWidth = width,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
            pathBuilder = block
        )
    }

    private inline fun ImageVector.Builder.fillPath(
        block: PathBuilder.() -> Unit
    ) {
        path(
            fill = Ink,
            pathFillType = PathFillType.NonZero,
            pathBuilder = block
        )
    }

    private fun PathBuilder.vBar(x: Float, y1: Float, y2: Float) {
        moveTo(x, y1)
        lineTo(x, y2)
    }

    private fun PathBuilder.hBar(x1: Float, x2: Float, y: Float) {
        moveTo(x1, y)
        lineTo(x2, y)
    }

    private fun PathBuilder.viewfinderBrackets(min: Float, max: Float, arm: Float, cr: Float) {
        // Top-left
        moveTo(min, min + arm)
        lineTo(min, min + cr)
        quadTo(min, min, min + cr, min)
        lineTo(min + arm, min)
        // Top-right
        moveTo(max - arm, min)
        lineTo(max - cr, min)
        quadTo(max, min, max, min + cr)
        lineTo(max, min + arm)
        // Bottom-right
        moveTo(max, max - arm)
        lineTo(max, max - cr)
        quadTo(max, max, max - cr, max)
        lineTo(max - arm, max)
        // Bottom-left
        moveTo(min + arm, max)
        lineTo(min + cr, max)
        quadTo(min, max, min, max - cr)
        lineTo(min, max - arm)
    }

    private fun PathBuilder.chamferedSheet(
        l: Float,
        t: Float,
        r: Float,
        b: Float,
        chamfer: Float,
        cr: Float
    ) {
        moveTo(l + cr, t)
        lineTo(r - chamfer, t)
        lineTo(r, t + chamfer)
        lineTo(r, b - cr)
        quadTo(r, b, r - cr, b)
        lineTo(l + cr, b)
        quadTo(l, b, l, b - cr)
        lineTo(l, t + cr)
        quadTo(l, t, l + cr, t)
        close()
    }

    private fun PathBuilder.roundedRect(l: Float, t: Float, r: Float, b: Float, cr: Float) {
        val k = cr.coerceIn(0f, minOf((r - l) * 0.5f, (b - t) * 0.5f))
        moveTo(l + k, t)
        lineTo(r - k, t)
        quadTo(r, t, r, t + k)
        lineTo(r, b - k)
        quadTo(r, b, r - k, b)
        lineTo(l + k, b)
        quadTo(l, b, l, b - k)
        lineTo(l, t + k)
        quadTo(l, t, l + k, t)
        close()
    }

    private fun PathBuilder.circle(cx: Float, cy: Float, radius: Float) {
        moveTo(cx + radius, cy)
        arcTo(radius, radius, 0f, isMoreThanHalf = true, isPositiveArc = true, cx - radius, cy)
        arcTo(radius, radius, 0f, isMoreThanHalf = true, isPositiveArc = true, cx + radius, cy)
        close()
    }

    /** W22 Offline QR & Barcode: Three crisp rounded finder squares with center matrix modules. */
    val WfQrBarcode: ImageVector by lazy {
        icon24("OmniWfQrBarcode") {
            strokePath(width = 1.65f) {
                roundedRect(4.0f, 4.0f, 10.2f, 10.2f, 1.4f)
                roundedRect(13.8f, 4.0f, 20.0f, 10.2f, 1.4f)
                roundedRect(4.0f, 13.8f, 10.2f, 20.0f, 1.4f)
                hBar(14.0f, 17.0f, 13.8f)
                vBar(14.0f, 13.8f, 20.0f)
                hBar(17.0f, 20.0f, 16.9f)
                hBar(17.0f, 20.0f, 20.0f)
            }
            fillPath {
                circle(7.1f, 7.1f, 1.15f)
                circle(16.9f, 7.1f, 1.15f)
                circle(7.1f, 16.9f, 1.15f)
            }
        }
    }
}
