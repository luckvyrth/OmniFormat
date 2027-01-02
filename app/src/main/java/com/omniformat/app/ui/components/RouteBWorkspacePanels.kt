package com.omniformat.app.ui.components

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Color as AndroidColor
import android.graphics.ImageDecoder
import android.graphics.Paint as AndroidPaint
import android.graphics.Path as AndroidPath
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
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.omniformat.app.data.engine.DocumentImageMath
import com.omniformat.app.data.history.SavedSignatureItem
import com.omniformat.app.domain.model.A4LayoutMode
import com.omniformat.app.domain.model.A4MarginPreset
import com.omniformat.app.domain.model.AppDistribution
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.ImportedFileItem
import com.omniformat.app.domain.model.OcrScript
import com.omniformat.app.domain.model.PdfSignDateFormat
import com.omniformat.app.domain.model.PdfSignPageScope
import com.omniformat.app.domain.model.PerspectiveQuad
import com.omniformat.app.domain.model.ScanEnhanceMode
import com.omniformat.app.ui.theme.LocalOmniColors
import com.omniformat.app.ui.theme.LocalOmniStrings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

object RouteBPreviewCache {
    private val pdfPages = LruCache<String, ImageBitmap>(12)
    private val slotThumbs = LruCache<String, ImageBitmap>(24)

    fun getPdfPage(key: String): ImageBitmap? = synchronized(pdfPages) { pdfPages.get(key) }
    fun putPdfPage(key: String, bmp: ImageBitmap) = synchronized(pdfPages) { pdfPages.put(key, bmp) }

    fun getSlotThumb(key: String): ImageBitmap? = synchronized(slotThumbs) { slotThumbs.get(key) }
    fun putSlotThumb(key: String, bmp: ImageBitmap) = synchronized(slotThumbs) { slotThumbs.put(key, bmp) }

    fun clear() {
        synchronized(pdfPages) { pdfPages.evictAll() }
        synchronized(slotThumbs) { slotThumbs.evictAll() }
    }
}

private suspend fun renderPdfPagePreview(pdfPath: String, pageIndex: Int): Pair<ImageBitmap, Float>? =
    withContext(Dispatchers.IO) {
        val file = File(pdfPath)
        if (!file.exists()) return@withContext null
        val key = "$pdfPath#$pageIndex"
        RouteBPreviewCache.getPdfPage(key)?.let { cached ->
            return@withContext cached to (cached.width.toFloat() / cached.height.coerceAtLeast(1).toFloat())
        }
        runCatching {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    if (pageIndex !in 0 until renderer.pageCount) return@use null
                    renderer.openPage(pageIndex).use { page ->
                        val pw = page.width.coerceAtLeast(1)
                        val ph = page.height.coerceAtLeast(1)
                        val maxSide = 900f
                        val scale = maxSide / max(pw, ph).toFloat()
                        val tw = (pw * scale).roundToInt().coerceAtLeast(64)
                        val th = (ph * scale).roundToInt().coerceAtLeast(64)
                        val bmp = Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888)
                        bmp.eraseColor(AndroidColor.WHITE)
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        val img = bmp.asImageBitmap()
                        RouteBPreviewCache.putPdfPage(key, img)
                        img to (tw.toFloat() / th.toFloat())
                    }
                }
            }
        }.getOrNull()
    }

private suspend fun decodeRawScanPreview(file: ImportedFileItem, maxSide: Int = 680): Bitmap? =
    withContext(Dispatchers.IO) {
        val path = file.cachedPath ?: return@withContext null
        val srcFile = File(path)
        if (!srcFile.exists()) return@withContext null
        runCatching {
            if (file.format == FileFormat.PDF) {
                ParcelFileDescriptor.open(srcFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                    PdfRenderer(pfd).use { renderer ->
                        if (renderer.pageCount <= 0) return@use null
                        renderer.openPage(0).use { page ->
                            val pw = page.width.coerceAtLeast(1)
                            val ph = page.height.coerceAtLeast(1)
                            val scale = maxSide.toFloat() / max(pw, ph).toFloat()
                            val bmp = Bitmap.createBitmap(
                                (pw * scale).roundToInt().coerceAtLeast(64),
                                (ph * scale).roundToInt().coerceAtLeast(64),
                                Bitmap.Config.ARGB_8888
                            )
                            bmp.eraseColor(AndroidColor.WHITE)
                            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            bmp
                        }
                    }
                }
            } else if (file.format == FileFormat.OFD) {
                null
            } else {
                val raw = runCatching {
                    val src = ImageDecoder.createSource(srcFile)
                    ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
                        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                        val longest = max(info.size.width, info.size.height)
                        if (longest > maxSide && longest > 0) {
                            val r = maxSide.toFloat() / longest.toFloat()
                            decoder.setTargetSize(
                                (info.size.width * r).roundToInt().coerceAtLeast(1),
                                (info.size.height * r).roundToInt().coerceAtLeast(1)
                            )
                        }
                    }
                }.getOrNull() ?: run {
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(srcFile.absolutePath, bounds)
                    val longest = max(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
                    var sample = 1
                    while (longest / sample > maxSide) sample *= 2
                    BitmapFactory.decodeFile(
                        srcFile.absolutePath,
                        BitmapFactory.Options().apply {
                            inSampleSize = sample
                            inPreferredConfig = Bitmap.Config.ARGB_8888
                        }
                    )
                } ?: return@runCatching null
                val flat = Bitmap.createBitmap(raw.width, raw.height, Bitmap.Config.ARGB_8888)
                val c = AndroidCanvas(flat)
                c.drawColor(AndroidColor.WHITE)
                c.drawBitmap(raw, 0f, 0f, null)
                raw.recycle()
                flat
            }
        }.getOrNull()
    }

// ============================================================================
// 1. Document Scan Enhancement Panel (with 4-Point Perspective Flattening)
// ============================================================================

private enum class ScanPreviewTab { ENHANCED, PERSPECTIVE, ORIGINAL }

private data class RawPreviewPixels(
    val pixels: IntArray,
    val width: Int,
    val height: Int,
    val imageBitmap: ImageBitmap
)

