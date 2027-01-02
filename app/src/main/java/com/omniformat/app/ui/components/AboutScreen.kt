package com.omniformat.app.ui.components

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniformat.app.R
import com.omniformat.app.domain.model.AppDistribution
import com.omniformat.app.domain.model.AppUpdateState
import com.omniformat.app.ui.theme.LocalOmniColors
import com.omniformat.app.ui.theme.LocalOmniStrings

/**
 * Single source of truth for OmniFormat's About metadata.
 * External links always launch via Android's `ACTION_VIEW` intent (requiring zero permissions).
 * The `foss` flavor ships with zero network access and opens [GITHUB_RELEASES_URL] externally;
 * the `full` flavor optionally uses the in-app updater only when the user checks or enables auto-check.
 */
object OmniAboutConfig {
    const val APP_DISPLAY_NAME = "OmniFormat"
    const val LICENSE_BADGE = "GPL-3.0"
    const val GITHUB_REPO_URL = "https://github.com/luckvyrth/OmniFormat"
    const val GITHUB_RELEASES_URL = "$GITHUB_REPO_URL/releases/latest"

    fun isSafeExternalHttpsUrl(url: String): Boolean {
        val trimmed = url.trim()
        return trimmed.startsWith("https://") && trimmed.length > "https://".length && !trimmed.any { it.isWhitespace() }
    }

    /**
     * Launches an external HTTPS link via Android's ACTION_VIEW intent without
     * requiring any INTERNET permission inside the app.
     */
    fun openExternalUrl(context: Context, url: String): Boolean {
        val trimmed = url.trim()
        if (!isSafeExternalHttpsUrl(trimmed)) return false
        val uri = Uri.parse(trimmed)
        val browsable = Intent(Intent.ACTION_VIEW, uri)
            .addCategory(Intent.CATEGORY_BROWSABLE)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { context.startActivity(browsable); true }.getOrDefault(false)) {
            return true
        }
        val fallback = Intent(Intent.ACTION_VIEW, uri)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { context.startActivity(fallback); true }.getOrDefault(false)
    }

    fun resolveVersionLabel(context: Context): String {
        val raw = runCatching {
            val pm = context.packageManager
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(context.packageName, 0)
            }
            info.versionName?.takeIf { it.isNotBlank() }
        }.getOrNull() ?: "1.0.0"
        return if (raw.startsWith("v", ignoreCase = true)) raw else "v$raw"
    }
}

/**
 * Renders the full-bleed matte Ebony-Olive V8 app icon natively by compositing
 * the existing adaptive foreground over the exact olive gradient (zero extra APK bytes).
 */
@Composable
fun OmniBrandV8Icon(
    size: Dp,
    cornerRadius: Dp,
    modifier: Modifier = Modifier,
    elevation: Dp = 0.dp
) {
    val shape = remember(cornerRadius) { SquircleShape(cornerRadius) }
    val bgBrush = remember {
        Brush.linearGradient(
            colors = listOf(
                Color(0xFF52594B),
                Color(0xFF4D5346),
                Color(0xFF464C3F)
            )
        )
    }
    Box(
        modifier = modifier
            .size(size)
            .then(
                if (elevation > 0.dp) {
                    Modifier.shadow(
                        elevation = elevation,
                        shape = shape,
                        ambientColor = Color.Black.copy(alpha = 0.22f),
                        spotColor = Color.Black.copy(alpha = 0.18f)
                    )
                } else {
                    Modifier
                }
            )
            .clip(shape)
            .background(bgBrush),
        contentAlignment = Alignment.Center
    ) {
        Image(
            painter = painterResource(id = R.drawable.ic_launcher_foreground),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    // Adaptive icon foreground is 108dp with 72dp visible center -> 1.5x fills full-bleed 1:1
                    scaleX = 1.5f
                    scaleY = 1.5f
                }
        )
    }
}

