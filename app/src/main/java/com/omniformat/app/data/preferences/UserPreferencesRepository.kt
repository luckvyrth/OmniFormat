package com.omniformat.app.data.preferences

import android.content.Context
import com.omniformat.app.domain.model.AccentPreset
import com.omniformat.app.domain.model.AppLanguage
import com.omniformat.app.domain.model.ColorStyle
import com.omniformat.app.domain.model.DuotonePreset
import com.omniformat.app.domain.model.LiquidGlassLevel
import com.omniformat.app.domain.model.SliderStyle
import com.omniformat.app.domain.model.ThemeMode
import com.omniformat.app.domain.model.TileStyle
import com.omniformat.app.domain.model.ToolWorkspaceId
import com.omniformat.app.system.OmniQuickWidgetProvider
import com.omniformat.app.system.PerAppLocaleSync
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

data class AppearanceBackupSnapshot(
    val appLanguage: AppLanguage,
    val themeMode: ThemeMode,
    val dynamicColorEnabled: Boolean,
    val accentPreset: AccentPreset,
    val colorStyle: ColorStyle,
    val customAccentEnabled: Boolean,
    val customAccentArgb: Long,
    val hasSavedCustomAccent: Boolean,
    val duotonePreset: DuotonePreset?,
    val lastDuotonePreset: DuotonePreset,
    val duotoneSwapped: Boolean,
    val duotoneSwappedPresets: Set<DuotonePreset>,
    val liquidGlassLevel: LiquidGlassLevel,
    val cornerRadiusDp: Float,
    val tileStyle: TileStyle,
    val sliderStyle: SliderStyle,
    val outputSubfolder: String,
    val hasExplicitCustomAccentArgb: Boolean = true,
    val hasExplicitDuotonePreset: Boolean = true,
    val hasExplicitLastDuotonePreset: Boolean = true,
    val hasExplicitDuotoneSwapped: Boolean = true,
    val hasExplicitDuotoneSwappedPresets: Boolean = true,
    val widgetHideFilename: Boolean = false,
    val hasExplicitWidgetHideFilename: Boolean = true,
    val autoCheckUpdates: Boolean = false,
    val hasExplicitAutoCheckUpdates: Boolean = true
)

