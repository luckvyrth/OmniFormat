package com.omniformat.app.domain.model

/**
 * Three-tier Liquid Glass visual intensity for switches, capsules, and translucent surfaces.
 */
enum class LiquidGlassLevel(
    val label: String,
    val description: String
) {
    NONE("无", "纯净扁平，无折射玻璃光效"),
    STANDARD("标准", "通透微光边框与细腻磨砂层次"),
    ULTRA("极致", "高光折射棱边、液态光泽与弹性形变")
}
