package com.douek.freetv.ui

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.douek.freetv.R
import com.douek.freetv.data.Catalog
import com.douek.freetv.data.Channel
import com.douek.freetv.data.Group
import com.douek.freetv.data.Health
import com.douek.freetv.data.HealthChecker
import com.douek.freetv.data.Store
import com.douek.freetv.data.title
import com.douek.freetv.player.Phase
import com.douek.freetv.player.TvPlayer
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.IdentityHashMap

enum class Key {
    UP, DOWN, LEFT, RIGHT, OK, HOLD_OK, BACK, MENU, GUIDE, INFO, SEARCH,
    CHANNEL_UP, CHANNEL_DOWN, LAST, FAVORITE, PLAY_PAUSE, STOP, REWIND, FORWARD, DELETE,
}

enum class Pane { NAV, LIST }

/** What fills the middle of the guide. */
sealed interface Content {
    class Channels(val list: ListId, val channels: List<Channel>) : Content
    class Groups(val section: Section, val groups: List<Group>) : Content
    data object Search : Content
    data object Settings : Content
}

/** Channels in hand, on the way to a new place in their list. */
class Carrying(val list: ListId, val block: List<Channel>, val rest: List<Channel>, val at: Int) {
    val channels = rest.take(at) + block + rest.drop(at)
    private val ids = block.mapTo(HashSet()) { it.id }
    operator fun contains(channel: Channel) = channel.id in ids
    fun to(row: Int) = Carrying(list, block, rest, row.coerceIn(0, rest.size))
}

/** Things only the activity can do. */
interface Shell {
    fun exit()
    fun listen()
    val canListen: Boolean
    fun refreshCatalog()
}

/**
 * Everything on screen that isn't the video, and what each button does to it.
 * There is one place that handles keys, instead of a focus system.
 */
