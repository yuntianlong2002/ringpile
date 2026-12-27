package md.thomas.openoura.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class HealthPlanTest {
    private val pst = { _: Double -> -8 * 3600.0 }
    private val now = 1_798_300_800L // 2026-12-26 08:00 in California
    private val from = now - 9 * 3600
    private val to = now - 3600

    private fun night(start: Long = from, end: Long = to, change: NightRow.() -> NightRow = { this }) = NightRow(
        startUnix = start.toDouble(), endUnix = end.toDouble(), hrvMs = 41.5, rhr = 52.0, spo2Mean = 96.4,
        breathRate = 14.2, stages = listOf(4, 2, 1), stagesFull = listOf(4, 2, 2, 1, 1, 3, 2, 4),
    ).change()

    private fun plan(
        nights: List<NightRow> = listOf(night()), days: Map<String, DailyStat> = emptyMap(), pulses: List<Sample> = emptyList(),
        hrv: List<Sample> = emptyList(), temp: List<Sample> = emptyList(), spo2: List<Sample> = emptyList(), since: Long = now / 3600 * 3600 - 30 * 86_400,
        clock: (Double) -> Double = pst, knownBody: Boolean = true, upTo: Long = now,
    ) = HealthPlan.of(
        Summary(nights = nights, activityDaily = days), Signals(raw(pulses), raw(hrv), raw(temp), raw(spo2)), since, clock, now, knownBody, upTo,
    )

    private fun raw(samples: List<Sample>) = samples.map { listOf(it.at, it.value) }

    private fun sent(plan: List<HealthEntry>) = plan.associate { it.id to HealthSent(it.kind, it.to, it.mark) }

    @Test
    fun `a night is a sleep with its stages and what was measured in it`() {
        val all = plan().associateBy { it.kind }
        assertEquals(setOf(HealthKind.SLEEP, HealthKind.HRV, HealthKind.RESTING_PULSE, HealthKind.OXYGEN, HealthKind.BREATHING), all.keys)
        val sleep = all.getValue(HealthKind.SLEEP)
        assertEquals(from to to, sleep.from to sleep.to)
        assertEquals(-8 * 3600, sleep.offsetFrom)
        assertEquals(listOf(4, 2, 1, 3, 2, 4), sleep.stages.map { it.code })
        assertEquals(from, sleep.stages.first().from)
        assertEquals(to, sleep.stages.last().to)
        assertTrue(sleep.stages.zipWithNext().all { (a, b) -> a.to == b.from })
        assertEquals(41.5, all.getValue(HealthKind.HRV).value, 0.0)
        assertEquals(to, all.getValue(HealthKind.HRV).from)
    }

    @Test
    fun `stages always lie in the night and never overlap`() {
        for (count in 2..400 step 7) for (length in listOf(60L, 1000L, 28_801L)) {
            val stages = HealthPlan.stages(List(count) { it % 5 }, 1000, 1000 + length)
            assertTrue(stages.all { it.from < it.to && it.from >= 1000 && it.to <= 1000 + length && it.code in 1..4 })
            assertTrue(stages.zipWithNext().all { (a, b) -> a.to <= b.from })
        }
        assertEquals(emptyList<HealthStage>(), HealthPlan.stages(listOf(2), 0, 100))
    }

    @Test
    fun `what Health Connect would refuse is left out and the rest still goes`() {
        val kinds = { n: NightRow -> plan(listOf(n)).map { it.kind }.toSet() }
        assertTrue(HealthKind.HRV !in kinds(night { copy(hrvMs = 260.0) }))
        assertTrue(HealthKind.SLEEP in kinds(night { copy(hrvMs = 260.0) }))
        assertTrue(HealthKind.OXYGEN !in kinds(night { copy(spo2Mean = Double.NaN) }))
        assertEquals(setOf(HealthKind.SLEEP), kinds(night { copy(hrvMs = null, rhr = 0.0, spo2Mean = null, breathRate = null) }))
        // Not over yet, backwards, longer than a day, or without times.
        for (bad in listOf(night(end = now + 60), night(start = to, end = from), night(start = to - 90_000), night { copy(startUnix = null) }))
            assertEquals(emptyList<HealthEntry>(), plan(listOf(bad)))
    }

    @Test
    fun `today counts up to now and other days are whole`() {
        val days = mapOf("2026-12-25" to DailyStat(steps = 8000.4, distanceM = 5600.0, activeKcal = 410.0), "2026-12-26" to DailyStat(steps = 300.0))
        val steps = plan(emptyList(), days).filter { it.kind == HealthKind.STEPS }
        assertEquals(listOf(86_400L, 8 * 3600L), steps.map { it.to - it.from })
        assertEquals(now, steps.last().to)
        assertEquals(steps[0].to, steps[1].from)
        assertEquals(emptyList<HealthEntry>(), plan(emptyList(), mapOf("2026-12-27" to DailyStat(steps = 5.0), "nonsense" to DailyStat(steps = 5.0))))
        assertEquals(emptyList<HealthEntry>(), plan(emptyList(), mapOf("2026-12-25" to DailyStat(steps = 0.0))))
    }

    @Test
    fun `calories wait for a weight`() {
        val days = mapOf("2026-12-25" to DailyStat(activeKcal = 410.0))
        assertEquals(1, plan(emptyList(), days).size)
        assertEquals(0, plan(emptyList(), days, knownBody = false).size)
    }

    @Test
    fun `a day is as long as the clock says when it changes`() {
        val change = 1_793_523_600L // 2026-11-01 02:00 summer time in California
        val clock = { at: Double -> if (at < change) -7 * 3600.0 else -8 * 3600.0 }
        val length = { d: String -> LocalDate.parse(d).let { HealthPlan.midnight(it.plusDays(1), clock) - HealthPlan.midnight(it, clock) } }
        assertEquals(24 * 3600L, length("2026-10-31"))
        assertEquals(25 * 3600L, length("2026-11-01"))
        assertEquals(24 * 3600L, length("2026-11-02"))
    }

    @Test
    fun `the pulse is one value a minute in a record for every hour`() {
        val hour = (now - 7200) / 3600 * 3600
        val samples = (0 until 7200 step 10).map { Sample(hour + it.toDouble(), 60.0 + it % 3) } +
            Sample(now + 50.0, 70.0) + Sample(hour + 5.0, 400.0)
        val got = plan(emptyList(), pulses = samples)
        assertEquals(listOf("ringpile.pulse.${hour / 3600}", "ringpile.pulse.${hour / 3600 + 1}"), got.map { it.id })
        assertTrue(got.all { it.pulses.size in 59..60 })
        for (e in got) {
            assertTrue(e.pulses.all { (at, bpm) -> at >= e.from && at < e.to && bpm in 60..62 })
            assertTrue(e.pulses.zipWithNext().all { (a, b) -> a.first < b.first })
            assertTrue(e.to <= now)
        }
    }

    @Test
    fun `only what is new or changed is sent again`() {
        val days = { steps: Double -> mapOf("2026-12-26" to DailyStat(steps = steps)) }
        val first = plan(days = days(300.0))
        assertEquals(first, HealthPlan.fresh(first, emptyMap()))
        assertEquals(emptyList<HealthEntry>(), HealthPlan.fresh(plan(days = days(300.0)), sent(first)))
        assertEquals(listOf(HealthKind.STEPS), HealthPlan.fresh(plan(days = days(900.0)), sent(first)).map { it.kind })
        // A night that went on is the same record, longer.
        val longer = plan(listOf(night(end = to + 600)))
        assertEquals(first.first().id, longer.first().id)
        assertNotEquals(first.first().mark, longer.first().mark)
    }

    @Test
    fun `a sleep that was none is taken back and older ones are left alone`() {
        val old = night(from - 30 * 86_400, to - 30 * 86_400)
        val nap = night(to + 600, to + 1800)
        val before = sent(plan(listOf(old, night(), nap), mapOf("2026-12-25" to DailyStat(steps = 10.0))))
        val gone = HealthPlan.gone(plan(listOf(old, night())), before)
        assertEquals(5, gone.size)
        assertTrue(gone.keys.all { it.endsWith(".${(to + 600) / 60}") })
        // The app's own history was lost and starts with last night: the old night stays there.
        assertTrue(HealthPlan.gone(plan(listOf(night())), before).keys.none { it.endsWith(".${(from - 30 * 86_400) / 60}") })
        assertEquals(emptyMap<String, HealthSent>(), HealthPlan.gone(emptyList(), before))
    }

    @Test
    fun `the list of what was sent reads back as itself`() {
        val sent = sent(plan(days = mapOf("2026-12-25" to DailyStat(steps = 10.0))))
        assertEquals(sent, HealthPlan.parse(HealthPlan.format(sent)))
        assertEquals(emptyMap<String, HealthSent>(), HealthPlan.parse(""))
        assertEquals(emptyMap<String, HealthSent>(), HealthPlan.parse("a b c\nid sleep notatime 1f\nid nothing 5 1f"))
    }

    @Test
    fun `a sleep the wearer told of is marked so`() {
        assertTrue(plan(listOf(night { copy(added = true) })).first { it.kind == HealthKind.SLEEP }.told)
    }

    @Test
    fun `HRV and oxygen go there as one reading every five minutes`() {
        val five = from / 300
        val hrv = (0 until 12).map { Sample(five * 300 + it * 300.0 + 10, 40.0 + it) } + Sample(five * 300 + 20.0, 400.0)
        val oxygen = listOf(95.0, 97.0, 96.0).mapIndexed { i, x -> Sample(five * 300 + i * 30.0, x) }
        val got = plan(hrv = hrv, spo2 = oxygen).groupBy { it.kind }
        val curve = got.getValue(HealthKind.HRV_CURVE)
        assertEquals((0 until 12).map { 40.0 + it }, curve.map { it.value })
        assertEquals("ringpile.hrvs.$five", curve.first().id)
        assertTrue(curve.all { it.from == it.to && it.from < now })
        assertEquals(listOf(96.0), got.getValue(HealthKind.OXYGEN_CURVE).map { it.value })
        // The night's own number is still there beside them.
        assertEquals(41.5, got.getValue(HealthKind.HRV).single().value, 0.0)
    }

    private fun warm(nights: List<NightRow>) = nights.flatMap { n ->
        (n.startUnix!!.toLong() until n.endUnix!!.toLong() step 30).map { Sample(it.toDouble(), 34.0 + it / 300 % 2 * 0.2) }
    }

    @Test
    fun `skin temperature is told against the nights before`() {
        val nights = (8 downTo 0).map { ago -> night(from - ago * 86_400L, to - ago * 86_400L) { copy(skinTemp = if (ago == 0) 35.5 else 35.0) } }
        val got = plan(nights, temp = warm(nights)).filter { it.kind == HealthKind.SKIN_TEMPERATURE }
        assertEquals(9, got.size)
        val last = got.last()
        assertEquals("ringpile.warmth.${from / 60}", last.id)
        assertTrue(last.warmth.all { (at, _) -> at >= last.from && at < last.to })
        assertTrue(last.warmth.zipWithNext().all { (a, b) -> a.first < b.first })
        // Half a degree over the usual, and the readings themselves can be had back from it.
        assertEquals(0.5, last.warmth.map { it.second }.average(), 0.02)
        assertEquals(34.1, last.warmth.map { it.second + last.value }.average(), 0.02)
        // The first has nothing to be told against.
        assertEquals(0.0, got.first().warmth.map { it.second }.average(), 0.02)
        // What was written does not change when a new night comes.
        val before = plan(nights.dropLast(1), temp = warm(nights.dropLast(1)))
        assertEquals(emptyList<HealthEntry>(), HealthPlan.fresh(before, sent(plan(nights, temp = warm(nights)))))
    }

    @Test
    fun `skin temperature stays while its night does`() {
        val nights = listOf(night(from - 86_400, to - 86_400), night())
        val before = sent(plan(nights, temp = warm(nights)))
        // The readings got too old: the first night began before them, and is not written cut short.
        val later = plan(nights, temp = warm(nights), since = from - 80_000)
        assertEquals(1, later.count { it.kind == HealthKind.SKIN_TEMPERATURE })
        assertEquals(emptyMap<String, HealthSent>(), HealthPlan.gone(later, before))
        // The night itself was none: then it goes with it.
        assertEquals(1, HealthPlan.gone(plan(nights.take(1), temp = warm(nights)), before).values.count { it.kind == HealthKind.SKIN_TEMPERATURE })
    }

    @Test
    fun `half a night waits until the night is over`() {
        val two = now - 6 * 3600 // two in the morning
        val half = night(two - 4 * 3600, two)
        val sleeps = { n: NightRow, upTo: Long -> plan(listOf(n), upTo = upTo).size }
        // Awake at two, read at once, after an hour, and just before five: not over yet.
        for (upTo in listOf(two + 60, two + 3600, two + 10_000)) assertEquals(0, sleeps(half, upTo))
        assertEquals(5, sleeps(half, two + 3 * 3600))
        // In the morning half an hour will do, told by when the ring was read and not by the time it is.
        assertEquals(0, sleeps(night(), to + 900))
        assertEquals(5, sleeps(night(), to + 1800))
        // What the wearer told is as they say.
        assertEquals(5, sleeps(half.copy(added = true), two + 60))
        // The nights before go there all the same.
        assertEquals(5, plan(listOf(night(from - 86_400, to - 86_400), half), upTo = two + 60).size)
    }

    @Test
    fun `a night that turned out longer or began later keeps its name`() {
        // As it happened: 21:29 to 02:09 was sent, and then it was 22:38 to 08:36.
        val first = plan(listOf(night(from - 5000, from + 11_000), night(from - 86_400, to - 86_400)))
        val before = sent(first)
        val after = HealthPlan.keepNames(plan(listOf(night(from, to), night(from - 86_400, to - 86_400))), before)
        assertEquals(first.map { it.id }.toSet(), after.map { it.id }.toSet())
        assertEquals(from to to, after.first { it.kind == HealthKind.SLEEP }.let { it.from to it.to })
        assertEquals(emptyMap<String, HealthSent>(), HealthPlan.gone(after, before))
        // And the next time it still does.
        val again = HealthPlan.keepNames(plan(listOf(night(from, to), night(from - 86_400, to - 86_400))), sent(after))
        assertEquals(emptyList<HealthEntry>(), HealthPlan.fresh(again, sent(after)))
    }

    @Test
    fun `going back to sleep does not take away what is there`() {
        val old = night(from - 86_400, to - 86_400)
        val before = sent(plan(listOf(old, night(from, to - 7200))))
        val onAgain = night(from + 600, to)
        val meanwhile = plan(listOf(old, onAgain), upTo = to + 60)
        assertEquals(5, meanwhile.size)
        assertEquals(emptyMap<String, HealthSent>(), HealthPlan.gone(meanwhile, before, listOf(onAgain)))
        assertEquals(before.keys, HealthPlan.keepNames(plan(listOf(old, onAgain)), before).map { it.id }.toSet())
    }

    @Test
    fun `two sleeps at once are one`() {
        // Both were there: 21:29 to 02:09 and 22:38 to 08:36.
        val part = night(from - 5000, from + 11_000)
        val nap = night(to - 86_400 + 20_000, to - 86_400 + 23_600)
        val before = sent(plan(listOf(nap, part)) + plan(listOf(night())))
        val now = plan(listOf(nap, part, night()))
        assertEquals(listOf(nap.startUnix!!.toLong(), from), now.filter { it.kind == HealthKind.SLEEP }.map { it.from }.sorted())
        assertEquals(5, HealthPlan.gone(now, before).size)
        // Nor does the part of it go there while the whole still waits.
        assertEquals(5, plan(listOf(nap, part, night()), upTo = to + 60).size)
        // Two that only touch are two.
        assertEquals(10, plan(listOf(night(from, from + 9000), night(from + 8900, to))).size)
    }

    @Test
    fun `one night made of two takes the place of both`() {
        val part = night(from - 5000, from + 11_000)
        val before = sent(plan(listOf(part)) + plan(listOf(night())))
        val whole = HealthPlan.keepNames(plan(listOf(night(from - 5000, to + 1600))), before)
        assertEquals(plan(listOf(part)).map { it.id }.toSet(), whole.map { it.id }.toSet())
        assertEquals(plan(listOf(night())).map { it.id }.toSet(), HealthPlan.gone(whole, before).keys)
    }

    @Test
    fun `a sleep apart from it gets a name of its own`() {
        val before = sent(plan(listOf(night())))
        val both = plan(listOf(night(), night(to + 300, to + 1500)))
        assertEquals(both, HealthPlan.keepNames(both, before))
        // One that split in two: one of them stays the record, and the other is new.
        val split = HealthPlan.keepNames(plan(listOf(night(from + 60, from + 9000), night(from + 12_000, to))), before)
        assertEquals(2, split.filter { it.kind == HealthKind.SLEEP }.map { it.id }.toSet().size)
        assertEquals(emptyMap<String, HealthSent>(), HealthPlan.gone(split, before))
    }
}
