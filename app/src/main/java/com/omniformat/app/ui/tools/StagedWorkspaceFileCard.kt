package com.omniformat.app.ui.tools

import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.ImportedFileItem
import com.omniformat.app.ui.components.AsymmetricSquircleShape
import com.omniformat.app.ui.components.OmniBrandIcons
import com.omniformat.app.ui.components.OmniCard
import com.omniformat.app.ui.components.OmniUiIcons
import com.omniformat.app.ui.components.omniMinTouchTarget
import com.omniformat.app.ui.components.resolveAdaptiveTileCornerDp
import com.omniformat.app.ui.components.squircleShape
import com.omniformat.app.ui.theme.LocalOmniColors
import com.omniformat.app.ui.theme.LocalOmniStrings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

/**
 * Staged input file row rendered inside [ToolWorkspaceContent], supporting optional
 * cached image thumbnail previews, reordering controls, offline inspection, and removal.
 */
@Composable
internal fun StagedWorkspaceFileCard(
    item: ImportedFileItem,
    index: Int,
    totalCount: Int,
    showImageThumbnail: Boolean,
    supportsReordering: Boolean,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onInspectFile: ((ImportedFileItem) -> Unit)? = null,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier
) {
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    val haptic = LocalHapticFeedback.current
    val primary = MaterialTheme.colorScheme.primary
    val accentInk = omniColors.accentInk
    val cardShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape((omniColors.cardCornerRadiusDp - 2f).coerceAtLeast(14f))
    }

    OmniCard(
        shape = cardShape,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = 12.dp,
                        end = 4.dp,
                        top = 10.dp,
                        bottom = if (supportsReordering) 4.dp else 10.dp
                    ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (showImageThumbnail) {
                    val isPdfItem = item.format == FileFormat.PDF
                    val cachedThumb = remember(item.cachedPath, isPdfItem) {
                        if (isPdfItem) null else item.cachedPath?.let { WorkspaceThumbnailCache.get(it) }
                    }
                    val thumb by produceState<ImageBitmap?>(
                        initialValue = cachedThumb,
                        key1 = item.cachedPath,
                        key2 = isPdfItem
                    ) {
                        if (isPdfItem || value != null) return@produceState
                        val path = item.cachedPath
                        value = if (path != null && !WorkspaceThumbnailCache.isFailed(path)) {
                            decodeThumbnailCached(path, targetSizePx = 160)
                        } else null
                    }
                    val thumbShape = remember(omniColors.cardCornerRadiusDp) {
                        squircleShape(
                            resolveAdaptiveTileCornerDp(
                                omniColors.cardCornerRadiusDp,
                                ratio = 0.56f,
                                minDp = 8f,
                                maxDp = 16f
                            )
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(54.dp)
                            .clip(thumbShape)
                            .background(omniColors.secondaryCardBackground)
                            .border(0.6.dp, omniColors.hairlineDivider, thumbShape),
                        contentAlignment = Alignment.Center
                    ) {
                        val bitmap = thumb
                        if (bitmap != null) {
                            Image(
                                bitmap = bitmap,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Icon(
                                imageVector = if (isPdfItem) OmniBrandIcons.DocumentSheet else OmniBrandIcons.ImageFocus,
                                contentDescription = null,
                                tint = accentInk,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        Surface(
                            color = primary,
                            shape = AsymmetricSquircleShape(bottomEnd = 8.dp),
                            modifier = Modifier.align(Alignment.TopStart)
                        ) {
                            Text(
                                text = "${index + 1}",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                            )
                        }
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .widthIn(min = 44.dp)
                            .heightIn(min = 40.dp)
                            .clip(squircleShape(12f))
                            .background(omniColors.accentContainer)
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = item.format.label.take(5),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = accentInk,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.displayName,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "${item.format.label} · ${item.sizeFormatted}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (!supportsReordering && onInspectFile != null) {
                        IconButton(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onInspectFile(item)
                            },
                            modifier = Modifier.omniMinTouchTarget()
                        ) {
                            Icon(
                                imageVector = OmniUiIcons.Info,
                                contentDescription = strings.v131.inspectBeforeConvertDesc,
                                tint = accentInk,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    IconButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onRemove()
                        },
                        modifier = Modifier.omniMinTouchTarget()
                    ) {
                        Icon(
                            imageVector = OmniBrandIcons.ActionClose,
                            contentDescription = strings.toolWsRemoveFileDesc,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            if (supportsReordering) {
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 12.dp),
                    thickness = 0.5.dp,
                    color = omniColors.hairlineDivider.copy(alpha = 0.65f)
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.End
                ) {
                    IconButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onMoveUp()
                        },
                        enabled = index > 0,
                        modifier = Modifier.omniMinTouchTarget()
                    ) {
                        Icon(
                            imageVector = OmniBrandIcons.ActionArrowUp,
                            contentDescription = strings.toolWsMoveUpDesc,
                            tint = if (index > 0) accentInk else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onMoveDown()
                        },
                        enabled = index < totalCount - 1,
                        modifier = Modifier.omniMinTouchTarget()
                    ) {
                        Icon(
                            imageVector = OmniBrandIcons.ActionArrowDown,
                            contentDescription = strings.toolWsMoveDownDesc,
                            tint = if (index < totalCount - 1) accentInk else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    if (onInspectFile != null) {
                        IconButton(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onInspectFile(item)
                            },
                            modifier = Modifier.omniMinTouchTarget()
                        ) {
                            Icon(
                                imageVector = OmniUiIcons.Info,
                                contentDescription = strings.v131.inspectBeforeConvertDesc,
                                tint = accentInk,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

internal object WorkspaceThumbnailCache {
    // 8 MB in-memory LRU cache keyed by path so scrolling/reordering staged images is 0-latency.
    private val cache = object : LruCache<String, ImageBitmap>(8 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap): Int {
            val bytes = value.width.toLong() * value.height.toLong() * 4L
            return (bytes / 1024L).toInt().coerceAtLeast(1)
        }
    }
    private val failedPaths = java.util.Collections.synchronizedSet(HashSet<String>())

    fun get(path: String): ImageBitmap? = cache.get(path)

    fun put(path: String, bitmap: ImageBitmap) {
        failedPaths.remove(path)
        cache.put(path, bitmap)
    }

    fun markFailed(path: String) {
        if (failedPaths.size > 512) failedPaths.clear()
        failedPaths.add(path)
    }

    fun isFailed(path: String): Boolean = path in failedPaths

    fun evict(paths: Collection<String>) {
        paths.forEach { p ->
            cache.remove(p)
            failedPaths.remove(p)
        }
    }

    fun clear() {
        cache.evictAll()
        failedPaths.clear()
    }
}

private suspend fun decodeThumbnailCached(path: String, targetSizePx: Int): ImageBitmap? {
    WorkspaceThumbnailCache.get(path)?.let { return it }
    if (WorkspaceThumbnailCache.isFailed(path)) return null
    return withContext(Dispatchers.IO) {
        val decoded = runCatching {
            val file = File(path)
            if (!file.exists()) return@runCatching null
            // ImageDecoder (API 28+) automatically applies EXIF orientation and supports HEIC/WebP/PNG/JPG.
            val source = ImageDecoder.createSource(file)
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val w = info.size.width
                val h = info.size.height
                val longest = maxOf(w, h)
                if (longest > targetSizePx && longest > 0) {
                    val ratio = targetSizePx.toFloat() / longest.toFloat()
                    decoder.setTargetSize(
                        (w * ratio).roundToInt().coerceAtLeast(1),
                        (h * ratio).roundToInt().coerceAtLeast(1)
                    )
                }
            }.asImageBitmap()
        }.getOrNull() ?: runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, bounds)
            val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
            if (maxDim <= 0) return@runCatching null
            var sample = 1
            while (maxDim / (sample * 2) >= targetSizePx) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            BitmapFactory.decodeFile(path, opts)?.asImageBitmap()
        }.getOrNull()
        if (decoded != null) {
            WorkspaceThumbnailCache.put(path, decoded)
        } else {
            WorkspaceThumbnailCache.markFailed(path)
        }
        decoded
    }
}
