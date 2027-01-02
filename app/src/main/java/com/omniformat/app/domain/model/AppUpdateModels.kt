package com.omniformat.app.domain.model

import androidx.compose.runtime.Immutable

@Immutable
data class AppUpdateReleaseInfo(
    val tagName: String,
    val versionName: String,
    val releaseNotes: String,
    val htmlUrl: String,
    val apkAssetName: String,
    val apkDownloadUrl: String,
    val apkSizeBytes: Long,
    val matchedAbi: String,
    val expectedSha256: String?,
    val sha256SumsUrl: String?
)

enum class AppUpdateErrorReason {
    NETWORK_TIMEOUT,
    RATE_LIMITED,
    NO_COMPATIBLE_ASSET,
    HASH_MISMATCH,
    INVALID_PACKAGE,
    STORAGE_OR_IO,
    UNKNOWN
}

@Immutable
sealed interface AppUpdateState {
    data object Idle : AppUpdateState
    data object Checking : AppUpdateState
    data class UpToDate(val currentVersion: String) : AppUpdateState
    data class Available(
        val currentVersion: String,
        val release: AppUpdateReleaseInfo
    ) : AppUpdateState

    data class Downloading(
        val currentVersion: String,
        val release: AppUpdateReleaseInfo,
        val downloadedBytes: Long,
        val totalBytes: Long
    ) : AppUpdateState

    data class Verifying(
        val currentVersion: String,
        val release: AppUpdateReleaseInfo
    ) : AppUpdateState

    data class ReadyToInstall(
        val currentVersion: String,
        val release: AppUpdateReleaseInfo,
        val apkFilePath: String,
        val verifiedSha256: String,
        val needsInstallPermission: Boolean
    ) : AppUpdateState

    data class Error(
        val currentVersion: String,
        val reason: AppUpdateErrorReason,
        val release: AppUpdateReleaseInfo? = null
    ) : AppUpdateState
}
