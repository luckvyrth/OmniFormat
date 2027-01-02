package com.omniformat.app.ui.home

import android.content.Context
import com.omniformat.app.data.preferences.UserPreferencesRepository
import com.omniformat.app.domain.model.AccentPreset
import com.omniformat.app.domain.model.AppLanguage
import com.omniformat.app.domain.model.ColorStyle
import com.omniformat.app.domain.model.ConversionRecipe
import com.omniformat.app.domain.model.DuotonePreset
import com.omniformat.app.domain.model.LiquidGlassLevel
import com.omniformat.app.domain.model.SliderStyle
import com.omniformat.app.domain.model.ThemeMode
import com.omniformat.app.domain.model.TileStyle
import com.omniformat.app.system.PerAppLocaleSync
import com.omniformat.app.ui.theme.OmniStrings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet

/**
 * Domain controller owning appearance, theme, language, duotone, geometry, style,
 * output subfolder, and widget privacy preference mutations plus reload synchronization.
 */
internal class SettingsAppearanceController(
    private val appContext: Context,
    private val uiState: MutableStateFlow<HomeUiState>,
    private val userPreferencesRepository: UserPreferencesRepository,
    private val newBanner: (String?, BannerSeverity, BannerAction?) -> BannerEvent?,
    private val strings: () -> OmniStrings,
    private val onLanguageChanged: (AppLanguage, List<ConversionRecipe>) -> Unit
) {

    fun handle(
        action: SettingsAction,
        clearCache: () -> Unit,
        clearHistory: () -> Unit,
        onBackupAction: (SettingsAction) -> Unit,
        onOpenAppearance: () -> Unit
    ) {
        when (action) {
            is SettingsAction.SelectLanguage -> selectAppLanguage(action.language)
            is SettingsAction.SelectThemeMode -> selectThemeMode(action.mode)
            is SettingsAction.ToggleDynamicColor -> toggleDynamicColor(action.enabled)
            is SettingsAction.SelectAccentPreset -> selectAccentPreset(action.preset)
            is SettingsAction.SelectColorStyle -> selectColorStyle(action.style)
            is SettingsAction.SelectCustomAccentColor -> selectCustomAccentColor(action.argb)
            is SettingsAction.SelectDuotonePreset -> selectDuotonePreset(action.preset)
            SettingsAction.ToggleDuotoneSwap -> toggleDuotoneSwap()
            SettingsAction.SwitchToSingleColorTheme -> switchToSingleColorTheme()
            SettingsAction.SwitchToDuotoneTheme -> switchToDuotoneTheme()
            is SettingsAction.SelectLiquidGlassLevel -> selectLiquidGlassLevel(action.level)
            is SettingsAction.UpdateCornerRadius -> updateCornerRadius(action.radiusDp)
            is SettingsAction.SelectTileStyle -> selectTileStyle(action.style)
            is SettingsAction.SelectSliderStyle -> selectSliderStyle(action.style)
            is SettingsAction.SaveOutputSubfolder -> saveOutputSubfolder(action.rawFolder)
            is SettingsAction.SetWidgetHideFilename -> setWidgetHideFilename(action.hide)
            SettingsAction.ClearCache -> clearCache()
            SettingsAction.ClearHistory -> clearHistory()
            SettingsAction.OpenBackupExport,
            SettingsAction.DismissBackupExport,
            is SettingsAction.ConfirmBackupExport,
            is SettingsAction.ConfirmBackupPassword,
            SettingsAction.DismissBackupPassword -> onBackupAction(action)
            SettingsAction.OpenAppearance -> onOpenAppearance()
        }
    }

    fun toggleDynamicColor(enabled: Boolean) {
        userPreferencesRepository.setDynamicColorEnabled(enabled)
        if (enabled) {
            userPreferencesRepository.setDuotonePreset(null)
        }
        uiState.update { applyDynamicColor(it, enabled) }
    }

    fun selectLiquidGlassLevel(level: LiquidGlassLevel) {
        userPreferencesRepository.setLiquidGlassLevel(level)
        uiState.update { applyLiquidGlassLevel(it, level) }
    }

    fun selectAppLanguage(language: AppLanguage) {
        if (uiState.value.appearance.appLanguage == language &&
            PerAppLocaleSync.resolveSystemOverride(appContext) == language
        ) {
            return
        }
        userPreferencesRepository.setAppLanguage(language)
        val recipes = uiState.updateAndGet { applyAppLanguage(it, language) }.recipes
        PerAppLocaleSync.applyToSystem(appContext, language)
        onLanguageChanged(language, recipes)
    }

    fun syncLanguageFromSystem(language: AppLanguage) {
        userPreferencesRepository.setAppLanguage(language)
        val recipes = uiState.updateAndGet { applyAppLanguage(it, language) }.recipes
        onLanguageChanged(language, recipes)
    }

    fun selectThemeMode(mode: ThemeMode) {
        userPreferencesRepository.setThemeMode(mode)
        uiState.update { applyThemeMode(it, mode) }
    }

    fun selectAccentPreset(preset: AccentPreset) {
        userPreferencesRepository.setAccentPreset(preset)
        userPreferencesRepository.setCustomAccentEnabled(false)
        userPreferencesRepository.setDynamicColorEnabled(false)
        userPreferencesRepository.setDuotonePreset(null)
        uiState.update { applyAccentPreset(it, preset) }
    }

    fun selectColorStyle(style: ColorStyle) {
        userPreferencesRepository.setColorStyle(style)
        userPreferencesRepository.setDynamicColorEnabled(false)
        userPreferencesRepository.setDuotonePreset(null)
        uiState.update { applyColorStyle(it, style) }
    }

    fun selectCustomAccentColor(argb: Long) {
        userPreferencesRepository.setCustomAccentArgb(argb)
        userPreferencesRepository.setCustomAccentEnabled(true)
        userPreferencesRepository.setDynamicColorEnabled(false)
        userPreferencesRepository.setDuotonePreset(null)
        uiState.update { applyCustomAccentColor(it, argb) }
    }

    fun selectDuotonePreset(preset: DuotonePreset) {
        val updated = uiState.updateAndGet { applyDuotonePreset(it, preset) }
        userPreferencesRepository.setDuotonePreset(updated.appearance.duotonePreset)
        userPreferencesRepository.setDuotoneSwappedPresets(updated.appearance.duotoneSwappedPresets)
        userPreferencesRepository.setDynamicColorEnabled(false)
        userPreferencesRepository.setCustomAccentEnabled(false)
    }

    fun toggleDuotoneSwap() {
        if (uiState.value.appearance.duotonePreset == null) return
        val updated = uiState.updateAndGet { applyDuotoneSwap(it) }
        userPreferencesRepository.setDuotoneSwappedPresets(updated.appearance.duotoneSwappedPresets)
    }

    fun switchToSingleColorTheme() {
        if (uiState.value.appearance.duotonePreset == null) return
        userPreferencesRepository.setDuotonePreset(null)
        uiState.update { applySwitchToSingleColorTheme(it) }
    }

    fun switchToDuotoneTheme() {
        if (uiState.value.appearance.duotonePreset != null) return
        val updated = uiState.updateAndGet { applySwitchToDuotoneTheme(it) }
        userPreferencesRepository.setDuotonePreset(updated.appearance.duotonePreset)
        userPreferencesRepository.setDuotoneSwappedPresets(updated.appearance.duotoneSwappedPresets)
        userPreferencesRepository.setDynamicColorEnabled(false)
        userPreferencesRepository.setCustomAccentEnabled(false)
    }

    fun updateCornerRadius(radiusDp: Float) {
        userPreferencesRepository.setCornerRadiusDp(radiusDp)
        uiState.update { applyCornerRadius(it, radiusDp) }
    }

    fun selectTileStyle(style: TileStyle) {
        userPreferencesRepository.setTileStyle(style)
        uiState.update { applyTileStyle(it, style) }
    }

    fun selectSliderStyle(style: SliderStyle) {
        userPreferencesRepository.setSliderStyle(style)
        uiState.update { applySliderStyle(it, style) }
    }

    fun saveOutputSubfolder(rawFolder: String) {
        val saved = userPreferencesRepository.setOutputSubfolder(rawFolder)
        val banner = newBanner(strings().bannerOutputDirUpdated(saved), BannerSeverity.SUCCESS, null)
        uiState.update { applyOutputSubfolder(it, saved, banner) }
    }

    fun setWidgetHideFilename(hide: Boolean) {
        userPreferencesRepository.setWidgetHideFilename(hide)
        uiState.update { applyWidgetHideFilename(it, hide) }
    }

    fun setAutoCheckUpdates(enabled: Boolean) {
        userPreferencesRepository.setAutoCheckUpdatesEnabled(enabled)
        uiState.update { applyAutoCheckUpdates(it, enabled) }
    }

    fun reloadAppearancePreferencesIntoState() {
        val restoredLanguage = userPreferencesRepository.getAppLanguage()
        val activeDuotone = userPreferencesRepository.getDuotonePreset()
        val swappedSet = userPreferencesRepository.getDuotoneSwappedPresets()
        uiState.update { state ->
            applyReloadedPreferences(
                state = state,
                appLanguage = restoredLanguage,
                themeMode = userPreferencesRepository.getThemeMode(),
                dynamicColorEnabled = userPreferencesRepository.isDynamicColorEnabled(),
                accentPreset = userPreferencesRepository.getAccentPreset(),
                colorStyle = userPreferencesRepository.getColorStyle(),
                customAccentEnabled = userPreferencesRepository.isCustomAccentEnabled(),
                customAccentArgb = userPreferencesRepository.getCustomAccentArgb(),
                hasSavedCustomAccent = userPreferencesRepository.hasSavedCustomAccent(),
                duotonePreset = activeDuotone,
                duotoneSwappedPresets = swappedSet,
                lastDuotonePreset = userPreferencesRepository.getLastDuotonePreset(),
                liquidGlassLevel = userPreferencesRepository.getLiquidGlassLevel(),
                cornerRadiusDp = userPreferencesRepository.getCornerRadiusDp(),
                tileStyle = userPreferencesRepository.getTileStyle(),
                sliderStyle = userPreferencesRepository.getSliderStyle(),
                outputSubfolder = userPreferencesRepository.getOutputSubfolder(),
                widgetHideFilename = userPreferencesRepository.isWidgetHideFilename(),
                autoCheckUpdates = userPreferencesRepository.isAutoCheckUpdatesEnabled()
            )
        }
        val systemOverride = PerAppLocaleSync.resolveSystemOverride(appContext)
        if (systemOverride != null && systemOverride != restoredLanguage) {
            PerAppLocaleSync.applyToSystem(appContext, restoredLanguage)
        }
    }

    companion object {
        internal fun loadInitialAppearance(repo: UserPreferencesRepository): AppearanceUiState {
            val activeDuotone = repo.getDuotonePreset()
            val swappedSet = repo.getDuotoneSwappedPresets()
            return AppearanceUiState(
                appLanguage = repo.getAppLanguage(),
                themeMode = repo.getThemeMode(),
                dynamicColorEnabled = repo.isDynamicColorEnabled(),
                accentPreset = repo.getAccentPreset(),
                colorStyle = repo.getColorStyle(),
                customAccentEnabled = repo.isCustomAccentEnabled(),
                customAccentArgb = repo.getCustomAccentArgb(),
                hasSavedCustomAccent = repo.hasSavedCustomAccent(),
                duotonePreset = activeDuotone,
                duotoneSwappedPresets = swappedSet,
                duotoneSwapped = activeDuotone != null && activeDuotone in swappedSet,
                lastDuotonePreset = repo.getLastDuotonePreset(),
                liquidGlassLevel = repo.getLiquidGlassLevel(),
                cornerRadiusDp = repo.getCornerRadiusDp(),
                tileStyle = repo.getTileStyle(),
                sliderStyle = repo.getSliderStyle(),
                outputSubfolder = repo.getOutputSubfolder(),
                widgetHideFilename = repo.isWidgetHideFilename(),
                lifetimeConvertedCount = repo.getTotalConvertedCount(),
                lifetimeSavedBytes = repo.getTotalSavedBytes()
            )
        }

        internal fun applyDynamicColor(state: HomeUiState, enabled: Boolean): HomeUiState =
            state.applyDynamicColor(enabled)

        internal fun applyLiquidGlassLevel(state: HomeUiState, level: LiquidGlassLevel): HomeUiState =
            state.copy(appearance = state.appearance.copy(liquidGlassLevel = level))

        internal fun applyAppLanguage(state: HomeUiState, language: AppLanguage): HomeUiState =
            state.copy(appearance = state.appearance.copy(appLanguage = language))

        internal fun applyThemeMode(state: HomeUiState, mode: ThemeMode): HomeUiState =
            state.copy(appearance = state.appearance.copy(themeMode = mode))

        internal fun applyAccentPreset(state: HomeUiState, preset: AccentPreset): HomeUiState =
            state.applyAccentPreset(preset)

        internal fun applyColorStyle(state: HomeUiState, style: ColorStyle): HomeUiState =
            state.applyColorStyle(style)

        internal fun applyCustomAccentColor(state: HomeUiState, argb: Long): HomeUiState =
            state.applyCustomAccentColor(argb)

        internal fun applyDuotonePreset(state: HomeUiState, preset: DuotonePreset): HomeUiState =
            state.applyDuotonePreset(preset)

        internal fun applyDuotoneSwap(state: HomeUiState): HomeUiState =
            state.applyDuotoneSwap()

        internal fun applySwitchToSingleColorTheme(state: HomeUiState): HomeUiState =
            state.applySwitchToSingleColorMode()

        internal fun applySwitchToDuotoneTheme(state: HomeUiState): HomeUiState =
            state.applySwitchToDuotoneMode()

        internal fun applyCornerRadius(state: HomeUiState, radiusDp: Float): HomeUiState {
            val clamped = if (radiusDp.isFinite()) {
                radiusDp.coerceIn(
                    UserPreferencesRepository.MIN_CORNER_RADIUS_DP,
                    UserPreferencesRepository.MAX_CORNER_RADIUS_DP
                )
            } else {
                UserPreferencesRepository.DEFAULT_CORNER_RADIUS_DP
            }
            return state.copy(appearance = state.appearance.copy(cornerRadiusDp = clamped))
        }

        internal fun applyTileStyle(state: HomeUiState, style: TileStyle): HomeUiState =
            state.copy(appearance = state.appearance.copy(tileStyle = style))

        internal fun applySliderStyle(state: HomeUiState, style: SliderStyle): HomeUiState =
            state.copy(appearance = state.appearance.copy(sliderStyle = style))

        internal fun applyOutputSubfolder(
            state: HomeUiState,
            savedFolder: String,
            banner: BannerEvent? = null
        ): HomeUiState = state.copy(
            appearance = state.appearance.copy(outputSubfolder = savedFolder),
            bannerEvent = banner ?: state.bannerEvent
        )

        internal fun applyWidgetHideFilename(state: HomeUiState, hide: Boolean): HomeUiState =
            state.copy(appearance = state.appearance.copy(widgetHideFilename = hide))

        internal fun applyAutoCheckUpdates(state: HomeUiState, enabled: Boolean): HomeUiState =
            state.copy(update = state.update.copy(autoCheckUpdates = enabled))

        internal fun applyReloadedPreferences(
            state: HomeUiState,
            appLanguage: AppLanguage,
            themeMode: ThemeMode,
            dynamicColorEnabled: Boolean,
            accentPreset: AccentPreset,
            colorStyle: ColorStyle,
            customAccentEnabled: Boolean,
            customAccentArgb: Long,
            hasSavedCustomAccent: Boolean,
            duotonePreset: DuotonePreset?,
            duotoneSwappedPresets: Set<DuotonePreset>,
            lastDuotonePreset: DuotonePreset,
            liquidGlassLevel: LiquidGlassLevel,
            cornerRadiusDp: Float,
            tileStyle: TileStyle,
            sliderStyle: SliderStyle,
            outputSubfolder: String,
            widgetHideFilename: Boolean,
            autoCheckUpdates: Boolean = state.update.autoCheckUpdates
        ): HomeUiState = state.copy(
            appearance = state.appearance.copy(
                appLanguage = appLanguage,
                themeMode = themeMode,
                dynamicColorEnabled = dynamicColorEnabled,
                accentPreset = accentPreset,
                colorStyle = colorStyle,
                customAccentEnabled = customAccentEnabled,
                customAccentArgb = customAccentArgb,
                hasSavedCustomAccent = hasSavedCustomAccent,
                duotonePreset = duotonePreset,
                duotoneSwappedPresets = duotoneSwappedPresets,
                duotoneSwapped = duotonePreset != null && duotonePreset in duotoneSwappedPresets,
                lastDuotonePreset = lastDuotonePreset,
                liquidGlassLevel = liquidGlassLevel,
                cornerRadiusDp = cornerRadiusDp,
                tileStyle = tileStyle,
                sliderStyle = sliderStyle,
                outputSubfolder = outputSubfolder,
                widgetHideFilename = widgetHideFilename
            ),
            update = state.update.copy(autoCheckUpdates = autoCheckUpdates)
        )
    }
}
