package com.douek.freetv

import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.speech.RecognizerIntent
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.SurfaceView
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.douek.freetv.data.CatalogRepository
import com.douek.freetv.data.HealthChecker
import com.douek.freetv.data.PictureShape
import com.douek.freetv.data.PreferencesShelf
import com.douek.freetv.data.Store
import com.douek.freetv.player.Phase
import com.douek.freetv.player.Tuner
import com.douek.freetv.ui.AndroidWords
import com.douek.freetv.ui.AppModel
import com.douek.freetv.ui.Corner
import com.douek.freetv.ui.Guide
import com.douek.freetv.ui.Key
import com.douek.freetv.ui.LocalLogos
import com.douek.freetv.ui.LocalWords
import com.douek.freetv.ui.Logos
import com.douek.freetv.ui.MenuPanel
import com.douek.freetv.ui.Pill
import com.douek.freetv.ui.Shell
import com.douek.freetv.ui.Tint
import com.douek.freetv.ui.Typed
import com.douek.freetv.ui.Watch
import com.douek.freetv.ui.Words
import com.douek.freetv.ui.loadFonts
import com.douek.freetv.ui.theme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.roundToInt

class MainActivity : ComponentActivity(), Shell {
    private lateinit var surface: SurfaceView
    private lateinit var root: FrameLayout
    private lateinit var tuner: Tuner
    private lateinit var catalogs: CatalogRepository
    private lateinit var store: Store
    private val words: Words by derivedStateOf { AndroidWords(this, store.language) }
    private var model: AppModel? = null
    private var refreshing: Job? = null
    private var okHeld = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(null)
        loadFonts(resources)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        surface = SurfaceView(this)
        val overlay = ComposeView(this)
        root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(surface, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT, Gravity.CENTER))
            addView(overlay, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        }
        setContentView(root)

        catalogs = CatalogRepository(this)
        store = Store(PreferencesShelf(getSharedPreferences("freetv", MODE_PRIVATE)), homeCountry())
        val health = HealthChecker(lifecycleScope)
        val logos = Logos(applicationContext)
        tuner = Tuner(applicationContext, lifecycleScope, store, health) { words }
        tuner.apply { attach(surface) }
        lifecycleScope.launch {
            val model = AppModel(catalogs.load(), store, tuner, health, this@MainActivity, lifecycleScope, { words })
            tuner.onFirstPicture = model::onFirstPicture
            tuner.onFailed = model::onFailed
            model.start()
            this@MainActivity.model = model
            fun colors() = Triple(theme(store.theme), store.blackBackground, store.colorfulSelection)
            colors().let { (theme, black, colorful) -> Tint.use(theme, black, colorful) }
            overlay.setContent {
                // Chosen in the app, so not always the direction Android has.
                val direction = if (words.rtl) LayoutDirection.Rtl else LayoutDirection.Ltr
                CompositionLocalProvider(LocalLayoutDirection provides direction, LocalWords provides words, LocalLogos provides logos) { Screen(model) }
            }
            followPicture(model)
            launch { snapshotFlow { colors() }.collect { (theme, black, colorful) -> Tint.use(theme, black, colorful) } }
            launch { snapshotFlow { tuner.phase }.collect { keepAwake(it in setOf(Phase.PLAYING, Phase.OPENING, Phase.BUFFERING)) } }
            delay(8_000) // the first channel comes first
            if (System.currentTimeMillis() / 1000 - model.catalog.fetched > 12 * 3600) refresh(quiet = true)
        }
    }

    @Composable
    private fun Screen(model: AppModel) {
        Box(Modifier.fillMaxSize()) {
            // The guide stays built while watching, so that Back shows it at once.
            Box(Modifier.fillMaxSize().shownWhen { !model.watching }) {
                Guide(model, hasPicture = { tuner.hasPicture }, active = { !model.watching })
            }
            if (model.watching) Watch(model, hasPicture = { tuner.hasPicture }, cues = { tuner.cues })
            if (model.typed.isNotEmpty()) Typed(model, Modifier.align(Alignment.TopEnd).padding(32.dp))
            model.menus.lastOrNull()?.let { MenuPanel(it, Modifier.align(Alignment.CenterEnd)) }
            if (model.toast.isNotEmpty()) Pill(model.toast, Modifier.align(Alignment.TopCenter).padding(top = 28.dp))
        }
    }

    private fun Modifier.shownWhen(shown: () -> Boolean) = layout { measurable, constraints ->
        val placeable = measurable.measure(constraints)
        layout(placeable.width, placeable.height) { if (shown()) placeable.place(0, 0) }
    }

    /** Puts the video where the interface leaves room for it. */
    private fun followPicture(model: AppModel) {
        lifecycleScope.launch {
            snapshotFlow { Frame(model.watching, tuner.aspect, store.shape, words.rtl) }.collect { (full, aspect, shape, rtl) ->
                val density = resources.displayMetrics.density
                val width = if (full) root.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels else (Corner.Width.value * density).roundToInt()
                val height = if (full) root.height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels else (Corner.Height.value * density).roundToInt()
                val left = when {
                    full -> 0
                    rtl -> (root.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels) - (Corner.X.value * density).roundToInt() - width
                    else -> (Corner.X.value * density).roundToInt()
                }
                val top = if (full) 0 else (Corner.Y.value * density).roundToInt()
                var w = width
                var h = height
                val wide = aspect > width.toFloat() / height
                if (aspect > 0 && !(full && shape == PictureShape.STRETCH)) {
                    if (wide == (full && shape == PictureShape.ZOOM)) w = (height * aspect).roundToInt() else h = (width / aspect).roundToInt()
                }
                surface.layoutParams = FrameLayout.LayoutParams(w, h, Gravity.TOP or Gravity.LEFT).apply {
                    leftMargin = left + (width - w) / 2
                    topMargin = top + (height - h) / 2
                }
            }
        }
    }

    private data class Frame(val full: Boolean, val aspect: Float, val shape: PictureShape, val rtl: Boolean)

    // ---- the remote ----

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val model = model
        val code = event.keyCode
        if (model == null) return super.dispatchKeyEvent(event)
        if (code in OK_KEYS) return pressOk(model, event)
        val key = KEYS[code]
        val digit = when (code) {
            in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> code - KeyEvent.KEYCODE_0
            in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> code - KeyEvent.KEYCODE_NUMPAD_0
            else -> -1
        }
        val letter = event.unicodeChar.takeIf { it > 0 }?.toChar()?.takeIf { it.isLetter() || it == ' ' }
        if (key == null && digit < 0 && letter == null) return super.dispatchKeyEvent(event)
        if (event.action == KeyEvent.ACTION_DOWN) {
            when {
                key != null -> if (event.repeatCount == 0 || key in REPEATING) model.press(key, held = event.repeatCount > 0)
                event.repeatCount > 0 -> {}
                digit >= 0 -> model.digit(digit)
                letter != null -> model.type(letter.toString())
            }
        }
        return true
    }

    /** OK acts when released, so that holding it can mean something else. */
    private fun pressOk(model: AppModel, event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            if (event.repeatCount == 0) okHeld = false
            if (!okHeld && event.eventTime - event.downTime >= HOLD_MS) {
                okHeld = true
                model.press(Key.HOLD_OK)
            }
        } else if (event.action == KeyEvent.ACTION_UP && !okHeld && !event.isCanceled) {
            if (event.eventTime - event.downTime >= HOLD_MS) model.press(Key.HOLD_OK) else model.press(Key.OK)
        }
        return true
    }

    // ---- life cycle ----

    override fun onStart() {
        super.onStart()
        tuner.resume()
    }

    override fun onStop() {
        tuner.suspend()
        super.onStop()
    }

    override fun onDestroy() {
        tuner.release()
        super.onDestroy()
    }

    private fun keepAwake(on: Boolean) {
        if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    // ---- Shell ----

    override fun exit() = finish()

    private val speech = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { model?.heard(it) }
    }

    private val speechIntent get() = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        // Nearly all channel names are in Latin letters.
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE, if (words.locale.language in setOf("es", "fr", "de", "pt")) words.locale.toLanguageTag() else "en-US")
        .putExtra(RecognizerIntent.EXTRA_PROMPT, words.text(R.string.say_something))

    override val canListen: Boolean get() = speechIntent.resolveActivity(packageManager) != null

    override fun listen() {
        try {
            speech.launch(speechIntent)
        } catch (_: ActivityNotFoundException) {
            model?.say(words.text(R.string.say_no_voice))
        }
    }

    override fun refreshCatalog() = refresh(quiet = false)

    private fun refresh(quiet: Boolean) {
        val model = model ?: return
        if (refreshing?.isActive == true) return
        if (!quiet) model.say(words.text(R.string.say_updating))
        refreshing = lifecycleScope.launch {
            try {
                val fresh = catalogs.refresh(model.catalog)
                model.replaceCatalog(fresh)
                if (!quiet) model.say(words.text(R.string.say_updated, fresh.channels.size))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("FreeTV", "channel list not updated", e)
                if (!quiet) model.say(words.text(R.string.say_update_failed))
            }
        }
    }

    private fun homeCountry(): String =
        Locale.getDefault().country.lowercase().let { if (it == "gb") "uk" else it }.ifEmpty { "us" }

    private companion object {
        const val HOLD_MS = 500L
        val OK_KEYS = setOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A)
        val REPEATING = setOf(Key.UP, Key.DOWN, Key.LEFT, Key.RIGHT, Key.CHANNEL_UP, Key.CHANNEL_DOWN, Key.REWIND, Key.FORWARD, Key.DELETE)
        val KEYS = mapOf(
            KeyEvent.KEYCODE_DPAD_UP to Key.UP,
            KeyEvent.KEYCODE_DPAD_DOWN to Key.DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT to Key.LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT to Key.RIGHT,
            KeyEvent.KEYCODE_BACK to Key.BACK,
            KeyEvent.KEYCODE_ESCAPE to Key.BACK,
            KeyEvent.KEYCODE_BUTTON_B to Key.BACK,
            KeyEvent.KEYCODE_MENU to Key.MENU,
            KeyEvent.KEYCODE_GUIDE to Key.GUIDE,
            KeyEvent.KEYCODE_TV_CONTENTS_MENU to Key.GUIDE,
            KeyEvent.KEYCODE_INFO to Key.INFO,
            KeyEvent.KEYCODE_SEARCH to Key.SEARCH,
            KeyEvent.KEYCODE_CHANNEL_UP to Key.CHANNEL_UP,
            KeyEvent.KEYCODE_PAGE_UP to Key.CHANNEL_UP,
            KeyEvent.KEYCODE_CHANNEL_DOWN to Key.CHANNEL_DOWN,
            KeyEvent.KEYCODE_PAGE_DOWN to Key.CHANNEL_DOWN,
            KeyEvent.KEYCODE_LAST_CHANNEL to Key.LAST,
            KeyEvent.KEYCODE_PROG_RED to Key.FAVORITE,
            KeyEvent.KEYCODE_BOOKMARK to Key.FAVORITE,
            KeyEvent.KEYCODE_PROG_GREEN to Key.LAST,
            KeyEvent.KEYCODE_PROG_YELLOW to Key.MENU,
            KeyEvent.KEYCODE_PROG_BLUE to Key.SEARCH,
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE to Key.PLAY_PAUSE,
            KeyEvent.KEYCODE_MEDIA_PLAY to Key.PLAY_PAUSE,
            KeyEvent.KEYCODE_MEDIA_PAUSE to Key.PLAY_PAUSE,
            KeyEvent.KEYCODE_MEDIA_STOP to Key.STOP,
            KeyEvent.KEYCODE_MEDIA_REWIND to Key.REWIND,
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD to Key.FORWARD,
            KeyEvent.KEYCODE_DEL to Key.DELETE,
        )
    }
}
