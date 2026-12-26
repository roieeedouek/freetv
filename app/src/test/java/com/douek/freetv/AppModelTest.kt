package com.douek.freetv

import com.douek.freetv.data.Channel
import com.douek.freetv.data.Health
import com.douek.freetv.data.HealthChecker
import com.douek.freetv.data.Shelf
import com.douek.freetv.data.Store
import com.douek.freetv.player.Choice
import com.douek.freetv.player.Phase
import com.douek.freetv.player.TvPlayer
import com.douek.freetv.ui.AppModel
import com.douek.freetv.ui.Content
import com.douek.freetv.ui.Key
import com.douek.freetv.ui.ListId
import com.douek.freetv.ui.Pane
import com.douek.freetv.ui.Section
import com.douek.freetv.ui.Shell
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AppModelTest {
    private class FakePlayer : TvPlayer {
        override var channel: Channel? = null
        override var phase = Phase.IDLE
        override val message = 0
        override val quality = ""
        override val source = 0
        override val behindLive = 0
        val tuned = mutableListOf<String>()
        override fun tune(channel: Channel) { this.channel = channel; phase = Phase.PLAYING; tuned += channel.id }
        override fun retry() { phase = Phase.PLAYING }
        override fun stop() { channel = null; phase = Phase.IDLE }
        override fun togglePause() { phase = if (phase == Phase.PAUSED) Phase.PLAYING else Phase.PAUSED }
        override fun skip(seconds: Int) {}
        override fun goLive() {}
        override fun useSource(index: Int) {}
        override fun applySettings() {}
        override fun audioTracks() = emptyList<Choice>()
        override fun subtitles() = emptyList<Choice>()
    }

    private class Rig(scope: TestScope, val shelf: MutableMap<String, String> = HashMap()) {
        val player = FakePlayer()
        var exits = 0
        val store = Store(object : Shelf {
            override fun read(key: String) = shelf[key]
            override fun write(key: String, value: String) { shelf[key] = value }
        }, "il").apply { hintsSeen = true; checkChannels = false }
        val health = HealthChecker(scope.backgroundScope)
        val model = AppModel(
            BUNDLED, store, player, health,
            object : Shell {
                override fun exit() { exits++ }
                override fun listen() {}
                override val canListen = false
                override fun refreshCatalog() {}
            },
            scope.backgroundScope, { TextWords(it.ifEmpty { "en" }) }, StandardTestDispatcher(scope.testScheduler), { scope.testScheduler.currentTime },
        )
        fun press(vararg keys: Key) = keys.forEach { model.press(it) }
        /** Holds OK and follows the menus by what their entries say. */
        fun choose(vararg labels: String) {
            model.press(Key.HOLD_OK)
            follow(*labels)
        }
        fun follow(vararg labels: String) = labels.forEach { label ->
            val menu = model.menus.last()
            menu.cursor = menu.items().indexOfFirst { it.label == label }.also { at -> check(at >= 0) { "no $label in ${menu.items().map { it.label }}" } }
            model.press(Key.OK)
        }
        val shown get() = (model.content as Content.Channels).channels.map { it.id }
        fun goTo(section: Section) {
            while (model.pane != Pane.NAV) model.press(Key.BACK)
            while (model.section != section) model.press(Key.DOWN)
            model.press(Key.OK)
        }
        val israel = ListId.country("il").channels(BUNDLED, store)
        fun fail() { player.phase = Phase.FAILED; model.onFailed(player.channel!!) }
    }

    @Test fun `first start opens the viewer's country`() = runTest {
        val rig = Rig(this)
        rig.model.start()
        assertFalse(rig.model.watching)
        val content = rig.model.content as Content.Channels
        assertEquals(rig.israel.map { it.id }, content.channels.map { it.id })
        rig.press(Key.DOWN, Key.DOWN, Key.OK)
        assertTrue(rig.model.watching)
        assertEquals(rig.israel[2].id, rig.player.channel!!.id)
    }

    @Test fun `starts on the last channel and its list`() = runTest {
        val rig = Rig(this)
        rig.model.start()
        rig.press(Key.DOWN, Key.OK)
        rig.model.onFirstPicture(rig.player.channel!!)
        val again = Rig(this, rig.shelf)
        again.model.start()
        assertTrue(again.model.watching)
        assertEquals(rig.israel[1].id, again.player.channel!!.id)
        again.press(Key.UP)
        advanceTimeBy(400)
        assertEquals(rig.israel[2].id, again.player.channel!!.id)
    }

    @Test fun `running through channels opens only the last one`() = runTest {
        val rig = Rig(this)
        rig.model.start()
        rig.press(Key.OK, Key.UP, Key.UP, Key.UP)
        assertEquals(rig.israel[3].id, rig.model.current!!.id)
        assertEquals(1, rig.player.tuned.size)
        advanceTimeBy(400)
        assertEquals(listOf(rig.israel[0].id, rig.israel[3].id), rig.player.tuned)
    }

    @Test fun `zero goes back and forth between two channels`() = runTest {
        val rig = Rig(this)
        rig.model.start()
        rig.press(Key.OK, Key.UP)
        advanceTimeBy(400)
        rig.model.digit(0)
        assertEquals(rig.israel[0].id, rig.player.channel!!.id)
        rig.model.digit(0)
        assertEquals(rig.israel[1].id, rig.player.channel!!.id)
    }

    @Test fun `channels known to be dead are stepped over`() = runTest {
        val rig = Rig(this)
        rig.model.start()
        rig.press(Key.OK)
        rig.health.report(rig.israel[1].id, Health.OFFLINE)
        rig.press(Key.UP)
        advanceTimeBy(400)
        assertEquals(rig.israel[2].id, rig.player.channel!!.id)
    }

    @Test fun `a failing channel is left only when it was reached by zapping`() = runTest {
        val rig = Rig(this)
        rig.model.start()
        rig.press(Key.OK)
        rig.fail()
        advanceTimeBy(5_000)
        assertEquals(rig.israel[0].id, rig.player.channel!!.id)
        rig.player.phase = Phase.PLAYING
        rig.press(Key.UP)
        advanceTimeBy(400)
        rig.fail()
        advanceTimeBy(5_000)
        assertEquals(rig.israel[2].id, rig.player.channel!!.id)
    }

    @Test fun `pressing a button stops the skipping`() = runTest {
        val rig = Rig(this)
        rig.model.start()
        rig.press(Key.OK, Key.UP)
        advanceTimeBy(400)
        rig.fail()
        advanceTimeBy(500)
        rig.press(Key.BACK)
        advanceTimeBy(5_000)
        assertFalse(rig.model.watching)
        assertEquals(rig.israel[1].id, rig.player.channel!!.id)
    }

    @Test fun `numbers pick a channel from the list`() = runTest {
        val rig = Rig(this)
        rig.model.start()
        rig.press(Key.OK)
        rig.model.digit(1)
        rig.model.digit(2)
        assertEquals(rig.israel[11].id, rig.model.typedChannel!!.id)
        advanceTimeBy(2_000)
        assertEquals(rig.israel[11].id, rig.player.channel!!.id)
        assertEquals("", rig.model.typed)
    }

    @Test fun `back leads from picture to guide to menu to the way out`() = runTest {
        val rig = Rig(this)
        rig.model.start()
        rig.press(Key.OK)
        advanceTimeBy(6_000) // the banner is gone
        rig.press(Key.BACK)
        assertFalse(rig.model.watching)
        assertEquals(Pane.LIST, rig.model.pane)
        rig.press(Key.BACK)
        assertEquals(Pane.NAV, rig.model.pane)
        rig.press(Key.BACK)
        assertEquals(0, rig.exits)
        rig.press(Key.BACK)
        assertEquals(1, rig.exits)
    }

    @Test fun `the way out needs two presses in a row`() = runTest {
        val rig = Rig(this)
        rig.model.start()
        rig.press(Key.BACK, Key.BACK)
        advanceTimeBy(4_000)
        rig.press(Key.BACK)
        assertEquals(0, rig.exits)
    }

    @Test fun `countries open and close again on the same row`() = runTest {
        val rig = Rig(this)
        rig.model.start()
        rig.press(Key.LEFT, Key.DOWN, Key.DOWN)
        assertEquals(Section.COUNTRIES, rig.model.section)
        rig.press(Key.RIGHT, Key.DOWN, Key.DOWN, Key.OK)
        val inside = rig.model.content as Content.Channels
        assertTrue(inside.list.text.startsWith("country:"))
        rig.press(Key.BACK)
        assertTrue(rig.model.content is Content.Groups)
        assertEquals(2, rig.model.cursor)
    }

    @Test fun `passing over menu entries doesn't build their lists`() = runTest {
        val rig = Rig(this)
        rig.model.start()
        rig.press(Key.LEFT, Key.DOWN)
        assertEquals(ListId.country("il"), (rig.model.content as Content.Channels).list)
        advanceTimeBy(200)
        assertEquals(ListId.ALL, (rig.model.content as Content.Channels).list)
    }

    @Test fun `held keys stop at the end and a new press goes around`() = runTest {
        val rig = Rig(this)
        rig.model.start()
        rig.model.press(Key.UP, held = true)
        assertEquals(0, rig.model.cursor)
        rig.model.press(Key.UP)
        assertEquals(rig.israel.lastIndex, rig.model.cursor)
    }

    @Test fun `favorites are added moved and remembered`() = runTest {
        val rig = Rig(this)
        rig.model.start()
        rig.press(Key.FAVORITE, Key.DOWN, Key.FAVORITE)
        assertEquals(listOf(rig.israel[0].id, rig.israel[1].id), rig.store.favorites.toList())
        rig.press(Key.LEFT, Key.UP, Key.UP, Key.RIGHT)
        assertEquals(ListId.FAVORITES, (rig.model.content as Content.Channels).list)
        rig.choose("Move")
        rig.press(Key.DOWN, Key.OK)
        assertEquals(listOf(rig.israel[1].id, rig.israel[0].id), rig.store.favorites.toList())
        assertEquals(1, rig.model.cursor)
        assertEquals("${rig.israel[1].id} ${rig.israel[0].id}", rig.shelf["favorites"])
    }

    @Test fun `hidden channels leave every list until brought back`() = runTest {
        val rig = Rig(this)
        rig.model.start()
        rig.press(Key.HOLD_OK, Key.UP, Key.OK)
        assertFalse((rig.model.content as Content.Channels).channels.any { it.id == rig.israel[0].id })
        rig.store.show(listOf(rig.israel[0].id))
        assertTrue((rig.model.content as Content.Channels).channels.any { it.id == rig.israel[0].id })
    }

    @Test fun `search finds and plays`() = runTest {
        val rig = Rig(this)
        rig.model.start()
        rig.press(Key.SEARCH)
        for (letter in "kan 11") if (letter.isDigit()) rig.model.digit(letter.digitToInt()) else rig.model.type(letter.toString())
        advanceTimeBy(300)
        runCurrent()
        assertEquals("Kan 11", rig.model.results.first().name)
        repeat(rig.model.keyboard.rows.size) { rig.press(Key.DOWN) }
        rig.press(Key.OK)
        assertEquals("Kan 11", rig.player.channel!!.name)
        rig.press(Key.GUIDE)
        assertEquals(Content.Search, rig.model.content)
        assertEquals("Kan 11", rig.model.selected!!.name)
    }

    @Test fun `the sleep timer warns and closes`() = runTest {
        val rig = Rig(this)
        rig.model.start()
        rig.press(Key.OK, Key.RIGHT, Key.DOWN, Key.OK, Key.OK) // sleep timer, 15 minutes
        assertNotNull(rig.model.sleepAt)
        advanceTimeBy(14 * 60_000L + 5_000)
        assertTrue(rig.model.toast.startsWith("Closing"))
        advanceTimeBy(60_000)
        assertEquals(1, rig.exits)
    }

    @Test fun `any button in the last minute stops the sleep timer`() = runTest {
        val rig = Rig(this)
        rig.model.start()
        rig.press(Key.OK, Key.RIGHT, Key.DOWN, Key.OK, Key.OK)
        advanceTimeBy(14 * 60_000L + 10_000)
        rig.press(Key.INFO)
        assertNull(rig.model.sleepAt)
        advanceTimeBy(120_000)
        assertEquals(0, rig.exits)
    }

    @Test fun `every setting can be changed with OK`() = runTest {
        val rig = Rig(this)
        rig.model.start()
        for (at in rig.model.settings.items().indices) {
            rig.model.settings.items()[at].action()
            rig.model.menus.clear()
        }
        assertFalse(rig.store.evenVolume)
        assertEquals(1080, rig.store.maxHeight)
    }

    @Test fun `a new list keeps the selection`() = runTest {
        val rig = Rig(this)
        rig.model.start()
        rig.press(Key.DOWN, Key.DOWN)
        val on = rig.model.selected!!.id
        val fresh = com.douek.freetv.data.Catalog.parse(BUNDLED.write().lineSequence().filter { !it.startsWith(rig.israel[0].id) })
        rig.model.replaceCatalog(fresh)
        assertEquals(on, rig.model.selected!!.id)
    }

    @Test fun `a channel moves to another number and stays there`() = runTest {
        val rig = Rig(this)
        rig.model.start()
        val ids = rig.israel.map { it.id }
        rig.choose("Move")
        rig.press(Key.DOWN, Key.DOWN)
        assertEquals(listOf(ids[1], ids[2], ids[0]), rig.shown.take(3))
        rig.press(Key.OK)
        assertNull(rig.model.carrying)
        assertEquals(listOf(ids[1], ids[2], ids[0]) + ids.drop(3), rig.shown)
        assertEquals(2, rig.model.cursor)
        val again = Rig(this, rig.shelf)
        again.model.start()
        assertEquals(rig.shown, again.shown)
        again.choose("This whole list", "Undo my order")
        assertEquals(ids, again.shown)
    }

    @Test fun `a typed number is the channel's new place`() = runTest {
        val rig = Rig(this)
        rig.model.start()
        rig.choose("Move")
        rig.model.digit(1)
        rig.model.digit(5)
        rig.press(Key.OK, Key.OK)
        assertEquals(rig.israel[0].id, rig.shown[14])
    }

    @Test fun `back puts a carried channel where it was`() = runTest {
        val rig = Rig(this)
        rig.model.start()
        rig.choose("Move")
        rig.press(Key.CHANNEL_DOWN, Key.BACK)
        assertEquals(rig.israel.map { it.id }, rig.shown)
        assertEquals(0, rig.model.cursor)
        assertEquals(Pane.LIST, rig.model.pane)
    }

    @Test fun `zapping follows the new order at once`() = runTest {
        val rig = Rig(this)
        rig.model.start()
        rig.press(Key.OK)
        advanceTimeBy(6_000)
        rig.press(Key.BACK)
        rig.choose("Move")
        rig.press(Key.DOWN, Key.OK, Key.GUIDE, Key.UP)
        advanceTimeBy(400)
        assertEquals(rig.israel[2].id, rig.player.channel!!.id)
    }

    @Test fun `several channels are picked and moved together`() = runTest {
        val rig = Rig(this)
        rig.model.start()
        val ids = rig.israel.map { it.id }
        rig.press(Key.DOWN)
        rig.choose("Select several")
        rig.press(Key.DOWN, Key.DOWN, Key.OK) // the second and the fourth
        rig.choose("Move")
        rig.press(Key.UP, Key.OK)
        assertEquals(listOf(ids[1], ids[3], ids[0], ids[2]) + ids.drop(4), rig.shown)
        assertFalse(rig.model.selecting)
    }

    @Test fun `hiding several and bringing one back`() = runTest {
        val rig = Rig(this)
        rig.model.start()
        val ids = rig.israel.map { it.id }
        rig.choose("Select several")
        rig.press(Key.DOWN, Key.OK)
        rig.choose("Hide")
        assertEquals(ids.drop(2), rig.shown)
        rig.goTo(Section.SETTINGS)
        rig.model.settings.items().first { it.label == "Hidden channels" }.action()
        assertEquals(setOf(ids[0], ids[1]), rig.shown.toSet())
        val first = rig.shown.first()
        rig.press(Key.OK)
        rig.follow("Show again")
        assertEquals(1, rig.shown.size)
        rig.press(Key.OK)
        rig.follow("Show again")
        assertEquals(Content.Settings, rig.model.content)
        assertTrue(first in ListId.country("il").channels(BUNDLED, rig.store).map { it.id })
    }

    @Test fun `a whole list becomes favorites after asking`() = runTest {
        val rig = Rig(this)
        rig.model.start()
        rig.choose("This whole list", "Add all to Favorites")
        assertEquals(0, rig.store.favorites.size)
        rig.press(Key.OK) // the cautious answer comes first
        assertEquals(0, rig.store.favorites.size)
        rig.follow("Add all to Favorites", "Add to Favorites")
        assertEquals(rig.israel.map { it.id }, rig.store.favorites.toList())
        rig.goTo(Section.FAVORITES)
        rig.choose("This whole list", "Remove all from Favorites", "Remove from Favorites")
        assertEquals(0, rig.store.favorites.size)
        assertEquals(Pane.NAV, rig.model.pane)
    }

    @Test fun `a hidden country leaves the lists but not Favorites`() = runTest {
        val rig = Rig(this)
        rig.model.start()
        rig.press(Key.FAVORITE)
        rig.goTo(Section.COUNTRIES)
        val at = (rig.model.content as Content.Groups).groups.indexOfFirst { it.code == "il" }
        repeat(at) { rig.press(Key.DOWN) }
        rig.choose("Hide this list")
        assertTrue((rig.model.content as Content.Groups).groups.none { it.code == "il" })
        assertTrue(ListId.ALL.channels(BUNDLED, rig.store).none { BUNDLED.country(it).code == "il" })
        assertEquals(1, ListId.FAVORITES.channels(BUNDLED, rig.store).size)
        assertEquals(rig.israel.size, ListId.country("il").channels(BUNDLED, rig.store).size)
    }

    @Test fun `hidden menu entries are skipped`() = runTest {
        val rig = Rig(this)
        rig.store.hideSection("ALL", true)
        rig.model.start()
        rig.press(Key.LEFT, Key.DOWN)
        assertEquals(Section.COUNTRIES, rig.model.section)
    }

    @Test fun `right to left languages swap the side buttons`() = runTest {
        val rig = Rig(this)
        rig.store.language = "he"
        rig.model.start()
        rig.press(Key.RIGHT)
        assertEquals(Pane.NAV, rig.model.pane)
        rig.press(Key.LEFT)
        assertEquals(Pane.LIST, rig.model.pane)
        // Latin letters keep running from left to right.
        rig.press(Key.SEARCH, Key.RIGHT, Key.OK)
        assertEquals("b", rig.model.query)
        rig.press(Key.RIGHT)
        repeat(8) { rig.press(Key.RIGHT) }
        assertEquals(Pane.NAV, rig.model.pane)
    }

    @Test fun `the keyboard has the viewer's letters too`() = runTest {
        val rig = Rig(this)
        rig.store.language = "he"
        rig.model.start()
        rig.press(Key.SEARCH)
        val rows = rig.model.keyboard.rows
        repeat(rows.lastIndex) { rig.press(Key.DOWN) }
        repeat(rows.last().size - 1) { rig.press(Key.RIGHT) }
        rig.press(Key.OK)
        assertEquals("א", rig.model.keyboard.rows[0][0].name)
        for (letter in "צרפת") rig.model.type(letter.toString())
        advanceTimeBy(300)
        runCurrent()
        assertTrue(rig.model.results.isNotEmpty())
        assertTrue(rig.model.results.all { BUNDLED.country(it).code == "fr" || BUNDLED.languages(it).any { language -> language.code.startsWith("fr") } })
    }

    @Test fun `a surprise is another channel of the list`() = runTest {
        val rig = Rig(this)
        rig.model.start()
        rig.press(Key.OK, Key.RIGHT)
        rig.follow("Surprise me")
        assertTrue(rig.player.channel!!.id in rig.israel.drop(1).map { it.id })
    }

    @Test fun `up can mean the previous channel`() = runTest {
        val rig = Rig(this)
        rig.store.upIsNext = false
        rig.model.start()
        rig.press(Key.OK, Key.DOWN)
        advanceTimeBy(400)
        assertEquals(rig.israel[1].id, rig.player.channel!!.id)
    }
}
