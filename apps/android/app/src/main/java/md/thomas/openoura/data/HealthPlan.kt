package md.thomas.openoura.data

import java.time.LocalDate
import java.util.Locale
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * The kinds of record this app hands to Health Connect. HRV and oxygen go there twice: a night's one
 * number at waking, which is what most apps show for a day, and the readings it was made of.
 */
enum class HealthKind {
    SLEEP, HRV, HRV_CURVE, RESTING_PULSE, PULSE, OXYGEN, OXYGEN_CURVE, BREATHING, SKIN_TEMPERATURE, STEPS, DISTANCE, CALORIES;

    /** Readings through the day or night. They only go back so far, and so does what is remembered of them. */
    val isReadings: Boolean get() = this == PULSE || this == HRV_CURVE || this == OXYGEN_CURVE
}

/** One stretch of a night: from and to in unix seconds, and 1 deep, 2 light, 3 REM, 4 awake. */
data class HealthStage(val from: Long, val to: Long, val code: Int)

/**
 * One record as it should stand in Health Connect. [id] names the same thing in every export, so
 * that a later one replaces it. [offsetFrom] and [offsetTo] are what the wearer's clock was off
 * from UTC, in seconds. A single moment has [from] equal to [to].
 */
data class HealthEntry(
    val kind: HealthKind,
    val id: String,
    val from: Long,
    val to: Long,
    val offsetFrom: Int,
    val offsetTo: Int,
    val value: Double = 0.0,
    val stages: List<HealthStage> = emptyList(),
    val pulses: List<Pair<Long, Int>> = emptyList(),
    /** Skin temperature: when, and how far from [value], which is the wearer's usual, in °C. */
    val warmth: List<Pair<Long, Double>> = emptyList(),
    /** Told by the wearer and not measured. */
    val told: Boolean = false,
) {
    /** Changes when anything in the record does. */
    val mark: String get() = Integer.toHexString(copy(id = "").hashCode())
}

/** What was handed over before: enough to tell what is new, and what is no longer so. */
data class HealthSent(val kind: HealthKind, val to: Long, val mark: String)

/**
 * Works out what belongs in Health Connect. Nothing of Android is in here, so all of it is tested.
 *
 * One value outside what Health Connect takes would have a whole batch refused, so such values are
 * left out here, one by one.
 */
object HealthPlan {
    private const val DAY = 86_400L
    private const val HOUR = 3_600L
    private const val MINUTE = 60.0
    private const val FIVE = 300L

    /** The usual skin temperature: the middle of up to so many nights before, and of no fewer than so many. */
    private const val USUAL_MOST = 30
    private const val USUAL_LEAST = 5

    /** Kinds that belong to a night, and go when the night turns out to be none. */
    private val OF_A_NIGHT = setOf(
        HealthKind.SLEEP, HealthKind.HRV, HealthKind.RESTING_PULSE, HealthKind.OXYGEN, HealthKind.BREATHING, HealthKind.SKIN_TEMPERATURE,
    )

    /**
     * [readings] has every single one [since] a moment (unix) on a whole hour; what is older is not
     * in there, so nothing can be said about it. [upTo] is how far the ring has been read: a night
     * that may not be over by then is left out ([mayGoOn]). [clock] gives the seconds the wearer's clock was off from UTC at a moment. Calories need a
     * [knownBody]: with a guessed weight they are nobody's.
     */
    fun of(
        s: Summary, readings: Signals, since: Long, clock: (Double) -> Double, now: Long, knownBody: Boolean, upTo: Long = now,
    ): List<HealthEntry> {
        val nights = apart(s.nights).filterNot { mayGoOn(it, clock, upTo) }
        return nights.flatMap { night(it, clock, now) } +
            warmth(nights, samples(readings.temp, 25.0..42.0, now), since, clock, now) +
            s.activityDaily.entries.sortedBy { it.key }.flatMap { (day, stat) -> day(day, stat, clock, now, knownBody) } +
            pulse(samples(readings.hr, 25.0..250.0, now), clock) +
            curve(HealthKind.HRV_CURVE, "hrvs", samples(readings.hrv, 1.0..200.0, now), clock) +
            curve(HealthKind.OXYGEN_CURVE, "spo2s", samples(readings.spo2, 50.0..100.0, now), clock)
    }