@Composable
fun ScanEnhanceOptionsPanel(
    firstFile: ImportedFileItem?,
    mode: ScanEnhanceMode,
    contrastBoost: Float,
    perspectiveQuad: PerspectiveQuad,
    targetFormat: FileFormat?,
    enableSearchableOcr: Boolean,
    ocrScript: OcrScript,
    onSelectMode: (ScanEnhanceMode) -> Unit,
    onChangeContrastBoost: (Float) -> Unit,
    onUpdatePerspectiveQuad: (PerspectiveQuad) -> Unit,
    onToggleSearchableOcr: (Boolean) -> Unit,
    onSelectOcrScript: (OcrScript) -> Unit
) {
    val strings = LocalOmniStrings.current
    val rb = strings.routeB
    val omniColors = LocalOmniColors.current
    val haptic = LocalHapticFeedback.current
    val tileCorner = resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, maxDp = 16f)
    val tileShape = remember(tileCorner) { squircleShape(tileCorner) }
    val previewShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, maxDp = 18f))
    }

    var previewTab by remember(firstFile?.cachedPath) { mutableStateOf(ScanPreviewTab.ENHANCED) }
    var sliderPos by remember(contrastBoost) { mutableFloatStateOf(contrastBoost) }

    // Decode lightweight raw preview pixels once per staged file and recycle source Bitmap immediately
    val rawData by produceState<RawPreviewPixels?>(initialValue = null, key1 = firstFile?.cachedPath) {
        value = firstFile?.let { item ->
            withContext(Dispatchers.IO) {
                val bmp = decodeRawScanPreview(item, maxSide = 680) ?: return@withContext null
                val w = bmp.width
                val h = bmp.height
                val px = IntArray(w * h)
                bmp.getPixels(px, 0, w, 0, 0, w, h)
                RawPreviewPixels(px, w, h, bmp.asImageBitmap())
            }
        }
    }

    // Recompute perspective-flattened + enhanced preview off main thread
    val enhancedPreview by produceState<ImageBitmap?>(
        initialValue = null,
        key1 = rawData,
        key2 = mode,
        key3 = Triple(contrastBoost, perspectiveQuad, previewTab)
    ) {
        val raw = rawData
        if (raw == null || previewTab != ScanPreviewTab.ENHANCED) return@produceState
        value = withContext(Dispatchers.Default) {
            val (px, outW, outH) = if (!perspectiveQuad.isIdentity) {
                val warped = DocumentImageMath.warpPerspectivePixels(
                    srcPixels = raw.pixels,
                    srcW = raw.width,
                    srcH = raw.height,
                    quad = perspectiveQuad,
                    maxOutputSide = 680
                )
                Triple(warped.pixels, warped.width, warped.height)
            } else {
                Triple(raw.pixels.copyOf(), raw.width, raw.height)
            }
            DocumentImageMath.enhancePixelsInPlace(px, outW, outH, mode, contrastBoost)
            Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888).apply {
                setPixels(px, 0, outW, 0, 0, outW, outH)
            }.asImageBitmap()
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Mode selector (3 equal-width squircle tiles)
        Text(
            text = rb.scanModeLabel,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        val modes = listOf(
            Triple(ScanEnhanceMode.BW_DOCUMENT, rb.scanModeBw, rb.scanModeBwSub),
            Triple(ScanEnhanceMode.COLOR_ENHANCED, rb.scanModeColor, rb.scanModeColorSub),
            Triple(ScanEnhanceMode.GRAYSCALE_CLEAN, rb.scanModeGray, rb.scanModeGraySub)
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            modes.forEach { (m, label, sub) ->
                val selected = mode == m
                OmniSelectableTile(
                    title = label,
                    subtitle = sub,
                    selected = selected,
                    onClick = { onSelectMode(m) },
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // Live preview card (Enhanced / 4-Point Perspective Crop / Original)
        val loadedRaw = rawData
        if (loadedRaw != null) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (previewTab == ScanPreviewTab.PERSPECTIVE) {
                    PerspectiveQuadEditorBox(
                        raw = loadedRaw,
                        quad = perspectiveQuad,
                        onUpdateQuad = onUpdatePerspectiveQuad,
                        previewShape = previewShape
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = rb.scanPerspectiveHint,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                        if (!perspectiveQuad.isIdentity) {
                            Row(
                                modifier = Modifier
                                    .omniMinTouchTarget()
                                    .clip(tileShape)
                                    .background(omniColors.secondaryCardBackground)
                                    .border(0.75.dp, omniColors.hairlineDivider, tileShape)
                                    .clickable(role = Role.Button) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onUpdatePerspectiveQuad(PerspectiveQuad.FULL)
                                    }
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = OmniUiIcons.RestartAlt,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = rb.scanPerspectiveReset,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                } else {
                    val displayImg = if (previewTab == ScanPreviewTab.ORIGINAL) {
                        loadedRaw.imageBitmap
                    } else {
                        enhancedPreview ?: loadedRaw.imageBitmap
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(206.dp)
                            .clip(previewShape)
                            .background(omniColors.secondaryCardBackground)
                            .border(0.75.dp, omniColors.hairlineDivider, previewShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Image(
                            bitmap = displayImg,
                            contentDescription = if (previewTab == ScanPreviewTab.ORIGINAL) {
                                rb.scanPreviewOriginal
                            } else {
                                rb.scanPreviewEnhanced
                            },
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(8.dp)
                        )
                    }
                }

                // 3-column equal-width preview mode switcher
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(
                        ScanPreviewTab.ENHANCED to rb.scanPreviewEnhanced,
                        ScanPreviewTab.PERSPECTIVE to rb.scanPreviewPerspective,
                        ScanPreviewTab.ORIGINAL to rb.scanPreviewOriginal
                    ).forEach { (tab, txt) ->
                        val selected = previewTab == tab
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .clip(tileShape)
                                .background(
                                    if (selected) MaterialTheme.colorScheme.primary
                                    else omniColors.secondaryCardBackground
                                )
                                .border(
                                    width = if (selected) 0.dp else 0.75.dp,
                                    color = if (selected) Color.Transparent else omniColors.hairlineDivider,
                                    shape = tileShape
                                )
                                .clickable(role = Role.Button) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    previewTab = tab
                                }
                                .padding(horizontal = 4.dp, vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = txt,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        // Contrast slider (commits onValueChangeFinished per 120Hz handbook rule) with 100% magnetic home click
        val contrastSnaps = remember { listOf(1.00f) }
        val displayContrastPct = (sliderPos * 100f).roundToInt()
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = rb.scanContrastLabel,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                SliderValueReadout(
                    text = "$displayContrastPct%",
                    isModified = displayContrastPct != 100,
                    isSnapped = isValueAtDetent(sliderPos, contrastSnaps, epsilon = 0.008f),
                    onResetToDefault = {
                        sliderPos = 1.00f
                        onChangeContrastBoost(1.00f)
                    }
                )
            }
            OmniSlider(
                value = sliderPos,
                onValueChange = { sliderPos = it },
                onValueChangeFinished = { onChangeContrastBoost(sliderPos) },
                valueRange = 0.70f..1.35f,
                snapPoints = contrastSnaps,
                strongSnapPoints = contrastSnaps,
                snapRadius = 0.03f
            )
        }

        // Optional offline OCR text layer when exporting PDF (Full flavor only)
        if (AppDistribution.hasOfflineOcr && targetFormat == FileFormat.PDF) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(tileShape)
                    .background(omniColors.secondaryCardBackground)
                    .border(0.75.dp, omniColors.hairlineDivider, tileShape)
                    .clickable(role = Role.Switch) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onToggleSearchableOcr(!enableSearchableOcr)
                    }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = rb.scanOcrSwitchTitle,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = rb.scanOcrSwitchSub,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                LiquidGlassSwitch(
                    checked = enableSearchableOcr,
                    onCheckedChange = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onToggleSearchableOcr(it)
                    }
                )
            }
            if (enableSearchableOcr) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val scripts = listOf(
                        OcrScript.CHINESE to strings.ocr.ocrScriptChinese,
                        OcrScript.JAPANESE to strings.ocr.ocrScriptJapanese,
                        OcrScript.KOREAN to strings.ocr.ocrScriptKorean
                    )
                    scripts.forEach { (sc, label) ->
                        val selected = ocrScript == sc
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .clip(tileShape)
                                .background(
                                    if (selected) MaterialTheme.colorScheme.primary
                                    else omniColors.secondaryCardBackground
                                )
                                .border(
                                    width = if (selected) 0.dp else 0.75.dp,
                                    color = if (selected) Color.Transparent else omniColors.hairlineDivider,
                                    shape = tileShape
                                )
                                .clickable(role = Role.RadioButton) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onSelectOcrScript(sc)
                                }
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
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

@Composable
private fun PerspectiveQuadEditorBox(
    raw: RawPreviewPixels,
    quad: PerspectiveQuad,
    onUpdateQuad: (PerspectiveQuad) -> Unit,
    previewShape: androidx.compose.ui.graphics.Shape
) {
    val omniColors = LocalOmniColors.current
    val primaryColor = MaterialTheme.colorScheme.primary
    val density = LocalDensity.current
    val latestQuad by rememberUpdatedState(quad)
    val latestOnUpdate by rememberUpdatedState(onUpdateQuad)

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .clip(previewShape)
            .background(omniColors.secondaryCardBackground)
            .border(0.75.dp, omniColors.hairlineDivider, previewShape)
            .padding(10.dp),
        contentAlignment = Alignment.Center
    ) {
        val aspect = (raw.width.toFloat() / raw.height.coerceAtLeast(1).toFloat()).coerceIn(0.45f, 2.2f)
        val maxBoxW = maxWidth
        val maxBoxH = 240.dp
        val fittedW = minOf(maxBoxW, maxBoxH * aspect)
        val fittedH = fittedW / aspect
        val wPx = with(density) { fittedW.toPx() }.coerceAtLeast(1f)
        val hPx = with(density) { fittedH.toPx() }.coerceAtLeast(1f)
        val hitRadiusPx = with(density) { 44.dp.toPx() }
        val handleRadiusPx = with(density) { 10.dp.toPx() }

        Box(
            modifier = Modifier
                .size(fittedW, fittedH)
                .clip(squircleShape(8f))
                .pointerInput(wPx, hPx) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val q = latestQuad
                        val corners = listOf(
                            Offset(q.tlX * wPx, q.tlY * hPx),
                            Offset(q.trX * wPx, q.trY * hPx),
                            Offset(q.brX * wPx, q.brY * hPx),
                            Offset(q.blX * wPx, q.blY * hPx)
                        )
                        var nearestIdx = -1
                        var bestDist = hitRadiusPx
                        corners.forEachIndexed { idx, pt ->
                            val d = hypot(down.position.x - pt.x, down.position.y - pt.y)
                            if (d < bestDist) {
                                bestDist = d
                                nearestIdx = idx
                            }
                        }
                        if (nearestIdx < 0) return@awaitEachGesture
                        down.consume()
                        var curQuad = q
                        drag(down.id) { change ->
                            change.consume()
                            val nx = (change.position.x / wPx).coerceIn(0f, 1f)
                            val ny = (change.position.y / hPx).coerceIn(0f, 1f)
                            curQuad = when (nearestIdx) {
                                0 -> curQuad.copy(
                                    tlX = min(nx, curQuad.trX - 0.12f).coerceIn(0f, 0.88f),
                                    tlY = min(ny, curQuad.blY - 0.12f).coerceIn(0f, 0.88f)
                                )
                                1 -> curQuad.copy(
                                    trX = max(nx, curQuad.tlX + 0.12f).coerceIn(0.12f, 1f),
                                    trY = min(ny, curQuad.brY - 0.12f).coerceIn(0f, 0.88f)
                                )
                                2 -> curQuad.copy(
                                    brX = max(nx, curQuad.blX + 0.12f).coerceIn(0.12f, 1f),
                                    brY = max(ny, curQuad.trY + 0.12f).coerceIn(0.12f, 1f)
                                )
                                else -> curQuad.copy(
                                    blX = min(nx, curQuad.brX - 0.12f).coerceIn(0f, 0.88f),
                                    blY = max(ny, curQuad.tlY + 0.12f).coerceIn(0.12f, 1f)
                                )
                            }
                            latestOnUpdate(curQuad)
                        }
                    }
                }
        ) {
            Image(
                bitmap = raw.imageBitmap,
                contentDescription = null,
                contentScale = ContentScale.FillBounds,
                modifier = Modifier.fillMaxSize()
            )
            Canvas(modifier = Modifier.fillMaxSize()) {
                val p0 = Offset(quad.tlX * size.width, quad.tlY * size.height)
                val p1 = Offset(quad.trX * size.width, quad.trY * size.height)
                val p2 = Offset(quad.brX * size.width, quad.brY * size.height)
                val p3 = Offset(quad.blX * size.width, quad.blY * size.height)

                val poly = Path().apply {
                    moveTo(p0.x, p0.y)
                    lineTo(p1.x, p1.y)
                    lineTo(p2.x, p2.y)
                    lineTo(p3.x, p3.y)
                    close()
                }
                drawPath(path = poly, color = primaryColor.copy(alpha = 0.12f))
                drawPath(
                    path = poly,
                    color = primaryColor,
                    style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
                listOf(p0, p1, p2, p3).forEach { pt ->
                    drawCircle(color = Color.White, radius = handleRadiusPx, center = pt)
                    drawCircle(
                        color = primaryColor,
                        radius = handleRadiusPx,
                        center = pt,
                        style = Stroke(width = 2.6.dp.toPx())
                    )
                    drawCircle(color = primaryColor, radius = handleRadiusPx * 0.36f, center = pt)
                }
            }
        }
    }
}

// ============================================================================
// 2. A4 Invoice & ID Card Layout Panel (Custom Margins + Multi-Page Preview)
// ============================================================================

@Composable
fun A4LayoutOptionsPanel(
    stagedFiles: List<ImportedFileItem>,
    mode: A4LayoutMode,
    marginPreset: A4MarginPreset,
    showCutLines: Boolean,
    watermarkText: String,
    onSelectMode: (A4LayoutMode) -> Unit,
    onSelectMarginPreset: (A4MarginPreset) -> Unit,
    onToggleCutLines: (Boolean) -> Unit,
    onChangeWatermarkText: (String) -> Unit
) {
    val rb = LocalOmniStrings.current.routeB
    val omniColors = LocalOmniColors.current
    val haptic = LocalHapticFeedback.current
    val tileCorner = resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, maxDp = 16f)
    val tileShape = remember(tileCorner) { squircleShape(tileCorner) }
    val primaryColor = MaterialTheme.colorScheme.primary
    val borderColor = omniColors.hairlineDivider
    val sheetBgColor = omniColors.cardBackground
    val slotTintColor = primaryColor.copy(alpha = 0.14f)
    val cutLineColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)

    val layoutSpec = remember(mode, marginPreset) {
        DocumentImageMath.computeA4PageLayout(mode, marginPreset)
    }
    val itemCount = stagedFiles.size.coerceAtLeast(1)
    val totalPreviewPages = remember(itemCount, layoutSpec.slotsPerPage) {
        ceil(itemCount.toFloat() / layoutSpec.slotsPerPage.toFloat()).toInt().coerceAtLeast(1)
    }
    var previewPageIdx by remember(mode, stagedFiles.size) { mutableIntStateOf(0) }
    val clampedPreviewPage = previewPageIdx.coerceIn(0, totalPreviewPages - 1)

    // Decode lightweight thumbnails for the items visible on the current preview sheet
    val pageStartIdx = clampedPreviewPage * layoutSpec.slotsPerPage
    val pageFiles = remember(stagedFiles, pageStartIdx, layoutSpec.slotsPerPage) {
        if (stagedFiles.isEmpty()) emptyList()
        else stagedFiles.drop(pageStartIdx).take(layoutSpec.slotsPerPage)
    }
    val slotBitmaps by produceState<Map<String, ImageBitmap>>(initialValue = emptyMap(), key1 = pageFiles) {
        if (pageFiles.isEmpty()) {
            value = emptyMap()
            return@produceState
        }
        value = withContext(Dispatchers.IO) {
            val map = LinkedHashMap<String, ImageBitmap>(pageFiles.size)
            for (item in pageFiles) {
                val p = item.cachedPath ?: continue
                val cached = RouteBPreviewCache.getSlotThumb(p)
                if (cached != null) {
                    map[item.id] = cached
                } else {
                    val bmp = decodeRawScanPreview(item, maxSide = 260)
                    if (bmp != null) {
                        val img = bmp.asImageBitmap()
                        RouteBPreviewCache.putSlotThumb(p, img)
                        map[item.id] = img
                    }
                }
            }
            map
        }
    }

    val layoutItems = listOf(
        Triple(A4LayoutMode.ID_CARD_1TO1, rb.a4ModeIdCard, rb.a4ModeIdCardSub),
        Triple(A4LayoutMode.INVOICE_2UP, rb.a4ModeInvoice2, rb.a4ModeInvoice2Sub),
        Triple(A4LayoutMode.INVOICE_4UP, rb.a4ModeInvoice4, rb.a4ModeInvoice4Sub),
        Triple(A4LayoutMode.PHOTO_GRID_2X2, rb.a4ModeGrid2x2, rb.a4ModeGrid2x2Sub)
    )

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            text = rb.a4ModeLabel,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        // 2×2 equal-width squircle mode selector
        layoutItems.chunked(2).forEach { rowItems ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                rowItems.forEach { (m, label, sub) ->
                    val selected = mode == m
                    OmniSelectableTile(
                        title = label,
                        subtitle = sub,
                        selected = selected,
                        onClick = { onSelectMode(m) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // Custom Margin Presets (3 equal-width squircle tiles)
        Text(
            text = rb.a4MarginLabel,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf(
                A4MarginPreset.COMPACT to rb.a4MarginCompact,
                A4MarginPreset.STANDARD to rb.a4MarginStandard,
                A4MarginPreset.WIDE to rb.a4MarginWide
            ).forEach { (preset, label) ->
                val selected = marginPreset == preset
                OmniSelectableTile(
                    title = label,
                    selected = selected,
                    onClick = { onSelectMarginPreset(preset) },
                    compact = true,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // Live proportional A4 sheet preview with real slot thumbnails + multi-page pager
        val density = LocalDensity.current
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(178.dp)
                    .clip(tileShape)
                    .background(omniColors.secondaryCardBackground)
                    .border(0.75.dp, borderColor, tileShape)
                    .padding(12.dp),
                contentAlignment = Alignment.Center
            ) {
                val availW = maxWidth
                val availH = maxHeight
                val aspect = layoutSpec.pageWidthPt / layoutSpec.pageHeightPt
                val paperW = minOf(availW, availH * aspect)
                val paperH = paperW / aspect
                val scalePtToPx = with(density) { paperW.toPx() } / layoutSpec.pageWidthPt

                Box(
                    modifier = Modifier
                        .size(paperW, paperH)
                        .clip(squircleShape(4f))
                        .background(sheetBgColor)
                        .border(0.85.dp, borderColor, squircleShape(4f))
                        .drawWithCache {
                            val dashEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f)
                            onDrawWithContent {
                                drawContent()
                                if (showCutLines) {
                                    layoutSpec.cutLines.forEach { line ->
                                        drawLine(
                                            color = cutLineColor,
                                            start = Offset(
                                                line.x1 * scalePtToPx,
                                                (layoutSpec.pageHeightPt - line.y1) * scalePtToPx
                                            ),
                                            end = Offset(
                                                line.x2 * scalePtToPx,
                                                (layoutSpec.pageHeightPt - line.y2) * scalePtToPx
                                            ),
                                            strokeWidth = 1.dp.toPx(),
                                            pathEffect = dashEffect
                                        )
                                    }
                                }
                            }
                        }
                ) {
                    layoutSpec.slots.forEachIndexed { slotIdx, s ->
                        val sxPx = s.left * scalePtToPx
                        val syPx = (layoutSpec.pageHeightPt - s.bottom - s.height) * scalePtToPx
                        val swDp = with(density) { (s.width * scalePtToPx).toDp() }
                        val shDp = with(density) { (s.height * scalePtToPx).toDp() }
                        val stagedItem = pageFiles.getOrNull(slotIdx)
                        val thumb = stagedItem?.let { slotBitmaps[it.id] }
                        val slotNumber = pageStartIdx + slotIdx + 1
                        val isFilled = stagedFiles.isEmpty() || stagedItem != null

                        Box(
                            modifier = Modifier
                                .absoluteOffset { IntOffset(sxPx.roundToInt(), syPx.roundToInt()) }
                                .size(swDp, shDp)
                                .clip(squircleShape(3f))
                                .background(if (isFilled) slotTintColor else Color.Transparent)
                                .border(
                                    width = 0.85.dp,
                                    color = if (isFilled) primaryColor.copy(alpha = 0.55f) else borderColor.copy(alpha = 0.5f),
                                    shape = squircleShape(3f)
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            if (thumb != null) {
                                Image(
                                    bitmap = thumb,
                                    contentDescription = null,
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(2.dp)
                                )
                            } else if (stagedItem != null) {
                                Text(
                                    text = "#$slotNumber ${stagedItem.format.label}",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontSize = 9.sp,
                                    color = primaryColor,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            } else if (stagedFiles.isEmpty()) {
                                Text(
                                    text = "#$slotNumber",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontSize = 9.sp,
                                    color = primaryColor.copy(alpha = 0.75f)
                                )
                            }
                        }
                    }
                }
            }

            if (totalPreviewPages > 1) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = {
                            if (clampedPreviewPage > 0) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                previewPageIdx = clampedPreviewPage - 1
                            }
                        },
                        enabled = clampedPreviewPage > 0
                    ) {
                        Icon(imageVector = OmniBrandIcons.NavBackArrow, contentDescription = rb.prevPageDesc)
                    }
                    Text(
                        text = rb.a4PreviewPageBadge(clampedPreviewPage + 1, totalPreviewPages),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    IconButton(
                        onClick = {
                            if (clampedPreviewPage + 1 < totalPreviewPages) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                previewPageIdx = clampedPreviewPage + 1
                            }
                        },
                        enabled = clampedPreviewPage + 1 < totalPreviewPages
                    ) {
                        Icon(imageVector = OmniBrandIcons.ActionArrowForward, contentDescription = rb.nextPageDesc)
                    }
                }
            }
        }

        // Cut lines toggle
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(tileShape)
                .background(omniColors.secondaryCardBackground)
                .border(0.75.dp, borderColor, tileShape)
                .clickable(role = Role.Switch) {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onToggleCutLines(!showCutLines)
                }
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = rb.a4CutLinesTitle,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = rb.a4CutLinesSub,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            LiquidGlassSwitch(
                checked = showCutLines,
                onCheckedChange = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onToggleCutLines(it)
                }
            )
        }

        // Optional anti-misuse diagonal watermark
        val focusManager = LocalFocusManager.current
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = rb.a4WatermarkLabel,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedTextField(
                value = watermarkText,
                onValueChange = { if (it.length <= 48) onChangeWatermarkText(it) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                placeholder = {
                    Text(
                        text = rb.a4WatermarkHint,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                singleLine = true,
                shape = tileShape,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

// ============================================================================
// 3. PDF Electronic Signature & Stamp Panel (Saved Library + One-Tap Date Stamp)
// ============================================================================

@Composable
fun PdfSignOptionsPanel(
    pdfPath: String?,
    pageCount: Int,
    pageIndex: Int,
    scope: PdfSignPageScope,
    signatureImagePath: String,
    savedSignatures: List<SavedSignatureItem>,
    dateFormat: PdfSignDateFormat,
    centerXRatio: Float,
    centerYRatio: Float,
    widthRatio: Float,
    onChangePageIndex: (Int) -> Unit,
    onSelectScope: (PdfSignPageScope) -> Unit,
    onSelectDateFormat: (PdfSignDateFormat) -> Unit,
    onUpdatePlacement: (Float, Float) -> Unit,
    onChangeWidthRatio: (Float) -> Unit,
    onSignatureSaved: (String) -> Unit,
    onSelectSavedSignature: (String) -> Unit,
    onDeleteSavedSignature: (String) -> Unit,
    onPickSignaturePhoto: () -> Unit
) {
    val rb = LocalOmniStrings.current.routeB
    val omniColors = LocalOmniColors.current
    val haptic = LocalHapticFeedback.current
    val tileCorner = resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, maxDp = 16f)
    val tileShape = remember(tileCorner) { squircleShape(tileCorner) }
    val previewShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, maxDp = 18f))
    }

    var showPadDialog by remember { mutableStateOf(false) }
    var sizeSlider by remember(widthRatio) { mutableFloatStateOf(widthRatio) }

    val safePageCount = pageCount.coerceAtLeast(1)
    val clampedPageIdx = pageIndex.coerceIn(0, safePageCount - 1)
    val formattedDate = remember(dateFormat) { dateFormat.formatDate() }

    // Render current PDF page preview
    val pdfPreview by produceState<Pair<ImageBitmap, Float>?>(
        initialValue = null,
        key1 = pdfPath,
        key2 = clampedPageIdx
    ) {
        value = if (!pdfPath.isNullOrBlank()) renderPdfPagePreview(pdfPath, clampedPageIdx) else null
    }

    // Load current transparent signature PNG preview
    val sigPreview by produceState<ImageBitmap?>(initialValue = null, key1 = signatureImagePath) {
        value = if (signatureImagePath.isBlank()) {
            null
        } else {
            withContext(Dispatchers.IO) {
                val f = File(signatureImagePath)
                if (!f.exists()) null else runCatching {
                    BitmapFactory.decodeFile(
                        f.absolutePath,
                        BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
                    )?.asImageBitmap()
                }.getOrNull()
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // 2-column equal-width Signature Source Buttons (Draw / Photo Cutout)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clip(tileShape)
                    .background(MaterialTheme.colorScheme.primary)
                    .clickable(role = Role.Button) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        showPadDialog = true
                    }
                    .padding(horizontal = 10.dp, vertical = 11.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = OmniUiIcons.Draw,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = rb.signSourceDraw,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Row(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clip(tileShape)
                    .background(omniColors.secondaryCardBackground)
                    .border(0.75.dp, omniColors.hairlineDivider, tileShape)
                    .clickable(role = Role.Button) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onPickSignaturePhoto()
                    }
                    .padding(horizontal = 10.dp, vertical = 11.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = OmniUiIcons.PhotoCamera,
                    contentDescription = null,
                    tint = omniColors.accentInk,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = rb.signSourcePhoto,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        // Persistent Saved Signatures Library Strip (reuse with 1 tap, never redraw!)
        if (savedSignatures.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = rb.signSavedLibraryLabel,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(vertical = 2.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    items(items = savedSignatures, key = { it.id }) { item ->
                        val isSelected = item.path == signatureImagePath
                        SavedSignatureTile(
                            item = item,
                            isSelected = isSelected,
                            tileShape = tileShape,
                            deleteDesc = rb.signDeleteSavedDesc,
                            onSelect = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSelectSavedSignature(item.path)
                            },
                            onDelete = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onDeleteSavedSignature(item.id)
                            }
                        )
                    }
                }
            }
        }

        // Interactive PDF page canvas with non-scrolling drag-to-place signature + date stamp overlay
        val pagePair = pdfPreview
        if (pagePair != null) {
            val (pageBmp, aspect) = pagePair
            val latestX by rememberUpdatedState(centerXRatio)
            val latestY by rememberUpdatedState(centerYRatio)
            val latestOnMove by rememberUpdatedState(onUpdatePlacement)
            val primaryColor = MaterialTheme.colorScheme.primary
            val density = LocalDensity.current

            Text(
                text = rb.signPreviewHint,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(previewShape)
                    .background(omniColors.secondaryCardBackground)
                    .border(0.75.dp, omniColors.hairlineDivider, previewShape)
                    .padding(10.dp),
                contentAlignment = Alignment.Center
            ) {
                val maxBoxW = maxWidth
                val maxBoxH = 320.dp
                val boxAspect = aspect.coerceIn(0.45f, 2.2f)
                val fittedW = minOf(maxBoxW, maxBoxH * boxAspect)
                val fittedH = fittedW / boxAspect
                val pageWidthPx = with(density) { fittedW.toPx() }.coerceAtLeast(1f)
                val pageHeightPx = with(density) { fittedH.toPx() }.coerceAtLeast(1f)
                val signView = androidx.compose.ui.platform.LocalView.current
                var isDraggingSig by remember { mutableStateOf(false) }
                var snappedGuideX by remember { mutableStateOf<Float?>(null) }
                var snappedGuideY by remember { mutableStateOf<Float?>(null) }

                Box(
                    modifier = Modifier
                        .size(fittedW, fittedH)
                        .clip(squircleShape(8f))
                        .background(Color.White)
                        .border(0.75.dp, omniColors.hairlineDivider, squircleShape(8f))
                        .pointerInput(pageWidthPx, pageHeightPx) {
                            val snapEps = 0.025f
                            val xGuides = floatArrayOf(0.50f, 0.72f)
                            val yGuides = floatArrayOf(0.82f)
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                down.consume()
                                isDraggingSig = true
                                var rawX = latestX
                                var rawY = latestY
                                var lastGX: Float? = null
                                var lastGY: Float? = null
                                try {
                                    drag(down.id) { change ->
                                        val delta = change.positionChange()
                                        change.consume()
                                        rawX = (rawX + delta.x / pageWidthPx).coerceIn(0.05f, 0.95f)
                                        rawY = (rawY + delta.y / pageHeightPx).coerceIn(0.05f, 0.95f)
                                        val gx = xGuides.firstOrNull { kotlin.math.abs(rawX - it) <= snapEps }
                                        val gy = yGuides.firstOrNull { kotlin.math.abs(rawY - it) <= snapEps }
                                        if ((gx != null && gx != lastGX) || (gy != null && gy != lastGY)) {
                                            signView.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                                        }
                                        lastGX = gx
                                        lastGY = gy
                                        snappedGuideX = gx
                                        snappedGuideY = gy
                                        latestOnMove(gx ?: rawX, gy ?: rawY)
                                    }
                                } finally {
                                    isDraggingSig = false
                                    snappedGuideX = null
                                    snappedGuideY = null
                                }
                            }
                        }
                ) {
                    Image(
                        bitmap = pageBmp,
                        contentDescription = null,
                        contentScale = ContentScale.FillBounds,
                        modifier = Modifier.fillMaxSize()
                    )

                    // Q3: Magnetic dashed alignment guides while dragging onto center (50%) or standard bottom-right (72%, 82%)
                    if (isDraggingSig && (snappedGuideX != null || snappedGuideY != null)) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val dash = androidx.compose.ui.graphics.PathEffect.dashPathEffect(
                                floatArrayOf(5.dp.toPx(), 4.dp.toPx())
                            )
                            val guideColor = primaryColor.copy(alpha = 0.72f)
                            snappedGuideX?.let { gx ->
                                val xPx = size.width * gx
                                drawLine(
                                    color = guideColor,
                                    start = Offset(xPx, 0f),
                                    end = Offset(xPx, size.height),
                                    strokeWidth = 1.dp.toPx(),
                                    pathEffect = dash
                                )
                            }
                            snappedGuideY?.let { gy ->
                                val yPx = size.height * gy
                                drawLine(
                                    color = guideColor,
                                    start = Offset(0f, yPx),
                                    end = Offset(size.width, yPx),
                                    strokeWidth = 1.dp.toPx(),
                                    pathEffect = dash
                                )
                            }
                        }
                    }

                    val sigBmp = sigPreview
                    if (sigBmp != null) {
                        val dateExtraAspect = if (formattedDate.isNotEmpty()) 0.24f else 0f
                        val sigAspect = sigBmp.height.toFloat() / sigBmp.width.coerceAtLeast(1).toFloat()
                        val totalAspect = sigAspect + dateExtraAspect
                        var overlayWPx = pageWidthPx * sizeSlider.coerceIn(0.08f, 0.70f)
                        var overlayHPx = overlayWPx * totalAspect
                        val maxHPx = pageHeightPx * 0.45f
                        if (overlayHPx > maxHPx && overlayHPx > 0f) {
                            val shrink = maxHPx / overlayHPx
                            overlayWPx *= shrink
                            overlayHPx *= shrink
                        }
                        val leftPx = (pageWidthPx * centerXRatio - overlayWPx * 0.5f)
                            .coerceIn(0f, max(0f, pageWidthPx - overlayWPx))
                        val topPx = (pageHeightPx * centerYRatio - overlayHPx * 0.5f)
                            .coerceIn(0f, max(0f, pageHeightPx - overlayHPx))

                        Column(
                            modifier = Modifier
                                .absoluteOffset { IntOffset(leftPx.roundToInt(), topPx.roundToInt()) }
                                .size(
                                    width = with(density) { overlayWPx.toDp() },
                                    height = with(density) { overlayHPx.toDp() }
                                )
                                .border(1.25.dp, primaryColor.copy(alpha = 0.85f), squircleShape(6f))
                                .background(primaryColor.copy(alpha = 0.06f), squircleShape(6f)),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Image(
                                bitmap = sigBmp,
                                contentDescription = null,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f)
                            )
                            if (formattedDate.isNotEmpty()) {
                                Text(
                                    text = formattedDate,
                                    color = Color(0xFF1E293B),
                                    fontSize = (overlayWPx / with(density) { 1.dp.toPx() } * 0.095f)
                                        .coerceIn(7f, 12f).sp,
                                    textAlign = TextAlign.Center,
                                    maxLines = 1,
                                    overflow = TextOverflow.Clip
                                )
                            }
                        }
                    }
                }
            }

            if (safePageCount > 1) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = {
                            if (clampedPageIdx > 0) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onChangePageIndex(clampedPageIdx - 1)
                            }
                        },
                        enabled = clampedPageIdx > 0
                    ) {
                        Icon(imageVector = OmniBrandIcons.NavBackArrow, contentDescription = rb.prevPageDesc)
                    }
                    Text(
                        text = rb.signPageIndicator(clampedPageIdx + 1, safePageCount),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    IconButton(
                        onClick = {
                            if (clampedPageIdx + 1 < safePageCount) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onChangePageIndex(clampedPageIdx + 1)
                            }
                        },
                        enabled = clampedPageIdx + 1 < safePageCount
                    ) {
                        Icon(imageVector = OmniBrandIcons.ActionArrowForward, contentDescription = rb.nextPageDesc)
                    }
                }
            }
        } else if (sigPreview != null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(92.dp)
                    .clip(tileShape)
                    .background(omniColors.secondaryCardBackground)
                    .border(0.75.dp, omniColors.hairlineDivider, tileShape),
                contentAlignment = Alignment.Center
            ) {
                Image(
                    bitmap = sigPreview!!,
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(10.dp)
                )
            }
        }

        // One-Tap Date Stamp selector (2×2 equal-width squircle grid for clean zero-clipping)
        Text(
            text = rb.signDateStampLabel,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        val dateOptions = remember(rb) {
            listOf(
                PdfSignDateFormat.NONE to rb.signDateNone,
                PdfSignDateFormat.ISO_DASH to PdfSignDateFormat.ISO_DASH.formatDate(),
                PdfSignDateFormat.SLASH to PdfSignDateFormat.SLASH.formatDate(),
                PdfSignDateFormat.CJK to rb.signDateCjkLabel
            )
        }
        dateOptions.chunked(2).forEach { pair ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                pair.forEach { (fmt, label) ->
                    val selected = dateFormat == fmt
                    OmniSelectableTile(
                        title = label,
                        selected = selected,
                        onClick = { onSelectDateFormat(fmt) },
                        compact = true,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // Signature size slider with magnetic detents at 20% / 28% (default) / 40%
        val signSizeSnaps = remember { listOf(0.20f, 0.28f, 0.40f) }
        val displaySignPct = (sizeSlider * 100f).roundToInt()
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = rb.signSizeLabel,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                SliderValueReadout(
                    text = "$displaySignPct%",
                    isModified = displaySignPct != 28,
                    isSnapped = isValueAtDetent(sizeSlider, signSizeSnaps, epsilon = 0.008f),
                    onResetToDefault = {
                        sizeSlider = 0.28f
                        onChangeWidthRatio(0.28f)
                    }
                )
            }
            OmniSlider(
                value = sizeSlider,
                onValueChange = { sizeSlider = it },
                onValueChangeFinished = { onChangeWidthRatio(sizeSlider) },
                valueRange = 0.12f..0.55f,
                snapPoints = signSizeSnaps,
                strongSnapPoints = remember { listOf(0.28f) },
                snapRadius = 0.016f
            )
        }

        // Scope selector (3 equal-width squircle tiles)
        Text(
            text = rb.signScopeLabel,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf(
                PdfSignPageScope.CURRENT_PAGE to rb.signScopeCurrent,
                PdfSignPageScope.LAST_PAGE to rb.signScopeLast,
                PdfSignPageScope.ALL_PAGES to rb.signScopeAll
            ).forEach { (sc, label) ->
                val selected = scope == sc
                OmniSelectableTile(
                    title = label,
                    selected = selected,
                    onClick = { onSelectScope(sc) },
                    compact = true,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }

    if (showPadDialog) {
        SignaturePadDialog(
            onDismiss = { showPadDialog = false },
            onSaveSignatureFile = { path ->
                showPadDialog = false
                onSignatureSaved(path)
            }
        )
    }
}

@Composable
private fun SavedSignatureTile(
    item: SavedSignatureItem,
    isSelected: Boolean,
    tileShape: androidx.compose.ui.graphics.Shape,
    deleteDesc: String,
    onSelect: () -> Unit,
    onDelete: () -> Unit
) {
    val omniColors = LocalOmniColors.current
    val bmp by produceState<ImageBitmap?>(initialValue = null, key1 = item.path) {
        value = withContext(Dispatchers.IO) {
            val f = File(item.path)
            if (!f.exists()) null else runCatching {
                BitmapFactory.decodeFile(
                    f.absolutePath,
                    BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
                )?.asImageBitmap()
            }.getOrNull()
        }
    }

    Box(
        modifier = Modifier.size(width = 122.dp, height = 66.dp)
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .size(width = 108.dp, height = 58.dp)
                .clip(tileShape)
                .background(Color(0xFFFAFAFC))
                .border(
                    width = if (isSelected) 1.8.dp else 0.85.dp,
                    color = if (isSelected) MaterialTheme.colorScheme.primary else omniColors.hairlineDivider,
                    shape = tileShape
                )
                .clickable(role = Role.Button, onClick = onSelect)
        ) {
            if (bmp != null) {
                Image(
                    bitmap = bmp!!,
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
        }
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .size(48.dp)
                .clickable(role = Role.Button, onClick = onDelete),
            contentAlignment = Alignment.TopEnd
        ) {
            Box(
                modifier = Modifier
                    .padding(top = 2.dp, end = 6.dp)
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(Color(0xB3111827)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = OmniBrandIcons.ActionClose,
                    contentDescription = deleteDesc,
                    tint = Color.White,
                    modifier = Modifier.size(12.dp)
                )
            }
        }
    }
}

private data class InkStroke(
    val colorArgb: Int,
    val points: List<Offset>,
    val cachedPath: Path
)

private fun buildSmoothComposePath(pts: List<Offset>): Path = Path().apply {
    if (pts.isEmpty()) return@apply
    moveTo(pts.first().x, pts.first().y)
    for (i in 1 until pts.size) {
        val prev = pts[i - 1]
        val cur = pts[i]
        quadraticTo(prev.x, prev.y, (prev.x + cur.x) * 0.5f, (prev.y + cur.y) * 0.5f)
    }
    lineTo(pts.last().x, pts.last().y)
}

@Composable
private fun SignaturePadDialog(
    onDismiss: () -> Unit,
    onSaveSignatureFile: (String) -> Unit
) {
    val strings = LocalOmniStrings.current
    val rb = strings.routeB
    val omniColors = LocalOmniColors.current
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()

    val strokes = remember { mutableStateListOf<InkStroke>() }
    var activePoints by remember { mutableStateOf<List<Offset>>(emptyList()) }
    var selectedInkArgb by remember { mutableIntStateOf(0xFF111827.toInt()) }
    var canvasWidthPx by remember { mutableFloatStateOf(1f) }
    var canvasHeightPx by remember { mutableFloatStateOf(1f) }
    var isSaving by remember { mutableStateOf(false) }

    val dialogShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(omniColors.cardCornerRadiusDp.coerceAtLeast(20f))
    }
    val tileShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, maxDp = 14f))
    }
    val density = LocalDensity.current
    val strokeStyle = remember(density) {
        Stroke(
            width = with(density) { 4.2.dp.toPx() },
            cap = StrokeCap.Round,
            join = StrokeJoin.Round
        )
    }
    val dotRadiusPx = remember(density) { with(density) { 2.5.dp.toPx() } }

    val latestInkArgb by rememberUpdatedState(selectedInkArgb)

    Dialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp)
                .imePadding(),
            shape = dialogShape,
            color = omniColors.sheetCardBackground,
            tonalElevation = 0.dp
        ) {
            Column(
                modifier = Modifier
                    .border(0.75.dp, omniColors.hairlineDivider, dialogShape)
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = rb.signPadTitle,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        IconButton(
                            onClick = {
                                if (strokes.isNotEmpty()) {
                                    strokes.removeAt(strokes.lastIndex)
                                }
                            },
                            enabled = strokes.isNotEmpty()
                        ) {
                            Icon(
                                imageVector = OmniUiIcons.Undo,
                                contentDescription = rb.signPadUndo
                            )
                        }
                        IconButton(
                            onClick = {
                                strokes.clear()
                                activePoints = emptyList()
                            },
                            enabled = strokes.isNotEmpty() || activePoints.isNotEmpty()
                        ) {
                            Icon(
                                imageVector = OmniUiIcons.DeleteOutline,
                                contentDescription = rb.signPadClear
                            )
                        }
                    }
                }

                // Ink color 3-column equal-width selector
                val inks = listOf(
                    0xFF111827.toInt() to rb.signInkBlack,
                    0xFF1E3A8A.toInt() to rb.signInkBlue,
                    0xFFDC2626.toInt() to rb.signInkRed
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    inks.forEach { (argb, label) ->
                        val selected = selectedInkArgb == argb
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .clip(tileShape)
                                .background(
                                    if (selected) MaterialTheme.colorScheme.primary
                                    else omniColors.secondaryCardBackground
                                )
                                .border(
                                    width = if (selected) 0.dp else 0.75.dp,
                                    color = if (selected) Color.Transparent else omniColors.hairlineDivider,
                                    shape = tileShape
                                )
                                .clickable(role = Role.RadioButton) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    selectedInkArgb = argb
                                }
                                .padding(vertical = 8.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(12.dp)
                                    .clip(CircleShape)
                                    .background(Color(argb))
                                    .border(1.dp, Color.White.copy(alpha = 0.8f), CircleShape)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                // Writing canvas: zero touch-slop latency via awaitEachGesture + captures single-tap dots!
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp)
                        .clip(tileShape)
                        .background(Color(0xFFFAFAFC))
                        .border(1.dp, omniColors.hairlineDivider, tileShape)
                        .clipToBounds()
                ) {
                    if (strokes.isEmpty() && activePoints.isEmpty()) {
                        Text(
                            text = rb.signPadHint,
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color(0xFF94A3B8),
                            modifier = Modifier.align(Alignment.Center)
                        )
                    }
                    Canvas(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(Unit) {
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    down.consume()
                                    var pts = listOf(down.position)
                                    activePoints = pts
                                    drag(down.id) { change ->
                                        change.consume()
                                        val pos = change.position
                                        val prev = pts.last()
                                        if ((pos - prev).getDistance() >= 2.2f) {
                                            pts = pts + pos
                                            activePoints = pts
                                        }
                                    }
                                    if (pts.isNotEmpty()) {
                                        strokes += InkStroke(latestInkArgb, pts, buildSmoothComposePath(pts))
                                    }
                                    activePoints = emptyList()
                                }
                            }
                    ) {
                        canvasWidthPx = size.width.coerceAtLeast(1f)
                        canvasHeightPx = size.height.coerceAtLeast(1f)
                        strokes.forEach { s ->
                            val color = Color(s.colorArgb)
                            if (s.points.size == 1) {
                                drawCircle(color = color, radius = dotRadiusPx, center = s.points.first())
                            } else {
                                drawPath(path = s.cachedPath, color = color, style = strokeStyle)
                            }
                        }
                        if (activePoints.isNotEmpty()) {
                            val color = Color(selectedInkArgb)
                            if (activePoints.size == 1) {
                                drawCircle(color = color, radius = dotRadiusPx, center = activePoints.first())
                            } else {
                                drawPath(
                                    path = buildSmoothComposePath(activePoints),
                                    color = color,
                                    style = strokeStyle
                                )
                            }
                        }
                    }
                }

                // Bottom action row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        enabled = !isSaving,
                        shape = tileShape,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(text = strings.customColorCancel)
                    }
                    Button(
                        onClick = {
                            if (strokes.isEmpty() || isSaving) return@Button
                            isSaving = true
                            val snapshot = strokes.toList()
                            val cw = canvasWidthPx
                            val ch = canvasHeightPx
                            scope.launch {
                                val savedPath = renderStrokesToTransparentPng(
                                    cacheDir = context.cacheDir,
                                    strokes = snapshot,
                                    canvasWidth = cw,
                                    canvasHeight = ch
                                )
                                isSaving = false
                                if (savedPath != null) {
                                    onSaveSignatureFile(savedPath)
                                }
                            }
                        },
                        enabled = strokes.isNotEmpty() && !isSaving,
                        shape = tileShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        ),
                        modifier = Modifier.weight(1.3f)
                    ) {
                        Text(text = rb.signPadConfirm, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

private suspend fun renderStrokesToTransparentPng(
    cacheDir: File,
    strokes: List<InkStroke>,
    canvasWidth: Float,
    canvasHeight: Float
): String? = withContext(Dispatchers.IO) {
    if (strokes.isEmpty()) return@withContext null
    var minX = Float.MAX_VALUE
    var minY = Float.MAX_VALUE
    var maxX = Float.MIN_VALUE
    var maxY = Float.MIN_VALUE
    strokes.forEach { s ->
        s.points.forEach { p ->
            if (p.x < minX) minX = p.x
            if (p.x > maxX) maxX = p.x
            if (p.y < minY) minY = p.y
            if (p.y > maxY) maxY = p.y
        }
    }
    if (maxX < minX || maxY < minY) return@withContext null

    val renderScale = 2.0f
    val pad = 18f
    val srcW = (maxX - minX + pad * 2f).coerceAtLeast(32f)
    val srcH = (maxY - minY + pad * 2f).coerceAtLeast(32f)
    val maxOut = 1080f
    val finalScale = min(renderScale, maxOut / max(srcW, srcH))
    val outW = (srcW * finalScale).roundToInt().coerceIn(32, 1080)
    val outH = (srcH * finalScale).roundToInt().coerceIn(32, 1080)

    val bmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
    try {
        val canvas = AndroidCanvas(bmp)
        val strokeWidthPx = (max(canvasWidth, canvasHeight) * 0.012f * finalScale).coerceIn(4f, 22f)
        val paint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
            style = AndroidPaint.Style.STROKE
            strokeCap = AndroidPaint.Cap.ROUND
            strokeJoin = AndroidPaint.Join.ROUND
            strokeWidth = strokeWidthPx
        }
        val dotPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
            style = AndroidPaint.Style.FILL
        }

        strokes.forEach { s ->
            paint.color = s.colorArgb
            dotPaint.color = s.colorArgb
            if (s.points.size == 1) {
                val p = s.points.first()
                canvas.drawCircle(
                    (p.x - minX + pad) * finalScale,
                    (p.y - minY + pad) * finalScale,
                    strokeWidthPx * 0.55f,
                    dotPaint
                )
            } else if (s.points.size > 1) {
                val path = AndroidPath()
                val p0 = s.points.first()
                path.moveTo((p0.x - minX + pad) * finalScale, (p0.y - minY + pad) * finalScale)
                for (i in 1 until s.points.size) {
                    val prev = s.points[i - 1]
                    val cur = s.points[i]
                    val px = (prev.x - minX + pad) * finalScale
                    val py = (prev.y - minY + pad) * finalScale
                    val cx = (cur.x - minX + pad) * finalScale
                    val cy = (cur.y - minY + pad) * finalScale
                    path.quadTo(px, py, (px + cx) * 0.5f, (py + cy) * 0.5f)
                }
                val last = s.points.last()
                path.lineTo((last.x - minX + pad) * finalScale, (last.y - minY + pad) * finalScale)
                canvas.drawPath(path, paint)
            }
        }

        val dir = File(cacheDir, "signatures").apply { mkdirs() }
        val outFile = File(dir, "sig_${UUID.randomUUID()}.png")
        outFile.outputStream().buffered().use { os ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, os)
        }
        outFile.absolutePath
    } finally {
        bmp.recycle()
    }
}
