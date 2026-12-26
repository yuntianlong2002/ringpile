package md.thomas.openoura

import md.thomas.openoura.data.Degrees
import md.thomas.openoura.ui.Route
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import md.thomas.openoura.ble.RingSync
import md.thomas.openoura.ui.AppNav
import md.thomas.openoura.ui.Look
import md.thomas.openoura.ui.StageLook
import md.thomas.openoura.ui.OpenOuraTheme
import md.thomas.openoura.ui.SummaryViewModel

class MainActivity : ComponentActivity() {
    /** The page a notification that was tapped is about, until it has been opened. */
    private var asked by mutableStateOf<Route?>(null)

    private fun ask(intent: Intent?) {
        // Coming back through the list of recent apps hands over the old intent once more.
        if (intent == null || intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        // Health Connect asks what the app does with it: up to Android 13 the one way, later the other.
        asked = if (intent.action in ABOUT_HEALTH) Route.Health
        else intent.getStringExtra(OPEN)?.let(Route::parse)?.takeIf { it != Route.Home }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        ask(intent)
    }

    companion object {
        const val OPEN = "open"
        private val ABOUT_HEALTH = setOf("androidx.health.ACTION_SHOW_PERMISSIONS_RATIONALE", "android.intent.action.VIEW_PERMISSION_USAGE")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        Degrees.load()
        Look.load(this)
        StageLook.load(this)
        if (savedInstanceState == null) ask(intent)
        setContent {
            val dark = Look.now.dark(isSystemInDarkTheme())
            // The clock and the battery sign follow the app, also when it differs from the phone.
            DisposableEffect(dark) {
                val bars = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark }
                enableEdgeToEdge(bars, bars)
                onDispose { }
            }
            OpenOuraTheme(dark) {
                val vm: SummaryViewModel = viewModel()
                val ring: RingSync = viewModel()
                // System-bar insets are applied once inside AppNav, so every destination
                // gets them rather than only the ones that accept a modifier.
                AppNav(vm = vm, ring = ring, asked = asked, onAsked = { asked = null })
            }
        }
    }
}
