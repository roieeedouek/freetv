package com.douek.freetv.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.douek.freetv.R
import com.douek.freetv.data.Channel
import com.douek.freetv.data.Health
import com.douek.freetv.data.flag
import com.douek.freetv.data.title
import com.douek.freetv.player.Phase
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

/** Where the picture goes while the guide is open, in dp on a 960 by 540 screen. */
object Corner {
    val X = 660.dp
    val Y = 84.dp
    val Width = 264.dp
    val Height = 148.5.dp
}

private val ROW = 52.dp
private const val ROWS = 8
private val KEY = 38.dp
private val RESULT = 50.dp

@Composable
fun Guide(model: AppModel, hasPicture: () -> Boolean, active: () -> Boolean) {
    Box(
        Modifier.fillMaxSize().drawBehind {
            val x = if (layoutDirection == LayoutDirection.Rtl) size.width - Corner.X.toPx() - Corner.Width.toPx() else Corner.X.toPx()
            val hole = Rect(Offset(x, Corner.Y.toPx()), Size(Corner.Width.toPx(), Corner.Height.toPx()))
            // The picture lies under this window: paint around it.
            drawRect(Tint.Ink, size = Size(size.width, hole.top))
            drawRect(Tint.Ink, Offset(0f, hole.bottom), Size(size.width, size.height - hole.bottom))
            drawRect(Tint.Ink, Offset(0f, hole.top), Size(hole.left, hole.height))
            drawRect(Tint.Ink, Offset(hole.right, hole.top), Size(size.width - hole.right, hole.height))
            if (!hasPicture()) drawRect(Tint.Panel, hole.topLeft, hole.size)
        },
    ) {
        Navigation(model, Modifier.offset(32.dp, 24.dp).width(176.dp))
        Column(Modifier.offset(228.dp, 24.dp).width(412.dp)) {
            when (val content = model.content) {
                is Content.Channels -> Channels(model, content, active)
                is Content.Groups -> Groups(model, content)
                Content.Search -> Search(model, active)
                Content.Settings -> Settings(model)
            }
        }
        Clock(Type.Clock, Modifier.align(Alignment.TopEnd).padding(top = 27.dp, end = 36.dp))
        Side(model, hasPicture, Modifier.offset(Corner.X, Corner.Y).width(Corner.Width))
        Help(model, Modifier.offset(240.dp, 508.dp))
    }
}

@Composable
private fun Navigation(model: AppModel, modifier: Modifier) {
    val myCountry = model.catalog.countries.firstOrNull { it.code == model.store.country }?.let { model.names.country(it) }
    Column(modifier) {
        Row(Modifier.padding(start = 12.dp, bottom = 24.dp).height(32.dp), verticalAlignment = Alignment.CenterVertically) {
            Mark(Modifier.padding(end = 9.dp).size(32.dp))
            // The name reads the same way in every language.
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Row {
                    Label("Free", Type.Title, Tint.Text)
                    Label("TV", Type.Title, Tint.Accent)
                }
            }
        }
        for (section in model.sections) {
            val name = myCountry.takeIf { section == Section.MY_COUNTRY } ?: words(section.label)
            val here = { model.section == section }
            val focused = { here() && model.pane == Pane.NAV }
            Box(
                Modifier.fillMaxWidth().height(44.dp).drawBehind {
                    if (!here()) return@drawBehind
                    val inset = 2.dp.toPx()
                    drawRoundRect(
                        if (focused()) Tint.Lit else Tint.Raised, Offset(0f, inset),
                        Size(size.width, size.height - 2 * inset), CornerRadius(8.dp.toPx()),
                    )
                },
                contentAlignment = Alignment.CenterStart,
            ) {
                Label(name, Type.Row, Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                    if (focused()) Tint.OnLit else if (here()) Tint.Text else Tint.Quiet
                }
            }
        }
    }
}

@Composable
private fun Header(title: String, note: String) {
    Row(Modifier.height(60.dp).padding(start = 12.dp, top = 1.dp), verticalAlignment = Alignment.Top) {
        Label(title, Type.Title, Tint.Text, Modifier.weight(1f, fill = false).alignByBaseline())
        Label(note, Type.Body, Tint.Faint, Modifier.padding(start = 12.dp).alignByBaseline())
    }
}

