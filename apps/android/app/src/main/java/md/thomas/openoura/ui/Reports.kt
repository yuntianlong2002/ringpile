package md.thomas.openoura.ui

import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import md.thomas.openoura.data.How
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.semantics.Role
import md.thomas.openoura.data.ActivitySpell
import md.thomas.openoura.data.Move
import md.thomas.openoura.data.MoveBook
import md.thomas.openoura.data.Awake
import md.thomas.openoura.data.AwakeLabel
import md.thomas.openoura.data.SleepBook
import md.thomas.openoura.data.clock
import md.thomas.openoura.data.minuteOf
import android.app.TimePickerDialog
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.key
import androidx.compose.runtime.saveable.rememberSaveable
import md.thomas.openoura.data.sameSleep
import md.thomas.openoura.data.AddedSleep
import md.thomas.openoura.store.ZoneLog
import java.time.LocalDate
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import md.thomas.openoura.data.NightRow
import md.thomas.openoura.data.Sleep
import md.thomas.openoura.data.Summary
import md.thomas.openoura.data.WakingActivityTimeline
import md.thomas.openoura.data.clockLabel
import md.thomas.openoura.data.wakingActivityTimeline
import md.thomas.openoura.models.ModelPipeline
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// Full-page, research-grade sleep & activity reports — the Android counterpart to
// apps/ios/OuraApp/Reports.swift and the web dashboard's `sleepReport`/`activityReport`.
// The raw per-night signal series arrive from build_summary (NightRow.series); the
// hypnogram is the on-device SleepNet output (NightRow.stages, `full` flavor).

/** A big mono datum with a tiny uppercase caption — the readout atom. */
@Composable
fun Readout(value: String, caption: String, accent: Color = Obs.colors.ink, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(value, fontFamily = Obs.mono, fontSize = 20.sp, fontWeight = FontWeight.Medium, color = accent)
        Text(
            caption.uppercase(),
            fontFamily = Obs.mono,
            fontSize = 9.sp,
            letterSpacing = 1.2.sp,
            color = Obs.colors.ink2,
        )
    }
}

@Composable
private fun ReadoutRow(items: List<Pair<String, String>>) {
    // Two and two where the text is too large for four abreast.
    val abreast = if (LocalDensity.current.fontScale > 1.4f) 2 else items.size.coerceAtLeast(1)
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        for (row in items.chunked(abreast)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                for ((value, caption) in row) Readout(value, caption, modifier = Modifier.weight(1f))
            }
        }
    }
}

