package com.omniformat.app.ui

import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.compose.ui.graphics.Color
import com.omniformat.app.data.preferences.UserPreferencesRepository
import com.omniformat.app.domain.model.AccentPreset
import com.omniformat.app.domain.model.AppLanguage
import com.omniformat.app.domain.model.DuotonePreset
import com.omniformat.app.domain.model.MediaCategory
import com.omniformat.app.domain.model.ToolWorkspaceId
import com.omniformat.app.ui.components.OmniBrandIcons
import com.omniformat.app.ui.tools.icon
import com.omniformat.app.ui.home.AppearanceUiState
import com.omniformat.app.ui.home.HomeUiState
import com.omniformat.app.ui.theme.buildDuotonePalette
import com.omniformat.app.ui.theme.contrastRatio
import com.omniformat.app.ui.theme.stringsForLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class DuotoneThemeTest {

    @Test
    fun allSixteenDuotonePresetsAreOpaqueAndDistinct() {
        assertEquals(16, DuotonePreset.entries.size)
        for (preset in DuotonePreset.entries) {
            assertTrue("Preset label blank: ${preset.name}", preset.label.isNotBlank())
            assertEquals(
                "Base alpha must be 0xFF for ${preset.name}",
                0xFF000000L,
                preset.baseArgb and 0xFF000000L
            )
            assertEquals(
                "Clash alpha must be 0xFF for ${preset.name}",
                0xFF000000L,
                preset.clashArgb and 0xFF000000L
            )
            assertNotEquals(
                "Base and clash must differ for ${preset.name}",
                preset.baseArgb,
                preset.clashArgb
            )
        }
    }

    @Test
    fun swapLogicReversesBaseAndClashExactly() {
        for (preset in DuotonePreset.entries) {
            assertEquals(preset.baseArgb, preset.resolvedBaseArgb(swapped = false))
            assertEquals(preset.clashArgb, preset.resolvedClashArgb(swapped = false))
            assertEquals(preset.clashArgb, preset.resolvedBaseArgb(swapped = true))
            assertEquals(preset.baseArgb, preset.resolvedClashArgb(swapped = true))
        }
    }

    @Test
    fun allThirtyTwoDuotonePalettesMeetWcagContrastAndPureDuotoneInvariants() {
        for (preset in DuotonePreset.entries) {
            for (swapped in listOf(false, true)) {
                val base = Color(preset.resolvedBaseArgb(swapped))
                val clash = Color(preset.resolvedClashArgb(swapped))
                val palette = buildDuotonePalette(base = base, clash = clash)
                val scheme = palette.colorScheme
                val ext = palette.extendedColors
                val tag = "${preset.name}(swapped=$swapped)"

                // Pure duotone invariant: zero third hue on secondary
                assertEquals("Secondary must match primary for $tag", scheme.primary, scheme.secondary)
                assertTrue("isDuotoneTheme must be true for $tag", ext.isDuotoneTheme)
                assertEquals("isDark must match effectiveIsDark for $tag", palette.effectiveIsDark, ext.isDark)

                // WCAG AA (>= 4.5) on page background and card surface
                val bgContrast = contrastRatio(scheme.onBackground, scheme.background)
                assertTrue(
                    "onBackground vs background contrast $bgContrast < 4.5 for $tag",
                    bgContrast >= 4.5f
                )
                val cardContrast = contrastRatio(scheme.onSurface, ext.cardBackground)
                assertTrue(
                    "onSurface vs cardBackground contrast $cardContrast < 4.5 for $tag",
                    cardContrast >= 4.5f
                )

                // Primary CTA text contrast: >= 4.5 (WCAG AA) using base ink, or >= 4.5 fallback B/W
                val clashBaseContrast = contrastRatio(clash, base)
                val onPrimaryContrast = contrastRatio(scheme.onPrimary, scheme.primary)
                if (clashBaseContrast >= 4.5f) {
                    assertEquals("Expected base ink onPrimary for $tag", base, scheme.onPrimary)
                    assertTrue(
                        "onPrimary vs primary contrast $onPrimaryContrast < 4.5 for $tag",
                        onPrimaryContrast >= 4.5f
                    )
                } else {
                    assertTrue(
                        "Fallback B/W onPrimary contrast $onPrimaryContrast < 4.5 for $tag",
                        onPrimaryContrast >= 4.5f
                    )
                }

                // Low-contrast card vs clash pairs must receive protective outline color
                if (contrastRatio(ext.cardBackground, clash) < 2.0f) {
                    assertNotEquals(
                        "Expected non-transparent outline fallback for low-contrast pair $tag",
                        Color.Transparent,
                        ext.primaryOutlineColor
                    )
                }
            }
        }

        // Explicitly verify Burgundy x Sapphire triggers outline fallback
        val burgundySapphire = buildDuotonePalette(
            base = Color(DuotonePreset.BURGUNDY_SAPPHIRE.baseArgb),
            clash = Color(DuotonePreset.BURGUNDY_SAPPHIRE.clashArgb)
        )
        assertNotEquals(Color.Transparent, burgundySapphire.extendedColors.primaryOutlineColor)
    }

    @Test
    fun allFiveLanguagesProvideNonBlankDuotoneCopyAndSixteenPresetNames() {
        for (lang in AppLanguage.entries) {
            val s = stringsForLanguage(lang)
            assertTrue("settingsDuotoneTitle blank for $lang", s.settingsDuotoneTitle.isNotBlank())
            assertTrue("settingsDuotoneSwap blank for $lang", s.settingsDuotoneSwap.isNotBlank())
            assertTrue("settingsDuotoneOverridesMode blank for $lang", s.settingsDuotoneOverridesMode.isNotBlank())
            for (preset in DuotonePreset.entries) {
                val localized = s.duotonePresetLabel(preset)
                assertTrue("Label blank for $lang / ${preset.name}", localized.isNotBlank())
            }
        }
    }

    @Test
    fun stateMutexAndPreferencesPersistenceWorkAndHandleInvalidValues() {
        // 1. State transition mutex checks
        var state = HomeUiState(
            appearance = AppearanceUiState(
                dynamicColorEnabled = true,
                customAccentEnabled = true,
                accentPreset = AccentPreset.EMERALD
            )
        )
        state = state.applyDuotonePreset(DuotonePreset.KLEIN_BLUE_GLAZE)
        assertEquals(DuotonePreset.KLEIN_BLUE_GLAZE, state.appearance.duotonePreset)
        assertFalse(state.appearance.duotoneSwapped)
        assertFalse(state.appearance.dynamicColorEnabled)
        assertFalse(state.appearance.customAccentEnabled)

        // Second tap on active preset swaps base/clash
        state = state.applyDuotonePreset(DuotonePreset.KLEIN_BLUE_GLAZE)
        assertTrue(state.appearance.duotoneSwapped)

        // Switching to a different unswapped duotone starts at false for that preset
        state = state.applyDuotonePreset(DuotonePreset.PEARL_WHITE_MIDNIGHT)
        assertEquals(DuotonePreset.PEARL_WHITE_MIDNIGHT, state.appearance.duotonePreset)
        assertFalse(state.appearance.duotoneSwapped)

        // Q1 Fix: Switching BACK to KLEIN_BLUE_GLAZE must preserve its previously swapped polarity!
        state = state.applyDuotonePreset(DuotonePreset.KLEIN_BLUE_GLAZE)
        assertEquals(DuotonePreset.KLEIN_BLUE_GLAZE, state.appearance.duotonePreset)
        assertTrue("Previously swapped KLEIN_BLUE_GLAZE must stay swapped when returning", state.appearance.duotoneSwapped)

        // Switching to PEARL_WHITE_MIDNIGHT again keeps its own unswapped state, then toggling swaps only PEARL
        state = state.applyDuotonePreset(DuotonePreset.PEARL_WHITE_MIDNIGHT)
        assertFalse(state.appearance.duotoneSwapped)
        state = state.applyDuotoneSwap()
        assertTrue(state.appearance.duotoneSwapped)
        assertTrue(DuotonePreset.KLEIN_BLUE_GLAZE in state.appearance.duotoneSwappedPresets)
        assertTrue(DuotonePreset.PEARL_WHITE_MIDNIGHT in state.appearance.duotoneSwappedPresets)

        // 3A Single <-> Duotone mode switch remembers last preset & its independent swapped polarity
        val inSingle = state.applySwitchToSingleColorMode()
        assertNull(inSingle.appearance.duotonePreset)
        assertEquals(DuotonePreset.PEARL_WHITE_MIDNIGHT, inSingle.appearance.lastDuotonePreset)
        val backInDuotone = inSingle.applySwitchToDuotoneMode()
        assertEquals(DuotonePreset.PEARL_WHITE_MIDNIGHT, backInDuotone.appearance.duotonePreset)
        assertTrue(backInDuotone.appearance.duotoneSwapped)

        // D2 default polarity check (raw sampled RGB preserved untouched)
        assertEquals(0xFFBBD7ECL, DuotonePreset.SEA_SALT_COCOA.baseArgb)
        assertEquals(0xFF5D3724L, DuotonePreset.SEA_SALT_COCOA.clashArgb)

        // Exiting via AccentPreset clears duotone
        val afterAccent = state.applyAccentPreset(AccentPreset.IOS_BLUE)
        assertNull(afterAccent.appearance.duotonePreset)
        assertEquals(AccentPreset.IOS_BLUE, afterAccent.appearance.accentPreset)
        assertFalse(afterAccent.appearance.dynamicColorEnabled)
        assertFalse(afterAccent.appearance.customAccentEnabled)

        // Exiting via custom RGB clears duotone
        val afterCustom = state.applyCustomAccentColor(0xFF123456L)
        assertNull(afterCustom.appearance.duotonePreset)
        assertTrue(afterCustom.appearance.customAccentEnabled)
        assertFalse(afterCustom.appearance.dynamicColorEnabled)

        // Exiting via Dynamic Color ON clears duotone (turning OFF keeps current)
        val afterDynamicOn = state.applyDynamicColor(true)
        assertNull(afterDynamicOn.appearance.duotonePreset)
        assertTrue(afterDynamicOn.appearance.dynamicColorEnabled)

        // 2. Real UserPreferencesRepository fresh-install defaults + persistence + invalid string fallback
        val fakePrefs = InMemorySharedPreferences()
        val fakeContext = object : ContextWrapper(null) {
            override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = fakePrefs
        }
        val repo = UserPreferencesRepository(fakeContext)
        // Fresh-install defaults: System-following monochrome + Tea-Rose remembered for duotone + 28dp pebble corners + STAMP_SLOT + SEA_WAVE
        assertNull(repo.getDuotonePreset())
        assertFalse(repo.isDuotoneSwapped())
        assertEquals(setOf(DuotonePreset.EBONY_TEA_ROSE), repo.getDuotoneSwappedPresets())
        assertEquals(DuotonePreset.EBONY_TEA_ROSE, repo.getLastDuotonePreset())
        assertEquals(28f, repo.getCornerRadiusDp(), 0.001f)
        assertEquals(com.omniformat.app.domain.model.TileStyle.STAMP_SLOT, repo.getTileStyle())
        assertEquals(com.omniformat.app.domain.model.SliderStyle.SEA_WAVE, repo.getSliderStyle())

        // Fresh-install language resolves dynamically from current system locale
        assertEquals(UserPreferencesRepository.resolveDefaultLanguage(), repo.getAppLanguage())

        // Switching to duotone persists preset and swap polarity across restarts
        repo.setDuotonePreset(DuotonePreset.EBONY_TEA_ROSE)
        repo.setDuotoneSwapped(true)
        assertEquals(DuotonePreset.EBONY_TEA_ROSE, repo.getDuotonePreset())
        assertTrue(repo.isDuotoneSwapped())

        // Explicitly switching back to Single-Color mode persists null across restarts while preserving Tea-Rose swap memory
        repo.setDuotonePreset(null)
        assertNull(repo.getDuotonePreset())
        assertEquals(DuotonePreset.EBONY_TEA_ROSE, repo.getLastDuotonePreset())
        assertEquals(setOf(DuotonePreset.EBONY_TEA_ROSE), repo.getDuotoneSwappedPresets())

        repo.setDuotonePreset(DuotonePreset.MINERAL_PURPLE_NEON)
        repo.setDuotoneSwapped(true)
        assertEquals(DuotonePreset.MINERAL_PURPLE_NEON, repo.getDuotonePreset())
        assertTrue(repo.isDuotoneSwapped())
        // Legacy boolean seamlessly migrates into per-preset swapped set
        assertTrue(DuotonePreset.MINERAL_PURPLE_NEON in repo.getDuotoneSwappedPresets())

        // Persisting multi-preset swap set keeps independent states across presets
        repo.setDuotoneSwappedPresets(setOf(DuotonePreset.MINERAL_PURPLE_NEON, DuotonePreset.KLEIN_BLUE_GLAZE))
        assertEquals(
            setOf(DuotonePreset.MINERAL_PURPLE_NEON, DuotonePreset.KLEIN_BLUE_GLAZE),
            repo.getDuotoneSwappedPresets()
        )
        assertEquals(DuotonePreset.MINERAL_PURPLE_NEON, repo.getLastDuotonePreset())

        // 5-language 3A + 6A UI strings non-blank parity check
        for (lang in AppLanguage.entries) {
            val m = stringsForLanguage(lang).mediaExtras
            assertTrue(m.settingsColorThemeTitle.isNotBlank())
            assertTrue(m.settingsThemeTabSingle.isNotBlank())
            assertTrue(m.settingsThemeTabDuotone.isNotBlank())
            assertTrue(m.toolsSearchHint.isNotBlank())
            assertTrue(m.toolsSearchEmpty.isNotBlank())
            assertTrue(m.toolsGroupTabMedia.isNotBlank())
            assertTrue(m.toolsGroupTabImage.isNotBlank())
            assertTrue(m.toolsGroupTabDocPdf.isNotBlank())
            assertTrue(m.toolsGroupTabArchive.isNotBlank())
            assertTrue(m.toolsGroupCountSub(8).isNotBlank())
        }

        // Corrupt / removed preset name safely falls back to null
        fakePrefs.edit().putString("duotone_preset", "NON_EXISTENT_PRESET_999").apply()
        assertNull(repo.getDuotonePreset())

        // Clearing back to null removes key
        repo.setDuotonePreset(DuotonePreset.PEARL_WHITE_MIDNIGHT)
        repo.setDuotonePreset(null)
        assertNull(repo.getDuotonePreset())
    }

    @Test
    fun resolveDefaultLanguageMapsRegionalLocalesAndFallsBackToEnglish() {
        assertEquals(AppLanguage.ZH_TW, UserPreferencesRepository.resolveDefaultLanguage(Locale.forLanguageTag("zh-Hant")))
        assertEquals(AppLanguage.ZH_TW, UserPreferencesRepository.resolveDefaultLanguage(Locale.forLanguageTag("zh-TW")))
        assertEquals(AppLanguage.ZH_TW, UserPreferencesRepository.resolveDefaultLanguage(Locale.forLanguageTag("zh-HK")))
        assertEquals(AppLanguage.ZH_TW, UserPreferencesRepository.resolveDefaultLanguage(Locale.forLanguageTag("zh-MO")))
        assertEquals(AppLanguage.ZH_CN, UserPreferencesRepository.resolveDefaultLanguage(Locale.forLanguageTag("zh-CN")))
        assertEquals(AppLanguage.ZH_CN, UserPreferencesRepository.resolveDefaultLanguage(Locale.forLanguageTag("zh-Hans-SG")))
        assertEquals(AppLanguage.ZH_CN, UserPreferencesRepository.resolveDefaultLanguage(Locale.forLanguageTag("zh")))
        assertEquals(AppLanguage.JA, UserPreferencesRepository.resolveDefaultLanguage(Locale.forLanguageTag("ja-JP")))
        assertEquals(AppLanguage.KO, UserPreferencesRepository.resolveDefaultLanguage(Locale.forLanguageTag("ko-KR")))
        assertEquals(AppLanguage.EN, UserPreferencesRepository.resolveDefaultLanguage(Locale.forLanguageTag("en-US")))
        assertEquals(AppLanguage.EN, UserPreferencesRepository.resolveDefaultLanguage(Locale.forLanguageTag("fr-FR")))
        assertEquals(AppLanguage.EN, UserPreferencesRepository.resolveDefaultLanguage(Locale.forLanguageTag("de-DE")))
    }

    @Test
    fun brandIconsProvideDistinctVectorsForAllCategoriesWorkflowsAndNavStates() {
        val categoryVectors = MediaCategory.entries.map { OmniBrandIcons.forCategory(it) }
        assertEquals(8, categoryVectors.size)
        assertEquals(8, categoryVectors.map { it.name }.toSet().size)
        categoryVectors.forEach { vec ->
            assertTrue("Vector ${vec.name} should have draw nodes", vec.root.size > 0)
        }
        val workspaceVectors = ToolWorkspaceId.entries.map { it.icon() }
        assertEquals(ToolWorkspaceId.entries.size, workspaceVectors.size)
        assertEquals(
            "Every ToolWorkspaceId must map to a unique custom I2 OmniBrandIcons vector",
            ToolWorkspaceId.entries.size,
            workspaceVectors.map { it.name }.toSet().size
        )
        workspaceVectors.forEach { vec ->
            assertTrue("Workspace vector ${vec.name} must belong to OmniBrandIcons", vec.name.startsWith("Omni"))
            assertTrue("Vector ${vec.name} should have draw nodes", vec.root.size > 0)
        }
        assertTrue(OmniBrandIcons.MultiFileStack.root.size > 0)
        assertTrue(OmniBrandIcons.NavBackArrow.root.size > 0)
        assertTrue(OmniBrandIcons.NavBackArrow.autoMirror)
        assertNotEquals(OmniBrandIcons.NavToolsGridFilled.name, OmniBrandIcons.NavToolsGridOutlined.name)
        assertTrue(OmniBrandIcons.NavToolsGridFilled.root.size > 0)
        assertTrue(OmniBrandIcons.NavToolsGridOutlined.root.size > 0)
    }

    private class InMemorySharedPreferences : SharedPreferences {
        private val data = linkedMapOf<String, Any?>()

        override fun getAll(): MutableMap<String, *> = HashMap(data)
        override fun getString(key: String?, defValue: String?): String? = data[key] as? String ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            (data[key] as? Set<String>)?.toMutableSet() ?: defValues
        override fun getInt(key: String?, defValue: Int): Int = data[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = data[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = data[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = data[key] as? Boolean ?: defValue
        override fun contains(key: String?): Boolean = data.containsKey(key)
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val pending = linkedMapOf<String, Any?>()
            private val removals = linkedSetOf<String>()
            private var clearAll = false

            override fun putString(key: String?, value: String?) = apply { if (key != null) pending[key] = value }
            override fun putStringSet(key: String?, values: MutableSet<String>?) = apply { if (key != null) pending[key] = values }
            override fun putInt(key: String?, value: Int) = apply { if (key != null) pending[key] = value }
            override fun putLong(key: String?, value: Long) = apply { if (key != null) pending[key] = value }
            override fun putFloat(key: String?, value: Float) = apply { if (key != null) pending[key] = value }
            override fun putBoolean(key: String?, value: Boolean) = apply { if (key != null) pending[key] = value }
            override fun remove(key: String?) = apply { if (key != null) removals.add(key) }
            override fun clear() = apply { clearAll = true }
            override fun commit(): Boolean {
                apply()
                return true
            }
            override fun apply() {
                if (clearAll) data.clear()
                removals.forEach { data.remove(it) }
                data.putAll(pending)
            }
        }
    }
}