/**
 * Clean, airy Level-2 About screen inspired by prism_ui / FlClash:
 * - Centered full-bleed V8 icon, app name, version + edition + license badges, concise 2-line tagline
 * - Single "More" card with "Project", single-line "Check for updates", optional "Auto-check on launch"
 *   (full edition only), and "Open-Source Licenses & Privacy" entry
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AboutScreenContent(
    topContentPadding: Dp,
    onShowMessage: (String) -> Unit,
    listState: LazyListState = rememberLazyListState(),
    updateState: AppUpdateState = AppUpdateState.Idle,
    autoCheckUpdates: Boolean = false,
    onCheckForUpdates: () -> Unit = {},
    onToggleAutoCheckUpdates: (Boolean) -> Unit = {},
    onOpenLicenses: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    val haptic = LocalHapticFeedback.current
    val versionLabel = remember(context) { OmniAboutConfig.resolveVersionLabel(context) }
    val cardShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(omniColors.cardCornerRadiusDp)
    }
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val repoUrl = OmniAboutConfig.GITHUB_REPO_URL.trim()
    val repoSubtitle = remember(repoUrl, strings) {
        if (repoUrl.isNotEmpty()) {
            repoUrl.removePrefix("https://").removePrefix("http://").trimEnd('/')
        } else {
            strings.mediaExtras.aboutProjectPlaceholderSub
        }
    }
    val accentInk = omniColors.accentInk
    val badgeShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(
            resolveAdaptiveTileCornerDp(
                omniColors.cardCornerRadiusDp,
                ratio = 0.48f,
                minDp = 8f,
                maxDp = 12f
            )
        )
    }

    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 20.dp,
            end = 20.dp,
            top = topContentPadding + 16.dp,
            bottom = navBottom + 36.dp
        ),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // 1. Airy Brand Hero (directly on canvas, zero heavy outer card)
        item(key = "about_hero") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp, bottom = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                OmniBrandV8Icon(
                    size = 94.dp,
                    cornerRadius = 24.dp,
                    elevation = if (omniColors.isDark) 0.dp else 10.dp
                )
                Spacer(modifier = Modifier.height(20.dp))
                Text(
                    text = OmniAboutConfig.APP_DISPLAY_NAME,
                    style = MaterialTheme.typography.headlineMedium.copy(
                        fontSize = 27.sp,
                        letterSpacing = (-0.5).sp
                    ),
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Spacer(modifier = Modifier.height(12.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // Version badge (primary filled)
                    Box(
                        modifier = Modifier
                            .clip(badgeShape)
                            .background(MaterialTheme.colorScheme.primary)
                            .padding(horizontal = 12.dp, vertical = 5.dp)
                    ) {
                        Text(
                            text = versionLabel,
                            style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            softWrap = false
                        )
                    }
                    // Edition badge (FOSS / Full)
                    Box(
                        modifier = Modifier
                            .clip(badgeShape)
                            .background(omniColors.accentContainer)
                            .border(0.75.dp, omniColors.subtleBorder, badgeShape)
                            .padding(horizontal = 12.dp, vertical = 5.dp)
                    ) {
                        Text(
                            text = if (AppDistribution.isFossFlavor) {
                                strings.v140.editionFossLabel
                            } else {
                                strings.v140.editionFullLabel
                            },
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = omniColors.accentInk,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            softWrap = false
                        )
                    }
                    // License badge (clean surface badge)
                    Box(
                        modifier = Modifier
                            .clip(badgeShape)
                            .background(omniColors.cardBackground)
                            .border(0.75.dp, omniColors.subtleBorder, badgeShape)
                            .padding(horizontal = 12.dp, vertical = 5.dp)
                    ) {
                        Text(
                            text = OmniAboutConfig.LICENSE_BADGE,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            softWrap = false
                        )
                    }
                }
                Spacer(modifier = Modifier.height(18.dp))
                Text(
                    text = strings.mediaExtras.aboutTagline,
                    style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 24.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 12.dp)
                )
            }
        }

        // 2. "More" section -> "Project", in-app "Check for updates", and auto-check toggle
        item(key = "about_more_section") {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = strings.mediaExtras.aboutSectionMore,
                    style = MaterialTheme.typography.labelLarge.copy(letterSpacing = 0.25.sp),
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .padding(start = 6.dp, bottom = 2.dp)
                        .omniHeading()
                )

                OmniCard(
                    shape = cardShape,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(cardShape)
                    ) {
                        AboutExternalLinkRow(
                            icon = OmniBrandIcons.CodeSlash,
                            iconTint = accentInk,
                            title = strings.mediaExtras.aboutProjectTitle,
                            subtitle = repoSubtitle,
                            enabled = repoUrl.isNotEmpty(),
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                if (repoUrl.isEmpty()) {
                                    onShowMessage(strings.mediaExtras.aboutProjectComingSoonBanner)
                                } else if (!OmniAboutConfig.openExternalUrl(context, repoUrl)) {
                                    onShowMessage(strings.mediaExtras.aboutNoBrowserBanner)
                                }
                            }
                        )
                        HorizontalDivider(
                            modifier = Modifier.padding(start = 54.dp, end = 16.dp),
                            thickness = 0.67.dp,
                            color = omniColors.subtleBorder
                        )
                        AboutCheckUpdateRow(
                            iconTint = accentInk,
                            title = strings.mediaExtras.aboutCheckUpdateTitle,
                            updateState = if (AppDistribution.hasInAppUpdater) updateState else AppUpdateState.Idle,
                            latestBadge = strings.appUpdate.statusLatestBadge,
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                if (AppDistribution.hasInAppUpdater) {
                                    onCheckForUpdates()
                                } else if (!OmniAboutConfig.openExternalUrl(context, OmniAboutConfig.GITHUB_RELEASES_URL)) {
                                    onShowMessage(strings.mediaExtras.aboutNoBrowserBanner)
                                }
                            }
                        )
                        if (AppDistribution.hasInAppUpdater) {
                            HorizontalDivider(
                                modifier = Modifier.padding(start = 54.dp, end = 16.dp),
                                thickness = 0.67.dp,
                                color = omniColors.subtleBorder
                            )
                            AboutAutoCheckRow(
                                iconTint = accentInk,
                                title = strings.appUpdate.autoCheckTitle,
                                checked = autoCheckUpdates,
                                onCheckedChange = { enabled ->
                                    onToggleAutoCheckUpdates(enabled)
                                }
                            )
                        }
                        HorizontalDivider(
                            modifier = Modifier.padding(start = 54.dp, end = 16.dp),
                            thickness = 0.67.dp,
                            color = omniColors.subtleBorder
                        )
                        AboutLicensesRow(
                            iconTint = accentInk,
                            title = strings.v140.aboutLicensesTitle,
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onOpenLicenses()
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AboutExternalLinkRow(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    subtitle: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val rowInteraction = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .pressSurfaceGlow(
                interactionSource = rowInteraction,
                glowColor = MaterialTheme.colorScheme.onSurface,
                maxAlpha = 0.06f
            )
            .clickable(
                interactionSource = rowInteraction,
                indication = null,
                role = Role.Button,
                onClick = onClick
            )
            .padding(horizontal = 16.dp, vertical = 15.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(24.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Icon(
            imageVector = OmniUiIcons.OpenInNew,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(
                alpha = if (enabled) 0.85f else 0.45f
            ),
            modifier = Modifier.size(20.dp)
        )
    }
}

@Composable
private fun AboutCheckUpdateRow(
    iconTint: Color,
    title: String,
    updateState: AppUpdateState,
    latestBadge: String,
    onClick: () -> Unit
) {
    val rowInteraction = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .pressSurfaceGlow(
                interactionSource = rowInteraction,
                glowColor = MaterialTheme.colorScheme.onSurface,
                maxAlpha = 0.06f
            )
            .clickable(
                interactionSource = rowInteraction,
                indication = null,
                role = Role.Button,
                onClick = onClick
            )
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Icon(
            imageVector = OmniBrandIcons.ReleaseUpdate,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(24.dp)
        )
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        when (updateState) {
            is AppUpdateState.Checking,
            is AppUpdateState.Downloading,
            is AppUpdateState.Verifying -> {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = iconTint,
                    trackColor = iconTint.copy(alpha = 0.16f)
                )
            }

            is AppUpdateState.Available -> {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(iconTint)
                    )
                    Text(
                        text = formatUpdateVersionLabel(updateState.release.versionName),
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontFeatureSettings = "tnum"
                        ),
                        fontWeight = FontWeight.SemiBold,
                        color = iconTint,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        softWrap = false
                    )
                    Icon(
                        imageVector = OmniBrandIcons.ActionChevronRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            is AppUpdateState.ReadyToInstall -> {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(iconTint)
                    )
                    Text(
                        text = formatUpdateVersionLabel(updateState.release.versionName),
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontFeatureSettings = "tnum"
                        ),
                        fontWeight = FontWeight.SemiBold,
                        color = iconTint,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        softWrap = false
                    )
                    Icon(
                        imageVector = OmniBrandIcons.ActionChevronRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            is AppUpdateState.UpToDate -> {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = latestBadge,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        softWrap = false
                    )
                    Icon(
                        imageVector = OmniBrandIcons.ActionChevronRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            AppUpdateState.Idle,
            is AppUpdateState.Error -> {
                Icon(
                    imageVector = if (AppDistribution.hasInAppUpdater) {
                        OmniBrandIcons.ActionChevronRight
                    } else {
                        OmniUiIcons.OpenInNew
                    },
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
private fun AboutAutoCheckRow(
    iconTint: Color,
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val rowInteraction = remember { MutableInteractionSource() }
    val haptic = LocalHapticFeedback.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .pressSurfaceGlow(
                interactionSource = rowInteraction,
                glowColor = MaterialTheme.colorScheme.onSurface,
                maxAlpha = 0.06f
            )
            .toggleable(
                value = checked,
                interactionSource = rowInteraction,
                indication = null,
                role = Role.Switch
            ) { next ->
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onCheckedChange(next)
            }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Icon(
            imageVector = OmniUiIcons.Refresh,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(24.dp)
        )
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        LiquidGlassSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            decorativeOnly = true
        )
    }
}

@Composable
private fun AboutLicensesRow(
    iconTint: Color,
    title: String,
    onClick: () -> Unit
) {
    val rowInteraction = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .pressSurfaceGlow(
                interactionSource = rowInteraction,
                glowColor = MaterialTheme.colorScheme.onSurface,
                maxAlpha = 0.06f
            )
            .clickable(
                interactionSource = rowInteraction,
                indication = null,
                role = Role.Button,
                onClick = onClick
            )
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Icon(
            imageVector = OmniBrandIcons.DocumentSheet,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(24.dp)
        )
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Icon(
            imageVector = OmniBrandIcons.ActionChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
            modifier = Modifier.size(20.dp)
        )
    }
}
