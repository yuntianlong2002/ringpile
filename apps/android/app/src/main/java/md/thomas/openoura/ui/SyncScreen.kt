package md.thomas.openoura.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import md.thomas.openoura.backup.Backup
import md.thomas.openoura.ble.BlePermissions
import md.thomas.openoura.ble.Companion
import md.thomas.openoura.ble.OwnRing
import md.thomas.openoura.ble.RingSync
import md.thomas.openoura.data.Summary
import md.thomas.openoura.diag.Diagnostics
import md.thomas.openoura.store.RingKeyStore
import md.thomas.openoura.store.isValidRingKey

/**
 * Two faces. Until there is a ring key: how to pair, and nothing else. From then on: how the ring
 * is doing in plain words, with everything technical folded away under one line.
 */
@Composable
fun SyncScreen(ring: RingSync, s: Summary?, onOpenSettings: () -> Unit, onOpenBattery: () -> Unit, onFind: () -> Unit) {
    val context = LocalContext.current
    var key by remember { mutableStateOf(RingKeyStore.load(context) ?: "") }
    var permissionNote by remember { mutableStateOf<String?>(null) }
    // What to start once Bluetooth is granted: a sync, or pairing a factory-reset ring.
    var pairAfterGrant by remember { mutableStateOf(false) }
    val startPair = { ring.pair { minted -> key = minted } }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        // Only the Bluetooth grants gate the sync; a denied POST_NOTIFICATIONS just hides the
        // ongoing notification, so check the live grant state rather than the returned map.
        if (BlePermissions.granted(context)) {
            permissionNote = null
            if (pairAfterGrant) startPair() else ring.sync()
        } else {
            permissionNote = BlePermissions.rationale()
        }
    }
    val sync = {
        if (!ring.busy && !ring.pairing) {
            pairAfterGrant = false
            // Missing Bluetooth grants and, on API 33+, the notification one, so the ongoing
            // notification shows. The sync then starts from the launcher's callback.
            val toRequest = syncPermissionsToRequest(context)
            if (toRequest.isNotEmpty()) permissionLauncher.launch(toRequest) else ring.sync()
        }
    }
    val pair = {
        if (!ring.busy && !ring.pairing) {
            val missing = BlePermissions.missing(context)
            if (missing.isNotEmpty()) {
                pairAfterGrant = true
                permissionLauncher.launch(missing.toTypedArray())
            } else {
                startPair()
            }
        }
    }
    val useKey = { typed: String ->
        if (typed != key) OwnRing.forget(context)
        RingKeyStore.save(context, typed)
        key = typed
        sync()
    }
    val paired = isValidRingKey(key)

    Sheet(if (paired) "Your ring" else "Connect your ring") {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            if (paired) {
                Status(ring, s, sync)
                permissionNote?.let { Said(it, strong = true) }
                ActionRow("Find my ring", go = true, onClick = onFind)
                CameIn(ring, s)
                s?.battery?.let { battery ->
                    Rule("battery")
                    if (!battery.charging || battery.minutesToFull != null) battery.left(System.currentTimeMillis() / 1000.0)?.let { Said("$it.") }
                    ActionRow("Battery over time", go = true, onClick = onOpenBattery)
                }
                if (s?.nights.isNullOrEmpty()) WhatToExpect()
                if (!Companion.on(context)) CompanionPart()
                if (!remember { Backup.state(context).on }) {
                    Rule("backup")
                    Said("The ring's key and your nights are only on this phone. The key can't be read off the ring again.")
                    ActionRow("Back up to Google Drive", go = true, onClick = onOpenSettings)
                }
                Folded("Technical details", "The key, pairing again, the log and deleting data") {
                    Facts(ring, s)
                    KeyPart(key, useKey)
                    Folded("Pair the ring again") { HowToPair(ring, pair) }
                    DiagnosticsPart()
                    DeletePart(ring)
                }
            } else {
                Said("This phone takes over the ring from the Oura app. It takes about ten minutes, most of it waiting for the reset.")
                HowToPair(ring, pair)
                permissionNote?.let { Said(it, strong = true) }
                Folded("I already have a key") { KeyPart(key, useKey) }
                Folded("Technical details") { DiagnosticsPart() }
            }
        }
    }
}

