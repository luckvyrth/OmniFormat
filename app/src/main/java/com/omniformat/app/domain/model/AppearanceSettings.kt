package com.omniformat.app.domain.model

enum class AppLanguage(val label: String) {
    ZH_CN("简体中文"),
    ZH_TW("繁體中文"),
    EN("English"),
    KO("한국어"),
    JA("日本語")
}

enum class ThemeMode(val label: String) {
    SYSTEM("跟随系统"),
    LIGHT("浅色"),
    DARK("深色")
}

enum class ColorStyle(val label: String) {
    VIVID("鲜明"),
    TINTED("微染"),
    SOFT("柔雅"),
    MONOCHROME("极简")
}

enum class TileStyle(val label: String) {
    POSTCARD("海风明信片"),
    STAMP_SLOT("空白贴票框"),
    STAMP_IVORY("压纹白邮票"),
    CLASSIC("经典圆角格")
}

enum class SliderStyle(val label: String) {
    DEFAULT_M3("默认样式"),
    IOS_BALL("经典圆球"),
    FLUID_PILL("流体胶囊"),
    SWISS_RULER("精密刻度"),
    PRISM_CAPSULE("极简手柄"),
    SEA_WAVE("海浪波纹")
}

enum class AccentPreset(
    val label: String,
    val lightPrimaryArgb: Long,
    val darkPrimaryArgb: Long,
    val swatchArgb: Long
) {
    IOS_BLUE("科技蓝", 0xFF007AFF, 0xFF0A84FF, 0xFF0A84FF),
    SOFT_INDIGO("柔和紫", 0xFF6B63D6, 0xFF8B84FF, 0xFF6B63D6),
    EMERALD("翡翠绿", 0xFF2E8B63, 0xFF34C759, 0xFF3B9A6E),
    TERRACOTTA("暖砖红", 0xFFC75B39, 0xFFFF7A52, 0xFFD4653B),
    BERRY_ROSE("莓果粉", 0xFFB84C78, 0xFFFF6B9E, 0xFFC74E7D),
    AMBER_GOLD("琥珀金", 0xFFA6701F, 0xFFF5A623, 0xFFB37722),
    SAGE_OLIVE("鼠尾草", 0xFF5A7D43, 0xFF82B366, 0xFF5D8047),
    GRAPHITE("极简墨", 0xFF272B33, 0xFF64748B, 0xFF1F2329)
}

enum class DuotonePreset(
    val label: String,
    val baseArgb: Long,
    val clashArgb: Long
) {
    EDGY_PINK_CHARCOAL("甜酷粉 × 炭黑", 0xFF1A1B1DL, 0xFFC54874L),
    TOFFEE_GREEN_WISTERIA("钛啡绿 × 藤紫色", 0xFF5A579EL, 0xFF9AC04FL),
    PUMPKIN_PINE("南瓜橙 × 青松绿", 0xFF4CA7A8L, 0xFFED7952L),
    MINERAL_PURPLE_NEON("晶石紫 × 荧光黄", 0xFF5E16A8L, 0xFFF7FD55L),
    SEA_SALT_COCOA("海盐蓝 × 黑可可", 0xFFBBD7ECL, 0xFF5D3724L),
    EBONY_TEA_ROSE("乌木色 × 茶玫瑰", 0xFF565E51L, 0xFFEEC4C5L),
    WATERMELON_FRUIT_GREEN("西瓜红 × 浅果绿", 0xFFAECF8AL, 0xFFE06C5DL),
    INK_BLACK_TARO("墨黑色 × 香芋紫", 0xFF0B0C0EL, 0xFFBE8FF7L),
    LIGHT_BLUE_CHERRY("浅蓝色 × 樱桃红", 0xFF9CB4D8L, 0xFF691312L),
    CORAL_PINK_DARK_GRAY("珊瑚粉 × 深灰色", 0xFF45464AL, 0xFFDDB1C0L),
    MIDNIGHT_WATERFALL("极夜黑 × 瀑布蓝", 0xFF000000L, 0xFF71C2D3L),
    STRAW_YELLOW_MEADOW("麦秆黄 × 草茵绿", 0xFF567B50L, 0xFFDFC274L),
    BURGUNDY_SAPPHIRE("酒红色 × 宝蓝色", 0xFF295B98L, 0xFF8F2829L),
    MAUVE_OFF_WHITE("木子紫 × 米白色", 0xFFF6EBCDL, 0xFF6B3F58L),
    PEARL_WHITE_MIDNIGHT("珍珠白 × 极夜黑", 0xFFFFFFFFL, 0xFF000000L),
    KLEIN_BLUE_GLAZE("克莱因蓝 × 琉璃黄", 0xFF0F2CA2L, 0xFFF6D85EL);

    fun resolvedBaseArgb(swapped: Boolean): Long = if (swapped) clashArgb else baseArgb
    fun resolvedClashArgb(swapped: Boolean): Long = if (swapped) baseArgb else clashArgb
}
