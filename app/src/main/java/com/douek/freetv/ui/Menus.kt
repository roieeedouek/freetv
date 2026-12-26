package com.douek.freetv.ui

import com.douek.freetv.BuildConfig
import com.douek.freetv.R
import com.douek.freetv.data.Channel
import com.douek.freetv.data.Group
import com.douek.freetv.data.PictureShape
import com.douek.freetv.data.title
import com.douek.freetv.player.Choice

/** The menus of [AppModel] and what is in them. */

private val HEIGHTS = listOf(0, 1080, 720, 480)

/** Changing more channels than this at once is asked about first. */
private const val MANY = 20

private fun AppModel.onOff(on: Boolean) = text(if (on) R.string.on else R.string.off)

private fun AppModel.switch(label: Int, on: Boolean, set: (Boolean) -> Unit) =
    MenuItem(text(label), onOff(on), adjust = { set(!on) }) { set(!on) }

private fun AppModel.confirm(question: String, yes: Int, count: Int, action: () -> Unit) {
    if (count <= MANY) return action()
    menus += Menu(question) {
        listOf(
            MenuItem(text(R.string.cancel)) { menus.removeAt(menus.lastIndex) },
            MenuItem(text(yes)) { action() },
        )
    }
}

// ---- while watching ----

internal fun AppModel.watchMenu() = Menu(text(R.string.menu_options)) {
    val channel = current
    buildList {
        if (channel != null) add(favoriteItem(channel))
        if (player.behindLive > 12) add(MenuItem(text(R.string.menu_live), text(R.string.behind, player.behindLive)) { player.goLive(); menus.clear() })
        previous?.let { add(MenuItem(text(R.string.menu_previous), it.first.title) { menus.clear(); watchPrevious() }) }
        add(MenuItem(text(R.string.menu_sleep), sleepLeft?.let { text(R.string.minutes, it) } ?: text(R.string.off)) { menus += sleepMenu() })
        val audio = player.audioTracks()
        if (audio.isNotEmpty()) add(MenuItem(text(R.string.menu_sound), audio.firstOrNull { it.selected }?.label.orEmpty()) { menus += choiceMenu(R.string.menu_sound) { player.audioTracks() } })
        val subtitles = player.subtitles()
        if (subtitles.isNotEmpty()) add(MenuItem(text(R.string.menu_subtitles), subtitles.firstOrNull { it.selected }?.label.orEmpty()) { menus += choiceMenu(R.string.menu_subtitles) { player.subtitles() } })
        add(shapeItem())
        add(heightItem())
        if (zapList.size > 1) add(MenuItem(text(R.string.menu_random)) { menus.clear(); surprise(zapList, zapId) })
        if (channel != null && channel.urls.size > 1) {
            add(
                MenuItem(text(R.string.menu_source), text(R.string.one_of, player.source + 1, channel.urls.size)) {
                    player.useSource((player.source + 1) % channel.urls.size)
                },
            )
        }
        add(MenuItem(text(R.string.menu_reload)) { menus.clear(); player.retry() })
        if (channel != null) add(hideItem(channel))
    }
}

private fun AppModel.choiceMenu(title: Int, choices: () -> List<Choice>) =
    Menu(text(title), choices().indexOfFirst { it.selected }.coerceAtLeast(0)) {
        choices().map { MenuItem(it.label, checked = it.selected) { it.choose(); menus.clear() } }
    }

private fun AppModel.sleepMenu() = Menu(text(R.string.menu_sleep)) {
    buildList {
        if (sleepAt != null) add(MenuItem(text(R.string.turn_off)) { cancelSleep(); menus.clear() })
        for (minutes in intArrayOf(15, 30, 45, 60, 90, 120)) add(MenuItem(text(R.string.minutes, minutes)) { sleepIn(minutes); menus.clear() })
    }
}

private fun AppModel.shapeItem(): MenuItem {
    fun change(by: Int) {
        store.shape = PictureShape.entries[(store.shape.ordinal + by + PictureShape.entries.size) % PictureShape.entries.size]
    }
    val label = when (store.shape) {
        PictureShape.FIT -> R.string.shape_fit
        PictureShape.ZOOM -> R.string.shape_zoom
        PictureShape.STRETCH -> R.string.shape_stretch
    }
    return MenuItem(text(R.string.set_shape), text(label), adjust = ::change) { change(1) }
}

