package md.thomas.openoura.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import md.thomas.openoura.data.HealthKind
import md.thomas.openoura.data.Summary
import md.thomas.openoura.health.HealthExport

private fun said(kind: HealthKind): String = when (kind) {
    HealthKind.SLEEP -> "sleep and its stages"
    HealthKind.HRV, HealthKind.HRV_CURVE -> "HRV"
    HealthKind.RESTING_PULSE -> "resting heart rate"
    HealthKind.PULSE -> "heart rate"
    HealthKind.OXYGEN, HealthKind.OXYGEN_CURVE -> "blood oxygen"
    HealthKind.BREATHING -> "breathing rate"
    HealthKind.SKIN_TEMPERATURE -> "skin temperature"
    HealthKind.STEPS -> "steps"
    HealthKind.DISTANCE -> "distance"
    HealthKind.CALORIES -> "active calories"
}

internal fun saidKinds(kinds: Collection<HealthKind>): String {
    val all = kinds.sorted().map(::said).distinct()
    return if (all.size < 2) all.joinToString() else all.dropLast(1).joinToString(", ") + " and " + all.last()
}

/** Turning Health Connect on, and what goes there. Android opens it too, when asked why the app wants this. */
@Composable
fun HealthScreen(s: Summary?) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf(HealthExport.state(context)) }
    var status by remember { mutableStateOf(HealthExport.status(context)) }
    var allowed by remember { mutableStateOf<Set<HealthKind>>(emptySet()) }
    var note by remember { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf<String?>(null) }
    var sure by remember { mutableStateOf(false) }
    var looks by remember { mutableIntStateOf(0) }

    // Coming back from Health Connect's own pages, anything may have been changed there.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { looks++ }
    LaunchedEffect(looks) {
        status = HealthExport.status(context)
        state = HealthExport.state(context)
        allowed = runCatching { HealthExport.allowed(context) }.getOrDefault(emptySet())
    }

    fun work(saying: String, what: suspend () -> String?) {
        working = saying
        note = null
        scope.launch {
            // Leaving the page does not stop it halfway.
            note = withContext(NonCancellable) { what() }
            state = HealthExport.state(context)
            allowed = runCatching { HealthExport.allowed(context) }.getOrDefault(emptySet())
            working = null
        }
    }
    fun write() {
        if (s == null) note = "On. The first data goes there after the next sync."
        else work("writing to Health Connect…") {
            HealthExport.export(context, s)?.let { "It did not work: $it" } ?: "Written."
        }
    }
    fun open(intent: Intent, otherwise: String) {
        try {
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            note = otherwise
        }
    }

    val ask = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) { granted ->
        if (granted.any { it in HealthExport.permissions(context) }) {
            HealthExport.setEnabled(context, true)
            state = HealthExport.state(context)
            write()
        } else {
            // After two refusals Android does not ask any more, and answers at once.
            note = "Nothing was allowed, so nothing is written. You can allow it in Health Connect's settings below, and then turn this on."
        }
    }

    Sheet("Health Connect") {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Said("Health Connect is Android's own place for health data. Other apps can read it there, if you let them.")

            when (status) {
                HealthExport.Status.NOT_HERE -> Said("This phone does not have Health Connect.", strong = true)

                HealthExport.Status.NEEDS_INSTALL -> {
                    Said("Health Connect has to be installed or updated first.", strong = true)
                    ActionRow("Get Health Connect", go = true) {
                        open(HealthExport.install(), "There is no app store on this phone to get it from.")
                    }
                }

                HealthExport.Status.READY -> {
                    Toggle(
                        "Write to Health Connect",
                        "After every sync, also with the app closed.",
                        state.on,
                    ) { on ->
                        note = null
                        if (!on) {
                            HealthExport.setEnabled(context, false)
                            state = HealthExport.state(context)
                            note = "Off. What is there already stays there."
                        } else if (allowed.isEmpty()) ask.launch(HealthExport.permissions(context))
                        else {
                            HealthExport.setEnabled(context, true)
                            state = HealthExport.state(context)
                            write()
                        }
                    }
                    (working ?: note)?.let { Said(it, strong = true) }
                    if (state.on && working == null) {
                        state.problem?.takeIf { note == null }?.let { Said("The last time did not work: $it", strong = true) }
                        state.lastAtMs?.let { Said("Last written ${fmtAgo(System.currentTimeMillis() - it)}.") }
                        if (state.holding) Said("Your last sleep is not there yet. It goes there after a sync, once you have been up for half an hour (three hours at night), so that no half night is written.")
                        val missing = HealthExport.kinds(context) - allowed
                        if (allowed.isNotEmpty()) Said("Allowed: ${saidKinds(allowed)}.")
                        if (missing.isNotEmpty()) {
                            Said("Not allowed, so not written: ${saidKinds(missing)}.")
                            ActionRow("Allow more") { ask.launch(HealthExport.permissions(context)) }
                        }
                        ActionRow("Write now") { write() }
                    }
                    ActionRow("Health Connect's settings", go = true) {
                        open(HealthExport.settings(), "Health Connect's settings could not be opened.")
                    }

                    Rule("take it back")
                    if (!sure) ActionRow("Remove what this app wrote", danger = true, enabled = working == null) { sure = true }
                    else {
                        Said("This takes this app's records out of Health Connect and turns writing off. What is in this app stays.", strong = true)
                        ActionRow("Yes, remove it", danger = true, enabled = working == null) {
                            sure = false
                            work("removing…") { HealthExport.removeAll(context)?.let { "Not all of it was removed. $it" } ?: "Removed." }
                        }
                        ActionRow("Leave it there") { sure = false }
                    }
                }
            }

            Rule("what goes there")
            Said("All your nights with their stages, and what each came to: HRV, resting heart rate, blood oxygen and breathing rate. Steps, distance and active calories for each day.")
            Said("From 30 days back, the readings themselves: heart rate once a minute, and HRV, blood oxygen and skin temperature every five minutes of the night. Older ones that are there already stay.")
            if (status == HealthExport.Status.READY && HealthKind.SKIN_TEMPERATURE !in HealthExport.kinds(context))
                Said("This phone's Health Connect has no place for skin temperature yet. An update of Android may bring it.")
            else Said("Skin temperature is written as how far it was from your usual, once there are five nights to know that from.")
            Said("Steps, distance and calories are estimates, and so are sleep stages the ring did not send. Calories are only written once your weight is filled in. If your phone counts steps too, choose in Health Connect which of the two comes first.")
            Said("This app only writes there. It reads nothing from Health Connect, and it has no access to the internet. Which apps may read the data is up to you, in Health Connect.")
        }
    }
}
