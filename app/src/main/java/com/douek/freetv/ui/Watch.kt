package com.douek.freetv.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.douek.freetv.R
import com.douek.freetv.data.title
import com.douek.freetv.player.Phase

private val FADE = Brush.verticalGradient(0f to Color.Transparent, .3f to Color(0x990B0A0D), .55f to Color(0xD90B0A0D), 1f to Color(0xF50B0A0D))

/** What lies over the full-screen picture. */
@Composable
fun Watch(model: AppModel, hasPicture: () -> Boolean, cues: () -> String) {
    Box(Modifier.fillMaxSize().drawBehind { if (!hasPicture()) drawRect(Color.Black) }) {
        val text = cues()
        if (text.isNotEmpty()) {
            BasicText(
                text,
                Modifier.align(Alignment.BottomCenter).padding(bottom = if (model.banner) 170.dp else 40.dp)
                    .background(Color(0xB3000000), RoundedCornerShape(4.dp)).padding(horizontal = 12.dp, vertical = 4.dp),
                Type.Title.copy(color = Color.White, textAlign = TextAlign.Center),
            )
        }
        AnimatedVisibility(model.banner && !model.hints && !model.sideList && model.menus.isEmpty(), Modifier.align(Alignment.BottomCenter), fadeIn(tween(120)), fadeOut(tween(220))) {
            Banner(model)
        }
        val out = if (LocalLayoutDirection.current == LayoutDirection.Ltr) -1 else 1
        AnimatedVisibility(
            model.sideList, Modifier.align(Alignment.CenterStart),
            slideInHorizontally(tween(160)) { out * it / 3 } + fadeIn(tween(120)), slideOutHorizontally(tween(140)) { out * it / 3 } + fadeOut(tween(120)),
        ) { SideList(model) }
        if (model.store.clockOnPicture && !model.banner && model.typed.isEmpty()) {
            Clock(Type.Clock, Modifier.align(Alignment.TopEnd).padding(28.dp).background(Color(0x66000000), RoundedCornerShape(6.dp)).padding(horizontal = 10.dp, vertical = 4.dp))
        }
        if (model.hints) Hints(Modifier.align(Alignment.Center))
    }
}

/** The number being typed and the channel it stands for. */
@Composable
fun Typed(model: AppModel, modifier: Modifier = Modifier) {
    Column(modifier.background(Tint.Scrim, RoundedCornerShape(10.dp)).padding(horizontal = 24.dp, vertical = 10.dp), horizontalAlignment = Alignment.End) {
        Label(model.typed, Type.Typed, Tint.Text)
        Label(model.typedChannel?.title ?: words(R.string.no_such_channel), Type.Row, Tint.Quiet)
    }
}

