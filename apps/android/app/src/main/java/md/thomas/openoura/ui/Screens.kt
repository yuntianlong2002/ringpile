package md.thomas.openoura.ui

import md.thomas.openoura.data.How
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import md.thomas.openoura.data.DatedVital
import md.thomas.openoura.data.Profile
import md.thomas.openoura.data.SleepDebtSummary
import md.thomas.openoura.data.Summary
import md.thomas.openoura.data.VitalKind
import java.time.LocalDate
import kotlin.math.roundToInt

// The detail destinations: previous-days browser, vital trend, sleep-debt detail, the
// sync screen and the profile editor. Ports of `AllDaysView`, `VitalTrendView`,
// `SleepDebtDetail`, `SyncView` and `ProfileSettingsView` from the iOS app.

/** A full-screen destination with the standard back affordance. */
@Composable
fun Sheet(title: String, content: @Composable () -> Unit) {
    val colors = Obs.colors
    Column(Modifier.fillMaxSize().background(colors.paper)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            BackLabel()
            Text(
                title,
                fontFamily = Obs.serif,
                fontSize = 22.sp,
                fontWeight = FontWeight.Medium,
                color = colors.ink,
            )
        }
        content()
    }
}

/** Every day, newest first — mini hypnogram plus steps/kcal, opening the full report. */
@Composable
fun AllDaysScreen(s: Summary, onOpenDay: (String) -> Unit) {
    val colors = Obs.colors
    Sheet("All days") {
        LazyColumn(
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            items(s.days.size) { index ->
                val day = s.days[index]
                val night = s.nightForDay(day)
                val daily = s.activityDaily[day]
                Column(
                    Modifier.fillMaxWidth().obsCard().clickable { onOpenDay(day) },
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(day, fontFamily = Obs.mono, fontSize = 13.sp, color = colors.ink)
                        Text(
                            night?.asleepMin?.let { "${fmtMinutes(it)} asleep" } ?: "${fmtHours(night?.inBedH)} in bed",
                            fontFamily = Obs.mono,
                            fontSize = 13.sp,
                            color = colors.ink2,
                        )
                    }
                    night?.stages?.takeIf { it.size > 1 }?.let { StageChart(it, height = 28.dp) }
                    for (o in s.otherSleepOn(day)) Text(
                        "also ${o.start} → ${o.end}", fontFamily = Obs.mono, fontSize = 11.sp, color = colors.muted,
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Text(
                            "${fmtMinutes(daily?.activeMin?.toDouble())} active",
                            fontFamily = Obs.mono,
                            fontSize = 11.sp,
                            color = colors.muted,
                        )
                        if (daily?.activeKcal != null) Text(
                            "${fmt(daily.activeKcal)} kcal",
                            fontFamily = Obs.mono,
                            fontSize = 11.sp,
                            color = colors.muted,
                        )
                    }
                }
            }
        }
    }
}

/** [told] is the need the wearer set, in hours, and [onNeed] a new one; null leaves it to the app. */
@Composable
fun SleepDebtScreen(debt: SleepDebtSummary, told: Double?, onNeed: (Double?) -> Unit) {
    val colors = Obs.colors
    val context = LocalContext.current
    var cumulative by remember { mutableStateOf(LastView.debtCumulative(context)) }
    // Kept here as well: the numbers above follow a moment later.
    var need by remember { mutableStateOf(told) }
    fun set(hours: Double?) {
        need = hours
        onNeed(hours)
    }
    Sheet("Sleep debt") {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Text(
                if (debt.valid) fmtMinutes(debt.debtMin) else "-",
                fontFamily = Obs.mono,
                fontSize = 34.sp,
                fontWeight = FontWeight.Medium,
                color = colors.debt(debt.state),
            )
            Segmented(
                options = listOf("Cumulative debt", "Total sleep"),
                selectedIndex = if (cumulative) 0 else 1,
                onSelect = { cumulative = it == 0; LastView.keepDebtCumulative(context, cumulative) },
            )
            val series = debt.days.map {
                if (cumulative) it.cumulativeDebtMin ?: 0.0 else it.totalSleepMin ?: 0.0
            }
            if (series.size > 1) {
                Sparkline(
                    series = series,
                    accent = if (cumulative) colors.debt(debt.state) else colors.chart,
                    baseline = if (cumulative) null else debt.days.lastOrNull()?.sleepNeedMin,
                    trace = colors.rule,
                    modifier = Modifier.height(140.dp),
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        debt.days.first().date,
                        fontFamily = Obs.mono,
                        fontSize = 10.sp,
                        color = colors.ink2,
                    )
                    Text(
                        debt.days.last().date,
                        fontFamily = Obs.mono,
                        fontSize = 10.sp,
                        color = colors.ink2,
                    )
                }
            }
            Said((if (debt.needTold) "Counted against the ${fmtMinutes(debt.needH * 60)} a night you set." else "You need about ${fmtMinutes(debt.needH * 60)} a night.") + " There is sleep from ${debt.validDays} of the last ${debt.windowDays} days, naps included.")
            Rule("the sleep you need")
            Toggle(
                "Set it yourself",
                "Otherwise it is 8 hours at first, and your own average, from 7 to 9 hours, once there are 14 days.",
                need != null,
            ) { on -> set(if (on) debt.needH else null) }
            need?.let { hours ->
                Text(fmtMinutes(hours * 60), fontFamily = Obs.mono, fontSize = 22.sp, color = colors.ink)
                Segmented(
                    options = listOf("15 min less", "15 min more"),
                    selectedIndex = -1,
                    onSelect = { set((hours + if (it == 0) -0.25 else 0.25).coerceIn(5.0, 11.0)) },
                )
                Said("Sleep debt and readiness are worked out again with it.")
            }
            HowLink(How.SLEEP_DEBT)
        }
    }
}