    /**
     * Nobody sleeps twice at once. The core makes one night of what overlaps, except where the ring's
     * clock started anew in between; then the longer one stands for one that lies mostly in it.
     */
    fun apart(nights: List<NightRow>): List<NightRow> {
        fun NightRow.span() = (startUnix?.takeIf { it.isFinite() } ?: 0.0) to (endUnix?.takeIf { it.isFinite() } ?: 0.0)
        val kept = ArrayList<NightRow>()
        for (night in nights.sortedByDescending { it.span().let { (from, to) -> to - from } }) {
            val (from, to) = night.span()
            if (kept.none { minOf(it.span().second, to) - maxOf(it.span().first, from) > (to - from) / 2 }) kept += night
        }
        return nights.filter { n -> kept.any { it === n } }
    }

    /**
     * Whether the sleeper may only have been awake for a while. A sync at two in the morning finds a
     * night that ends at two, and other apps keep the half night they were given. So it has to have been
     * over for half an hour when the ring was last read, and for three hours between 20 and 5 o'clock.
     */
    fun mayGoOn(night: NightRow, clock: (Double) -> Double, upTo: Long): Boolean {
        val end = night.endUnix?.takeIf { it.isFinite() } ?: return false
        if (night.added) return false
        val hour = Math.floorMod(floor(upTo + clock(upTo.toDouble())).toLong(), DAY) / HOUR
        return upTo - end < if (hour >= 20 || hour < 5) 3.0 * HOUR else HOUR / 2.0
    }

    /**
     * The same night under the name it was sent by. Its beginning can still move when the ring tells
     * more, and an app that reads Health Connect follows a record that changed better than one that
     * went and another that came.
     */
    fun keepNames(plan: List<HealthEntry>, sent: Map<String, HealthSent>): List<HealthEntry> {
        val ids = plan.mapTo(HashSet()) { it.id }
        val free = sent.filter { (id, it) -> it.kind == HealthKind.SLEEP && id !in ids }.toMutableMap()
        val names = HashMap<String, String>()
        for (sleep in plan) {
            if (sleep.kind != HealthKind.SLEEP || sleep.id in sent) continue
            fun shared(id: String, it: HealthSent): Long {
                val began = name(id).toLongOrNull() ?: return 0L
                return minOf(it.to, sleep.to) - maxOf(began * 60, sleep.from)
            }
            val id = free.entries.maxByOrNull { shared(it.key, it.value) }?.takeIf { shared(it.key, it.value) > 0 }?.key ?: continue
            names[name(sleep.id)] = name(id)
            free -= id
        }
        return plan.map { e ->
            val kept = names[name(e.id)]?.takeIf { e.kind in OF_A_NIGHT } ?: return@map e
            e.copy(id = e.id.substringBeforeLast('.') + "." + kept)
        }
    }

    /** What stands after the last dot: the minute a night began. */
    private fun name(id: String) = id.substringAfterLast('.')

    /** Straight from the core, in its own units: [Signals.of] turns degrees into what the screen shows. */
    private fun samples(pairs: List<List<Double>>, within: ClosedFloatingPointRange<Double>, now: Long): List<Sample> =
        pairs.filter { it.size == 2 && it[0].isFinite() && it[1].isFinite() && it[1] in within && it[0] < now - 1 }.map { Sample(it[0], it[1]) }

    /** One record for every five minutes with a reading: the middle one, at the time of the first. */
    private fun curve(kind: HealthKind, what: String, samples: List<Sample>, clock: (Double) -> Double): List<HealthEntry> =
        inFives(samples).map { (five, at, value) ->
            val off = clock(at.toDouble()).roundToInt()
            HealthEntry(kind, "ringpile.$what.$five", at, at, off, off, value = value)
        }

    private fun inFives(samples: List<Sample>): List<Triple<Long, Long, Double>> =
        samples.groupBy { floor(it.at / FIVE).toLong() }.toSortedMap().map { (five, inIt) ->
            Triple(five, inIt.minOf { it.at }.toLong(), middle(inIt.map { it.value }))
        }

    private fun middle(values: List<Double>): Double = values.sorted().let { (it[it.size / 2] + it[(it.size - 1) / 2]) / 2 }

    private fun hundredths(x: Double) = (x * 100).roundToLong() / 100.0

