package com.omniformat.app.ui.components

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.LruCache
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniformat.app.data.engine.VideoToolbox
import com.omniformat.app.domain.model.PdfOutlineBookmark
import com.omniformat.app.domain.model.PdfPagePlanItem
import com.omniformat.app.domain.model.PdfWatermarkOptions
import com.omniformat.app.ui.theme.LocalOmniColors
import com.omniformat.app.ui.theme.LocalOmniStrings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.roundToInt

private object PdfPageThumbCache {
    private val cache = LruCache<String, ImageBitmap>(40)

    fun get(key: String): ImageBitmap? = synchronized(cache) { cache.get(key) }

    fun put(key: String, bmp: ImageBitmap) {
        synchronized(cache) { cache.put(key, bmp) }
    }
}

private suspend fun renderPdfPageThumbCached(pdfPath: String, pageIndex: Int): ImageBitmap? =
    withContext(Dispatchers.IO) {
        val key = "$pdfPath#$pageIndex"
        PdfPageThumbCache.get(key)?.let { return@withContext it }
        val file = File(pdfPath)
        if (!file.exists()) return@withContext null
        runCatching {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    if (pageIndex !in 0 until renderer.pageCount) return@use null
                    renderer.openPage(pageIndex).use { page ->
                        val pw = page.width.coerceAtLeast(1)
                        val ph = page.height.coerceAtLeast(1)
                        val scale = 260f / max(pw, ph).toFloat()
                        val w = (pw * scale).roundToInt().coerceAtLeast(36)
                        val h = (ph * scale).roundToInt().coerceAtLeast(36)
                        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        bmp.eraseColor(AndroidColor.WHITE)
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        bmp.asImageBitmap().also { PdfPageThumbCache.put(key, it) }
                    }
                }
            }
        }.getOrNull()
    }

/**
 * Visual 2-column PDF page organizer (thumbnail preview, 90° rotation, reorder, delete, restore all).
 */
@Composable
fun PdfPageOrganizerPanel(
    pdfPath: String,
    totalOriginalPages: Int,
    pagePlan: List<PdfPagePlanItem>,
    onRotatePage: (Int) -> Unit,
    onMovePage: (Int, Int) -> Unit,
    onDeletePage: (Int) -> Unit,
    onRestoreAll: () -> Unit,
    modifier: Modifier = Modifier,
    pdfPaths: List<String> = emptyList(),
    outlineBookmarks: List<PdfOutlineBookmark> = emptyList(),
    onInsertBlankPage: (() -> Unit)? = null,
    onAddBookmark: ((PdfOutlineBookmark) -> Unit)? = null,
    onRemoveBookmark: ((Int) -> Unit)? = null
) {
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    val haptic = LocalHapticFeedback.current
    val accent = omniColors.accentInk
    val tileShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, ratio = 0.62f, minDp = 10f, maxDp = 18f))
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = strings.track1.pdfOrganizeSummary(pagePlan.size, totalOriginalPages),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = accent
            )
            val isModified = pagePlan.size != totalOriginalPages ||
                pagePlan.withIndex().any { (i, item) ->
                    item.isBlank || item.sourceDocIndex != 0 || item.originalPageIndex != i || item.rotationDegrees != 0
                }
            if (isModified) {
                val restoreInteraction = remember { MutableInteractionSource() }
                val restoreShape = remember(omniColors.cardCornerRadiusDp) {
                    squircleShape(resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, ratio = 0.50f, minDp = 8f, maxDp = 14f))
                }
                Row(
                    modifier = Modifier
                        .omniMinTouchTarget()
                        .liquidPressScale(restoreInteraction, 0.94f, 0.94f)
                        .clip(restoreShape)
                        .background(MaterialTheme.colorScheme.primaryContainer)
                        .clickable(interactionSource = restoreInteraction, indication = null, role = Role.Button) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onRestoreAll()
                        }
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = OmniUiIcons.Restore,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = strings.track1.pdfOrganizeRestoreAll,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = accent
                    )
                }
            }
        }

        val rows = remember(pagePlan) { pagePlan.chunked(2) }
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            rows.forEachIndexed { rowIdx, rowItems ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    rowItems.forEachIndexed { colIdx, item ->
                        val flatIdx = rowIdx * 2 + colIdx
                        val resolvedPath = pdfPaths.getOrNull(item.sourceDocIndex) ?: pdfPath
                        val docCount = pdfPaths.size.coerceAtLeast(1)
                        key("${item.isBlank}:${item.sourceDocIndex}:${item.originalPageIndex}:$flatIdx") {
                            PdfPageThumbCard(
                                pdfPath = resolvedPath,
                                item = item,
                                displayOrderOneBased = flatIdx + 1,
                                showDocTag = docCount > 1,
                                canMovePrev = flatIdx > 0,
                                canMoveNext = flatIdx < pagePlan.lastIndex,
                                canDelete = pagePlan.size > 1,
                                tileShape = tileShape,
                                onRotate = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onRotatePage(flatIdx)
                                },
                                onMovePrev = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onMovePage(flatIdx, flatIdx - 1)
                                },
                                onMoveNext = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onMovePage(flatIdx, flatIdx + 1)
                                },
                                onDelete = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onDeletePage(flatIdx)
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    if (rowItems.size == 1) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }

        if (onInsertBlankPage != null) {
            PdfAdvancedEditToolbar(onInsertBlankPage = onInsertBlankPage)
        }
        if (onAddBookmark != null && onRemoveBookmark != null) {
            PdfOutlineBookmarksPanel(
                bookmarks = outlineBookmarks,
                totalPages = pagePlan.size,
                onAddBookmark = onAddBookmark,
                onRemoveBookmark = onRemoveBookmark
            )
        }
    }
}