/** The selected row; in full color while it is being moved. */
@Composable
private fun highlight(model: AppModel): () -> Color = remember(model) {
    { if (model.pane != Pane.LIST) Color.Transparent else if (model.carrying != null) Tint.Accent else Tint.Lit }
}

@Composable
private fun Channels(model: AppModel, content: Content.Channels, active: () -> Boolean) {
    val list = content.list
    Header(
        list.title(model.catalog, model.words, model.names),
        if (model.selecting) words(R.string.selected, model.picked.size) else "${content.channels.size}",
    )
    if (content.channels.isEmpty()) {
        Empty(
            words(
                when (list) {
                    ListId.FAVORITES -> R.string.empty_favorites
                    ListId.RECENTS -> R.string.empty_recents
                    else -> R.string.empty_list
                },
            ),
        )
        return
    }
    val inList = { model.pane == Pane.LIST }
    RowList(content.channels.size, list, ROWS, ROW, { model.cursor }, highlight(model)) { index, lit ->
        content.channels.getOrNull(index)?.let { ChannelRow(model, it, index + 1, list.kind != "country", active) { lit() && inList() } }
    }
}

@Composable
private fun Groups(model: AppModel, content: Content.Groups) {
    Header(words(content.section.label), "${content.groups.size}")
    if (content.groups.isEmpty()) return Empty(words(R.string.empty_list))
    RowList(content.groups.size, content.section, ROWS, ROW, { model.cursor }, highlight(model)) { index, lit ->
        val group = content.groups.getOrNull(index) ?: return@RowList
        val on = { lit() && model.pane == Pane.LIST }
        Row(Modifier.fillMaxSize().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            if (content.section == Section.COUNTRIES) Label(flag(group.code), Type.Heading, Tint.Text, Modifier.width(40.dp))
            Label(model.nameOf(content.section, group), Type.Row, Modifier.weight(1f)) { if (on()) Tint.OnLit else Tint.Text }
            Label("${group.count}", Type.Number) { if (on()) Tint.OnLitQuiet else Tint.Faint }
        }
    }
}

@Composable
private fun Settings(model: AppModel) {
    val items = model.settings.items()
    Header(words(R.string.nav_settings), "")
    RowList(items.size, model.settings, ROWS, ROW, { model.settings.cursor }, highlight(model)) { index, lit ->
        items.getOrNull(index)?.let { MenuRow(it) { lit() && model.pane == Pane.LIST } }
    }
}