private fun AppModel.heightItem(): MenuItem {
    fun change(by: Int) {
        val at = HEIGHTS.indexOf(store.maxHeight).coerceAtLeast(0)
        store.maxHeight = HEIGHTS[(at + by + HEIGHTS.size) % HEIGHTS.size]
        player.applySettings()
    }
    return MenuItem(text(R.string.set_quality), if (store.maxHeight == 0) text(R.string.best) else "${store.maxHeight}p", adjust = ::change) { change(1) }
}

// ---- one channel ----

private fun AppModel.favoriteItem(channel: Channel): MenuItem {
    val favorite = channel.id in store.favoriteIds
    return MenuItem(text(if (favorite) R.string.menu_unfavorite else R.string.menu_favorite)) {
        toggleFavorite(channel)
        menus.clear()
        tidy()
    }
}

private fun AppModel.hideItem(channel: Channel): MenuItem =
    if (channel.id in store.hidden) {
        MenuItem(text(R.string.menu_show)) {
            menus.clear()
            store.show(listOf(channel.id))
            tidy()
            say(text(R.string.say_shown, channel.title))
        }
    } else {
        MenuItem(text(R.string.menu_hide)) {
            menus.clear()
            store.hide(listOf(channel.id))
            tidy()
            say(text(R.string.say_hidden, channel.title))
        }
    }

internal fun AppModel.channelMenu(channel: Channel): Menu {
    val list = listedId
    return Menu(channel.title) {
        buildList {
            if (list == ListId.HIDDEN) add(hideItem(channel))
            add(favoriteItem(channel))
            if (list.movable) add(MenuItem(text(R.string.menu_move), text(R.string.one_of, listed.indexOf(channel) + 1, listed.size)) { menus.clear(); carry(listOf(channel)) })
            add(MenuItem(text(R.string.menu_select)) { menus.clear(); startSelecting(channel) })
            add(MenuItem(text(R.string.menu_list), "${listed.size}") { menus += listMenu(list, title(list)) { listed } })
            add(MenuItem(text(R.string.menu_preview)) { menus.clear(); preview(channel) })
            val country = catalog.country(channel)
            if (list != ListId.country(country.code)) {
                add(MenuItem(text(R.string.menu_more_from, names.country(country))) {
                    menus.clear()
                    openGuideOn(ListId.country(country.code), channel)
                })
            }
            if (list != ListId.HIDDEN) add(hideItem(channel))
        }
    }
}

// ---- several channels ----

private fun AppModel.addFavorites(channels: List<Channel>, done: () -> Unit = {}) {
    val fresh = channels.count { it.id !in store.favoriteIds }
    confirm(text(R.string.ask_favorite, fresh), R.string.menu_favorite, fresh) {
        menus.clear()
        store.addFavorites(channels.map { it.id })
        done()
        say(text(R.string.say_favorites, fresh))
    }
}

private fun AppModel.removeFavorites(channels: List<Channel>, done: () -> Unit = {}) {
    val count = channels.count { it.id in store.favoriteIds }
    confirm(text(R.string.ask_unfavorite, count), R.string.menu_unfavorite, count) {
        menus.clear()
        store.removeFavorites(channels.map { it.id })
        done()
        tidy()
        say(text(R.string.say_unfavorites, count))
    }
}

internal fun AppModel.pickedMenu() = Menu(text(R.string.selected, picked.size)) {
    val chosen = listed.filter { it.id in picked }
    buildList {
        if (chosen.isNotEmpty()) {
            if (chosen.any { it.id !in store.favoriteIds }) add(MenuItem(text(R.string.menu_favorite)) { addFavorites(chosen, ::stopSelecting) })
            if (chosen.any { it.id in store.favoriteIds }) add(MenuItem(text(R.string.menu_unfavorite)) { removeFavorites(chosen, ::stopSelecting) })
            if (listedId.movable && chosen.size < listed.size) add(MenuItem(text(R.string.menu_move)) { menus.clear(); carry(chosen) })
            if (listedId == ListId.HIDDEN) {
                add(MenuItem(text(R.string.menu_show)) {
                    menus.clear()
                    store.show(chosen.map { it.id })
                    stopSelecting()
                    tidy()
                    say(text(R.string.say_shown_many, chosen.size))
                })
            } else {
                add(MenuItem(text(R.string.menu_hide)) {
                    confirm(text(R.string.ask_hide, chosen.size), R.string.menu_hide, chosen.size) {
                        menus.clear()
                        store.hide(chosen.map { it.id })
                        stopSelecting()
                        tidy()
                        say(text(R.string.say_hidden_many, chosen.size))
                    }
                })
            }
        }
        if (chosen.size < listed.size) add(MenuItem(text(R.string.select_all), "${listed.size}") { listed.forEach { picked[it.id] = Unit }; menus.clear() })
        if (chosen.isNotEmpty()) add(MenuItem(text(R.string.select_none)) { picked.clear(); menus.clear() })
        add(MenuItem(text(R.string.select_done)) { menus.clear(); stopSelecting() })
    }
}

