package com.omniformat.app.domain.model

/**
 * Top-level media categories supported by OmniFormat.
 */
enum class MediaCategory(val displayName: String) {
    AUDIO("音频"),
    VIDEO("视频"),
    IMAGE("图片"),
    DOCUMENT("文档"),
    SUBTITLE("字幕"),
    DATA("数据"),
    ARCHIVE("归档"),
    FONT("字体")
}
