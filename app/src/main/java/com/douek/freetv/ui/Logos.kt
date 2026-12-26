package com.douek.freetv.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.douek.freetv.data.Channel
import com.douek.freetv.data.Net
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Cache
import okhttp3.Request
import java.io.File
import java.io.IOException
import kotlin.math.min

/** A small channel logo and the background it can be seen on. */
class Logo(val image: ImageBitmap, val backdrop: Color)

/** Downloads, shrinks and keeps channel logos. */
class Logos(context: Context) {
    private val memory = object : LruCache<String, Logo>(10 shl 20) {
        override fun sizeOf(key: String, value: Logo) = value.image.width * value.image.height * 4
    }
    private val missing = HashSet<String>()
    private val gate = Semaphore(4)
    private val client by lazy {
        Net.client.newBuilder()
            .cache(Cache(File(context.cacheDir, "logos"), 60L shl 20))
            // Logos hardly ever change, whatever their servers say about keeping them.
            .addNetworkInterceptor { chain ->
                val answer = chain.proceed(chain.request())
                if (!answer.isSuccessful) answer
                else answer.newBuilder().removeHeader("Pragma").header("Cache-Control", "public, max-age=2592000").build()
            }
            .build()
    }

    fun ready(url: String): Logo? = memory.get(url)

    suspend fun load(url: String): Logo? {
        memory.get(url)?.let { return it }
        if (url in missing) return null
        val logo = gate.withPermit { withContext(Dispatchers.IO) { runCatching { fetch(url) }.getOrNull() } }
        if (logo != null) memory.put(url, logo) else missing += url
        return logo
    }

    private fun fetch(url: String): Logo {
        val request = Request.Builder().url(url).header("User-Agent", Net.USER_AGENT).build()
        val bytes = client.newCall(request).execute().use { answer ->
            val body = answer.body
            if (!answer.isSuccessful || body == null || body.contentLength() > 4 shl 20) throw IOException("no logo")
            body.bytes()
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outWidth.toLong() * bounds.outHeight > 40_000_000) throw IOException("not a usable picture")
        val options = BitmapFactory.Options()
        options.inSampleSize = 1
        while (bounds.outWidth / (options.inSampleSize * 2) >= WIDTH && bounds.outHeight / (options.inSampleSize * 2) >= HEIGHT) {
            options.inSampleSize *= 2
        }
        val large = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: throw IOException("not a picture")
        val scale = min(1f, min(WIDTH / large.width.toFloat(), HEIGHT / large.height.toFloat()))
        val small = Bitmap.createScaledBitmap(
            large, (large.width * scale).toInt().coerceAtLeast(1), (large.height * scale).toInt().coerceAtLeast(1), true,
        )
        val backdrop = backdrop(small)
        small.prepareToDraw()
        return Logo(small.asImageBitmap(), backdrop)
    }

    private fun backdrop(bitmap: Bitmap): Color {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        val corners = intArrayOf(pixels.first(), pixels[bitmap.width - 1], pixels[pixels.size - bitmap.width], pixels.last())
        // A picture with its own background: carry that on to the edges.
        if (corners.all { it ushr 24 > 250 }) return Color(corners[0])
        var light = 0L
        var solid = 0
        for (pixel in pixels) {
            if (pixel ushr 24 < 128) continue
            light += ((pixel shr 16 and 255) * 3 + (pixel shr 8 and 255) * 6 + (pixel and 255)) / 10
            solid++
        }
        return if (solid > 0 && light / solid > 150) Color(0xFF2B2E38) else Color(0xFFF1EEE9)
    }

    private companion object {
        const val WIDTH = 200
        const val HEIGHT = 124
    }
}

val LocalLogos = staticCompositionLocalOf<Logos> { error("no logos") }

/** The channel's logo, or its initials while there is none. */
@Composable
fun LogoTile(channel: Channel, modifier: Modifier = Modifier, big: Boolean = false, active: () -> Boolean = { true }) {
    val logos = LocalLogos.current
    var logo by remember(channel.logo) { mutableStateOf(logos.ready(channel.logo)) }
    if (logo == null && channel.logo.isNotEmpty() && active()) {
        LaunchedEffect(channel.logo) {
            delay(180) // not for rows that just fly by
            logo = logos.load(channel.logo)
        }
    }
    val shown = logo
    Box(
        modifier.drawBehind {
            val corner = CornerRadius(6.dp.toPx())
            drawRoundRect(shown?.backdrop ?: Tint.Raised, cornerRadius = corner)
            if (shown != null) {
                val inset = 4.dp.toPx()
                val scale = min((size.width - 2 * inset) / shown.image.width, (size.height - 2 * inset) / shown.image.height)
                val width = shown.image.width * scale
                val height = shown.image.height * scale
                drawImage(
                    shown.image,
                    dstOffset = IntOffset(((size.width - width) / 2).toInt(), ((size.height - height) / 2).toInt()),
                    dstSize = IntSize(width.toInt(), height.toInt()),
                    filterQuality = FilterQuality.Medium,
                )
            }
        },
        contentAlignment = Alignment.Center,
    ) {
        if (shown == null) Label(remember(channel.id) { initials(channel.name) }, if (big) Type.Heading else Type.SmallBold, Tint.Quiet)
    }
}

internal fun initials(name: String): String {
    val words = name.split(' ', '-', '.').filter { it.isNotEmpty() && it[0].isLetterOrDigit() }
    return when {
        words.isEmpty() -> "TV"
        words[0].length <= 4 && words[0].all { it.isUpperCase() || it.isDigit() } -> words[0]
        else -> words.take(2).joinToString("") { it.take(1).uppercase() }
    }
}
