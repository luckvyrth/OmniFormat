package com.omniformat.app.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color as AndroidColor
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.LruCache
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Brush
import androidx.compose.material.icons.rounded.CheckBox
import androidx.compose.material.icons.rounded.CheckBoxOutlineBlank
import androidx.compose.material.icons.rounded.CheckCircleOutline
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.CropFree
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.exifinterface.media.ExifInterface
import com.omniformat.app.data.engine.ArchiveEntryInfo
import com.omniformat.app.data.engine.ArchiveEntryPreview
import com.omniformat.app.data.engine.FilePrivacyReport
import com.omniformat.app.data.engine.PrivacyRedactionMath
import com.omniformat.app.data.io.UriCacheRepository
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.ImportedFileItem
import com.omniformat.app.domain.model.RedactionBox
import com.omniformat.app.domain.model.RedactionOp
import com.omniformat.app.domain.model.RedactionStroke
import com.omniformat.app.domain.model.RedactionStyle
import com.omniformat.app.domain.model.RedactionToolMode
import com.omniformat.app.ui.theme.LocalOmniColors
import com.omniformat.app.ui.theme.LocalOmniStrings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Raw pixel holder + bounded LRU cache for Route C/F privacy redaction live real-pixel previews
 * (F-BUG-5 fix: EXIF-oriented, bounded memory, evicted cleanly when leaving workspace).
 */
class RawRedactionPreview(
    val pixels: IntArray,
    val width: Int,
    val height: Int,
    val imageBitmap: ImageBitmap
) {
    val aspectRatio: Float get() = width.toFloat() / height.coerceAtLeast(1).toFloat()
}

object RouteCPreviewCache {
    private val cache = LruCache<String, RawRedactionPreview>(6)

    fun get(key: String): RawRedactionPreview? = synchronized(cache) { cache.get(key) }
    fun put(key: String, item: RawRedactionPreview) = synchronized(cache) { cache.put(key, item) }
    fun clear() = synchronized(cache) { cache.evictAll() }
}

private suspend fun loadRedactionRawPreview(
    file: ImportedFileItem,
    pageIndex: Int
): RawRedactionPreview? = withContext(Dispatchers.IO) {
    val path = file.cachedPath ?: return@withContext null
    val key = "$path#$pageIndex"
    RouteCPreviewCache.get(key)?.let { return@withContext it }

    val f = File(path)
    if (!f.exists()) return@withContext null
    val bmp: Bitmap = runCatching<Bitmap?> {
        if (file.format == FileFormat.PDF) {
            ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    val idx = pageIndex.coerceIn(0, (renderer.pageCount - 1).coerceAtLeast(0))
                    renderer.openPage(idx).use { page ->
                        val pw = page.width.coerceAtLeast(1)
                        val ph = page.height.coerceAtLeast(1)
                        val scale = 880f / max(pw, ph).toFloat()
                        val tw = (pw * scale).roundToInt().coerceAtLeast(64)
                        val th = (ph * scale).roundToInt().coerceAtLeast(64)
                        Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888).apply {
                            eraseColor(AndroidColor.WHITE)
                            page.render(this, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        }
                    }
                }
            }
        } else {
            val src = ImageDecoder.createSource(f)
            ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val longest = max(info.size.width, info.size.height)
                if (longest > 880) {
                    val s = 880f / longest.toFloat()
                    decoder.setTargetSize(
                        (info.size.width * s).roundToInt().coerceAtLeast(1),
                        (info.size.height * s).roundToInt().coerceAtLeast(1)
                    )
                }
            }
        }
    }.getOrNull() ?: run {
        // Fallback path with explicit EXIF orientation correction (F-BUG-5 fix)
        runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, bounds)
            val longest = max(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
            var sample = 1
            while (longest / sample > 1200) sample *= 2
            val raw = BitmapFactory.decodeFile(path, BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }) ?: return@runCatching null
            applyExifOrientation(raw, path)
        }.getOrNull()
    } ?: return@withContext null

    val argb = if (bmp.config == Bitmap.Config.ARGB_8888) {
        bmp
    } else {
        bmp.copy(Bitmap.Config.ARGB_8888, false).also { bmp.recycle() }
    }
    val w = argb.width
    val h = argb.height
    val pixels = IntArray(w * h)
    argb.getPixels(pixels, 0, w, 0, 0, w, h)
    val result = RawRedactionPreview(pixels, w, h, argb.asImageBitmap())
    RouteCPreviewCache.put(key, result)
    result
}