// ---- a whole list ----

private fun AppModel.title(list: ListId) = list.title(catalog, words, names)

internal fun AppModel.groupMenu(section: Section, group: Group): Menu {
    val list = ListId.of(section, group)
    // Worked out once: the menu is asked for its items on every key.
    val channels = list.channels(catalog, store)
    return listMenu(list, title(list)) { channels }
}

private fun AppModel.listMenu(list: ListId, title: String, channels: () -> List<Channel>) = Menu(title) {
    val all = channels()
    val favorites = all.count { it.id in store.favoriteIds }
    buildList {
        if (favorites < all.size) add(MenuItem(text(R.string.list_favorite), "${all.size - favorites}") { addFavorites(all) })
        if (favorites > 0) add(MenuItem(text(R.string.list_unfavorite), "$favorites") { removeFavorites(all) })
        if (list == ListId.FAVORITES && all.size > 1) {
            add(MenuItem(text(R.string.sort_name)) { sortFavorites(compareBy { it.key }) })
            add(MenuItem(text(R.string.sort_country)) {
                val place = groups(Section.COUNTRIES, all = true).withIndex().associate { (at, group) -> group.code to at }
                sortFavorites(compareBy({ place[catalog.country(it).code] ?: Int.MAX_VALUE }, { it.key }))
            })
        }
        if (list != ListId.FAVORITES && store.order(list.text) != null) {
            add(MenuItem(text(R.string.sort_reset)) {
                menus.clear()
                store.setOrder(list.text, null)
                reordered(list)
                say(text(R.string.say_sorted))
            })
        }
        if (all.size > 1 && list != ListId.HIDDEN) add(MenuItem(text(R.string.menu_random)) { menus.clear(); surprise(all, list) })
        if (list.kind == "country" && list.code != store.country) add(MenuItem(text(R.string.list_my_country)) { menus.clear(); chooseCountry(list.code) })
        if (list.kind in GROUP_KINDS && list.text !in store.hiddenGroups) {
            add(MenuItem(text(R.string.list_hide)) {
                menus.clear()
                store.hideGroup(list.text, true)
                if (listedId == list) closeList()
                tidy()
                say(text(R.string.say_hidden, title))
            })
        }
        if (list == ListId.HIDDEN) {
            add(MenuItem(text(R.string.show_all), "${all.size}") {
                menus.clear()
                store.show(store.hidden.keys)
                tidy()
                say(text(R.string.say_all_shown))
            })
        }
    }
}

private val GROUP_KINDS = setOf("country", "category", "language")

private fun AppModel.sortFavorites(by: Comparator<Channel>) {
    menus.clear()
    val order = ListId.FAVORITES.everything(catalog, store).sortedWith(by).map { it.id }
    store.replaceFavorites(merge(store.favorites, order))
    reordered(ListId.FAVORITES)
    say(text(R.string.say_sorted))
}

// ---- settings ----