@Composable
private fun PdfPageThumbCard(
    pdfPath: String,
    item: PdfPagePlanItem,
    displayOrderOneBased: Int,
    showDocTag: Boolean,
    canMovePrev: Boolean,
    canMoveNext: Boolean,
    canDelete: Boolean,
    tileShape: androidx.compose.ui.graphics.Shape,
    onRotate: () -> Unit,
    onMovePrev: () -> Unit,
    onMoveNext: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    val accent = omniColors.accentInk
    val cached = remember(item.isBlank, pdfPath, item.originalPageIndex) {
        if (item.isBlank) null else PdfPageThumbCache.get("$pdfPath#${item.originalPageIndex}")
    }
    val thumb by produceState<ImageBitmap?>(initialValue = cached, key1 = item.isBlank, key2 = pdfPath, key3 = item.originalPageIndex) {
        if (item.isBlank) {
            value = null
            return@produceState
        }
        if (value != null) return@produceState
        value = renderPdfPageThumbCached(pdfPath, item.originalPageIndex)
    }

    Column(
        modifier = modifier
            .clip(tileShape)
            .background(omniColors.secondaryCardBackground.copy(alpha = if (omniColors.isDark) 0.72f else 0.78f))
            .border(0.67.dp, omniColors.hairlineDivider, tileShape)
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        val thumbFrameShape = remember(omniColors.cardCornerRadiusDp) {
            squircleShape(resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, ratio = 0.48f, minDp = 8f, maxDp = 14f))
        }
        val thumbBg = when {
            omniColors.isDuotoneTheme -> omniColors.cardBackground
            omniColors.isDark -> Color(0xFF1A202D)
            else -> Color.White
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(0.78f)
                .clip(thumbFrameShape)
                .background(thumbBg)
                .border(0.5.dp, omniColors.hairlineDivider, thumbFrameShape),
            contentAlignment = Alignment.Center
        ) {
            if (item.isBlank) {
                Text(
                    text = strings.v140.pdfBlankPageLabel,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            } else if (thumb != null) {
                val isQuarterTurn = (item.rotationDegrees % 180) != 0
                Image(
                    bitmap = thumb!!,
                    contentDescription = if (showDocTag) {
                        strings.v140.pdfDocPageTag(item.sourceDocIndex + 1, item.originalPageIndex + 1)
                    } else {
                        "P${item.originalPageIndex + 1}"
                    },
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(4.dp)
                        .graphicsLayer {
                            rotationZ = item.rotationDegrees.toFloat()
                            if (isQuarterTurn) {
                                scaleX = 0.76f
                                scaleY = 0.76f
                            }
                        }
                )
            } else {
                Icon(
                    imageVector = OmniUiIcons.PictureAsPdf,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                    modifier = Modifier.size(28.dp)
                )
            }

            // Top-left page order badge
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(6.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.88f))
                    .border(0.5.dp, omniColors.hairlineDivider, CircleShape)
                    .padding(horizontal = 7.dp, vertical = 2.dp)
            ) {
                val baseLabel = when {
                    item.isBlank -> "#$displayOrderOneBased · ${strings.v140.pdfBlankPageLabel}"
                    showDocTag -> "#$displayOrderOneBased · D${item.sourceDocIndex + 1}·P${item.originalPageIndex + 1}"
                    else -> "#$displayOrderOneBased · P${item.originalPageIndex + 1}"
                }
                val badgeLabel = if (item.rotationDegrees != 0) {
                    "$baseLabel · ${item.rotationDegrees}°"
                } else {
                    baseLabel
                }
                Text(
                    text = badgeLabel,
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                    fontWeight = FontWeight.SemiBold,
                    color = accent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        // Compact 4-action icon bar: Move Prev | Rotate 90° | Move Next | Delete
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            PageMiniActionIcon(
                icon = OmniBrandIcons.NavBackArrow,
                contentDescription = strings.track1.pdfOrganizeMovePrevDesc,
                enabled = canMovePrev,
                tint = MaterialTheme.colorScheme.onSurface,
                onClick = onMovePrev,
                modifier = Modifier.weight(1f)
            )
            PageMiniActionIcon(
                icon = OmniUiIcons.RotateRight,
                contentDescription = strings.track1.pdfOrganizeRotateDesc,
                enabled = true,
                tint = accent,
                onClick = onRotate,
                modifier = Modifier.weight(1f)
            )
            PageMiniActionIcon(
                icon = OmniBrandIcons.ActionArrowForward,
                contentDescription = strings.track1.pdfOrganizeMoveNextDesc,
                enabled = canMoveNext,
                tint = MaterialTheme.colorScheme.onSurface,
                onClick = onMoveNext,
                modifier = Modifier.weight(1f)
            )
            PageMiniActionIcon(
                icon = OmniBrandIcons.ActionClose,
                contentDescription = strings.track1.pdfOrganizeDeleteDesc,
                enabled = canDelete,
                tint = LocalOmniColors.current.dangerInk,
                onClick = onDelete,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun PageMiniActionIcon(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    enabled: Boolean,
    tint: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val omniColors = LocalOmniColors.current
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clickable(
                enabled = enabled,
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(30.dp)
                .clip(CircleShape)
                .background(
                    if (enabled) omniColors.cardBackground.copy(alpha = 0.85f)
                    else Color.Transparent
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = if (enabled) tint else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.28f),
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

/**
 * Offline PDF AES-128 Encrypt / Unlock panel.
 */
@Composable
fun PdfProtectOptionsPanel(
    unlockMode: Boolean,
    password: String,
    onSelectUnlockMode: (Boolean) -> Unit,
    onChangePassword: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    var showPassword by remember { mutableStateOf(false) }
    val fieldShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, ratio = 0.62f, minDp = 8f, maxDp = 18f))
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = strings.track1.pdfProtectModeLabel,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        LiquidGlassCapsuleSelector(
            options = listOf(false, true),
            selected = unlockMode,
            labelProvider = { unlock ->
                if (unlock) strings.track1.pdfProtectModeUnlock
                else strings.track1.pdfProtectModeEncrypt
            },
            onSelect = onSelectUnlockMode
        )
        val focusManager = LocalFocusManager.current
        OutlinedTextField(
            value = password,
            onValueChange = onChangePassword,
            singleLine = true,
            visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Password,
                imeAction = ImeAction.Done
            ),
            keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
            label = { Text(strings.track1.pdfProtectPasswordLabel) },
            placeholder = {
                Text(
                    if (unlockMode) strings.track1.pdfProtectUnlockHint
                    else strings.track1.pdfProtectEncryptHint
                )
            },
            trailingIcon = {
                val appLanguage = remember(strings) { resolveInspectionAppLanguage(strings) }
                IconButton(onClick = { showPassword = !showPassword }) {
                    Icon(
                        imageVector = if (showPassword) OmniUiIcons.VisibilityOff else OmniUiIcons.Visibility,
                        contentDescription = resolvePasswordToggleDesc(appLanguage, showPassword),
                        modifier = Modifier.size(20.dp)
                    )
                }
            },
            shape = fieldShape,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

/**
 * PDF diagonal tiled / centered watermark configurator (equal-width Squircle option tiles + live preview).
 */
@Composable
fun PdfWatermarkOptionsPanel(
    options: PdfWatermarkOptions,
    onUpdate: ((PdfWatermarkOptions) -> PdfWatermarkOptions) -> Unit,
    showColorPicker: Boolean = false,
    modifier: Modifier = Modifier
) {
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    val haptic = LocalHapticFeedback.current
    val fieldShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, ratio = 0.62f, minDp = 8f, maxDp = 18f))
    }
    val tileShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, ratio = 0.56f, minDp = 8f, maxDp = 16f))
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        val focusManager = LocalFocusManager.current
        OutlinedTextField(
            value = options.text,
            onValueChange = { next -> onUpdate { it.copy(text = next.take(48)) } },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
            label = { Text(strings.track1.pdfWatermarkTextLabel) },
            placeholder = { Text(strings.track1.pdfWatermarkDefaultText) },
            shape = fieldShape,
            modifier = Modifier.fillMaxWidth()
        )

        // Live drafts for 120Hz zero-lag preview updates across Opacity, Angle, and Font Size
        var opacityDraft by remember { mutableFloatStateOf(options.opacity.coerceIn(0.05f, 0.80f)) }
        LaunchedEffect(options.opacity) {
            val clamped = options.opacity.coerceIn(0.05f, 0.80f)
            if (abs(opacityDraft - clamped) > 0.015f) opacityDraft = clamped
        }
        var angleDraft by remember { mutableFloatStateOf(options.angleDegrees.coerceIn(-60f, 60f)) }
        LaunchedEffect(options.angleDegrees) {
            val clamped = options.angleDegrees.coerceIn(-60f, 60f)
            if (abs(angleDraft - clamped) > 0.6f) angleDraft = clamped
        }
        var fontSizeDraft by remember { mutableFloatStateOf(options.fontSizeSp.coerceIn(12f, 56f)) }
        LaunchedEffect(options.fontSizeSp) {
            val clamped = options.fontSizeSp.coerceIn(12f, 56f)
            if (abs(fontSizeDraft - clamped) > 0.6f) fontSizeDraft = clamped
        }

        // Simulated mini-document / photo-canvas live preview card (real-time opacity, angle, font size, and ink color!)
        val previewText = options.text.ifBlank { strings.track1.pdfWatermarkDefaultText }
        val inkRgb = options.colorArgb and 0xFFFFFFL
        val isWhiteInk = showColorPicker && inkRgb == 0xFFFFFFL
        val isLightPreviewCanvas = showColorPicker && !isWhiteInk
        val previewBg = when {
            showColorPicker && isWhiteInk -> Color(0xFF3A414C)
            showColorPicker && inkRgb == 0x6B7280L -> Color(0xFFEFF1F5)
            showColorPicker -> Color(0xFFE6E9EE)
            omniColors.isDuotoneTheme -> omniColors.secondaryCardBackground
            omniColors.isDark -> omniColors.secondaryCardBackground
            else -> Color(0xFFFAFBFD)
        }
        val previewInkBase = when {
            showColorPicker -> Color(0xFF000000L or inkRgb)
            omniColors.isDuotoneTheme -> MaterialTheme.colorScheme.onSurface
            else -> MaterialTheme.colorScheme.onSurface
        }
        val mockLineColor = when {
            showColorPicker && isWhiteInk -> Color.White.copy(alpha = 0.14f)
            isLightPreviewCanvas -> Color(0xFF1F2937).copy(alpha = 0.085f)
            else -> MaterialTheme.colorScheme.onSurface.copy(alpha = if (omniColors.isDark) 0.075f else 0.065f)
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(98.dp)
                .clip(tileShape)
                .background(previewBg)
                .border(0.67.dp, omniColors.hairlineDivider, tileShape)
                .clipToBounds(),
            contentAlignment = Alignment.Center
        ) {
            // Subtle simulated document text lines behind the watermark to judge legibility
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                listOf(0.86f, 0.96f, 0.72f, 0.90f, 0.56f).forEach { frac ->
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(frac)
                            .height(5.dp)
                            .clip(CircleShape)
                            .background(mockLineColor)
                    )
                }
            }
            if (options.tiled) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    repeat(3) {
                        Text(
                            text = previewText,
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontSize = (fontSizeDraft * 0.44f).coerceIn(9f, 22f).sp
                            ),
                            fontWeight = FontWeight.Bold,
                            color = previewInkBase.copy(alpha = opacityDraft.coerceIn(0.05f, 0.80f)),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.graphicsLayer { rotationZ = angleDraft }
                        )
                    }
                }
            } else {
                Text(
                    text = previewText,
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontSize = (fontSizeDraft * 0.62f).coerceIn(11f, 30f).sp
                    ),
                    fontWeight = FontWeight.Bold,
                    color = previewInkBase.copy(alpha = opacityDraft.coerceIn(0.05f, 0.80f)),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.graphicsLayer { rotationZ = angleDraft }
                )
            }
        }

        Text(
            text = strings.track1.pdfWatermarkLayoutLabel,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        LiquidGlassCapsuleSelector(
            options = listOf(true, false),
            selected = options.tiled,
            labelProvider = { tiled ->
                if (tiled) strings.track1.pdfWatermarkTiled else strings.track1.pdfWatermarkSingle
            },
            onSelect = { tiled -> onUpdate { it.copy(tiled = tiled) } }
        )

        if (showColorPicker) {
            Text(
                text = strings.mediaExtras.watermarkColorLabel,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            val colorOptions = remember(strings) {
                listOf(
                    0xFF1F2937L to strings.mediaExtras.watermarkColorDark,
                    0xFFFFFFFFL to strings.mediaExtras.watermarkColorWhite,
                    0xFF6B7280L to strings.mediaExtras.watermarkColorGray
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                colorOptions.forEach { (argb, label) ->
                    val isSelected = (options.colorArgb and 0xFFFFFFL) == (argb and 0xFFFFFFL)
                    OmniSelectableTile(
                        title = label,
                        selected = isSelected,
                        onClick = { onUpdate { it.copy(colorArgb = argb) } },
                        compact = true,
                        minHeight = 48.dp,
                        titleFontSizeSp = 12.5f,
                        horizontalPaddingOverride = 6.dp,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // 1. Continuous Opacity Slider (5%..80%) with magnetic detents at 15% / 22% / 35% / 50%
        val opacitySnaps = remember { listOf(0.15f, 0.22f, 0.35f, 0.50f) }
        val displayOpacityPct = (opacityDraft * 100f).roundToInt().coerceIn(5, 80)
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = strings.track1.pdfWatermarkOpacityLabel,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                SliderValueReadout(
                    text = "$displayOpacityPct%",
                    isModified = displayOpacityPct != 22,
                    isSnapped = isValueAtDetent(opacityDraft, opacitySnaps, epsilon = 0.008f),
                    onResetToDefault = {
                        opacityDraft = 0.22f
                        onUpdate { it.copy(opacity = 0.22f) }
                    }
                )
            }
            OmniSlider(
                value = opacityDraft,
                onValueChange = { raw ->
                    val next = (raw * 100f).roundToInt().coerceIn(5, 80) / 100f
                    opacityDraft = next
                },
                onValueChangeFinished = {
                    val committed = (opacityDraft * 100f).roundToInt().coerceIn(5, 80) / 100f
                    onUpdate { it.copy(opacity = committed) }
                },
                valueRange = 0.05f..0.80f,
                snapPoints = opacitySnaps,
                strongSnapPoints = remember { listOf(0.22f) },
                snapRadius = 0.02f
            )
        }

        // 2. Continuous Center-Zero Bidirectional Angle Slider (-60°..+60°) with crisp magnetic detents
        val angleSnaps = remember { listOf(-45f, -30f, 0f, 30f, 45f) }
        val displayAngleDeg = angleDraft.roundToInt().coerceIn(-60, 60)
        val angleLabelText = if (displayAngleDeg > 0) "+${displayAngleDeg}°" else "${displayAngleDeg}°"
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = strings.track1.pdfWatermarkAngleLabel,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                SliderValueReadout(
                    text = angleLabelText,
                    isModified = displayAngleDeg != -30,
                    isSnapped = isValueAtDetent(displayAngleDeg.toFloat(), angleSnaps, epsilon = 0.2f),
                    onResetToDefault = {
                        angleDraft = -30f
                        onUpdate { it.copy(angleDegrees = -30f) }
                    }
                )
            }
            OmniSlider(
                value = angleDraft,
                onValueChange = { raw ->
                    angleDraft = raw.roundToInt().coerceIn(-60, 60).toFloat()
                },
                onValueChangeFinished = {
                    val committed = angleDraft.roundToInt().coerceIn(-60, 60).toFloat()
                    onUpdate { it.copy(angleDegrees = committed) }
                },
                valueRange = -60f..60f,
                snapPoints = angleSnaps,
                strongSnapPoints = remember { listOf(0f) },
                snapRadius = 2.8f,
                centerOrigin = 0f
            )
        }

        // 3. Continuous Font Size Slider (12..56 pt) with magnetic detents at 18 / 26 / 38 pt
        val fontSizeSnaps = remember { listOf(18f, 26f, 38f) }
        val displayFontPt = fontSizeDraft.roundToInt().coerceIn(12, 56)
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = strings.track1.pdfWatermarkSizeLabel,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                SliderValueReadout(
                    text = "$displayFontPt pt",
                    isModified = displayFontPt != 26,
                    isSnapped = isValueAtDetent(displayFontPt.toFloat(), fontSizeSnaps, epsilon = 0.2f),
                    onResetToDefault = {
                        fontSizeDraft = 26f
                        onUpdate { it.copy(fontSizeSp = 26f) }
                    }
                )
            }
            OmniSlider(
                value = fontSizeDraft,
                onValueChange = { raw ->
                    fontSizeDraft = raw.roundToInt().coerceIn(12, 56).toFloat()
                },
                onValueChangeFinished = {
                    val committed = fontSizeDraft.roundToInt().coerceIn(12, 56).toFloat()
                    onUpdate { it.copy(fontSizeSp = committed) }
                },
                valueRange = 12f..56f,
                snapPoints = fontSizeSnaps,
                strongSnapPoints = remember { listOf(26f) },
                snapRadius = 1.6f
            )
        }
    }
}