private fun applyExifOrientation(bmp: Bitmap, path: String): Bitmap {
    val orientation = runCatching {
        ExifInterface(path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
    val matrix = Matrix()
    when (orientation) {
        ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
        ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
        ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
        ExifInterface.ORIENTATION_TRANSPOSE -> { matrix.postRotate(90f); matrix.postScale(-1f, 1f) }
        ExifInterface.ORIENTATION_TRANSVERSE -> { matrix.postRotate(270f); matrix.postScale(-1f, 1f) }
        else -> return bmp
    }
    val rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, matrix, true)
    if (rotated !== bmp) bmp.recycle()
    return rotated
}

// ============================================================================
// 1. F2 Pro Privacy Redaction Studio (Real-Pixel Live Preview + Brush + Pinch-Zoom)
// ============================================================================

@Composable
fun PrivacyRedactOptionsPanel(
    stagedFile: ImportedFileItem?,
    pageCount: Int,
    pageIndex: Int,
    style: RedactionStyle,
    toolMode: RedactionToolMode,
    brushWidthRatio: Float,
    ops: List<RedactionOp>,
    onChangePageIndex: (Int) -> Unit,
    onSelectStyle: (RedactionStyle) -> Unit,
    onSelectToolMode: (RedactionToolMode) -> Unit,
    onSelectBrushWidth: (Float) -> Unit,
    onAddBox: (RedactionBox) -> Unit,
    onAddStroke: (RedactionStroke) -> Unit,
    onUndoOp: () -> Unit,
    onClearPageOps: (Int) -> Unit
) {
    val strings = LocalOmniStrings.current
    val rc = strings.routeC
    val rb = strings.routeB
    val omniColors = LocalOmniColors.current
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current

    val tileCorner = resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, maxDp = 16f)
    val tileShape = remember(tileCorner) { squircleShape(tileCorner) }
    val previewShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, maxDp = 18f))
    }

    val isPdf = stagedFile?.format == FileFormat.PDF
    val safePage = if (isPdf) pageIndex.coerceIn(0, (pageCount - 1).coerceAtLeast(0)) else 0
    val currentPageOps = remember(ops, safePage) { ops.filter { it.pageIndex == safePage } }
    val currentPageBoxes = remember(currentPageOps) {
        currentPageOps.mapNotNull { (it as? RedactionOp.BoxOp)?.box }
    }
    val currentPageStrokes = remember(currentPageOps) {
        currentPageOps.mapNotNull { (it as? RedactionOp.StrokeOp)?.stroke }
    }

    val rawPreview by produceState<RawRedactionPreview?>(
        initialValue = null,
        key1 = stagedFile?.cachedPath,
        key2 = safePage
    ) {
        value = stagedFile?.let { loadRedactionRawPreview(it, safePage) }
    }

    // F2 Real-Pixel Live Preview: render authentic Mosaic/Blur/Solid pixels off main thread
    val liveRedactedBitmap by produceState<ImageBitmap?>(
        initialValue = null,
        key1 = rawPreview,
        key2 = currentPageOps
    ) {
        val raw = rawPreview
        if (raw == null || currentPageOps.isEmpty()) {
            value = raw?.imageBitmap
            return@produceState
        }
        value = withContext(Dispatchers.Default) {
            val copy = raw.pixels.copyOf()
            PrivacyRedactionMath.applyRedactionsInPlace(
                pixels = copy,
                width = raw.width,
                height = raw.height,
                boxes = currentPageBoxes,
                strokes = currentPageStrokes
            )
            Bitmap.createBitmap(copy, raw.width, raw.height, Bitmap.Config.ARGB_8888).asImageBitmap()
        }
    }

    var activeDraftBox by remember(stagedFile?.cachedPath, safePage) { mutableStateOf<RedactionBox?>(null) }
    var activeDraftPoints by remember(stagedFile?.cachedPath, safePage) { mutableStateOf<List<Pair<Float, Float>>>(emptyList()) }
    var zoomScale by remember(stagedFile?.cachedPath, safePage) { mutableFloatStateOf(1f) }
    var panOffset by remember(stagedFile?.cachedPath, safePage) { mutableStateOf(Offset.Zero) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 2-column equal-width Tool Mode switcher (Box Select vs Free Brush)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf(
                Triple(RedactionToolMode.RECTANGLE, rc.redactToolRect, Icons.Rounded.CropFree),
                Triple(RedactionToolMode.BRUSH, rc.redactToolBrush, Icons.Rounded.Brush)
            ).forEach { (mode, label, icon) ->
                val selected = toolMode == mode
                OmniSelectableTile(
                    title = label,
                    leadingIcon = icon,
                    selected = selected,
                    onClick = { if (!selected) onSelectToolMode(mode) },
                    compact = true,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // 4-column equal-width squircle selector for redaction style
        Text(
            text = rc.redactStyleLabel,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf(
                RedactionStyle.MOSAIC to rc.redactStyleMosaic,
                RedactionStyle.BLUR to rc.redactStyleBlur,
                RedactionStyle.SOLID_BLACK to rc.redactStyleBlack,
                RedactionStyle.SOLID_WHITE to rc.redactStyleWhite
            ).forEach { (itemStyle, label) ->
                val selected = style == itemStyle
                OmniSelectableTile(
                    title = label,
                    selected = selected,
                    onClick = { if (!selected) onSelectStyle(itemStyle) },
                    compact = true,
                    titleFontSizeSp = 12.5f,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // Continuous Brush Size Slider (1.5%..12.0%) with magnetic detents at Thin / Medium / Thick + live dot preview
        if (toolMode == RedactionToolMode.BRUSH) {
            val brushSnaps = remember { listOf(0.028f, 0.050f, 0.085f) }
            var brushDraft by remember { mutableFloatStateOf(brushWidthRatio.coerceIn(0.015f, 0.120f)) }
            androidx.compose.runtime.LaunchedEffect(brushWidthRatio) {
                val clamped = brushWidthRatio.coerceIn(0.015f, 0.120f)
                if (kotlin.math.abs(brushDraft - clamped) > 0.002f) {
                    brushDraft = clamped
                }
            }
            val normFrac = ((brushDraft - 0.015f) / (0.120f - 0.015f)).coerceIn(0f, 1f)
            val dotDiameterDp = (6f + normFrac * 13f).dp
            val dotColor = if (omniColors.isDuotoneTheme) {
                MaterialTheme.colorScheme.onPrimaryContainer
            } else {
                MaterialTheme.colorScheme.primary
            }
            val sizeLabel = when {
                kotlin.math.abs(brushDraft - 0.028f) <= 0.002f -> rc.redactBrushThin
                kotlin.math.abs(brushDraft - 0.050f) <= 0.002f -> rc.redactBrushMedium
                kotlin.math.abs(brushDraft - 0.085f) <= 0.002f -> rc.redactBrushThick
                else -> String.format(Locale.ROOT, "%.1f%%", brushDraft * 100f)
            }
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = rc.redactBrushSizeLabel,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        Box(
                            modifier = Modifier.size(20.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(dotDiameterDp)
                                    .clip(CircleShape)
                                    .background(dotColor)
                            )
                        }
                        SliderValueReadout(
                            text = sizeLabel,
                            isModified = kotlin.math.abs(brushDraft - 0.050f) > 0.002f,
                            isSnapped = isValueAtDetent(brushDraft, brushSnaps, epsilon = 0.002f),
                            onResetToDefault = {
                                brushDraft = 0.050f
                                onSelectBrushWidth(0.050f)
                            }
                        )
                    }
                }
                OmniSlider(
                    value = brushDraft,
                    onValueChange = { raw -> brushDraft = raw.coerceIn(0.015f, 0.120f) },
                    onValueChangeFinished = { onSelectBrushWidth(brushDraft) },
                    valueRange = 0.015f..0.120f,
                    snapPoints = brushSnaps,
                    strongSnapPoints = remember { listOf(0.050f) },
                    snapRadius = 0.0045f
                )
            }
        }

        // Toolbar: count / zoom hint + Zoom Reset + Undo + Clear Page
        if (stagedFile != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = if (ops.isEmpty()) rc.redactZoomHint else rc.redactCountBadge(ops.size),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (ops.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
                    fontWeight = if (ops.isEmpty()) FontWeight.Normal else FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (zoomScale > 1.03f) {
                        Row(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f))
                                .clickable {
                                    zoomScale = 1f
                                    panOffset = Offset.Zero
                                }
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.RestartAlt,
                                contentDescription = rc.redactZoomReset,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = String.format(Locale.ROOT, "%.1f×", zoomScale),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                    IconButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onUndoOp()
                        },
                        enabled = ops.isNotEmpty(),
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Undo,
                            contentDescription = rc.redactUndo,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onClearPageOps(safePage)
                        },
                        enabled = currentPageOps.isNotEmpty(),
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = rc.redactClearPage,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }

        // Interactive Pro Canvas: 1-finger draw (rect/brush), 2-finger pinch-zoom & pan, real-pixel preview!
        val loaded = rawPreview
        if (loaded != null) {
            val displayBitmap = liveRedactedBitmap ?: loaded.imageBitmap
            val clampedRatio = loaded.aspectRatio.coerceIn(0.48f, 1.95f)
            val latestStyle by rememberUpdatedState(style)
            val latestTool by rememberUpdatedState(toolMode)
            val latestBrushW by rememberUpdatedState(brushWidthRatio)
            val latestPage by rememberUpdatedState(safePage)
            val latestOnAddBox by rememberUpdatedState(onAddBox)
            val latestOnAddStroke by rememberUpdatedState(onAddStroke)
            val primaryColor = MaterialTheme.colorScheme.primary

            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(previewShape)
                    .background(omniColors.secondaryCardBackground)
                    .border(0.85.dp, omniColors.hairlineDivider, previewShape)
                    .padding(10.dp),
                contentAlignment = Alignment.Center
            ) {
                val maxBoxW = maxWidth
                val maxBoxH = 350.dp
                val (canvasW, canvasH) = if (maxBoxW / clampedRatio <= maxBoxH) {
                    maxBoxW to (maxBoxW / clampedRatio)
                } else {
                    (maxBoxH * clampedRatio) to maxBoxH
                }
                val wPx = with(density) { canvasW.toPx() }.coerceAtLeast(1f)
                val hPx = with(density) { canvasH.toPx() }.coerceAtLeast(1f)

                fun screenToNorm(pos: Offset): Pair<Float, Float> {
                    val cx = wPx * 0.5f
                    val cy = hPx * 0.5f
                    val imgX = ((pos.x - cx - panOffset.x) / zoomScale) + cx
                    val imgY = ((pos.y - cy - panOffset.y) / zoomScale) + cy
                    return (imgX / wPx).coerceIn(0f, 1f) to (imgY / hPx).coerceIn(0f, 1f)
                }

                Box(
                    modifier = Modifier
                        .size(canvasW, canvasH)
                        .clip(squircleShape(8f))
                        .background(Color.White)
                        .border(0.75.dp, omniColors.hairlineDivider, squircleShape(8f))
                        .pointerInput(wPx, hPx, stagedFile?.cachedPath, safePage) {
                            awaitEachGesture {
                                val firstDown = awaitFirstDown(requireUnconsumed = false)
                                firstDown.consume()
                                var multiTouchActive = false
                                val startNorm = screenToNorm(firstDown.position)
                                var draftBox: RedactionBox? = if (latestTool == RedactionToolMode.RECTANGLE) {
                                    RedactionBox(
                                        pageIndex = latestPage,
                                        left = startNorm.first,
                                        top = startNorm.second,
                                        right = startNorm.first,
                                        bottom = startNorm.second,
                                        style = latestStyle
                                    )
                                } else null
                                val strokePts = if (latestTool == RedactionToolMode.BRUSH) {
                                    mutableListOf(startNorm)
                                } else mutableListOf()

                                if (draftBox != null) activeDraftBox = draftBox
                                if (strokePts.isNotEmpty()) activeDraftPoints = strokePts.toList()

                                while (true) {
                                    val event = awaitPointerEvent()
                                    val activePointers = event.changes.filter { it.pressed }
                                    if (activePointers.isEmpty()) break

                                    if (activePointers.size >= 2) {
                                        // Switch smoothly into pinch-zoom & pan; cancel accidental 1-finger draft
                                        if (!multiTouchActive) {
                                            multiTouchActive = true
                                            draftBox = null
                                            strokePts.clear()
                                            activeDraftBox = null
                                            activeDraftPoints = emptyList()
                                        }
                                        val zoomDelta = event.calculateZoom()
                                        val panDelta = event.calculatePan()
                                        val nextScale = (zoomScale * zoomDelta).coerceIn(1f, 4f)
                                        val maxPanX = (wPx * (nextScale - 1f)) * 0.5f
                                        val maxPanY = (hPx * (nextScale - 1f)) * 0.5f
                                        zoomScale = nextScale
                                        panOffset = Offset(
                                            x = (panOffset.x + panDelta.x).coerceIn(-maxPanX, maxPanX),
                                            y = (panOffset.y + panDelta.y).coerceIn(-maxPanY, maxPanY)
                                        )
                                        event.changes.forEach { it.consume() }
                                    } else if (!multiTouchActive) {
                                        val ch = activePointers.first()
                                        ch.consume()
                                        val curNorm = screenToNorm(ch.position)
                                        if (latestTool == RedactionToolMode.RECTANGLE) {
                                            draftBox = draftBox?.copy(right = curNorm.first, bottom = curNorm.second)
                                            activeDraftBox = draftBox
                                        } else {
                                            val prev = strokePts.lastOrNull()
                                            if (prev == null || hypot(curNorm.first - prev.first, curNorm.second - prev.second) >= 0.008f) {
                                                strokePts.add(curNorm)
                                                activeDraftPoints = strokePts.toList()
                                            }
                                        }
                                    }
                                }

                                if (!multiTouchActive) {
                                    draftBox?.normalized()?.let { finalBox ->
                                        if (finalBox.isMeaningful) latestOnAddBox(finalBox)
                                    }
                                    if (strokePts.isNotEmpty()) {
                                        latestOnAddStroke(
                                            RedactionStroke(
                                                pageIndex = latestPage,
                                                points = strokePts.toList(),
                                                widthRatio = latestBrushW,
                                                style = latestStyle
                                            )
                                        )
                                    }
                                }
                                activeDraftBox = null
                                activeDraftPoints = emptyList()
                            }
                        }
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                scaleX = zoomScale
                                scaleY = zoomScale
                                translationX = panOffset.x
                                translationY = panOffset.y
                            }
                    ) {
                        Image(
                            bitmap = displayBitmap,
                            contentDescription = null,
                            contentScale = ContentScale.FillBounds,
                            modifier = Modifier.fillMaxSize()
                        )
                        // Lightweight live drag overlay ONLY during active finger stroke (committed ops are real pixels!)
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            activeDraftBox?.normalized()?.let { box ->
                                val lx = box.left * size.width
                                val ty = box.top * size.height
                                val bw = (box.right - box.left) * size.width
                                val bh = (box.bottom - box.top) * size.height
                                if (bw >= 2f && bh >= 2f) {
                                    val fill = when (box.style) {
                                        RedactionStyle.SOLID_BLACK -> Color(0xCC111318)
                                        RedactionStyle.SOLID_WHITE -> Color(0xDDFFFFFF)
                                        RedactionStyle.MOSAIC -> primaryColor.copy(alpha = 0.24f)
                                        RedactionStyle.BLUR -> primaryColor.copy(alpha = 0.20f)
                                    }
                                    drawRect(color = fill, topLeft = Offset(lx, ty), size = Size(bw, bh))
                                    drawRect(
                                        color = primaryColor,
                                        topLeft = Offset(lx, ty),
                                        size = Size(bw, bh),
                                        style = Stroke(width = (1.6.dp.toPx() / zoomScale))
                                    )
                                }
                            }
                            if (activeDraftPoints.isNotEmpty()) {
                                val strokePx = brushWidthRatio * min(size.width, size.height)
                                val brushColor = when (style) {
                                    RedactionStyle.SOLID_BLACK -> Color(0xDD111318)
                                    RedactionStyle.SOLID_WHITE -> Color(0xEEFFFFFF)
                                    RedactionStyle.MOSAIC, RedactionStyle.BLUR -> primaryColor.copy(alpha = 0.45f)
                                }
                                if (activeDraftPoints.size == 1) {
                                    val p = activeDraftPoints.first()
                                    drawCircle(
                                        color = brushColor,
                                        radius = strokePx * 0.5f,
                                        center = Offset(p.first * size.width, p.second * size.height)
                                    )
                                } else {
                                    val path = Path().apply {
                                        val first = activeDraftPoints.first()
                                        moveTo(first.first * size.width, first.second * size.height)
                                        for (i in 1 until activeDraftPoints.size) {
                                            val pt = activeDraftPoints[i]
                                            lineTo(pt.first * size.width, pt.second * size.height)
                                        }
                                    }
                                    drawPath(
                                        path = path,
                                        color = brushColor,
                                        style = Stroke(
                                            width = strokePx,
                                            cap = StrokeCap.Round,
                                            join = StrokeJoin.Round
                                        )
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Multi-page PDF stepper
            if (isPdf && pageCount > 1) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    IconButton(
                        onClick = { onChangePageIndex((safePage - 1).coerceAtLeast(0)) },
                        enabled = safePage > 0,
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft, contentDescription = null)
                    }
                    Text(
                        text = rb.signPageIndicator(safePage + 1, pageCount),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 12.dp)
                    )
                    IconButton(
                        onClick = { onChangePageIndex((safePage + 1).coerceAtMost(pageCount - 1)) },
                        enabled = safePage < pageCount - 1,
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null)
                    }
                }
            }
        }

        if (isPdf) {
            Text(
                text = rc.redactPdfFlattenNote,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

// ============================================================================
// 2. F1 Offline Privacy Metadata Inspector & Scrub Scope Card
// ============================================================================

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MetadataScrubScopeCard(
    reports: List<FilePrivacyReport> = emptyList(),
    isInspecting: Boolean = false,
    showPreserveOriginalNote: Boolean = false
) {
    val rc = LocalOmniStrings.current.routeC
    val omniColors = LocalOmniColors.current
    val shape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, maxDp = 16f))
    }
    val accent = if (omniColors.isDuotoneTheme) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.primary
    }
    val badgeBg = if (omniColors.isDuotoneTheme) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
    }
    val badgeFg = if (omniColors.isDuotoneTheme) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.primary
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Scope & lossless overview card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(omniColors.secondaryCardBackground)
                .border(0.75.dp, omniColors.hairlineDivider, shape)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Shield,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = rc.scrubScopeTitle,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(badgeBg)
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Text(
                        text = rc.scrubLosslessBadge,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = badgeFg,
                        maxLines = 1
                    )
                }
            }
            Text(
                text = rc.scrubScopeDetail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (showPreserveOriginalNote) {
                Text(
                    text = rc.inspectPreserveOriginalNote,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = accent
                )
            }
        }

        // F1 Live Offline Privacy Findings Report
        if (isInspecting) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(omniColors.secondaryCardBackground)
                    .border(0.75.dp, omniColors.hairlineDivider, shape)
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                Text(
                    text = rc.inspectScanning,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else if (reports.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(omniColors.secondaryCardBackground)
                    .border(0.75.dp, omniColors.hairlineDivider, shape)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                reports.forEachIndexed { idx, report ->
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = if (report.hasFindings) Icons.Rounded.WarningAmber else Icons.Rounded.CheckCircleOutline,
                                contentDescription = null,
                                tint = when {
                                    omniColors.isDuotoneTheme -> accent
                                    report.hasHighRisk -> MaterialTheme.colorScheme.error
                                    report.hasFindings -> accent
                                    else -> Color(0xFF2E7D32)
                                },
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = report.fileName,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            val countBg = when {
                                omniColors.isDuotoneTheme -> badgeBg
                                report.hasHighRisk -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.72f)
                                report.hasFindings -> badgeBg
                                else -> Color(0x1F2E7D32)
                            }
                            val countFg = when {
                                omniColors.isDuotoneTheme -> badgeFg
                                report.hasHighRisk -> MaterialTheme.colorScheme.error
                                report.hasFindings -> badgeFg
                                else -> Color(0xFF2E7D32)
                            }
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(countBg)
                                    .padding(horizontal = 7.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = if (report.hasFindings) {
                                        rc.inspectFindingsBadge(report.findings.size)
                                    } else {
                                        rc.inspectCleanBadge
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = countFg,
                                    maxLines = 1
                                )
                            }
                        }

                        if (report.hasFindings) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                report.findings.take(10).forEach { finding ->
                                    val chipBg = if (finding.isHighRisk && !omniColors.isDuotoneTheme) {
                                        MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f)
                                    } else {
                                        omniColors.cardBackground
                                    }
                                    val chipBorder = if (finding.isHighRisk && !omniColors.isDuotoneTheme) {
                                        MaterialTheme.colorScheme.error.copy(alpha = 0.35f)
                                    } else {
                                        omniColors.hairlineDivider
                                    }
                                    Row(
                                        modifier = Modifier
                                            .clip(squircleShape(8f))
                                            .background(chipBg)
                                            .border(0.6.dp, chipBorder, squircleShape(8f))
                                            .padding(horizontal = 8.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Text(
                                            text = finding.key,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = if (finding.isHighRisk && !omniColors.isDuotoneTheme) {
                                                MaterialTheme.colorScheme.error
                                            } else accent
                                        )
                                        Text(
                                            text = finding.valuePreview,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                    if (idx < reports.lastIndex) {
                        HorizontalDivider(thickness = 0.5.dp, color = omniColors.hairlineDivider)
                    }
                }
            }
        }
    }
}

