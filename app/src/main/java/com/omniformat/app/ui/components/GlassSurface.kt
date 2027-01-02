package com.omniformat.app.ui.components

import android.os.Build
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniformat.app.domain.model.LiquidGlassLevel
import com.omniformat.app.domain.model.OmniTab
import com.omniformat.app.ui.theme.LocalOmniColors
import com.omniformat.app.ui.theme.LocalOmniStrings
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Full-width frosted Liquid Glass top bar that blurs underlying scrolling content via a recorded
 * backdrop [GraphicsLayer], with crisp large-title typography, ellipsis protection, and spaced
 * [trailingContent] support for secondary pages and action rows.
 */
@Composable
fun FloatingLiquidGlassTopBar(
    title: String,
    isSecondaryTitle: Boolean,
    showBackButton: Boolean,
    backDescription: String,
    onBackClick: () -> Unit,
    backdropLayer: GraphicsLayer?,
    modifier: Modifier = Modifier,
    isScrolled: Boolean = false,
    startContentPadding: Dp = 20.dp,
    trailingContent: (@Composable () -> Unit)? = null,
    compactHeight: Boolean = false
) {
    val omniColors = LocalOmniColors.current
    val haptic = LocalHapticFeedback.current
    val reducedMotion = rememberReducedMotion()
    val glassLevel = omniColors.liquidGlassLevel
    val isDark = omniColors.isDark
    val bgColor = MaterialTheme.colorScheme.background
    val hasRealBlur = backdropLayer != null &&
        glassLevel != LiquidGlassLevel.NONE &&
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    val scrollProgressState = animateFloatAsState(
        targetValue = if (isScrolled || isSecondaryTitle) 1f else 0f,
        animationSpec = if (reducedMotion) snap() else tween(durationMillis = 220, easing = FastOutSlowInEasing),
        label = "topbar_scroll_progress"
    )
    val verticalPadding by animateDpAsState(
        targetValue = when {
            compactHeight -> 4.dp
            isScrolled || isSecondaryTitle -> 7.dp
            else -> 11.dp
        },
        animationSpec = if (reducedMotion) snap() else tween(durationMillis = 220, easing = FastOutSlowInEasing),
        label = "topbar_vpad"
    )

    val tintBrush = remember(bgColor, isScrolled, hasRealBlur) {
        when {
            !isScrolled -> Brush.verticalGradient(
                colorStops = arrayOf(
                    0.0f to bgColor,
                    0.78f to bgColor.copy(alpha = 0.92f),
                    1.0f to Color.Transparent
                )
            )
            hasRealBlur -> Brush.verticalGradient(
                listOf(bgColor.copy(alpha = 0.90f), bgColor.copy(alpha = 0.82f))
            )
            else -> Brush.verticalGradient(
                listOf(bgColor.copy(alpha = 0.97f), bgColor.copy(alpha = 0.95f))
            )
        }
    }
    val bottomFeatherBrush = remember(bgColor) {
        Brush.verticalGradient(
            colorStops = arrayOf(
                0.0f to bgColor.copy(alpha = 0.72f),
                0.55f to bgColor.copy(alpha = 0.24f),
                1.0f to Color.Transparent
            )
        )
    }

    Column(modifier = modifier.fillMaxWidth()) {
        Box(modifier = Modifier.fillMaxWidth().clipToBounds()) {
            if (hasRealBlur && isScrolled) {
                OpticalLiquidGlassBackdrop(
                    backdropLayer = backdropLayer!!,
                    glassLevel = glassLevel,
                    isDark = isDark,
                    isDuotoneTheme = omniColors.isDuotoneTheme,
                    isMonochromeStyle = omniColors.isMonochromeStyle,
                    tintColor = bgColor.copy(alpha = if (isDark) 0.62f else 0.66f),
                    cornerRadius = 0.dp,
                    bevelWidth = 4.dp,
                    refraction = 0.dp,
                    magnification = 1.0f,
                    blurOverride = 14.dp,
                    modifier = Modifier.matchParentSize()
                )
            }

            Box(modifier = Modifier.matchParentSize().background(tintBrush))
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(0.5.dp)
                    .graphicsLayer { alpha = scrollProgressState.value }
                    .background(omniColors.hairlineDivider)
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(
                        WindowInsets.statusBars
                            .union(WindowInsets.displayCutout)
                            .union(WindowInsets.navigationBars)
                            .only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
                    )
                    .padding(
                        start = startContentPadding,
                        end = 20.dp,
                        top = verticalPadding,
                        bottom = verticalPadding
                    )
                    .defaultMinSize(minHeight = if (compactHeight) 38.dp else 42.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AnimatedVisibility(
                        visible = showBackButton,
                        enter = if (reducedMotion) fadeIn(snap()) else expandHorizontally(tween(240, easing = FastOutSlowInEasing), Alignment.Start) + fadeIn(tween(200)),
                        exit = if (reducedMotion) fadeOut(snap()) else shrinkHorizontally(tween(220, easing = FastOutSlowInEasing), Alignment.Start) + fadeOut(tween(140))
                    ) {
                        val backInteraction = remember { MutableInteractionSource() }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .omniMinTouchTarget()
                                    .size(width = 40.dp, height = 40.dp)
                                    .liquidPressScale(backInteraction, pressedScaleX = 0.85f, pressedScaleY = 0.85f)
                                    .clickable(
                                        interactionSource = backInteraction,
                                        indication = null,
                                        role = Role.Button
                                    ) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onBackClick()
                                    },
                                contentAlignment = Alignment.CenterStart
                            ) {
                                Icon(
                                    imageVector = OmniBrandIcons.NavBackArrow,
                                    contentDescription = backDescription,
                                    tint = MaterialTheme.colorScheme.onBackground,
                                    modifier = Modifier.size(26.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(2.dp))
                        }
                    }

                    val isTopBarRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
                    AnimatedContent(
                        targetState = title to isSecondaryTitle,
                        transitionSpec = {
                            if (reducedMotion) {
                                (fadeIn(snap()) togetherWith fadeOut(snap()))
                                    .using(SizeTransform(clip = false))
                            } else {
                                (fadeIn(tween(200)) togetherWith fadeOut(tween(150)))
                                    .using(SizeTransform(clip = false))
                            }
                        },
                        contentAlignment = Alignment.CenterStart,
                        modifier = Modifier.weight(1f),
                        label = "top_bar_title"
                    ) { (resolvedTitle, resolvedSecondary) ->
                        Text(
                            text = resolvedTitle,
                            style = MaterialTheme.typography.headlineMedium.copy(
                                fontSize = when {
                                    resolvedSecondary -> if (compactHeight) 19.sp else 21.sp
                                    compactHeight -> 22.sp
                                    else -> 26.sp
                                },
                                lineHeight = when {
                                    resolvedSecondary -> if (compactHeight) 24.sp else 26.sp
                                    compactHeight -> 28.sp
                                    else -> 32.sp
                                },
                                fontWeight = FontWeight.Bold,
                                letterSpacing = (-0.4).sp,
                                platformStyle = PlatformTextStyle(includeFontPadding = false)
                            ),
                            color = MaterialTheme.colorScheme.onBackground,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .omniHeading()
                                .graphicsLayer {
                                    if (!resolvedSecondary) {
                                        val s = 1f - 0.14f * scrollProgressState.value
                                        scaleX = s
                                        scaleY = s
                                        transformOrigin = TransformOrigin(
                                            pivotFractionX = if (isTopBarRtl) 1f else 0f,
                                            pivotFractionY = 0.5f
                                        )
                                    }
                                }
                        )
                    }
                }

                if (trailingContent != null) {
                    Row(
                        modifier = Modifier
                            .padding(start = 12.dp)
                            .defaultMinSize(minHeight = 40.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)
                    ) {
                        trailingContent()
                    }
                }
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(if (compactHeight) 8.dp else 12.dp)
                .graphicsLayer { alpha = scrollProgressState.value }
                .background(bottomFeatherBrush)
        )
    }
}