class AppModel(
    catalog: Catalog,
    val store: Store,
    val player: TvPlayer,
    val health: HealthChecker,
    private val shell: Shell,
    private val scope: CoroutineScope,
    /** The interface's texts for a [Store.language]. */
    wordsFor: (String) -> Words,
    private val worker: CoroutineDispatcher = Dispatchers.Default,
    private val now: () -> Long = System::currentTimeMillis,
) {
    var catalog by mutableStateOf(catalog)
        private set

    val words: Words by derivedStateOf { wordsFor(store.language) }
    val names: Names by derivedStateOf { Names(words) }
    internal fun text(id: Int, vararg args: Any) = words.text(id, *args)

    // ---- what is showing ----

    var watching by mutableStateOf(false)
        private set
    var banner by mutableStateOf(false)
        private set
    /** The channel list over the picture. */
    var sideList by mutableStateOf(false)
        private set
    var sideCursor by mutableIntStateOf(0)
        private set
    val menus = mutableStateListOf<Menu>()
    var toast by mutableStateOf("")
        private set
    var typed by mutableStateOf("")
        private set
    /** Says how to use the remote, the first time only. */
    var hints by mutableStateOf(false)
        private set

    // ---- the guide ----

    var section by mutableStateOf(Section.MY_COUNTRY)
        private set
    /** Follows [section] once the viewer stops moving, so lists aren't built in passing. */
    private var shownSection by mutableStateOf(section)
    var pane by mutableStateOf(Pane.LIST)
        private set
    private var opened by mutableStateOf<ListId?>(null)
    /** The entries of the side menu. */
    val sections: List<Section> by derivedStateOf { Section.entries.filter { !it.optional || it.name !in store.hiddenSections } }
    private val cursors = HashMap<String, Int>()
    private var cursorState by mutableIntStateOf(0)

    var query by mutableStateOf("")
        private set
    var results by mutableStateOf<List<Channel>>(emptyList())
        private set
    var onKeyboard by mutableStateOf(true)
        private set
    private val keyboards by derivedStateOf { Keyboard.forLanguage(words.locale.language) }
    private var script by mutableIntStateOf(0)
    val keyboard: Keyboard get() = keyboards[script % keyboards.size]
    /** What the key that changes the script says. */
    val otherScript: String get() = keyboards[(script + 1) % keyboards.size].label
    var keyRow by mutableIntStateOf(0)
        private set
    /** The cell of the row that the selection is on; wide keys have several. */
    var keyCell by mutableIntStateOf(0)
        private set

    val settings = Menu("") { settingsItems() }

    // ---- changing lists ----

    /** While picking several channels. */
    var selecting by mutableStateOf(false)
        private set
    val picked = mutableStateMapOf<String, Unit>()
    var carrying by mutableStateOf<Carrying?>(null)
        private set

    val content: Content by derivedStateOf {
        val list = opened
        when {
            shownSection == Section.SEARCH -> Content.Search
            list != null -> channelsContent(list)
            shownSection == Section.SETTINGS -> Content.Settings
            else -> when (shownSection) {
                Section.FAVORITES -> channelsContent(ListId.FAVORITES)
                Section.RECENTS -> channelsContent(ListId.RECENTS)
                Section.MY_COUNTRY -> channelsContent(ListId.country(store.country))
                Section.COUNTRIES -> Content.Groups(Section.COUNTRIES, groups(Section.COUNTRIES))
                Section.CATEGORIES -> Content.Groups(Section.CATEGORIES, groups(Section.CATEGORIES))
                Section.LANGUAGES -> Content.Groups(Section.LANGUAGES, groups(Section.LANGUAGES))
                else -> channelsContent(ListId.ALL)
            }
        }
    }

    private fun channelsContent(list: ListId) =
        Content.Channels(list, carrying?.takeIf { it.list == list }?.channels ?: list.channels(catalog, store))

    fun nameOf(section: Section, group: Group) = when (section) {
        Section.COUNTRIES -> names.country(group)
        Section.CATEGORIES -> names.category(group)
        else -> names.language(group)
    }

    internal fun groups(section: Section, all: Boolean = false): List<Group> {
        val groups = when (section) {
            Section.COUNTRIES -> catalog.countries
            Section.CATEGORIES -> catalog.categories
            else -> catalog.languages
        }
        return names.sorted(groups.filter { it.count > 0 && (all || ListId.of(section, it).text !in store.hiddenGroups) }) { nameOf(section, it) }
    }

    private val translations by derivedStateOf {
        IdentityHashMap<Group, String>().apply {
            this@AppModel.catalog.countries.forEach { put(it, names.country(it)) }
            this@AppModel.catalog.categories.forEach { put(it, names.category(it)) }
            this@AppModel.catalog.languages.forEach { put(it, names.language(it)) }
        }
    }

    /** The selected row of the middle list. */
    val cursor: Int get() = cursorState.coerceIn(0, (size(content) - 1).coerceAtLeast(0))

    private fun size(content: Content) = when (content) {
        is Content.Channels -> content.channels.size
        is Content.Groups -> content.groups.size
        Content.Search -> results.size
        Content.Settings -> settings.items().size
    }

    private fun cursorKey(content: Content) = when (content) {
        is Content.Channels -> content.list.text
        is Content.Groups -> content.section.name
        else -> ""
    }

    /** The channel the guide's selection is on. */
    val selected: Channel? get() = when (val content = content) {
        is Content.Channels -> content.channels.getOrNull(cursor)
        Content.Search -> if (onKeyboard) null else results.getOrNull(cursor)
        else -> null
    }

    /** The channels of the list on screen, and which list that is. */
    internal val listed: List<Channel> get() = when (val content = content) {
        is Content.Channels -> content.channels
        Content.Search -> results
        else -> emptyList()
    }
    internal val listedId: ListId get() = (content as? Content.Channels)?.list ?: ListId.SEARCH

    // ---- what is being watched ----

    /** The channels that up and down step through, as they were when one was picked. */
    var zapList by mutableStateOf<List<Channel>>(emptyList())
        private set
    var zapId by mutableStateOf(ListId.ALL)
        private set
    /** Where fast channel changes have got to, before the player follows. */
    private var target by mutableStateOf<Channel?>(null)
    /** The channel to show as current. */
    val current: Channel? get() = target ?: player.channel
    internal var previous: Triple<Channel, List<Channel>, ListId>? = null
        private set
    private var direction = 0 // of the last channel change; 0 when picked by hand
    private var skips = 0

    var sleepAt by mutableStateOf<Long?>(null)
        private set

    private var tuneJob: Job? = null
    private var bannerJob: Job? = null
    private var toastJob: Job? = null
    private var typeJob: Job? = null
    private var sectionJob: Job? = null
    private var searchJob: Job? = null
    private var sleepJob: Job? = null
    private var watchedJob: Job? = null
    private var previewJob: Job? = null
    private var sideJob: Job? = null
    private var exitArmed = false

    /** Opens on the last channel, or on the guide. */
    fun start() {
        val last = catalog.byId[store.lastChannel]
        if (store.resumeLast && last != null) {
            zapId = ListId(store.lastList.ifEmpty { ListId.country(store.country).text })
            zapList = zapId.channels(catalog, store).ifEmpty { listOf(last) }
            begin(last)
            watching = true
            showBanner()
            openGuideOn(zapId, last)
        } else {
            // A country without channels would be an empty first screen.
            val none = catalog.countries.none { it.code == store.country && it.count > 0 }
            if (none || Section.MY_COUNTRY !in sections) show(sections.firstOrNull { it != Section.SEARCH && it != Section.MY_COUNTRY && it != Section.RECENTS } ?: Section.SEARCH)
            if (size(content) == 0 && content != Content.Search) pane = Pane.NAV
        }
    }

    fun replaceCatalog(fresh: Catalog) {
        carrying = null
        val keep = selected?.id
        catalog = fresh
        zapList = zapList.mapNotNull { fresh.byId[it.id] }
        (content as? Content.Channels)?.channels?.indexOfFirst { it.id == keep }?.takeIf { it >= 0 }?.let { cursorState = it }
        if (query.isNotEmpty()) search()
    }

    // ---- keys ----

    /** [held] repeats of a key that is kept down. */
    fun press(button: Key, held: Boolean = false) {
        // Everything is mirrored for languages written from the right.
        val key = if (!words.rtl) button else when (button) {
            Key.LEFT -> Key.RIGHT
            Key.RIGHT -> Key.LEFT
            else -> button
        }
        if (sleepWarning) cancelSleep()
        if (hints) {
            hints = false
            store.hintsSeen = true
            if (key == Key.OK || key == Key.BACK) return
        }
        if (key != Key.BACK) exitArmed = false
        if (menus.isNotEmpty()) return pressMenu(menus.last(), key, inPanel = true)
        if (carrying != null) return pressCarrying(key)
        when {
            key == Key.LAST -> watchPrevious()
            key == Key.SEARCH -> openSearch()
            key == Key.STOP && player.channel != null -> { openGuide(); player.stop() }
            key == Key.REWIND && watching -> skipTime(-15)
            key == Key.FORWARD && watching -> skipTime(15)
            watching && sideList -> pressSideList(key, held)
            watching -> pressWatching(key, held)
            pane == Pane.NAV -> pressNav(key, held)
            else -> pressList(key, held)
        }
    }

    private fun pressWatching(key: Key, held: Boolean) {
        when (key) {
            Key.CHANNEL_UP -> zap(1)
            Key.CHANNEL_DOWN -> zap(-1)
            Key.UP -> zap(if (store.upIsNext) 1 else -1)
            Key.DOWN -> zap(if (store.upIsNext) -1 else 1)
            Key.LEFT -> if (!held) openSideList()
            Key.RIGHT, Key.MENU -> if (!held) menus += watchMenu()
            Key.OK -> when {
                typed.isNotEmpty() -> commitTyped()
                player.phase == Phase.FAILED -> player.retry()
                player.phase == Phase.PAUSED -> player.togglePause()
                banner -> banner = false
                else -> showBanner()
            }
            Key.INFO -> if (banner) banner = false else showBanner()
            Key.HOLD_OK, Key.FAVORITE -> current?.let { toggleFavorite(it) }
            Key.PLAY_PAUSE -> { player.togglePause(); showBanner() }
            Key.BACK, Key.GUIDE -> when {
                typed.isNotEmpty() -> typed = ""
                banner && key == Key.BACK && player.phase == Phase.PLAYING -> banner = false
                else -> openGuide()
            }
            else -> {}
        }
    }

    private fun pressSideList(key: Key, held: Boolean) {
        keepSideList()
        when (key) {
            Key.UP -> sideCursor = step(sideCursor, -1, zapList.size, held)
            Key.DOWN -> sideCursor = step(sideCursor, 1, zapList.size, held)
            Key.CHANNEL_UP -> sideCursor = page(sideCursor, -1, zapList.size)
            Key.CHANNEL_DOWN -> sideCursor = page(sideCursor, 1, zapList.size)
            Key.OK -> { sideList = false; zapList.getOrNull(sideCursor)?.let { pick(it, zapList, zapId) } }
            Key.HOLD_OK, Key.FAVORITE -> zapList.getOrNull(sideCursor)?.let { toggleFavorite(it) }
            Key.LEFT, Key.GUIDE -> if (!held) openGuide()
            Key.RIGHT, Key.BACK -> sideList = false
            else -> {}
        }
    }

    private fun pressNav(key: Key, held: Boolean) {
        when (key) {
            Key.UP -> moveSection(-1, held)
            Key.DOWN -> moveSection(1, held)
            Key.RIGHT, Key.OK -> if (!held) {
                settleSection()
                if (size(content) > 0 || content == Content.Search) pane = Pane.LIST
            }
            Key.GUIDE -> resumeWatching()
            Key.PLAY_PAUSE -> if (player.channel != null) player.togglePause()
            Key.BACK -> if (exitArmed) shell.exit() else {
                exitArmed = true
                say(text(R.string.say_leave))
            }
            else -> {}
        }
    }

    private fun pressList(key: Key, held: Boolean) {
        val content = content
        if (content == Content.Search && onKeyboard) return pressKeyboard(key, held)
        if (content == Content.Settings) {
            if (key == Key.BACK || key == Key.LEFT && settings.items().getOrNull(settings.cursor)?.adjust == null) {
                pane = Pane.NAV
            } else {
                pressMenu(settings, key, inPanel = false)
            }
            return
        }
        val size = size(content)
        when (key) {
            Key.UP -> if (content == Content.Search && cursor == 0) { if (!held) onKeyboard = true } else moveTo(step(cursor, -1, size, held))
            Key.DOWN -> moveTo(step(cursor, 1, size, held))
            Key.CHANNEL_UP -> moveTo(page(cursor, -1, size))
            Key.CHANNEL_DOWN -> moveTo(page(cursor, 1, size))
            Key.REWIND -> moveTo(letter(-1))
            Key.FORWARD -> moveTo(letter(1))
            Key.OK -> if (selecting) selected?.let { togglePick(it) } else open(content)
            Key.RIGHT -> if (!held) when {
                selecting -> menus += pickedMenu()
                content is Content.Groups -> open(content)
                else -> resumeWatching()
            }
            Key.GUIDE -> resumeWatching()
            Key.HOLD_OK, Key.MENU -> when {
                selecting -> menus += pickedMenu()
                content is Content.Groups -> content.groups.getOrNull(cursor)?.let { menus += groupMenu(content.section, it) }
                else -> selected?.let { menus += channelMenu(it) }
            }
            Key.FAVORITE -> selected?.let { toggleFavorite(it) }
            Key.PLAY_PAUSE, Key.INFO -> selected?.let { preview(it) }
            Key.LEFT, Key.BACK -> if (!held) back(content)
            else -> {}
        }
    }

    private fun open(content: Content) {
        when (content) {
            is Content.Groups -> content.groups.getOrNull(cursor)?.let { openList(ListId.of(content.section, it)) }
            is Content.Channels -> selected?.let { if (content.list == ListId.HIDDEN) menus += channelMenu(it) else pick(it, content.channels, content.list) }
            Content.Search -> selected?.let { pick(it, results, ListId.SEARCH) }
            Content.Settings -> {}
        }
    }

    private fun back(content: Content) {
        if (selecting) {
            stopSelecting()
        } else if (content == Content.Search) {
            pane = Pane.NAV
        } else if (opened != null) {
            val was = content
            opened = null
            restoreCursor()
            // Come back to the group just left even if the guide was opened straight inside it.
            if (was is Content.Channels) {
                val code = was.list.code
                val at = (this.content as? Content.Groups)?.groups?.indexOfFirst { it.code == code } ?: -1
                if (at >= 0) moveTo(at)
            }
        } else {
            pane = Pane.NAV
        }
    }

    private fun pressMenu(menu: Menu, key: Key, inPanel: Boolean) {
        val items = menu.items()
        val item = items.getOrNull(menu.cursor.coerceAtMost(items.lastIndex))
        when (key) {
            Key.UP -> menu.cursor = step(menu.cursor, -1, items.size, false)
            Key.DOWN -> menu.cursor = step(menu.cursor, 1, items.size, false)
            Key.CHANNEL_UP -> menu.cursor = page(menu.cursor, -1, items.size)
            Key.CHANNEL_DOWN -> menu.cursor = page(menu.cursor, 1, items.size)
            Key.OK -> item?.action?.invoke()
            Key.LEFT -> if (item?.adjust != null) item.adjust.invoke(-1) else if (inPanel) menus.removeAt(menus.lastIndex)
            Key.RIGHT -> if (item?.adjust != null) item.adjust.invoke(1)
            Key.BACK -> if (inPanel) menus.removeAt(menus.lastIndex)
            Key.MENU, Key.GUIDE -> if (inPanel) menus.clear()
            else -> {}
        }
    }

    private fun step(from: Int, by: Int, size: Int, held: Boolean): Int = when {
        size == 0 -> 0
        from + by in 0 until size -> from + by
        held -> from // a held key stops at the ends; pressing again goes around
        else -> if (by > 0) 0 else size - 1
    }

    private fun page(from: Int, by: Int, size: Int) = (from + by * PAGE).coerceIn(0, (size - 1).coerceAtLeast(0))

    /** The first row of the previous or next initial letter. */
    private fun letter(by: Int): Int {
        val names = when (val content = content) {
            is Content.Channels -> content.channels.map { it.key }
            is Content.Groups -> content.groups.map { nameOf(content.section, it).lowercase() }
            else -> return cursor
        }
        if (names.isEmpty()) return 0
        fun initial(at: Int) = names[at].firstOrNull()?.takeIf { it.isLetter() } ?: '#'
        var at = cursor
        if (by > 0) {
            while (at < names.lastIndex && initial(at) == initial(cursor)) at++
            return at
        }
        if (at > 0) at--
        while (at > 0 && initial(at - 1) == initial(at)) at--
        return at
    }

    private fun moveTo(row: Int) {
        cursorState = row
        cursors[cursorKey(content)] = row
        previewJob?.cancel()
        if (store.previewOnBrowse) {
            val channel = selected ?: return
            previewJob = scope.launch {
                delay(900)
                preview(channel)
            }
        }
    }

    // ---- moving around the guide ----

    private fun moveSection(by: Int, held: Boolean) {
        val at = sections.indexOf(section) // -1 when the guide is on a list whose entry is hidden
        section = sections[if (at < 0) 0 else step(at, by, sections.size, held)]
        sectionJob?.cancel()
        sectionJob = scope.launch {
            delay(120)
            settleSection()
        }
    }

    private fun settleSection() {
        sectionJob?.cancel()
        if (shownSection != section) show(section)
    }

    private fun show(section: Section, list: ListId? = null) {
        sectionJob?.cancel()
        this.section = section
        shownSection = section
        opened = list
        stopSelecting()
        if (section == Section.SEARCH) onKeyboard = true
        restoreCursor()
    }

    internal fun openList(list: ListId) {
        opened = list
        stopSelecting()
        restoreCursor()
    }

    /** From a list opened out of another one back to that. */
    internal fun closeList() {
        opened = null
        restoreCursor()
    }

    private fun restoreCursor() {
        val content = content
        cursorState = cursors[cursorKey(content)]
            ?: (content as? Content.Channels)?.channels?.indexOfFirst { it.id == player.channel?.id }?.takeIf { it >= 0 }
            ?: 0
    }

    /** Points the guide at a channel within its list. */
    internal fun openGuideOn(list: ListId, channel: Channel?) {
        if (list == ListId.SEARCH) {
            show(Section.SEARCH)
            onKeyboard = false
            cursorState = results.indexOfFirst { it.id == channel?.id }.coerceAtLeast(0)
        } else {
            val section = list.section(store)
            val inside = section in setOf(Section.COUNTRIES, Section.CATEGORIES, Section.LANGUAGES, Section.SETTINGS)
            show(section, if (inside) list else null)
            val at = (content as? Content.Channels)?.channels?.indexOfFirst { it.id == channel?.id } ?: -1
            if (at >= 0) moveTo(at)
        }
        pane = Pane.LIST
        previewJob?.cancel()
    }

    fun openGuide() {
        settleTarget()
        watching = false
        sideList = false
        banner = false
        typed = ""
        openGuideOn(zapId, player.channel)
        if (size(content) == 0) pane = Pane.NAV
    }

    private fun openSearch() {
        settleTarget()
        watching = false
        sideList = false
        banner = false
        show(Section.SEARCH)
        pane = Pane.LIST
    }

    private fun resumeWatching() {
        if (player.channel == null) return
        previewJob?.cancel()
        watching = true
        showBanner()
    }

    // ---- choosing channels ----

    /** Watch this one, picked by hand from a list. */
    fun pick(channel: Channel, from: List<Channel>, list: ListId) {
        previewJob?.cancel()
        direction = 0
        skips = 0
        val already = player.channel?.id == channel.id && player.phase != Phase.FAILED
        if (!already) rememberPrevious(channel)
        zapList = from
        zapId = list
        tuneJob?.cancel()
        target = null
        if (!already) begin(channel)
        watching = true
        sideList = false
        showBanner()
        if (!store.hintsSeen) hints = true
    }

    private fun begin(channel: Channel) {
        target = null
        watchedJob?.cancel()
        player.tune(channel)
    }

    /** Plays in the guide's corner without leaving the guide. */
    internal fun preview(channel: Channel) {
        if (player.channel?.id == channel.id && player.phase != Phase.FAILED) return
        rememberPrevious(channel)
        when (val content = content) {
            is Content.Channels -> { zapList = content.channels; zapId = content.list }
            Content.Search -> { zapList = results; zapId = ListId.SEARCH }
            else -> {}
        }
        direction = 0
        begin(channel)
    }

    private fun rememberPrevious(next: Channel) {
        val playing = player.channel ?: return
        if (playing.id != next.id && player.phase != Phase.FAILED) previous = Triple(playing, zapList, zapId)
    }

    internal fun watchPrevious() {
        val (channel, list, id) = previous ?: return say(text(R.string.say_no_previous))
        pick(channel, list, id)
    }

    private fun zap(by: Int) {
        skips = 0
        step(by)
    }

    private fun step(by: Int) {
        val size = zapList.size
        if (size == 0) return
        val from = zapList.indexOfFirst { it.id == current?.id }
        var at = from
        for (tries in 0 until size) {
            at = if (from < 0 && tries == 0) 0 else (at + by + size) % size
            if (!store.skipDead || health.of(zapList[at].id).let { it == null || it == Health.OK }) break
        }
        val channel = zapList[at]
        if (channel.id == current?.id) return
        if (target == null) rememberPrevious(channel)
        direction = by
        target = channel
        showBanner()
        tuneJob?.cancel()
        tuneJob = scope.launch {
            delay(280) // so that running through channels doesn't open each one
            begin(channel)
        }
    }

    /** Any channel of the list being watched that isn't known to be dead. */
    internal fun surprise(from: List<Channel>, list: ListId) {
        val channel = from.filter { it.id != current?.id && health.of(it.id).let { known -> known == null || known == Health.OK } }.randomOrNull() ?: return
        pick(channel, from, list)
        direction = 1 // so that one that doesn't play is left by itself
    }

    private fun settleTarget() {
        tuneJob?.cancel()
        target?.let { begin(it) }
    }

    /** The player shows a picture. */
    fun onFirstPicture(channel: Channel) {
        skips = 0
        store.lastChannel = channel.id
        store.lastList = if (zapId == ListId.SEARCH) "" else zapId.text
        showBanner()
        watchedJob?.cancel()
        watchedJob = scope.launch {
            delay(8_000)
            if (player.channel?.id == channel.id) store.watched(channel.id)
        }
        if (store.checkChannels) warmNeighbors(channel)
    }

    /** Opens connections to the channels one press away, and learns whether they work. */
    private fun warmNeighbors(channel: Channel) {
        val at = zapList.indexOfFirst { it.id == channel.id }
        if (at < 0 || zapList.size < 2) return
        for (by in intArrayOf(1, -1)) health.check(zapList[(at + by + zapList.size) % zapList.size])
    }

    fun onFailed(channel: Channel) {
        if (!watching) return
        banner = true
        bannerJob?.cancel()
        if (!store.skipDead || direction == 0 || skips >= 8 || menus.isNotEmpty() || sideList) return
        val by = direction
        tuneJob = scope.launch {
            delay(2_000)
            if (player.channel?.id == channel.id && player.phase == Phase.FAILED) {
                skips++
                step(by)
            }
        }
    }

    /** True when the failed channel will be left by itself. */
    val skipping: Boolean get() = store.skipDead && direction != 0 && skips < 8

    fun toggleFavorite(channel: Channel) {
        say(text(if (store.toggleFavorite(channel.id)) R.string.say_favorite else R.string.say_unfavorite, channel.title))
    }

    // ---- picking several ----

    internal fun startSelecting(first: Channel?) {
        picked.clear()
        first?.let { picked[it.id] = Unit }
        selecting = true
    }

    internal fun stopSelecting() {
        selecting = false
        picked.clear()
    }

    private fun togglePick(channel: Channel) {
        if (picked.remove(channel.id) == null) picked[channel.id] = Unit
    }

    // ---- moving channels within a list ----

    /** Picks [block] up; up, down and numbers choose where it goes. */
    internal fun carry(block: List<Channel>) {
        val (list, channels) = listedId to listed
        val ids = block.mapTo(HashSet()) { it.id }
        val first = channels.indexOfFirst { it.id in ids }
        if (first < 0 || !list.movable) return
        stopSelecting()
        carryTo(Carrying(list, block, channels.filter { it.id !in ids }, 0), first)
    }

    private fun carryTo(what: Carrying, row: Int) {
        carrying = what.to(row).also { cursorState = it.at }
    }

    private fun pressCarrying(key: Key) {
        val now = carrying ?: return
        when (key) {
            Key.UP -> carryTo(now, now.at - 1)
            Key.DOWN -> carryTo(now, now.at + 1)
            Key.CHANNEL_UP -> carryTo(now, now.at - PAGE)
            Key.CHANNEL_DOWN -> carryTo(now, now.at + PAGE)
            Key.REWIND -> carryTo(now, 0)
            Key.FORWARD -> carryTo(now, now.rest.size)
            Key.OK, Key.HOLD_OK -> if (typed.isNotEmpty()) commitTyped() else drop(now)
            Key.BACK -> {
                typed = ""
                carrying = null
                val at = listed.indexOfFirst { it.id == now.block.first().id }
                moveTo(at.coerceAtLeast(0))
            }
            else -> {}
        }
    }

    private fun drop(what: Carrying) {
        val order = what.channels.map { it.id }
        if (what.list == ListId.FAVORITES) store.replaceFavorites(merge(store.favorites, order))
        else store.setOrder(what.list.text, merge(what.list.everything(catalog, store).map { it.id }, order))
        carrying = null
        moveTo(what.at)
        reordered(what.list)
        say(text(R.string.say_moved, what.block.first().title, what.at + 1))
    }

    /** Up, down and numbers follow a list's new order at once. */
    internal fun reordered(list: ListId) {
        if (zapId != list) return
        val fresh = list.channels(catalog, store)
        if (fresh.any { it.id == current?.id }) zapList = fresh
    }

    /** After channels have left the lists: never leaves the selection on nothing. */
    internal fun tidy() {
        fun gone(channel: Channel) = channel.id in store.hidden
        zapList = zapList.filter { !gone(it) || it.id == current?.id }
        results = results.filter { !gone(it) }
        if (size(content) == 0 && opened != null) {
            opened = null
            restoreCursor()
        }
        if (size(content) == 0) { if (content == Content.Search) onKeyboard = true else pane = Pane.NAV }
    }

    private fun skipTime(seconds: Int) {
        player.skip(seconds)
        showBanner()
    }

    // ---- typing ----

    fun digit(digit: Int) {
        if (menus.isNotEmpty()) return
        if (!watching && content == Content.Search) return type(digit.toString())
        if (!watching && content !is Content.Channels) return
        if (digit == 0 && typed.isEmpty()) return if (carrying == null) watchPrevious() else Unit
        typed = (typed + digit).takeLast(4)
        typeJob?.cancel()
        typeJob = scope.launch {
            delay(1_800)
            commitTyped()
        }
    }

    /** The channel that a typed number stands for. */
    val typedChannel: Channel? get() = typed.toIntOrNull()?.let { numbered().getOrNull(it - 1) }

    private fun numbered() = if (watching) zapList else (content as? Content.Channels)?.channels.orEmpty()

    private fun commitTyped() {
        typeJob?.cancel()
        val number = typed
        val channel = typedChannel
        typed = ""
        when {
            channel == null -> say(text(R.string.say_no_number, number))
            carrying != null -> carryTo(carrying!!, number.toInt() - 1)
            watching -> pick(channel, zapList, zapId)
            else -> { pane = Pane.LIST; moveTo(number.toInt() - 1) }
        }
    }

    // ---- search ----

    fun type(text: String) {
        if (watching || content != Content.Search || menus.isNotEmpty()) return
        pane = Pane.LIST
        query = (query + text).trimStart().take(40)
        search()
    }

    /** What the viewer said. */
    fun heard(text: String) {
        if (watching || section != Section.SEARCH) return
        query = text.take(40)
        search { if (results.isNotEmpty()) onKeyboard = false }
    }

    private fun search(then: () -> Unit = {}) {
        searchJob?.cancel()
        searchJob = scope.launch {
            delay(100)
            val catalog = catalog
            val text = query
            val names = translations
            val wanted = ListId.SEARCH.visible(catalog, store)
            results = withContext(worker) { catalog.search(text, 400) { names[it] ?: it.name }.filter(wanted).take(200) }
            cursorState = 0
            if (results.isEmpty()) onKeyboard = true
            then()
        }
    }

    private fun pressKeyboard(key: Key, held: Boolean) {
        val (cap, start) = keyboard.at(keyRow, keyCell)
        when (key) {
            Key.UP -> if (keyRow > 0) keyRow--
            Key.DOWN -> if (keyRow < keyboard.rows.lastIndex) keyRow++ else if (results.isNotEmpty() && !held) { onKeyboard = false; cursorState = 0 }
            Key.LEFT, Key.RIGHT -> {
                // The keys keep the direction of their script, whichever way the screen goes.
                val forward = (key == Key.RIGHT) == (keyboard.rtl == words.rtl)
                val to = if (forward) start + cap.span else start - 1
                if (to in 0 until keyboard.width(keyRow)) keyCell = to else if (key == Key.LEFT && !held) pane = Pane.NAV
            }
            Key.OK -> when (cap.name) {
                Cap.SPACE -> type(" ")
                Cap.ERASE -> erase()
                Cap.CLEAR -> { query = ""; search() }
                Cap.SPEAK -> if (shell.canListen) shell.listen() else say(text(R.string.say_no_voice))
                Cap.SCRIPT -> script = (script + 1) % keyboards.size
                else -> type(cap.name)
            }
            Key.DELETE -> erase()
            Key.BACK -> if (query.isEmpty()) pane = Pane.NAV else { query = ""; search() }
            Key.GUIDE -> resumeWatching()
            else -> {}
        }
    }

    private fun erase() {
        if (query.isEmpty()) return
        query = query.dropLast(1)
        search()
    }

    // ---- messages that go away by themselves ----

    fun say(text: String, forMs: Long = 2_600) {
        toast = text
        toastJob?.cancel()
        toastJob = scope.launch {
            delay(forMs)
            toast = ""
            exitArmed = false
        }
    }

    private fun showBanner() {
        banner = true
        bannerJob?.cancel()
        bannerJob = scope.launch {
            delay(4_500)
            // Stay while there is something to say.
            while (player.phase != Phase.PLAYING) delay(500)
            banner = false
        }
    }

    private fun openSideList() {
        banner = false
        sideCursor = zapList.indexOfFirst { it.id == current?.id }.coerceAtLeast(0)
        sideList = true
        keepSideList()
    }

    private fun keepSideList() {
        sideJob?.cancel()
        sideJob = scope.launch {
            delay(12_000)
            sideList = false
        }
    }

    // ---- sleep timer ----

    private val sleepWarning: Boolean get() = sleepAt?.let { it - now() < 60_000 } == true

    /** Minutes until the app closes, or null. */
    internal val sleepLeft: Long? get() = sleepAt?.let { (it - now()) / 60_000 + 1 }

    internal fun sleepIn(minutes: Int) {
        sleepJob?.cancel()
        sleepAt = now() + minutes * 60_000L
        say(text(R.string.say_sleep, minutes))
        sleepJob = scope.launch {
            delay(minutes * 60_000L - 59_000)
            say(text(R.string.say_closing), forMs = 59_000)
            delay(59_000)
            player.stop()
            shell.exit()
        }
    }

    internal fun cancelSleep() {
        sleepJob?.cancel()
        sleepAt = null
        say(text(R.string.say_sleep_off))
    }

    // ---- for the menus ----

    internal fun updateCatalog() = shell.refreshCatalog()

    /** Hours since the channel list was downloaded. */
    internal val catalogAge: Long get() = (now() / 1000 - catalog.fetched) / 3600

    private companion object {
        const val PAGE = 7
    }
}
