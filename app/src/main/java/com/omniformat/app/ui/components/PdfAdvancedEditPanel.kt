package com.omniformat.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.omniformat.app.domain.model.PdfOutlineBookmark
import com.omniformat.app.ui.theme.LocalOmniColors
import com.omniformat.app.ui.theme.LocalOmniStrings

/**
 * Toolbar for advanced PDF page editing actions (starting with inserting a blank page).
 * Uses continuous squircle corners, frameless Omni icons, accessible 48dp touch targets,
 * and Duotone-safe semantic tokens.
 */
@Composable
fun PdfAdvancedEditToolbar(
    onInsertBlankPage: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    val haptic = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val buttonShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(
            resolveAdaptiveTileCornerDp(
                omniColors.cardCornerRadiusDp,
                ratio = 0.56f,
                minDp = 10f,
                maxDp = 16f
            )
        )
    }
    val containerColor = if (enabled) {
        omniColors.secondaryCardBackground.copy(alpha = if (omniColors.isDark) 0.64f else 0.78f)
    } else {
        omniColors.insetBackground
    }
    val contentColor = if (enabled) {
        omniColors.accentInk
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.62f)
    }

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier
                .omniMinTouchTarget()
                .heightIn(min = 48.dp)
                .then(
                    if (enabled) {
                        Modifier.liquidPressScale(interaction, pressedScaleX = 0.96f, pressedScaleY = 0.96f)
                    } else {
                        Modifier
                    }
                )
                .clip(buttonShape)
                .background(containerColor)
                .border(0.65.dp, omniColors.hairlineDivider, buttonShape)
                .clickable(
                    enabled = enabled,
                    interactionSource = interaction,
                    indication = null,
                    role = Role.Button
                ) {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onInsertBlankPage()
                }
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = OmniBrandIcons.ActionPlus,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = strings.v140.pdfInsertBlankPage,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Collapsible PDF table-of-contents bookmark editor allowing users to review, add
 * (title + 1-based page number), and delete outline bookmarks.
 */
@Composable
fun PdfOutlineBookmarksPanel(
    bookmarks: List<PdfOutlineBookmark>,
    totalPages: Int,
    onAddBookmark: (PdfOutlineBookmark) -> Unit,
    onRemoveBookmark: (Int) -> Unit,
    modifier: Modifier = Modifier,
    initiallyExpanded: Boolean = false
) {
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    val haptic = LocalHapticFeedback.current
    val reducedMotion = rememberReducedMotion()

    var expanded by rememberSaveable { mutableStateOf(initiallyExpanded) }
    var titleDraft by rememberSaveable { mutableStateOf("") }
    var pageDraft by rememberSaveable { mutableStateOf("1") }

    val cardShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(
            resolveAdaptiveTileCornerDp(
                omniColors.cardCornerRadiusDp,
                ratio = 0.72f,
                minDp = 12f,
                maxDp = 20f
            )
        )
    }
    val itemShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(
            resolveAdaptiveTileCornerDp(
                omniColors.cardCornerRadiusDp,
                ratio = 0.56f,
                minDp = 8f,
                maxDp = 16f
            )
        )
    }
    val badgeShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(
            resolveAdaptiveTileCornerDp(
                omniColors.cardCornerRadiusDp,
                ratio = 0.44f,
                minDp = 6f,
                maxDp = 12f
            )
        )
    }

    val parsedPage = pageDraft.toIntOrNull()
    val isPageValid = totalPages > 0 && parsedPage != null && parsedPage in 1..totalPages
    val trimmedTitle = titleDraft.trim()
    val canAdd = trimmedTitle.isNotEmpty() && isPageValid

    OmniCard(
        modifier = modifier.fillMaxWidth(),
        shape = cardShape,
        containerColor = omniColors.secondaryCardBackground.copy(alpha = if (omniColors.isDark) 0.56f else 0.62f),
        borderColor = omniColors.hairlineDivider
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            val headerInteraction = remember { MutableInteractionSource() }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .omniMinTouchTarget()
                    .heightIn(min = 48.dp)
                    .clickable(
                        interactionSource = headerInteraction,
                        indication = null,
                        role = Role.Button
                    ) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        expanded = !expanded
                    }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = OmniUiIcons.BookmarkAdd,
                    contentDescription = null,
                    tint = omniColors.accentInk,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = strings.v140.pdfOutlineBookmarksTitle,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .omniHeading()
                )
                if (bookmarks.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .clip(badgeShape)
                            .background(MaterialTheme.colorScheme.primaryContainer)
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = bookmarks.size.toString(),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
                Icon(
                    imageVector = if (expanded) {
                        OmniBrandIcons.ActionChevronUp
                    } else {
                        OmniBrandIcons.ActionChevronDown
                    },
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }

            if (reducedMotion) {
                if (expanded) {
                    PdfOutlineBookmarksContent(
                        bookmarks = bookmarks,
                        totalPages = totalPages,
                        titleDraft = titleDraft,
                        pageDraft = pageDraft,
                        isPageValid = isPageValid,
                        canAdd = canAdd,
                        itemShape = itemShape,
                        badgeShape = badgeShape,
                        onTitleChange = { titleDraft = it },
                        onPageChange = { raw -> pageDraft = raw.filter(Char::isDigit).take(5) },
                        onAddClick = {
                            if (canAdd) {
                                val targetZeroBased = (parsedPage!! - 1).coerceIn(0, (totalPages - 1).coerceAtLeast(0))
                                onAddBookmark(PdfOutlineBookmark(title = trimmedTitle, pageIndex = targetZeroBased))
                                titleDraft = ""
                            }
                        },
                        onRemoveBookmark = onRemoveBookmark
                    )
                }
            } else {
                AnimatedVisibility(
                    visible = expanded,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut()
                ) {
                    PdfOutlineBookmarksContent(
                        bookmarks = bookmarks,
                        totalPages = totalPages,
                        titleDraft = titleDraft,
                        pageDraft = pageDraft,
                        isPageValid = isPageValid,
                        canAdd = canAdd,
                        itemShape = itemShape,
                        badgeShape = badgeShape,
                        onTitleChange = { titleDraft = it },
                        onPageChange = { raw -> pageDraft = raw.filter(Char::isDigit).take(5) },
                        onAddClick = {
                            if (canAdd) {
                                val targetZeroBased = (parsedPage!! - 1).coerceIn(0, (totalPages - 1).coerceAtLeast(0))
                                onAddBookmark(PdfOutlineBookmark(title = trimmedTitle, pageIndex = targetZeroBased))
                                titleDraft = ""
                            }
                        },
                        onRemoveBookmark = onRemoveBookmark
                    )
                }
            }
        }
    }
}