    /**
     * How warm the skin was through each night, as steps away from the wearer's usual. What is usual
     * comes from the nights before only, so that a night never changes once it is written. Until there
     * are enough of them the night is its own usual, and says how it went but not whether it was warm.
     */
    private fun warmth(nights: List<NightRow>, samples: List<Sample>, since: Long, clock: (Double) -> Double, now: Long): List<HealthEntry> {
        val before = ArrayList<Double>()
        val out = ArrayList<HealthEntry>()
        for (night in nights.filter { it.startUnix != null }.sortedBy { it.startUnix }) {
            val sleep = night(night, clock, now).firstOrNull() ?: continue
            val typical = night.skinTemp?.takeIf { it.isFinite() }
            val usual = before.takeLast(USUAL_MOST).takeIf { it.size >= USUAL_LEAST }?.let(::middle)
            if (typical != null) before += typical
            // One that began before the readings do would be written cut short.
            if (sleep.from < since) continue
            val curve = inFives(samples.filter { it.at >= sleep.from && it.at < sleep.to })
                .map { (_, at, value) -> at.coerceAtLeast(sleep.from) to value }
            if (curve.size < 2) continue
            val off = if (usual != null && typical != null) typical - usual else 0.0
            val base = hundredths(middle(curve.map { it.second }) - off)
            out += sleep.copy(
                kind = HealthKind.SKIN_TEMPERATURE, id = sleep.id.replace(".sleep.", ".warmth."), value = base,
                stages = emptyList(), told = false, warmth = curve.map { (at, c) -> at to hundredths(c - base) },
            )
        }
        return out
    }

    private fun night(night: NightRow, clock: (Double) -> Double, now: Long): List<HealthEntry> {
        val from = night.startUnix?.takeIf { it.isFinite() }?.roundToLong() ?: return emptyList()
        val to = night.endUnix?.takeIf { it.isFinite() }?.roundToLong() ?: return emptyList()
        // A night that ends later than now, or lasts more than a day, is a clock gone wrong.
        if (from <= 0 || to <= from || to > now || to - from > DAY) return emptyList()
        // Named by when it began and not by the ring's own counter, which starts anew after a reset.
        val name = (from / 60).toString()
        val offFrom = clock(from.toDouble()).roundToInt()
        val offTo = clock(to.toDouble()).roundToInt()

        fun atWaking(kind: HealthKind, what: String, value: Double?, within: ClosedFloatingPointRange<Double>) =
            value?.takeIf { it.isFinite() && it in within }?.let {
                HealthEntry(kind, "ringpile.$what.$name", to, to, offTo, offTo, value = it)
            }

        val codes = night.stagesFull?.takeIf { it.size > 1 } ?: night.stages.orEmpty()
        return listOfNotNull(
            HealthEntry(
                HealthKind.SLEEP, "ringpile.sleep.$name", from, to, offFrom, offTo,
                stages = stages(codes, from, to), told = night.added,
            ),
            atWaking(HealthKind.HRV, "hrv", night.hrvMs, 1.0..200.0),
            atWaking(HealthKind.RESTING_PULSE, "rhr", night.rhr, 20.0..250.0),
            atWaking(HealthKind.OXYGEN, "spo2", night.spo2Mean, 50.0..100.0),
            atWaking(HealthKind.BREATHING, "breath", night.breathRate, 4.0..60.0),
        )
    }

    /** Codes that cover the night evenly, as stretches that touch and never overlap. */
    fun stages(codes: List<Int>, from: Long, to: Long): List<HealthStage> {
        if (codes.size < 2) return emptyList()
        val each = (to - from).toDouble() / codes.size
        fun at(i: Int) = if (i == codes.size) to else from + (i * each).roundToLong()
        val out = ArrayList<HealthStage>()
        var i = 0
        while (i < codes.size) {
            var j = i + 1
            while (j < codes.size && codes[j] == codes[i]) j++
            if (codes[i] in 1..4 && at(j) > at(i)) out += HealthStage(at(i), at(j), codes[i])
            i = j
        }
        return out
    }

