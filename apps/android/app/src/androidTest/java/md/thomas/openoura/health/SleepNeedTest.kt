package md.thomas.openoura.health

import android.os.SystemClock
import androidx.activity.compose.setContent
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import md.thomas.openoura.MainActivity
import md.thomas.openoura.data.SleepDebtDay
import md.thomas.openoura.data.SleepDebtSummary
import md.thomas.openoura.store.SleepNeedStore
import md.thomas.openoura.ui.OpenOuraTheme
import md.thomas.openoura.ui.SleepDebtScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class SleepNeedTest {
    private val phone = InstrumentationRegistry.getInstrumentation()
    private val context = phone.targetContext

    @Test
    fun theNeedIsKeptWhereTheCoreReadsIt() {
        SleepNeedStore.save(context, 7.0)
        assertEquals("""{"hours":7.0}""", File(context.filesDir, "sleep_need.json").readText())
        assertEquals(7.0, SleepNeedStore.load(context)!!, 0.0)
        SleepNeedStore.save(context, null)
        assertNull(SleepNeedStore.load(context))
    }

    /** Leaves a picture of the page for check-emulator.sh. */
    @Test
    fun thePageShowsTheNeed() {
        val days = (1..14).map { SleepDebtDay("2026-12-%02d".format(it), 400.0 + it * 5, 420.0, null, it * 10.0, it) }
        ActivityScenario.launch(MainActivity::class.java).use { shown ->
            shown.moveToState(Lifecycle.State.RESUMED)
            shown.onActivity { activity ->
                activity.setContent {
                    OpenOuraTheme(false) {
                        SleepDebtScreen(SleepDebtSummary(140.0, 20.0, true, 7.0, true, 14, 14, "none", days), told = 7.0) {}
                    }
                }
            }
            SystemClock.sleep(3000)
            phone.uiAutomation.executeShellCommand("screencap -p /data/local/tmp/sleep-need.png").close()
            SystemClock.sleep(3000)
        }
    }
}
