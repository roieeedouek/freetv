package com.douek.freetv.data

import com.douek.freetv.BuildConfig
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * One client for everything, so that a channel whose address was checked a
 * moment ago already has an open connection when it is tuned to.
 */
object Net {
    const val USER_AGENT = "FreeTV/${BuildConfig.VERSION_NAME} (Android TV)"

    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .connectionPool(ConnectionPool(12, 2, TimeUnit.MINUTES))
            .dispatcher(Dispatcher().apply { maxRequestsPerHost = 8 })
            .build()
    }
}
