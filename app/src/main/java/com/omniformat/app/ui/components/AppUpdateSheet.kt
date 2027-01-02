package com.omniformat.app.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniformat.app.domain.model.AppUpdateErrorReason
import com.omniformat.app.domain.model.AppUpdateReleaseInfo
import com.omniformat.app.domain.model.AppUpdateState
import com.omniformat.app.ui.theme.AppUpdateStrings
import com.omniformat.app.ui.theme.LocalOmniColors
import com.omniformat.app.ui.theme.LocalOmniStrings
import java.util.Locale

internal fun formatUpdateVersionLabel(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return ""
    return if (trimmed.startsWith("v", ignoreCase = true)) trimmed else "v$trimmed"
}

internal fun formatUpdateBytes(bytes: Long): String {
    val safe = bytes.coerceAtLeast(0L)
    return when {
        safe < 1024L -> "$safe B"
        safe < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", safe / 1024.0)
        safe < 1024L * 1024L * 1024L -> String.format(Locale.US, "%.1f MB", safe / (1024.0 * 1024.0))
        else -> String.format(Locale.US, "%.2f GB", safe / (1024.0 * 1024.0 * 1024.0))
    }
}

private fun resolveErrorMessage(strings: AppUpdateStrings, reason: AppUpdateErrorReason): String =
    when (reason) {
        AppUpdateErrorReason.NETWORK_TIMEOUT -> strings.errorNetworkTimeout
        AppUpdateErrorReason.RATE_LIMITED -> strings.errorRateLimited
        AppUpdateErrorReason.NO_COMPATIBLE_ASSET -> strings.errorNoCompatibleAsset
        AppUpdateErrorReason.HASH_MISMATCH -> strings.errorHashMismatch
        AppUpdateErrorReason.INVALID_PACKAGE -> strings.errorInvalidPackage
        AppUpdateErrorReason.STORAGE_OR_IO -> strings.errorStorageOrIo
        AppUpdateErrorReason.UNKNOWN -> strings.errorUnknown
    }

