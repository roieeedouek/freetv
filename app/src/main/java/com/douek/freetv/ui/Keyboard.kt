package com.douek.freetv.ui

/** A key of the on-screen keyboard, [span] tenths of its width. */
class Cap(val name: String, val span: Int = 1) {
    companion object {
        const val SPACE = "space"
        const val ERASE = "erase"
        const val CLEAR = "clear"
        const val SPEAK = "speak"
        const val SCRIPT = "script"
    }
}

/** One script. [label] is what the key that switches to it says. */
class Keyboard(val label: String, letters: String, val rtl: Boolean = false, switchable: Boolean) {
    val rows: List<List<Cap>> =
        letters.chunked(10).map { row -> row.map { Cap(it.toString()) } } +
            listOf("1234567890".map { Cap(it.toString()) }) +
            listOf(
                if (switchable) listOf(Cap(Cap.SPACE, 2), Cap(Cap.ERASE, 2), Cap(Cap.CLEAR, 2), Cap(Cap.SPEAK, 2), Cap(Cap.SCRIPT, 2))
                else listOf(Cap(Cap.SPACE, 4), Cap(Cap.ERASE, 2), Cap(Cap.CLEAR, 2), Cap(Cap.SPEAK, 2)),
            )

    /** The key over cell [cell] of a row, and the cell it starts at. A short row's last key takes the rest. */
    fun at(row: Int, cell: Int): Pair<Cap, Int> {
        var start = 0
        for (cap in rows[row]) {
            if (cell < start + cap.span) return cap to start
            start += cap.span
        }
        return rows[row].last() to start - rows[row].last().span
    }

    fun width(row: Int) = rows[row].sumOf { it.span }

    companion object {
        private const val LATIN = "abcdefghijklmnopqrstuvwxyz"

        /** Latin comes first: nearly all channel names are written in it. */
        fun forLanguage(language: String): List<Keyboard> {
            val own = when (language) {
                "he", "iw" -> Keyboard("אבג", "אבגדהוזחטיכלמנסעפצקרשתךםןףץ", rtl = true, switchable = true)
                "ar" -> Keyboard("ابت", "ابتثجحخدذرزسشصضطظعغفقكلمنهويةى", rtl = true, switchable = true)
                "ru" -> Keyboard("АБВ", "абвгдежзийклмнопрстуфхцчшщъыьэюя", switchable = true)
                else -> null
            }
            return listOfNotNull(Keyboard("ABC", LATIN, switchable = own != null), own)
        }
    }
}
