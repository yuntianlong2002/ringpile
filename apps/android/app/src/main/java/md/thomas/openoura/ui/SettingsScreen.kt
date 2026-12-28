package md.thomas.openoura.ui

import androidx.compose.ui.res.stringResource
import md.thomas.openoura.R
import kotlinx.coroutines.NonCancellable
import androidx.activity.compose.BackHandler
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import md.thomas.openoura.backup.Backup
import md.thomas.openoura.backup.Sealed
import md.thomas.openoura.ble.Companion
import md.thomas.openoura.ble.RingSync
import md.thomas.openoura.notify.Reminder
import md.thomas.openoura.notify.Reminders

/** A made-up night, to see the choice on: how long, and in which stage. */
private val EXAMPLE_NIGHT = listOf(2 to 4, 2 to 2, 9 to 1, 4 to 2, 4 to 3, 1 to 4, 9 to 2, 6 to 1, 4 to 2, 6 to 3, 8 to 2, 1 to 4, 9 to 3, 1 to 4)
    .flatMap { (long, stage) -> List(long) { stage } }

/** What can be set, with how it stands now on every line; the long parts fold out. */
@Composable
fun SettingsScreen(ring: RingSync, featureLast: Map<String, Double>, onOpenProfile: () -> Unit, onOpenHealth: () -> Unit, onOpenRing: () -> Unit, onFind: () -> Unit, onRestored: () -> Unit, onOpenHow: () -> Unit) {
    val context = LocalContext.current
    val backedUp = rememberSaveable { Backup.state(context).on }
    Sheet("Settings") {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // First while there is no backup, since that is what most needs doing. It stays put until
            // the page is opened anew, so nothing jumps under the finger that turns it on.
            if (!backedUp) DataPart(onOpenProfile, onOpenHealth, onRestored)

            Rule("look")
            Segmented(Look.entries.map { it.label }, Look.now.ordinal, onSelect = { Look.choose(context, Look.entries[it]) })

            Rule("sleep stages")
            Segmented(StageLook.entries.map { it.label }, StageLook.now.ordinal, onSelect = { StageLook.choose(context, StageLook.entries[it]) })
            StageChart(EXAMPLE_NIGHT, height = 56.dp)
            Said(StageLook.now.about)

            Rule("breathing")
            val book = ring.breathBook
            Toggle("Buzz when the breath turns", "So you can close your eyes.", book.buzz) { ring.keepBreathing(book.copy(buzz = it)) }
            Toggle("Measure pulse and HRV", "A minute before and a minute after the exercise.", book.measure) { ring.keepBreathing(book.copy(measure = it)) }

            ReminderPart()

            if (backedUp) DataPart(onOpenProfile, onOpenHealth, onRestored)

            FeaturesPart(ring, featureLast)

            Rule("the ring")
            ActionRow("Your ring: sync, key, pairing", go = true, onClick = onOpenRing)
            ActionRow("Find my ring", go = true, onClick = onFind)
            CompanionPart()

            Rule("about")
            ActionRow("How the numbers are worked out", go = true, onClick = onOpenHow)
            AboutPart()
        }
    }
}

@Composable
private fun FeaturesPart(ring: RingSync, featureLast: Map<String, Double>) {
    val now = System.currentTimeMillis() / 1000.0
    Rule("what the ring measures")
    for ((feature, state) in ring.features) {
        val last = featureLast["${feature.id}"]
        Toggle(feature.label, feature.about, state.shown(last, now)) { ring.want(feature, it) }
        state.said(last, now) { fmtAgo(((now - it) * 1000).toLong()) }?.let { Said(it, strong = true) }
    }
    Said("All of these are extras: the app works without them. More of them may use more of the ring's battery.")
}

@Composable
private fun DataPart(onOpenProfile: () -> Unit, onOpenHealth: () -> Unit, onRestored: () -> Unit) {
    Rule("your data")
    BackupPart(onRestored)
    ActionRow("You: age, height, weight", go = true, onClick = onOpenProfile)
    ActionRow("Health Connect", go = true, onClick = onOpenHealth)
}

@Composable
private fun AboutPart() {
    val context = LocalContext.current
    val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty().replace("-lite", "") }
    ObsStat(stringResource(R.string.app_name), version)
    Said("Everything is kept on this phone, and the app has no access to the internet. Other apps see something only if you turn on Health Connect. Nearly all of it is written by an AI. It is not a medical device.")
    // The link opens in the browser; the app itself still goes nowhere.
    ActionRow("New versions and the code on GitHub", go = true) {
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/yuntianlong2002/ringpile"))) }
    }
}