/** The profile editor. `profile.json` sits beside the DB, where the Rust summary reads it. */
@Composable
fun ProfileScreen(
    initial: Profile?,
    onSave: (Profile) -> Unit,
    onBack: () -> Unit,
) {
    val colors = Obs.colors
    var sex by rememberSaveable { mutableStateOf(initial?.sex ?: "M") }
    var age by rememberSaveable { mutableStateOf((initial?.age ?: 30.0).roundToInt().toString()) }
    var heightCm by rememberSaveable {
        mutableStateOf(((initial?.heightM ?: 1.78) * 100).roundToInt().toString())
    }
    var weightKg by rememberSaveable { mutableStateOf((initial?.weightKg ?: 75.0).roundToInt().toString()) }
    var ringSize by rememberSaveable { mutableStateOf((initial?.ringSize ?: 10.0).roundToInt().toString()) }
    var saved by rememberSaveable { mutableStateOf(false) }
    var touched by rememberSaveable { mutableStateOf(false) }
    val missing = missingIn(age, heightCm, weightKg, ringSize)

    fun commit() {
        onSave(
            Profile(
                sex = sex,
                age = age.toDouble(),
                heightM = heightCm.toDouble() / 100,
                weightKg = weightKg.toDouble(),
                ringSize = ringSize.toDouble(),
            )
        )
        saved = true
        touched = false
    }
    val change = { saved = false; touched = true }
    // Going back keeps what was changed. Only when it can not be kept is one asked to look again, once.
    var warned by remember(age, heightCm, weightKg, ringSize) { mutableStateOf(false) }
    BackHandler(enabled = touched) {
        if (missing == null) { commit(); onBack() } else if (warned) onBack() else warned = true
    }

    Sheet("Profile") {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Text(
                "Your calories and fitness are worked out from these. They stay on this phone.",
                fontFamily = Obs.prose,
                fontSize = 13.sp,
                color = colors.muted,
            )
            Rule("you")
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Sex", fontFamily = Obs.prose, fontSize = 15.sp, color = colors.ink)
                Spacer(Modifier.weight(1f))
                Segmented(
                    options = listOf("M", "F", "O"),
                    selectedIndex = listOf("M", "F", "O").indexOf(sex).coerceAtLeast(0),
                    onSelect = { sex = listOf("M", "F", "O")[it]; change() },
                )
            }
            NumberField("Age", age, "years") { age = it; change() }
            NumberField("Height", heightCm, "cm") { heightCm = it; change() }
            NumberField("Weight", weightKg, "kg") { weightKg = it; change() }
            NumberField("Ring size", ringSize, "us") { ringSize = it; change() }

            // Said out loud: the fields start out with guesses, and until they are saved the
            // figures built on them are not shown.
            if (missing != null) Said(if (warned) "$missing Go back once more to leave it as it was." else missing, strong = true)
            BigButton(if (saved) "Saved" else "Save", enabled = !saved && missing == null) { commit() }
        }
    }
}

/** What keeps the profile from being saved: a guess in its place would end up in the figures. */
internal fun missingIn(age: String, heightCm: String, weightKg: String, ringSize: String): String? {
    fun off(value: String, within: ClosedFloatingPointRange<Double>) = value.toDoubleOrNull()?.let { it !in within } ?: true
    return when {
        off(age, 5.0..120.0) -> "Fill in your age in years."
        off(heightCm, 80.0..250.0) -> "Fill in your height in centimetres."
        off(weightKg, 20.0..350.0) -> "Fill in your weight in kilos."
        off(ringSize, 4.0..16.0) -> "Fill in your ring's size, from 4 to 16."
        else -> null
    }
}

@Composable
private fun NumberField(label: String, value: String, unit: String, onChange: (String) -> Unit) {
    val colors = Obs.colors
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), fontFamily = Obs.prose, fontSize = 15.sp, color = colors.ink)
        Field(
            value, { new -> onChange(new.filter { it.isDigit() || it == '.' }) }, "$label, $unit", Modifier.width(96.dp),
            keyboard = KeyboardOptions(keyboardType = KeyboardType.Number), align = TextAlign.End, whole = true,
        )
        Spacer(Modifier.width(8.dp))
        Text(unit, Modifier.width(52.dp), fontFamily = Obs.prose, fontSize = 13.sp, color = colors.ink2)
    }
}