@Singleton
class UserPreferencesRepository @Inject constructor(
    @param:ApplicationContext private val context: Context
) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isDynamicColorEnabled(): Boolean =
        prefs.getBoolean(KEY_DYNAMIC_COLOR, false)

    fun setDynamicColorEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_DYNAMIC_COLOR, enabled).apply()
    }

    fun getLiquidGlassLevel(): LiquidGlassLevel {
        val raw = prefs.getString(KEY_LIQUID_GLASS_LEVEL, null)
        return LiquidGlassLevel.entries.firstOrNull { it.name == raw } ?: LiquidGlassLevel.STANDARD
    }

    fun setLiquidGlassLevel(level: LiquidGlassLevel) {
        prefs.edit().putString(KEY_LIQUID_GLASS_LEVEL, level.name).apply()
    }

    fun getAppLanguage(): AppLanguage {
        val raw = prefs.getString(KEY_APP_LANGUAGE, null)
        return AppLanguage.entries.firstOrNull { it.name == raw } ?: resolveDefaultLanguage()
    }

    fun setAppLanguage(language: AppLanguage) {
        prefs.edit().putString(KEY_APP_LANGUAGE, language.name).apply()
    }

    fun getThemeMode(): ThemeMode {
        val raw = prefs.getString(KEY_THEME_MODE, null)
        return ThemeMode.entries.firstOrNull { it.name == raw } ?: ThemeMode.SYSTEM
    }

    fun setThemeMode(mode: ThemeMode) {
        prefs.edit().putString(KEY_THEME_MODE, mode.name).apply()
    }

    fun getAccentPreset(): AccentPreset {
        val raw = prefs.getString(KEY_ACCENT_PRESET, null)
        return AccentPreset.entries.firstOrNull { it.name == raw } ?: AccentPreset.IOS_BLUE
    }

    fun setAccentPreset(preset: AccentPreset) {
        prefs.edit().putString(KEY_ACCENT_PRESET, preset.name).apply()
    }

    fun getColorStyle(): ColorStyle {
        val raw = prefs.getString(KEY_COLOR_STYLE, null)
        return ColorStyle.entries.firstOrNull { it.name == raw } ?: ColorStyle.VIVID
    }

    fun setColorStyle(style: ColorStyle) {
        prefs.edit().putString(KEY_COLOR_STYLE, style.name).apply()
    }

    fun getTileStyle(): TileStyle {
        val raw = prefs.getString(KEY_TILE_STYLE, null)
        return TileStyle.entries.firstOrNull { it.name == raw } ?: TileStyle.STAMP_SLOT
    }

    fun setTileStyle(style: TileStyle) {
        prefs.edit().putString(KEY_TILE_STYLE, style.name).apply()
    }

    fun getSliderStyle(): SliderStyle {
        val raw = prefs.getString(KEY_SLIDER_STYLE, null)
        return SliderStyle.entries.firstOrNull { it.name == raw } ?: SliderStyle.SEA_WAVE
    }

    fun setSliderStyle(style: SliderStyle) {
        prefs.edit().putString(KEY_SLIDER_STYLE, style.name).apply()
    }

    fun isCustomAccentEnabled(): Boolean =
        prefs.getBoolean(KEY_CUSTOM_ACCENT_ENABLED, false)

    fun setCustomAccentEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_CUSTOM_ACCENT_ENABLED, enabled).apply()
    }

    fun getCustomAccentArgb(): Long {
        val raw = prefs.getLong(KEY_CUSTOM_ACCENT_ARGB, DEFAULT_CUSTOM_ACCENT_ARGB)
        return 0xFF000000L or (raw and 0xFFFFFFL)
    }

    fun hasSavedCustomAccent(): Boolean =
        prefs.getBoolean(KEY_HAS_SAVED_CUSTOM_ACCENT, false)

    fun setCustomAccentArgb(argb: Long) {
        val opaque = 0xFF000000L or (argb and 0xFFFFFFL)
        prefs.edit()
            .putLong(KEY_CUSTOM_ACCENT_ARGB, opaque)
            .putBoolean(KEY_HAS_SAVED_CUSTOM_ACCENT, true)
            .apply()
    }

    fun getDuotonePreset(): DuotonePreset? {
        if (!prefs.contains(KEY_DUOTONE_PRESET)) {
            return null
        }
        val raw = prefs.getString(KEY_DUOTONE_PRESET, null) ?: return null
        if (raw == VALUE_DUOTONE_NONE) return null
        return DuotonePreset.entries.firstOrNull { it.name == raw }
    }

    fun getLastDuotonePreset(): DuotonePreset {
        val raw = prefs.getString(KEY_LAST_DUOTONE_PRESET, null)
            ?: prefs.getString(KEY_DUOTONE_PRESET, null)
        return DuotonePreset.entries.firstOrNull { it.name == raw }
            ?: DEFAULT_DUOTONE_PRESET
    }

    fun setDuotonePreset(preset: DuotonePreset?) {
        val editor = prefs.edit()
        if (preset == null) {
            editor.putString(KEY_DUOTONE_PRESET, VALUE_DUOTONE_NONE)
        } else {
            editor.putString(KEY_DUOTONE_PRESET, preset.name)
            editor.putString(KEY_LAST_DUOTONE_PRESET, preset.name)
        }
        editor.apply()
    }

    fun isDuotoneSwapped(): Boolean =
        prefs.getBoolean(KEY_DUOTONE_SWAPPED, false)

    fun setDuotoneSwapped(swapped: Boolean) {
        val active = getDuotonePreset()
        val updatedSet = getDuotoneSwappedPresets().toMutableSet()
        if (active != null) {
            if (swapped) updatedSet += active else updatedSet -= active
        }
        prefs.edit()
            .putBoolean(KEY_DUOTONE_SWAPPED, swapped)
            .putStringSet(KEY_DUOTONE_SWAPPED_PRESETS, HashSet(updatedSet.map { it.name }))
            .apply()
    }

    fun getDuotoneSwappedPresets(): Set<DuotonePreset> {
        if (prefs.contains(KEY_DUOTONE_SWAPPED_PRESETS)) {
            val rawSet = prefs.getStringSet(KEY_DUOTONE_SWAPPED_PRESETS, emptySet()).orEmpty()
            return rawSet.mapNotNull { name -> DuotonePreset.entries.firstOrNull { it.name == name } }.toSet()
        }
        if (prefs.contains(KEY_DUOTONE_SWAPPED)) {
            val active = getDuotonePreset()
            return if (active != null && prefs.getBoolean(KEY_DUOTONE_SWAPPED, false)) setOf(active) else emptySet()
        }
        return if (DEFAULT_DUOTONE_SWAPPED) setOf(DEFAULT_DUOTONE_PRESET) else emptySet()
    }

    fun setDuotoneSwappedPresets(presets: Set<DuotonePreset>) {
        val active = getDuotonePreset()
        prefs.edit()
            .putStringSet(KEY_DUOTONE_SWAPPED_PRESETS, HashSet(presets.map { it.name }))
            .putBoolean(KEY_DUOTONE_SWAPPED, active != null && active in presets)
            .apply()
    }

    fun getCornerRadiusDp(): Float {
        val raw = prefs.getFloat(KEY_CORNER_RADIUS_DP, DEFAULT_CORNER_RADIUS_DP)
        return (if (raw.isFinite()) raw else DEFAULT_CORNER_RADIUS_DP)
            .coerceIn(MIN_CORNER_RADIUS_DP, MAX_CORNER_RADIUS_DP)
    }

    fun setCornerRadiusDp(radiusDp: Float) {
        val clamped = if (radiusDp.isFinite()) {
            radiusDp.coerceIn(MIN_CORNER_RADIUS_DP, MAX_CORNER_RADIUS_DP)
        } else {
            DEFAULT_CORNER_RADIUS_DP
        }
        prefs.edit().putFloat(KEY_CORNER_RADIUS_DP, clamped).apply()
    }

    fun hasRequestedNotificationPermission(): Boolean =
        prefs.getBoolean(KEY_NOTIF_PERM_REQUESTED, false)

    fun markNotificationPermissionRequested() {
        prefs.edit().putBoolean(KEY_NOTIF_PERM_REQUESTED, true).apply()
    }

    fun getOutputSubfolder(): String =
        sanitizeSubfolder(prefs.getString(KEY_OUTPUT_SUBFOLDER, null) ?: DEFAULT_OUTPUT_SUBFOLDER)

    fun setOutputSubfolder(rawFolder: String): String {
        val sanitized = sanitizeSubfolder(rawFolder)
        prefs.edit().putString(KEY_OUTPUT_SUBFOLDER, sanitized).apply()
        return sanitized
    }

    fun isWidgetHideFilename(): Boolean =
        prefs.getBoolean(KEY_WIDGET_HIDE_FILENAME, false)

    fun setWidgetHideFilename(hide: Boolean) {
        prefs.edit().putBoolean(KEY_WIDGET_HIDE_FILENAME, hide).apply()
        if (hide) {
            OmniQuickWidgetProvider.redactStoredTaskSummary(context)
        }
        OmniQuickWidgetProvider.requestRefresh(context)
    }

    fun getTotalConvertedCount(): Long =
        prefs.getLong(KEY_TOTAL_CONVERTED_COUNT, 0L).coerceAtLeast(0L)

    fun getTotalSavedBytes(): Long =
        prefs.getLong(KEY_TOTAL_SAVED_BYTES, 0L).coerceAtLeast(0L)

    @Synchronized
    fun recordCompletedConversion(sourceBytes: Long, outputBytes: Long) {
        val prevCount = prefs.getLong(KEY_TOTAL_CONVERTED_COUNT, 0L).coerceAtLeast(0L)
        val prevSaved = prefs.getLong(KEY_TOTAL_SAVED_BYTES, 0L).coerceAtLeast(0L)
        val savedDelta = if (sourceBytes > 0L && outputBytes > 0L && sourceBytes > outputBytes) {
            sourceBytes - outputBytes
        } else {
            0L
        }
        prefs.edit()
            .putLong(KEY_TOTAL_CONVERTED_COUNT, prevCount + 1L)
            .putLong(KEY_TOTAL_SAVED_BYTES, prevSaved + savedDelta)
            .apply()
    }

    fun isAutoCheckUpdatesEnabled(): Boolean =
        prefs.getBoolean(KEY_AUTO_CHECK_UPDATES, false)

    fun setAutoCheckUpdatesEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_CHECK_UPDATES, enabled).apply()
    }

    fun getLastAutoUpdateCheckMs(): Long =
        prefs.getLong(KEY_LAST_AUTO_UPDATE_CHECK_MS, 0L).coerceAtLeast(0L)

    fun setLastAutoUpdateCheckMs(ms: Long) {
        prefs.edit().putLong(KEY_LAST_AUTO_UPDATE_CHECK_MS, ms.coerceAtLeast(0L)).apply()
    }

    fun getRecentToolIds(): List<ToolWorkspaceId> {
        val raw = prefs.getString(KEY_RECENT_TOOL_IDS, null).orEmpty()
        if (raw.isBlank()) return emptyList()
        return raw.split(',')
            .mapNotNull { token ->
                val name = token.trim()
                if (name.isEmpty()) null else ToolWorkspaceId.entries.firstOrNull { it.name == name }
            }
            .distinct()
            .take(MAX_RECENT_TOOLS)
    }

    @Synchronized
    fun recordRecentTool(id: ToolWorkspaceId): List<ToolWorkspaceId> {
        val updated = (listOf(id) + getRecentToolIds().filterNot { it == id })
            .take(MAX_RECENT_TOOLS)
        prefs.edit()
            .putString(KEY_RECENT_TOOL_IDS, updated.joinToString(",") { it.name })
            .apply()
        return updated
    }

    /** Captures a consistent snapshot of all backup-managed preference keys for atomic rollback. */
    @Synchronized
    fun captureBackupSnapshot(): AppearanceBackupSnapshot {
        val hasExplicitCustomAccentArgb = prefs.contains(KEY_CUSTOM_ACCENT_ARGB)
        val hasExplicitDuotonePreset = prefs.contains(KEY_DUOTONE_PRESET)
        val hasExplicitLastDuotonePreset = prefs.contains(KEY_LAST_DUOTONE_PRESET)
        val hasExplicitDuotoneSwapped = prefs.contains(KEY_DUOTONE_SWAPPED)
        val hasExplicitDuotoneSwappedPresets = prefs.contains(KEY_DUOTONE_SWAPPED_PRESETS)
        val hasExplicitWidgetHideFilename = prefs.contains(KEY_WIDGET_HIDE_FILENAME)
        val hasExplicitAutoCheckUpdates = prefs.contains(KEY_AUTO_CHECK_UPDATES)
        return AppearanceBackupSnapshot(
            appLanguage = getAppLanguage(),
            themeMode = getThemeMode(),
            dynamicColorEnabled = isDynamicColorEnabled(),
            accentPreset = getAccentPreset(),
            colorStyle = getColorStyle(),
            customAccentEnabled = isCustomAccentEnabled(),
            customAccentArgb = getCustomAccentArgb(),
            hasSavedCustomAccent = hasSavedCustomAccent(),
            duotonePreset = getDuotonePreset(),
            lastDuotonePreset = getLastDuotonePreset(),
            duotoneSwapped = isDuotoneSwapped(),
            duotoneSwappedPresets = getDuotoneSwappedPresets(),
            liquidGlassLevel = getLiquidGlassLevel(),
            cornerRadiusDp = getCornerRadiusDp(),
            tileStyle = getTileStyle(),
            sliderStyle = getSliderStyle(),
            outputSubfolder = getOutputSubfolder(),
            hasExplicitCustomAccentArgb = hasExplicitCustomAccentArgb,
            hasExplicitDuotonePreset = hasExplicitDuotonePreset,
            hasExplicitLastDuotonePreset = hasExplicitLastDuotonePreset,
            hasExplicitDuotoneSwapped = hasExplicitDuotoneSwapped,
            hasExplicitDuotoneSwappedPresets = hasExplicitDuotoneSwappedPresets,
            widgetHideFilename = isWidgetHideFilename(),
            hasExplicitWidgetHideFilename = hasExplicitWidgetHideFilename,
            autoCheckUpdates = isAutoCheckUpdatesEnabled(),
            hasExplicitAutoCheckUpdates = hasExplicitAutoCheckUpdates
        )
    }

    /** Atomically commits all backup-managed preference keys in a single synchronous edit().commit(). */
    @Synchronized
    fun restoreBackupSnapshot(snapshot: AppearanceBackupSnapshot): Boolean {
        val opaqueCustomAccent = 0xFF000000L or (snapshot.customAccentArgb and 0xFFFFFFL)
        val safeRadius = if (snapshot.cornerRadiusDp.isFinite()) {
            snapshot.cornerRadiusDp.coerceIn(MIN_CORNER_RADIUS_DP, MAX_CORNER_RADIUS_DP)
        } else {
            DEFAULT_CORNER_RADIUS_DP
        }
        val safeSubfolder = sanitizeSubfolder(snapshot.outputSubfolder)
        val editor = prefs.edit()
            .putString(KEY_APP_LANGUAGE, snapshot.appLanguage.name)
            .putString(KEY_THEME_MODE, snapshot.themeMode.name)
            .putBoolean(KEY_DYNAMIC_COLOR, snapshot.dynamicColorEnabled)
            .putString(KEY_ACCENT_PRESET, snapshot.accentPreset.name)
            .putString(KEY_COLOR_STYLE, snapshot.colorStyle.name)
            .putBoolean(KEY_CUSTOM_ACCENT_ENABLED, snapshot.customAccentEnabled)
            .putBoolean(KEY_HAS_SAVED_CUSTOM_ACCENT, snapshot.hasSavedCustomAccent)
            .putString(KEY_LIQUID_GLASS_LEVEL, snapshot.liquidGlassLevel.name)
            .putFloat(KEY_CORNER_RADIUS_DP, safeRadius)
            .putString(KEY_TILE_STYLE, snapshot.tileStyle.name)
            .putString(KEY_SLIDER_STYLE, snapshot.sliderStyle.name)
            .putString(KEY_OUTPUT_SUBFOLDER, safeSubfolder)

        if (snapshot.hasExplicitCustomAccentArgb) {
            editor.putLong(KEY_CUSTOM_ACCENT_ARGB, opaqueCustomAccent)
        } else {
            editor.remove(KEY_CUSTOM_ACCENT_ARGB)
        }

        if (!snapshot.hasExplicitDuotonePreset) {
            editor.remove(KEY_DUOTONE_PRESET)
        } else if (snapshot.duotonePreset == null) {
            editor.putString(KEY_DUOTONE_PRESET, VALUE_DUOTONE_NONE)
        } else {
            editor.putString(KEY_DUOTONE_PRESET, snapshot.duotonePreset.name)
        }

        if (snapshot.hasExplicitLastDuotonePreset) {
            editor.putString(KEY_LAST_DUOTONE_PRESET, snapshot.lastDuotonePreset.name)
        } else {
            editor.remove(KEY_LAST_DUOTONE_PRESET)
        }

        if (snapshot.hasExplicitDuotoneSwapped) {
            editor.putBoolean(KEY_DUOTONE_SWAPPED, snapshot.duotoneSwapped)
        } else {
            editor.remove(KEY_DUOTONE_SWAPPED)
        }

        if (snapshot.hasExplicitDuotoneSwappedPresets) {
            editor.putStringSet(
                KEY_DUOTONE_SWAPPED_PRESETS,
                HashSet(snapshot.duotoneSwappedPresets.map { it.name })
            )
        } else {
            editor.remove(KEY_DUOTONE_SWAPPED_PRESETS)
        }

        if (snapshot.hasExplicitWidgetHideFilename) {
            editor.putBoolean(KEY_WIDGET_HIDE_FILENAME, snapshot.widgetHideFilename)
        } else {
            editor.remove(KEY_WIDGET_HIDE_FILENAME)
        }

        if (snapshot.hasExplicitAutoCheckUpdates) {
            editor.putBoolean(KEY_AUTO_CHECK_UPDATES, snapshot.autoCheckUpdates)
        } else {
            editor.remove(KEY_AUTO_CHECK_UPDATES)
        }

        return editor.commit()
    }

    companion object {
        private const val PREFS_NAME = "omniformat_user_prefs"
        private const val KEY_DYNAMIC_COLOR = "dynamic_color_enabled"
        private const val KEY_LIQUID_GLASS_LEVEL = "liquid_glass_level"
        private const val KEY_APP_LANGUAGE = "app_language"
        private const val KEY_THEME_MODE = "theme_mode"
        private const val KEY_ACCENT_PRESET = "accent_preset"
        private const val KEY_COLOR_STYLE = "color_style"
        private const val KEY_TILE_STYLE = "tile_style"
        private const val KEY_SLIDER_STYLE = "slider_style"
        private const val KEY_CUSTOM_ACCENT_ENABLED = "custom_accent_enabled"
        private const val KEY_CUSTOM_ACCENT_ARGB = "custom_accent_argb"
        private const val KEY_HAS_SAVED_CUSTOM_ACCENT = "has_saved_custom_accent"
        private const val KEY_DUOTONE_PRESET = "duotone_preset"
        private const val VALUE_DUOTONE_NONE = "NONE"
        private const val KEY_LAST_DUOTONE_PRESET = "duotone_last_preset"
        private const val KEY_DUOTONE_SWAPPED = "duotone_swapped"
        private const val KEY_DUOTONE_SWAPPED_PRESETS = "duotone_swapped_presets"
        private const val KEY_CORNER_RADIUS_DP = "corner_radius_dp"
        private const val KEY_OUTPUT_SUBFOLDER = "output_subfolder"
        const val KEY_WIDGET_HIDE_FILENAME = "widget_hide_filename"
        const val KEY_AUTO_CHECK_UPDATES = "auto_check_updates"
        private const val KEY_LAST_AUTO_UPDATE_CHECK_MS = "last_auto_update_check_ms"
        private const val KEY_NOTIF_PERM_REQUESTED = "notification_permission_requested"
        private const val KEY_TOTAL_CONVERTED_COUNT = "stats_total_converted_count"
        private const val KEY_TOTAL_SAVED_BYTES = "stats_total_saved_bytes"
        private const val KEY_RECENT_TOOL_IDS = "recent_tool_ids"

        const val MAX_RECENT_TOOLS = 4

        const val DEFAULT_CUSTOM_ACCENT_ARGB = 0xFF0A84FFL
        val DEFAULT_DUOTONE_PRESET: DuotonePreset = DuotonePreset.EBONY_TEA_ROSE
        const val DEFAULT_DUOTONE_SWAPPED: Boolean = true

        const val MIN_CORNER_RADIUS_DP = 8f
        const val MAX_CORNER_RADIUS_DP = 28f
        const val DEFAULT_CORNER_RADIUS_DP = 28f
        const val DEFAULT_OUTPUT_SUBFOLDER = "OmniFormat"

        fun resolveDefaultLanguage(locale: Locale = Locale.getDefault()): AppLanguage =
            PerAppLocaleSync.fromLocaleTag(locale.toLanguageTag()) ?: AppLanguage.EN

        fun sanitizeSubfolder(raw: String): String {
            val cleaned = raw.replace(Regex("[\\u0000-\\u001F\\u007F]"), "")
                .trim()
                .replace(Regex("[\\\\/:*?\"<>|.]"), "_")
                .trim { it <= ' ' || it == '_' }
                .take(48)
                .trimEnd()
            return cleaned.ifBlank { DEFAULT_OUTPUT_SUBFOLDER }
        }
    }
}
