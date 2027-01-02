package com.omniformat.app.data.engine

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.exifinterface.media.ExifInterface
import com.caverock.androidsvg.SVG
import com.caverock.androidsvg.SVGExternalFileResolver
import com.omniformat.app.domain.model.ConversionError
import com.omniformat.app.domain.model.ConversionException
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.ImageCropAspect
import com.omniformat.app.domain.model.ImageEditOptions
import com.omniformat.app.domain.model.ImageRotationOption
import com.omniformat.app.domain.model.ImageScaleMode
import com.omniformat.app.domain.model.QualityPreset
import com.omniformat.app.domain.model.StitchOrientation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class ImageExportResult(
    val outputFile: File,
    val extensionOverride: String? = null,
    val mimeTypeOverride: String? = null,
    val baseNameSuffix: String = ""
)

@Singleton
class ImageConverter @Inject constructor(
    private val mediaConverter: MediaConverter,
    private val imagePrivacyAndLivePhotoEngine: ImagePrivacyAndLivePhotoEngine
) {
    constructor() : this(MediaConverter(), ImagePrivacyAndLivePhotoEngine())

    suspend fun convertSingleImage(
        sourceFile: File,
        sourceFormat: FileFormat,
        targetFormat: FileFormat,
        quality: QualityPreset,
        outputFile: File,
        editOptions: ImageEditOptions = ImageEditOptions(),
        onProgress: (Float) -> Unit
    ): ImageExportResult = withContext(Dispatchers.IO) {
        onProgress(0.15f)
        if (sourceFormat == FileFormat.PDF) {
            return@withContext renderPdfToImages(sourceFile, targetFormat, quality, outputFile, onProgress)
        }

        // Preserve animation frames & delays when converting GIF / APNG -> WebP (unless static edit transforms are requested)
        if ((sourceFormat == FileFormat.GIF || sourceFormat == FileFormat.APNG) &&
            targetFormat == FileFormat.WEBP &&
            !editOptions.hasAnyTransform
        ) {
            AnimatedWebpEncoder.convertToAnimatedWebp(
                sourceFile = sourceFile,
                sourceFormat = sourceFormat,
                quality = quality,
                outputFile = outputFile,
                onProgress = onProgress
            )
            return@withContext ImageExportResult(outputFile)
        }

        if (targetFormat == FileFormat.PDF) {
            val hasPixelEdits = editOptions.grayscale ||
                editOptions.trimTransparent ||
                editOptions.hasScaleChange ||
                editOptions.rotation != ImageRotationOption.NONE ||
                editOptions.flipHorizontal ||
                editOptions.flipVertical ||
                editOptions.cropAspect != ImageCropAspect.NONE ||
                editOptions.watermarkText.isNotBlank()
            if (hasPixelEdits) {
                val pdfMaxSide = when (quality) {
                    QualityPreset.FAST_COMPRESS -> 1240
                    QualityPreset.RECOMMENDED -> 1654
                    QualityPreset.LOSSLESS -> 2048
                }
                val decoded = decodeBitmapSafely(sourceFile, sourceFormat, quality, maxSideOverride = pdfMaxSide)
                onProgress(0.45f)
                val edited = try {
                    applyImageEdits(decoded, editOptions)
                } catch (t: Throwable) {
                    if (!decoded.isRecycled) decoded.recycle()
                    throw t
                }
                if (edited !== decoded && !decoded.isRecycled) decoded.recycle()
                onProgress(0.70f)
                try {
                    if (editOptions.splitLongImageToA4Pages && LongImagePdfEngine.isLongImage(edited.width, edited.height)) {
                        val pdfDocument = PdfDocument()
                        try {
                            LongImagePdfEngine.writeBitmapAsPaginatedA4Pdf(
                                bitmap = edited,
                                pdfDocument = pdfDocument,
                                startPageNumber = 1,
                                onProgress = { p -> onProgress(0.70f + 0.24f * p) }
                            )
                            outputFile.outputStream().use { out ->
                                pdfDocument.writeTo(out)
                                out.flush()
                            }
                        } finally {
                            pdfDocument.close()
                        }
                    } else {
                        writeSingleBitmapToPdf(edited, outputFile)
                    }
                    onProgress(0.95f)
                } finally {
                    if (!edited.isRecycled) edited.recycle()
                }
                return@withContext ImageExportResult(outputFile)
            }
            mergeImagesToPdf(
                sources = listOf(sourceFile to sourceFormat),
                quality = quality,
                outputFile = outputFile,
                splitLongImages = editOptions.splitLongImageToA4Pages,
                onProgress = onProgress
            )
            return@withContext ImageExportResult(outputFile)
        }

        val pureExifStrip = editOptions.stripExif &&
            sourceFormat == targetFormat &&
            !editOptions.grayscale &&
            !editOptions.trimTransparent &&
            !editOptions.hasScaleChange &&
            editOptions.rotation == ImageRotationOption.NONE &&
            !editOptions.flipHorizontal &&
            !editOptions.flipVertical &&
            editOptions.cropAspect == ImageCropAspect.NONE &&
            editOptions.imageQualityPercent == 100 &&
            editOptions.targetSizeKb <= 0 &&
            editOptions.watermarkText.isBlank()
        if (pureExifStrip && imagePrivacyAndLivePhotoEngine.stripExifLossless(sourceFile, outputFile, sourceFormat)) {
            onProgress(0.95f)
            return@withContext ImageExportResult(outputFile)
        }

        val decoded = decodeBitmapSafely(sourceFile, sourceFormat, quality)
        onProgress(0.45f)
        val edited = try {
            applyImageEdits(decoded, editOptions)
        } catch (t: Throwable) {
            if (!decoded.isRecycled) decoded.recycle()
            throw t
        }
        if (edited !== decoded && !decoded.isRecycled) {
            decoded.recycle()
        }
        onProgress(0.65f)
        try {
            val matteColor = (0xFF000000L or (editOptions.matteBackgroundArgb and 0xFFFFFFL)).toInt()
            val bitmapToWrite = if ((targetFormat == FileFormat.JPG || targetFormat == FileFormat.HEIC) && edited.hasAlpha()) {
                flattenAlphaWithColor(edited, matteColor)
            } else {
                edited
            }
            try {
                if (editOptions.targetSizeKb > 0 && ImageTargetSizeEngine.supportsTargetSizeKb(targetFormat)) {
                    ImageTargetSizeEngine.compressToTargetKb(
                        bitmap = bitmapToWrite,
                        targetFormat = targetFormat,
                        targetSizeKb = editOptions.targetSizeKb,
                        outputFile = outputFile,
                        onProgress = onProgress
                    )
                } else {
                    compressBitmap(
                        bitmap = bitmapToWrite,
                        targetFormat = targetFormat,
                        quality = quality,
                        outputFile = outputFile,
                        imageQualityPercent = editOptions.imageQualityPercent,
                        multiSizeIco = editOptions.multiSizeIco
                    )
                    onProgress(0.92f)
                }
            } finally {
                if (bitmapToWrite !== edited) {
                    bitmapToWrite.recycle()
                }
            }
        } finally {
            edited.recycle()
        }
        ImageExportResult(outputFile)
    }

    /**
     * Stamps a single or tiled rotated text watermark directly onto a raster image (JPG / PNG / WebP)
     * using Android's Skia Canvas (100% offline, full CJK / Unicode support, preserves PNG/WebP alpha).
     */
    suspend fun watermarkImage(
        sourceFile: File,
        sourceFormat: FileFormat,
        targetFormat: FileFormat,
        text: String,
        opacity: Float,
        angleDegrees: Float,
        fontSizeSp: Float,
        tiled: Boolean,
        colorArgb: Long,
        quality: QualityPreset,
        outputFile: File,
        onProgress: (Float) -> Unit
    ): ImageExportResult = withContext(Dispatchers.IO) {
        onProgress(0.12f)
        val safeText = text.trim().ifBlank { "OmniFormat" }
        val decoded = decodeBitmapSafely(sourceFile, sourceFormat, quality)
        onProgress(0.40f)
        val canvasBitmap = if (decoded.isMutable && decoded.config == Bitmap.Config.ARGB_8888) {
            decoded
        } else {
            val copy = decoded.copy(Bitmap.Config.ARGB_8888, true)
                ?: Bitmap.createBitmap(decoded.width, decoded.height, Bitmap.Config.ARGB_8888).also { bmp ->
                    Canvas(bmp).drawBitmap(decoded, 0f, 0f, null)
                }
            decoded.recycle()
            copy
        }
        try {
            drawWatermarkOnBitmap(
                canvasBitmap = canvasBitmap,
                text = safeText,
                opacity = opacity,
                angleDegrees = angleDegrees,
                fontSizeSp = fontSizeSp,
                tiled = tiled,
                colorArgb = colorArgb
            )
            onProgress(0.68f)

            val bitmapToWrite = if ((targetFormat == FileFormat.JPG || targetFormat == FileFormat.HEIC) && canvasBitmap.hasAlpha()) {
                flattenAlphaWithColor(canvasBitmap, Color.WHITE)
            } else {
                canvasBitmap
            }
            try {
                compressBitmap(
                    bitmap = bitmapToWrite,
                    targetFormat = targetFormat,
                    quality = quality,
                    outputFile = outputFile
                )
                onProgress(0.94f)
            } finally {
                if (bitmapToWrite !== canvasBitmap) {
                    bitmapToWrite.recycle()
                }
            }
        } finally {
            if (!canvasBitmap.isRecycled) {
                canvasBitmap.recycle()
            }
        }
        ImageExportResult(outputFile)
    }

    /**
     * Slices a raster image into a centered square grid (`3×3` = 9 tiles, `3×2` = 6 tiles, or
     * `3×1` = 3 tiles) and packages all tiles in row-major reading order (`tile_01..tile_09`) into
     * a single ZIP archive (100% offline, lossless square crop, white matte flatten for JPG).
     */
    suspend fun splitImageToGridZip(
        sourceFile: File,
        sourceFormat: FileFormat,
        targetFormat: FileFormat,
        gridMode: com.omniformat.app.domain.model.ImageGridMode,
        quality: QualityPreset,
        outputFile: File,
        onProgress: (Float) -> Unit
    ): ImageExportResult = withContext(Dispatchers.IO) {
        onProgress(0.10f)
        val decoded = decodeBitmapSafely(sourceFile, sourceFormat, quality)
        onProgress(0.30f)
        val zipFile = File(outputFile.parentFile, "${outputFile.nameWithoutExtension}.zip")
        val rects = computeGridTileRects(decoded.width, decoded.height, gridMode.cols, gridMode.rows)
        val buffer = ByteArrayOutputStream(256 * 1024)
        try {
            ZipOutputStream(BufferedOutputStream(zipFile.outputStream())).use { zipOut ->
                rects.forEachIndexed { idx, rect ->
                    currentCoroutineContext().ensureActive()
                    val tile = Bitmap.createBitmap(decoded, rect[0], rect[1], rect[2], rect[3])
                    try {
                        val toWrite = if ((targetFormat == FileFormat.JPG || targetFormat == FileFormat.HEIC) && tile.hasAlpha()) {
                            flattenAlphaWithColor(tile, Color.WHITE)
                        } else {
                            tile
                        }
                        try {
                            buffer.reset()
                            writeBitmapToStream(toWrite, targetFormat, quality, buffer, outputFile.parentFile)
                            val entryName = String.format(
                                Locale.ROOT,
                                "grid_%02d.%s",
                                idx + 1,
                                targetFormat.extension
                            )
                            zipOut.putNextEntry(ZipEntry(entryName))
                            buffer.writeTo(zipOut)
                            zipOut.closeEntry()
                        } finally {
                            if (toWrite !== tile) toWrite.recycle()
                        }
                    } finally {
                        tile.recycle()
                    }
                    onProgress(0.32f + 0.62f * ((idx + 1).toFloat() / rects.size))
                }
                zipOut.flush()
            }
            onProgress(0.96f)
            ImageExportResult(
                outputFile = zipFile,
                extensionOverride = "zip",
                mimeTypeOverride = "application/zip",
                baseNameSuffix = "_${gridMode.cols}x${gridMode.rows}"
            )
        } catch (t: Throwable) {
            zipFile.delete()
            throw t
        } finally {
            if (!decoded.isRecycled) decoded.recycle()
        }
    }

    /**
     * Slices a raster image into individual grid tile files inside [outputDir] (for multi-step
     * pipelines so downstream image steps can watermark/compress each tile before packing).
     */
    internal suspend fun splitImageToGridFiles(
        sourceFile: File,
        sourceFormat: FileFormat,
        targetFormat: FileFormat,
        gridMode: com.omniformat.app.domain.model.ImageGridMode,
        quality: QualityPreset,
        outputDir: File,
        baseNamePrefix: String = "grid",
        onProgress: (Float) -> Unit
    ): List<Pair<File, FileFormat>> = withContext(Dispatchers.IO) {
        onProgress(0.10f)
        val decoded = decodeBitmapSafely(sourceFile, sourceFormat, quality)
        val rects = computeGridTileRects(decoded.width, decoded.height, gridMode.cols, gridMode.rows)
        val outputs = mutableListOf<Pair<File, FileFormat>>()
        try {
            rects.forEachIndexed { idx, rect ->
                currentCoroutineContext().ensureActive()
                val tile = Bitmap.createBitmap(decoded, rect[0], rect[1], rect[2], rect[3])
                try {
                    val toWrite = if ((targetFormat == FileFormat.JPG || targetFormat == FileFormat.HEIC) && tile.hasAlpha()) {
                        flattenAlphaWithColor(tile, Color.WHITE)
                    } else {
                        tile
                    }
                    try {
                        val out = File(outputDir, String.format(java.util.Locale.US, "%s_%02d.%s", baseNamePrefix, idx + 1, targetFormat.extension))
                        compressBitmap(toWrite, targetFormat, quality, out)
                        outputs += out to targetFormat
                    } finally {
                        if (toWrite !== tile && !toWrite.isRecycled) toWrite.recycle()
                    }
                } finally {
                    if (!tile.isRecycled) tile.recycle()
                }
                onProgress(0.20f + 0.76f * ((idx + 1).toFloat() / rects.size.coerceAtLeast(1)))
            }
            outputs
        } finally {
            if (!decoded.isRecycled) decoded.recycle()
        }
    }

    private fun drawWatermarkOnBitmap(
        canvasBitmap: Bitmap,
        text: String,
        opacity: Float,
        angleDegrees: Float,
        fontSizeSp: Float,
        tiled: Boolean,
        colorArgb: Long
    ) {
        val safeText = text.trim().ifBlank { return }
        val w = canvasBitmap.width.toFloat()
        val h = canvasBitmap.height.toFloat()
        val canvas = Canvas(canvasBitmap)
        val scaleFactor = (max(w, h) / 842f).coerceIn(0.6f, 6.0f)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            color = (0xFF000000L or (colorArgb and 0xFFFFFFL)).toInt()
            alpha = (opacity.coerceIn(0.05f, 0.85f) * 255f).roundToInt().coerceIn(10, 225)
            textSize = (fontSizeSp.coerceIn(12f, 56f) * scaleFactor).coerceAtLeast(14f)
            textAlign = Paint.Align.CENTER
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
        val fm = paint.fontMetrics
        val baselineOffset = -(fm.ascent + fm.descent) / 2f
        val clampedAngle = angleDegrees.coerceIn(-89f, 89f)

        if (tiled) {
            val textW = paint.measureText(safeText).coerceAtLeast(paint.textSize * 2f)
            val stepX = (textW * 1.48f).coerceAtLeast(paint.textSize * 4.5f)
            val stepY = (paint.textSize * 3.8f).coerceAtLeast(92f * scaleFactor)
            val diag = kotlin.math.hypot(w.toDouble(), h.toDouble()).toFloat()
            canvas.save()
            canvas.translate(w / 2f, h / 2f)
            canvas.rotate(clampedAngle)
            var rowIndex = 0
            var y = -diag * 0.65f
            while (y <= diag * 0.65f) {
                val xShift = if (rowIndex % 2 == 1) stepX * 0.5f else 0f
                var x = -diag * 0.65f - stepX
                while (x <= diag * 0.65f + stepX) {
                    canvas.drawText(safeText, x + xShift, y + baselineOffset, paint)
                    x += stepX
                }
                y += stepY
                rowIndex++
            }
            canvas.restore()
        } else {
            canvas.save()
            canvas.translate(w / 2f, h / 2f)
            canvas.rotate(clampedAngle)
            canvas.drawText(safeText, 0f, baselineOffset, paint)
            canvas.restore()
        }
    }

    suspend fun stitchImages(
        sources: List<Pair<File, FileFormat>>,
        orientation: StitchOrientation,
        targetFormat: FileFormat,
        quality: QualityPreset,
        outputFile: File,
        onProgress: (Float) -> Unit
    ) = withContext(Dispatchers.IO) {
        if (sources.isEmpty()) {
            throw ConversionException(ConversionError.NotEnoughInputs)
        }
        val maxPerImageSide = when (quality) {
            QualityPreset.FAST_COMPRESS -> 1080
            QualityPreset.RECOMMENDED -> 1440
            QualityPreset.LOSSLESS -> 2048
        }

        // Pass 1: measure dimensions using header-only bounds probing whenever possible
        // (avoids full ARGB_8888 pixel decode twice — ~2x faster and half the memory churn).
        val measuredSizes = mutableListOf<Pair<Int, Int>>()
        sources.forEachIndexed { idx, (file, format) ->
            ensureActive()
            measuredSizes += probeImageDimensions(file, format, quality, maxPerImageSide)
            onProgress(0.05f + 0.15f * ((idx + 1).toFloat() / sources.size))
        }

        // Align all tiles to a shared cross-axis dimension, bounded by safe canvas limits
        var crossTarget = if (orientation == StitchOrientation.VERTICAL) {
            measuredSizes.maxOf { it.first }.coerceIn(64, maxPerImageSide)
        } else {
            measuredSizes.maxOf { it.second }.coerceIn(64, maxPerImageSide)
        }

        fun computeTileSizes(cross: Int): IntArray = IntArray(measuredSizes.size) { idx ->
            val (w, h) = measuredSizes[idx]
            if (orientation == StitchOrientation.VERTICAL) {
                (h.toDouble() * cross / w.coerceAtLeast(1)).roundToInt().coerceAtLeast(1)
            } else {
                (w.toDouble() * cross / h.coerceAtLeast(1)).roundToInt().coerceAtLeast(1)
            }
        }

        var tileSizes = computeTileSizes(crossTarget)
        var totalMain = tileSizes.sumOf { it.toLong() }
        if (totalMain > MAX_STITCH_MAIN_AXIS) {
            crossTarget = (crossTarget * (MAX_STITCH_MAIN_AXIS.toDouble() / totalMain)).roundToInt().coerceAtLeast(64)
            tileSizes = computeTileSizes(crossTarget)
            totalMain = tileSizes.sumOf { it.toLong() }
        }
        val totalPixels = crossTarget.toLong() * totalMain
        if (totalPixels > MAX_STITCH_TOTAL_PIXELS) {
            val factor = kotlin.math.sqrt(MAX_STITCH_TOTAL_PIXELS.toDouble() / totalPixels.toDouble())
            crossTarget = (crossTarget * factor).roundToInt().coerceAtLeast(64)
            tileSizes = computeTileSizes(crossTarget)
            totalMain = tileSizes.sumOf { it.toLong() }
        }

        val outW = if (orientation == StitchOrientation.VERTICAL) crossTarget else totalMain.toInt().coerceAtLeast(1)
        val outH = if (orientation == StitchOrientation.VERTICAL) totalMain.toInt().coerceAtLeast(1) else crossTarget

        val stitched = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(stitched)
            if (targetFormat == FileFormat.JPG) {
                canvas.drawColor(Color.WHITE)
            } else {
                canvas.drawColor(Color.TRANSPARENT)
            }
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            var cursor = 0

            // Pass 2: decode one-by-one and draw into exact integer slot bounds (zero float rounding drift)
            sources.forEachIndexed { idx, (file, format) ->
                ensureActive()
                val tile = decodeBitmapSafely(file, format, quality, maxSideOverride = maxPerImageSide)
                try {
                    val slotSpan = tileSizes[idx]
                    val destRect = if (orientation == StitchOrientation.VERTICAL) {
                        RectF(0f, cursor.toFloat(), crossTarget.toFloat(), (cursor + slotSpan).toFloat())
                    } else {
                        RectF(cursor.toFloat(), 0f, (cursor + slotSpan).toFloat(), crossTarget.toFloat())
                    }
                    cursor += slotSpan
                    canvas.drawBitmap(tile, null, destRect, paint)
                } finally {
                    tile.recycle()
                }
                onProgress(0.30f + 0.55f * ((idx + 1).toFloat() / sources.size))
            }

            compressBitmap(stitched, targetFormat, quality, outputFile)
            onProgress(0.95f)
        } finally {
            stitched.recycle()
        }
    }

    suspend fun mergeImagesToPdf(
        sources: List<Pair<File, FileFormat>>,
        quality: QualityPreset,
        outputFile: File,
        splitLongImages: Boolean = false,
        onProgress: (Float) -> Unit
    ) = withContext(Dispatchers.IO) {
        if (sources.isEmpty()) {
            throw ConversionException(ConversionError.NotEnoughInputs)
        }
        val pdfDocument = PdfDocument()
        val filterPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        try {
            val total = sources.size.toFloat()
            var nextPageNumber = 1
            sources.forEachIndexed { index, (file, format) ->
                ensureActive()
                val baseProgress = 0.12f + 0.78f * (index / total)
                val spanProgress = 0.78f / total

                if (splitLongImages) {
                    val streamedNextPage = LongImagePdfEngine.tryAppendLongFileViaRegionDecoder(
                        sourceFile = file,
                        sourceFormat = format,
                        quality = quality,
                        pdfDocument = pdfDocument,
                        startPageNumber = nextPageNumber,
                        onProgress = { p -> onProgress(baseProgress + spanProgress * p) }
                    )
                    if (streamedNextPage != null) {
                        nextPageNumber = streamedNextPage
                        return@forEachIndexed
                    }
                }

                val pdfMaxSide = when (quality) {
                    QualityPreset.FAST_COMPRESS -> 1240
                    QualityPreset.RECOMMENDED -> 1654
                    QualityPreset.LOSSLESS -> 2048
                }
                val bitmap = decodeBitmapSafely(file, format, quality, maxSideOverride = pdfMaxSide)
                try {
                    if (splitLongImages && LongImagePdfEngine.isLongImage(bitmap.width, bitmap.height)) {
                        nextPageNumber = LongImagePdfEngine.writeBitmapAsPaginatedA4Pdf(
                            bitmap = bitmap,
                            pdfDocument = pdfDocument,
                            startPageNumber = nextPageNumber,
                            onProgress = { p -> onProgress(baseProgress + spanProgress * p) }
                        )
                    } else {
                        val isLandscape = bitmap.width > bitmap.height * 1.15f
                        val pageWidth = if (isLandscape) A4_HEIGHT_PT else A4_WIDTH_PT
                        val pageHeight = if (isLandscape) A4_WIDTH_PT else A4_HEIGHT_PT
                        val pageInfo = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, nextPageNumber).create()
                        val page = pdfDocument.startPage(pageInfo)

                        val canvas = page.canvas
                        canvas.drawColor(Color.WHITE)

                        val margin = 20f
                        val availW = pageWidth - margin * 2f
                        val availH = pageHeight - margin * 2f
                        val scale = min(availW / bitmap.width.toFloat(), availH / bitmap.height.toFloat())
                        val drawW = bitmap.width * scale
                        val drawH = bitmap.height * scale
                        val left = (pageWidth - drawW) / 2f
                        val top = (pageHeight - drawH) / 2f
                        val dest = RectF(left, top, left + drawW, top + drawH)

                        canvas.drawBitmap(bitmap, null, dest, filterPaint)
                        pdfDocument.finishPage(page)
                        nextPageNumber++
                    }
                } finally {
                    bitmap.recycle()
                }
                onProgress(baseProgress + spanProgress)
            }

            outputFile.outputStream().use { out ->
                pdfDocument.writeTo(out)
                out.flush()
            }
            onProgress(0.95f)
        } finally {
            pdfDocument.close()
        }
    }

    private fun writeSingleBitmapToPdf(bitmap: Bitmap, outputFile: File) {
        val pdfDocument = PdfDocument()
        val filterPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        try {
            val isLandscape = bitmap.width > bitmap.height * 1.15f
            val pageWidth = if (isLandscape) A4_HEIGHT_PT else A4_WIDTH_PT
            val pageHeight = if (isLandscape) A4_WIDTH_PT else A4_HEIGHT_PT
            val page = pdfDocument.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, 1).create())
            val canvas = page.canvas
            canvas.drawColor(Color.WHITE)

            val margin = 20f
            val availW = pageWidth - margin * 2f
            val availH = pageHeight - margin * 2f
            val scale = min(availW / bitmap.width.toFloat(), availH / bitmap.height.toFloat())
            val drawW = bitmap.width * scale
            val drawH = bitmap.height * scale
            val left = (pageWidth - drawW) / 2f
            val top = (pageHeight - drawH) / 2f
            canvas.drawBitmap(bitmap, null, RectF(left, top, left + drawW, top + drawH), filterPaint)
            pdfDocument.finishPage(page)

            outputFile.outputStream().use { out ->
                pdfDocument.writeTo(out)
                out.flush()
            }
        } finally {
            pdfDocument.close()
        }
    }

    suspend fun renderPdfToLongImage(
        pdfFile: File,
        targetFormat: FileFormat,
        quality: QualityPreset,
        outputFile: File,
        onProgress: (Float) -> Unit
    ) = withContext(Dispatchers.IO) {
        val targetWidth = when (quality) {
            QualityPreset.FAST_COMPRESS -> 960
            QualityPreset.RECOMMENDED -> 1280
            QualityPreset.LOSSLESS -> 1680
        }
        ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
            PdfRenderer(descriptor).use { renderer ->
                val pageCount = renderer.pageCount
                if (pageCount <= 0) {
            throw ConversionException(ConversionError.EmptyDocument)
        }

                val pageSizes = List(pageCount) { idx ->
                    renderer.openPage(idx).use { page -> page.width.coerceAtLeast(1) to page.height.coerceAtLeast(1) }
                }

                var finalWidth = targetWidth
                fun totalHeightFor(w: Int): Long = pageSizes.sumOf { (pw, ph) ->
                    (ph.toDouble() * w / pw).roundToInt().coerceAtLeast(1).toLong()
                }

                var totalHeight = totalHeightFor(finalWidth)
                if (totalHeight > MAX_STITCH_MAIN_AXIS) {
                    finalWidth = (finalWidth * (MAX_STITCH_MAIN_AXIS.toDouble() / totalHeight)).roundToInt().coerceAtLeast(64)
                    totalHeight = totalHeightFor(finalWidth)
                }
                val totalPixels = finalWidth.toLong() * totalHeight
                if (totalPixels > MAX_STITCH_TOTAL_PIXELS) {
                    val factor = kotlin.math.sqrt(MAX_STITCH_TOTAL_PIXELS.toDouble() / totalPixels.toDouble())
                    finalWidth = (finalWidth * factor).roundToInt().coerceAtLeast(64)
                    totalHeight = totalHeightFor(finalWidth)
                }

                val outBmp = Bitmap.createBitmap(finalWidth, totalHeight.toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                try {
                    val canvas = Canvas(outBmp)
                    canvas.drawColor(Color.WHITE)
                    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                    var cursorY = 0f

                    for (index in 0 until pageCount) {
                        ensureActive()
                        val (pw, ph) = pageSizes[index]
                        val drawH = (ph.toFloat() * finalWidth / pw).roundToInt().coerceAtLeast(1)
                        val pageBmp = Bitmap.createBitmap(finalWidth, drawH, Bitmap.Config.ARGB_8888)
                        try {
                            pageBmp.eraseColor(Color.WHITE)
                            renderer.openPage(index).use { page ->
                                page.render(pageBmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            }
                            canvas.drawBitmap(pageBmp, 0f, cursorY, paint)
                            cursorY += drawH.toFloat()
                        } finally {
                            pageBmp.recycle()
                        }
                        onProgress(0.15f + 0.72f * ((index + 1).toFloat() / pageCount))
                    }

                    compressBitmap(outBmp, targetFormat, quality, outputFile)
                    onProgress(0.95f)
                } finally {
                    outBmp.recycle()
                }
            }
        }
    }

    private suspend fun renderPdfToImages(
        pdfFile: File,
        targetFormat: FileFormat,
        quality: QualityPreset,
        outputFile: File,
        onProgress: (Float) -> Unit
    ): ImageExportResult {
        val scale = when (quality) {
            QualityPreset.FAST_COMPRESS -> 1.5f
            QualityPreset.RECOMMENDED -> 2.0f
            QualityPreset.LOSSLESS -> 2.8f
        }
        val pfd = ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY)
        return pfd.use { descriptor ->
            PdfRenderer(descriptor).use { renderer ->
                val pageCount = renderer.pageCount
                if (pageCount <= 0) {
            throw ConversionException(ConversionError.EmptyDocument)
        }

                if (pageCount == 1) {
                    renderPdfPage(renderer, 0, scale) { bitmap ->
                        onProgress(0.65f)
                        compressBitmap(bitmap, targetFormat, quality, outputFile)
                        onProgress(0.92f)
                    }
                    return@use ImageExportResult(outputFile)
                }

                val zipFile = File(outputFile.parentFile, "${outputFile.nameWithoutExtension}.zip")
                val buffer = ByteArrayOutputStream(256 * 1024)
                try {
                    ZipOutputStream(BufferedOutputStream(zipFile.outputStream())).use { zipOut ->
                        for (index in 0 until pageCount) {
                            currentCoroutineContext().ensureActive()
                            val pageBitmap = renderer.openPage(index).use { page ->
                                val (width, height) = computeSafePdfPageSize(page.width, page.height, scale)
                                Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { bmp ->
                                    bmp.eraseColor(Color.WHITE)
                                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                }
                            }
                            try {
                                buffer.reset()
                                writeBitmapToStream(pageBitmap, targetFormat, quality, buffer, outputFile.parentFile)
                                val entryName = String.format(
                                    Locale.ROOT,
                                    "page_%03d.%s",
                                    index + 1,
                                    targetFormat.extension
                                )
                                zipOut.putNextEntry(ZipEntry(entryName))
                                buffer.writeTo(zipOut)
                                zipOut.closeEntry()
                            } finally {
                                pageBitmap.recycle()
                            }
                            onProgress(0.15f + 0.78f * ((index + 1f) / pageCount))
                        }
                    }
                } catch (t: Throwable) {
                    runCatching { zipFile.delete() }
                    throw t
                }
                outputFile.delete()
                ImageExportResult(
                    outputFile = zipFile,
                    extensionOverride = "zip",
                    mimeTypeOverride = "application/zip",
                    baseNameSuffix = "_pages"
                )
            }
        }
    }

    /**
     * Renders PDF pages to individual image files inside [outputDir] (capped at [maxPages] for OOM/disk safety)
     * so multi-step pipelines can run downstream image watermarking, compression, or stitching.
     */
    internal suspend fun renderPdfToImageFiles(
        pdfFile: File,
        targetFormat: FileFormat,
        quality: QualityPreset,
        outputDir: File,
        baseNamePrefix: String = "page",
        maxPages: Int = 150,
        onProgress: (Float) -> Unit
    ): List<Pair<File, FileFormat>> = withContext(Dispatchers.IO) {
        val scale = when (quality) {
            QualityPreset.FAST_COMPRESS -> 1.5f
            QualityPreset.RECOMMENDED -> 2.0f
            QualityPreset.LOSSLESS -> 2.8f
        }
        val outputs = mutableListOf<Pair<File, FileFormat>>()
        val pfd = ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY)
        pfd.use { descriptor ->
            PdfRenderer(descriptor).use { renderer ->
                val pageCount = renderer.pageCount
                if (pageCount <= 0) {
            throw ConversionException(ConversionError.EmptyDocument)
        }
                if (pageCount > maxPages) {
            throw ConversionException(ConversionError.FileSizeLimitExceeded("$maxPages pages"))
        }
                for (index in 0 until pageCount) {
                    currentCoroutineContext().ensureActive()
                    val out = File(outputDir, String.format(java.util.Locale.US, "%s_%03d.%s", baseNamePrefix, index + 1, targetFormat.extension))
                    renderPdfPage(renderer, index, scale) { bitmap ->
                        compressBitmap(bitmap, targetFormat, quality, out)
                    }
                    outputs += out to targetFormat
                    onProgress(0.08f + 0.88f * ((index + 1).toFloat() / pageCount))
                }
            }
        }
        outputs
    }

    private inline fun renderPdfPage(
        renderer: PdfRenderer,
        pageIndex: Int,
        scale: Float,
        onBitmapReady: (Bitmap) -> Unit
    ) {
        renderer.openPage(pageIndex).use { page ->
            val (width, height) = computeSafePdfPageSize(page.width, page.height, scale)
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            try {
                bitmap.eraseColor(Color.WHITE)
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                onBitmapReady(bitmap)
            } finally {
                bitmap.recycle()
            }
        }
    }

    private suspend fun probeImageDimensions(
        file: File,
        format: FileFormat,
        quality: QualityPreset,
        maxSide: Int
    ): Pair<Int, Int> {
        if (format in FAST_BOUNDS_PROBE_FORMATS) {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, opts)
            var w = opts.outWidth
            var h = opts.outHeight
            if (w > 0 && h > 0) {
                val orientation = runCatching {
                    ExifInterface(file.absolutePath).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL
                    )
                }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
                if (orientation == ExifInterface.ORIENTATION_ROTATE_90 ||
                    orientation == ExifInterface.ORIENTATION_ROTATE_270 ||
                    orientation == ExifInterface.ORIENTATION_TRANSPOSE ||
                    orientation == ExifInterface.ORIENTATION_TRANSVERSE
                ) {
                    val tmp = w
                    w = h
                    h = tmp
                }
                val longest = max(w, h)
                return if (longest > maxSide && longest > 0) {
                    val ratio = maxSide.toFloat() / longest.toFloat()
                    (w * ratio).roundToInt().coerceAtLeast(1) to (h * ratio).roundToInt().coerceAtLeast(1)
                } else {
                    w to h
                }
            }
        }
        val bmp = decodeBitmapSafely(file, format, quality, maxSideOverride = maxSide)
        return try {
            bmp.width to bmp.height
        } finally {
            bmp.recycle()
        }
    }

    internal suspend fun decodeBitmapSafely(
        file: File,
        format: FileFormat,
        quality: QualityPreset,
        maxSideOverride: Int? = null
    ): Bitmap {
        val maxSide = maxSideOverride ?: when (quality) {
            QualityPreset.FAST_COMPRESS -> 1920
            QualityPreset.RECOMMENDED -> 3072
            QualityPreset.LOSSLESS -> 4096
        }

        return when (format) {
            FileFormat.SVG -> decodeSvgToBitmap(file, maxSide)
            FileFormat.ICO -> ImageCodecSupport.decodeIco(file, maxSide)
                ?: decodeViaFfmpegBridge(file, maxSide)
            FileFormat.PSD -> ImageCodecSupport.decodePsdComposite(file, maxSide)
                ?: decodeViaFfmpegBridge(file, maxSide)
            FileFormat.TGA -> (if (file.length() <= MAX_RAW_RASTER_FILE_BYTES) {
                ImagePrivacyAndLivePhotoEngine.decodeTga(file.readBytes(), maxSide = maxSide)
            } else null) ?: decodeViaFfmpegBridge(file, maxSide)
            FileFormat.PPM -> (if (file.length() <= MAX_RAW_RASTER_FILE_BYTES) {
                ImagePrivacyAndLivePhotoEngine.decodePpm(file.readBytes(), maxSide = maxSide)
            } else null) ?: decodeViaFfmpegBridge(file, maxSide)
            FileFormat.TIFF -> decodeViaFfmpegBridge(file, maxSide)
            FileFormat.AVIF -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    decodeWithImageDecoder(file, maxSide)
                } else {
                    decodeViaFfmpegBridge(file, maxSide)
                }
            }
            else -> decodeWithImageDecoder(file, maxSide)
        }
    }

    private fun decodeWithImageDecoder(file: File, maxSide: Int): Bitmap {
        val source = ImageDecoder.createSource(file)
        return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val srcW = info.size.width
            val srcH = info.size.height
            val longest = max(srcW, srcH)
            if (longest > maxSide && longest > 0) {
                val ratio = maxSide.toFloat() / longest.toFloat()
                decoder.setTargetSize(
                    (srcW * ratio).roundToInt().coerceAtLeast(1),
                    (srcH * ratio).roundToInt().coerceAtLeast(1)
                )
            }
        }
    }

    private suspend fun decodeViaFfmpegBridge(file: File, maxSide: Int): Bitmap {
        val tempDir = file.parentFile ?: File(System.getProperty("java.io.tmpdir") ?: ".")
        val tempPng = File.createTempFile("omni_img_dec_", ".png", tempDir)
        return try {
            mediaConverter.transcodeSingleImageFrame(file, tempPng)
            decodeWithImageDecoder(tempPng, maxSide)
        } finally {
            tempPng.delete()
        }
    }

    private fun decodeSvgToBitmap(file: File, maxSide: Int): Bitmap {
        val bytes = readAndValidateSvgBytes(file)
        SVG.registerExternalFileResolver(denyAllSvgResolver)
        val svg = ByteArrayInputStream(bytes).use { SVG.getFromInputStream(it) }
        val viewBox = svg.documentViewBox
        val docWidth = svg.documentWidth.takeIf { it > 0f }
            ?: viewBox?.width()?.takeIf { it > 0f }
            ?: 1024f
        val docHeight = svg.documentHeight.takeIf { it > 0f }
            ?: viewBox?.height()?.takeIf { it > 0f }
            ?: 1024f
        val targetMax = min(maxSide, 2400).toFloat()
        val scale = targetMax / max(docWidth, docHeight)
        val outW = (docWidth * scale).roundToInt().coerceAtLeast(64)
        val outH = (docHeight * scale).roundToInt().coerceAtLeast(64)

        // Ensure SVGs lacking an explicit viewBox scale properly instead of rendering at 1:1 in the top-left corner.
        if (viewBox == null) {
            svg.setDocumentViewBox(0f, 0f, docWidth, docHeight)
        }
        svg.setDocumentWidth("100%")
        svg.setDocumentHeight("100%")

        val bitmap = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        svg.renderToCanvas(canvas)
        return bitmap
    }

    private fun flattenAlphaWithColor(source: Bitmap, bgColor: Int): Bitmap {
        val flattened = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(flattened)
        canvas.drawColor(bgColor)
        canvas.drawBitmap(source, 0f, 0f, null)
        return flattened
    }

    private suspend fun compressBitmap(
        bitmap: Bitmap,
        targetFormat: FileFormat,
        quality: QualityPreset,
        outputFile: File,
        imageQualityPercent: Int = 100,
        multiSizeIco: Boolean = true
    ) {
        if (targetFormat == FileFormat.TIFF) {
            encodeTiffViaFfmpeg(bitmap, quality, outputFile)
            return
        }
        if (targetFormat == FileFormat.HEIC) {
            encodeHeicWithHeifWriter(bitmap, quality, outputFile, imageQualityPercent)
            return
        }
        outputFile.outputStream().use { out ->
            writeBitmapToStream(bitmap, targetFormat, quality, out, outputFile.parentFile, imageQualityPercent, multiSizeIco)
            out.flush()
        }
    }

    private suspend fun writeBitmapToStream(
        bitmap: Bitmap,
        targetFormat: FileFormat,
        quality: QualityPreset,
        out: OutputStream,
        workDir: File?,
        imageQualityPercent: Int = 100,
        multiSizeIco: Boolean = true
    ) {
        when (targetFormat) {
            FileFormat.BMP -> ImageCodecSupport.writeBmp(bitmap, out)
            FileFormat.ICO -> ImageCodecSupport.writeIco(bitmap, out, multiSize = multiSizeIco)
            FileFormat.TIFF -> {
                val tempTiff = File.createTempFile("omni_img_tiff_", ".tiff", workDir ?: File(System.getProperty("java.io.tmpdir") ?: "."))
                try {
                    encodeTiffViaFfmpeg(bitmap, quality, tempTiff)
                    tempTiff.inputStream().use { it.copyTo(out) }
                } finally {
                    tempTiff.delete()
                }
            }
            FileFormat.HEIC -> {
                val tempHeic = File.createTempFile("omni_img_heic_", ".heic", workDir ?: File(System.getProperty("java.io.tmpdir") ?: "."))
                try {
                    encodeHeicWithHeifWriter(bitmap, quality, tempHeic, imageQualityPercent)
                    tempHeic.inputStream().use { it.copyTo(out) }
                } finally {
                    tempHeic.delete()
                }
            }
            else -> compressBitmapToStream(bitmap, targetFormat, quality, out, imageQualityPercent)
        }
    }

    private fun encodeHeicWithHeifWriter(
        bitmap: Bitmap,
        quality: QualityPreset,
        outputFile: File,
        imageQualityPercent: Int
    ) {
        val heifQuality = if (imageQualityPercent in 10..99) {
            imageQualityPercent
        } else {
            when (quality) {
                QualityPreset.FAST_COMPRESS -> 72
                QualityPreset.RECOMMENDED -> 86
                QualityPreset.LOSSLESS -> 96
            }
        }
        // HEVC encoders require even dimensions >= 2
        val targetW = (bitmap.width and 1.inv()).coerceAtLeast(2)
        val targetH = (bitmap.height and 1.inv()).coerceAtLeast(2)
        val prepared = if (targetW != bitmap.width || targetH != bitmap.height) {
            Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
        } else {
            bitmap
        }
        try {
            outputFile.delete()
            androidx.heifwriter.HeifWriter.Builder(
                outputFile.absolutePath,
                prepared.width,
                prepared.height,
                androidx.heifwriter.HeifWriter.INPUT_MODE_BITMAP
            )
                .setQuality(heifQuality)
                .setMaxImages(1)
                .build()
                .use { writer ->
                    writer.start()
                    writer.addBitmap(prepared)
                    writer.stop(15_000L)
                }
            if (!outputFile.exists() || outputFile.length() <= 32L) {
                throw ConversionException(ConversionError.CodecFailure("HEIC empty output"))
            }
        } catch (t: Throwable) {
            outputFile.delete()
            if (t is ConversionException) throw t
            throw ConversionException(ConversionError.CodecFailure(t.message ?: "HEVC encode failed"), t)
        } finally {
            if (prepared !== bitmap) prepared.recycle()
        }
    }

    private suspend fun encodeTiffViaFfmpeg(
        bitmap: Bitmap,
        quality: QualityPreset,
        outputFile: File
    ) {
        val tempDir = outputFile.parentFile ?: File(System.getProperty("java.io.tmpdir") ?: ".")
        val tempPng = File.createTempFile("omni_img_enc_", ".png", tempDir)
        try {
            tempPng.outputStream().use { pngOut ->
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, pngOut)) {
                    throw ConversionException(ConversionError.CodecFailure("PNG intermediate encode failed"))
                }
            }
            val algo = if (quality == QualityPreset.FAST_COMPRESS) "packbits" else "lzw"
            mediaConverter.transcodeSingleImageFrame(
                source = tempPng,
                output = outputFile,
                extraArgs = listOf("-c:v", "tiff", "-compression_algo", algo)
            )
        } finally {
            tempPng.delete()
        }
    }

    private fun compressBitmapToStream(
        bitmap: Bitmap,
        targetFormat: FileFormat,
        quality: QualityPreset,
        out: OutputStream,
        imageQualityPercent: Int = 100
    ) {
        val customQualityActive = imageQualityPercent in 10..99
        val compressFormat = when (targetFormat) {
            FileFormat.JPG -> Bitmap.CompressFormat.JPEG
            FileFormat.PNG -> Bitmap.CompressFormat.PNG
            FileFormat.WEBP -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                if (quality == QualityPreset.LOSSLESS && !customQualityActive) {
                    Bitmap.CompressFormat.WEBP_LOSSLESS
                } else {
                    Bitmap.CompressFormat.WEBP_LOSSY
                }
            } else {
                @Suppress("DEPRECATION")
                Bitmap.CompressFormat.WEBP
            }
            else -> throw ConversionException(ConversionError.UnsupportedConversion(targetLabel = targetFormat.label))
        }

        val qualityValue = when (targetFormat) {
            FileFormat.PNG -> 100
            FileFormat.JPG -> if (customQualityActive) {
                imageQualityPercent
            } else {
                when (quality) {
                    QualityPreset.FAST_COMPRESS -> 72
                    QualityPreset.RECOMMENDED -> 88
                    QualityPreset.LOSSLESS -> 98
                }
            }
            FileFormat.WEBP -> if (customQualityActive) {
                imageQualityPercent
            } else {
                when (quality) {
                    QualityPreset.FAST_COMPRESS -> 72
                    QualityPreset.RECOMMENDED -> 86
                    QualityPreset.LOSSLESS -> 100
                }
            }
            else -> 90
        }

        val ok = bitmap.compress(compressFormat, qualityValue, out)
        if (!ok) {
            throw ConversionException(ConversionError.CodecFailure("encode ${targetFormat.label} failed"))
        }
    }

    private fun applyImageEdits(source: Bitmap, options: ImageEditOptions): Bitmap {
        var current = source
        try {
            if (options.trimTransparent && current.hasAlpha()) {
                val trimmed = trimTransparentEdges(current)
                if (trimmed !== current) {
                    if (current !== source && !current.isRecycled) current.recycle()
                    current = trimmed
                }
            }

            if (options.cropAspect != ImageCropAspect.NONE && current.width > 1 && current.height > 1) {
                val targetRatio = options.cropAspect.ratioWidth / options.cropAspect.ratioHeight
                val currentRatio = current.width.toFloat() / current.height.toFloat()
                val (cropW, cropH) = if (currentRatio > targetRatio) {
                    (current.height * targetRatio).roundToInt().coerceIn(1, current.width) to current.height
                } else {
                    current.width to (current.width / targetRatio).roundToInt().coerceIn(1, current.height)
                }
                if (cropW != current.width || cropH != current.height) {
                    val x = ((current.width - cropW) / 2).coerceAtLeast(0)
                    val y = ((current.height - cropH) / 2).coerceAtLeast(0)
                    val cropped = Bitmap.createBitmap(current, x, y, cropW, cropH)
                    if (current !== source && !current.isRecycled) current.recycle()
                    current = cropped
                }
            }

            val overallFactor = options.overallScalePercent.coerceIn(10, 200) / 100f
            val widthFactor = options.widthScalePercent.coerceIn(10, 200) / 100f
            val heightFactor = options.heightScalePercent.coerceIn(10, 200) / 100f
            var sxFactor = overallFactor * widthFactor
            var syFactor = overallFactor * heightFactor
            // Guard enlarged output dimensions against OOM
            val maxEnlargedW = MAX_EDITED_SIDE.toFloat() / current.width.coerceAtLeast(1)
            val maxEnlargedH = MAX_EDITED_SIDE.toFloat() / current.height.coerceAtLeast(1)
            sxFactor = sxFactor.coerceAtMost(maxEnlargedW)
            syFactor = syFactor.coerceAtMost(maxEnlargedH)

            val needsGeometry = options.hasScaleChange ||
                options.rotation != ImageRotationOption.NONE ||
                options.flipHorizontal ||
                options.flipVertical

            if (needsGeometry) {
                val matrix = Matrix()
                val sx = if (options.flipHorizontal) -sxFactor else sxFactor
                val sy = if (options.flipVertical) -syFactor else syFactor
                matrix.postScale(sx, sy)
                if (options.rotation != ImageRotationOption.NONE) {
                    matrix.postRotate(options.rotation.degrees)
                }
                val transformed = Bitmap.createBitmap(current, 0, 0, current.width, current.height, matrix, true)
                if (current !== source && !current.isRecycled) current.recycle()
                current = transformed
            }

            if (options.grayscale) {
                val gray = Bitmap.createBitmap(current.width, current.height, Bitmap.Config.ARGB_8888)
                try {
                    val canvas = Canvas(gray)
                    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })
                    }
                    canvas.drawBitmap(current, 0f, 0f, paint)
                } catch (t: Throwable) {
                    if (!gray.isRecycled) gray.recycle()
                    throw t
                } finally {
                    if (current !== source && !current.isRecycled) current.recycle()
                }
                current = gray
            }

            if (options.watermarkText.isNotBlank()) {
                val mutable = if (current.isMutable && current.config == Bitmap.Config.ARGB_8888 && current !== source) {
                    current
                } else {
                    val copy = current.copy(Bitmap.Config.ARGB_8888, true)
                        ?: Bitmap.createBitmap(current.width, current.height, Bitmap.Config.ARGB_8888).also { bmp ->
                            try {
                                Canvas(bmp).drawBitmap(current, 0f, 0f, null)
                            } catch (t: Throwable) {
                                if (!bmp.isRecycled) bmp.recycle()
                                throw t
                            }
                        }
                    if (current !== source && !current.isRecycled) current.recycle()
                    copy
                }
                current = mutable
                drawWatermarkOnBitmap(
                    canvasBitmap = mutable,
                    text = options.watermarkText,
                    opacity = options.watermarkOpacity,
                    angleDegrees = -30f,
                    fontSizeSp = 26f,
                    tiled = options.watermarkTiled,
                    colorArgb = options.watermarkColorArgb
                )
            }

            return current
        } catch (t: Throwable) {
            if (current !== source && !current.isRecycled) current.recycle()
            throw t
        }
    }

    private fun trimTransparentEdges(bitmap: Bitmap): Bitmap {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 1 || h <= 1) return bitmap

        val row = IntArray(w)
        var minX = w
        var minY = h
        var maxX = -1
        var maxY = -1

        for (y in 0 until h) {
            bitmap.getPixels(row, 0, w, 0, y, w, 1)
            for (x in 0 until w) {
                if ((row[x] ushr 24) > 8) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }

        if (maxX < minX || maxY < minY) return bitmap
        if (minX == 0 && minY == 0 && maxX == w - 1 && maxY == h - 1) return bitmap
        return Bitmap.createBitmap(bitmap, minX, minY, maxX - minX + 1, maxY - minY + 1)
    }

    companion object {
        // Standard PDF A4 dimensions in points (72 pt/inch)
        private const val A4_WIDTH_PT = 595
        private const val A4_HEIGHT_PT = 842
        private const val MAX_EDITED_SIDE = 4096
        private const val MAX_STITCH_MAIN_AXIS = 16384L
        internal const val MAX_STITCH_TOTAL_PIXELS = 24_000_000L
        private const val MAX_PDF_PAGE_SIDE = 4096
        private const val MAX_PDF_PAGE_PIXELS = 16_000_000L
        private const val MAX_RAW_RASTER_FILE_BYTES = 64L * 1024L * 1024L
        internal const val MAX_SVG_BYTES = 16L * 1024L * 1024L

        private val denyAllSvgResolver: SVGExternalFileResolver by lazy(LazyThreadSafetyMode.PUBLICATION) {
            object : SVGExternalFileResolver() {
                override fun resolveFont(fontFamily: String?, fontWeight: Int, fontStyle: String?): Typeface? = null
                override fun resolveImage(filename: String?): Bitmap? = null
                override fun resolveCSSStyleSheet(url: String?): String? = null
                override fun isFormatSupported(mimeType: String?): Boolean = false
            }
        }

        internal fun readAndValidateSvgBytes(file: File, maxBytes: Long = MAX_SVG_BYTES): ByteArray {
            if (maxBytes < 0L) {
                throw ConversionException(ConversionError.InvalidParameters("SVG maxBytes=$maxBytes"))
            }
            if (file.length() > maxBytes) {
                throw ConversionException(ConversionError.FileSizeLimitExceeded("$maxBytes B"))
            }
            val bytes = file.inputStream().use { ins ->
                BoundedStreamReader.readBoundedBytes(ins, maxBytes, "SVG")
            }
            SafeXmlGuards.rejectEntityDeclarations(bytes)
            return bytes
        }

        private val FAST_BOUNDS_PROBE_FORMATS = setOf(
            FileFormat.JPG, FileFormat.PNG, FileFormat.WEBP,
            FileFormat.BMP, FileFormat.GIF, FileFormat.HEIC
        )

        internal fun computeGridTileRects(
            imageW: Int,
            imageH: Int,
            cols: Int,
            rows: Int
        ): List<IntArray> {
            if (imageW <= 0 || imageH <= 0) {
                throw ConversionException(ConversionError.InvalidParameters("image dimensions"))
            }
            val safeCols = cols.coerceAtLeast(1)
            val safeRows = rows.coerceAtLeast(1)
            val tileSize = min(imageW / safeCols, imageH / safeRows).coerceAtLeast(1)
            val gridW = tileSize * safeCols
            val gridH = tileSize * safeRows
            val originX = ((imageW - gridW) / 2).coerceAtLeast(0)
            val originY = ((imageH - gridH) / 2).coerceAtLeast(0)
            return buildList(safeCols * safeRows) {
                for (r in 0 until safeRows) {
                    for (c in 0 until safeCols) {
                        val x = (originX + c * tileSize).coerceIn(0, imageW - 1)
                        val y = (originY + r * tileSize).coerceIn(0, imageH - 1)
                        val w = tileSize.coerceAtMost(imageW - x).coerceAtLeast(1)
                        val h = tileSize.coerceAtMost(imageH - y).coerceAtLeast(1)
                        add(intArrayOf(x, y, w, h))
                    }
                }
            }
        }

        internal fun computeSafePdfPageSize(pageWidth: Int, pageHeight: Int, scale: Float): Pair<Int, Int> {
            var w = (pageWidth * scale).roundToInt().coerceAtLeast(1)
            var h = (pageHeight * scale).roundToInt().coerceAtLeast(1)
            val longest = max(w, h)
            if (longest > MAX_PDF_PAGE_SIDE) {
                val factor = MAX_PDF_PAGE_SIDE.toDouble() / longest.toDouble()
                w = (w * factor).roundToInt().coerceAtLeast(1)
                h = (h * factor).roundToInt().coerceAtLeast(1)
            }
            val totalPixels = w.toLong() * h.toLong()
            if (totalPixels > MAX_PDF_PAGE_PIXELS) {
                val factor = kotlin.math.sqrt(MAX_PDF_PAGE_PIXELS.toDouble() / totalPixels.toDouble())
                w = (w * factor).roundToInt().coerceAtLeast(1)
                h = (h * factor).roundToInt().coerceAtLeast(1)
            }
            return w to h
        }
    }
}