@Composable
private fun PdfOutlineBookmarksContent(
    bookmarks: List<PdfOutlineBookmark>,
    totalPages: Int,
    titleDraft: String,
    pageDraft: String,
    isPageValid: Boolean,
    canAdd: Boolean,
    itemShape: SquircleShape,
    badgeShape: SquircleShape,
    onTitleChange: (String) -> Unit,
    onPageChange: (String) -> Unit,
    onAddClick: () -> Unit,
    onRemoveBookmark: (Int) -> Unit
) {
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    val haptic = LocalHapticFeedback.current

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        HorizontalDivider(color = omniColors.hairlineDivider)

        if (bookmarks.isEmpty()) {
            Text(
                text = strings.v140.pdfOutlineEmptyHint,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 4.dp)
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                bookmarks.forEachIndexed { index, bookmark ->
                    val deleteInteraction = remember { MutableInteractionSource() }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(itemShape)
                            .background(omniColors.cardBackground)
                            .border(0.65.dp, omniColors.hairlineDivider, itemShape)
                            .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(badgeShape)
                                .background(MaterialTheme.colorScheme.primaryContainer)
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "P${bookmark.pageIndex + 1}",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                        Text(
                            text = bookmark.title,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Box(
                            modifier = Modifier
                                .omniMinTouchTarget()
                                .size(48.dp)
                                .clip(badgeShape)
                                .clickable(
                                    interactionSource = deleteInteraction,
                                    indication = null,
                                    role = Role.Button
                                ) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onRemoveBookmark(index)
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = OmniUiIcons.DeleteOutline,
                                contentDescription = strings.v120.pipelineDeleteAction,
                                tint = omniColors.dangerInk,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }
        }

        HorizontalDivider(color = omniColors.hairlineDivider)

        val focusManager = LocalFocusManager.current
        OutlinedTextField(
            value = titleDraft,
            onValueChange = onTitleChange,
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
            placeholder = {
                Text(
                    text = strings.v140.pdfOutlineTitleHint,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            },
            shape = itemShape,
            modifier = Modifier.fillMaxWidth()
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedTextField(
                value = pageDraft,
                onValueChange = onPageChange,
                singleLine = true,
                isError = pageDraft.isNotEmpty() && !isPageValid,
                label = { Text(strings.v140.pdfOutlinePageLabel) },
                placeholder = { Text("1") },
                supportingText = if (pageDraft.isNotEmpty() && !isPageValid && totalPages > 0) {
                    { Text("1–$totalPages") }
                } else {
                    null
                },
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Number,
                    imeAction = ImeAction.Done
                ),
                keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                shape = itemShape,
                modifier = Modifier.weight(0.42f)
            )
            OmniPrimaryButton(
                onClick = onAddClick,
                enabled = canAdd,
                height = 56.dp,
                contentPadding = PaddingValues(horizontal = 14.dp),
                modifier = Modifier
                    .weight(0.58f)
                    .padding(top = 8.dp)
                    .omniMinTouchTarget()
            ) {
                Icon(
                    imageVector = OmniBrandIcons.ActionPlus,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = strings.v140.pdfOutlineAddAction,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
