package com.bettercam.app.data

import android.app.Activity
import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import androidx.core.content.edit
import java.util.Locale

/**
 * The language of the app. An empty tag follows the phone, and falls back to English when the phone's language is not
 * among [NAMES]. From Android 13 on the system keeps the choice, so it always matches the phone's own settings page.
 */
object Languages {
    const val AUTO = ""

    /** Each language in its own words, so everybody finds theirs. */
    val NAMES = linkedMapOf(
        "tr" to "Türkçe", "en" to "English", "de" to "Deutsch", "es" to "Español", "fr" to "Français",
        "pt" to "Português", "ru" to "Русский", "ar" to "العربية", "ja" to "日本語", "zh-CN" to "简体中文",
    )

    private fun prefs(context: Context) = context.getSharedPreferences("language", Context.MODE_PRIVATE)

    fun current(context: Context): String {
        if (Build.VERSION.SDK_INT < 33) return prefs(context).getString("tag", AUTO).orEmpty()
        val chosen = context.getSystemService(LocaleManager::class.java).applicationLocales
        if (chosen.isEmpty) return AUTO
        return NAMES.keys.firstOrNull { Locale.forLanguageTag(it).language == chosen[0].language } ?: AUTO
    }

    fun choose(activity: Activity, tag: String) {
        if (tag == current(activity)) return
        if (Build.VERSION.SDK_INT >= 33) {
            activity.getSystemService(LocaleManager::class.java).applicationLocales = LocaleList.forLanguageTags(tag)
        } else {
            prefs(activity).edit(commit = true) { putString("tag", tag) }
            activity.recreate()
        }
    }

    /** Up to Android 12 the app has to put the chosen language in place itself. */
    fun wrap(base: Context): Context {
        if (Build.VERSION.SDK_INT >= 33) return base
        val tag = prefs(base).getString("tag", AUTO).orEmpty()
        val locales = if (tag == AUTO) Resources.getSystem().configuration.locales else LocaleList.forLanguageTags(tag)
        LocaleList.setDefault(locales)
        if (tag == AUTO) return base
        return base.createConfigurationContext(Configuration().apply { setLocales(locales) })
    }
}
