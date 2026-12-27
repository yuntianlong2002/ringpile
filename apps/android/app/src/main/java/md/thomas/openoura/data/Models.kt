package md.thomas.openoura.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter

// ── the shared build_summary() JSON, decoded (same contract as the other clients) ──
// SIBLING CLIENTS: the web dashboard (dashboard/web/app.js) and the iOS app
// (apps/ios/OuraApp/Models.swift) decode the SAME summary JSON. A user-facing change
// here usually belongs there too — see the feature map in docs/clients.md. New computed
// fields go in crates/oura-summary; new models get an on-device path on every client
// AND a Python runner.

val SummaryJson = Json {
    ignoreUnknownKeys = true
    isLenient = true
    explicitNulls = false
    encodeDefaults = true
}

@Serializable
data class Trend(
    val series: List<Double> = emptyList(),
    val latest: Double? = null,
    val baseline: Double? = null,
    @SerialName("delta_pct") val deltaPct: Double? = null,
)

@Serializable
data class LatestVital(
    val latest: Double? = null,
    val date: String? = null,
    val hm: String? = null,
    @SerialName("at_unix") val atUnix: Long? = null,
)

@Serializable
data class Vitals(
    val hrv: Trend = Trend(),
    val rhr: Trend = Trend(),
    val hr: LatestVital? = null,
)

/**
 * Per-night raw signal series (from build_summary event accumulation — present in BOTH
 * the model-free and on-device builds; each covers the whole night so index→time is a
 * shared axis across lanes). Feeds the polysomnograph lanes.
 */
@Serializable
data class NightSeries(
    val hr: List<Double> = emptyList(),
    val hrv: List<Double> = emptyList(),
    val spo2: List<Double> = emptyList(),
    val temp: List<Double> = emptyList(),
    @SerialName("temp_span") val tempSpan: List<Double>? = null,
    val motion: List<Double> = emptyList(),
)

@Serializable
data class NightRow(
    val date: String? = null,
    val ymd: String? = null,
    @SerialName("start_ds") val startDs: Long? = null,
    @SerialName("end_ds") val endDs: Long? = null,
    @SerialName("raw_start_ds") val rawStartDs: Long? = null,
    @SerialName("raw_end_ds") val rawEndDs: Long? = null,
    @SerialName("bedtime_adjusted") val bedtimeAdjusted: Boolean? = null,
    val start: String? = null,
    val end: String? = null,
    @SerialName("start_unix") val startUnix: Double? = null,
    @SerialName("end_unix") val endUnix: Double? = null,
    @SerialName("in_bed_h") val inBedH: Double? = null,
    @SerialName("hrv_ms") val hrvMs: Double? = null,
    val rhr: Double? = null,
    @SerialName("skin_temp") val skinTemp: Double? = null,
    @SerialName("spo2_mean") val spo2Mean: Double? = null,
    // model-derived (present once the hypnogram runner is wired): per-30s stage codes
    // 1=deep 2=light 3=rem 4=wake, the stage percentages, and efficiency.
    @SerialName("deep_pct") val deepPct: Double? = null,
    @SerialName("light_pct") val lightPct: Double? = null,
    @SerialName("rem_pct") val remPct: Double? = null,
    @SerialName("wake_pct") val wakePct: Double? = null,
    val efficiency: Double? = null,
    val stages: List<Int>? = null,
    val series: NightSeries? = null,
    @SerialName("wake_ymd") val wakeYmd: String? = null,
    /** "ring" (its own call), "nssa" (a model) or "signals": our estimate from HR, HRV and motion. */
    @SerialName("staging_source") val stagingSource: String? = null,
    @SerialName("stages_full") val stagesFull: List<Int>? = null,
    /** Worked out by the core from the full hypnogram and the real sample times. */
    val metrics: SleepMetrics? = null,
    val autonomic: StageAutonomic? = null,
    @SerialName("sleep_score") val sleepScore: SleepScore? = null,
    @SerialName("breath_rate") val breathRate: Double? = null,
    /** Told by the wearer; the ring found no sleep there. */
    val added: Boolean = false,
) {
    /** Staged, or for a sleep that was told and cannot be staged, all of it. */
    val asleepMin: Double?
        get() = metrics?.asleepMin ?: if (added && startUnix != null && endUnix != null) (endUnix - startUnix) / 60 else null

    val estimated: Boolean get() = stagingSource == "signals"
    val id: String get() = (date ?: "") + (start ?: "")
    val hasHypnogram: Boolean get() = (stages?.size ?: 0) > 1
}

