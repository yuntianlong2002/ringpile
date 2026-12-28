package md.thomas.openoura.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NearnessTest {
    private fun hear(vararg at: Pair<Long, Int>, from: Nearness = Nearness()) =
        at.fold(from) { n, (ms, dbm) -> n.plus(Heard(ms, dbm)) }

    @Test
    fun `one stray reading moves nothing`() {
        val n = hear(0L to -80, 500L to -81, 1000L to -40, 1500L to -79, 2000L to -80)
        assertEquals(-80, n.now(2000))
        assertEquals(-79, n.best!!.dbm)
        // What Android does not know is no reading.
        assertEquals(n, hear(2500L to 127, from = n))
    }

    @Test
    fun `a first lucky reading is not the best there was`() {
        assertNull(hear(0L to -45, 400L to -80).best)
    }

    @Test
    fun `a ring that calls out seldom is still there, and then it is not`() {
        val n = hear(0L to -70)
        assertEquals(-70, n.now(9_000))
        assertNull(n.now(12_001))
        assertEquals(12_001L, n.quietMs(12_001))
        assertNull(Nearness().now(5))
        assertNull(Nearness().quietMs(5))
    }

    @Test
    fun `going nearer and going away`() {
        fun walk(from: Int, to: Int) = hear(*(0..24).map { it * 500L to from + (to - from) * it / 24 }.toTypedArray())
        assertEquals(Nearness.Trend.CLOSER, walk(-90, -50).trend(12_000))
        assertEquals(Nearness.Trend.FARTHER, walk(-50, -90).trend(12_000))
        assertEquals(Nearness.Trend.SAME, walk(-70, -69).trend(12_000))
        assertNull(hear(0L to -70, 500L to -60).trend(500))
    }

    @Test
    fun `the best stays when one goes on, until one starts over`() {
        val box = hear(0L to -60, 500L to -60, 1000L to -60)
        val next = hear(20_000L to -85, 20_500L to -85, 21_000L to -85, from = box)
        assertEquals(Heard(1000, -60), next.best)
        assertEquals(-85, next.now(21_000))
        assertEquals(-85, hear(30_000L to -85, 30_500L to -86, 31_000L to -85, from = next.again()).best!!.dbm)
        // A long search does not pile up.
        assertEquals(61, hear(*(0..500).map { it * 500L to -70 }.toTypedArray()).heard.size)
    }

    @Test
    fun `stronger is never said to be farther`() {
        val places = (-110..-30).map(Nearness::place)
        assertEquals(places.sortedByDescending { it.ordinal }, places)
        assertEquals(Nearness.Place.entries.reversed(), places.distinct())
        assertEquals(0f, Nearness.share(-110))
        assertEquals(1f, Nearness.share(-30))
    }

    @Test
    fun `ours is followed also when another is louder`() {
        val rings = mapOf("ours" to hear(0L to -90), "hers" to hear(0L to -50), "case" to hear(0L to -60))
        assertEquals("ours", Nearness.follow(rings, "ours", 1000))
        assertEquals("hers", Nearness.follow(rings, null, 1000))
        assertEquals("hers", Nearness.follow(rings - "ours", "ours", 1000))
        // Lost for the moment: still ours, unless another is there to be heard.
        assertEquals("ours", Nearness.follow(rings, "ours", 60_000))
        assertNull(Nearness.follow(emptyMap(), "ours", 0))
    }
}
