package com.douek.freetv.data

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.IOException
import java.util.zip.GZIPInputStream

/** tvgarden's category files and the names shown. Keep in step with tools/build_catalog.py. */
val CATEGORIES = listOf(
    "animation" to "Animation", "auto" to "Auto", "business" to "Business", "classic" to "Classic TV",
    "comedy" to "Comedy", "cooking" to "Cooking", "culture" to "Culture", "documentary" to "Documentary",
    "education" to "Education", "entertainment" to "Entertainment", "family" to "Family", "general" to "General",
    "kids" to "Kids", "legislative" to "Parliament", "lifestyle" to "Lifestyle", "movies" to "Movies",
    "music" to "Music", "news" to "News", "outdoor" to "Outdoor", "public" to "Public", "relax" to "Relax",
    "religious" to "Religious", "science" to "Science", "series" to "Series", "shop" to "Shopping",
    "sports" to "Sports", "top-news" to "Top news", "travel" to "Travel", "weather" to "Weather",
)

private const val ROOT = "https://tvgarden.world/api/tv/"

/**
 * Downloads every list from tvgarden.world and joins them. Logos and request
 * headers aren't in those lists, so they carry over from [known].
 */
suspend fun fetchCatalog(known: Catalog, now: Long, download: suspend (String) -> ByteArray): Catalog = coroutineScope {
    val gate = Semaphore(3) // the TV may be playing something meanwhile
    suspend fun text(file: String) = gate.withPermit { unzip(download("$ROOT$file.json")) }
    val countries = async { JSONObject(text("countries_metadata")) }
    val languages = async { JSONObject(text("languages_metadata")) }
    val adult = async { ids(JSONArray(text("categories/adult"))) }
    val all = async { JSONArray(text("categories/all")) }
    val members = CATEGORIES.map { (slug, _) ->
        async {
            // One category gone from the site must not lose the whole list.
            try {
                ids(JSONArray(text("categories/$slug")))
            } catch (_: MissingException) {
                emptySet()
            }
        }
    }
    join(known, now, countries.await(), languages.await(), all.await(), adult.await(), members.awaitAll())
}

/** The server answered that there is no such file. */
class MissingException(url: String) : IOException("$url is gone")

internal fun join(
    known: Catalog,
    now: Long,
    countryNames: JSONObject,
    languageNames: JSONObject,
    all: JSONArray,
    adult: Set<String>,
    members: List<Set<String>>,
): Catalog {
    val countries = LinkedHashMap<String, Int>()
    val languages = LinkedHashMap<String, Int>()
    val seen = HashSet<String>()
    val channels = ArrayList<Channel>(all.length())
    for (at in 0 until all.length()) {
        val item = all.getJSONObject(at)
        val id = item.optString("nanoid")
        val name = item.optString("name").replace(SPACES, " ").trim()
        // Channels that are only on YouTube have no stream, and a few addresses are garbage.
        val urls = strings(item.optJSONArray("stream_urls")).filter { it.startsWith("http") && !SPACES.containsMatchIn(it) }
        if (id.isEmpty() || name.isEmpty() || urls.isEmpty() || id in adult || !seen.add(id)) continue
        var bits = 0
        members.forEachIndexed { bit, ids -> if (id in ids) bits = bits or (1 shl bit) }
        val before = known.byId[id]
        channels += Channel(
            id = id,
            name = name,
            country = countries.getOrPut(item.optString("country").lowercase()) { countries.size },
            categories = bits,
            geoBlocked = item.optBoolean("isGeoBlocked"),
            languages = strings(item.optJSONArray("languages")).map { it.lowercase() }.distinct()
                .map { code -> languages.getOrPut(code) { languages.size } }.toIntArray(),
            urls = urls,
            logo = before?.logo.orEmpty(),
            userAgent = before?.userAgent.orEmpty(),
            referrer = before?.referrer.orEmpty(),
        )
    }
    // Half a list is worse than yesterday's.
    if (channels.size < known.channels.size / 2) throw IOException("the site's channel list looks incomplete")
    channels.sortBy { it.key }
    return Catalog(
        fetched = now,
        countries = countries.keys.map { code ->
            Group(code, countryNames.optJSONObject(code.uppercase())?.optString("country").orEmpty().ifEmpty { code.uppercase() })
        },
        languages = languages.keys.map { code ->
            Group(code, languageNames.optJSONObject(code)?.optString("name").orEmpty().ifEmpty { code })
        },
        categories = CATEGORIES.map { (slug, name) -> Group(slug, name) },
        channels = channels,
    )
}

private val SPACES = Regex("\\s+")

private fun ids(items: JSONArray): Set<String> =
    HashSet<String>().apply { for (at in 0 until items.length()) add(items.getJSONObject(at).optString("nanoid")) }

private fun strings(items: JSONArray?): List<String> =
    if (items == null) emptyList() else List(items.length()) { items.optString(it) }

/** The site stores its lists gzipped and may compress them again. */
internal fun unzip(body: ByteArray): String {
    var plain = body
    while (plain.size > 2 && plain[0] == 0x1f.toByte() && plain[1] == 0x8b.toByte()) {
        plain = GZIPInputStream(ByteArrayInputStream(plain)).use { it.readBytes() }
    }
    return plain.decodeToString()
}