/**
 * Floating Google Material Design 3 + Apple Liquid Glass large-pill Bottom Navigation Bar.
 * Supports tap press-squish bounce and smooth horizontal drag scrubbing across tabs.
 */
@Composable
fun FloatingGlassNavBar(
    selectedTab: OmniTab,
    onSelectTab: (OmniTab) -> Unit,
    backdropLayer: GraphicsLayer? = null,
    modifier: Modifier = Modifier,
    compactHeight: Boolean = false
) {
    val tabs = OmniTab.entries
    val count = tabs.size
    val selectedIndex = tabs.indexOf(selectedTab).coerceAtLeast(0)
    val omniColors = LocalOmniColors.current
    val glassLevel = omniColors.liquidGlassLevel
    val isDark = omniColors.isDark
    val primary = MaterialTheme.colorScheme.primary
    val bgColor = MaterialTheme.colorScheme.background
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val reducedMotion = rememberReducedMotion()
    val hasRealBlur = backdropLayer != null &&
        glassLevel != LiquidGlassLevel.NONE &&
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val hasOpticalAgsl = hasRealBlur && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
    val pillRootOrigin = remember { mutableStateOf(Offset.Zero) }
    val itemMinHeight = if (compactHeight) 48.dp else 52.dp
    var rowHeightPx by remember(compactHeight) { mutableIntStateOf(with(density) { itemMinHeight.roundToPx() }) }

    val pressedTabs = remember(count) { mutableStateMapOf<Int, Boolean>() }
    val isAnyPressed by remember(pressedTabs) {
        derivedStateOf { computeAnySegmentPressed(pressedTabs) }
    }
    var isDragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(selectedIndex.toFloat()) }

    val targetFraction = if (isDragging) rubberBandNavOverdrag(dragFraction, (count - 1).toFloat()) else selectedIndex.toFloat()
    val animatedFractionState = animateFloatAsState(
        targetValue = targetFraction,
        animationSpec = if (reducedMotion) {
            snap()
        } else if (isDragging) {
            spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessHigh)
        } else {
            spring(
                dampingRatio = when (glassLevel) {
                    LiquidGlassLevel.ULTRA -> 0.56f
                    LiquidGlassLevel.STANDARD -> 0.68f
                    LiquidGlassLevel.NONE -> 0.86f
                },
                stiffness = Spring.StiffnessMediumLow
            )
        },
        label = "nav_pill_fraction"
    )
    val pressIntensityState = animateFloatAsState(
        targetValue = if (!reducedMotion && (isAnyPressed || isDragging)) 1f else 0f,
        animationSpec = if (reducedMotion) snap() else spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "nav_press_intensity"
    )

    val shimmer = remember { Animatable(0f) }
    val impactBounce = remember { Animatable(1f) }
    var lastNavIndex by remember { mutableIntStateOf(selectedIndex) }
    var wasNavPressed by remember { mutableStateOf(false) }
    LaunchedEffect(selectedIndex, glassLevel, reducedMotion) {
        if (reducedMotion) {
            impactBounce.snapTo(1f)
            return@LaunchedEffect
        }
        if (selectedIndex != lastNavIndex) {
            if (glassLevel != LiquidGlassLevel.NONE) {
                impactBounce.snapTo(if (glassLevel == LiquidGlassLevel.ULTRA) 1.06f else 1.03f)
                impactBounce.animateTo(1f, spring(Spring.DampingRatioLowBouncy, Spring.StiffnessMediumLow))
            } else {
                impactBounce.snapTo(1f)
            }
        }
    }
    LaunchedEffect(selectedIndex, isAnyPressed, glassLevel, reducedMotion) {
        val indexChanged = selectedIndex != lastNavIndex
        val justPressed = isAnyPressed && !wasNavPressed
        lastNavIndex = selectedIndex
        wasNavPressed = isAnyPressed
        if (reducedMotion) {
            shimmer.snapTo(0f)
            return@LaunchedEffect
        }
        if (glassLevel == LiquidGlassLevel.ULTRA && (indexChanged || justPressed)) {
            shimmer.snapTo(0f)
            shimmer.animateTo(1f, animationSpec = tween(durationMillis = 480, easing = FastOutSlowInEasing))
        }
    }

    val shellBrush = remember(glassLevel, isDark, omniColors.isDuotoneTheme, omniColors.cardBackground, hasRealBlur, hasOpticalAgsl) {
        resolveNavShellBrush(glassLevel, isDark, omniColors.isDuotoneTheme, omniColors.cardBackground, hasRealBlur, hasOpticalAgsl)
    }
    val shellBorderBrush = remember(glassLevel, isDark, omniColors.isDuotoneTheme, omniColors.hairlineDivider) {
        resolveNavShellBorderBrush(glassLevel, isDark, omniColors.isDuotoneTheme, omniColors.hairlineDivider)
    }
    val bottomGestureFloor = remember(bgColor) { resolveBottomGestureFloorBrush(bgColor) }
    val shellBorderWidth = if (glassLevel == LiquidGlassLevel.NONE) 0.55.dp else 0.67.dp
    val latestTabs by rememberUpdatedState(tabs)
    val latestSelectedTab by rememberUpdatedState(selectedTab)
    val latestOnSelectTab by rememberUpdatedState(onSelectTab)
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val latestIsRtl by rememberUpdatedState(isRtl)

    val navMinHeight = if (compactHeight) 58.dp else 60.dp
    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(bottomGestureFloor)
            .navigationBarsPadding()
            .padding(
                start = 26.dp,
                end = 26.dp,
                top = if (compactHeight) 3.dp else 6.dp,
                bottom = if (compactHeight) 6.dp else 10.dp
            ),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 324.dp)
                .heightIn(min = navMinHeight)
                .shadow(
                    elevation = if (isDark) 14.dp else 10.dp,
                    shape = CircleShape,
                    clip = false,
                    ambientColor = if (isDark) Color(0x99000000) else Color(0x1A000000),
                    spotColor = if (isDark) Color(0x99000000) else Color(0x16000000)
                )
                .onGloballyPositioned { coords ->
                    val pos = coords.positionInRoot()
                    if (pillRootOrigin.value != pos) pillRootOrigin.value = pos
                }
                .clip(CircleShape)
        ) {
            if (hasRealBlur) {
                val dockOpticalTint = remember(isDark, omniColors.isDuotoneTheme, omniColors.cardBackground) {
                    resolveDockOpticalTint(isDark, omniColors.isDuotoneTheme, omniColors.cardBackground)
                }
                OpticalLiquidGlassBackdrop(
                    backdropLayer = backdropLayer!!,
                    glassLevel = glassLevel,
                    isDark = isDark,
                    isDuotoneTheme = omniColors.isDuotoneTheme,
                    isMonochromeStyle = omniColors.isMonochromeStyle,
                    tintColor = dockOpticalTint,
                    cornerRadius = if (compactHeight) 26.dp else 31.dp,
                    bevelWidth = 10.dp,
                    refraction = 3.dp,
                    magnification = 1.0f,
                    blurOverride = 16.dp,
                    originProvider = { pillRootOrigin.value },
                    modifier = Modifier.matchParentSize()
                )
            }

            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = navMinHeight)
                    .background(shellBrush)
                    .border(shellBorderWidth, shellBorderBrush, CircleShape)
                    .padding(5.dp)
                    .pointerInput(count) {
                        val trackPx = size.width.toFloat().coerceAtLeast(1f)
                        val segPx = trackPx / count
                        var lastDraggedIdx = -1
                        fun logicalX(rawX: Float): Float = if (latestIsRtl) (trackPx - rawX) else rawX
                        detectHorizontalDragGestures(
                            onDragStart = { offset ->
                                isDragging = true
                                lastDraggedIdx = latestTabs.indexOf(latestSelectedTab).coerceIn(0, count - 1)
                                dragFraction = (logicalX(offset.x) - segPx * 0.5f) / segPx
                            },
                            onHorizontalDrag = { change, _ ->
                                change.consume()
                                val currentTabs = latestTabs
                                val activeCount = currentTabs.size.coerceAtLeast(1)
                                val lx = logicalX(change.position.x)
                                val nextIdx = ((lx / trackPx) * activeCount).toInt().coerceIn(0, activeCount - 1)
                                dragFraction = (lx - segPx * 0.5f) / segPx
                                if (nextIdx != lastDraggedIdx) {
                                    lastDraggedIdx = nextIdx
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    latestOnSelectTab(currentTabs[nextIdx])
                                }
                            },
                            onDragEnd = { isDragging = false; lastDraggedIdx = -1 },
                            onDragCancel = { isDragging = false; lastDraggedIdx = -1 }
                        )
                    }
            ) {
                val segmentWidth = maxWidth / count
                val segmentWidthPx = with(density) { segmentWidth.toPx() }
                val pillHeightDp = with(density) { rowHeightPx.toDp() }.coerceAtLeast(itemMinHeight)
                val allowLiftLens = !reducedMotion && glassLevel != LiquidGlassLevel.NONE && !omniColors.isDuotoneTheme
                val calcPillScaleX = {
                    val lift = pressIntensityState.value
                    val dist = abs(animatedFractionState.value - targetFraction).coerceIn(0f, 1.2f)
                    val overPull = when {
                        animatedFractionState.value < 0f -> -animatedFractionState.value
                        animatedFractionState.value > (count - 1).toFloat() -> animatedFractionState.value - (count - 1).toFloat()
                        else -> 0f
                    }.coerceIn(0f, 0.3f)
                    if (reducedMotion) 1f else if (!allowLiftLens) 1f - 0.015f * lift else impactBounce.value + 0.055f * lift + 0.085f * dist + 0.14f * overPull
                }
                val calcPillScaleY = {
                    val lift = pressIntensityState.value
                    val dist = abs(animatedFractionState.value - targetFraction).coerceIn(0f, 1.2f)
                    if (reducedMotion) 1f else if (!allowLiftLens) 1f - 0.015f * lift else 1f + 0.055f * lift - 0.045f * dist
                }

                val onPrimary = MaterialTheme.colorScheme.onPrimary
                val restPillColor = remember(isDark, omniColors.isDuotoneTheme, primary) {
                    when {
                        omniColors.isDuotoneTheme -> primary
                        isDark -> Color.White.copy(alpha = 0.10f)
                        else -> Color.Black.copy(alpha = 0.065f)
                    }
                }
                val liftedPillColor = remember(isDark) {
                    if (isDark) Color.White.copy(alpha = 0.20f) else Color.White.copy(alpha = 0.46f)
                }
                val liftedRimColor = remember(isDark) {
                    Color.White.copy(alpha = if (isDark) 0.45f else 0.90f)
                }

                Box(
                    modifier = Modifier
                        .offset { IntOffset((segmentWidthPx * animatedFractionState.value).roundToInt(), 0) }
                        .width(segmentWidth)
                        .height(pillHeightDp)
                        .graphicsLayer {
                            scaleX = calcPillScaleX()
                            scaleY = calcPillScaleY()
                        }
                        .clip(CircleShape)
                        .drawWithCache {
                            val corner = CornerRadius(size.height / 2f, size.height / 2f)
                            val liftedStroke = Stroke(width = 0.9.dp.toPx())
                            val duotoneStroke = Stroke(width = 0.75.dp.toPx())
                            val duotoneOutline = if (omniColors.isDuotoneTheme && omniColors.primaryOutlineColor != Color.Transparent) {
                                omniColors.primaryOutlineColor
                            } else {
                                Color.Transparent
                            }
                            onDrawBehind {
                                val lift = if (allowLiftLens) pressIntensityState.value.coerceIn(0f, 1f) else 0f
                                val fillColor = if (lift > 0.01f) lerp(restPillColor, liftedPillColor, lift) else restPillColor
                                drawRoundRect(color = fillColor, cornerRadius = corner)
                                if (lift > 0.02f) {
                                    drawRoundRect(
                                        color = liftedRimColor.copy(alpha = liftedRimColor.alpha * lift),
                                        cornerRadius = corner,
                                        style = liftedStroke
                                    )
                                } else if (duotoneOutline != Color.Transparent) {
                                    drawRoundRect(color = duotoneOutline, cornerRadius = corner, style = duotoneStroke)
                                }
                            }
                        }
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = itemMinHeight)
                        .onSizeChanged { if (it.height > 0 && it.height != rowHeightPx) rowHeightPx = it.height }
                        .selectableGroup()
                ) {
                    tabs.forEachIndexed { index, tab ->
                        val isSelected = tab == selectedTab
                        val itemInteraction = remember(index) { MutableInteractionSource() }
                        val itemPressed by itemInteraction.collectIsPressedAsState()
                        LaunchedEffect(index, itemPressed) { pressedTabs[index] = itemPressed }
                        DisposableEffect(pressedTabs, index) { onDispose { pressedTabs.remove(index) } }

                        val activeTint = if (omniColors.isDuotoneTheme) onPrimary else primary
                        val inactiveTint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (isDark) 0.80f else 0.86f)
                        val contentTint by animateColorAsState(
                            targetValue = if (isSelected) activeTint else inactiveTint,
                            animationSpec = if (reducedMotion) snap() else tween(durationMillis = 180),
                            label = "nav_item_tint"
                        )
                        val iconScaleState = animateFloatAsState(
                            targetValue = when {
                                reducedMotion -> 1f
                                itemPressed -> 0.88f
                                isSelected -> 1.06f
                                else -> 1f
                            },
                            animationSpec = if (reducedMotion) snap() else spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMediumLow),
                            label = "nav_icon_scale"
                        )

                        val strings = LocalOmniStrings.current
                        val tabLabel = when (tab) {
                            OmniTab.HOME -> strings.tabHome
                            OmniTab.TOOLS -> strings.tabTools
                            OmniTab.SETTINGS -> strings.tabSettings
                        }
                        val iconVector = when (tab) {
                            OmniTab.HOME -> if (isSelected) OmniUiIcons.HomeFilled else OmniUiIcons.Home
                            OmniTab.TOOLS -> if (isSelected) OmniBrandIcons.NavToolsGridFilled else OmniBrandIcons.NavToolsGridOutlined
                            OmniTab.SETTINGS -> if (isSelected) OmniUiIcons.SettingsFilled else OmniUiIcons.Settings
                        }

                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = itemMinHeight)
                                .testTag("nav_tab_${tab.name}")
                                .clip(CircleShape)
                                .selectable(
                                    selected = isSelected,
                                    interactionSource = itemInteraction,
                                    indication = null,
                                    role = Role.Tab
                                ) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onSelectTab(tab)
                                }
                                .padding(vertical = 4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = iconVector,
                                contentDescription = null,
                                tint = contentTint,
                                modifier = Modifier
                                    .size(21.dp)
                                    .graphicsLayer {
                                        scaleX = iconScaleState.value
                                        scaleY = iconScaleState.value
                                    }
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = tabLabel,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 11.sp,
                                    lineHeight = 13.sp,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                    platformStyle = PlatformTextStyle(includeFontPadding = false)
                                ),
                                color = contentTint,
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