@Composable
private fun BackupPart(onRestored: () -> Unit) {
    val context = LocalContext.current
    var state by remember { mutableStateOf(Backup.state(context)) }
    // Open while there is none: it is the one thing here that should not be left as it is.
    Folded("Backup", headline(state), startOpen = !state.on) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { BackupInside(state, { state = it }, onRestored) }
    }
}

private fun headline(state: Backup.State): String = when {
    !state.on -> "Off. Your nights are only on this phone."
    state.problem != null -> "The last one failed"
    state.doneAtMs == null -> "Not saved yet"
    state.place == Backup.Place.DRIVE -> "Saved in Google Drive, ${fmtAgo(System.currentTimeMillis() - state.doneAtMs)}"
    state.place == Backup.Place.THIS_PHONE -> "Saved on this phone only"
    else -> "Saved ${fmtAgo(System.currentTimeMillis() - state.doneAtMs)}"
}

@Composable
private fun BackupInside(state: Backup.State, onState: (Backup.State) -> Unit, onRestored: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var note by remember { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf<String?>(null) }
    var lock by remember { mutableStateOf(false) }
    var password by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var sure by remember { mutableStateOf(false) }
    // The file picked to restore from, and whether it has a password.
    var found by remember { mutableStateOf<Pair<Uri, Boolean>?>(null) }

    fun work(saying: String, what: suspend () -> String?) {
        // Leaving the page does not stop it halfway: a restore has the app read the new data when it is done.
        working = saying
        note = null
        scope.launch {
            note = try {
                withContext(Dispatchers.IO + NonCancellable) { what() }
            } catch (e: Exception) {
                e.message ?: e.toString()
            }
            onState(Backup.state(context))
            working = null
        }
    }

    fun place(uri: Uri?, locked: Boolean) {
        if (uri == null) return
        // Android may have closed the app behind its file picker, and the password is not kept anywhere.
        if (locked && password.isEmpty()) { lock = true; note = "Nothing was saved: the app was closed meanwhile. Type the password again."; return }
        val chosen = password.takeIf { locked }
        password = ""; again = ""; lock = false
        work("saving…") {
            Backup.turnOn(context, uri, chosen)
            Backup.writeNow(context)?.let { "It could not be saved there: $it" }
        }
    }
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(Backup.MIME)) { place(it, locked = false) }
    val createLocked = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(Backup.LOCKED_MIME)) { place(it, locked = true) }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) work("looking at the file…") { found = uri to Backup.isLocked(context, uri); null }
    }

    val waiting = working
    val chosen = found
    BackHandler(enabled = waiting == null && (chosen != null || (lock && !state.on))) { found = null; lock = false; password = ""; again = "" }
    if (waiting != null) {
        Said(waiting, strong = true)
        return
    }
    note?.let { Said(it, strong = true) }

    if (chosen != null) {
        val (uri, locked) = chosen
        Said("This replaces what the app holds now with what is in the backup.", strong = true)
        if (locked) {
            Said("This backup is locked. Type the password you chose when you made it.")
            Secret("The backup's password", password) { password = it }
        }
        BigButton("Restore this backup", enabled = !locked || password.isNotEmpty()) {
            val secret = password.takeIf { locked }
            password = ""; found = null
            work("restoring…") {
                val about = Backup.restore(context, uri, secret)
                withContext(Dispatchers.Main) { onRestored() }
                "Restored the backup from ${fmtMoment(about.createdAtUnix)}. If the ring will not connect to " +
                    "this phone, factory-reset it and pair it again: it gets the same key and keeps its history."
            }
        }
        ActionRow("Cancel") { found = null; password = "" }
        return
    }

    if (state.on) {
        val done = state.doneAtMs
        if (state.place == Backup.Place.THIS_PHONE) {
            Said("If the phone is lost, so is the backup. Stop it here and start again with Drive.", strong = true)
        }
        ObsStat("file", state.fileName ?: "")
        ObsStat("last saved", done?.let { fmtMoment(it / 1000) } ?: "not yet")
        ObsStat("password", if (state.locked) "yes" else "none")
        state.problem?.let { Said("Last time it failed: $it", strong = true) }
        Said("Saved again by itself after a sync, about once a day.")
        ActionRow("Back up now") {
            work("saving…") { Backup.writeNow(context)?.let { "It could not be saved: $it" } }
        }
        if (state.locked) ActionRow("Save it without a password from now on") {
            work("saving…") { Backup.unlock(context); Backup.writeNow(context)?.let { "It could not be saved: $it" } }
        }
        ActionRow(if (sure) "Tap again to stop backing up" else "Stop backing up", danger = true) {
            if (sure) { Backup.turnOff(context); onState(Backup.state(context)) }
            sure = !sure
        }
    } else {
        Said(
            "Keep a copy in your Google Drive. The app saves it again by itself about once a day."
        )
        Said(
            "Android opens its file picker. Tap the menu at the top left, choose Drive, pick a folder, and tap Save.",
            strong = true,
        )
        val ready = !lock || (password.length >= Sealed.MIN_PASSWORD && password == again)
        if (lock) {
            Said("Write the password down. Without it nobody can open the backup, you included.", strong = true)
            Secret("Password, at least ${Sealed.MIN_PASSWORD} characters", password) { password = it }
            Secret("The same password again", again) { again = it }
            if (again.isNotEmpty() && password != again) Said("The two are not the same yet.", strong = true)
        }
        BigButton("Save to Google Drive", enabled = ready) {
            if (lock) createLocked.launch(Backup.lockedName(context)) else create.launch(Backup.fileName(context))
        }
        ActionRow(if (lock) "No password after all" else "Lock it with a password too (optional)") {
            lock = !lock; password = ""; again = ""
        }
        if (!lock) Said("Without a password, anyone who can get into your Drive can read the file: your nights and the ring's key.")
    }
    ActionRow("Restore from a backup") { note = null; open.launch(arrayOf("*/*")) }
}

