package si.tianze.dotvoice

import android.app.Activity
import android.app.Application
import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import androidx.annotation.StringRes
import androidx.core.content.edit
import java.util.Locale

internal enum class AppLanguage(val tag: String) {
    SYSTEM(""), CHINESE("zh-CN"), ENGLISH("en");

    fun resolve(systemLanguage: String): AppLanguage = when (this) {
        SYSTEM -> if (systemLanguage == "zh") CHINESE else ENGLISH
        else -> this
    }

    companion object {
        private const val KEY = "app_language"

        fun current(context: Context): AppLanguage {
            val tag = if (Build.VERSION.SDK_INT >= 33) {
                context.getSystemService(LocaleManager::class.java).applicationLocales.toLanguageTags()
            } else {
                CallSettings.preferences(context).getString(KEY, null)
            }
            return when (tag?.substringBefore('-')) {
                "zh" -> CHINESE
                "en" -> ENGLISH
                else -> SYSTEM
            }
        }
    }

    fun applyTo(activity: Activity) {
        if (current(activity) == this) return
        if (Build.VERSION.SDK_INT >= 33) {
            activity.getSystemService(LocaleManager::class.java).applicationLocales = LocaleList.forLanguageTags(tag)
        } else {
            CallSettings.preferences(activity).edit { putString(KEY, tag) }
            (activity.application as DotVoiceApplication).refreshLanguage()
            activity.recreate()
        }
    }
}

// Services and protocol errors can be created before any Activity exists.
@Volatile
internal lateinit var stringLookup: (Int) -> String

internal fun appText(@StringRes id: Int, vararg args: Any): String {
    val value = stringLookup(id)
    return if (args.isEmpty()) value else String.format(Locale.ROOT, value, *args)
}

class DotVoiceApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        refreshLanguage()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        refreshLanguage()
    }

    internal fun refreshLanguage() {
        val system = if (Build.VERSION.SDK_INT >= 33) {
            getSystemService(LocaleManager::class.java).systemLocales[0].language
        } else {
            Resources.getSystem().configuration.locales[0].language
        }
        val language = AppLanguage.current(this).resolve(system)
        val config = Configuration(resources.configuration).apply {
            setLocale(Locale.forLanguageTag(language.tag))
        }
        stringLookup = createConfigurationContext(config)::getString
    }
}