// ============================================================================
// 3. F3 Archive Entry Browser, Zero-Extract Quick Preview & Selective Extraction
// ============================================================================

@Composable
fun ArchiveEntryBrowserPanel(
    entries: List<ArchiveEntryInfo>,
    selectedPaths: Set<String>,
    isLoading: Boolean,
    errorMessage: String?,
    previewResult: ArchiveEntryPreview? = null,
    isPreviewLoading: Boolean = false,
    onToggleEntry: (String) -> Unit,
    onSelectAll: () -> Unit,
    onClearAll: () -> Unit,
    onRefresh: () -> Unit,
    onPreviewEntry: (String) -> Unit = {},
    onDismissPreview: () -> Unit = {}
) {
    val rc = LocalOmniStrings.current.routeC
    val omniColors = LocalOmniColors.current
    val haptic = LocalHapticFeedback.current
    val tileCorner = resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, maxDp = 16f)
    val tileShape = remember(tileCorner) { squircleShape(tileCorner) }
    val accent = if (omniColors.isDuotoneTheme) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.primary
    }

    var searchQuery by remember(entries.size) { mutableStateOf("") }
    val filteredEntries = remember(entries, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) entries else entries.filter { it.path.lowercase().contains(q) }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(tileShape)
            .background(omniColors.secondaryCardBackground)
            .border(0.75.dp, omniColors.hairlineDivider, tileShape)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = rc.archiveBrowserTitle,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (entries.isNotEmpty()) {
                    Text(
                        text = rc.archiveBrowserCountBadge(selectedPaths.size, entries.size),
                        style = MaterialTheme.typography.labelSmall,
                        color = accent,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
            IconButton(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onRefresh()
                },
                enabled = !isLoading,
                modifier = Modifier.size(34.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = rc.archiveBrowserRefresh,
                    tint = accent,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        when {
            isLoading -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text(
                        text = rc.archiveBrowserLoading,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            errorMessage != null -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(tileShape)
                        .background(MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f))
                        .padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Lock,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            entries.isNotEmpty() -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(
                        rc.archiveBrowserSelectAll to onSelectAll,
                        rc.archiveBrowserClearAll to onClearAll
                    ).forEach { (label, action) ->
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(tileShape)
                                .background(omniColors.cardBackground)
                                .border(0.7.dp, omniColors.hairlineDivider, tileShape)
                                .clickable {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    action()
                                }
                                .padding(vertical = 7.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1
                            )
                        }
                    }
                }

                if (entries.size > 6) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        singleLine = true,
                        placeholder = {
                            Text(
                                text = rc.archiveBrowserSearchHint,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.Search,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        trailingIcon = if (searchQuery.isNotEmpty()) {
                            {
                                IconButton(onClick = { searchQuery = "" }) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        } else null,
                        shape = tileShape,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                val listScroll = rememberScrollState()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp)
                        .clip(tileShape)
                        .background(omniColors.cardBackground)
                        .border(0.6.dp, omniColors.hairlineDivider, squircleShape(10f))
                        .verticalScroll(listScroll)
                ) {
                    filteredEntries.forEachIndexed { idx, entry ->
                        val checked = entry.path in selectedPaths
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onToggleEntry(entry.path)
                                }
                                .padding(start = 10.dp, end = 6.dp, top = 7.dp, bottom = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = if (checked) Icons.Rounded.CheckBox else Icons.Rounded.CheckBoxOutlineBlank,
                                contentDescription = null,
                                tint = if (checked) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = entry.path,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = if (checked) FontWeight.Medium else FontWeight.Normal,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            if (entry.sizeBytes > 0L) {
                                Text(
                                    text = UriCacheRepository.formatBytes(entry.sizeBytes),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1
                                )
                            }
                            if (entry.canPreview) {
                                IconButton(
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onPreviewEntry(entry.path)
                                    },
                                    modifier = Modifier.size(30.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Visibility,
                                        contentDescription = rc.archivePreviewDesc,
                                        tint = accent,
                                        modifier = Modifier.size(17.dp)
                                    )
                                }
                            }
                        }
                        if (idx < filteredEntries.lastIndex) {
                            HorizontalDivider(thickness = 0.5.dp, color = omniColors.hairlineDivider)
                        }
                    }
                }
            }
        }
    }

    if (isPreviewLoading || previewResult != null) {
        ArchiveEntryPreviewDialog(
            preview = previewResult,
            isLoading = isPreviewLoading,
            isSelected = previewResult?.path?.let { it in selectedPaths } ?: false,
            onToggleSelect = { path -> onToggleEntry(path) },
            onDismiss = onDismissPreview
        )
    }
}

