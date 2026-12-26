package com.douek.freetv.data

import java.text.Normalizer

/** One channel. [country] and [languages] index into the [Catalog]; [categories] has a bit per category. */
class Channel(
    val id: String,
    val name: String,
    val country: Int,
    val categories: Int,
    val geoBlocked: Boolean,
    val languages: IntArray,
    val urls: List<String>,
    val logo: String,
    val userAgent: String,
    val referrer: String,
) {
    /** The name as search sees it. */
    val key: String by lazy(LazyThreadSafetyMode.PUBLICATION) { fold(name) }
}

/** The name kept together, so that "5 Live" stays that way among Hebrew or Arabic words. */
val Channel.title: String get() = "\u2068$name\u2069"

class Group(val code: String, val name: String) {
    var count = 0
        internal set
}

class Catalog(
    /** Seconds since 1970. */
    val fetched: Long,
    val countries: List<Group>,
    val languages: List<Group>,
    val categories: List<Group>,
    /** By name. */
    val channels: List<Channel>,
) {
    val byId: Map<String, Channel> = channels.associateBy { it.id }

    init {
        for (channel in channels) {
            countries[channel.country].count++
            for (language in channel.languages) languages[language].count++
            for (bit in categories.indices) if (channel.categories shr bit and 1 != 0) categories[bit].count++
        }
    }

    fun country(channel: Channel) = countries[channel.country]

    fun categories(channel: Channel): List<Group> = categories.filterIndexed { bit, _ -> channel.categories shr bit and 1 != 0 }

    fun languages(channel: Channel): List<Group> = channel.languages.map { languages[it] }

    /**
     * Channels whose name, country, language or category has every word, best
     * match first. [translate] gives a group's name in the viewer's language.
     */
    fun search(query: String, limit: Int = 200, translate: (Group) -> String = { it.name }): List<Channel> {
        val words = fold(query).split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()
        val groupHits = words.map { word ->
            fun hits(groups: List<Group>) =
                BooleanArray(groups.size) {
                    word.length >= 3 && (fold(groups[it].name).startsWith(word) || fold(translate(groups[it])).startsWith(word))
                }
            Triple(hits(countries), hits(languages), hits(categories))
        }
        fun score(channel: Channel, word: Int): Int {
            val at = channel.key.indexOf(words[word])
            if (at == 0) return 4
            if (at > 0 && channel.key.contains(" " + words[word])) return 3
            if (at > 0) return 2
            val (inCountry, inLanguage, inCategory) = groupHits[word]
            return when {
                inCountry[channel.country] -> 1
                channel.languages.any { inLanguage[it] } -> 1
                inCategory.indices.any { inCategory[it] && channel.categories shr it and 1 != 0 } -> 1
                else -> 0
            }
        }
        return channels.mapNotNull { channel ->
            var total = 0
            for (word in words.indices) {
                val points = score(channel, word)
                if (points == 0) return@mapNotNull null
                total += points
            }
            channel to total
        }.sortedByDescending { it.second }.take(limit).map { it.first }
    }

    /** The app's own file: one line per group and channel, so it reads fast on a TV. */
    fun write(): String = buildString(channels.size * 180) {
        append("freetv\t").append(FORMAT).append('\t').append(fetched).append('\n')
        for ((mark, groups) in listOf("C" to countries, "L" to languages, "G" to categories)) {
            for (group in groups) append(mark).append('\t').append(group.code).append('\t').append(group.name).append('\n')
        }
        for (it in channels) {
            append(it.id).append('\t').append(it.name).append('\t').append(it.country).append('\t')
            append(it.categories).append('\t').append(if (it.geoBlocked) '1' else '0').append('\t')
            it.languages.joinTo(this, ",")
            append('\t')
            it.urls.joinTo(this, " ")
            append('\t').append(it.logo).append('\t').append(it.userAgent).append('\t').append(it.referrer).append('\n')
        }
    }

    companion object {
        private const val FORMAT = 1

        /** Throws when the text isn't a whole list. */
        fun parse(lines: Sequence<String>): Catalog {
            val countries = ArrayList<Group>()
            val languages = ArrayList<Group>()
            val categories = ArrayList<Group>()
            val channels = ArrayList<Channel>(7000)
            var fetched = -1L
            for (line in lines) {
                if (line.isEmpty()) continue
                val field = line.split('\t')
                if (fetched < 0) {
                    require(field[0] == "freetv" && field[1].toInt() == FORMAT) { "not a channel list" }
                    fetched = field[2].toLong()
                    continue
                }
                if (field.size == 3) {
                    val group = Group(field[1], field[2])
                    when (field[0]) {
                        "C" -> countries += group
                        "L" -> languages += group
                        "G" -> categories += group
                    }
                    continue
                }
                channels += Channel(
                    id = field[0],
                    name = field[1],
                    country = field[2].toInt(),
                    categories = field[3].toInt(),
                    geoBlocked = field[4] == "1",
                    languages = if (field[5].isEmpty()) NONE else field[5].split(',').let { all -> IntArray(all.size) { all[it].toInt() } },
                    urls = field[6].split(' '),
                    logo = field[7],
                    userAgent = field[8],
                    referrer = field[9],
                )
            }
            require(channels.isNotEmpty()) { "empty channel list" }
            return Catalog(fetched, countries, languages, categories, channels)
        }

        private val NONE = IntArray(0)
    }
}

private val MARKS = Regex("\\p{Mn}+")

/** Lower case without accents, for searching and sorting. */
fun fold(text: String): String {
    val lower = text.lowercase()
    if (lower.all { it.code < 0x80 }) return lower
    return MARKS.replace(Normalizer.normalize(lower, Normalizer.Form.NFD), "")
        .replace('ı', 'i').replace('ø', 'o').replace('ł', 'l').replace("ß", "ss")
        .replace('أ', 'ا').replace('إ', 'ا').replace('آ', 'ا').replace('ё', 'е')
}

/** The flag emoji of a tvgarden country code. */
fun flag(code: String): String {
    val iso = if (code == "uk") "gb" else code
    if (iso.length != 2 || iso.any { it !in 'a'..'z' }) return ""
    return iso.map { String(Character.toChars(0x1F1E6 + (it - 'a'))) }.joinToString("")
}
