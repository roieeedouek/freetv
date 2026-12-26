package com.douek.freetv.ui

import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import com.douek.freetv.R
import com.douek.freetv.data.Channel
import com.douek.freetv.data.Health
import com.douek.freetv.data.title
import kotlinx.coroutines.delay
import java.util.Date

@Composable
fun Clock(style: TextStyle, modifier: Modifier = Modifier) {
    val format = DateFormat.getTimeFormat(LocalContext.current)
    var time by remember { mutableStateOf(format.format(Date())) }
    LaunchedEffect(Unit) {
        while (true) {
            time = format.format(Date())
            delay(60_000 - System.currentTimeMillis() % 60_000 + 50)
        }
    }
    Label(time, style, Tint.Text, modifier)
}

@Composable
fun Heart(modifier: Modifier = Modifier, color: () -> Color) {
    val path = remember { Path() }
    Spacer(
        modifier.drawBehind {
            val (w, h) = size
            path.rewind()
            path.moveTo(w * .5f, h * .92f)
            path.cubicTo(w * -.28f, h * .42f, w * .16f, h * -.12f, w * .5f, h * .26f)
            path.cubicTo(w * .84f, h * -.12f, w * 1.28f, h * .42f, w * .5f, h * .92f)
            drawPath(path, color())
        },
    )
}

/** The app's own sign: a television with an aerial, showing "play" in the theme's color. */
@Composable
fun Mark(modifier: Modifier = Modifier) {
    val play = remember { Path() }
    Spacer(
        modifier.drawBehind {
            val u = size.width / 32
            val line = 2.6f * u
            fun aerial(x: Float) {
                drawLine(Tint.Text, Offset(16 * u, 10 * u), Offset(x * u, 4 * u), 2 * u, StrokeCap.Round)
                drawCircle(Tint.Text, 1.7f * u, Offset(x * u, 4 * u))
            }
            aerial(10f)
            aerial(22f)
            drawLine(Tint.Text, Offset(9.5f * u, 27 * u), Offset(8 * u, 30 * u), line, StrokeCap.Round)
            drawLine(Tint.Text, Offset(22.5f * u, 27 * u), Offset(24 * u, 30 * u), line, StrokeCap.Round)
            drawRoundRect(Tint.Text, Offset(3 * u, 9.5f * u), Size(26 * u, 17.5f * u), CornerRadius(5 * u), Stroke(line))
            play.rewind()
            play.moveTo(13 * u, 14.2f * u)
            play.lineTo(20.4f * u, 18.25f * u)
            play.lineTo(13 * u, 22.3f * u)
            play.close()
            drawPath(play, Tint.Accent)
            drawPath(play, Tint.Accent, style = Stroke(1.6f * u, join = StrokeJoin.Round))
        },
    )
}

/** A round box, ticked when the row is one of those picked. */
@Composable
private fun Tick(on: Boolean, lit: () -> Boolean, modifier: Modifier = Modifier) {
    Spacer(
        modifier.drawBehind {
            val r = size.minDimension / 2
            if (!on) return@drawBehind drawCircle(if (lit()) Tint.OnLitQuiet else Tint.Faint, r - 1.dp.toPx(), style = Stroke(2.dp.toPx()))
            drawCircle(if (lit()) Tint.OnLit else Tint.Accent, r)
            val stroke = 2.4.dp.toPx()
            val ink = if (lit()) Tint.Lit else Tint.Ink
            drawLine(ink, center + Offset(-r * .45f, 0f), center + Offset(-r * .1f, r * .36f), stroke, StrokeCap.Round)
            drawLine(ink, center + Offset(-r * .1f, r * .36f), center + Offset(r * .48f, -r * .34f), stroke, StrokeCap.Round)
        },
    )
}

/** The arrow of the button that leads deeper into the interface, or back out of it. */
@Composable
fun arrow(forward: Boolean): String = if (forward == (LocalLayoutDirection.current == LayoutDirection.Ltr)) "▶" else "◀"

/** Names of buttons and what they do. */
@Composable
fun Buttons(keys: List<Pair<String, String>>, modifier: Modifier = Modifier) {
    Row(modifier) {
        for ((button, does) in keys) {
            Label(button, Type.SmallBold, Tint.Quiet, Modifier.alignByBaseline())
            Label(does, Type.Small, Tint.Faint, Modifier.padding(start = 6.dp, end = 20.dp).alignByBaseline())
        }
    }
}

