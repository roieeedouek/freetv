package com.douek.freetv.data

import android.content.SharedPreferences
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

enum class PictureShape { FIT, ZOOM, STRETCH }

/** Where the store keeps things; a map in tests. */
interface Shelf {
    fun read(key: String): String?
    fun write(key: String, value: String)
}

class PreferencesShelf(private val preferences: SharedPreferences) : Shelf {
    override fun read(key: String) = preferences.getString(key, null)
    override fun write(key: String, value: String) = preferences.edit().putString(key, value).apply()
}

/** What the app remembers: settings, favorites, recents, hidden channels. Main thread only. */
class Store(private val shelf: Shelf, defaultCountry: String) {
    var country by saved("country", defaultCountry, { it }, { it })
    var resumeLast by flag("resumeLast", true)
    var skipDead by flag("skipDead", true)
    var checkChannels by flag("checkChannels", true)
    var previewOnBrowse by flag("previewOnBrowse", false)
    var evenVolume by flag("evenVolume", true)
    var hideGeoBlocked by flag("hideGeoBlocked", false)
    var maxHeight by saved("maxHeight", 0, { it.toString() }, { it.toInt() }) // 0: no limit
    var shape by saved("shape", PictureShape.FIT, { it.name }, { PictureShape.valueOf(it) })
    var hintsSeen by flag("hintsSeen", false)
    var upIsNext by flag("upIsNext", true)
    var clockOnPicture by flag("clockOnPicture", false)
    /** A language tag such as "he"; empty follows the TV. */
    var language by saved("language", "", { it }, { it })
    var theme by saved("theme", "SUNSET", { it }, { it })
    var blackBackground by flag("blackBackground", false)
    var colorfulSelection by flag("colorfulSelection", false)

    /** The channel watched last, and the list it was picked from. */
    var lastChannel by saved("lastChannel", "", { it }, { it })
    var lastList by saved("lastList", "", { it }, { it })

    /** In the viewer's order. */
    val favorites = mutableStateListOf<String>().apply { addAll(ids("favorites")) }
    /** Newest first. */
    val recents = mutableStateListOf<String>().apply { addAll(ids("recents")) }
    /** The same, for looking up. */
    val favoriteIds: Set<String> by derivedStateOf { favorites.toHashSet() }
    val hidden = mutableStateMapOf<String, Unit>().apply { ids("hidden").forEach { put(it, Unit) } }
    /** Whole countries, categories and languages, as the text of their list: "country:fr". */
    val hiddenGroups = mutableStateMapOf<String, Unit>().apply { ids("hiddenGroups").forEach { put(it, Unit) } }
    /** Entries left out of the side menu. */
    val hiddenSections = mutableStateMapOf<String, Unit>().apply { ids("hiddenSections").forEach { put(it, Unit) } }

    /** The viewer's own channel order, for each list that has one. */
    private val orders = mutableStateMapOf<String, List<String>>().apply { ids("orders").forEach { put(it, ids("order:$it")) } }

    /** True when the channel is a favorite now. */
    fun toggleFavorite(id: String): Boolean {
        val added = !favorites.remove(id)
        if (added) favorites.add(id)
        save("favorites", favorites)
        return added
    }

    /** How many of them weren't favorites yet. */
    fun addFavorites(ids: Collection<String>): Int {
        val fresh = ids.filter { it !in favoriteIds }.distinct()
        favorites.addAll(fresh)
        save("favorites", favorites)
        return fresh.size
    }

    fun removeFavorites(ids: Collection<String>): Int {
        val gone = ids.filter { it in favoriteIds }.toHashSet()
        replaceFavorites(favorites.filter { it !in gone })
        return gone.size
    }

    fun replaceFavorites(ids: List<String>) {
        favorites.clear()
        favorites.addAll(ids)
        save("favorites", favorites)
    }

    fun order(list: String): List<String>? = orders[list]

    /** Null goes back to the order by name. */
    fun setOrder(list: String, ids: List<String>?) {
        if (ids == null) orders.remove(list) else orders[list] = ids
        save("order:$list", ids.orEmpty())
        save("orders", orders.keys)
    }

    fun watched(id: String) {
        if (recents.firstOrNull() == id) return
        recents.remove(id)
        recents.add(0, id)
        while (recents.size > 60) recents.removeAt(recents.lastIndex)
        save("recents", recents)
    }

    fun clearRecents() {
        recents.clear()
        save("recents", recents)
    }

    fun hide(ids: Collection<String>) {
        ids.forEach { hidden[it] = Unit }
        save("hidden", hidden.keys)
    }

    fun show(ids: Collection<String>) {
        ids.toList().forEach { hidden.remove(it) }
        save("hidden", hidden.keys)
    }

    fun hideGroup(list: String, hide: Boolean) = toggle(hiddenGroups, "hiddenGroups", list, hide)

    fun hideSection(name: String, hide: Boolean) = toggle(hiddenSections, "hiddenSections", name, hide)

    private fun toggle(set: MutableMap<String, Unit>, key: String, item: String, on: Boolean) {
        if (on) set[item] = Unit else set.remove(item)
        save(key, set.keys)
    }

    private fun ids(key: String) = shelf.read(key).orEmpty().split(' ').filter { it.isNotEmpty() }
    private fun save(key: String, ids: Collection<String>) = shelf.write(key, ids.joinToString(" "))

    private fun flag(key: String, default: Boolean) = saved(key, default, { it.toString() }, { it.toBoolean() })

    private fun <T> saved(key: String, default: T, write: (T) -> String, read: (String) -> T) =
        object : ReadWriteProperty<Store, T> {
            private var value by mutableStateOf(shelf.read(key)?.let { runCatching { read(it) }.getOrNull() } ?: default)
            override fun getValue(thisRef: Store, property: KProperty<*>) = value
            override fun setValue(thisRef: Store, property: KProperty<*>, value: T) {
                this.value = value
                shelf.write(key, write(value))
            }
        }
}
