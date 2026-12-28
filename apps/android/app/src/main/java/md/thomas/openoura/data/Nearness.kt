package md.thomas.openoura.data

/** How strongly the ring was heard, in dBm: nearer to 0 is stronger. */
data class Heard(val atMs: Long, val dbm: Int)

/**
 * What a search for the ring makes of what it hears. One reading says little: they jump by ten
 * with a turn of the hand, so it is the middle of the last few that counts.
 */
data class Nearness(val heard: List<Heard> = emptyList(), val best: Heard? = null) {

    enum class Place(val title: String, val line: String) {
        HERE("Right here", "Within a hand's breadth or two. Look with your eyes now."),
        CLOSE("Very close", "About within reach. Go over each thing near you, slowly."),
        ROOM("Near", "Probably in this room, or inside something close by."),
        FAR("Some way off", "Try the next box, or the other side of the room."),
        FAINT("Barely there", "Far away, in another room, or behind metal."),
    }

    enum class Trend { CLOSER, SAME, FARTHER }

    fun plus(new: Heard): Nearness {
        // 127 is how Android says that it does not know.
        if (new.dbm >= 0 || new.dbm < -127) return this
        val kept = heard.filter { new.atMs - it.atMs <= KEPT_MS } + new
        val now = middle(kept, new.atMs) ?: return copy(heard = kept)
        // A best of one lucky reading would send one back to the wrong box.
        val enough = kept.count { new.atMs - it.atMs <= WINDOW_MS } >= 3
        val better = enough && (best == null || now > best.dbm)
        return Nearness(kept, if (better) Heard(new.atMs, now) else best)
    }

    /** The strength just now; null when nothing was heard for a while. */
    fun now(atMs: Long): Int? = middle(heard, atMs)

    fun quietMs(atMs: Long): Long? = heard.lastOrNull()?.let { atMs - it.atMs }

    /** Against a few seconds before; null while there is too little to tell. */
    fun trend(atMs: Long): Trend? {
        val now = now(atMs) ?: return null
        val before = heard.filter { atMs - it.atMs in (WINDOW_MS + 1)..(3 * WINDOW_MS) }.map { it.dbm }
        if (before.size < 2) return null
        val change = now - before.sorted()[before.size / 2]
        return if (change >= TELLING) Trend.CLOSER else if (change <= -TELLING) Trend.FARTHER else Trend.SAME
    }

    /** From here on only what comes next counts as the best: for the next box. */
    fun again(): Nearness = Nearness()

    companion object {
        const val WINDOW_MS = 4_000L
        const val KEPT_MS = 30_000L
        /** A change smaller than this is the air and not the way one went. */
        const val TELLING = 5

        private fun middle(heard: List<Heard>, atMs: Long): Int? {
            // A ring lying still speaks up seldom: then the last one has to do, for a while.
            val last = heard.lastOrNull()?.takeIf { atMs - it.atMs <= 3 * WINDOW_MS } ?: return null
            val recent = heard.filter { atMs - it.atMs <= WINDOW_MS }.ifEmpty { listOf(last) }.map { it.dbm }.sorted()
            return recent[recent.size / 2]
        }

        fun place(dbm: Int): Place = when {
            dbm >= -50 -> Place.HERE
            dbm >= -62 -> Place.CLOSE
            dbm >= -75 -> Place.ROOM
            dbm >= -88 -> Place.FAR
            else -> Place.FAINT
        }

        /** For a picture of it: 0 at the edge of hearing, 1 beside the phone. */
        fun share(dbm: Int): Float = ((dbm + 100) / 60f).coerceIn(0f, 1f)

        /** The ring to follow among those in the air: ours if it is there, else the strongest. */
        fun follow(rings: Map<String, Nearness>, mine: String?, atMs: Long): String? =
            mine?.takeIf { rings[it]?.now(atMs) != null }
                ?: rings.entries.filter { it.value.now(atMs) != null }.maxByOrNull { it.value.now(atMs)!! }?.key
                ?: mine?.takeIf { it in rings }
                ?: rings.entries.maxByOrNull { it.value.heard.lastOrNull()?.atMs ?: 0L }?.key
    }
}