@Composable
internal fun CompanionPart() {
    val context = LocalContext.current
    if (!Companion.offered(context)) return
    var on by remember { mutableStateOf(Companion.on(context)) }
    var note by remember { mutableStateOf<String?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        on = Companion.on(context)
    }
    Folded("Sync in the background", if (on) "On" else "Now and then. Turn it on to let long ones finish.") {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    Said(
        if (on) "On. Android lets the app finish a sync in the background, app open or not."
        else "The app syncs when it hears the ring, and every few hours. Android may cut a long one " +
            "short, unless it knows that the ring belongs to this app. Pair the ring first, and have " +
            "it on its charger."
    )
    note?.let { Said(it, strong = true) }
    if (on) {
        ActionRow("Turn off") { Companion.turnOff(context); on = false }
    } else {
        ActionRow("Turn on") {
            note = "looking for the ring…"
            Companion.request(
                context,
                ask = { note = null; launcher.launch(IntentSenderRequest.Builder(it).build()) },
                done = { problem -> on = Companion.on(context); note = problem?.let { "It did not work: $it" } },
            )
        }
    }
    }
    }
}

@Composable
private fun ReminderPart() {
    val context = LocalContext.current
    Rule("notifications")
    for (reminder in Reminder.entries) {
        var on by remember { mutableStateOf(Reminders.isOn(context, reminder)) }
        Toggle(reminder.title, reminder.about, on) { on = it; Reminders.set(context, reminder, it) }
    }
    ActionRow("Android's notification settings", go = true) {
        context.startActivity(
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        )
    }
}

@Composable
internal fun Said(text: String, strong: Boolean = false) = Text(
    text,
    Modifier.fillMaxWidth(),
    fontFamily = Obs.prose,
    fontSize = 14.sp,
    lineHeight = 19.sp,
    color = if (strong) Obs.colors.ink else Obs.colors.ink2,
)

@Composable
private fun Secret(label: String, value: String, onChange: (String) -> Unit) {
    val colors = Obs.colors
    var shown by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f), fontFamily = Obs.prose, fontSize = 14.sp, color = colors.ink2)
            Text(
                if (shown) "Hide" else "Show",
                Modifier.clickable { shown = !shown }.padding(horizontal = 12.dp, vertical = 14.dp),
                fontFamily = Obs.prose, fontSize = 14.sp, color = colors.ink,
            )
        }
        Field(
            value, onChange, label, Modifier.fillMaxWidth(), keyboard = KeyboardOptions(keyboardType = KeyboardType.Password),
            shownAs = if (shown) VisualTransformation.None else PasswordVisualTransformation(),
        )
    }
}
