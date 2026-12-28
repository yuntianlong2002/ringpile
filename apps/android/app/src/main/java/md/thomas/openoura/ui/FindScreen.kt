package md.thomas.openoura.ui

import android.media.AudioManager
import android.media.ToneGenerator
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleStartEffect
import kotlinx.coroutines.delay
import md.thomas.openoura.ble.BlePermissions
import md.thomas.openoura.ble.RingFinder
import md.thomas.openoura.ble.RingSync
import md.thomas.openoura.data.Nearness

/** Looking for a ring that was mislaid, by how strongly the phone hears it. */
@Composable
fun FindScreen(ring: RingSync) {
    val context = LocalContext.current
    val finder = remember { RingFinder(context.applicationContext) }
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    var since by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    var taken by remember { mutableStateOf(false) }
    var beep by rememberSaveable { mutableStateOf(false) }

    LifecycleStartEffect(finder) {
        since = SystemClock.elapsedRealtime()
        finder.start()
        onStopOrDispose { finder.stop() }
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { finder.start() }

    // One looks at the boxes and not at the phone.
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
    LaunchedEffect(finder) {
        while (true) {
            now = SystemClock.elapsedRealtime()
            if (finder.problem == null) finder.hold()
            taken = finder.connected()
            delay(500)
        }
    }

    val followed = Nearness.follow(finder.rings, finder.mine, now)
    val near = followed?.let { finder.rings[it] } ?: Nearness()
    val strength = near.now(now)
    if (beep) Beeps { finder.rings[Nearness.follow(finder.rings, finder.mine, SystemClock.elapsedRealtime())]?.now(SystemClock.elapsedRealtime()) }

    Sheet("Find my ring") {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            when (finder.problem) {
                RingFinder.Problem.NO_PERMISSION -> {
                    Said(BlePermissions.rationale(), strong = true)
                    ActionRow("Allow it") { ask.launch(BlePermissions.missing(context).toTypedArray()) }
                }
                RingFinder.Problem.BLUETOOTH_OFF -> {
                    Said("Bluetooth is off. Turn it on, and look again.", strong = true)
                    ActionRow("Look again") { finder.start() }
                }
                RingFinder.Problem.FAILED -> {
                    Said("Android did not let the app listen. Wait half a minute, and look again.", strong = true)
                    ActionRow("Look again") { finder.start() }
                }
                null -> {
                    FindFace(near, now, waitedMs = now - since)
                    if (strength == null && (taken || ring.busy && ring.linked)) Said(
                        if (ring.busy) "The app is fetching data from the ring, so it is within reach. The strength comes when that is done."
                        else "The ring is connected to this phone, and then it does not call out. Force-stop the Oura app if you have it.",
                        strong = true,
                    ) else if (strength != null && finder.mine != null && followed != finder.mine) {
                        Said("This may be somebody else's ring: it is not the one this app knows.", strong = true)
                    } else if (strength == null && now - since > 20_000) Said(
                        if (finder.others == 0) "The phone hears no Bluetooth at all. Turn Bluetooth off and on again."
                        else "Other Bluetooth things are heard, but not the ring. Go to another room and wait there a little: lying still, it calls out seldom.",
                        strong = true,
                    )
                    ActionRow("Start over, for the next box", enabled = near.best != null) { finder.again() }
                    Toggle("Beep", "Faster when it is closer, so you can look at the boxes.", beep) { beep = it }
                }
            }

            Rule("how to look")
            Said("Hold the phone against a box for ten seconds, and note the strongest. Then start over at the next one. The box with the number closest to 0 is the one.")
            Said("Two boxes much alike? Carry one of them to another room, and measure there.")
            Said("The strength is no distance. Metal, a full box or your own hand can take away as much as a few meters do.")
            Said("It only works while the ring has battery left. While this page is open, the app does not sync.")
        }
    }
}

/** How near it is, as far as one can tell. */
@Composable
fun FindFace(near: Nearness, now: Long, waitedMs: Long) {
    val colors = Obs.colors
    val strength = near.now(now)
    val place = strength?.let(Nearness::place)
    val filled by animateFloatAsState(strength?.let(Nearness::share) ?: 0f, tween(400), label = "strength")
    val color = when (place) {
        Nearness.Place.HERE, Nearness.Place.CLOSE -> colors.good
        else -> colors.ink
    }
    Column(
        Modifier.fillMaxWidth().padding(top = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(200.dp), contentAlignment = Alignment.Center) {
            // It grows from the middle outwards, as one comes nearer.
            Canvas(Modifier.fillMaxSize()) {
                val edge = 2.dp.toPx()
                val most = size.minDimension / 2 - edge
                drawCircle(colors.rule, most, style = Stroke(edge))
                if (strength != null) drawCircle(color.copy(alpha = 0.18f), most * (0.3f + 0.7f * filled))
                if (strength != null) drawCircle(color, most * (0.3f + 0.7f * filled), style = Stroke(edge * 2))
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(strength?.toString() ?: "…", fontFamily = Obs.mono, fontSize = 40.sp, fontWeight = FontWeight.Medium, color = colors.ink)
                Text("dBm", fontFamily = Obs.mono, fontSize = 11.sp, color = colors.ink2)
            }
        }
        val quiet = near.quietMs(now)
        Text(
            place?.title ?: if (quiet == null) "Listening" else "Lost it",
            Modifier.padding(top = 4.dp).semantics { liveRegion = LiveRegionMode.Polite },
            fontFamily = Obs.serif, fontSize = 24.sp, fontWeight = FontWeight.Medium, color = colors.ink, textAlign = TextAlign.Center,
        )
        Text(
            place?.line ?: when {
                quiet != null -> "Not heard for ${quiet / 1000} s. Go back a little to where it was."
                waitedMs < 20_000 -> "It can take a while until the ring calls out."
                else -> "Nothing from the ring yet."
            },
            fontFamily = Obs.prose, fontSize = 14.sp, lineHeight = 20.sp, color = colors.ink2, textAlign = TextAlign.Center,
        )
        val going = when (near.trend(now)) {
            Nearness.Trend.CLOSER -> "↑ getting closer"
            Nearness.Trend.FARTHER -> "↓ getting farther"
            Nearness.Trend.SAME -> "about the same"
            null -> ""
        }
        // Its line stays when there is nothing to say, so that nothing jumps.
        Text(going, fontFamily = Obs.mono, fontSize = 14.sp, color = if (going.startsWith("↑")) colors.good else colors.ink2)
        ObsStat("strongest so far", near.best?.let { "${it.dbm} dBm, ${ago(now - it.atMs)}" } ?: "-")
    }
}

private fun ago(ms: Long): String = if (ms < 3_000) "now" else if (ms < 120_000) "${ms / 1000} s ago" else "${ms / 60_000} min ago"

@Composable
private fun Beeps(strength: () -> Int?) {
    LaunchedEffect(Unit) {
        // Some phones have none to give.
        val tone = runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 70) }.getOrNull() ?: return@LaunchedEffect
        try {
            while (true) {
                val dbm = strength()
                if (dbm != null) tone.startTone(ToneGenerator.TONE_PROP_BEEP, 50)
                delay(if (dbm == null) 500L else (1500 - 1350 * Nearness.share(dbm)).toLong())
            }
        } finally {
            tone.release()
        }
    }
}
