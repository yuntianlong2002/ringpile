package md.thomas.openoura.notify

import md.thomas.openoura.data.NightRow
import md.thomas.openoura.data.SleepMetrics
import md.thomas.openoura.data.SleepScore
import md.thomas.openoura.data.Summary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime

class RemindersTest {
    private val hour = 3_600_000L
    private val day = 24 * hour
    private val night = NightRow(
        ymd = "2026-12-22", wakeYmd = "2026-12-23", start = "22:48", end = "06:09", inBedH = 7.4,
        hrvMs = 52.0, rhr = 52.0, sleepScore = SleepScore(84.0),
        metrics = SleepMetrics(419.0, 11.0, 54.0, 8.0, 3, 5, 3.6),
    )
    private val summary = Summary(nights = listOf(night))
    private fun clock(time: String) = LocalDateTime.parse("2026-12-23T$time")

    @Test
    fun `last night is told once, in the morning, after it has ended`() {
        val nudge = Reminders.morning(summary, clock("07:10"), null)!!
        assertEquals("6 h 59 min asleep", nudge.title)
        assertEquals("HRV 52 ms · resting heart rate 52", nudge.text)
        assertNull("told already", Reminders.morning(summary, clock("07:20"), nudge.mark))
        assertNull("may still be asleep", Reminders.morning(summary, clock("06:15"), null))
        assertNull("the day has begun", Reminders.morning(summary, clock("14:00"), null))
    }

    @Test
    fun `an old night or a nap is no morning message`() {
        assertNull(Reminders.morning(summary, LocalDateTime.parse("2026-12-24T07:10"), null))
        assertNull(Reminders.morning(Summary(nights = listOf(night.copy(inBedH = 1.0))), clock("07:10"), null))
        assertNull(Reminders.morning(Summary(), clock("07:10"), null))
    }

    @Test
    fun `a night without stages says time in bed`() {
        val bare = Summary(nights = listOf(night.copy(metrics = null, sleepScore = null)))
        assertEquals("7 h 24 min in bed", Reminders.morning(bare, clock("07:10"), null)!!.title)
    }

    @Test
    fun `the battery is told once until it has been charged`() {
        assertNotNull(Reminders.battery(20, null))
        assertNull(Reminders.battery(21, null))
        assertNull(Reminders.battery(12, "low"))
        assertNull(Reminders.battery(null, null))
    }

    @Test
    fun `silence is told once, after a day, and again only for the next silence`() {
        val last = 1_798_000_000_000L
        assertNull(Reminders.noSync(last, last + 23 * hour, null))
        val nudge = Reminders.noSync(last, last + 25 * hour, null)!!
        assertEquals("Nothing from the ring since yesterday", nudge.title)
        assertNull(Reminders.noSync(last, last + 30 * hour, nudge.mark))
        assertEquals("Nothing from the ring for 3 days", Reminders.noSync(last + 1, last + 3 * day + hour, nudge.mark)!!.title)
        assertNull("never synced: nothing has gone quiet", Reminders.noSync(0, last, null))
    }

    @Test
    fun `a backup that fails is told when it lasts`() {
        val now = 1_798_000_000_000L
        assertNull(Reminders.backupStuck(true, now - day, "no room", now, null))
        val nudge = Reminders.backupStuck(true, now - 4 * day, "no room", now, null)!!
        assertNull(Reminders.backupStuck(true, now - 4 * day, "no room", now, nudge.mark))
        assertNull(Reminders.backupStuck(true, now - 4 * day, null, now, null))
        assertNull(Reminders.backupStuck(false, null, "no room", now, null))
    }
}