@Composable
private fun ArchiveEntryPreviewDialog(
    preview: ArchiveEntryPreview?,
    isLoading: Boolean,
    isSelected: Boolean,
    onToggleSelect: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val strings = LocalOmniStrings.current
    val rc = strings.routeC
    val omniColors = LocalOmniColors.current
    val context = LocalContext.current
    val dialogShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(omniColors.cardCornerRadiusDp.coerceAtLeast(18f))
    }
    var copiedBanner by remember(preview) { mutableStateOf(false) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = dialogShape,
            color = omniColors.sheetCardBackground,
            tonalElevation = 0.dp,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .imePadding()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = preview?.path ?: rc.archivePreviewDesc,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                        Icon(imageVector = Icons.Rounded.Close, contentDescription = strings.customColorCancel)
                    }
                }

                when {
                    isLoading -> {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 24.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = rc.archivePreviewLoading,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    preview is ArchiveEntryPreview.TextPreview -> {
                        if (preview.truncated) {
                            Text(
                                text = rc.archivePreviewTruncatedNote,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 120.dp, max = 340.dp)
                                .clip(squircleShape(12f))
                                .background(omniColors.secondaryCardBackground)
                                .border(0.6.dp, omniColors.hairlineDivider, squircleShape(12f))
                                .verticalScroll(rememberScrollState())
                                .padding(12.dp)
                        ) {
                            Text(
                                text = preview.content.ifEmpty { "(Empty)" },
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }

                    preview is ArchiveEntryPreview.ImagePreview -> {
                        val imgBmp by produceState<ImageBitmap?>(initialValue = null, key1 = preview.path) {
                            value = withContext(Dispatchers.Default) {
                                runCatching {
                                    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                                    BitmapFactory.decodeByteArray(preview.bytes, 0, preview.bytes.size, opts)
                                    val longest = max(opts.outWidth, opts.outHeight).coerceAtLeast(1)
                                    var sample = 1
                                    while (longest / sample > 1280) sample *= 2
                                    BitmapFactory.decodeByteArray(
                                        preview.bytes,
                                        0,
                                        preview.bytes.size,
                                        BitmapFactory.Options().apply { inSampleSize = sample }
                                    )?.asImageBitmap()
                                }.getOrNull()
                            }
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(280.dp)
                                .clip(squircleShape(12f))
                                .background(omniColors.secondaryCardBackground)
                                .border(0.6.dp, omniColors.hairlineDivider, squircleShape(12f)),
                            contentAlignment = Alignment.Center
                        ) {
                            if (imgBmp != null) {
                                Image(
                                    bitmap = imgBmp!!,
                                    contentDescription = preview.path,
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(8.dp)
                                )
                            } else {
                                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                            }
                        }
                    }

                    preview is ArchiveEntryPreview.Error -> {
                        Text(
                            text = preview.message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error
                        )
                    }

                    preview is ArchiveEntryPreview.Unsupported -> {
                        Text(
                            text = rc.archivePreviewUnsupported,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                if (preview != null && !isLoading) {
                    val dialogBtnShape = remember(omniColors.cardCornerRadiusDp) {
                        squircleShape(resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, ratio = 0.56f, minDp = 8f, maxDp = 16f))
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (preview is ArchiveEntryPreview.TextPreview) {
                            OutlinedButton(
                                onClick = {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    cm?.setPrimaryClip(ClipData.newPlainText(preview.path, preview.content))
                                    copiedBanner = true
                                },
                                shape = dialogBtnShape,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ContentCopy,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = if (copiedBanner) rc.archivePreviewCopied else rc.archivePreviewCopy,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Button(
                            onClick = { onToggleSelect(preview.path) },
                            shape = dialogBtnShape,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                text = if (isSelected) rc.archivePreviewUncheckThis else rc.archivePreviewCheckThis,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}
