package md.thomas.openoura.ui

import androidx.compose.animation.fadeIn
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.ui.Alignment
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import md.thomas.openoura.data.How
import md.thomas.openoura.ble.BlePermissions
import kotlinx.coroutines.delay
import java.time.LocalDate
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.runtime.DisposableEffect
import md.thomas.openoura.ble.RingSync
import md.thomas.openoura.ble.RingSyncWorker
import md.thomas.openoura.ble.SyncScheduler
import md.thomas.openoura.data.VitalKind
import md.thomas.openoura.store.ProfileStore
import md.thomas.openoura.store.SleepNeedStore

/**
 * Destinations. iOS presents these as sheets over a single root; here they are
 * full-screen destinations with system-back wired up, which is the platform's idiom for
 * the same "drill in and come back" shape.
 */
sealed interface Route {
    data object Home : Route
    data class DayReport(val day: String, val sleep: Boolean) : Route
    data object AllDays : Route
    data object Sync : Route
    data object Battery : Route
    data object Find : Route
    data object Breathe : Route
    data object Profile : Route
    data object SleepDebt : Route
    data class Vital(val kind: VitalKind, val day: Boolean = false) : Route
    data object Settings : Route
    data object Health : Route
    /** How a number is worked out, or the list of them. */
    data class Explain(val how: How?) : Route

    /** One line that [parse] reads back, so the place survives a rotation, dark mode and a killed process. */
    fun format(): String = when (this) {
        Home -> "home"
        is DayReport -> "day $day $sleep"
        AllDays -> "days"
        Sync -> "sync"
        Battery -> "battery"
        Find -> "find"
        Breathe -> "breathe"
        Profile -> "profile"
        SleepDebt -> "debt"
        is Vital -> "vital ${kind.name}" + if (day) " day" else ""
        Settings -> "settings"
        Health -> "health"
        is Explain -> "how" + how?.let { " ${it.name}" }.orEmpty()
    }

