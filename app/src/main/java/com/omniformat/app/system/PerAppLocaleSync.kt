package com.omniformat.app.system

import android.app.LocaleManager
import android.content.Context
import android.os.Build
import android.os.LocaleList
import com.omniformat.app.domain.model.AppLanguage
import java.util.Locale

/**
 * Synchronizes OmniFormat's in-app language selection with Android 13+ (API 33+) per-app
 * system language settings via [LocaleManager]. Safely no-ops / returns `null` below API 33.
 */
object PerAppLocaleSync {

    fun toBcp47Tag(language: AppLanguage): String = when (language) {
        AppLanguage.ZH_CN -> "zh-CN"
        AppLanguage.ZH_TW -> "zh-TW"
        AppLanguage.EN -> "en"
        AppLanguage.KO -> "ko"
        AppLanguage.JA -> "ja"
    }

    fun fromLocaleTag(tag: String?): AppLanguage? {
        val normalized = tag?.trim()?.replace('_', '-')?.lowercase(Locale.ROOT).orEmpty()
        if (normalized.isEmpty()) return null
        return when {
            normalized.startsWith("zh-hant") ||
                normalized == "zh-tw" ||
                normalized.startsWith("zh-tw-") ||
                normalized == "zh-hk" ||
                normalized.startsWith("zh-hk-") ||
                normalized == "zh-mo" ||
                normalized.startsWith("zh-mo-") -> AppLanguage.ZH_TW
            normalized == "zh" || normalized.startsWith("zh-") -> AppLanguage.ZH_CN
            normalized == "en" || normalized.startsWith("en-") -> AppLanguage.EN
            normalized == "ko" || normalized.startsWith("ko-") -> AppLanguage.KO
            normalized == "ja" || normalized.startsWith("ja-") -> AppLanguage.JA
            else -> null
        }
    }

    fun applyToSystem(context: Context, language: AppLanguage) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        runCatching {
            val localeManager = context.getSystemService(LocaleManager::class.java) ?: return
            localeManager.applicationLocales = LocaleList.forLanguageTags(toBcp47Tag(language))
        }
    }

    fun resolveSystemOverride(context: Context): AppLanguage? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
        return runCatching {
            val localeManager = context.getSystemService(LocaleManager::class.java) ?: return null
            val locales = localeManager.applicationLocales
            if (locales.isEmpty) return null
            for (i in 0 until locales.size()) {
                val matched = fromLocaleTag(locales[i]?.toLanguageTag())
                if (matched != null) return matched
            }
            null
        }.getOrNull()
    }
}
