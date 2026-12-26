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
        clock: (Double) -> Double = pst, knownBody: Boolean = true,
    ) = HealthPlan.of(Summary(nights = nights, activityDaily = days), pulses, clock, now, knownBody)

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
}
