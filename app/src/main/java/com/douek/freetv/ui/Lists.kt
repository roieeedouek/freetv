package com.douek.freetv.ui

import androidx.annotation.StringRes
import com.douek.freetv.R
import com.douek.freetv.data.Catalog
import com.douek.freetv.data.Channel
import com.douek.freetv.data.Group
import com.douek.freetv.data.Store

/** The entries of the guide's side menu. */
enum class Section(@StringRes val label: Int) {
    SEARCH(R.string.nav_search), FAVORITES(R.string.nav_favorites), RECENTS(R.string.nav_recent),
    MY_COUNTRY(R.string.nav_country), ALL(R.string.nav_all), COUNTRIES(R.string.nav_countries),
    CATEGORIES(R.string.nav_categories), LANGUAGES(R.string.nav_languages), SETTINGS(R.string.nav_settings);

    /** Search and Settings are always there: without Settings nothing could be brought back. */
    val optional get() = this != SEARCH && this != SETTINGS
}

/**
 * Names a list of channels, for example "all" or "country:il", so that it can
 * be remembered and rebuilt.
 */
@JvmInline
value class ListId(val text: String) {
    val kind get() = text.substringBefore(':')
    val code get() = text.substringAfter(':', "")

    /** Whether the viewer can change the order, and with it the numbers. */
    val movable get() = kind != "recents" && kind != "search" && kind != "hidden"

    fun title(catalog: Catalog, words: Words, names: Names): String = when (kind) {
        "favorites" -> words.text(R.string.nav_favorites)
        "recents" -> words.text(R.string.list_recents)
        "hidden" -> words.text(R.string.set_hidden)
        "country" -> catalog.countries.named(code)?.let { names.withFlag(it) }.orEmpty()
        "category" -> catalog.categories.named(code)?.let { names.category(it) }.orEmpty()
        "language" -> catalog.languages.named(code)?.let { names.language(it) }.orEmpty()
        "search" -> words.text(R.string.nav_search)
        else -> words.text(R.string.nav_all)
    }

    /** What the list shows, in its order. */
    fun channels(catalog: Catalog, store: Store): List<Channel> {
        if (kind == "hidden") return catalog.channels.filter { it.id in store.hidden }
        return everything(catalog, store).filter(visible(catalog, store))
    }

    /** The list in its order with what is hidden still in it. */
    fun everything(catalog: Catalog, store: Store): List<Channel> {
        val channels = when (kind) {
            "favorites" -> return store.favorites.mapNotNull { catalog.byId[it] }
            "recents" -> return store.recents.mapNotNull { catalog.byId[it] }
            "country" -> catalog.countries.at(code).let { at -> catalog.channels.filter { it.country == at } }
            "category" -> catalog.categories.at(code).let { at -> catalog.channels.filter { at >= 0 && it.categories shr at and 1 != 0 } }
            "language" -> catalog.languages.at(code).let { at -> catalog.channels.filter { at in it.languages } }
            else -> catalog.channels
        }
        val order = store.order(text) ?: return channels
        // Channels that are new since then go to the end, so that no number changes.
        val place = HashMap<String, Int>(order.size * 2)
        order.forEachIndexed { at, id -> place[id] = at }
        return channels.sortedBy { place[it.id] ?: Int.MAX_VALUE }
    }

    /** Where the guide shows this list. */
    fun section(store: Store): Section = when (kind) {
        "favorites" -> Section.FAVORITES
        "recents" -> Section.RECENTS
        "country" -> if (code == store.country) Section.MY_COUNTRY else Section.COUNTRIES
        "category" -> Section.CATEGORIES
        "language" -> Section.LANGUAGES
        "hidden" -> Section.SETTINGS
        else -> Section.ALL
    }

    /** What passes everything the viewer has hidden. */
    fun visible(catalog: Catalog, store: Store): (Channel) -> Boolean {
        val hidden = store.hidden.keys.toHashSet()
        // What the viewer picked one by one isn't filtered by kind.
        if (kind == "favorites" || kind == "recents") return { it.id !in hidden }
        val groups = store.hiddenGroups.keys.toHashSet()
        val hideGeo = store.hideGeoBlocked
        // A list of a kind doesn't lose channels to other groups of that kind.
        fun flags(kind: String, of: List<Group>) =
            if (kind == this.kind) BooleanArray(of.size) else BooleanArray(of.size) { "$kind:${of[it].code}" in groups }
        val countries = flags("country", catalog.countries)
        val languages = flags("language", catalog.languages)
        val categories = flags("category", catalog.categories).foldIndexed(0) { bit, all, on -> if (on) all or (1 shl bit) else all }
        return { channel ->
            channel.id !in hidden && !(hideGeo && channel.geoBlocked) && !countries[channel.country] &&
                // Gone only when everything it belongs to is hidden.
                (channel.categories == 0 || channel.categories and categories.inv() != 0) &&
                (channel.languages.isEmpty() || channel.languages.any { !languages[it] })
        }
    }

    companion object {
        val FAVORITES = ListId("favorites")
        val RECENTS = ListId("recents")
        val HIDDEN = ListId("hidden")
        val ALL = ListId("all")
        val SEARCH = ListId("search")
        fun country(code: String) = ListId("country:$code")
        fun category(code: String) = ListId("category:$code")
        fun language(code: String) = ListId("language:$code")

        fun of(section: Section, group: Group) = when (section) {
            Section.COUNTRIES -> country(group.code)
            Section.CATEGORIES -> category(group.code)
            else -> language(group.code)
        }

        private fun List<Group>.named(code: String) = firstOrNull { it.code == code }
        private fun List<Group>.at(code: String) = indexOfFirst { it.code == code }
    }
}

/** Puts [visible] into the places its channels have within [all]; the others keep theirs. */
fun merge(all: List<String>, visible: List<String>): List<String> {
    val moved = visible.toHashSet()
    val next = visible.iterator()
    return all.map { if (it in moved && next.hasNext()) next.next() else it }
}