/**
 * Audio & Video time-range trim configurator (dual-thumb RangeSlider + editable MM:SS.s fields + Fast/Accurate mode).
 */
@Composable
fun MediaTrimOptionsPanel(
    durationMs: Long,
    startMs: Long,
    endMs: Long,
    accurateMode: Boolean,
    onChangeRange: (Long, Long) -> Unit,
    onSelectAccurate: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    val accent = omniColors.accentInk
    val fieldShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, ratio = 0.62f, minDp = 8f, maxDp = 18f))
    }

    val hasKnownDuration = durationMs > 0L
    val safeDuration = if (hasKnownDuration) durationMs.coerceAtLeast(1000L) else max(endMs, 60_000L)
    val safeStart = startMs.coerceIn(0L, (safeDuration - 100L).coerceAtLeast(0L))
    val safeEnd = (if (endMs > safeStart) endMs else safeDuration).coerceIn(safeStart + 100L, safeDuration)
    val clipDuration = (safeEnd - safeStart).coerceAtLeast(100L)

    var startDraft by remember(durationMs) { mutableStateOf(VideoToolbox.formatDurationMs(safeStart)) }
    var endDraft by remember(durationMs) { mutableStateOf(VideoToolbox.formatDurationMs(safeEnd)) }

    LaunchedEffect(safeStart) {
        val parsed = VideoToolbox.parseTimestampToMs(startDraft)
        if (parsed == null || abs(parsed - safeStart) >= 120L) {
            startDraft = VideoToolbox.formatDurationMs(safeStart)
        }
    }
    LaunchedEffect(safeEnd) {
        val parsed = VideoToolbox.parseTimestampToMs(endDraft)
        if (parsed == null || abs(parsed - safeEnd) >= 120L) {
            endDraft = VideoToolbox.formatDurationMs(safeEnd)
        }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (hasKnownDuration) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = strings.track1.mediaTrimDurationBadge(VideoToolbox.formatDurationMs(durationMs)),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false
                )
                Spacer(modifier = Modifier.weight(1f))
                Text(
                    text = strings.track1.mediaTrimRangeBadge(
                        VideoToolbox.formatDurationMs(safeStart),
                        VideoToolbox.formatDurationMs(safeEnd),
                        VideoToolbox.formatDurationMs(clipDuration)
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = accent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            OmniRangeSlider(
                value = safeStart.toFloat()..safeEnd.toFloat(),
                onValueChange = { range ->
                    val s = range.start.toLong().coerceIn(0L, safeDuration - 100L)
                    val e = range.endInclusive.toLong().coerceIn(s + 100L, safeDuration)
                    onChangeRange(s, e)
                },
                valueRange = 0f..safeDuration.toFloat(),
                minGap = 100f,
                tickInterval = 1000f,
                modifier = Modifier.fillMaxWidth()
            )
        }

        val focusManager = LocalFocusManager.current
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedTextField(
                value = startDraft,
                onValueChange = { raw ->
                    startDraft = raw.take(12)
                    VideoToolbox.parseTimestampToMs(raw)?.let { parsed ->
                        if (parsed < safeEnd - 100L) {
                            onChangeRange(parsed, safeEnd)
                        }
                    }
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                label = { Text(strings.track1.mediaTrimStartLabel) },
                placeholder = { Text("00:00.0") },
                shape = fieldShape,
                modifier = Modifier.weight(1f)
            )
            OutlinedTextField(
                value = endDraft,
                onValueChange = { raw ->
                    endDraft = raw.take(12)
                    VideoToolbox.parseTimestampToMs(raw)?.let { parsed ->
                        if (parsed > safeStart + 100L) {
                            onChangeRange(safeStart, parsed)
                        }
                    }
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                label = { Text(strings.track1.mediaTrimEndLabel) },
                placeholder = { Text("00:10.0") },
                shape = fieldShape,
                modifier = Modifier.weight(1f)
            )
        }

        Text(
            text = strings.track1.mediaTrimModeLabel,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        LiquidGlassCapsuleSelector(
            options = listOf(false, true),
            selected = accurateMode,
            labelProvider = { accurate ->
                if (accurate) strings.track1.mediaTrimModeAccurate else strings.track1.mediaTrimModeFast
            },
            onSelect = onSelectAccurate
        )
    }
}

/**
 * Animated GIF / APNG / Animated WebP export fine-tuning panel (magnetic detent FPS + Max Width sliders).
 */
@Composable
fun AnimatedExportOptionsPanel(
    fps: Int,
    maxWidth: Int,
    onChangeFps: (Int) -> Unit,
    onChangeMaxWidth: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalOmniStrings.current
    var fpsDraft by remember { mutableFloatStateOf(fps.coerceIn(5, 24).toFloat()) }
    LaunchedEffect(fps) {
        val clamped = fps.coerceIn(5, 24).toFloat()
        if (abs(fpsDraft - clamped) > 0.5f) fpsDraft = clamped
    }
    var widthDraft by remember { mutableFloatStateOf(maxWidth.coerceIn(240, 1080).toFloat()) }
    LaunchedEffect(maxWidth) {
        val clamped = maxWidth.coerceIn(240, 1080).toFloat()
        if (abs(widthDraft - clamped) > 5f) widthDraft = clamped
    }

    val fpsSnaps = remember { listOf(8f, 12f, 15f, 24f) }
    val widthSnaps = remember { listOf(360f, 480f, 720f) }
    val displayFps = fpsDraft.roundToInt().coerceIn(5, 24)
    val displayWidth = ((widthDraft / 20f).roundToInt() * 20).coerceIn(240, 1080)

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = strings.mediaExtras.animatedFpsLabel,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                SliderValueReadout(
                    text = "$displayFps fps",
                    isModified = displayFps != 12,
                    isSnapped = isValueAtDetent(displayFps.toFloat(), fpsSnaps, epsilon = 0.2f),
                    onResetToDefault = {
                        fpsDraft = 12f
                        onChangeFps(12)
                    }
                )
            }
            OmniSlider(
                value = fpsDraft,
                onValueChange = { raw ->
                    fpsDraft = raw.roundToInt().coerceIn(5, 24).toFloat()
                },
                onValueChangeFinished = {
                    onChangeFps(fpsDraft.roundToInt().coerceIn(5, 24))
                },
                valueRange = 5f..24f,
                snapPoints = fpsSnaps,
                strongSnapPoints = remember { listOf(12f) },
                snapRadius = 0.8f
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = strings.mediaExtras.animatedWidthLabel,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                SliderValueReadout(
                    text = "$displayWidth px",
                    isModified = displayWidth != 480,
                    isSnapped = isValueAtDetent(displayWidth.toFloat(), widthSnaps, epsilon = 5f),
                    onResetToDefault = {
                        widthDraft = 480f
                        onChangeMaxWidth(480)
                    }
                )
            }
            OmniSlider(
                value = widthDraft,
                onValueChange = { raw ->
                    val stepped = ((raw / 20f).roundToInt() * 20).coerceIn(240, 1080)
                    widthDraft = stepped.toFloat()
                },
                onValueChangeFinished = {
                    val committed = ((widthDraft / 20f).roundToInt() * 20).coerceIn(240, 1080)
                    onChangeMaxWidth(committed)
                },
                valueRange = 240f..1080f,
                snapPoints = widthSnaps,
                strongSnapPoints = remember { listOf(480f) },
                snapRadius = 28f
            )
        }
    }
}

