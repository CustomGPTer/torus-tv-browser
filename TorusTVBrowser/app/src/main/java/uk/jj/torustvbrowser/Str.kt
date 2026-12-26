// SPDX-License-Identifier: GPL-3.0-only
// Torus TV Browser – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torustvbrowser

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.os.LocaleList
import java.util.Locale

/** On-screen text, read from res/values/strings.xml in the TV's or phone's language, or the one chosen in Settings. */
internal object Str {
    private const val PREFS = "app_language"
    private const val KEY = "language"
    @Volatile private lateinit var app: Context
    @Volatile private var fixed: Pair<String, Context>? = null

    /** Languages the browser has text for, in the order shown, with each name in its own language. Keep res/xml/locales_config.xml in step. */
    val LANGUAGES = listOf("en" to "English", "zh-CN" to "简体中文", "de" to "Deutsch", "es" to "Español", "fr" to "Français",
        "pt-BR" to "Português (Brasil)", "ru" to "Русский", "hi" to "हिन्दी", "id" to "Bahasa Indonesia", "tr" to "Türkçe", "it" to "Italiano")

    fun init(context: Context) { app = context }

    fun t(id: Int): String = context().getString(id)

    fun f(id: Int, vararg args: Any): String = context().getString(id, *args)

    /** A sentence with a number in it, in the form that number needs. */
    fun n(id: Int, count: Int): String = context().resources.getQuantityString(id, count, count.toString())

    /** The choice in Settings: "" follows the TV or phone; a tag from LANGUAGES fixes the language. */
    fun language(): String = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "").orEmpty()
        .takeIf { tag -> LANGUAGES.any { it.first == tag } }.orEmpty()

    fun choose(tag: String) { app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, tag).commit() }

    /** The name shown in Settings, written in its own language. */
    fun name(tag: String): String = LANGUAGES.firstOrNull { it.first == tag }?.second ?: t(R.string.language_automatic)

    fun english() = t(R.string.language_code) == "en"

    /** For the dates beside visits. In English, or where the device already uses the language, the device's own style is kept. */
    fun dates(): Locale {
        val device = Locale.getDefault(Locale.Category.FORMAT)
        val shown = Locale.forLanguageTag(t(R.string.language_code))
        return if (device.language == shown.language || language().isEmpty() && shown.language == "en") device else if (shown.language == "en") Locale.UK else shown
    }

    /** Call from attachBaseContext so a screen and its dialogs use the chosen language. */
    fun apply(activity: Activity) {
        val tag = language()
        if (tag.isNotEmpty()) activity.applyOverrideConfiguration(only(tag))
    }

    private fun only(tag: String) = Configuration().apply { setLocales(LocaleList.forLanguageTags(tag)) }

    /** The app's context in the language being shown. */
    fun context(): Context {
        val tag = language()
        if (tag.isEmpty()) return app
        fixed?.let { if (it.first == tag) return it.second }
        return app.createConfigurationContext(only(tag)).also { fixed = tag to it }
    }
}
