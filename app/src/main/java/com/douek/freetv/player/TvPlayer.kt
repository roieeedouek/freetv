package com.douek.freetv.player

import com.douek.freetv.data.Channel

enum class Phase { IDLE, OPENING, PLAYING, BUFFERING, PAUSED, FAILED }

class Choice(val label: String, val selected: Boolean, val choose: () -> Unit)

/** What the interface needs from the player. The properties are Compose state. */
interface TvPlayer {
    val channel: Channel?
    val phase: Phase
    /** Why it failed, or what it is waiting for: a string resource, or 0. */
    val message: Int
    /** "1080p · 50 fps", once known. */
    val quality: String
    val source: Int
    /** How far behind live, in seconds. */
    val behindLive: Int

    fun tune(channel: Channel)
    fun retry()
    fun stop()
    fun togglePause()
    fun skip(seconds: Int)
    fun goLive()
    fun useSource(index: Int)
    fun applySettings()

    fun audioTracks(): List<Choice>
    fun subtitles(): List<Choice>
}
