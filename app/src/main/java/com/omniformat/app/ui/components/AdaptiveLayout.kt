package com.omniformat.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniformat.app.domain.model.LiquidGlassLevel
import com.omniformat.app.domain.model.MediaCategory
import com.omniformat.app.domain.model.OmniTab
import com.omniformat.app.ui.theme.LocalOmniColors
import com.omniformat.app.ui.theme.LocalOmniStrings
import kotlin.math.roundToInt

/**
 * Window-width adaptive tiers following Material 3 canonical breakpoints:
 * - [COMPACT]: `< 600 dp` (phones in portrait)
 * - [MEDIUM]: `600 .. 839 dp` (unfolded compact foldables / small tablets)
 * - [EXPANDED]: `>= 840 dp` (tablets & landscape foldables — activates left Liquid Glass rail + two-pane split)
 */
enum class OmniWindowLayout {
    COMPACT,
    MEDIUM,
    EXPANDED
}

data class OmniWindowMetrics(
    val layout: OmniWindowLayout,
    val isCompactHeight: Boolean
)

fun resolveOmniWindowLayout(widthDp: Float): OmniWindowLayout = when {
    widthDp >= 840f -> OmniWindowLayout.EXPANDED
    widthDp >= 600f -> OmniWindowLayout.MEDIUM
    else -> OmniWindowLayout.COMPACT
}

fun resolveOmniWindowMetrics(widthDp: Float, heightDp: Float): OmniWindowMetrics =
    OmniWindowMetrics(
        layout = resolveOmniWindowLayout(widthDp),
        isCompactHeight = heightDp < 480f
    )

fun resolveAdaptiveCategoryColumns(layout: OmniWindowLayout): Int = when (layout) {
    OmniWindowLayout.COMPACT -> 2
    OmniWindowLayout.MEDIUM -> 4
    OmniWindowLayout.EXPANDED -> 2
}

internal fun resolveNavRailWidth(fontScale: Float): androidx.compose.ui.unit.Dp =
    (72f * fontScale.coerceAtLeast(1f)).dp.coerceIn(72.dp, 104.dp)

internal fun resolveNavRailReservedWidth(fontScale: Float): androidx.compose.ui.unit.Dp =
    resolveNavRailWidth(fontScale) + 22.dp

/**
 * Vertical Floating Optical Liquid Glass Navigation Rail rendered on [OmniWindowLayout.EXPANDED]
 * tablets and landscape foldables, mirroring [FloatingGlassNavBar]'s AGSL optics and droplet lens.
 */
