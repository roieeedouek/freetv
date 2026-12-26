package com.douek.freetv.ui

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import androidx.annotation.StringRes
import com.douek.freetv.R
import com.douek.freetv.data.Catalog
import com.douek.freetv.data.Channel
import com.douek.freetv.data.Group
import com.douek.freetv.data.flag
import java.text.Collator
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/** The interface's texts in one language. */
interface Words {
    val locale: Locale
    /** Written from right to left; the whole screen is mirrored then. */
    val rtl: Boolean get() = locale.language in setOf("he", "iw", "ar")
    fun text(@StringRes id: Int, vararg args: Any): String
}

/** The languages there are texts for, each by its own name. */
val LANGUAGES = listOf(
    "en" to "English", "he" to "עברית", "ar" to "العربية", "ru" to "Русский",
    "es" to "Español", "fr" to "Français", "de" to "Deutsch", "pt" to "Português",
)

/** [tag] is one of [LANGUAGES], or empty for the TV's own language. */
class AndroidWords(context: Context, tag: String) : Words {
    override val locale: Locale = Locale.forLanguageTag(
        tag.ifEmpty {
            val own = Resources.getSystem().configuration.locales[0].toLanguageTag().substringBefore('-').replace("iw", "he")
            if (LANGUAGES.any { it.first == own }) own else "en"
        },
    )
    private val resources =
        // `it`, because a Configuration has a locale of its own.
        context.createConfigurationContext(Configuration(context.resources.configuration).also { it.setLocale(locale) }).resources

    // ROOT: digits stay the ones printed on the remote.
    override fun text(id: Int, vararg args: Any): String =
        resources.getString(id).let { if (args.isEmpty()) it else String.format(Locale.ROOT, it, *args) }
}

/** Names of countries, languages and categories in the viewer's language. */
class Names(private val words: Words) {
    private val known = ConcurrentHashMap<String, String>()
    private val english = words.locale.language == "en"

    fun country(group: Group): String = known.getOrPut("c${group.code}") {
        val code = if (group.code == "uk") "GB" else group.code.uppercase()
        translated(group) { Locale("", code).getDisplayCountry(words.locale).takeIf { it.isNotEmpty() && it != code } }
    }

    fun language(group: Group): String = known.getOrPut("l${group.code}") {
        translated(group) {
            val name = Locale(group.code).getDisplayLanguage(words.locale)
            name.takeIf { it.isNotEmpty() && it != group.code }?.replaceFirstChar { it.titlecase(words.locale) }
        }
    }

    fun category(group: Group): String = known.getOrPut("g${group.code}") { CATEGORY_TEXTS[group.code]?.let { words.text(it) } ?: group.name }

    private inline fun translated(group: Group, name: () -> String?) = if (english) group.name else name() ?: group.name

    fun withFlag(country: Group) = "${flag(country.code)} ${country(country)}".trim()

    fun categories(catalog: Catalog, channel: Channel, limit: Int = 2) = catalog.categories(channel).take(limit).joinToString { category(it) }
    fun languages(catalog: Catalog, channel: Channel, limit: Int = 3) = catalog.languages(channel).take(limit).joinToString { language(it) }

    fun sorted(groups: List<Group>, name: (Group) -> String): List<Group> {
        val collator = Collator.getInstance(words.locale)
        return groups.map { it to collator.getCollationKey(name(it)) }.sortedBy { it.second }.map { it.first }
    }
}

private val CATEGORY_TEXTS = mapOf(
    "animation" to R.string.category_animation, "auto" to R.string.category_auto, "business" to R.string.category_business,
    "classic" to R.string.category_classic, "comedy" to R.string.category_comedy, "cooking" to R.string.category_cooking,
    "culture" to R.string.category_culture, "documentary" to R.string.category_documentary,
    "education" to R.string.category_education, "entertainment" to R.string.category_entertainment,
    "family" to R.string.category_family, "general" to R.string.category_general, "kids" to R.string.category_kids,
    "legislative" to R.string.category_legislative, "lifestyle" to R.string.category_lifestyle,
    "movies" to R.string.category_movies, "music" to R.string.category_music, "news" to R.string.category_news,
    "outdoor" to R.string.category_outdoor, "public" to R.string.category_public, "relax" to R.string.category_relax,
    "religious" to R.string.category_religious, "science" to R.string.category_science, "series" to R.string.category_series,
    "shop" to R.string.category_shop, "sports" to R.string.category_sports, "top-news" to R.string.category_top_news,
    "travel" to R.string.category_travel, "weather" to R.string.category_weather,
)
