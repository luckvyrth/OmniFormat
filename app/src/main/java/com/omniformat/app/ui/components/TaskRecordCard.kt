package com.omniformat.app.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.omniformat.app.domain.model.ConversionTask
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.MediaCategory
import com.omniformat.app.domain.model.TaskStatus
import com.omniformat.app.ui.theme.LocalOmniColors
import com.omniformat.app.ui.theme.LocalOmniStrings
import com.omniformat.app.ui.theme.domainAccentFor
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun TaskRecordCard(
    task: ConversionTask,
    onDelete: (String) -> Unit,
    onCancel: (ConversionTask) -> Unit,
    onShare: (ConversionTask) -> Unit,
    onOpen: (ConversionTask) -> Unit,
    onRename: (ConversionTask) -> Unit = {},
    onPreviewOcrText: (ConversionTask) -> Unit = {},
    onCompareImages: (ConversionTask) -> Unit = {},
    onRetry: (ConversionTask) -> Unit = {},
    onContinue: (ConversionTask) -> Unit = {},
    onInspectFile: ((ConversionTask) -> Unit)? = null,
    selectionMode: Boolean = false,
    selected: Boolean = false,
    onToggleSelect: (String) -> Unit = {},
    onLongPressSelect: (String) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    val reducedMotion = rememberReducedMotion()
    val canDismiss = !selectionMode && (task.status == TaskStatus.COMPLETED || task.status == TaskStatus.FAILED)
    val latestCanDismiss by rememberUpdatedState(canDismiss)
    val latestTaskId by rememberUpdatedState(task.id)
    val latestOnDelete by rememberUpdatedState(onDelete)

    val dismissState = rememberSwipeToDismissBoxState(
        confirmValueChange = { value ->
            if (latestCanDismiss && value == SwipeToDismissBoxValue.EndToStart) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                latestOnDelete(latestTaskId)
                true
            } else {
                false
            }
        }
    )

    val cardShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(omniColors.cardCornerRadiusDp)
    }
    val routeBadgeShape = remember { squircleShape(7f) }
    val chipShape = remember { squircleShape(8f) }
    val accentInk = omniColors.accentInk
    val dangerInk = omniColors.dangerInk

    SwipeToDismissBox(
        state = dismissState,
        modifier = modifier,
        enableDismissFromStartToEnd = false,
        enableDismissFromEndToStart = canDismiss,
        backgroundContent = {
            if (dismissState.dismissDirection != SwipeToDismissBoxValue.Settled) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(cardShape)
                        .background(omniColors.dangerContainer)
                        .padding(horizontal = 20.dp),
                    contentAlignment = Alignment.CenterEnd
                ) {
                    Icon(
                        imageVector = OmniUiIcons.DeleteOutline,
                        contentDescription = strings.taskDeleteDesc,
                        tint = dangerInk
                    )
                }
            }
        }
    ) {
        val canEnterSelect = task.status == TaskStatus.COMPLETED || task.status == TaskStatus.FAILED
        val isCardClickable = selectionMode || task.status == TaskStatus.COMPLETED
        val latestOnLongPressSelect by rememberUpdatedState(onLongPressSelect)
        val selectedBorderColor = accentInk.copy(alpha = if (omniColors.isDuotoneTheme) 0.72f else 0.65f)
        OmniCard(
            shape = cardShape,
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (selectionMode && selected) {
                        Modifier.border(1.5.dp, selectedBorderColor, cardShape)
                    } else {
                        Modifier
                    }
                )
                .clip(cardShape)
                .semantics {
                    if (selectionMode) {
                        this.selected = selected
                    }
                    if (!selectionMode && !isCardClickable && canEnterSelect) {
                        onLongClick(label = strings.mediaExtras.historySelectToggleDesc) {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            latestOnLongPressSelect(latestTaskId)
                            true
                        }
                    }
                    if (canDismiss) {
                        customActions = listOf(
                            CustomAccessibilityAction(label = strings.taskDeleteDesc) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                latestOnDelete(latestTaskId)
                                true
                            }
                        )
                    }
                }
                .then(
                    if (isCardClickable) {
                        Modifier.combinedClickable(
                            enabled = true,
                            role = Role.Button,
                            onClick = {
                                if (selectionMode) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onToggleSelect(task.id)
                                } else {
                                    onOpen(task)
                                }
                            },
                            onLongClick = {
                                if (!selectionMode && canEnterSelect) {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    onLongPressSelect(task.id)
                                }
                            }
                        )
                    } else if (canEnterSelect) {
                        Modifier.pointerInput(task.id) {
                            detectTapGestures(
                                onLongPress = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    latestOnLongPressSelect(latestTaskId)
                                }
                            )
                        }
                    } else {
                        Modifier
                    }
                )
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    CategoryIconBadge(category = task.sourceFormat.category)

                    Spacer(modifier = Modifier.width(12.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        val displayTitle = if (task.status == TaskStatus.COMPLETED) {
                            task.outputDisplayPath
                                .trimEnd('/')
                                .substringAfterLast('/')
                                .takeIf { it.isNotBlank() && it != "..." }
                                ?: task.sourceName
                        } else {
                            task.sourceName
                        }
                        Text(
                            text = displayTitle,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(5.dp))
                        val routeAccent = remember(task.targetFormat.category, omniColors.isDark) {
                            domainAccentFor(task.targetFormat.category, omniColors.isDark)
                        }
                        val routeBg = if (omniColors.isDuotoneTheme) omniColors.accentContainer else routeAccent.container
                        val routeBorder = if (omniColors.isDuotoneTheme) omniColors.hairlineDivider else routeAccent.border
                        val routeContent = if (omniColors.isDuotoneTheme) accentInk else routeAccent.content
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .clip(routeBadgeShape)
                                    .background(routeBg)
                                    .border(0.5.dp, routeBorder, routeBadgeShape)
                                    .padding(horizontal = 7.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Text(
                                    text = task.sourceFormat.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = routeContent.copy(alpha = 0.85f),
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    softWrap = false
                                )
                                Icon(
                                    imageVector = OmniBrandIcons.ActionArrowForward,
                                    contentDescription = null,
                                    tint = routeContent.copy(alpha = 0.72f),
                                    modifier = Modifier.size(11.dp)
                                )
                                Text(
                                    text = when {
                                        task.isExtractArchive -> strings.taskExtractTargetLabel
                                        task.isOcrTask -> "OCR ${task.targetFormat.label}"
                                        else -> task.targetFormat.label
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = routeContent,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    softWrap = false
                                )
                            }
                            if (task.status == TaskStatus.COMPLETED) {
                                // A2 + A4: Keep size & delta cleanly on the route row so long sizes (e.g. 80.1 MB +695%) never truncate
                                val sizeDelta = remember(task.sourceSizeBytes, task.outputSizeBytes) {
                                    formatSizeDeltaBadge(task.sourceSizeBytes, task.outputSizeBytes)
                                }
                                val sizeDisplay = when {
                                    !task.outputSizeText.isNullOrBlank() && sizeDelta != null -> task.outputSizeText
                                    !task.outputSizeText.isNullOrBlank() -> "${task.fileSizeText} → ${task.outputSizeText}"
                                    else -> task.fileSizeText
                                }
                                Text(
                                    text = sizeDisplay,
                                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                if (sizeDelta != null) {
                                    val (deltaText, isSmaller) = sizeDelta
                                    val deltaColor = when {
                                        !isSmaller -> MaterialTheme.colorScheme.onSurfaceVariant
                                        omniColors.isDuotoneTheme -> accentInk
                                        else -> omniColors.success
                                    }
                                    Text(
                                        text = deltaText,
                                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                        fontWeight = FontWeight.SemiBold,
                                        color = deltaColor,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        softWrap = false
                                    )
                                }
                            } else {
                                Text(
                                    text = "· ${task.fileSizeText}",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.width(8.dp))

                    if (selectionMode) {
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(
                                    if (selected) accentInk else omniColors.secondaryCardBackground.copy(alpha = 0.7f)
                                )
                                .border(
                                    width = if (selected) 0.dp else 1.2.dp,
                                    color = if (selected) androidx.compose.ui.graphics.Color.Transparent else omniColors.hairlineDivider,
                                    shape = CircleShape
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            if (selected) {
                                Icon(
                                    imageVector = OmniUiIcons.Check,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                        }
                    } else when (task.status) {
                        TaskStatus.QUEUED, TaskStatus.CONVERTING -> {
                            val pct = (task.progress * 100f).roundToInt().coerceIn(0, 100)
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = "$pct%",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                IconButton(
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onCancel(task)
                                    },
                                    modifier = Modifier.omniMinTouchTarget()
                                ) {
                                    Icon(
                                        imageVector = OmniBrandIcons.ActionClose,
                                        contentDescription = strings.taskCancelDesc,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                        TaskStatus.COMPLETED -> {
                            // Keep only the primary Share action on the filename row to prevent squeezing long names on narrow phones.
                            Box(
                                modifier = Modifier
                                    .omniMinTouchTarget()
                                    .clickable(role = Role.Button) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onShare(task)
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .background(omniColors.accentContainer)
                                        .border(0.5.dp, accentInk.copy(alpha = 0.22f), CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = OmniUiIcons.Share,
                                        contentDescription = strings.taskShareDesc,
                                        tint = accentInk,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                        TaskStatus.FAILED -> {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                // A3 One-tap Retry button for failed tasks
                                Box(
                                    modifier = Modifier
                                        .omniMinTouchTarget()
                                        .clickable(role = Role.Button) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            onRetry(task)
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(34.dp)
                                            .clip(CircleShape)
                                            .background(omniColors.secondaryCardBackground.copy(alpha = 0.72f))
                                            .border(0.5.dp, omniColors.hairlineDivider, CircleShape),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = OmniUiIcons.Refresh,
                                            contentDescription = strings.mediaExtras.taskRetryAction,
                                            tint = accentInk,
                                            modifier = Modifier.size(17.dp)
                                        )
                                    }
                                }
                                Row(
                                    modifier = Modifier
                                        .clip(chipShape)
                                        .background(omniColors.dangerContainer)
                                        .padding(horizontal = 9.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = OmniUiIcons.ErrorOutline,
                                        contentDescription = null,
                                        tint = dangerInk,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(modifier = Modifier.width(3.dp))
                                    Text(
                                        text = strings.taskFailed,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = dangerInk,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        softWrap = false
                                    )
                                }
                            }
                        }
                    }
                }

                if (task.status == TaskStatus.QUEUED || task.status == TaskStatus.CONVERTING) {
                    Spacer(modifier = Modifier.height(12.dp))
                    val animatedProgressState = animateFloatAsState(
                        targetValue = task.progress.coerceIn(0f, 1f),
                        animationSpec = if (reducedMotion) {
                            snap()
                        } else {
                            spring(
                                dampingRatio = Spring.DampingRatioLowBouncy,
                                stiffness = Spring.StiffnessLow
                            )
                        },
                        label = "progress_spring"
                    )
                    LinearProgressIndicator(
                        progress = { animatedProgressState.value },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(CircleShape),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = omniColors.secondaryCardBackground,
                        strokeCap = StrokeCap.Round
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = when {
                            task.status == TaskStatus.QUEUED -> "${strings.taskQueued} · ${strings.qualityLabel(task.quality)}"
                            !task.statusDetail.isNullOrBlank() -> "${strings.taskConverting} · ${task.statusDetail}"
                            else -> "${strings.taskConverting} · ${strings.qualityLabel(task.quality)}"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = if (task.status == TaskStatus.QUEUED) {
                            Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                        } else {
                            Modifier
                        }
                    )
                } else if (task.status == TaskStatus.COMPLETED) {
                    Spacer(modifier = Modifier.height(10.dp))
                    val canContinueOutput = !selectionMode &&
                        !task.isExtractArchive &&
                        !task.outputUriString.isNullOrBlank()
                    val canInspectOutput = !selectionMode &&
                        onInspectFile != null &&
                        !task.isExtractArchive &&
                        !task.outputUriString.isNullOrBlank()
                    val canCompareImage = !selectionMode &&
                        !task.beforePreviewPath.isNullOrBlank() &&
                        !task.outputUriString.isNullOrBlank() &&
                        task.sourceFormat.category == MediaCategory.IMAGE &&
                        task.targetFormat != FileFormat.TIFF &&
                        task.targetFormat != FileFormat.ICO &&
                        task.targetFormat.category == MediaCategory.IMAGE
                    val canPreviewOcrText = !selectionMode &&
                        task.isOcrTask &&
                        (task.targetFormat == FileFormat.TXT || task.targetFormat == FileFormat.MARKDOWN) &&
                        !task.outputUriString.isNullOrBlank()
                    val canRenameOutput = !selectionMode &&
                        !task.isExtractArchive &&
                        !task.outputUriString.isNullOrBlank()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .clip(chipShape)
                                    .background(omniColors.success.copy(alpha = 0.13f))
                                    .padding(horizontal = 8.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Icon(
                                    imageVector = OmniUiIcons.CheckCircle,
                                    contentDescription = null,
                                    tint = omniColors.success,
                                    modifier = Modifier.size(12.dp)
                                )
                                Text(
                                    text = strings.taskCompleted,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = omniColors.success,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    softWrap = false
                                )
                            }
                            val inlineRenameOutput = canRenameOutput && !canCompareImage && !canPreviewOcrText
                            if (canContinueOutput || canInspectOutput || inlineRenameOutput) {
                                Row(
                                    modifier = Modifier
                                        .weight(1f, fill = false)
                                        .height(IntrinsicSize.Min),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    if (canContinueOutput) {
                                        Box(
                                            modifier = Modifier
                                                .weight(1f, fill = false)
                                                .omniMinTouchTarget()
                                                .clickable(role = Role.Button) {
                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    onContinue(task)
                                                },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                                modifier = Modifier
                                                    .clip(chipShape)
                                                    .background(omniColors.secondaryCardBackground.copy(alpha = 0.72f))
                                                    .border(0.6.dp, omniColors.hairlineDivider, chipShape)
                                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                                            ) {
                                                Icon(
                                                    imageVector = OmniUiIcons.Shortcut,
                                                    contentDescription = null,
                                                    tint = accentInk,
                                                    modifier = Modifier.size(12.dp)
                                                )
                                                Text(
                                                    text = strings.mediaExtras.taskContinueAction,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = accentInk,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1,
                                                    softWrap = false,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                    }
                                    if (canInspectOutput) {
                                        val inspectDesc = remember(strings) {
                                            inspectionDialogCopy(strings).title
                                        }
                                        Box(
                                            modifier = Modifier
                                                .omniMinTouchTarget()
                                                .clickable(role = Role.Button) {
                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    onInspectFile?.invoke(task)
                                                },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .widthIn(min = 28.dp)
                                                    .clip(chipShape)
                                                    .background(omniColors.secondaryCardBackground.copy(alpha = 0.72f))
                                                    .border(0.6.dp, omniColors.hairlineDivider, chipShape)
                                                    .padding(horizontal = 7.dp, vertical = 3.dp),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    imageVector = OmniUiIcons.Info,
                                                    contentDescription = inspectDesc,
                                                    tint = accentInk,
                                                    modifier = Modifier.size(13.dp)
                                                )
                                            }
                                        }
                                    }
                                    if (inlineRenameOutput) {
                                        Box(
                                            modifier = Modifier
                                                .omniMinTouchTarget()
                                                .clickable(role = Role.Button) {
                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    onRename(task)
                                                },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .widthIn(min = 28.dp)
                                                    .clip(chipShape)
                                                    .background(omniColors.secondaryCardBackground.copy(alpha = 0.72f))
                                                    .border(0.6.dp, omniColors.hairlineDivider, chipShape)
                                                    .padding(horizontal = 7.dp, vertical = 3.dp),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    imageVector = OmniUiIcons.Edit,
                                                    contentDescription = strings.taskRenameDesc,
                                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.size(13.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = task.timestampText,
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            softWrap = false
                        )
                    }
                    if (canCompareImage || canPreviewOcrText) {
                        Spacer(modifier = Modifier.height(6.dp))
                        HorizontalDivider(
                            thickness = 0.5.dp,
                            color = omniColors.hairlineDivider.copy(alpha = 0.55f)
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.End
                        ) {
                            if (canCompareImage) {
                                Box(
                                    modifier = Modifier
                                        .omniMinTouchTarget()
                                        .clickable(role = Role.Button) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            onCompareImages(task)
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(32.dp)
                                            .clip(chipShape)
                                            .background(omniColors.secondaryCardBackground.copy(alpha = 0.65f))
                                            .border(0.5.dp, omniColors.hairlineDivider, chipShape),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = OmniUiIcons.Compare,
                                            contentDescription = strings.track2.compareButtonDesc,
                                            tint = accentInk,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }
                            if (canPreviewOcrText) {
                                Box(
                                    modifier = Modifier
                                        .omniMinTouchTarget()
                                        .clickable(role = Role.Button) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            onPreviewOcrText(task)
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(32.dp)
                                            .clip(chipShape)
                                            .background(omniColors.secondaryCardBackground.copy(alpha = 0.65f))
                                            .border(0.5.dp, omniColors.hairlineDivider, chipShape),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = OmniUiIcons.ContentCopy,
                                            contentDescription = strings.ocr.ocrPreviewDesc,
                                            tint = accentInk,
                                            modifier = Modifier.size(15.dp)
                                        )
                                    }
                                }
                            }
                            if (canRenameOutput) {
                                Box(
                                    modifier = Modifier
                                        .omniMinTouchTarget()
                                        .clickable(role = Role.Button) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            onRename(task)
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(32.dp)
                                            .clip(chipShape)
                                            .background(omniColors.secondaryCardBackground.copy(alpha = 0.65f))
                                            .border(0.5.dp, omniColors.hairlineDivider, chipShape),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = OmniUiIcons.Edit,
                                            contentDescription = strings.taskRenameDesc,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                } else if (task.status == TaskStatus.FAILED && !task.errorMessage.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = task.errorMessage,
                        style = MaterialTheme.typography.labelSmall,
                        color = dangerInk,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun CategoryIconBadge(category: MediaCategory) {
    val icon = OmniBrandIcons.forCategory(category)
    val strings = LocalOmniStrings.current
    Box(
        modifier = Modifier.size(30.dp),
        contentAlignment = Alignment.Center
    ) {
        DomainIconBadge(
            icon = icon,
            category = category,
            contentDescription = strings.categoryLabel(category),
            iconSize = 26.dp
        )
    }
}
