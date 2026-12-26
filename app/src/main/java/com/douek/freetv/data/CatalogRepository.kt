package com.douek.freetv.data

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.io.InputStream

class CatalogRepository(private val context: Context) {
    private val saved = File(context.filesDir, "catalog.tsv")

    /** The downloaded list, or the one built into the app if that is newer or the download is damaged. */
    suspend fun load(): Catalog = withContext(Dispatchers.IO) {
        try {
            if (saved.exists() && saved.lastModified() > installedAt()) return@withContext read(saved.inputStream())
        } catch (e: Exception) {
            Log.w(TAG, "saved list unreadable", e)
        }
        read(context.assets.open("catalog.tsv"))
    }

    suspend fun refresh(known: Catalog): Catalog = withContext(Dispatchers.Default) {
        val catalog = fetchCatalog(known, System.currentTimeMillis() / 1000) { url -> download(url) }
        withContext(Dispatchers.IO) {
            val fresh = File(context.filesDir, "catalog.new")
            fresh.writeText(catalog.write())
            if (!fresh.renameTo(saved)) throw IOException("couldn't save the channel list")
        }
        catalog
    }

    private suspend fun download(url: String): ByteArray = runInterruptible(Dispatchers.IO) {
        val request = Request.Builder().url(url).header("User-Agent", Net.USER_AGENT).build()
        Net.client.newCall(request).execute().use { answer ->
            if (answer.code == 404) throw MissingException(url)
            if (!answer.isSuccessful) throw IOException("tvgarden.world answered ${answer.code}")
            answer.body!!.bytes()
        }
    }

    // An app update may bring logos the saved list doesn't have.
    private fun installedAt() = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime

    private fun read(input: InputStream) = input.bufferedReader().useLines { Catalog.parse(it) }

    private companion object {
        const val TAG = "FreeTV"
    }
}