/** Sleep ⇄ Activity, the two halves of one day. Port of `DayReportView`. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DayReportScreen(
    s: Summary,
    opened: String,
    startOnSleep: Boolean,
    moves: MoveBook,
    sleeps: SleepBook,
    onMoves: (MoveBook) -> Unit,
    onSleeps: (SleepBook) -> Unit,
    loading: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    // The day it was opened on, and from there a day at a time. Back leaves the page.
    var day by rememberSaveable(opened) { mutableStateOf(opened) }
    var sleep by rememberSaveable(opened) { mutableStateOf(startOnSleep) }
    // Every day from the first, with the ring on or not: what it missed can be added on any of them.
    val first = remember(s, sleeps) { (s.days + sleeps.labels.map { it.day }).minOrNull() ?: opened }
    val before = LocalDate.parse(day).minusDays(1).toString().takeIf { it >= first }
    val after = LocalDate.parse(day).plusDays(1).toString().takeIf { it <= LocalDate.now().toString() }
    // Both ends of the sleep that was chosen, which is what tells it from the others.
    var chosen by rememberSaveable(day) { mutableStateOf<List<Double>?>(null) }
    val picked = chosen?.let { NightRow(startUnix = it[0], endUnix = it[1]) }
    fun pick(night: NightRow) { chosen = listOfNotNull(night.startUnix, night.endUnix).takeIf { it.size == 2 } }
    val list = rememberSaveable(day, sleep, saver = LazyListState.Saver) { LazyListState() }

    Column(modifier.fillMaxSize().background(colors.paper)) {
        // Wraps: at a large font size the three do not fit on one line.
        FlowRow(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            BackLabel()
            Text(day, Modifier.align(Alignment.CenterVertically).weight(1f), fontFamily = Obs.mono, fontSize = 13.sp, color = colors.muted, maxLines = 1)
            Segmented(
                options = listOf("Sleep", "Activity"),
                modifier = Modifier.align(Alignment.CenterVertically),
                selectedIndex = if (sleep) 0 else 1,
                onSelect = { sleep = it == 0 },
            )
        }
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ActionRow("‹ Day before", enabled = before != null, modifier = Modifier.weight(1f)) { before?.let { day = it } }
            ActionRow("Day after ›", enabled = after != null, modifier = Modifier.weight(1f)) { after?.let { day = it } }
        }
        LazyColumn(
            state = list,
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            if (sleep) {
                val found = s.sleepsOn(day)
                // The long one unless another was chosen.
                val night = sameSleep(found, picked) ?: s.nightForDay(day)
                if (found.size > 1) item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        ObsTag("${found.size} sleeps ended this day")
                        Segmented(
                            options = found.map { "${it.start} → ${it.end}" },
                            selectedIndex = found.indexOf(night),
                            onSelect = { pick(found[it]) },
                        )
                    }
                }
                val awake = sleeps.on(day)
                if (awake.isNotEmpty()) item {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Rule("not sleep")
                        for (a in awake) {
                            Said(awakeSaid(a), strong = true)
                            ActionRow("It was sleep after all") { onSleeps(sleeps.takeBack(a)) }
                        }
                        Said("Left out of your sleep, HRV, sleep debt and readiness. The guess is kept beside your answer, so the app can get better at it.")
                    }
                }
                if (night == null && loading) {
                    item {
                        val block = breathing()
                        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                            Placeholder(block) { Text("00:00 → 00:00", fontFamily = Obs.mono, fontSize = 26.sp) }
                            repeat(4) { Placeholder(block) { Box(Modifier.fillMaxWidth().height(56.dp)) } }
                        }
                    }
                } else if (night == null) {
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            EmptyNote("No sleep recorded for this day.")
                            AddSleep(day, sleeps, s.nights, main = true) { book, at -> pick(at); onSleeps(book) }
                        }
                    }
                } else {
                    item { key(day, found.indexOf(night)) { SleepReport(s, night) {
                        val own = sleeps.addedOf(night)
                        if (own != null) OwnSleep(own, night, day, sleeps, s.nights) { pick(night); onSleeps(it) }
                        if (!night.added) CorrectSleep(night, day, sleeps) { pick(night); onSleeps(it) }
                        AddSleep(day, sleeps, s.nights, main = false) { book, at -> pick(at); onSleeps(book) }
                    } } }
                }
            } else {
                item { ActivityReport(s, day, moves, onMoves) }
            }
        }
    }
}

internal fun awakeSaid(a: AwakeLabel): String = "You were awake from ${a.start} to ${a.end}: ${a.doing.label.lowercase().replace("tv", "TV")}."

/** The phone's own clock face for an HH:MM. */
@Composable
private fun rememberClockAsk(): (String, (String) -> Unit) -> Unit {
    val context = LocalContext.current
    val theme = if (Obs.colors.paper.luminance() < 0.5f) android.R.style.Theme_DeviceDefault_Dialog_Alert else android.R.style.Theme_DeviceDefault_Light_Dialog_Alert
    return { now, onSet ->
        val minute = if (now.contains(':')) minuteOf(now) else 0
        TimePickerDialog(context, theme, { _, h, m -> onSet(clock(h * 60 + m)) }, minute / 60, minute % 60, true).show()
    }
}

/** The two ends of a guess, each to be put right. */
@Composable
private fun Ends(began: String, from: String, ended: String, to: String, onFrom: (String) -> Unit, onTo: (String) -> Unit) {
    val ask = rememberClockAsk()
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        ActionRow("$began $from", modifier = Modifier.weight(1f)) { ask(from, onFrom) }
        ActionRow("$ended $to", modifier = Modifier.weight(1f)) { ask(to, onTo) }
    }
}