    companion object {
        /** A line that makes no sense is the front page: other apps can send one too. */
        fun parse(line: String): Route = runCatching { read(line.split(" ")) }.getOrDefault(Home)

        private fun read(parts: List<String>): Route =
            when (parts[0]) {
                "day" -> DayReport(LocalDate.parse(parts[1]).toString(), parts[2].toBoolean())
                "days" -> AllDays
                "sync" -> Sync
                "battery" -> Battery
                "find" -> Find
                "breathe" -> Breathe
                "profile" -> Profile
                "debt" -> SleepDebt
                "vital" -> Vital(VitalKind.valueOf(parts[1]), parts.getOrNull(2) == "day")
                "settings" -> Settings
                "health" -> Health
                "how" -> Explain(parts.getOrNull(1)?.let(How::valueOf))
                else -> Home
            }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppNav(vm: SummaryViewModel, ring: RingSync, asked: Route? = null, onAsked: () -> Unit = {}, modifier: Modifier = Modifier) {
    val colors = Obs.colors
    val context = LocalContext.current
    // Where the user has been: back goes one step, from a day to the list it was opened from.
    var trail by rememberSaveable { mutableStateOf(listOf(Route.Home.format())) }
    val route = Route.parse(trail.last())
    // Every page on the way stands as it was left when one comes back to it: how far down, and what was open.
    val places = rememberSaveableStateHolder()
    val layer = remember { floatArrayOf(0f) } // the newest page on top, also on the way back
    fun place(step: Int) = "$step ${trail[step]}"
    fun cutTo(size: Int) {
        for (step in size until trail.size) places.removeState(place(step))
        trail = trail.take(size)
    }
    fun back() { if (trail.size > 1) cutTo(trail.size - 1) }
    fun go(to: Route) {
        // To a page that is on the way already is back to it, so that no one walks in circles.
        val on = trail.indexOf(to.format())
        if (on > 0) cutTo(on)
        trail = trail + to.format()
    }
    var profileKnown by remember { mutableStateOf(ProfileStore.path(context).exists()) }

    BackHandler(enabled = trail.size > 1) { back() }

    LaunchedEffect(asked) {
        if (asked == null) return@LaunchedEffect
        cutTo(1)
        go(asked)
        onAsked()
    }

    // Pulled down on the front page. The mark goes again by itself: the line under the name says the rest.
    val pull = rememberPullToRefreshState()
    var pulled by remember { mutableStateOf(false) }
    var wanted by remember { mutableStateOf(false) }
    if (pulled) LaunchedEffect(Unit) { delay(1200); pulled = false }
    fun syncFromHere() {
        // What is missing has to be asked for, and that page knows how.
        if (!ring.hasStoredKey() || !BlePermissions.granted(context)) return go(Route.Sync)
        pulled = true
        wanted = true
        if (!ring.busy) ring.sync()
    }

    // Opportunistic refresh on launch and when returning to the app — the same policy as
    // iOS's scenePhase hook, now routed through the same WorkManager worker as every other
    // sync. The worker applies the cooldown / eager-resume decision, and the KEEP policy
    // plus the engine's process lock make it a no-op when a background sync is already
    // running.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START) {
                SyncScheduler.syncNow(context, RingSyncWorker.SOURCE_AUTOMATIC)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // A sync that lands while a screen is open should refresh the rendered summary.
    LaunchedEffect(ring.lastSummary) {
        if (ring.lastSummary != null) vm.reload()
    }

    // Calories are weight times movement: with a guessed weight they are nobody's.
    val s = remember(vm.summary, profileKnown) {
        vm.summary?.let { all ->
            if (profileKnown) all else all.copy(
                activityDaily = all.activityDaily.mapValues { it.value.copy(activeKcal = null, totalKcal = null) }
            )
        }
    }
    // enableEdgeToEdge() lets the Quiet Ink paper fill the window, but then EVERY
    // destination must keep its controls out from under the system bars — a header drawn
    // there is not merely ugly, it is untappable, because the system consumes the touch.
    // Applying it once here covers destinations that take no modifier of their own.
    val base = Modifier.fillMaxSize()

    Box(
        modifier
            .fillMaxSize()
            .background(colors.paper)
            .windowInsetsPadding(WindowInsets.safeDrawing)
    ) {
    // A screen about data that is not there (any more) is left on its own.
    val empty = s == null && (route is Route.DayReport || route == Route.AllDays || route == Route.Battery || route is Route.Vital)
    if (empty || (route == Route.SleepDebt && s?.sleepDebt == null)) LaunchedEffect(route) { back() }

    CompositionLocalProvider(LocalHow provides { go(Route.Explain(it)) }) {
    // The next page comes up over the one before, which stays until it is covered: no empty moment between them.
    AnimatedContent(
        targetState = place(trail.lastIndex),
        transitionSpec = {
            ContentTransform(fadeIn(tween(160)), ExitTransition.KeepUntilTransitionsFinished, ++layer[0], sizeTransform = null)
        },
        label = "page",
    ) { here ->
    Box(Modifier.fillMaxSize().background(colors.paper)) {
    places.SaveableStateProvider(here) {
    when (val r = Route.parse(here.substringAfter(' '))) {
        Route.Home -> PullToRefreshBox(
            isRefreshing = pulled, onRefresh = ::syncFromHere, state = pull,
            indicator = { PullToRefreshDefaults.Indicator(pull, pulled, Modifier.align(Alignment.TopCenter), containerColor = colors.raised, color = colors.ink) },
        ) { RootScreen(
            vm = vm,
            s = s,
            syncBusy = ring.busy,
            recentlySynced = ring.wasRecentlySynced(),
            onOpenSync = { go(Route.Sync) },
            onOpenProfile = { go(Route.Profile) },
            onOpenDay = { day, sleep -> go(Route.DayReport(day, sleep)) },
            onOpenAllDays = { go(Route.AllDays) },
            onOpenSleepDebt = { go(Route.SleepDebt) },
            onOpenVital = { go(Route.Vital(it)) },
            onOpenPulse = { go(Route.Vital(VitalKind.HEART_RATE, day = true)) },
            onBreathe = { go(Route.Breathe) },
            pulse = ring.pulse,
            onMeasure = ring::measurePulse,
            onStopMeasuring = ring::stopPulse,
            lastSyncAtMs = ring.lastSuccessfulSyncAtMs,
            profileKnown = profileKnown,
            moves = ring.moves,
            sleeps = ring.sleeps,
            onOpenSettings = { go(Route.Settings) },
            trouble = ring.trouble?.takeIf { wanted && !ring.busy && !pulled }?.let {
                syncFace(false, false, null, it, ring.lastSuccessfulSyncAtMs, hasNights = true, System.currentTimeMillis()).title + "."
            },
            modifier = base,
        ) }

        is Route.DayReport -> if (s != null) DayReportScreen(
            s = s,
            opened = r.day,
            startOnSleep = r.sleep,
            moves = ring.moves,
            sleeps = ring.sleeps,
            onMoves = { ring.say(it); vm.reload() },
            onSleeps = { ring.say(it); vm.reload() },
            loading = vm.loading,
            modifier = base,
        )

        Route.AllDays -> if (s != null) AllDaysScreen(s = s, onOpenDay = { go(Route.DayReport(it, true)) })

        Route.SleepDebt -> {
            val debt = s?.sleepDebt
            if (debt != null) SleepDebtScreen(debt, told = SleepNeedStore.load(context)) {
                SleepNeedStore.save(context, it)
                vm.reload()
            }
        }

        is Route.Vital -> if (s != null) VitalTrendScreen(
            s = s,
            kind = r.kind,
            startOnDay = r.day,
        )

        Route.Battery -> if (s != null) BatteryScreen(s)

        Route.Breathe -> BreathScreen(ring)

        Route.Find -> FindScreen(ring)

        Route.Sync -> SyncScreen(
            ring = ring,
            s = s,
            onOpenSettings = { go(Route.Settings) },
            onOpenBattery = { go(Route.Battery) },
            onFind = { go(Route.Find) },
        )

        is Route.Explain -> HowScreen(r.how, onOpen = { go(Route.Explain(it)) }, onOpenAll = { go(Route.Explain(null)) })

        Route.Settings -> SettingsScreen(
            ring = ring,
            featureLast = s?.featureLast.orEmpty(),
            onOpenRing = { go(Route.Sync) },
            onFind = { go(Route.Find) },
            onOpenProfile = { go(Route.Profile) },
            onOpenHealth = { go(Route.Health) },
            onRestored = {
                ring.reread()
                profileKnown = ProfileStore.path(context).exists()
                vm.reload()
            },
            onOpenHow = { go(Route.Explain(null)) },
        )

        Route.Health -> HealthScreen(s)

        Route.Profile -> ProfileScreen(
            initial = s?.profile ?: ProfileStore.load(context),
            onSave = {
                ProfileStore.save(context, it)
                profileKnown = true
                // profile.json feeds build_summary (BMR, VO₂max, the CVA demographics),
                // so a change means the summary has to be rebuilt.
                vm.reload()
            },
            onBack = ::back,
        )
    }
    }
    }
    }
    }
    }
}