internal fun AppModel.settingsItems() = buildList {
    add(MenuItem(text(R.string.set_language), LANGUAGES.firstOrNull { it.first == store.language }?.second ?: text(R.string.like_tv)) { menus += languageMenu() })
    add(MenuItem(text(R.string.set_colors), text(theme(store.theme).label), swatch = theme(store.theme).accent) { menus += colorMenu() })
    val country = catalog.countries.firstOrNull { it.code == store.country }
    add(MenuItem(text(R.string.set_country), country?.let { names.withFlag(it) } ?: "–") { menus += countryMenu() })
    val sections = Section.entries.filter { it.optional }
    add(MenuItem(text(R.string.set_side_menu), text(R.string.one_of, sections.count { it in this@settingsItems.sections }, sections.size)) { menus += sectionMenu() })
    add(MenuItem(text(R.string.set_hidden), if (store.hidden.isEmpty()) text(R.string.none) else "${store.hidden.size}") {
        if (ListId.HIDDEN.channels(catalog, store).isEmpty()) say(text(R.string.say_none_hidden)) else openList(ListId.HIDDEN)
    })
    add(MenuItem(text(R.string.set_hidden_lists), if (store.hiddenGroups.isEmpty()) text(R.string.none) else "${store.hiddenGroups.size}") {
        if (store.hiddenGroups.isEmpty()) say(text(R.string.say_no_lists_hidden)) else menus += hiddenListsMenu()
    })
    add(switch(R.string.set_hide_locked, store.hideGeoBlocked) { store.hideGeoBlocked = it })
    add(switch(R.string.set_resume, store.resumeLast) { store.resumeLast = it })
    add(switch(R.string.set_skip, store.skipDead) { store.skipDead = it })
    add(switch(R.string.set_check, store.checkChannels) { store.checkChannels = it })
    add(switch(R.string.set_preview, store.previewOnBrowse) { store.previewOnBrowse = it })
    val next = store.upIsNext
    add(MenuItem(text(R.string.set_up), text(if (next) R.string.next_channel else R.string.menu_previous), adjust = { store.upIsNext = !next }) { store.upIsNext = !next })
    add(switch(R.string.set_volume, store.evenVolume) { store.evenVolume = it; player.applySettings() })
    add(heightItem())
    add(shapeItem())
    add(switch(R.string.set_clock, store.clockOnPicture) { store.clockOnPicture = it })
    add(MenuItem(text(R.string.set_clear_recent), "${store.recents.size}") { store.clearRecents(); say(text(R.string.say_recent_cleared)) })
    add(MenuItem(text(R.string.set_update), "${catalog.channels.size} · ${age()}") { updateCatalog() })
    add(MenuItem(text(R.string.set_version), BuildConfig.VERSION_NAME) { say("FreeTV ${BuildConfig.VERSION_NAME}") })
}

private fun AppModel.age(): String = when (val hours = catalogAge) {
    in Long.MIN_VALUE..0 -> text(R.string.age_now)
    in 1..47 -> text(R.string.age_hours, hours)
    else -> text(R.string.age_days, hours / 24)
}

fun theme(name: String): Theme = Theme.entries.firstOrNull { it.name == name } ?: Theme.SUNSET

private fun AppModel.colorMenu() = Menu(text(R.string.set_colors), theme(store.theme).ordinal) {
    Theme.entries.map { theme ->
        MenuItem(text(theme.label), checked = theme(store.theme) == theme, swatch = theme.accent) { store.theme = theme.name }
    } + listOf(
        switch(R.string.set_black, store.blackBackground) { store.blackBackground = it },
        switch(R.string.set_colorful, store.colorfulSelection) { store.colorfulSelection = it },
    )
}

private fun AppModel.languageMenu(): Menu {
    val tags = listOf("") + LANGUAGES.map { it.first }
    return Menu(text(R.string.set_language), tags.indexOf(store.language).coerceAtLeast(0)) {
        tags.map { tag ->
            MenuItem(LANGUAGES.firstOrNull { it.first == tag }?.second ?: text(R.string.like_tv), checked = tag == store.language) {
                store.language = tag
                menus.clear()
            }
        }
    }
}

private fun AppModel.sectionMenu() = Menu(text(R.string.set_side_menu)) {
    Section.entries.filter { it.optional }.map { section ->
        switch(section.label, section in sections) { store.hideSection(section.name, !it) }
    }
}

private fun AppModel.hiddenListsMenu(): Menu {
    val lists = store.hiddenGroups.keys.map { ListId(it) }.map { it to title(it) }.sortedBy { it.second }
    return Menu(text(R.string.set_hidden_lists)) {
        lists.map { (list, title) ->
            switchShown(title, list.text !in store.hiddenGroups) { store.hideGroup(list.text, !it) }
        }
    }
}

private fun AppModel.switchShown(label: String, shown: Boolean, set: (Boolean) -> Unit) =
    MenuItem(label, text(if (shown) R.string.shown else R.string.hidden), adjust = { set(!shown) }) { set(!shown) }

private fun AppModel.countryMenu(): Menu {
    val countries = groups(Section.COUNTRIES, all = true)
    return Menu(text(R.string.set_country), countries.indexOfFirst { it.code == store.country }.coerceAtLeast(0)) {
        countries.map { country ->
            MenuItem(names.withFlag(country), checked = country.code == store.country) {
                menus.clear()
                chooseCountry(country.code)
            }
        }
    }
}

private fun AppModel.chooseCountry(code: String) {
    store.country = code
    catalog.countries.firstOrNull { it.code == code }?.let { say(text(R.string.say_country, names.country(it))) }
}