/** A guess about sleep, to be put right: when it began, when it ended, or that it was none. */
@Composable
private fun CorrectSleep(sleep: NightRow, day: String, sleeps: SleepBook, onSleeps: (SleepBook) -> Unit) {
    if (sleep.startUnix == null || sleep.endUnix == null) return
    var open by rememberSaveable(day) { mutableStateOf(false) }
    if (open) BackHandler { open = false }
    var refused by remember(sleep) { mutableStateOf(false) }
    val corrected = sleeps.timesOf(sleep)
    fun put(book: SleepBook) { if (book == sleeps) refused = true else onSleeps(book) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (corrected != null) Said("Corrected by you. The app guessed ${corrected.start} to ${corrected.end}.")
        ActionRow(if (open) "Done" else "Not right? Correct it") { open = !open }
        if (!open) return@Column
        Said("Tap a time that is wrong.", strong = true)
        Ends(
            "Began", sleep.start.orEmpty(), "Woke", sleep.end.orEmpty(),
            onFrom = { put(sleeps.correct(day, sleep, start = it)) }, onTo = { put(sleeps.correct(day, sleep, end = it)) },
        )
        if (refused) Said("That would be less than half an hour or more than 20 hours, so nothing was changed.")
        if (corrected != null) ActionRow("Back to the app's guess") { onSleeps(sleeps.takeBack(sleep)) }
        Said("Or were you awake? Then say what you were doing.", strong = true)
        for (two in Awake.entries.chunked(2)) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            for (doing in two) ActionRow(doing.label, modifier = Modifier.weight(1f)) { onSleeps(sleeps.say(day, sleep, doing)) }
        }
        HowLink(How.ANSWERS, "What your answer does")
    }
}

/** A sleep that was told: its times can be changed, and it can be taken out again. */
@Composable
private fun OwnSleep(own: AddedSleep, night: NightRow, day: String, sleeps: SleepBook, known: List<NightRow>, onSleeps: (SleepBook) -> Unit) {
    val context = LocalContext.current
    val offsetAt = remember { ZoneLog.clock(context) }
    var refused by remember(own) { mutableStateOf<String?>(null) }
    fun change(start: String, end: String) {
        val to = sleeps.add(day, start, end, known, System.currentTimeMillis() / 1000.0, offsetAt, old = own)
        refused = to.refused
        to.book?.let(onSleeps)
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Said(if (night.added) "Added by you." else "You added ${own.start} to ${own.end}, and the ring has found some of it too.", strong = true)
        if (night.added) Ends("Began", own.start, "Woke", own.end, onFrom = { change(it, own.end) }, onTo = { change(own.start, it) })
        refused?.let { Said(it) }
        ActionRow("Remove what I added") { onSleeps(sleeps.takeBack(own)) }
    }
}

/** For a sleep the ring did not find. [main]: there is none this day, so it is probably the night. */
@Composable
private fun AddSleep(day: String, sleeps: SleepBook, known: List<NightRow>, main: Boolean, onAdd: (SleepBook, NightRow) -> Unit) {
    val context = LocalContext.current
    val offsetAt = remember { ZoneLog.clock(context) }
    var open by rememberSaveable(day) { mutableStateOf(false) }
    if (open) BackHandler { open = false }
    var from by rememberSaveable(day) { mutableStateOf(if (main) "23:00" else "14:00") }
    var to by rememberSaveable(day) { mutableStateOf(if (main) "07:00" else "14:30") }
    var refused by remember(day, from, to) { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ActionRow(if (open) "Do not add a sleep" else "Add a sleep the ring missed") { open = !open }
        if (!open) return@Column
        Said("When was it? It counts on $day, the day you woke.", strong = true)
        Ends("Began", from, "Woke", to, onFrom = { from = it }, onTo = { to = it })
        refused?.let { Said(it, strong = true) }
        BigButton("Add ${fmtMinutes(Math.floorMod(minuteOf(to) - minuteOf(from), 1440).toDouble())} of sleep", enabled = true) {
            val now = sleeps.add(day, from, to, known, System.currentTimeMillis() / 1000.0, offsetAt)
            refused = now.refused
            now.book?.let { open = false; onAdd(it, it.added.last().let { a -> NightRow(startUnix = a.from, endUnix = a.to) }) }
        }
    }
}

/** For a walk, a run or a ride the ring did not notice. */
@Composable
private fun AddMove(day: String, moves: MoveBook, known: List<ActivitySpell>, onMoves: (MoveBook) -> Unit) {
    val context = LocalContext.current
    val offsetAt = remember { ZoneLog.clock(context) }
    val kinds = Move.entries - Move.NOTHING
    var open by rememberSaveable(day) { mutableStateOf(false) }
    if (open) BackHandler { open = false }
    var kind by rememberSaveable(day) { mutableStateOf(Move.WALK) }
    var from by rememberSaveable(day) { mutableStateOf("12:00") }
    var to by rememberSaveable(day) { mutableStateOf("12:30") }
    var refused by remember(day, from, to) { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ActionRow(if (open) "Do not add an activity" else "Add an activity the ring missed") { open = !open }
        if (!open) return@Column
        Said("What was it, and when?", strong = true)
        Segmented(options = kinds.map { it.label }, selectedIndex = kinds.indexOf(kind), onSelect = { kind = kinds[it] })
        Ends("From", from, "To", to, onFrom = { from = it }, onTo = { to = it })
        refused?.let { Said(it, strong = true) }
        BigButton("Add ${fmtMinutes(Math.floorMod(minuteOf(to) - minuteOf(from), 1440).toDouble())}, ${kind.label.lowercase()}", enabled = true) {
            val now = moves.add(day, from, to, kind, known, System.currentTimeMillis() / 1000.0, offsetAt)
            refused = now.refused
            now.book?.let { open = false; onMoves(it) }
        }
        Said("How hard it was is not known, so the app counts the usual for a calm one of its kind.")
    }
}