/** One channel in a list. */
@Composable
fun ChannelRow(model: AppModel, channel: Channel, number: Int, showCountry: Boolean, active: () -> Boolean, lit: () -> Boolean) {
    val health = model.health.of(channel.id)
    val working = health == null || health == Health.OK
    if (model.store.checkChannels && health == null && active()) {
        LaunchedEffect(channel.id) {
            delay(700)
            model.health.check(channel)
        }
    }
    val onLit = if (model.carrying == null) Tint.OnLitQuiet else Tint.OnLit
    val quiet = { if (lit()) onLit else Tint.Faint }
    Row(Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        if (model.selecting) {
            Tick(channel.id in model.picked, lit, Modifier.padding(end = 24.dp).size(20.dp))
        } else {
            Label("$number", Type.Number, Modifier.width(44.dp), color = quiet)
        }
        LogoTile(channel, Modifier.size(58.dp, 38.dp), active = active)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Label(channel.title, Type.Row) {
                if (lit()) Tint.OnLit else if (model.player.channel?.id == channel.id || model.carrying?.contains(channel) == true) Tint.Accent else if (working) Tint.Text else Tint.Faint
            }
            val names = model.names
            val about = remember(channel, showCountry, names) {
                val categories = names.categories(model.catalog, channel)
                if (showCountry) listOf(names.withFlag(model.catalog.country(channel)), categories).filter { it.isNotEmpty() }.joinToString(" · ")
                else categories.ifEmpty { names.languages(model.catalog, channel) }
            }
            if (about.isNotEmpty()) Label(about, Type.Small) { if (lit()) onLit else Tint.Quiet }
        }
        if (!working || channel.geoBlocked && health != Health.OK) {
            val why = when (health) {
                Health.OFFLINE -> R.string.mark_offline
                Health.BLOCKED -> R.string.mark_blocked
                else -> R.string.mark_locked
            }
            Label(words(why), Type.Small, Modifier.padding(start = 10.dp), color = quiet)
        }
        if (channel.id in model.store.favoriteIds) Heart(Modifier.padding(start = 10.dp).size(15.dp)) { if (lit()) Tint.OnLit else Tint.Accent }
    }
}

@Composable
fun MenuRow(item: MenuItem, lit: () -> Boolean) {
    Row(Modifier.fillMaxSize().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        item.swatch?.let { color -> Spacer(Modifier.padding(end = 12.dp).size(14.dp).drawBehind { drawCircle(if (lit()) Tint.OnLit else color, size.minDimension / 2 + if (lit()) 1.5.dp.toPx() else 0f); drawCircle(color) }) }
        Label(item.label, Type.Row, Modifier.weight(1f)) { if (lit()) Tint.OnLit else Tint.Text }
        val value = if (item.checked) "✓" else item.value
        if (value.isNotEmpty()) {
            Label(if (item.adjust != null) "‹ $value ›" else value, Type.Body, Modifier.padding(start = 12.dp)) {
                if (lit()) Tint.OnLitQuiet else if (item.checked) Tint.Accent else Tint.Quiet
            }
        }
    }
}

/** A menu that covers the right side of the screen. */
@Composable
fun MenuPanel(menu: Menu, modifier: Modifier = Modifier) {
    val items = menu.items()
    Column(modifier.fillMaxHeight().width(400.dp).background(Tint.Menu).padding(start = 24.dp, end = 32.dp, top = 32.dp)) {
        Label(menu.title, Type.Title, Tint.Text, Modifier.padding(start = 14.dp, bottom = 16.dp))
        RowList(items.size, menu, 9, 46.dp, { menu.cursor.coerceIn(0, (items.size - 1).coerceAtLeast(0)) }, { Tint.Lit }) { index, lit ->
            items.getOrNull(index)?.let { MenuRow(it, lit) }
        }
    }
}

@Composable
fun Pill(text: String, modifier: Modifier = Modifier) {
    Box(modifier.background(Tint.Lit, RoundedCornerShape(8.dp)).padding(horizontal = 18.dp, vertical = 10.dp)) {
        Label(text, Type.Row, Tint.OnLit)
    }
}
