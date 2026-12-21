package com.omniformat.app.domain.model

/**
 * Three-tier quality presets matching the iOS-style Segmented Control.
 */
enum class QualityPreset(
    val label: String,
    val description: String
) {
    FAST_COMPRESS("极速压缩", "体积更小 · 转换更快"),
    RECOMMENDED("默认推荐", "画质与体积均衡"),
    LOSSLESS("无损画质", "保留最高解析度与码率")
}