@Composable
fun SleepReport(s: Summary, night: NightRow, modifier: Modifier = Modifier, correct: @Composable () -> Unit = {}) {
    val colors = Obs.colors
    // The core's own figures, from the whole hypnogram. Recomputing them from the 120 cells the
    // chart draws lost every short awakening. Only a build with its own models does it here.
    val smoothed = remember(night) { night.stages?.takeIf { it.size > 1 }?.let { Sleep.smooth(it, 5) } }
    val metrics = remember(night, smoothed) {
        night.metrics ?: smoothed?.let { Sleep.metrics(it, (night.inBedH ?: 0.0) * 3600) }
    }
    val autonomic = remember(night, smoothed) {
        night.autonomic?.takeIf { it.any } ?: smoothed?.let {
            Sleep.autonomic(
                hr = night.series?.hr ?: emptyList(),
                hrv = night.series?.hrv ?: emptyList(),
                stages = it,
            )
        }
    }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        if (night.start != null && night.end != null) Text(
            "${night.start} → ${night.end}",
            Modifier.semantics { contentDescription = "From ${night.start} to ${night.end}" },
            fontFamily = Obs.mono, fontSize = 30.sp, fontWeight = FontWeight.Medium, color = colors.ink,
        )
        ReadoutRow(
            listOf(
                fmtHours(night.inBedH) to "in bed",
                fmtMinutes(metrics?.asleepMin ?: night.asleepMin) to "asleep",
                (night.efficiency?.let { "${it.roundToInt()}%" } ?: "-") to "efficiency",
                fmtMinutes(metrics?.wasoMin) to "awake",
            )
        )
        correct()

        if (smoothed != null) {
            Rule(if (night.estimated) "sleep stages · estimate" else "sleep stages")
            if (night.estimated) {
                EmptyNote(
                    "Your ring does not send its own sleep stages, so these are worked out from heart " +
                        "rate, HRV and movement. Time asleep is the surest part; deep and REM are a guide."
                )
            }
            Polysomnograph(night)
            StageLegend()
            StageBar(night.deepPct, night.lightPct, night.remPct, night.wakePct)
            ReadoutRow(
                listOf(
                    pct(night.deepPct) to "deep",
                    pct(night.lightPct) to "light",
                    pct(night.remPct) to "rem",
                    pct(night.wakePct) to "awake",
                )
            )
            HowLink(How.SLEEP, "How sleep and stages are worked out")
        } else {
            // Too little heart rate that night to stage it. Say so rather than draw an empty frame.
            EmptyNote(
                if (night.added) "The ring has too little from this sleep for stages. It counts in your sleep and your sleep debt."
                else "Not enough heart rate from this night to work out sleep stages."
            )
            night.series?.let { if (it.hr.size > 1) Polysomnograph(night) }
        }

        metrics?.let { m ->
            Rule("details")
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ObsStat("time to fall asleep", fmtMinutes(m.solMin))
                ObsStat("time to first REM", fmtMinutes(m.remLatencyMin))
                ObsStat("awake in the night", fmtMinutes(m.wasoMin))
                ObsStat("awakenings", "${m.awakenings}")
                ObsStat("sleep cycles", "${m.cycles}")
                ObsStat("stage changes", "%.1f /h".format(m.fragIndex))
                night.breathRate?.let { ObsStat("breathing", "%.1f /min".format(it)) }
            }
        }

        if (autonomic?.any == true) {
            Rule("hrv and pulse by stage")
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ObsStat("HRV, deep", fmt(autonomic.hrvDeep) + " ms")
                ObsStat("HRV, light", fmt(autonomic.hrvLight) + " ms")
                ObsStat("HRV, REM", fmt(autonomic.hrvRem) + " ms")
                ObsStat("pulse, deep", fmt(autonomic.hrDeep) + " bpm")
                ObsStat("pulse, light", fmt(autonomic.hrLight) + " bpm")
                ObsStat("pulse, REM", fmt(autonomic.hrRem) + " bpm")
            }
            HowLink(How.HRV, "How HRV is worked out")
        }

        metrics?.let { m ->
            Rule("in words")
            for (line in sleepInterpretation(night, m)) {
                Text(line, fontFamily = Obs.prose, fontSize = 14.sp, color = colors.ink2)
            }
        }

        s.sleepDebt?.takeIf { it.valid }?.let { debt ->
            Text(
                "Sleep debt over the last ${debt.windowDays} days: ${fmtMinutes(debt.debtMin)} " +
                    "against a nightly need of ${"%.1f".format(debt.needH)} h.",
                fontFamily = Obs.prose,
                fontSize = 13.sp,
                color = colors.muted,
            )
        }
    }
}

