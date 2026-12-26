package com.douek.freetv.player

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.SystemClock
import android.util.Log
import android.view.SurfaceView
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import com.douek.freetv.R
import com.douek.freetv.ui.Words
import com.douek.freetv.data.Channel
import com.douek.freetv.data.Health
import com.douek.freetv.data.HealthChecker
import com.douek.freetv.data.Net
import com.douek.freetv.data.Store
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.roundToInt

/** Plays one live channel at a time with ExoPlayer. Main thread only. */
@OptIn(UnstableApi::class)
class Tuner(
    private val context: Context,
    private val scope: CoroutineScope,
    private val store: Store,
    private val health: HealthChecker,
    private val words: () -> Words,
) : TvPlayer {
    override var channel by mutableStateOf<Channel?>(null)
        private set
    override var phase by mutableStateOf(Phase.IDLE)
        private set
    override var message by mutableIntStateOf(0)
        private set
    override var quality by mutableStateOf("")
        private set
    override var source by mutableIntStateOf(0)
        private set
    override var behindLive by mutableIntStateOf(0)
        private set

    /** Width over height of the picture; 0 until known. */
    var aspect by mutableFloatStateOf(0f)
        private set
    /** False while the screen should stay black. */
    var hasPicture by mutableStateOf(false)
        private set
    var cues by mutableStateOf("")
        private set

    var onFirstPicture: (Channel) -> Unit = {}
    var onFailed: (Channel) -> Unit = {}

    private val leveler = Leveler()
    private var plan = SourcePlan(1)
    private var openedAt = 0L
    private var playingSince = 0L // 0: not playing
    private var bufferingSince = 0L
    @Volatile
    private var played = false
    private var liveOffset = C.TIME_UNSET
    private var waitingForNetwork = false
    private var suspended = false

    private val player: ExoPlayer = ExoPlayer.Builder(context, Renderers(context, leveler))
        .setLoadControl(
            DefaultLoadControl.Builder()
                // Show the picture as soon as there is a little; after a stall gather more.
                .setBufferDurationsMs(12_000, 40_000, 700, 2_500)
                // The app has a 192 MB heap on the TV; the default would take 130 MB of it.
                .setTargetBufferBytes(48 shl 20)
                .setPrioritizeTimeOverSizeThresholds(false)
                .build(),
        )
        .setAudioAttributes(
            AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
            /* handleAudioFocus= */ true,
        )
        .build()

    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            scope.launch { if (waitingForNetwork) retry() }
        }
    }

    init {
        player.addListener(Events())
        player.addAnalyticsListener(Quality())
        player.playWhenReady = true
        applySettings()
        connectivity.registerDefaultNetworkCallback(networkCallback)
        scope.launch { watch() }
    }

    fun attach(surface: SurfaceView) = player.setVideoSurfaceView(surface)

    override fun tune(channel: Channel) {
        this.channel = channel
        plan = SourcePlan(channel.urls.size)
        clearTrackChoices()
        open()
    }

    override fun retry() {
        val channel = channel ?: return
        plan = SourcePlan(channel.urls.size)
        open()
    }

    override fun useSource(index: Int) {
        plan.choose(index)
        open()
    }

    private fun open() {
        val channel = channel ?: return
        source = plan.source
        phase = Phase.OPENING
        message = 0
        quality = ""
        cues = ""
        hasPicture = false
        played = false
        waitingForNetwork = false
        behindLive = 0
        liveOffset = C.TIME_UNSET
        playingSince = 0
        bufferingSince = 0
        openedAt = SystemClock.elapsedRealtime()
        if (suspended) return
        val headers = HealthChecker.headers(channel)
        val http = OkHttpDataSource.Factory(Net.client)
            .setUserAgent(headers["User-Agent"])
            .setDefaultRequestProperties(headers - "User-Agent")
        val item = MediaItem.Builder()
            .setUri(channel.urls[source])
            // Never speed up or slow down to chase the live edge: it is audible.
            .setLiveConfiguration(MediaItem.LiveConfiguration.Builder().setMinPlaybackSpeed(1f).setMaxPlaybackSpeed(1f).build())
            .build()
        player.setMediaSource(
            HlsMediaSource.Factory(http).setLoadErrorHandlingPolicy(ErrorPolicy { played }).createMediaSource(item),
        )
        player.playWhenReady = true
        player.prepare()
    }

    override fun stop() {
        player.stop()
        player.clearMediaItems()
        channel = null
        phase = Phase.IDLE
        hasPicture = false
        cues = ""
    }

    /** The app left the screen: free the decoder for others. */
    fun suspend() {
        suspended = true
        player.stop()
    }

    fun resume() {
        if (!suspended) return
        suspended = false
        if (channel != null) retry()
    }

    fun release() {
        connectivity.unregisterNetworkCallback(networkCallback)
        player.release()
    }

    override fun togglePause() {
        when {
            phase == Phase.FAILED -> retry()
            player.playWhenReady -> {
                player.pause()
                if (phase == Phase.PLAYING || phase == Phase.BUFFERING) phase = Phase.PAUSED
            }
            else -> player.play()
        }
    }

    override fun skip(seconds: Int) {
        if (!played || !player.isCurrentMediaItemSeekable) return
        val end = player.duration.takeIf { it != C.TIME_UNSET } ?: return
        val to = player.currentPosition + seconds * 1000L
        if (to >= end - 10_000) goLive() else player.seekTo(to.coerceAtLeast(0))
    }

    override fun goLive() {
        player.seekToDefaultPosition()
        player.play()
        behindLive = 0
    }

    override fun applySettings() {
        leveler.enabled = store.evenVolume
        val height = store.maxHeight
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setMaxVideoSize(Int.MAX_VALUE, if (height == 0) Int.MAX_VALUE else height)
            .build()
    }

    private fun clearTrackChoices() {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .clearOverrides()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .build()
    }

    override fun audioTracks(): List<Choice> =
        choices(C.TRACK_TYPE_AUDIO).let { if (it.size > 1) it else emptyList() }

    override fun subtitles(): List<Choice> {
        val tracks = choices(C.TRACK_TYPE_TEXT)
        if (tracks.isEmpty()) return tracks
        val off = Choice(words().text(R.string.off), tracks.none { it.selected }) {
            cues = ""
            player.trackSelectionParameters =
                player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
        }
        return listOf(off) + tracks
    }

    private fun choices(type: Int): List<Choice> =
        player.currentTracks.groups.filter { it.type == type && it.isSupported }.mapIndexed { index, group ->
            val format = group.getTrackFormat(0)
            val language = format.language?.takeIf { it != "und" }?.let { Locale.forLanguageTag(it).getDisplayLanguage(words().locale) }
            val label = listOfNotNull(language, format.label?.takeIf { it != language }).distinct().joinToString(" · ")
            Choice(label.ifEmpty { words().text(R.string.track, index + 1) }, group.isSelected) { select(type, group) }
        }

    private fun select(type: Int, group: Tracks.Group) {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(type, false)
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, 0))
            .build()
    }

    /** Notices streams that never start, or stop without an error. */
    private suspend fun watch() {
        while (scope.isActive) {
            delay(500)
            val now = SystemClock.elapsedRealtime()
            if (suspended || waitingForNetwork) continue
            when (phase) {
                Phase.OPENING -> if (now - openedAt > START_LIMIT_MS) failed(Failure.TIMED_OUT)
                Phase.BUFFERING -> if (bufferingSince > 0 && now - bufferingSince > STALL_LIMIT_MS) {
                    Log.i(TAG, "stalled, opening again")
                    failed(Failure.TIMED_OUT)
                }
                Phase.PLAYING -> if (playingSince > 0 && now - playingSince > SETTLED_MS) plan.settled()
                else -> {}
            }
            if (phase == Phase.PLAYING || phase == Phase.PAUSED) updateLive()
        }
    }

    private fun updateLive() {
        val offset = player.currentLiveOffset
        if (offset == C.TIME_UNSET) return
        if (liveOffset == C.TIME_UNSET) liveOffset = offset
        behindLive = ((offset - liveOffset) / 1000).toInt().coerceAtLeast(0)
    }

    private fun failed(failure: Failure) {
        val channel = channel ?: return
        if (!online()) {
            player.stop()
            waitingForNetwork = true
            phase = Phase.OPENING
            message = R.string.wait_network
            return
        }
        // A channel that was just playing deserves another go whatever it said.
        if (plan.failed(definite = failure.definite && !played)) {
            Log.i(TAG, "${channel.name}: ${context.resources.getResourceEntryName(failure.text)}; trying source ${plan.source + 1}")
            open()
            return
        }
        Log.i(TAG, "${channel.name}: ${context.resources.getResourceEntryName(failure.text)}")
        player.stop()
        phase = Phase.FAILED
        message = failure.text
        quality = ""
        hasPicture = false
        failure.health?.let { health.report(channel.id, it) }
        onFailed(channel)
    }

    private fun online(): Boolean =
        connectivity.getNetworkCapabilities(connectivity.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true

    private inner class Events : Player.Listener {
        override fun onPlaybackStateChanged(state: Int) = update()
        override fun onIsPlayingChanged(isPlaying: Boolean) = update()
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) = update()

        private fun update() {
            if (phase == Phase.FAILED || phase == Phase.IDLE || waitingForNetwork) return
            val now = SystemClock.elapsedRealtime()
            when {
                player.playbackState == Player.STATE_READY && player.isPlaying -> {
                    if (playingSince == 0L) playingSince = now
                    bufferingSince = 0
                    if (!played) {
                        played = true
                        Log.i(TAG, "${channel?.name}: playing after ${now - openedAt} ms")
                        channel?.let {
                            health.report(it.id, Health.OK)
                            onFirstPicture(it)
                        }
                    }
                    phase = Phase.PLAYING
                }
                played && !player.playWhenReady -> {
                    phase = Phase.PAUSED
                    playingSince = 0
                }
                played && player.playbackState == Player.STATE_BUFFERING -> {
                    if (bufferingSince == 0L) bufferingSince = now
                    phase = Phase.BUFFERING
                    playingSince = 0
                }
                player.playbackState == Player.STATE_ENDED -> failed(Failure(R.string.fail_ended, true, null))
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                // Paused longer than the server keeps: carry on live.
                player.seekToDefaultPosition()
                player.prepare()
                return
            }
            Log.i(TAG, "${channel?.name}: ${error.errorCodeName} ${error.cause}")
            failed(Failure.of(error))
        }

        override fun onRenderedFirstFrame() {
            if (channel != null) hasPicture = true
        }

        override fun onVideoSizeChanged(size: VideoSize) {
            if (size.height == 0) return
            aspect = size.width * size.pixelWidthHeightRatio / size.height
            describe()
        }

        override fun onTracksChanged(tracks: Tracks) {
            // Sound without a picture still has to leave the "opening" screen.
            describe()
        }

        private fun describe() {
            // Not the picture size: after a change that is still the last channel's.
            val format = player.videoFormat ?: return
            val height = format.height.takeIf { it > 0 } ?: return
            val rate = format.frameRate.takeIf { it > 0 }?.roundToInt()
            quality = if (rate == null) "${height}p" else "${height}p · $rate fps"
        }

        override fun onCues(cueGroup: CueGroup) {
            cues = cueGroup.cues.mapNotNull { it.text }.joinToString("\n")
        }
    }

    /** Leaves a trace in the log of anything a viewer would have noticed. */
    private inner class Quality : AnalyticsListener {
        override fun onDroppedVideoFrames(eventTime: AnalyticsListener.EventTime, droppedFrames: Int, elapsedMs: Long) {
            Log.i(TAG, "${channel?.name}: dropped $droppedFrames frames in $elapsedMs ms")
        }

        override fun onAudioUnderrun(eventTime: AnalyticsListener.EventTime, bufferSize: Int, bufferSizeMs: Long, elapsedSinceLastFeedMs: Long) {
            Log.i(TAG, "${channel?.name}: sound ran out")
        }
    }

    private companion object {
        const val TAG = "FreeTV"
        const val START_LIMIT_MS = 12_000L
        const val STALL_LIMIT_MS = 12_000L
        const val SETTLED_MS = 30_000L
    }
}

@OptIn(UnstableApi::class)
private class Renderers(context: Context, private val leveler: Leveler) : DefaultRenderersFactory(context) {
    init {
        setEnableDecoderFallback(true)
    }

    override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink =
        DefaultAudioSink.Builder(context).setAudioProcessors(arrayOf(leveler)).build()
}

/** While opening, "forbidden" and "not found" are final; ExoPlayer would ask three more times. */
@OptIn(UnstableApi::class)
private class ErrorPolicy(private val played: () -> Boolean) : DefaultLoadErrorHandlingPolicy() {
    override fun getRetryDelayMsFor(info: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
        val code = (info.exception as? HttpDataSource.InvalidResponseCodeException)?.responseCode
        if (!played() && code != null && code in 400..499 && code != 408 && code != 429) return C.TIME_UNSET
        return super.getRetryDelayMsFor(info)
    }
}
