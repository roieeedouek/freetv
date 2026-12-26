package com.douek.freetv.player

/** Decides which of a channel's addresses to try after one fails. */
class SourcePlan(private val sources: Int) {
    var source = 0
        private set
    private val strikes = IntArray(sources)

    /**
     * Moves on after a failure; false when nothing is left to try. A [definite]
     * answer such as "forbidden" counts double: asking again won't change it.
     */
    fun failed(definite: Boolean): Boolean {
        strikes[source] += if (definite) 2 else 1
        val next = (1..sources).map { (source + it) % sources }.filter { strikes[it] < 2 }.minByOrNull { strikes[it] }
        if (next != null) source = next
        return next != null
    }

    fun choose(source: Int) {
        this.source = source
        strikes.fill(0)
    }

    /** It has been playing well: earlier trouble no longer counts. */
    fun settled() = strikes.fill(0)
}