/**
 * Bidirectional center-zero Playback Speed (0.5x..2.0x) and Volume Gain (0%..200%) panel
 * for Audio, Video, Extract Audio, and Media Trim workspaces.
 */
@Composable
fun MediaSpeedVolumePanel(
    speed: Float,
    volumePercent: Int,
    onChangeSpeed: (Float) -> Unit,
    onChangeVolume: (Int) -> Unit,
    showAudioEnhancements: Boolean = false,
    showAudioDenoise: Boolean = showAudioEnhancements,
    fadeInSec: Float = 0f,
    fadeOutSec: Float = 0f,
    normalizeLoudness: Boolean = false,
    audioDenoise: Boolean = false,
    onChangeFadeIn: (Float) -> Unit = {},
    onChangeFadeOut: (Float) -> Unit = {},
    onToggleNormalizeLoudness: (Boolean) -> Unit = {},
    onToggleAudioDenoise: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    var speedDraft by remember { mutableFloatStateOf(speed.coerceIn(0.5f, 2.0f)) }
    LaunchedEffect(speed) {
        val clamped = speed.coerceIn(0.5f, 2.0f)
        if (abs(speedDraft - clamped) > 0.02f) speedDraft = clamped
    }
    var volumeDraft by remember { mutableFloatStateOf(volumePercent.coerceIn(0, 200).toFloat()) }
    LaunchedEffect(volumePercent) {
        val clamped = volumePercent.coerceIn(0, 200).toFloat()
        if (abs(volumeDraft - clamped) > 1.5f) volumeDraft = clamped
    }

    val speedSnaps = remember { listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f) }
    val volumeSnaps = remember { listOf(0f, 50f, 100f, 150f, 200f) }
    val displaySpeed = ((speedDraft * 20f).roundToInt() / 20f).coerceIn(0.5f, 2.0f)
    val speedLabel = if (abs((displaySpeed * 10f) - (displaySpeed * 10f).roundToInt()) < 0.05f) {
        String.format(java.util.Locale.US, "%.1f×", displaySpeed)
    } else {
        String.format(java.util.Locale.US, "%.2f×", displaySpeed)
    }
    val displayVol = ((volumeDraft / 5f).roundToInt() * 5).coerceIn(0, 200)

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = strings.mediaExtras.mediaSpeedLabel,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                SliderValueReadout(
                    text = speedLabel,
                    isModified = abs(displaySpeed - 1.0f) >= 0.02f,
                    isSnapped = isValueAtDetent(displaySpeed, speedSnaps, epsilon = 0.015f),
                    onResetToDefault = {
                        speedDraft = 1.0f
                        onChangeSpeed(1.0f)
                    }
                )
            }
            OmniSlider(
                value = speedDraft,
                onValueChange = { raw ->
                    speedDraft = ((raw * 20f).roundToInt() / 20f).coerceIn(0.5f, 2.0f)
                },
                onValueChangeFinished = {
                    val committed = ((speedDraft * 20f).roundToInt() / 20f).coerceIn(0.5f, 2.0f)
                    onChangeSpeed(committed)
                },
                valueRange = 0.5f..2.0f,
                centerOrigin = 1.0f,
                snapPoints = speedSnaps,
                strongSnapPoints = remember { listOf(1.0f) },
                snapRadius = 0.055f
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = strings.mediaExtras.mediaVolumeLabel,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                SliderValueReadout(
                    text = "$displayVol%",
                    isModified = displayVol != 100,
                    isSnapped = isValueAtDetent(displayVol.toFloat(), volumeSnaps, epsilon = 2f),
                    onResetToDefault = {
                        volumeDraft = 100f
                        onChangeVolume(100)
                    }
                )
            }
            OmniSlider(
                value = volumeDraft,
                onValueChange = { raw ->
                    volumeDraft = ((raw / 5f).roundToInt() * 5).coerceIn(0, 200).toFloat()
                },
                onValueChangeFinished = {
                    val committed = ((volumeDraft / 5f).roundToInt() * 5).coerceIn(0, 200)
                    onChangeVolume(committed)
                },
                valueRange = 0f..200f,
                centerOrigin = 100f,
                snapPoints = volumeSnaps,
                strongSnapPoints = remember { listOf(100f) },
                snapRadius = 6.5f
            )
        }

        if (showAudioDenoise) {
            HorizontalDivider(thickness = 0.5.dp, color = omniColors.hairlineDivider)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 12.dp)
                ) {
                    Text(
                        text = strings.v110.audioDenoiseTitle,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = strings.v110.audioDenoiseDesc,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                LiquidGlassSwitch(
                    checked = audioDenoise,
                    onCheckedChange = onToggleAudioDenoise
                )
            }
        }

        if (showAudioEnhancements) {
            if (!showAudioDenoise) {
                HorizontalDivider(thickness = 0.5.dp, color = omniColors.hairlineDivider)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 12.dp)
                ) {
                    Text(
                        text = strings.mediaExtras.audioLoudnormTitle,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = strings.mediaExtras.audioLoudnormDesc,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                LiquidGlassSwitch(
                    checked = normalizeLoudness,
                    onCheckedChange = onToggleNormalizeLoudness
                )
            }

            val fadeSnaps = remember { listOf(0f, 1f, 2f, 3f, 5f) }
            var fadeInDraft by remember { mutableFloatStateOf(fadeInSec.coerceIn(0f, 5f)) }
            LaunchedEffect(fadeInSec) {
                val c = fadeInSec.coerceIn(0f, 5f)
                if (abs(fadeInDraft - c) > 0.1f) fadeInDraft = c
            }
            val displayFadeIn = ((fadeInDraft * 2f).roundToInt() / 2f).coerceIn(0f, 5f)
            val fadeInLabel = String.format(java.util.Locale.US, "%.1fs", displayFadeIn)

            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = strings.mediaExtras.audioFadeInLabel,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    SliderValueReadout(
                        text = fadeInLabel,
                        isModified = displayFadeIn >= 0.05f,
                        isSnapped = isValueAtDetent(displayFadeIn, fadeSnaps, epsilon = 0.08f),
                        onResetToDefault = {
                            fadeInDraft = 0f
                            onChangeFadeIn(0f)
                        }
                    )
                }
                OmniSlider(
                    value = fadeInDraft,
                    onValueChange = { raw -> fadeInDraft = ((raw * 2f).roundToInt() / 2f).coerceIn(0f, 5f) },
                    onValueChangeFinished = {
                        onChangeFadeIn(((fadeInDraft * 2f).roundToInt() / 2f).coerceIn(0f, 5f))
                    },
                    valueRange = 0f..5f,
                    snapPoints = fadeSnaps,
                    strongSnapPoints = remember { listOf(0f) },
                    snapRadius = 0.22f
                )
            }

            var fadeOutDraft by remember { mutableFloatStateOf(fadeOutSec.coerceIn(0f, 5f)) }
            LaunchedEffect(fadeOutSec) {
                val c = fadeOutSec.coerceIn(0f, 5f)
                if (abs(fadeOutDraft - c) > 0.1f) fadeOutDraft = c
            }
            val displayFadeOut = ((fadeOutDraft * 2f).roundToInt() / 2f).coerceIn(0f, 5f)
            val fadeOutLabel = String.format(java.util.Locale.US, "%.1fs", displayFadeOut)

            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = strings.mediaExtras.audioFadeOutLabel,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    SliderValueReadout(
                        text = fadeOutLabel,
                        isModified = displayFadeOut >= 0.05f,
                        isSnapped = isValueAtDetent(displayFadeOut, fadeSnaps, epsilon = 0.08f),
                        onResetToDefault = {
                            fadeOutDraft = 0f
                            onChangeFadeOut(0f)
                        }
                    )
                }
                OmniSlider(
                    value = fadeOutDraft,
                    onValueChange = { raw -> fadeOutDraft = ((raw * 2f).roundToInt() / 2f).coerceIn(0f, 5f) },
                    onValueChangeFinished = {
                        onChangeFadeOut(((fadeOutDraft * 2f).roundToInt() / 2f).coerceIn(0f, 5f))
                    },
                    valueRange = 0f..5f,
                    snapPoints = fadeSnaps,
                    strongSnapPoints = remember { listOf(0f) },
                    snapRadius = 0.22f
                )
            }
        }
    }
}