@Serializable
data class SleepScore(val score: Double? = null)

@Serializable
data class DailyStat(
    @SerialName("active_kcal") val activeKcal: Double? = null,
    @SerialName("total_kcal") val totalKcal: Double? = null,
    val steps: Double? = null,
    @SerialName("distance_m") val distanceM: Double? = null,
    @SerialName("active_min") val activeMin: Int? = null,
    @SerialName("light_min") val lightMin: Int? = null,
)

@Serializable
data class Profile(
    val sex: String? = null,
    val age: Double? = null,
    @SerialName("height_m") val heightM: Double? = null,
    @SerialName("weight_kg") val weightKg: Double? = null,
    @SerialName("ring_size") val ringSize: Double? = null,
)

/** Ringpile's own 0 to 100, and what it is made of. Not Oura's score. */
@Serializable
data class Readiness(val score: Double, val parts: List<ReadinessPart> = emptyList()) {
    val word: String
        get() = when {
            score >= 85 -> WORDS[0]
            score >= 70 -> WORDS[1]
            score >= 55 -> WORDS[2]
            else -> WORDS[3]
        }

    /** The part that cost the most, when one did. */
    val heldBackBy: ReadinessPart? get() = parts.minByOrNull { it.score }?.takeIf { it.score < 75 }

    companion object {
        val WORDS = listOf("Ready", "Fine", "Go a little easy", "Take it easy")
    }
}

@Serializable
data class ReadinessPart(val key: String, val score: Double, val value: Double, val usual: Double? = null)

/** What was left through one day, 0 to 100, from waking up to the newest reading or the next night. */
@Serializable
data class EnergyDay(
    @SerialName("slept_from_unix") val sleptFrom: Double = 0.0,
    @SerialName("woke_unix") val wokeUnix: Double = 0.0,
    @SerialName("end_unix") val endUnix: Double = 0.0,
    val start: Double,
    val now: Double,
    /** At waking up, then every quarter of an hour. */
    val levels: List<Double> = emptyList(),
    /** A letter for each quarter of an hour: see [md.thomas.openoura.ui.quarterSaid]. */
    val kinds: String = "",
    /** How hard the movement or how high the pulse was in it, 0 to 100. */
    val heights: List<Double> = emptyList(),
    val awake: Double = 0.0,
    val movement: Double = 0.0,
    val pulse: Double = 0.0,
    val rest: Double = 0.0,
    /** Minutes the ring sent nothing about. */
    @SerialName("blind_min") val blindMin: Double = 0.0,
    /** Followed to the next night with the ring on for most of it. */
    val whole: Boolean = false,
) {
    val word: String
        get() = when {
            now >= 70 -> "Plenty left"
            now >= 40 -> "Enough left"
            now >= 20 -> "Running low"
            else -> "Nearly empty"
        }

    val samples: List<Sample> get() = levels.mapIndexed { i, v -> Sample(wokeUnix + i * 900.0, v) }
}

@Serializable
data class FoundSleep(@SerialName("start_ds") val startDs: Long)

/** Ten minutes or more on the move. [start] is HH:MM on the wearer's clock. */
@Serializable
data class ActivitySpell(val start: String, val minutes: Int, val vigorous: Boolean = false) {
    val label: String get() = if (vigorous) "Vigorous activity" else "Moderate activity"
}

/** A detected activity session (on-device automatic_activity_detection). */
@Serializable
data class WorkoutSession(
    val start: String,
    val end: String,
    val durationMin: Int,
    val label: String,
    val isWorkout: Double,
) {
    val id: String get() = start + label
    val dayLabel: String get() = start.take(10)      // YYYY-MM-DD
    val startHM: String get() = start.takeLast(5)    // HH:MM
}

@Serializable
data class Cardio(
    @SerialName("vascular_age") val vascularAge: Double? = null,
    @SerialName("chronological_age") val chronologicalAge: Double? = null,
    @SerialName("pwv_ms") val pwvMs: Double? = null,
    val segments: Int? = null,
)

