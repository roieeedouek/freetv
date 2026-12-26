package com.douek.freetv

import com.douek.freetv.data.CATEGORIES
import com.douek.freetv.data.Catalog
import com.douek.freetv.data.flag
import com.douek.freetv.data.fold
import com.douek.freetv.data.join
import com.douek.freetv.data.unzip
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.GZIPOutputStream

val BUNDLED: Catalog by lazy { File("src/main/assets/catalog.tsv").useLines { Catalog.parse(it) } }

class CatalogTest {
    @Test fun `the bundled list is whole`() {
        assertTrue(BUNDLED.channels.size > 5000)
        assertEquals(BUNDLED.channels.size, BUNDLED.byId.size)
        assertEquals(CATEGORIES.map { it.first }, BUNDLED.categories.map { it.code })
        assertTrue(BUNDLED.channels.all { channel -> channel.urls.isNotEmpty() && channel.urls.all { it.startsWith("http") } })
        assertTrue(BUNDLED.channels.count { it.logo.isNotEmpty() } > 4000)
        assertTrue(BUNDLED.countries.first { it.code == "il" }.count > 50)
    }

    @Test fun `writing and reading gives the same list`() {
        val again = Catalog.parse(BUNDLED.write().lineSequence())
        assertEquals(BUNDLED.write(), again.write())
        assertEquals(BUNDLED.fetched, again.fetched)
    }

    @Test fun `a damaged file is refused`() {
        assertThrows(Exception::class.java) { Catalog.parse(sequenceOf("")) }
        assertThrows(Exception::class.java) { Catalog.parse(sequenceOf("something else")) }
        assertThrows(Exception::class.java) { Catalog.parse(sequenceOf("freetv\t1\t5", "C\til\tIsrael")) }
        assertThrows(Exception::class.java) { Catalog.parse(BUNDLED.write().dropLast(60).lineSequence()) }
    }

    @Test fun `search puts names before countries`() {
        assertEquals("Kan 11", BUNDLED.search("kan 11").first().name)
        val france = BUNDLED.search("france 24")
        assertTrue(france.take(3).all { it.name.startsWith("France 24") })
        assertTrue(BUNDLED.search("israel news").any { BUNDLED.country(it).code == "il" })
        assertTrue(BUNDLED.search("zzzzqq").isEmpty())
        assertTrue(BUNDLED.search("  ").isEmpty())
    }

    @Test fun `accents and case don't matter`() {
        assertEquals("senal", fold("Señal"))
        assertEquals("lodz", fold("Łódź"))
        assertEquals("כאן", fold("כאן"))
    }

    @Test fun flags() {
        assertEquals("\uD83C\uDDEE\uD83C\uDDF1", flag("il"))
        assertEquals("\uD83C\uDDEC\uD83C\uDDE7", flag("uk"))
        assertEquals("", flag(""))
    }

    @Test fun `twice gzipped lists open`() {
        fun zip(bytes: ByteArray) = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(bytes) } }.toByteArray()
        assertEquals("[1]", unzip(zip(zip("[1]".toByteArray()))))
        assertEquals("[1]", unzip("[1]".toByteArray()))
    }

    private val small = Catalog.parse(
        sequenceOf(
            "freetv\t1\t5", "C\til\tIsrael", "L\theb\tHebrew", "G\tnews\tNews",
            "a\tOld name\t0\t1\t0\t0\thttps://a/1\thttps://logo\tAgent\thttps://ref",
        ),
    )

    private fun item(id: String, name: String, vararg urls: String) = JSONObject()
        .put("nanoid", id).put("name", name).put("stream_urls", JSONArray(urls.toList()))
        .put("languages", JSONArray(listOf("heb"))).put("country", "il").put("isGeoBlocked", false)

    private fun joined(all: List<JSONObject>, adult: Set<String> = emptySet()) = join(
        small, 9, JSONObject("""{"IL":{"country":"Israel"}}"""), JSONObject("""{"heb":{"name":"Hebrew"}}"""),
        JSONArray(all), adult, CATEGORIES.map { (slug, _) -> if (slug == "news") setOf("a") else emptySet() },
    )

    @Test fun `a fresh list keeps logos and drops what can't play`() {
        val fresh = joined(
            listOf(
                item("b", "Bee", "https://b/1", "bad address, https://x"), item("a", "New  name", "https://a/2"),
                item("y", "YouTube only"), item("x", "Adult", "https://x"), item("a", "Double", "https://a/3"),
            ),
            adult = setOf("x"),
        )
        assertEquals(listOf("Bee", "New name"), fresh.channels.map { it.name })
        val a = fresh.byId.getValue("a")
        assertEquals("https://logo", a.logo)
        assertEquals("Agent", a.userAgent)
        assertEquals("News", fresh.categories(a).joinToString { it.name })
        assertEquals("Israel", fresh.country(a).name)
        assertArrayEquals(intArrayOf(0), a.languages)
        assertEquals(listOf("https://b/1"), fresh.byId.getValue("b").urls)
    }

    @Test fun `half a list is refused`() {
        assertThrows(IOException::class.java) {
            join(BUNDLED, 9, JSONObject(), JSONObject(), JSONArray(listOf(item("a", "A", "https://a"))), emptySet(), emptyList())
        }
    }
}