@Composable
private fun Search(model: AppModel, active: () -> Boolean) {
    val typing = { model.pane == Pane.LIST && model.onKeyboard }
    Row(Modifier.height(48.dp).padding(start = 12.dp, top = 1.dp)) {
        when {
            model.selecting -> Label(words(R.string.selected, model.picked.size), Type.Title, Tint.Text)
            model.query.isEmpty() -> Label(words(R.string.search_hint), Type.Title, Tint.Faint)
            else -> Label(model.query, Type.Title, Tint.Text)
        }
    }
    val keyboard = model.keyboard
    // The keys go the way their script is written, not the way the screen goes.
    CompositionLocalProvider(LocalLayoutDirection provides if (keyboard.rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
        keyboard.rows.forEachIndexed { row, keys ->
            Row(Modifier.width(412.dp)) {
                var start = 0
                for (cap in keys) {
                    val cells = start until start + cap.span
                    start += cap.span
                    val last = cap === keys.last()
                    val on = { typing() && model.keyRow == row && (model.keyCell in cells || last && model.keyCell >= cells.first) }
                    Box(
                        Modifier.size(41.2.dp * cap.span, KEY).drawBehind {
                            val gap = 2.dp.toPx()
                            drawRoundRect(
                                if (on()) Tint.Lit else Tint.Panel, Offset(gap, gap),
                                Size(size.width - 2 * gap, size.height - 2 * gap), CornerRadius(6.dp.toPx()),
                            )
                        },
                        contentAlignment = Alignment.Center,
                    ) {
                        val name = when (cap.name) {
                            Cap.SPACE -> words(R.string.key_space)
                            Cap.ERASE -> "⌫"
                            Cap.CLEAR -> words(R.string.key_clear)
                            Cap.SPEAK -> words(R.string.key_voice)
                            Cap.SCRIPT -> model.otherScript
                            else -> cap.name.uppercase()
                        }
                        Label(name, if (cap.span > 1) Type.SmallBold else Type.Row) { if (on()) Tint.OnLit else Tint.Text }
                    }
                }
            }
        }
    }
    Spacer(Modifier.height(8.dp))
    val results = model.results
    if (results.isEmpty()) {
        if (model.query.isNotEmpty()) Empty(words(R.string.search_nothing, model.query))
        return
    }
    // As many whole rows as fit under this script's keyboard.
    val rows = ((476.dp - 56.dp - KEY * keyboard.rows.size) / RESULT).toInt()
    RowList(results.size, results, rows, RESULT, { model.cursor }, { if (model.pane == Pane.LIST && !model.onKeyboard) Tint.Lit else Color.Transparent }) { index, lit ->
        results.getOrNull(index)?.let { ChannelRow(model, it, index + 1, true, active) { lit() && model.pane == Pane.LIST && !model.onKeyboard } }
    }
}

@Composable
private fun Empty(text: String) = Label(text, Type.Body, Tint.Quiet, Modifier.padding(12.dp), lines = 4)

/** Below the picture: what is playing and what the selection is on. */
@Composable
private fun Side(model: AppModel, hasPicture: () -> Boolean, modifier: Modifier) {
    val player = model.player
    val playing = player.channel
    // Follows the selection once it rests, to leave held keys all the time they need.
    var resting by remember { mutableStateOf<Channel?>(null) }
    LaunchedEffect(model) {
        snapshotFlow { model.selected }.collectLatest {
            delay(90)
            resting = it
        }
    }
    Column(modifier) {
        Box(Modifier.size(Corner.Width, Corner.Height), contentAlignment = Alignment.Center) {
            if (!hasPicture()) {
                val text = when {
                    playing == null -> words(R.string.nothing_playing)
                    player.message != 0 -> words(player.message)
                    else -> words(R.string.opening_channel, playing.title)
                }
                Label(text, Type.Body, Tint.Quiet, Modifier.padding(16.dp), lines = 3)
            }
        }
        if (playing != null) {
            Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Label(playing.title, Type.SmallBold, Tint.Accent, Modifier.weight(1f, fill = false))
                if (player.quality.isNotEmpty()) Label(player.quality, Type.Small, Tint.Faint, Modifier.padding(start = 8.dp))
            }
        }
        val channel = resting ?: return@Column
        if (channel.id != playing?.id) {
            Spacer(Modifier.height(18.dp))
            Label(channel.title, Type.Heading, Tint.Text, lines = 2)
        }
        Spacer(Modifier.height(6.dp))
        val catalog = model.catalog
        val country = catalog.country(channel)
        Label(model.names.withFlag(country), Type.Body, Tint.Quiet)
        val categories = model.names.categories(catalog, channel, 4)
        if (categories.isNotEmpty()) Label(categories, Type.Body, Tint.Quiet, lines = 2)
        val languages = model.names.languages(catalog, channel)
        if (languages.isNotEmpty()) Label(languages, Type.Body, Tint.Quiet, lines = 2)
        when (model.health.of(channel.id)) {
            Health.OFFLINE -> Label(words(R.string.fail_offline), Type.Body, Tint.Accent, Modifier.padding(top = 8.dp), lines = 2)
            Health.BLOCKED -> Label(words(R.string.fail_blocked), Type.Body, Tint.Accent, Modifier.padding(top = 8.dp), lines = 2)
            else -> {}
        }
    }
}

/** What the buttons do right now. */
@Composable
private fun Help(model: AppModel, modifier: Modifier) {
    val content = model.content
    val ok = "OK"
    val hold = words(R.string.key_hold_ok)
    val back = words(R.string.key_back)
    val keys = when {
        model.pane == Pane.NAV -> listOf(ok to words(R.string.do_open))
        model.carrying != null -> listOf("▲▼" to words(R.string.do_move), "\u20661–9\u2069" to words(R.string.do_number), ok to words(R.string.do_drop), back to words(R.string.cancel))
        content == Content.Search && model.onKeyboard || content == Content.Settings -> emptyList()
        model.selecting -> listOf(ok to words(R.string.do_select), hold to words(R.string.do_with_selected), back to words(R.string.select_done))
        content is Content.Groups -> listOf(ok to words(R.string.do_open), hold to words(R.string.do_more))
        else -> listOfNotNull(
            ok to words(R.string.do_watch), hold to words(R.string.do_more),
            if (model.player.channel != null) arrow(forward = true) to words(R.string.do_full_screen) else null,
        )
    }
    Buttons(keys, modifier)
}