/** The ring itself, how it is doing, and the one button. */
@Composable
private fun Status(ring: RingSync, s: Summary?, onSync: () -> Unit) {
    val colors = Obs.colors
    val now by produceState(System.currentTimeMillis()) {
        while (true) { delay(20_000); value = System.currentTimeMillis() }
    }
    val face = if (ring.pairing) SyncFace("Pairing", ring.status, SyncFace.Mood.WORKING) else syncFace(
        busy = ring.busy,
        linked = ring.linked,
        drain = ring.drain,
        trouble = ring.trouble,
        lastSyncAtMs = ring.lastSuccessfulSyncAtMs,
        hasNights = !s?.nights.isNullOrEmpty(),
        nowMs = maxOf(now, ring.lastSuccessfulSyncAtMs ?: 0L),
    )
    val share = ring.drain?.fraction?.takeIf { ring.busy }
    val battery = s?.device?.batteryPct
    Column(
        Modifier.fillMaxWidth().padding(top = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        RingPicture(face.mood, share, battery) {
            when {
                share != null -> InRing("${(share * 100).toInt()}%", "fetched")
                battery != null -> InRing("$battery%", "battery", if (battery < 20) colors.bad else colors.ink)
            }
        }
        Text(
            face.title,
            Modifier.padding(top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
            fontFamily = Obs.serif, fontSize = 24.sp, fontWeight = FontWeight.Medium,
            color = colors.ink, textAlign = TextAlign.Center,
        )
        Text(
            face.line, fontFamily = Obs.prose, fontSize = 14.sp, lineHeight = 20.sp,
            color = colors.ink2, textAlign = TextAlign.Center,
        )
        if (ring.asking) AndroidIsAsking()
        val idle = !ring.busy && !ring.pairing
        BigButton(if (idle) "Sync now" else "Working…", enabled = idle, onSync)
    }
}

@Composable
private fun InRing(value: String, label: String, color: Color = Obs.colors.ink) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, fontFamily = Obs.mono, fontSize = 30.sp, fontWeight = FontWeight.Medium, color = color, maxLines = 1)
        Text(label, fontFamily = Obs.mono, fontSize = 11.sp, color = Obs.colors.muted, maxLines = 1)
    }
}

/** A ring seen from the front. It turns while the phone talks to it, fills as the data comes in, and else holds what the battery holds. */
@Composable
private fun RingPicture(mood: SyncFace.Mood, share: Float?, battery: Int?, inside: @Composable () -> Unit) {
    val colors = Obs.colors
    val accent = when (mood) {
        SyncFace.Mood.WORKING -> colors.ink
        SyncFace.Mood.GOOD -> colors.good
        SyncFace.Mood.QUIET -> colors.muted
        SyncFace.Mood.PROBLEM -> colors.bad
    }
    val filled by animateFloatAsState(share ?: 0f, tween(600), label = "share")
    // Only while there is something to wait for: a turning ring at rest would cost battery for nothing.
    val turn = if (mood == SyncFace.Mood.WORKING && share == null) {
        rememberInfiniteTransition(label = "ring").animateFloat(
            0f, 360f, infiniteRepeatable(tween(1800, easing = LinearEasing)), label = "turn",
        ).value
    } else 0f
    Box(Modifier.size(184.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val band = 14.dp.toPx()
            val inset = Offset(band / 2, band / 2)
            val arc = Size(size.width - band, size.height - band)
            fun part(color: Color, from: Float, sweep: Float) = drawArc(
                color, from, sweep, useCenter = false, topLeft = inset, size = arc,
                style = Stroke(band, cap = StrokeCap.Round),
            )
            part(colors.rule, 0f, 360f)
            when {
                share != null -> if (filled > 0f) part(accent, -90f, 360f * filled)
                mood == SyncFace.Mood.WORKING -> part(accent, turn - 90f, 70f)
                else -> part(accent, -90f, 3.6f * (battery ?: 100).coerceIn(1, 100))
            }
        }
        inside()
    }
}