/**
 * Concentric superellipse bottom sheet handling the full in-app update lifecycle:
 * [AppUpdateState.Available], [AppUpdateState.Downloading], [AppUpdateState.Verifying],
 * [AppUpdateState.ReadyToInstall] (permission & install), and [AppUpdateState.Error].
 *
 * Strictly obeys OmniFormat's duotone contrast rule (zero third hue when
 * `omniColors.isDuotoneTheme == true`) and uses equal-width squircle buttons exclusively.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppUpdateSheet(
    state: AppUpdateState,
    onDismiss: () -> Unit,
    onStartDownload: (AppUpdateReleaseInfo) -> Unit,
    onCancelDownload: () -> Unit,
    onInstallApk: (AppUpdateState.ReadyToInstall) -> Unit,
    onGrantInstallPermission: () -> Unit,
    onRetryCheck: () -> Unit,
    onOpenReleaseInBrowser: (String?) -> Unit,
    modifier: Modifier = Modifier
) {
    val isVisible = state is AppUpdateState.Available ||
        state is AppUpdateState.Downloading ||
        state is AppUpdateState.Verifying ||
        state is AppUpdateState.ReadyToInstall ||
        state is AppUpdateState.Error
    if (!isVisible) return

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    val updateStrings = strings.appUpdate

    val tileCornerDp = remember(omniColors.cardCornerRadiusDp) {
        resolveAdaptiveTileCornerDp(
            cardCornerRadiusDp = omniColors.cardCornerRadiusDp,
            ratio = 0.62f,
            minDp = 12f,
            maxDp = 18f
        )
    }
    val blockShape = remember(tileCornerDp) { squircleShape(tileCornerDp) }
    val innerChipShape = remember { SquircleShape(10.dp) }
    val accentInk = if (omniColors.isDuotoneTheme) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.primary
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = AsymmetricSquircleShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = omniColors.sheetBackground,
        scrimColor = omniColors.sheetScrim,
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) },
        dragHandle = null,
        modifier = modifier
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .sheetBoundaryBorder(omniColors)
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            OmniSheetDragHandle()

            when (state) {
                is AppUpdateState.Available -> AvailableContent(
                    state = state,
                    strings = updateStrings,
                    accentInk = accentInk,
                    blockShape = blockShape,
                    chipShape = innerChipShape,
                    onLater = onDismiss,
                    onDownload = { onStartDownload(state.release) },
                    onOpenBrowser = { onOpenReleaseInBrowser(state.release.htmlUrl) }
                )

                is AppUpdateState.Downloading -> DownloadingContent(
                    state = state,
                    strings = updateStrings,
                    accentInk = accentInk,
                    blockShape = blockShape,
                    chipShape = innerChipShape,
                    onCancel = onCancelDownload
                )

                is AppUpdateState.Verifying -> VerifyingContent(
                    state = state,
                    strings = updateStrings,
                    accentInk = accentInk,
                    blockShape = blockShape,
                    chipShape = innerChipShape
                )

                is AppUpdateState.ReadyToInstall -> ReadyToInstallContent(
                    state = state,
                    strings = updateStrings,
                    accentInk = accentInk,
                    blockShape = blockShape,
                    chipShape = innerChipShape,
                    onLater = onDismiss,
                    onGrantPermission = onGrantInstallPermission,
                    onInstallNow = { onInstallApk(state) }
                )

                is AppUpdateState.Error -> ErrorContent(
                    state = state,
                    strings = updateStrings,
                    accentInk = accentInk,
                    blockShape = blockShape,
                    onOpenBrowser = { onOpenReleaseInBrowser(state.release?.htmlUrl) },
                    onRetry = onRetryCheck
                )

                AppUpdateState.Idle,
                AppUpdateState.Checking,
                is AppUpdateState.UpToDate -> Unit
            }
        }
    }
}

@Composable
private fun UpdateSheetHeader(
    icon: ImageVector,
    title: String,
    iconTint: Color,
    chipShape: SquircleShape,
    versionBadge: String? = null
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(SquircleShape(14.dp))
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(22.dp)
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (!versionBadge.isNullOrBlank()) {
                Box(
                    modifier = Modifier
                        .clip(chipShape)
                        .background(MaterialTheme.colorScheme.primaryContainer)
                        .padding(horizontal = 9.dp, vertical = 3.dp)
                ) {
                    Text(
                        text = versionBadge,
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontFeatureSettings = "tnum"
                        ),
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun AvailableContent(
    state: AppUpdateState.Available,
    strings: AppUpdateStrings,
    accentInk: Color,
    blockShape: SquircleShape,
    chipShape: SquircleShape,
    onLater: () -> Unit,
    onDownload: () -> Unit,
    onOpenBrowser: () -> Unit
) {
    val omniColors = LocalOmniColors.current
    val currentTag = formatUpdateVersionLabel(state.currentVersion)
    val nextTag = formatUpdateVersionLabel(state.release.versionName)
    val sizeText = remember(state.release.apkSizeBytes) { formatUpdateBytes(state.release.apkSizeBytes) }
    val changelogText = remember(state.release.releaseNotes, strings.changelogEmpty) {
        state.release.releaseNotes.trim().ifEmpty { strings.changelogEmpty }
    }

    UpdateSheetHeader(
        icon = OmniBrandIcons.ReleaseUpdate,
        title = strings.sheetTitleAvailable,
        iconTint = accentInk,
        chipShape = chipShape,
        versionBadge = "$currentTag → $nextTag"
    )

    // Package info card (ABI + size + SHA-256 readiness)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(blockShape)
            .background(omniColors.insetBackground)
            .border(0.67.dp, omniColors.hairlineDivider, blockShape)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .clip(SquircleShape(8.dp))
                    .background(omniColors.cardBackground)
                    .border(0.6.dp, omniColors.hairlineDivider, SquircleShape(8.dp))
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            ) {
                Text(
                    text = state.release.matchedAbi,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFeatureSettings = "tnum"
                    ),
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    softWrap = false
                )
            }
            Text(
                text = state.release.apkAssetName,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = OmniUiIcons.Shield,
                contentDescription = null,
                tint = accentInk,
                modifier = Modifier.size(15.dp)
            )
            Text(
                text = strings.packageSubtitle(sizeText),
                style = MaterialTheme.typography.bodySmall.copy(
                    fontFeatureSettings = "tnum"
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }

    // Scrollable release notes capped in height to keep action buttons comfortably visible
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = strings.changelogHeader,
            style = MaterialTheme.typography.labelLarge.copy(letterSpacing = 0.2.sp),
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 2.dp)
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp, max = 220.dp)
                .clip(blockShape)
                .background(omniColors.insetBackground)
                .border(0.67.dp, omniColors.hairlineDivider, blockShape)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 14.dp, vertical = 12.dp)
        ) {
            Text(
                text = changelogText,
                style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 21.sp),
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }

    Spacer(modifier = Modifier.height(2.dp))

    // Equal-width dual squircle buttons
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        UpdateSecondaryButton(
            text = strings.actionLater,
            onClick = onLater,
            height = 54.dp,
            modifier = Modifier.weight(1f)
        )
        OmniPrimaryButton(
            onClick = onDownload,
            height = 54.dp,
            contentPadding = PaddingValues(horizontal = 10.dp),
            modifier = Modifier.weight(1f)
        ) {
            Text(
                text = strings.actionDownloadInstall,
                style = MaterialTheme.typography.labelLarge.copy(lineHeight = 17.sp),
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }

    // Light external release link
    UpdateTextLink(
        text = strings.actionOpenBrowser,
        tint = accentInk,
        onClick = onOpenBrowser
    )
}

@Composable
private fun DownloadingContent(
    state: AppUpdateState.Downloading,
    strings: AppUpdateStrings,
    accentInk: Color,
    blockShape: SquircleShape,
    chipShape: SquircleShape,
    onCancel: () -> Unit
) {
    val omniColors = LocalOmniColors.current
    val currentTag = formatUpdateVersionLabel(state.currentVersion)
    val nextTag = formatUpdateVersionLabel(state.release.versionName)
    val hasTotal = state.totalBytes > 0L
    val rawFraction = if (hasTotal) {
        (state.downloadedBytes.toFloat() / state.totalBytes.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val animatedFraction by animateFloatAsState(
        targetValue = rawFraction,
        animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
        label = "update_download_progress"
    )
    val percentText = if (hasTotal) {
        "${(rawFraction * 100f).toInt()}%"
    } else {
        "…"
    }
    val downloadedText = formatUpdateBytes(state.downloadedBytes)
    val byteSummary = if (hasTotal) {
        "$downloadedText / ${formatUpdateBytes(state.totalBytes)}"
    } else {
        downloadedText
    }
    val barShape = remember { SquircleShape(5.dp) }

    UpdateSheetHeader(
        icon = OmniBrandIcons.ReleaseUpdate,
        title = strings.sheetTitleDownloading,
        iconTint = accentInk,
        chipShape = chipShape,
        versionBadge = "$currentTag → $nextTag"
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(blockShape)
            .background(omniColors.insetBackground)
            .border(0.67.dp, omniColors.hairlineDivider, blockShape)
            .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = state.release.apkAssetName,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = percentText,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontFeatureSettings = "tnum"
                ),
                fontWeight = FontWeight.Bold,
                color = accentInk,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                softWrap = false
            )
        }

        if (hasTotal) {
            LinearProgressIndicator(
                progress = { animatedFraction },
                color = MaterialTheme.colorScheme.primary,
                trackColor = omniColors.cardBackground,
                drawStopIndicator = {},
                gapSize = 0.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(barShape)
            )
        } else {
            LinearProgressIndicator(
                color = MaterialTheme.colorScheme.primary,
                trackColor = omniColors.cardBackground,
                gapSize = 0.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(barShape)
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = byteSummary,
                style = MaterialTheme.typography.bodySmall.copy(
                    fontFeatureSettings = "tnum"
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                softWrap = false
            )
            Text(
                text = state.release.matchedAbi,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFeatureSettings = "tnum"
                ),
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                softWrap = false
            )
        }
    }

    Spacer(modifier = Modifier.height(2.dp))

    UpdateSecondaryButton(
        text = strings.actionCancelDownload,
        onClick = onCancel,
        height = 50.dp,
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun VerifyingContent(
    state: AppUpdateState.Verifying,
    strings: AppUpdateStrings,
    accentInk: Color,
    blockShape: SquircleShape,
    chipShape: SquircleShape
) {
    val omniColors = LocalOmniColors.current
    val currentTag = formatUpdateVersionLabel(state.currentVersion)
    val nextTag = formatUpdateVersionLabel(state.release.versionName)

    UpdateSheetHeader(
        icon = OmniUiIcons.Shield,
        title = strings.sheetTitleVerifying,
        iconTint = accentInk,
        chipShape = chipShape,
        versionBadge = "$currentTag → $nextTag"
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(blockShape)
            .background(omniColors.insetBackground)
            .border(0.67.dp, omniColors.hairlineDivider, blockShape)
            .semantics { liveRegion = LiveRegionMode.Polite }
            .padding(horizontal = 20.dp, vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(34.dp),
            strokeWidth = 3.dp,
            color = accentInk,
            trackColor = MaterialTheme.colorScheme.primaryContainer
        )
        Text(
            text = strings.verifyingHint,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center
        )
        Text(
            text = state.release.apkAssetName,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun ReadyToInstallContent(
    state: AppUpdateState.ReadyToInstall,
    strings: AppUpdateStrings,
    accentInk: Color,
    blockShape: SquircleShape,
    chipShape: SquircleShape,
    onLater: () -> Unit,
    onGrantPermission: () -> Unit,
    onInstallNow: () -> Unit
) {
    val omniColors = LocalOmniColors.current
    val currentTag = formatUpdateVersionLabel(state.currentVersion)
    val nextTag = formatUpdateVersionLabel(state.release.versionName)
    val title = if (state.needsInstallPermission) {
        strings.sheetTitlePermission
    } else {
        strings.sheetTitleReady
    }
    val headerIcon = if (state.needsInstallPermission) {
        OmniUiIcons.LockOpen
    } else {
        OmniUiIcons.CheckCircle
    }

    UpdateSheetHeader(
        icon = headerIcon,
        title = title,
        iconTint = accentInk,
        chipShape = chipShape,
        versionBadge = "$currentTag → $nextTag"
    )

    // Verified SHA-256 summary block
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(blockShape)
            .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f))
            .border(0.67.dp, omniColors.hairlineDivider, blockShape)
            .semantics { liveRegion = LiveRegionMode.Polite }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = strings.verifiedSummary,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onPrimaryContainer
        )
        if (state.verifiedSha256.isNotBlank()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(SquircleShape(10.dp))
                    .background(omniColors.cardBackground)
                    .border(0.5.dp, omniColors.hairlineDivider, SquircleShape(10.dp))
                    .padding(horizontal = 10.dp, vertical = 8.dp)
            ) {
                Text(
                    text = "SHA-256: ${state.verifiedSha256.lowercase(Locale.US)}",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = FontFamily.Monospace,
                        lineHeight = 16.sp
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }

    // Permission rationale or upgrade safety note
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(blockShape)
            .background(omniColors.insetBackground)
            .border(0.67.dp, omniColors.hairlineDivider, blockShape)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            imageVector = if (state.needsInstallPermission) OmniUiIcons.LockOpen else OmniUiIcons.Info,
            contentDescription = null,
            tint = accentInk,
            modifier = Modifier
                .padding(top = 1.dp)
                .size(18.dp)
        )
        Text(
            text = if (state.needsInstallPermission) {
                strings.permissionRationale
            } else {
                strings.readyToInstallNote
            },
            style = MaterialTheme.typography.bodySmall.copy(lineHeight = 19.sp),
            color = MaterialTheme.colorScheme.onSurface
        )
    }

    Spacer(modifier = Modifier.height(2.dp))

    if (state.needsInstallPermission) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            UpdateSecondaryButton(
                text = strings.actionLater,
                onClick = onLater,
                height = 54.dp,
                modifier = Modifier.weight(1f)
            )
            OmniPrimaryButton(
                onClick = onGrantPermission,
                height = 54.dp,
                contentPadding = PaddingValues(horizontal = 10.dp),
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    text = strings.actionGrantInstallPermission,
                    style = MaterialTheme.typography.labelLarge.copy(lineHeight = 17.sp),
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    } else {
        OmniPrimaryButton(
            onClick = onInstallNow,
            height = 52.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = strings.actionInstallNow,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun ErrorContent(
    state: AppUpdateState.Error,
    strings: AppUpdateStrings,
    accentInk: Color,
    blockShape: SquircleShape,
    onOpenBrowser: () -> Unit,
    onRetry: () -> Unit
) {
    val omniColors = LocalOmniColors.current
    val errorTint = if (omniColors.isDuotoneTheme) {
        accentInk
    } else {
        MaterialTheme.colorScheme.error
    }
    val message = remember(state.reason, strings) {
        resolveErrorMessage(strings, state.reason)
    }

    UpdateSheetHeader(
        icon = OmniUiIcons.ErrorOutline,
        title = strings.sheetTitleError,
        iconTint = errorTint,
        chipShape = SquircleShape(10.dp),
        versionBadge = state.release?.let {
            "${formatUpdateVersionLabel(state.currentVersion)} → ${formatUpdateVersionLabel(it.versionName)}"
        }
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(blockShape)
            .background(omniColors.insetBackground)
            .border(0.67.dp, omniColors.hairlineDivider, blockShape)
            .semantics { liveRegion = LiveRegionMode.Polite }
            .padding(horizontal = 14.dp, vertical = 14.dp)
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 21.sp),
            color = MaterialTheme.colorScheme.onSurface
        )
    }

    Spacer(modifier = Modifier.height(2.dp))

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        UpdateSecondaryButton(
            text = strings.actionOpenBrowser,
            onClick = onOpenBrowser,
            height = 54.dp,
            modifier = Modifier.weight(1f)
        )
        OmniPrimaryButton(
            onClick = onRetry,
            height = 54.dp,
            contentPadding = PaddingValues(horizontal = 10.dp),
            modifier = Modifier.weight(1f)
        ) {
            Text(
                text = strings.actionRetry,
                style = MaterialTheme.typography.labelLarge.copy(lineHeight = 17.sp),
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun UpdateSecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 50.dp
) {
    val omniColors = LocalOmniColors.current
    val haptic = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val buttonShape = remember { SquircleShape(16.dp) }
    val bgColor = if (omniColors.isDuotoneTheme) {
        omniColors.cardBackground
    } else {
        omniColors.insetBackground
    }

    Box(
        modifier = modifier
            .heightIn(min = height.coerceAtLeast(48.dp))
            .liquidPressScale(interaction, pressedScaleX = 0.975f, pressedScaleY = 0.965f)
            .clip(buttonShape)
            .background(bgColor)
            .border(0.75.dp, omniColors.hairlineDivider, buttonShape)
            .pressSurfaceGlow(
                interactionSource = interaction,
                glowColor = MaterialTheme.colorScheme.onSurface,
                maxAlpha = 0.07f
            )
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button
            ) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }
            .padding(horizontal = 10.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge.copy(lineHeight = 17.sp),
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun UpdateTextLink(
    text: String,
    tint: Color,
    onClick: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val linkShape = remember { SquircleShape(12.dp) }
    Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier
                .omniMinTouchTarget()
                .clip(linkShape)
                .pressSurfaceGlow(
                    interactionSource = interaction,
                    glowColor = tint,
                    maxAlpha = 0.08f
                )
                .clickable(
                    interactionSource = interaction,
                    indication = null,
                    role = Role.Button
                ) {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onClick()
                }
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Medium,
                color = tint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Icon(
                imageVector = OmniUiIcons.OpenInNew,
                contentDescription = null,
                tint = tint.copy(alpha = 0.85f),
                modifier = Modifier.size(15.dp)
            )
        }
    }
}
