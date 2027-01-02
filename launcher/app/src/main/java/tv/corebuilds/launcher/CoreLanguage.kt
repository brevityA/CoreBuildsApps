package tv.corebuilds.launcher

import android.app.LocaleManager
import android.content.Context
import android.os.LocaleList
import android.annotation.TargetApi
import java.util.Locale

/**
 * Core's own language through Android's per-app languages (Android 13+). Setting one
 * restarts Core's activity in that language; null follows the TV.
 */
internal object CoreLanguage {
    /** The languages Core is translated into, as res/xml/locales_config.xml lists them. */
    val TAGS = listOf("en", "de", "es", "fr", "it", "nl", "pl", "pt", "sv", "da", "nb", "tr")

    /** Each language in its own words: "Deutsch", not "German". */
    fun name(tag: String): String = Locale.forLanguageTag(tag).let { it.getDisplayLanguage(it) }.replaceFirstChar { it.titlecase(Locale.forLanguageTag(tag)) }

    fun current(context: Context): String? =
        if (android.os.Build.VERSION.SDK_INT < 33) null else currentApi33(context)

    @TargetApi(33)
    private fun currentApi33(context: Context): String? = try {
        context.getSystemService(LocaleManager::class.java)?.applicationLocales?.takeIf { !it.isEmpty }?.get(0)?.language?.takeIf { it in TAGS }
    } catch (_: RuntimeException) { null }

    fun set(context: Context, tag: String?) {
        if (android.os.Build.VERSION.SDK_INT < 33) return
        setApi33(context, tag)
    }

    @TargetApi(33)
    private fun setApi33(context: Context, tag: String?) {
        try {
            context.getSystemService(LocaleManager::class.java)?.applicationLocales =
                if (tag == null) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(tag)
        } catch (_: RuntimeException) {}
    }
}