@Serializable
data class Fitness(val vo2max: Double? = null)

@Serializable
data class SleepNeed(val hours: Double? = null)

@Serializable
data class SleepDebtDay(
    val date: String,
    @SerialName("total_sleep_min") val totalSleepMin: Double? = null,
    @SerialName("sleep_need_min") val sleepNeedMin: Double,
    @SerialName("shortfall_min") val shortfallMin: Double? = null,
    @SerialName("cumulative_debt_min") val cumulativeDebtMin: Double? = null,
    @SerialName("valid_days") val validDays: Int,
)

@Serializable
data class SleepDebtSummary(
    @SerialName("debt_min") val debtMin: Double = 0.0,
    @SerialName("recent_shortfall_min") val recentShortfallMin: Double = 0.0,
    val valid: Boolean = false,
    @SerialName("need_h") val needH: Double = 8.0,
    /** The wearer said so; it was not worked out. */
    @SerialName("need_told") val needTold: Boolean = false,
    @SerialName("valid_days") val validDays: Int = 0,
    @SerialName("window_days") val windowDays: Int = 14,
    val state: String = "none",
    val days: List<SleepDebtDay> = emptyList(),
)

@Serializable
data class Device(
    val serial: String? = null,
    /** What the ring says it is: "Oura Ring 4". Its colour and size with it, when it tells. */
    val model: String? = null,
    val color: String? = null,
    val size: Int? = null,
    val firmware: String? = null,
    @SerialName("battery_pct") val batteryPct: Int? = null,
    /** The last fortnight's levels, `[unix, percent]`, oldest first. */
    @SerialName("battery_history") val batteryHistory: List<List<Double>> = emptyList(),
    @SerialName("days_of_data") val daysOfData: Double? = null,
    val nights: Int? = null,
    val synced: String? = null,
    @SerialName("synced_unix") val syncedUnix: Long? = null,
    @SerialName("synced_hm") val syncedHm: String? = null,
)

/** What the ring's clock could not place on the calendar, in words. */
@Serializable
data class ClockReport(val warnings: List<String> = emptyList())

/**
 * Symptom Radar (on-device illness detection). Mirrors the web summary's `illness`
 * block; computed on-device by IllnessModel so it isn't part of the FFI JSON.
 */
@Serializable
data class IllnessBiomarker(
    val type: String,        // AverageBreath | LowestHeartRate | AverageHrv | TemperatureDeviation
    val value: Double,
    val lower: Double,
    val upper: Double,
    val indicatesSymptoms: Boolean,
    val reason: String? = null, // "ELEVATED" | "DECREASED" | null
) {
    val id: String get() = type
}

@Serializable
data class IllnessResult(
    val available: Boolean,
    val status: String,       // NO_SIGNS | MINOR_SIGNS | MAJOR_SIGNS | MISSING_LAST_NIGHT_SLEEP | MISSING_SLEEP_DATA
    val trafficLight: String, // NO_SIGNS | MINOR_SIGNS | MAJOR_SIGNS
    val score: Double,
    val decision: Int,
    val date: String,
    val daysWithData: Int,
    val biomarkers: List<IllnessBiomarker>,
)

