package com.omniformat.app.ui.components

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniformat.app.domain.model.AppDistribution
import com.omniformat.app.ui.theme.LocalOmniColors
import com.omniformat.app.ui.theme.LocalOmniStrings
import com.omniformat.app.ui.theme.OmniStrings
import java.net.URI
import java.util.Locale

private val ALLOWED_LICENSE_HOSTS = setOf("github.com")

internal fun isAllowedLicenseHttpsUrl(url: String): Boolean {
    val trimmed = url.trim()
    if (!OmniAboutConfig.isSafeExternalHttpsUrl(trimmed)) return false
    val uri = runCatching { URI(trimmed) }.getOrNull() ?: return false
    val scheme = uri.scheme?.lowercase(Locale.ROOT)
    val host = uri.host?.lowercase(Locale.ROOT)
    return scheme == "https" && host != null && host in ALLOWED_LICENSE_HOSTS && uri.userInfo == null
}

@Immutable
private data class OpenSourceComponentNotice(
    val name: String,
    val version: String,
    val copyright: String,
    val license: String,
    val detail: String
)

private fun buildOpenSourceNotices(
    appVersion: String,
    strings: OmniStrings
): List<OpenSourceComponentNotice> {
    val v140 = strings.v140
    return buildList {
        add(
            OpenSourceComponentNotice(
                name = "OmniFormat",
                version = appVersion,
                copyright = "© OmniFormat Contributors",
                license = "GPL-3.0",
                detail = v140.licenseDescOmniFormat
            )
        )
        add(
            OpenSourceComponentNotice(
                name = "FFmpegKit",
                version = "8.1.9",
                copyright = "© FFmpegKit Maintained",
                license = "GPL-3.0",
                detail = v140.licenseDescFfmpegKit
            )
        )
        add(
            OpenSourceComponentNotice(
                name = "PDFBox-Android",
                version = "2.0.27.0",
                copyright = "© Tom Roush / Apache PDFBox",
                license = "Apache-2.0",
                detail = v140.licenseDescPdfBox
            )
        )
        add(
            OpenSourceComponentNotice(
                name = "BouncyCastle",
                version = "1.72",
                copyright = "© The Legion of the Bouncy Castle Inc.",
                license = "MIT",
                detail = v140.licenseDescBouncyCastle
            )
        )
        add(
            OpenSourceComponentNotice(
                name = "CommonMark",
                version = "0.24.0",
                copyright = "© Atlassian / CommonMark",
                license = "BSD-2-Clause",
                detail = v140.licenseDescCommonMark
            )
        )
        add(
            OpenSourceComponentNotice(
                name = "AndroidSVG",
                version = "1.4",
                copyright = "© Paul LeBeau / AndroidSVG",
                license = "Apache-2.0",
                detail = v140.licenseDescAndroidSvg
            )
        )
        add(
            OpenSourceComponentNotice(
                name = "Apache Commons Compress",
                version = "1.27.1",
                copyright = "© The Apache Software Foundation",
                license = "Apache-2.0",
                detail = v140.licenseDescCommonsCompress
            )
        )
        add(
            OpenSourceComponentNotice(
                name = "Apache Commons Codec & Lang3",
                version = "1.17.1 / 3.16.0",
                copyright = "© The Apache Software Foundation",
                license = "Apache-2.0",
                detail = v140.licenseDescCommonsCodecLang
            )
        )
        add(
            OpenSourceComponentNotice(
                name = "Tukaani XZ",
                version = "1.10",
                copyright = "© Tukaani Project",
                license = "0BSD / Public Domain",
                detail = v140.licenseDescTukaaniXz
            )
        )
        add(
            OpenSourceComponentNotice(
                name = "Zip4j",
                version = "2.11.5",
                copyright = "© Srikanth Reddy Lingala",
                license = "Apache-2.0",
                detail = v140.licenseDescZip4j
            )
        )
        add(
            OpenSourceComponentNotice(
                name = "Brotli Decoder",
                version = "0.1.2",
                copyright = "© Google LLC / Brotli",
                license = "MIT",
                detail = v140.licenseDescBrotli
            )
        )
        add(
            OpenSourceComponentNotice(
                name = "ZXing Core",
                version = "3.5.3",
                copyright = "© ZXing Authors",
                license = "Apache-2.0",
                detail = v140.licenseDescZxing
            )
        )
        add(
            OpenSourceComponentNotice(
                name = "Kotlin stdlib & Coroutines",
                version = "2.2.10 / 1.10.2",
                copyright = "© JetBrains s.r.o.",
                license = "Apache-2.0",
                detail = v140.licenseDescKotlin
            )
        )
        add(
            OpenSourceComponentNotice(
                name = "AndroidX / Compose / Hilt / WorkManager",
                version = "UI 1.8.1 · M3 1.3.2 · Hilt 2.59.2 · Work 2.10.1",
                copyright = "© The Android Open Source Project / Google",
                license = "Apache-2.0",
                detail = v140.licenseDescAndroidX
            )
        )
        if (AppDistribution.hasOfflineOcr) {
            add(
                OpenSourceComponentNotice(
                    name = "Google ML Kit Text Recognition",
                    version = "16.0.1",
                    copyright = "© Google LLC",
                    license = "Google ML Kit Terms",
                    detail = v140.licenseDescMlKit
                )
            )
        }
        if (AppDistribution.hasRarSupport) {
            add(
                OpenSourceComponentNotice(
                    name = "Junrar",
                    version = "7.5.5",
                    copyright = "© Edmund Wagner / Junrar Contributors",
                    license = "UnRAR / Restricted",
                    detail = v140.licenseDescJunrar
                )
            )
        }
    }
}