/**
 * Resolves the simulated P1/P2 page-number preview labels matching `PdfToolbox.addPageNumbers`:
 * when [skipFirstPage] is enabled, P1 is an unnumbered cover (`null`) and P2 starts at `1 / (N - 1)`.
 */
internal fun resolvePdfPageNumberPreviewLabels(
    format: com.omniformat.app.domain.model.PdfPageNumberFormat,
    skipFirstPage: Boolean,
    sampleTotalPages: Int = 12
): Pair<String?, String> {
    return if (skipFirstPage) {
        null to com.omniformat.app.data.engine.PdfToolbox.formatPageNumberLabel(
            1,
            (sampleTotalPages - 1).coerceAtLeast(1),
            format
        )
    } else {
        com.omniformat.app.data.engine.PdfToolbox.formatPageNumberLabel(1, sampleTotalPages, format) to
            com.omniformat.app.data.engine.PdfToolbox.formatPageNumberLabel(2, sampleTotalPages, format)
    }
}

@Composable
private fun PdfPageNumberMiniSheet(
    pageTag: String,
    label: String?,
    isCover: Boolean,
    alignment: Alignment,
    labelFontSizeSp: Float,
    marginHorizontalDp: androidx.compose.ui.unit.Dp,
    marginVerticalDp: androidx.compose.ui.unit.Dp,
    sheetShape: androidx.compose.ui.graphics.Shape,
    sheetBg: Color,
    accent: Color,
    mockLineColor: Color,
    hairlineColor: Color
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Box(
            modifier = Modifier
                .width(88.dp)
                .height(124.dp)
                .clip(sheetShape)
                .background(sheetBg)
                .border(0.7.dp, hairlineColor, sheetShape)
        ) {
            if (isCover) {
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.56f)
                            .height(5.dp)
                            .clip(CircleShape)
                            .background(accent.copy(alpha = 0.28f))
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.84f)
                            .height(4.5.dp)
                            .clip(CircleShape)
                            .background(mockLineColor)
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.62f)
                            .height(3.5.dp)
                            .clip(CircleShape)
                            .background(mockLineColor)
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.36f)
                            .height(2.5.dp)
                            .clip(CircleShape)
                            .background(mockLineColor)
                    )
                }
            } else {
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 22.dp),
                    verticalArrangement = Arrangement.spacedBy(5.5.dp)
                ) {
                    listOf(0.84f, 0.94f, 0.76f, 0.90f, 0.62f).forEach { frac ->
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(frac)
                                .height(3.5.dp)
                                .clip(CircleShape)
                                .background(mockLineColor)
                        )
                    }
                }
            }
            if (label != null) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = labelFontSizeSp.sp,
                        fontFeatureSettings = "tnum"
                    ),
                    fontWeight = FontWeight.SemiBold,
                    color = accent,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier
                        .align(alignment)
                        .padding(horizontal = marginHorizontalDp, vertical = marginVerticalDp)
                )
            }
        }
        Text(
            text = pageTag,
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 10.sp,
                fontFeatureSettings = "tnum"
            ),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false
        )
    }
}

