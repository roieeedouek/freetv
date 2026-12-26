package com.douek.freetv.player

import androidx.annotation.StringRes
import androidx.media3.common.ParserException
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.HttpDataSource
import com.douek.freetv.R
import com.douek.freetv.data.Health
import com.douek.freetv.data.HealthChecker
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/** [definite]: trying the same address again is pointless. */
class Failure(@StringRes val text: Int, val definite: Boolean, val health: Health?) {
    companion object {
        val TIMED_OUT = Failure(R.string.fail_timeout, definite = false, health = null)

        fun of(error: PlaybackException): Failure {
            val causes = generateSequence<Throwable>(error) { it.cause }.take(8).toList()
            causes.filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()?.let { answer ->
                val health = HealthChecker.healthOf(answer.responseCode)
                return when (health) {
                    Health.BLOCKED -> Failure(R.string.fail_blocked, true, health)
                    Health.OFFLINE -> Failure(R.string.fail_offline, answer.responseCode < 500, health)
                    else -> Failure(R.string.fail_server, false, null)
                }
            }
            return when {
                causes.any { it is UnknownHostException } -> Failure(R.string.fail_address, true, Health.OFFLINE)
                causes.any { it is SocketTimeoutException } -> TIMED_OUT
                causes.any { it is ConnectException } -> Failure(R.string.fail_down, true, Health.OFFLINE)
                causes.any { it is SSLException } -> Failure(R.string.fail_insecure, true, Health.OFFLINE)
                causes.any { it is ParserException } -> Failure(R.string.fail_no_picture, true, Health.OFFLINE)
                error.errorCode in 4000..4999 -> Failure(R.string.fail_decode, true, null)
                error.errorCode in 6000..6999 -> Failure(R.string.fail_encrypted, true, Health.BLOCKED)
                else -> Failure(R.string.fail_broke, false, null)
            }
        }
    }
}