    private fun day(day: String, stat: DailyStat, clock: (Double) -> Double, now: Long, knownBody: Boolean): List<HealthEntry> {
        val date = runCatching { LocalDate.parse(day) }.getOrNull() ?: return emptyList()
        val from = midnight(date, clock)
        // Today is still going on, and Health Connect takes nothing from the future.
        val to = minOf(midnight(date.plusDays(1), clock), now)
        if (to <= from) return emptyList()
        val offFrom = clock(from.toDouble()).roundToInt()
        val offTo = clock(to.toDouble()).roundToInt()
        fun total(kind: HealthKind, what: String, value: Double?, most: Double) =
            value?.takeIf { it.isFinite() && it >= 1 && it <= most }?.let {
                HealthEntry(kind, "ringpile.$what.$day", from, to, offFrom, offTo, value = it)
            }
        return listOfNotNull(
            total(HealthKind.STEPS, "steps", stat.steps, 1_000_000.0),
            total(HealthKind.DISTANCE, "distance", stat.distanceM, 1_000_000.0),
            total(HealthKind.CALORIES, "kcal", stat.activeKcal.takeIf { knownBody }, 20_000.0),
        )
    }

    /** When a day began on the wearer's clock, also when the clocks change on it. */
    fun midnight(date: LocalDate, clock: (Double) -> Double): Long {
        val asUtc = date.toEpochDay() * DAY
        val guess = asUtc - clock(asUtc.toDouble()).roundToLong()
        return asUtc - clock(guess.toDouble()).roundToLong()
    }

    /** One value a minute, their median, in one record for every hour. */
    private fun pulse(samples: List<Sample>, clock: (Double) -> Double): List<HealthEntry> =
        Timeline.thinned(samples, MINUTE)
            .groupBy { floor(it.at / HOUR).toLong() }
            .map { (hour, inIt) ->
                val pulses = inIt.map { it.at.toLong() to it.value.roundToInt() }.distinctBy { it.first }
                val from = pulses.first().first
                // A record has to last: one second past its last value.
                val to = pulses.last().first + 1
                HealthEntry(
                    HealthKind.PULSE, "ringpile.pulse.$hour", from, to,
                    clock(from.toDouble()).roundToInt(), clock(to.toDouble()).roundToInt(), pulses = pulses,
                )
            }

    /** What Health Connect does not have yet, or not like this. */
    fun fresh(plan: List<HealthEntry>, sent: Map<String, HealthSent>): List<HealthEntry> =
        plan.filter { sent[it.id]?.mark != it.mark }

    /**
     * What was handed over and is no longer so: a sleep the wearer took back, or one that turned out
     * to have begun at another time. Only from the first night in [plan] on. What is older stays, or
     * an app that lost its history would take it from Health Connect as well. And what was sent of a
     * night that is [held], since the sleeper went back to sleep, stays until the rest is there.
     */
    fun gone(plan: List<HealthEntry>, sent: Map<String, HealthSent>, held: List<NightRow> = emptyList()): Map<String, HealthSent> {
        val since = plan.filter { it.kind == HealthKind.SLEEP }.minOfOrNull { it.from } ?: return emptyMap()
        val now = plan.mapTo(HashSet()) { it.id }
        // Its readings may be too old to be in the plan while the night still is: then it stays.
        fun nightStands(id: String) = id.replace(".warmth.", ".sleep.") in now
        fun isHeld(id: String, it: HealthSent) = held.any { night ->
            it.to > (night.startUnix ?: return@any false) && (name(id).toLongOrNull() ?: return@any false) * 60 < (night.endUnix ?: return@any false)
        }
        return sent.filter { (id, it) ->
            it.kind in OF_A_NIGHT && !isHeld(id, it) && it.to > since && id !in now && !(it.kind == HealthKind.SKIN_TEMPERATURE && nightStands(id))
        }
    }

    fun format(sent: Map<String, HealthSent>): String =
        sent.entries.joinToString("\n") { (id, it) -> "$id ${it.kind.name.lowercase(Locale.ROOT)} ${it.to} ${it.mark}" }

    /** A line that makes no sense is left out: that record is then simply sent again. */
    fun parse(text: String): Map<String, HealthSent> = text.lineSequence().mapNotNull { line ->
        val parts = line.split(" ").takeIf { it.size == 4 } ?: return@mapNotNull null
        val kind = HealthKind.entries.firstOrNull { it.name.equals(parts[1], ignoreCase = true) } ?: return@mapNotNull null
        parts[0] to HealthSent(kind, parts[2].toLongOrNull() ?: return@mapNotNull null, parts[3])
    }.toMap()
}