@Serializable
data class Summary(
    val digest: String? = null,
    val device: Device? = null,
    val battery: Battery? = null,
    val nights: List<NightRow> = emptyList(),
    /** Sleeps as they were first found, that the wearer said were none or had other times. */
    @SerialName("corrected_sleep") val correctedSleep: List<FoundSleep> = emptyList(),
    val vitals: Vitals = Vitals(),
    /** date → 96 × 15-min mean MET-above-rest */
    @SerialName("activity_profile") val activityProfile: Map<String, List<Double>> = emptyMap(),
    /** date → stretches on the move, found in the minute-by-minute MET; what they were is not known */
    @SerialName("activity_spells") val activitySpells: Map<String, List<ActivitySpell>> = emptyMap(),
    /** date → how ready the body looked that morning; absent until there is a week of nights */
    val readiness: Map<String, Readiness> = emptyMap(),
    /** date → what was left through that day; only for days with a readiness */
    val energy: Map<String, EnergyDay> = emptyMap(),
    /** [RingFeature.id] → when it last sent something (unix) */
    @SerialName("feature_last") val featureLast: Map<String, Double> = emptyMap(),
    /** date → steps / active-kcal / total-kcal */
    @SerialName("activity_daily") val activityDaily: Map<String, DailyStat> = emptyMap(),
    val profile: Profile? = null,
    val cardio: Cardio? = null,
    val fitness: Fitness? = null,
    @SerialName("sleep_debt") val sleepDebt: SleepDebtSummary? = null,
    val error: String? = null,
    /** The core's own Symptom Radar: last night against the wearer's own normal, no model. */
    val symptoms: IllnessResult? = null,
    val clock: ClockReport? = null,
    // Filled on-device, not present in the FFI JSON. They round-trip through the local
    // summary cache, which is why they are @Serializable rather than excluded outright.
    val illness: IllnessResult? = null,
    val workouts: List<WorkoutSession> = emptyList(),
    val modelErrors: List<String> = emptyList(),
) {
    /** recent days (newest first) that have a movement profile. */
    val activeDays: List<String> get() = activityProfile.keys.sortedDescending()

    /**
     * The calendar date you WOKE from a night. Nights are labelled by onset date (the
     * evening you went to bed), so an overnight sleep crossing midnight belongs to the
     * next day's morning. Pairing a day with the sleep you woke from — not the sleep you
     * started that evening — is what makes "night + activity of the day" one coherent
     * day. Kept identical to the web dashboard's wakeYmd() and Swift's Summary.wakeYmd.
     */
    fun wakeYmd(n: NightRow): String? {
        n.wakeYmd?.let { return it }
        val ymd = n.ymd ?: return null
        val s = n.start
        val e = n.end
        if (s == null || e == null || e >= s) return ymd
        val parts = ymd.split("-").mapNotNull { it.toIntOrNull() }
        if (parts.size != 3) return ymd
        return try {
            LocalDate.of(parts[0], parts[1], parts[2]).plusDays(1).format(YMD)
        } catch (_: Exception) {
            ymd
        }
    }

    /**
     * Every date with a night (by wake date) or activity — newest first; the unit both
     * the home hero and the all-days browser iterate.
     */
    val days: List<String>
        get() {
            val set = activityProfile.keys.toMutableSet()
            for (n in nights) wakeYmd(n)?.let { set.add(it) }
            return set.sortedDescending()
        }

    /**
     * The primary sleep you woke from on the morning of [day] — the longest in-bed night
     * wins over same-morning naps. Falls back to a MM-DD match for older data lacking ymd.
     */
    fun nightForDay(day: String): NightRow? {
        val cands = nights.filter { wakeYmd(it) == day }
        cands.maxByOrNull { it.inBedH ?: 0.0 }?.let { return it }
        val suffix = day.takeLast(5)
        return nights.firstOrNull { it.ymd == null && (it.date ?: "").endsWith(suffix) }
    }

    /** Sleeps that ended on [day] beside [nightForDay], in the order they came. */
    fun otherSleepOn(day: String): List<NightRow> {
        val main = nightForDay(day)
        return nights.filter { wakeYmd(it) == day && it !== main }.sortedBy { it.startUnix ?: 0.0 }
    }

    /** Every sleep that ended on [day], in the order they came. */
    fun sleepsOn(day: String): List<NightRow> =
        (listOfNotNull(nightForDay(day)) + otherSleepOn(day)).sortedBy { it.startUnix ?: 0.0 }

    fun workoutsOn(day: String): List<WorkoutSession> =
        workouts.filter { it.isWorkout >= 0.5 && it.dayLabel == day }

    /** One value per wake-date (longest night wins), oldest first — feeds vital trend charts. */
    fun nightlySeries(pick: (NightRow) -> Double?): List<DatedVital> {
        val byDay = HashMap<String, Pair<Double, Double>>() // day → (in-bed hours, value)
        for (night in nights) {
            val value = pick(night) ?: continue
            if (!value.isFinite()) continue
            val day = wakeYmd(night) ?: night.ymd ?: continue
            val dur = night.inBedH ?: 0.0
            val existing = byDay[day]
            if (existing == null || dur > existing.first) byDay[day] = dur to value
        }
        return byDay.keys.sorted().map { DatedVital(it, byDay.getValue(it).second) }
    }

    companion object {
        internal val YMD: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")
    }
}

