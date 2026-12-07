package io.github.serhiikazarian.recorder

/** Arrivals at an end in three round trips, first card to last and back: last, first, last, first, last, first. */
private const val LEGS = 6

/** How fast those round trips must be, from the first arrival at the last card to the final one back. */
private const val ROUND_TRIPS_MS = 8_000L

/**
 * ⋮ > Tips' hidden turn (Serj): three quick round trips from the first card to the [last] and back. Told each page
 * the pager lands on, from the first, which it opens on.
 */
internal class RoundTrips(private val last: Int) {
    private val arrivals = ArrayDeque<Long>()

    /** The end last reached: the pager opens on the first card. */
    private var end = 0

    /** True once, as the third round trip comes back to the first card in time. */
    fun landed(page: Int, nowMs: Long): Boolean {
        if (last == 0 || (page != 0 && page != last) || page == end) return false
        end = page
        arrivals.addLast(nowMs)
        if (arrivals.size > LEGS) arrivals.removeFirst()
        val done = page == 0 && arrivals.size == LEGS && nowMs - arrivals.first() <= ROUND_TRIPS_MS
        if (done) arrivals.clear()
        return done
    }
}