/**
 * Clean Level-2 screen detailing the active edition's privacy/network policy
 * and third-party open-source component licenses.
 */
@Composable
fun OpenSourceLicensesScreen(
    topContentPadding: Dp,
    listState: LazyListState = rememberLazyListState(),
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    val isFoss = AppDistribution.isFossFlavor
    val appVersion = remember(context) { OmniAboutConfig.resolveVersionLabel(context) }
    val cardShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(omniColors.cardCornerRadiusDp)
    }
    val badgeShape = remember(omniColors.cardCornerRadiusDp) {
        SquircleShape(
            resolveAdaptiveTileCornerDp(
                omniColors.cardCornerRadiusDp,
                ratio = 0.44f,
                minDp = 8f,
                maxDp = 12f
            ).dp
        )
    }
    val notices = remember(appVersion, strings, AppDistribution.hasOfflineOcr, AppDistribution.hasRarSupport) {
        buildOpenSourceNotices(appVersion = appVersion, strings = strings)
    }
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val editionLabel = if (isFoss) strings.v140.editionFossLabel else strings.v140.editionFullLabel
    val privacyBody = if (isFoss) strings.v140.privacyNoticeFossBody else strings.v140.privacyNoticeFullBody
    val licenseSummary = if (isFoss) {
        strings.v140.licenseEditionSummaryFoss
    } else {
        strings.v140.licenseEditionSummaryFull
    }

    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 20.dp,
            end = 20.dp,
            top = topContentPadding + 8.dp,
            bottom = navBottom + 36.dp
        ),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        // Card 1: Edition distribution & privacy / network statement
        item(key = "licenses_privacy_card") {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = strings.v140.privacyNoticeTitle,
                    style = MaterialTheme.typography.labelLarge.copy(letterSpacing = 0.25.sp),
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .padding(start = 6.dp)
                        .omniHeading()
                )
                OmniCard(
                    shape = cardShape,
                    containerColor = omniColors.cardBackground,
                    modifier = Modifier.fillMaxWidth()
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
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                imageVector = OmniBrandIcons.WfStripExif,
                                contentDescription = null,
                                tint = omniColors.accentInk,
                                modifier = Modifier.size(24.dp)
                            )
                            Text(
                                text = OmniAboutConfig.APP_DISPLAY_NAME,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Box(
                                modifier = Modifier
                                    .clip(badgeShape)
                                    .background(omniColors.accentContainer)
                                    .border(0.75.dp, omniColors.subtleBorder, badgeShape)
                                    .padding(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                Text(
                                    text = editionLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = omniColors.accentInk,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                        Text(
                            text = privacyBody,
                            style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 22.sp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = licenseSummary,
                            style = MaterialTheme.typography.bodySmall.copy(lineHeight = 18.sp),
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .omniMinTouchTarget()
                                .clip(badgeShape)
                                .clickable(role = Role.Button) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    val targetUrl = OmniAboutConfig.GITHUB_REPO_URL
                                    if (!isAllowedLicenseHttpsUrl(targetUrl) || !OmniAboutConfig.openExternalUrl(context, targetUrl)) {
                                        Toast.makeText(
                                            context,
                                            strings.mediaExtras.aboutNoBrowserBanner,
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                }
                                .padding(horizontal = 4.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = strings.v140.licenseCorrespondingSourceNote,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    lineHeight = 18.sp,
                                    textDecoration = TextDecoration.Underline
                                ),
                                color = omniColors.accentInk,
                                modifier = Modifier.weight(1f)
                            )
                            Icon(
                                imageVector = OmniBrandIcons.ActionChevronRight,
                                contentDescription = null,
                                tint = omniColors.accentInk,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        if (isFoss) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(badgeShape)
                                    .background(omniColors.accentContainer)
                                    .padding(horizontal = 12.dp, vertical = 10.dp)
                            ) {
                                Text(
                                    text = strings.v140.fossFeatureUnavailableNotice,
                                    style = MaterialTheme.typography.bodySmall.copy(lineHeight = 18.sp),
                                    color = omniColors.accentInk
                                )
                            }
                        }
                    }
                }
            }
        }

        // Card 2: Third-party open-source component licenses
        item(key = "licenses_list_card") {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = strings.v140.openSourceLicensesHeader,
                    style = MaterialTheme.typography.labelLarge.copy(letterSpacing = 0.25.sp),
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .padding(start = 6.dp)
                        .omniHeading()
                )
                OmniCard(
                    shape = cardShape,
                    containerColor = omniColors.cardBackground,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(cardShape)
                    ) {
                        notices.forEachIndexed { index, component ->
                            if (index > 0) {
                                HorizontalDivider(
                                    modifier = Modifier.padding(horizontal = 16.dp),
                                    thickness = 0.67.dp,
                                    color = omniColors.subtleBorder
                                )
                            }
                            OpenSourceLicenseRow(
                                component = component,
                                badgeShape = badgeShape
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OpenSourceLicenseRow(
    component: OpenSourceComponentNotice,
    badgeShape: SquircleShape
) {
    val omniColors = LocalOmniColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 66.dp)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = component.name,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )
            Box(
                modifier = Modifier
                    .clip(badgeShape)
                    .background(omniColors.accentContainer)
                    .border(0.67.dp, omniColors.subtleBorder, badgeShape)
                    .padding(horizontal = 9.dp, vertical = 4.dp)
            ) {
                Text(
                    text = component.license,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    color = omniColors.accentInk,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
        Text(
            text = "${component.version} · ${component.copyright}",
            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = component.detail,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
