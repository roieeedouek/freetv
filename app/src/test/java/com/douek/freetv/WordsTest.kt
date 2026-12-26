package com.douek.freetv

import com.douek.freetv.ui.LANGUAGES
import com.douek.freetv.ui.Keyboard
import com.douek.freetv.ui.Names
import com.douek.freetv.ui.Words
import com.douek.freetv.ui.merge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

private val folders = LANGUAGES.associate { (tag, _) -> tag to if (tag == "en") "values" else "values-${if (tag == "he") "iw" else tag}" }

private fun texts(tag: String): Map<String, String> {
    val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        .parse(File("src/main/res/${folders[tag]}/strings.xml")).getElementsByTagName("string")
    return (0 until nodes.length).associate {
        nodes.item(it).attributes.getNamedItem("name").nodeValue to nodes.item(it).textContent.replace("\\'", "'").replace("\\n", "\n")
    }
}

/** The app's texts read straight from their files. */
class TextWords(tag: String) : Words {
    override val locale: Locale = Locale.forLanguageTag(tag)
    private val texts = texts(tag)
    private val names = R.string::class.java.fields.associate { it.getInt(null) to it.name }
    override fun text(id: Int, vararg args: Any): String = String.format(Locale.ROOT, texts.getValue(names.getValue(id)), *args)
}

class WordsTest {
    @Test fun `every language has every text with the same gaps`() {
        val gap = Regex("%\\d\\\$s")
        val english = texts("en") - "app_name"
        for ((tag, _) in LANGUAGES) {
            val own = texts(tag) - "app_name"
            assertEquals(tag, english.keys, own.keys)
            for ((key, text) in own) {
                assertTrue("$tag $key", text.isNotBlank())
                assertEquals("$tag $key", gap.findAll(english.getValue(key)).map { it.value }.toSet(), gap.findAll(text).map { it.value }.toSet())
                assertEquals("$tag $key", gap.replace(text, "").count { it == '%' }, 0)
            }
        }
    }

    @Test fun `countries and languages are named in the viewer's language`() {
        val names = Names(TextWords("fr"))
        fun country(code: String) = BUNDLED.countries.first { it.code == code }
        assertEquals("Allemagne", names.country(country("de")))
        assertEquals("Royaume-Uni", names.country(country("uk")))
        assertEquals("Films", names.category(BUNDLED.categories.first { it.code == "movies" }))
        // É sorts with e, not after z.
        val sorted = names.sorted(BUNDLED.countries) { names.country(it) }.map { names.country(it) }
        assertTrue(sorted.indexOf("Égypte") < sorted.indexOf("France"))
    }

    @Test fun `every category is translated`() {
        val names = Names(TextWords("ru"))
        for (group in BUNDLED.categories) assertTrue(group.code, names.category(group).any { it in 'а'..'я' })
    }

    @Test fun `keyboards fit their rows`() {
        for ((tag, _) in LANGUAGES) for (keyboard in Keyboard.forLanguage(tag)) {
            for (row in keyboard.rows.indices) assertTrue(keyboard.width(row) <= 10)
            assertEquals(10, keyboard.width(keyboard.rows.lastIndex))
        }
    }

    @Test fun `moving what is visible leaves the rest in place`() {
        assertEquals(listOf("c", "x", "a", "b", "y"), merge(listOf("a", "x", "b", "c", "y"), listOf("c", "a", "b")))
    }
}
