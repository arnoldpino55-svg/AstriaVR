package dev.astriavr.player

import android.content.Context
import android.content.res.Configuration
import java.util.Locale

/**
 * App language is independent of the phone language and survives upgrades and resets.
 * Without a saved choice the app speaks Spanish, unless the phone itself is set to Chinese.
 */
object AppLanguage {
    private const val KEY = "app_language"

    private fun code(language: Int) = when (language) { AppText.ZH -> "zh"; AppText.EN -> "en"; else -> "es" }

    fun load(context: Context) {
        val saved = context.getSharedPreferences("astriavr-settings", Context.MODE_PRIVATE).getString(KEY, null)
        AppText.setLanguage(when (saved) {
            "zh" -> AppText.ZH
            "en" -> AppText.EN
            "es" -> AppText.ES
            else -> if (Locale.getDefault().language == "zh") AppText.ZH else AppText.ES
        })
    }

    fun select(context: Context, language: Int) {
        context.getSharedPreferences("astriavr-settings", Context.MODE_PRIVATE).edit()
            .putString(KEY, code(language)).apply()
        AppText.setLanguage(language)
    }

    fun select(context: Context, english: Boolean) = select(context, if (english) AppText.EN else AppText.ZH)

    fun configuration() = Configuration().apply {
        fontScale = 1f
        setLocale(when (AppText.language()) {
            AppText.ZH -> Locale.SIMPLIFIED_CHINESE
            AppText.EN -> Locale.ENGLISH
            else -> Locale("es")
        })
    }
}