@Composable
private fun StageLegend() {
    val colors = Obs.colors
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        for ((code, name) in listOf(1 to "deep", 2 to "light", 3 to "rem", 4 to "awake")) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Box(Modifier.width(10.dp).height(3.dp).background(colors.stage(code)))
                Text(name, fontFamily = Obs.mono, fontSize = 10.sp, color = colors.ink2)
            }
        }
    }
}

/** A spell that opens to the question of what it was. */
@Composable
private fun SpellRow(spell: ActivitySpell, day: String, moves: MoveBook, onMoves: (MoveBook) -> Unit) {
    val said = moves.of(day, spell)
    val move = said?.move
    var open by rememberSaveable(day, spell.start) { mutableStateOf(false) }
    if (open) BackHandler { open = false }
    Column {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .clickable(role = Role.Button, onClickLabel = "say what it was") { open = !open },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SessionRow((move?.label ?: spell.label) + if (said?.added == true) ", added" else "", said?.saidMinutes ?: spell.minutes, said?.saidStart ?: spell.start, Modifier.weight(1f))
            Chevron(open)
        }
        if (open) Column(Modifier.padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val kinds = Move.entries - Move.NOTHING
            Segmented(
                options = kinds.map { it.label },
                selectedIndex = kinds.indexOf(move),
                onSelect = { onMoves(moves.say(day, spell, kinds[it])) },
            )
            val from = said?.from ?: spell.start
            Ends(
                "From", from, "To", said?.until ?: clock(minuteOf(from) + spell.minutes),
                onFrom = { onMoves(moves.correct(day, spell, start = it)) }, onTo = { onMoves(moves.correct(day, spell, end = it)) },
            )
            if (said?.added == true) {
                ActionRow("Remove what I added") { onMoves(moves.takeBack(said)) }
                return@Column
            }
            ActionRow("It was not exercise") { onMoves(moves.say(day, spell, Move.NOTHING)) }
            if (said != null) ActionRow("Back to the app's guess") { onMoves(moves.say(day, spell, null)) }
        }
    }
}

@Composable
fun ActivityReport(s: Summary, day: String, moves: MoveBook, onMoves: (MoveBook) -> Unit, modifier: Modifier = Modifier) {
    val colors = Obs.colors
    val daily = s.activityDaily[day]
    val timeline = remember(s, day) { s.wakingActivityTimeline(day) }
    val sessions = s.workoutsOn(day)

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        ReadoutRow(
            listOf(
                fmtSteps(daily?.steps) to "steps, est.",
                fmt(daily?.activeKcal) to "active kcal",
                fmt(daily?.totalKcal) to "total kcal",
                fmtKm(daily?.distanceM) to "distance",
            )
        )

        Rule("waking day")
        MetProfile(timeline)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(timeline.startCaption, fontFamily = Obs.mono, fontSize = 10.sp, color = colors.ink2)
            Text(timeline.endCaption, fontFamily = Obs.mono, fontSize = 10.sp, color = colors.ink2)
        }

        // Counted by the core minute by minute, by the usual limits: 3 MET is a brisk walk.
        if (daily?.activeMin != null) {
            ReadoutRow(
                listOf(
                    fmtMinutes(daily.activeMin.toDouble()) to "active",
                    fmtMinutes(daily.lightMin?.toDouble()) to "lightly active",
                )
            )
        }
        EmptyNote("Steps and distance are estimates from how hard you moved, not counted steps.")
        HowLink(How.ACTIVITY)

        val spells = s.activitySpells[day].orEmpty()
        if (spells.isNotEmpty()) {
            Rule("on the move")
            Column {
                for (w in spells) SpellRow(w, day, moves, onMoves)
            }
            EmptyNote("Ten minutes or more at the effort of a brisk walk, or harder. Tap one to say what it was or when: your answers are what the app can learn from.")
        }
        AddMove(day, moves, spells, onMoves)
        val nothing = moves.nothingOn(day)
        if (nothing.isNotEmpty()) {
            Rule("not exercise")
            for (l in nothing) {
                Said("${l.from} to ${l.until}, as you said. Left out of your activity, steps and energy.", strong = true)
                ActionRow("It was exercise after all") { onMoves(moves.takeBack(l)) }
            }
        }

        if (sessions.isNotEmpty()) {
            Rule("detected sessions")
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                for (w in sessions) SessionRow(w.label, w.durationMin, w.startHM)
            }
        } else if (ModelPipeline.AVAILABLE) {
            Rule("detected sessions")
            EmptyNote("No sessions detected for this day.")
        }
    }
}