data class DatedVital(val date: String, val value: Double) {
    val id: String get() = date
}

enum class VitalKind {
    HRV, HEART_RATE, TEMP, OXYGEN, READINESS, ENERGY;

    /** Readiness is worked out once a morning, so there is no day of measurements to look into. */
    val hasDay: Boolean get() = this != READINESS

    /** What one point is. */
    val noun: String
        get() = when (this) {
            READINESS -> "morning"
            ENERGY -> "evening"
            else -> "night"
        }

    /** On a scale of its own from 0 to 100, where a change in percent says nothing. */
    val isScore: Boolean get() = this == READINESS || this == ENERGY

    /** A number with its unit, if it has one. */
    fun said(value: String): String = "$value $unit".trim()

    val title: String
        get() = when (this) {
            HRV -> "nightly hrv"
            HEART_RATE -> "resting pulse"
            TEMP -> "skin temp"
            OXYGEN -> "blood o₂"
            READINESS -> "readiness"
            ENERGY -> "energy left"
        }

    /** The page about it, which holds the day as well as the nights. */
    val heading: String
        get() = when (this) {
            HRV -> "HRV"
            HEART_RATE -> "Pulse"
            TEMP -> "Skin temperature"
            OXYGEN -> "Blood oxygen"
            READINESS -> "Readiness"
            ENERGY -> "Energy"
        }

    val unit: String
        get() = when (this) {
            HRV -> "ms"
            HEART_RATE -> "bpm"
            TEMP -> Degrees.now.unit
            OXYGEN -> "%"
            READINESS, ENERGY -> ""
        }

    val caption: String
        get() = when (this) {
            HRV -> "Your average HRV (RMSSD) through the whole night, one number a night. Compare it with yourself, not with others."
            HEART_RATE -> "The lowest your pulse came down to each night. Lower than your usual is most often good."
            TEMP -> "How warm your finger was each night. It is the change from your usual that says something."
            OXYGEN -> "The average of your blood oxygen each night."
            READINESS -> "How ready your body looked each morning, 0 to 100, measured against your own last 30 nights."
            ENERGY -> "What you had left each evening when you went to bed, 0 to 100. Days when the ring was off for long are left out."
        }

    val decimals: Int get() = if (this == TEMP) 1 else 0

    /** Whether [value] can be at all: nothing scores 105, and blood holds no 101% oxygen. */
    fun canBe(value: Double): Boolean = value <= 100 + 1e-6 || !(isScore || this == OXYGEN)

    /** As wide as a number beside a chart gets. The same for every stretch, so the chart does not shift while it is dragged. */
    val widest: String get() = if (this == TEMP) Degrees.now.widest else "100"

    fun series(s: Summary): List<DatedVital> = when (this) {
        HRV -> s.nightlySeries { it.hrvMs }
        HEART_RATE -> s.nightlySeries { it.rhr }
        TEMP -> s.nightlySeries { it.skinTemp?.let(Degrees.now::of) }
        OXYGEN -> s.nightlySeries { it.spo2Mean }
        READINESS -> s.readiness.toSortedMap().map { (day, r) -> DatedVital(day, r.score) }
        ENERGY -> s.energy.filterValues { it.whole }.toSortedMap().map { (day, e) -> DatedVital(day, e.now) }
    }

    fun baseline(s: Summary): Double? = when (this) {
        // One other night is no usual.
        HRV -> s.vitals.hrv.baseline.takeIf { series(s).size > ENOUGH }
        HEART_RATE -> s.vitals.rhr.baseline.takeIf { series(s).size > ENOUGH }
        READINESS, ENERGY -> series(s).dropLast(1).takeLast(30).map { it.value }.takeIf { it.size >= ENOUGH }?.average()
        else -> null
    }

    val goodWhenPositive: Boolean
        get() = when (this) {
            HRV, OXYGEN, READINESS, ENERGY -> true
            HEART_RATE, TEMP -> false
        }

    companion object {
        /** Nights before one can be called unusual. */
        const val ENOUGH = 7
    }
}

/** Selects which day + which tab the full-page report opens on. */
data class ReportSel(val day: String, val sleep: Boolean) {
    val id: String get() = day + if (sleep) "-s" else "-a"
}