@Composable
private fun Banner(model: AppModel) {
    val channel = model.current ?: return
    val player = model.player
    val changing = player.channel?.id != channel.id
    val phase = if (changing) Phase.OPENING else player.phase
    Box(Modifier.fillMaxWidth().height(230.dp).background(FADE)) {
        Row(
            Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = 48.dp, end = 48.dp, bottom = 38.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            LogoTile(channel, Modifier.size(116.dp, 74.dp), big = true)
            Spacer(Modifier.width(22.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val number = model.zapList.indexOfFirst { it.id == channel.id } + 1
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Label(channel.title, Type.Hero, Tint.Text, Modifier.weight(1f, fill = false))
                    if (channel.id in model.store.favoriteIds) Heart(Modifier.padding(start = 14.dp).size(22.dp)) { Tint.Accent }
                }
                val country = model.catalog.country(channel)
                val about = listOf(if (number > 0) "$number" else "", model.names.withFlag(country), model.names.categories(model.catalog, channel))
                Label(about.filter { it.isNotEmpty() }.joinToString("  ·  "), Type.Body, Tint.Quiet)
                val status = when (phase) {
                    Phase.FAILED -> (if (player.message != 0) words(player.message) + ". " else "") + words(if (model.skipping) R.string.going_on else R.string.try_again)
                    Phase.OPENING -> words(if (player.message != 0) player.message else if (!changing && player.source > 0) R.string.other_source else R.string.opening)
                    Phase.BUFFERING -> words(R.string.buffering)
                    Phase.PAUSED -> words(R.string.paused)
                    else -> if (player.behindLive > 12) words(R.string.behind, player.behindLive) else null
                }
                if (status != null) {
                    Label(status, Type.Body, if (phase == Phase.FAILED || phase == Phase.PAUSED) Tint.Accent else Tint.Faint)
                } else {
                    Buttons(listOf(arrow(false) to words(R.string.do_channels), arrow(true) to words(R.string.menu_options), words(R.string.key_back) to words(R.string.do_guide)), Modifier.height(21.dp))
                }
            }
            Column(horizontalAlignment = Alignment.End) {
                Clock(Type.Title)
                Label(if (changing) "" else player.quality, Type.Body, Tint.Quiet)
                model.sleepLeft?.let { Label(words(R.string.menu_sleep) + " · " + words(R.string.minutes, it), Type.Small, Tint.Faint) }
            }
        }
        if (phase == Phase.OPENING || phase == Phase.BUFFERING) Progress(Modifier.align(Alignment.BottomCenter))
    }
}

/** A line that runs along the bottom while waiting. */
@Composable
private fun Progress(modifier: Modifier) {
    val run by rememberInfiniteTransition(label = "wait").animateFloat(0f, 1f, infiniteRepeatable(tween(1300, easing = LinearEasing)), label = "run")
    Spacer(
        modifier.fillMaxWidth().height(3.dp).drawBehind {
            val length = size.width * .28f
            drawRect(Tint.Accent, Offset(run * (size.width + length) - length, 0f), Size(length, size.height))
        },
    )
}

@Composable
private fun SideList(model: AppModel) {
    Column(Modifier.fillMaxHeight().width(456.dp).background(Tint.Scrim).padding(start = 32.dp, end = 16.dp, top = 28.dp)) {
        Label(model.zapId.title(model.catalog, model.words, model.names), Type.Title, Tint.Text, Modifier.padding(start = 12.dp, bottom = 16.dp))
        val channels = model.zapList
        val showCountry = model.zapId.kind != "country"
        RowList(channels.size, channels, 8, 52.dp, { model.sideCursor }, { Tint.Lit }) { index, lit ->
            channels.getOrNull(index)?.let { ChannelRow(model, it, index + 1, showCountry, { true }, lit) }
        }
        Buttons(
            listOf("OK" to words(R.string.do_watch), words(R.string.key_hold_ok) to words(R.string.do_favorite), arrow(false) to words(R.string.do_guide)),
            Modifier.padding(start = 12.dp, top = 12.dp),
        )
    }
}

@Composable
private fun Hints(modifier: Modifier) {
    Column(modifier.background(Tint.Scrim, RoundedCornerShape(12.dp)).padding(horizontal = 40.dp, vertical = 30.dp)) {
        Label(words(R.string.hints_title), Type.Title, Tint.Text, Modifier.padding(bottom = 16.dp))
        for ((button, does) in listOf(
            "▲ ▼" to words(R.string.hint_zap),
            arrow(false) to words(R.string.hint_list),
            arrow(true) to words(R.string.hint_options),
            words(R.string.key_hold_ok) to words(R.string.menu_favorite),
            "0" to words(R.string.hint_zero),
            words(R.string.key_back) to words(R.string.do_guide),
        )) {
            Row(Modifier.padding(vertical = 5.dp)) {
                Label(button, Type.Row, Tint.Accent, Modifier.width(130.dp))
                Label(does, Type.Row, Tint.Text)
            }
        }
        Label(words(R.string.hints_start), Type.Body, Tint.Quiet, Modifier.padding(top = 16.dp))
    }
}
