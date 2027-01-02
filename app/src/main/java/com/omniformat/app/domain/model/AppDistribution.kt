package com.omniformat.app.domain.model

import com.omniformat.app.BuildConfig

/**
 * Compile-time distribution flavor capabilities exposed via generated [BuildConfig] flags.
 */
object AppDistribution {
    val isFossFlavor: Boolean get() = BuildConfig.IS_FOSS_FLAVOR
    val hasOfflineOcr: Boolean get() = BuildConfig.HAS_OFFLINE_OCR
    val hasRarSupport: Boolean get() = BuildConfig.HAS_RAR_SUPPORT
    val hasInAppUpdater: Boolean get() = BuildConfig.HAS_IN_APP_UPDATER
    val editionTag: String get() = if (isFossFlavor) "FOSS" else "Full"
}
