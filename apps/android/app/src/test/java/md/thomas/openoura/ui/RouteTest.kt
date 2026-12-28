package md.thomas.openoura.ui

import md.thomas.openoura.data.How
import md.thomas.openoura.data.VitalKind
import org.junit.Assert.assertEquals
import org.junit.Test

class RouteTest {
    @Test
    fun `every place reads back as itself`() {
        val all = listOf(
            Route.Home, Route.DayReport("2026-12-23", true), Route.DayReport("2026-12-23", false), Route.AllDays,
            Route.Sync, Route.Battery, Route.Find, Route.Breathe, Route.Profile, Route.SleepDebt, Route.Settings, Route.Health,
        ) + VitalKind.entries.flatMap { listOf(Route.Vital(it), Route.Vital(it, day = true)) } +
            How.entries.map { Route.Explain(it) } + Route.Explain(null)
        for (route in all) assertEquals(route, Route.parse(route.format()))
        assertEquals(Route.Home, Route.parse("somewhere older"))
        // Another app can start this one with anything at all.
        for (line in listOf("", "day", "day tomorrow true", "vital", "vital NOTHING", "how NOTHING")) assertEquals(Route.Home, Route.parse(line))
    }
}