/**
 * 3A PDF Batch Page Numbering configurator with live dual-sheet A4 portrait preview, 3 styles,
 * 3 positions, cover-page skip toggle, and magnetic font size & margin sliders.
 */
@Composable
fun PdfPageNumberOptionsPanel(
    format: com.omniformat.app.domain.model.PdfPageNumberFormat,
    position: com.omniformat.app.domain.model.PdfPageNumberPosition,
    fontSizePt: Float,
    marginPt: Float,
    skipFirstPage: Boolean,
    onSelectFormat: (com.omniformat.app.domain.model.PdfPageNumberFormat) -> Unit,
    onSelectPosition: (com.omniformat.app.domain.model.PdfPageNumberPosition) -> Unit,
    onChangeFontSize: (Float) -> Unit,
    onChangeMarginPt: (Float) -> Unit,
    onToggleSkipFirst: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    val accent = omniColors.accentInk
    val tileShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, ratio = 0.56f, minDp = 8f, maxDp = 16f))
    }

    var fontDraft by remember { mutableFloatStateOf(fontSizePt.coerceIn(8f, 20f)) }
    LaunchedEffect(fontSizePt) {
        val c = fontSizePt.coerceIn(8f, 20f)
        if (abs(fontDraft - c) > 0.4f) fontDraft = c
    }
    var marginDraft by remember { mutableFloatStateOf(marginPt.coerceIn(12f, 48f)) }
    LaunchedEffect(marginPt) {
        val c = marginPt.coerceIn(12f, 48f)
        if (abs(marginDraft - c) > 0.8f) marginDraft = c
    }
    val (sheet1Label, sheet2Label) = remember(format, skipFirstPage) {
        resolvePdfPageNumberPreviewLabels(format = format, skipFirstPage = skipFirstPage)
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Live dual-sheet portrait A4 preview showing cover skipping, position, margin, and font scale
        val sheetShape = remember(omniColors.cardCornerRadiusDp) {
            squircleShape(resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, ratio = 0.36f, minDp = 6f, maxDp = 10f))
        }
        val sheetBg = when {
            omniColors.isDuotoneTheme -> omniColors.cardBackground
            omniColors.isDark -> omniColors.cardBackground
            else -> Color.White
        }
        val mockLineColor = MaterialTheme.colorScheme.onSurface.copy(alpha = if (omniColors.isDark) 0.11f else 0.085f)
        val labelFontSizeSp = (fontDraft * 0.65f).coerceIn(6f, 12.5f)
        val previewMarginH = (marginDraft * 0.25f).coerceIn(4f, 12f).dp
        val previewMarginV = (marginDraft * 0.22f).coerceIn(3.5f, 11f).dp
        val alignment = when (position) {
            com.omniformat.app.domain.model.PdfPageNumberPosition.BOTTOM_CENTER -> Alignment.BottomCenter
            com.omniformat.app.domain.model.PdfPageNumberPosition.BOTTOM_RIGHT -> Alignment.BottomEnd
            com.omniformat.app.domain.model.PdfPageNumberPosition.TOP_RIGHT -> Alignment.TopEnd
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(tileShape)
                .background(omniColors.insetBackground)
                .border(0.67.dp, omniColors.hairlineDivider, tileShape)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            contentAlignment = Alignment.Center
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(18.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PdfPageNumberMiniSheet(
                    pageTag = "P1",
                    label = sheet1Label,
                    isCover = skipFirstPage,
                    alignment = alignment,
                    labelFontSizeSp = labelFontSizeSp,
                    marginHorizontalDp = previewMarginH,
                    marginVerticalDp = previewMarginV,
                    sheetShape = sheetShape,
                    sheetBg = sheetBg,
                    accent = accent,
                    mockLineColor = mockLineColor,
                    hairlineColor = omniColors.hairlineDivider
                )
                PdfPageNumberMiniSheet(
                    pageTag = "P2",
                    label = sheet2Label,
                    isCover = false,
                    alignment = alignment,
                    labelFontSizeSp = labelFontSizeSp,
                    marginHorizontalDp = previewMarginH,
                    marginVerticalDp = previewMarginV,
                    sheetShape = sheetShape,
                    sheetBg = sheetBg,
                    accent = accent,
                    mockLineColor = mockLineColor,
                    hairlineColor = omniColors.hairlineDivider
                )
            }
        }

        Text(
            text = strings.mediaExtras.pdfPageNumStyleLabel,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        val formatOptions = remember(strings) {
            listOf(
                com.omniformat.app.domain.model.PdfPageNumberFormat.PAGE_OF_TOTAL to strings.mediaExtras.pdfPageNumStyleOfTotal,
                com.omniformat.app.domain.model.PdfPageNumberFormat.CJK_PAGE to strings.mediaExtras.pdfPageNumStyleCjk,
                com.omniformat.app.domain.model.PdfPageNumberFormat.PAGE_ONLY to strings.mediaExtras.pdfPageNumStyleNumber
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            formatOptions.forEach { (opt, label) ->
                OmniSelectableTile(
                    title = label,
                    selected = format == opt,
                    onClick = { onSelectFormat(opt) },
                    compact = true,
                    minHeight = 48.dp,
                    titleFontSizeSp = 12.5f,
                    horizontalPaddingOverride = 4.dp,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        Text(
            text = strings.mediaExtras.pdfPageNumPosLabel,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        val posOptions = remember(strings) {
            listOf(
                com.omniformat.app.domain.model.PdfPageNumberPosition.BOTTOM_CENTER to strings.mediaExtras.pdfPageNumPosBottomCenter,
                com.omniformat.app.domain.model.PdfPageNumberPosition.BOTTOM_RIGHT to strings.mediaExtras.pdfPageNumPosBottomRight,
                com.omniformat.app.domain.model.PdfPageNumberPosition.TOP_RIGHT to strings.mediaExtras.pdfPageNumPosTopRight
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            posOptions.forEach { (opt, label) ->
                OmniSelectableTile(
                    title = label,
                    selected = position == opt,
                    onClick = { onSelectPosition(opt) },
                    compact = true,
                    minHeight = 48.dp,
                    titleFontSizeSp = if (label.length >= 6) 11.5f else 12.5f,
                    horizontalPaddingOverride = 4.dp,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 12.dp)
            ) {
                Text(
                    text = strings.mediaExtras.pdfPageNumSkipFirstTitle,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = strings.mediaExtras.pdfPageNumSkipFirstDesc,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            LiquidGlassSwitch(
                checked = skipFirstPage,
                onCheckedChange = onToggleSkipFirst
            )
        }

        val fontSnaps = remember { listOf(9f, 11f, 14f, 18f) }
        val displayFontPt = fontDraft.roundToInt().coerceIn(8, 20)
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = strings.track1.pdfWatermarkSizeLabel,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                SliderValueReadout(
                    text = "$displayFontPt pt",
                    isModified = displayFontPt != 11,
                    isSnapped = isValueAtDetent(displayFontPt.toFloat(), fontSnaps, epsilon = 0.2f),
                    onResetToDefault = {
                        fontDraft = 11f
                        onChangeFontSize(11f)
                    }
                )
            }
            OmniSlider(
                value = fontDraft,
                onValueChange = { raw -> fontDraft = raw.roundToInt().coerceIn(8, 20).toFloat() },
                onValueChangeFinished = { onChangeFontSize(fontDraft.roundToInt().coerceIn(8, 20).toFloat()) },
                valueRange = 8f..20f,
                snapPoints = fontSnaps,
                strongSnapPoints = remember { listOf(11f) },
                snapRadius = 0.55f
            )
        }

        val marginSnaps = remember { listOf(16f, 24f, 36f) }
        val displayMarginPt = marginDraft.roundToInt().coerceIn(12, 48)
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = strings.mediaExtras.pdfPageNumMarginLabel,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                SliderValueReadout(
                    text = "$displayMarginPt pt",
                    isModified = displayMarginPt != 24,
                    isSnapped = isValueAtDetent(displayMarginPt.toFloat(), marginSnaps, epsilon = 0.5f),
                    onResetToDefault = {
                        marginDraft = 24f
                        onChangeMarginPt(24f)
                    }
                )
            }
            OmniSlider(
                value = marginDraft,
                onValueChange = { raw -> marginDraft = raw.roundToInt().coerceIn(12, 48).toFloat() },
                onValueChangeFinished = { onChangeMarginPt(marginDraft.roundToInt().coerceIn(12, 48).toFloat()) },
                valueRange = 12f..48f,
                snapPoints = marginSnaps,
                strongSnapPoints = remember { listOf(24f) },
                snapRadius = 1.6f
            )
        }
    }
}

/**
 * 3C Image 9/6/3-Grid Splitter configurator with live proportional numbered cell preview.
 */
@Composable
fun ImageGridOptionsPanel(
    mode: com.omniformat.app.domain.model.ImageGridMode,
    onSelectMode: (com.omniformat.app.domain.model.ImageGridMode) -> Unit,
    modifier: Modifier = Modifier
) {
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    val accent = omniColors.accentInk
    val containerShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, ratio = 0.56f, minDp = 8f, maxDp = 16f))
    }
    val cellShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, ratio = 0.30f, minDp = 4f, maxDp = 8f))
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Live proportional square grid preview
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(containerShape)
                .background(omniColors.insetBackground)
                .border(0.67.dp, omniColors.hairlineDivider, containerShape)
                .padding(vertical = 14.dp),
            contentAlignment = Alignment.Center
        ) {
            val cellSize = when (mode) {
                com.omniformat.app.domain.model.ImageGridMode.GRID_3X3 -> 34.dp
                com.omniformat.app.domain.model.ImageGridMode.GRID_3X2 -> 38.dp
                com.omniformat.app.domain.model.ImageGridMode.GRID_3X1 -> 44.dp
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                var idx = 1
                repeat(mode.rows) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        repeat(mode.cols) {
                            val num = idx++
                            Box(
                                modifier = Modifier
                                    .size(cellSize)
                                    .clip(cellShape)
                                    .background(omniColors.cardBackground)
                                    .border(0.8.dp, accent.copy(alpha = 0.55f), cellShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "$num",
                                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                    fontWeight = FontWeight.SemiBold,
                                    color = accent
                                )
                            }
                        }
                    }
                }
            }
        }

        Text(
            text = strings.mediaExtras.imageGridModeLabel,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        val modes = remember(strings) {
            listOf(
                Triple(com.omniformat.app.domain.model.ImageGridMode.GRID_3X3, strings.mediaExtras.imageGrid3x3, strings.mediaExtras.imageGridTilesSub(9)),
                Triple(com.omniformat.app.domain.model.ImageGridMode.GRID_3X2, strings.mediaExtras.imageGrid3x2, strings.mediaExtras.imageGridTilesSub(6)),
                Triple(com.omniformat.app.domain.model.ImageGridMode.GRID_3X1, strings.mediaExtras.imageGrid3x1, strings.mediaExtras.imageGridTilesSub(3))
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            modes.forEach { (opt, title, sub) ->
                OmniSelectableTile(
                    title = title,
                    subtitle = sub,
                    selected = mode == opt,
                    onClick = { onSelectMode(opt) },
                    minHeight = 58.dp,
                    titleFontSizeSp = 13f,
                    horizontalPaddingOverride = 6.dp,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}
