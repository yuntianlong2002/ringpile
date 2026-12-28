package md.thomas.openoura.health

import android.content.Intent
import android.os.SystemClock
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import md.thomas.openoura.MainActivity
import md.thomas.openoura.ble.BlePermissions
import md.thomas.openoura.ble.RingFinder
import md.thomas.openoura.ble.SyncEngine
import md.thomas.openoura.data.Heard
import md.thomas.openoura.data.Nearness
import md.thomas.openoura.ui.FindFace
import md.thomas.openoura.ui.OpenOuraTheme
import md.thomas.openoura.ui.Sheet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** There is no ring here, so: that Android lets it listen, and how the page looks. */
@RunWith(AndroidJUnit4::class)
class FindRingTest {
    private val phone = InstrumentationRegistry.getInstrumentation()
    private val context = phone.targetContext

    private fun picture(name: String) {
        SystemClock.sleep(3000)
        phone.uiAutomation.executeShellCommand("screencap -p /data/local/tmp/$name.png").close()
        SystemClock.sleep(3000)
    }

    @Test
    fun itListensAndKeepsSyncsAwayMeanwhile() {
        for (permission in BlePermissions.required()) phone.uiAutomation.grantRuntimePermission(context.packageName, permission)
        phone.uiAutomation.executeShellCommand("svc bluetooth enable").close()
        SystemClock.sleep(5000)
        lateinit var finder: RingFinder
        phone.runOnMainSync { finder = RingFinder(context).also { it.start() } }
        SystemClock.sleep(3000)
        assertNull(finder.problem)
        assertTrue(SyncEngine.isRunning())
        // Stopping twice lets go once: the lock may be somebody else's by then.
        phone.runOnMainSync { finder.stop(); finder.stop() }
        assertFalse(SyncEngine.isRunning())

        val open = Intent(context, MainActivity::class.java).putExtra("open", "find")
        ActivityScenario.launch<MainActivity>(open).use { shown ->
            shown.moveToState(Lifecycle.State.RESUMED)
            picture("find-page")
            assertTrue(SyncEngine.isRunning())
        }
        SystemClock.sleep(1000)
        assertFalse(SyncEngine.isRunning())
    }

    @Test
    fun thePageShowsHowNearItIs() {
        val near = (0..24).fold(Nearness()) { n, i -> n.plus(Heard(i * 500L, -90 + i * 32 / 24)) }
        assertEquals(Nearness.Trend.CLOSER, near.trend(12_000))
        ActivityScenario.launch(MainActivity::class.java).use { shown ->
            shown.moveToState(Lifecycle.State.RESUMED)
            shown.onActivity { it.setContent { OpenOuraTheme(false) { Sheet("Find my ring") { Column { FindFace(near, 12_000, 12_000) } } } } }
            picture("find")
        }
    }
}
