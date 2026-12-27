package com.cloudnest.app

import android.app.Activity
import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import androidx.core.content.edit
import androidx.annotation.StringRes

internal enum class AppLanguage(val tag: String, @get:StringRes val label: Int) {
    Automatic("", R.string.language_automatic),
    English("en", R.string.language_english),
    SimplifiedChinese("zh-Hans", R.string.language_simplified_chinese),
    TraditionalChinese("zh-Hant", R.string.language_traditional_chinese),
    Japanese("ja", R.string.language_japanese),
    Korean("ko", R.string.language_korean);

    companion object {
        private const val preferences = "app_language"
        private const val key = "language_tag"

        fun current(context: Context): AppLanguage {
            val tag = if (Build.VERSION.SDK_INT >= 33) {
                context.getSystemService(LocaleManager::class.java).applicationLocales[0]?.toLanguageTag().orEmpty()
            } else {
                context.getSharedPreferences(preferences, Context.MODE_PRIVATE).getString(key, "").orEmpty()
            }
            return entries.firstOrNull { it.tag == tag } ?: Automatic
        }

        fun change(activity: Activity, language: AppLanguage) {
            if (current(activity) == language) return
            if (Build.VERSION.SDK_INT >= 33) {
                activity.getSystemService(LocaleManager::class.java).applicationLocales = LocaleList.forLanguageTags(language.tag)
            } else {
                activity.getSharedPreferences(preferences, Context.MODE_PRIVATE).edit { putString(key, language.tag) }
                activity.recreate()
            }
        }

        fun localize(context: Context): Context {
            if (Build.VERSION.SDK_INT >= 33) return context
            val language = current(context)
            if (language == Automatic) return context
            val override = Configuration().apply { setLocales(LocaleList.forLanguageTags(language.tag)) }
            return context.createConfigurationContext(override)
        }
    }
}
