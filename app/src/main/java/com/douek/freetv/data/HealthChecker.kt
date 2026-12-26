package com.douek.freetv.data

import androidx.compose.runtime.mutableStateMapOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.IOException
import java.net.ConnectException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

enum class Health { OK, BLOCKED, OFFLINE }

/**
 * Quietly asks a channel's server for its playlist, so the guide can mark
 * channels that won't play. Timeouts say nothing: in tests about half of the
 * channels that timed out answered on the next try.
 */
class HealthChecker(private val scope: CoroutineScope, private val now: () -> Long = System::currentTimeMillis) {
    private val known = mutableStateMapOf<String, Health>()
    private val checkedAt = HashMap<String, Long>()
    private val gate = Semaphore(3)

    fun of(id: String): Health? = known[id]

    fun report(id: String, health: Health) {
        known[id] = health
        checkedAt[id] = now()
    }

    fun check(channel: Channel) {
        val last = checkedAt[channel.id]
        if (last != null && now() - last < FRESH_MS) return
        checkedAt[channel.id] = now()
        scope.launch {
            val health = gate.withPermit { withContext(Dispatchers.IO) { probe(channel) } }
            if (health != null) report(channel.id, health)
        }
    }

    private fun probe(channel: Channel): Health? {
        var worst: Health? = null
        for (url in channel.urls.take(3)) {
            when (val health = probe(channel, url)) {
                Health.OK -> return Health.OK
                null -> return null
                else -> if (worst != Health.BLOCKED) worst = health
            }
        }
        return worst
    }

    private fun probe(channel: Channel, url: String): Health? = try {
        val request = Request.Builder().url(url)
        headers(channel).forEach { (name, value) -> request.header(name, value) }
        quick.newCall(request.build()).execute().use { answer ->
            when {
                // Reading a little lets the connection be used again by the player.
                answer.isSuccessful -> { answer.peekBody(PEEK); Health.OK }
                else -> healthOf(answer.code)
            }
        }
    } catch (_: UnknownHostException) {
        null // the TV itself may be offline
    } catch (_: ConnectException) {
        Health.OFFLINE
    } catch (_: IOException) {
        null
    } catch (_: IllegalArgumentException) {
        Health.OFFLINE // not an address
    }

    private val quick by lazy { Net.client.newBuilder().callTimeout(8, TimeUnit.SECONDS).build() }

    companion object {
        private const val FRESH_MS = 20 * 60_000L
        private const val PEEK = 64L * 1024

        fun healthOf(httpCode: Int): Health? = when (httpCode) {
            401, 403, 451 -> Health.BLOCKED
            404, 410 -> Health.OFFLINE
            in 500..599 -> Health.OFFLINE
            else -> null
        }

        fun headers(channel: Channel): Map<String, String> = buildMap {
            put("User-Agent", channel.userAgent.ifEmpty { Net.USER_AGENT })
            if (channel.referrer.isNotEmpty()) put("Referer", channel.referrer)
        }
    }
}
