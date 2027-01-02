package com.omniformat.app.domain.model

/**
 * Single full-edition distribution capabilities.
 */
object AppDistribution {
    const val isFossFlavor: Boolean = false
    const val hasOfflineOcr: Boolean = true
    const val hasRarSupport: Boolean = true
    const val hasInAppUpdater: Boolean = true
    const val editionTag: String = "Full"
}