/**
 * The waking-day MET curve. Unlike the calendar-day ridge on the home card, this one
 * runs wake → bed and crosses midnight when it needs to.
 */
@Composable
fun MetProfile(timeline: WakingActivityTimeline, modifier: Modifier = Modifier) {
    val colors = Obs.colors
    Canvas(modifier.fillMaxWidth().height(120.dp)) {
        val pts = timeline.points
        if (pts.size < 2) return@Canvas
        val span = max(timeline.endHour - timeline.startHour, 1e-6)
        val peak = max(pts.maxOf { it.met }, 1.0)

        drawHGrid(colors.rule)

        fun pt(i: Int) = Offset(
            (size.width * ((pts[i].hour - timeline.startHour) / span)).toFloat().coerceIn(0f, size.width),
            (size.height * (1 - min(1.0, pts[i].met / peak))).toFloat(),
        )

        val line = Path().apply {
            moveTo(pt(0).x, pt(0).y)
            for (i in 1 until pts.size) lineTo(pt(i).x, pt(i).y)
        }
        val area = Path().apply {
            addPath(line)
            lineTo(pt(pts.size - 1).x, size.height)
            lineTo(pt(0).x, size.height)
            close()
        }
        drawPath(area, colors.chart.copy(alpha = 0.14f))
        drawPath(line, colors.chart.copy(alpha = 0.9f), style = Stroke(1.3.dp.toPx(), join = StrokeJoin.Round))
    }
}

@Composable
fun EmptyNote(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier = modifier.fillMaxWidth(),
        fontFamily = Obs.prose,
        fontSize = 13.sp,
        color = Obs.colors.muted,
    )
}

private fun counted(n: Int, what: String) = if (n == 1) "1 $what" else "$n ${what}s"

private fun pct(v: Double?): String = v?.let { "${it.roundToInt()}%" } ?: "-"

internal fun fmtSteps(steps: Double?): String {
    if (steps == null || !steps.isFinite()) return "-"
    return if (steps >= 10_000) "%.1fk".format(steps / 1000) else "${steps.roundToInt()}"
}

internal fun fmtKm(metres: Double?): String {
    if (metres == null || !metres.isFinite()) return "-"
    return "%.1f km".format(metres / 1000)
}

/**
 * Plain-language reading of one night. Deliberately conservative: it describes what the
 * hypnogram shows rather than scoring it, matching the tone of the web report.
 */
internal fun sleepInterpretation(night: NightRow, m: md.thomas.openoura.data.SleepMetrics): List<String> {
    val out = ArrayList<String>()
    out.add(
        "You were in bed for ${fmtHours(night.inBedH)} and asleep for ${fmtMinutes(m.asleepMin)}, " +
            "falling asleep in ${fmtMinutes(m.solMin)}."
    )
    m.remLatencyMin?.let {
        out.add("First REM arrived ${fmtMinutes(it)} after you fell asleep. You went through ${counted(m.cycles, "cycle")} of sleep.")
    }
    out.add(
        if (m.awakenings == 0) "You did not wake up in the night, as far as the ring can tell."
        else "You were awake for ${fmtMinutes(m.wasoMin)} after first falling asleep, in ${counted(m.awakenings, "awakening")}."
    )
    m.deepFirstHalfPct?.let {
        val where = if (it >= 60) "mostly early in the night, as it usually is" else "spread through the night"
        out.add("Deep sleep was $where (${it.roundToInt()}% of it in the first half).")
    }
    m.remFirstHalfPct?.let {
        if (it <= 40) out.add("REM came mostly in the second half, as it usually does.")
    }
    return out
}