/**
 * A calendar-day activity profile is convenient for storage, but people experience
 * activity between waking and going back to bed. This view model joins the tail of the
 * selected day to the next day's post-midnight buckets when necessary.
 */
data class TimedActivityPoint(val hour: Double, val met: Double)

data class WakingActivityTimeline(
    val startHour: Double,
    val endHour: Double,
    val points: List<TimedActivityPoint>,
    val startCaption: String,
    val endCaption: String,
)

fun Summary.wakingActivityTimeline(
    day: String,
    nowDay: String = LocalDate.now().format(Summary.YMD),
    nowTime: LocalTime = LocalTime.now(),
): WakingActivityTimeline {
    val recentMainSleeps = nights.filter { (it.inBedH ?: 0.0) >= 3.0 }.take(14)
    val wake = nightForDay(day)?.end?.let(::clockHour)
        ?: median(recentMainSleeps.mapNotNull { it.end?.let(::clockHour) })
        ?: 6.0

    // Prefer the sleep that actually started after this waking day. On a current day it
    // does not exist yet, so use the recent median main-sleep onset.
    val sameDaySleeps = nights.filter { it.ymd == day && (it.inBedH ?: 0.0) >= 3.0 }
    val observedBed = sameDaySleeps.maxByOrNull { it.inBedH ?: 0.0 }
        ?.start?.let(::clockHour)?.let { hourAfterWake(it, wake) }
    val estimatedBed = median(
        recentMainSleeps.mapNotNull { n ->
            n.start?.let(::clockHour)?.let { if (it < 12) it + 24 else it }
        }
    ) ?: 23.0

    val nowHour: Double? =
        if (day == nowDay) nowTime.hour + nowTime.minute / 60.0 else null
    val bed = observedBed ?: hourAfterWake(estimatedBed, wake)
    val end = minOf(30.0, maxOf(wake + 4, bed, nowHour ?: 0.0))
    val endIsNow = nowHour?.let { it > bed } ?: false

    val profiles = listOf(
        0.0 to (activityProfile[day] ?: emptyList()),
        24.0 to (nextDay(day)?.let { activityProfile[it] } ?: emptyList()),
    )
    val points = ArrayList<TimedActivityPoint>()
    for ((offset, values) in profiles) {
        if (values.size <= 1) continue
        val bucket = 24.0 / values.size
        values.forEachIndexed { index, value ->
            val hour = offset + (index + 0.5) * bucket
            if (hour >= wake - bucket && hour <= end + bucket) {
                points.add(TimedActivityPoint(hour, value))
            }
        }
    }

    return WakingActivityTimeline(
        startHour = wake,
        endHour = end,
        points = points,
        startCaption = "wake ${clockLabel(wake)}",
        endCaption = if (endIsNow) "now ${clockLabel(end)}"
        else "${if (observedBed == null) "estimated bed" else "bed"} ${clockLabel(end)}",
    )
}

internal fun clockHour(value: String): Double? {
    val parts = value.split(":").mapNotNull { it.toDoubleOrNull() }
    if (parts.size < 2 || parts[0] !in 0.0..23.999 || parts[1] !in 0.0..59.999) return null
    return parts[0] + parts[1] / 60
}

internal fun hourAfterWake(hour: Double, wake: Double): Double {
    var result = hour
    while (result <= wake) result += 24
    return result
}

internal fun median(values: List<Double>): Double? {
    if (values.isEmpty()) return null
    val sorted = values.sorted()
    val middle = sorted.size / 2
    return if (sorted.size % 2 == 0) (sorted[middle - 1] + sorted[middle]) / 2 else sorted[middle]
}

internal fun nextDay(day: String): String? {
    val parts = day.split("-").mapNotNull { it.toIntOrNull() }
    if (parts.size != 3) return null
    return try {
        LocalDate.of(parts[0], parts[1], parts[2]).plusDays(1).format(Summary.YMD)
    } catch (_: Exception) {
        null
    }
}

internal fun clockLabel(hour: Double): String {
    val totalMinutes = Math.round(hour * 60).toInt()
    return "%02d:%02d".format((totalMinutes / 60) % 24, totalMinutes % 60)
}