@Composable
fun FloatingGlassNavRail(
    selectedTab: OmniTab,
    onSelectTab: (OmniTab) -> Unit,
    backdropLayer: GraphicsLayer? = null,
    compactHeight: Boolean = LocalConfiguration.current.screenHeightDp < 480,
    modifier: Modifier = Modifier
) {
    val tabs = OmniTab.entries
    val count = tabs.size
    val selectedIndex = tabs.indexOf(selectedTab).coerceAtLeast(0)
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    val glassLevel = omniColors.liquidGlassLevel
    val isDark = omniColors.isDark
    val primary = MaterialTheme.colorScheme.primary
    val onPrimary = MaterialTheme.colorScheme.onPrimary
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val reducedMotion = rememberReducedMotion()
    val segMinHeight = if (compactHeight) 52.dp else 68.dp
    val railMinHeight = if (compactHeight) 168.dp else 210.dp

    val hasRealBlur = backdropLayer != null &&
        glassLevel != LiquidGlassLevel.NONE &&
        android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S
    val hasOpticalAgsl = hasRealBlur && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU
    val railOrigin = remember { mutableStateOf(Offset.Zero) }

    val animatedIndex by animateFloatAsState(
        targetValue = selectedIndex.toFloat(),
        animationSpec = if (reducedMotion) {
            snap()
        } else {
            spring(
                dampingRatio = if (glassLevel == LiquidGlassLevel.ULTRA) 0.62f else 0.74f,
                stiffness = Spring.StiffnessMediumLow
            )
        },
        label = "nav_rail_index"
    )

    val shellBorderBrush = remember(glassLevel, isDark, omniColors.isDuotoneTheme, omniColors.hairlineDivider) {
        if (omniColors.isDuotoneTheme || glassLevel == LiquidGlassLevel.NONE) {
            Brush.verticalGradient(listOf(omniColors.hairlineDivider, omniColors.hairlineDivider))
        } else {
            Brush.linearGradient(
                listOf(
                    Color.White.copy(alpha = if (isDark) 0.20f else 0.90f),
                    Color.White.copy(alpha = if (isDark) 0.05f else 0.16f),
                    Color.White.copy(alpha = if (isDark) 0.14f else 0.52f)
                )
            )
        }
    }

    Box(
        modifier = modifier
            .fillMaxHeight()
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(start = 14.dp, end = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        val railWidth = resolveNavRailWidth(density.fontScale)
        val allowRailWrap = density.fontScale >= 1.3f
        Box(
            modifier = Modifier
                .widthIn(min = 72.dp, max = 104.dp)
                .width(railWidth)
                .heightIn(min = railMinHeight)
                .shadow(
                    elevation = if (isDark) 12.dp else 10.dp,
                    shape = CircleShape,
                    clip = false,
                    ambientColor = if (isDark) Color(0x99000000) else Color(0x1A000000),
                    spotColor = if (isDark) Color(0x99000000) else Color(0x16000000)
                )
                .onGloballyPositioned { coords ->
                    val pos = coords.positionInRoot()
                    if (railOrigin.value != pos) railOrigin.value = pos
                }
                .clip(CircleShape)
        ) {
            if (hasRealBlur) {
                val railTint = remember(isDark, omniColors.isDuotoneTheme, omniColors.cardBackground) {
                    when {
                        omniColors.isDuotoneTheme -> omniColors.cardBackground.copy(alpha = 0.78f)
                        isDark -> Color(0xFF22242C).copy(alpha = 0.72f)
                        else -> Color.White.copy(alpha = 0.74f)
                    }
                }
                OpticalLiquidGlassBackdrop(
                    backdropLayer = backdropLayer!!,
                    glassLevel = glassLevel,
                    isDark = isDark,
                    isDuotoneTheme = omniColors.isDuotoneTheme,
                    isMonochromeStyle = omniColors.isMonochromeStyle,
                    tintColor = railTint,
                    cornerRadius = 36.dp,
                    bevelWidth = 10.dp,
                    refraction = 3.dp,
                    magnification = 1.0f,
                    blurOverride = 16.dp,
                    originProvider = { railOrigin.value },
                    modifier = Modifier.matchParentSize()
                )
            }

            val shellBg = when {
                hasOpticalAgsl -> Color.Transparent
                hasRealBlur -> (if (isDark) Color(0xFF22242C) else Color.White).copy(alpha = 0.74f)
                else -> omniColors.cardBackground.copy(alpha = 0.96f)
            }
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = railMinHeight)
                    .background(shellBg)
                    .border(0.67.dp, shellBorderBrush, CircleShape)
                    .padding(5.dp)
            ) {
                var segHeightPx by remember(compactHeight) { mutableFloatStateOf(with(density) { segMinHeight.toPx() }) }
                val segHeightDp = with(density) { segHeightPx.toDp() }.coerceAtLeast(segMinHeight)
                val dropletBg = when {
                    omniColors.isDuotoneTheme -> primary
                    isDark -> Color.White.copy(alpha = 0.10f)
                    else -> Color.Black.copy(alpha = 0.065f)
                }
                val dropletBorder = if (omniColors.isDuotoneTheme) {
                    onPrimary.copy(alpha = 0.16f)
                } else {
                    Color.Transparent
                }

                // Vertical sliding calm indicator
                Box(
                    modifier = Modifier
                        .offset { IntOffset(0, (segHeightPx * animatedIndex).roundToInt()) }
                        .fillMaxWidth()
                        .height(segHeightDp)
                        .clip(CircleShape)
                        .background(dropletBg)
                        .border(
                            width = if (dropletBorder == Color.Transparent) 0.dp else 0.75.dp,
                            color = dropletBorder,
                            shape = CircleShape
                        )
                )

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .onSizeChanged { if (it.height > 0) segHeightPx = it.height.toFloat() / count }
                        .selectableGroup()
                        .pointerInput(tabs, segHeightPx) {
                            detectVerticalDragGestures { change, _ ->
                                if (segHeightPx > 1f) {
                                    val idx = (change.position.y / segHeightPx).toInt().coerceIn(0, count - 1)
                                    val target = tabs[idx]
                                    if (target != selectedTab) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onSelectTab(target)
                                    }
                                }
                            }
                        }
                ) {
                    tabs.forEach { tab ->
                        val isSelected = tab == selectedTab
                        val interaction = remember { MutableInteractionSource() }
                        val activeTint = when {
                            omniColors.isDuotoneTheme -> onPrimary
                            else -> primary
                        }
                        val inactiveTint = MaterialTheme.colorScheme.onSurfaceVariant.copy(
                            alpha = if (isDark) 0.80f else 0.86f
                        )
                        val contentTint by animateColorAsState(
                            targetValue = if (isSelected) activeTint else inactiveTint,
                            animationSpec = if (reducedMotion) snap() else tween(180),
                            label = "rail_tint"
                        )
                        val label = when (tab) {
                            OmniTab.HOME -> strings.tabHome
                            OmniTab.TOOLS -> strings.tabTools
                            OmniTab.SETTINGS -> strings.tabSettings
                        }
                        val iconVec = when (tab) {
                            OmniTab.HOME -> if (isSelected) OmniUiIcons.HomeFilled else OmniUiIcons.Home
                            OmniTab.TOOLS -> if (isSelected) OmniBrandIcons.NavToolsGridFilled else OmniBrandIcons.NavToolsGridOutlined
                            OmniTab.SETTINGS -> if (isSelected) OmniUiIcons.SettingsFilled else OmniUiIcons.Settings
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = segMinHeight)
                                .testTag("nav_tab_${tab.name}")
                                .clip(CircleShape)
                                .selectable(
                                    selected = isSelected,
                                    interactionSource = interaction,
                                    indication = null,
                                    role = Role.Tab
                                ) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onSelectTab(tab)
                                }
                                .padding(horizontal = 4.dp, vertical = 4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = iconVec,
                                contentDescription = null,
                                tint = contentTint,
                                modifier = Modifier.size(21.dp)
                            )
                            Spacer(modifier = Modifier.height(3.dp))
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 11.sp,
                                    lineHeight = 13.sp,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                    platformStyle = PlatformTextStyle(includeFontPadding = false)
                                ),
                                color = contentTint,
                                textAlign = TextAlign.Center,
                                maxLines = if (allowRailWrap) 2 else 1,
                                softWrap = allowRailWrap,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Editorial placeholder displayed in the right detail pane on expanded tablets/foldables
 * when the Tools tab is open and no tool workspace has been selected yet.
 */
@Composable
fun TabletWorkspaceEmptyPane(
    modifier: Modifier = Modifier
) {
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    val shape = remember(omniColors.cardCornerRadiusDp) { squircleShape(omniColors.cardCornerRadiusDp) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        OmniCard(
            shape = shape,
            modifier = Modifier.width(340.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                DomainIconBadge(
                    icon = OmniBrandIcons.NavToolsGridOutlined,
                    category = MediaCategory.VIDEO,
                    contentDescription = null,
                    iconSize = 34.dp
                )
                Text(
                    text = strings.v140.tabletEmptySelectToolTitle,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.omniHeading()
                )
                Text(
                    text = strings.v140.tabletEmptySelectToolSubtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}