/** Android's question can be a notification nobody sees; Bluetooth settings brings it forward. */
@Composable
private fun AndroidIsAsking() {
    val context = LocalContext.current
    val colors = Obs.colors
    Column(
        Modifier.fillMaxWidth().background(colors.rule.copy(alpha = 0.45f), RoundedCornerShape(10.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            "Android is asking to pair", Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
            fontFamily = Obs.serif, fontSize = 18.sp, fontWeight = FontWeight.Medium, color = colors.ink,
        )
        Said("Say yes to it. If you can't see the question, open Bluetooth settings, answer it there, and come back here.", strong = true)
        BigButton("Show Android's question", enabled = true) {
            context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
        }
    }
}

/** What there is on this phone, in three or four lines. */
@Composable
private fun CameIn(ring: RingSync, s: Summary?) {
    val night = s?.nights?.maxByOrNull { it.endDs ?: 0L }
    val report = ring.lastSummary
    val nights = s?.device?.nights ?: s?.nights?.size ?: 0
    if (night == null && report == null) return
    Column(Modifier.fillMaxWidth().obsCard(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (night != null) {
            ObsStat("latest night", s.wakeYmd(night) ?: night.date ?: "-")
            ObsStat("slept", night.metrics?.let { fmtMinutes(it.asleepMin) } ?: fmtHours(night.inBedH))
            ObsStat("nights on this phone", grouped(nights.toLong()))
        }
        if (report != null) ObsStat("new readings", if (report.inserted == 0L) "none" else grouped(report.inserted))
    }
}

/** For the first day or two, when a working ring still has an empty app. */
@Composable
private fun WhatToExpect() {
    Column(Modifier.fillMaxWidth().obsCard(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ObsTag("what happens now")
        Said("Tonight: sleep with the ring on.", strong = true)
        Said("Tomorrow: your first night is here once the ring has synced, with sleep, pulse and HRV.", strong = true)
        Said("The next weeks: the app learns what is usual for you, so that a change stands out.", strong = true)
    }
}

@Composable
private fun HowToPair(ring: RingSync, onPair: () -> Unit) {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Said("What it costs", strong = true)
        Said(
            "A factory reset erases what is still only on the ring, and the official Oura app " +
                "stops working with it until you reset it again and set it up there. Sync " +
                "with the Oura app one last time first."
        )
        Said("How", strong = true)
        Said(
            "1. Remove the ring in the Oura app, and uninstall that app or force-stop it.\n" +
                "2. Forget that ring in Android's Bluetooth settings, if it is there. Leave any other ring you use.\n" +
                "3. Factory-reset the ring. Ring 3 or 4 on its charging dock: set the ring on " +
                "the dock and wait two seconds. Turn the dock upside down with the ring on it " +
                "until it lights blue, upright until red, upside down until purple, upright " +
                "until yellow. Leave it for a few minutes until it blinks blue.\n" +
                "4. Keep it on the dock next to the phone, and pair. Android asks whether to pair: say " +
                "yes. It needs no access to your contacts."
        )
        ActionRow("Open Bluetooth settings") {
            context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
        }
        if (ring.asking) AndroidIsAsking()
        else BigButton(if (ring.pairing) "Pairing…" else "The ring is reset: pair it", enabled = !ring.pairing && !ring.busy, onPair)
        if (ring.status.isNotEmpty()) Said(ring.status, strong = true)
    }
}

@Composable
private fun Facts(ring: RingSync, s: Summary?) {
    val device = s?.device
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (ring.status.isNotEmpty()) {
            Text(ring.status, fontFamily = Obs.mono, fontSize = 12.sp, color = Obs.colors.ink2)
        }
        // The ring's own answer comes with a sync. Until then, the name it goes by in Bluetooth.
        (device?.model ?: remember(ring.busy) { OwnRing.name(context) })?.let { ObsStat("ring", it) }
        device?.color?.let { ObsStat("colour", it) }
        device?.size?.let { ObsStat("size", "$it") }
        (ring.lastSummary?.serial ?: device?.serial)?.let { ObsStat("serial", it) }
        device?.firmware?.let { ObsStat("firmware", it) }
        ring.lastSuccessfulSyncAtMs?.let { ObsStat("last sync", fmtMoment(it / 1000)) }
        device?.let { ObsStat("days of data", fmt(it.daysOfData)) }
        for (warning in s?.clock?.warnings.orEmpty()) EmptyNote(warning)
        ring.lastSummary?.let {
            ObsStat("events read", grouped(it.eventsSynced))
            ObsStat("next cursor", "${it.nextCursor}")
        }
    }
}

@Composable
private fun KeyPart(saved: String, onUse: (String) -> Unit) {
    val colors = Obs.colors
    var typed by remember(saved) { mutableStateOf(saved) }
    var shown by remember { mutableStateOf(false) }
    Rule("ring key")
    Field(
        typed, { typed = it.trim() }, "ring key", Modifier.fillMaxWidth(),
        shownAs = if (shown) VisualTransformation.None else PasswordVisualTransformation(),
    )
    Text(
        when {
            typed.isEmpty() -> "32 characters, 0 to 9 and a to f."
            typed == saved -> "The key this phone uses."
            isValidRingKey(typed) -> "Looks like a key."
            else -> "A ring key is exactly 32 characters, 0 to 9 and a to f. This one has ${typed.length}."
        },
        fontFamily = Obs.mono,
        fontSize = 11.sp,
        color = if (typed.isEmpty() || isValidRingKey(typed)) colors.muted else colors.bad,
    )
    if (typed.isNotEmpty()) ActionRow(if (shown) "Hide the key" else "Show the key") { shown = !shown }
    if (typed != saved && isValidRingKey(typed)) ActionRow("Use this key") { onUse(typed) }
}

@Composable
private fun DeletePart(ring: RingSync) {
    var sure by remember { mutableStateOf(false) }
    Rule("delete")
    Said("Every night and day on this phone goes. The ring only keeps the most recent ones, so older data comes back from a backup or not at all.")
    ActionRow(if (sure) "Tap again to delete all of it" else "Delete all ring data on this phone", danger = true) {
        if (sure) ring.resetLocalDatabase()
        sure = !sure
    }
}

@Composable
private fun DiagnosticsPart() {
    val colors = Obs.colors
    val context = LocalContext.current
    var shown by remember { mutableStateOf(false) }
    Rule("log")
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Segmented(options = listOf("hide", "show"), selectedIndex = if (shown) 1 else 0, onSelect = { shown = it == 1 })
        ActionRow("Copy all", modifier = Modifier.weight(1f)) { copyDiagnostics(context) }
    }
    if (!shown) return
    val crashes = remember { Diagnostics.previousCrashes(context) }
    if (crashes.isNotEmpty()) {
        Text(
            "${crashes.size} earlier crash log(s) kept; 'copy all' includes them.",
            fontFamily = Obs.mono, fontSize = 11.sp, color = colors.bad,
        )
    }
    Text(
        Diagnostics.transcript().takeLast(20_000),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 400.dp)
            .background(colors.rule.copy(alpha = 0.25f), RoundedCornerShape(6.dp))
            .padding(10.dp)
            .verticalScroll(rememberScrollState()),
        fontFamily = Obs.mono,
        fontSize = 10.sp,
        color = colors.ink2,
    )
}

/**
 * The permissions to ask for before a manual sync: any missing Bluetooth grants, plus
 * POST_NOTIFICATIONS on API 33+ so the ongoing sync notification can show. The notification
 * grant is best-effort — a denial doesn't stop the sync, only hides its notification.
 */
private fun syncPermissionsToRequest(context: Context): Array<String> {
    val ble = BlePermissions.missing(context)
    val notif = if (
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
        PackageManager.PERMISSION_GRANTED
    ) listOf(Manifest.permission.POST_NOTIFICATIONS) else emptyList()
    return (ble + notif).toTypedArray()
}

private fun copyDiagnostics(context: Context) {
    Diagnostics.flush()
    val crashes = Diagnostics.previousCrashes(context).joinToString("\n\n") {
        "── ${it.name} ──\n${it.readText()}"
    }
    val text = buildString {
        append(Diagnostics.transcript())
        if (crashes.isNotEmpty()) {
            append("\n\n══ previous crashes ══\n")
            append(crashes)
        }
    }
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("ringpile diagnostics", text))
}
