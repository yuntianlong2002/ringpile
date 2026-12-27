package md.thomas.openoura.health

import android.content.Context
import android.content.pm.PackageManager
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RespiratoryRateRecord
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SkinTemperatureRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.metadata.DataOrigin
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import kotlinx.coroutines.runBlocking
import md.thomas.openoura.data.DailyStat
import md.thomas.openoura.data.HealthKind
import md.thomas.openoura.data.NightRow
import md.thomas.openoura.data.Profile
import md.thomas.openoura.data.Signals
import md.thomas.openoura.data.Summary
import md.thomas.openoura.store.ProfileStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.FixMethodOrder
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.time.Instant
import java.time.LocalDate
import kotlin.reflect.KClass

/** Against the real Health Connect of an emulator (Android 15 or later), and not a stand-in. */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class HealthExportTest {
    @get:Rule
    val granted: GrantPermissionRule = GrantPermissionRule.grant(
        *HealthExport.permissions(InstrumentationRegistry.getInstrumentation().targetContext).toTypedArray(),
    )

    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val client by lazy { HealthConnectClient.getOrCreate(context) }
    private val now = System.currentTimeMillis() / 1000

    private fun night(end: Long, hours: Int = 8) = NightRow(
        startUnix = (end - hours * 3600).toDouble(), endUnix = end.toDouble(), hrvMs = 41.5, rhr = 52.0, spo2Mean = 96.4,
        breathRate = 14.2, stagesFull = List(hours * 120) { listOf(4, 2, 2, 1, 3)[it / 60 % 5] },
    )

    private fun <T : Record> read(type: KClass<T>): List<T> = runBlocking {
        // Its own ones only: from Android 15 on, asking for more without the permission is refused.
        client.readRecords(
            ReadRecordsRequest(type, TimeRangeFilter.before(Instant.now().plusSeconds(60)), dataOriginFilter = setOf(DataOrigin(context.packageName))),
        ).records
    }

    @Before
    fun clean() = runBlocking {
        assertNull(HealthExport.removeAll(context))
        HealthExport.setEnabled(context, true)
        ProfileStore.save(context, Profile(sex = "M", age = 40.0, heightM = 1.78, weightKg = 75.0, ringSize = 10.0))
    }

    @Test
    fun everyPermissionIsInTheManifest() {
        val declared = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty().toSet()
        assertEquals(emptySet<String>(), HealthExport.permissions(context) - declared)
        // Android 15 has a place for all of them.
        assertEquals(HealthKind.entries.toSet(), runBlocking { HealthExport.allowed(context) })
    }

    @Test
    fun writesUpdatesAndTakesBack() = runBlocking {
        val today = LocalDate.now()
        fun summary(steps: Double, nights: List<NightRow>) = Summary(
            nights = nights,
            activityDaily = mapOf(
                today.minusDays(1).toString() to DailyStat(steps = 8000.0, distanceM = 5600.0, activeKcal = 410.0),
                today.toString() to DailyStat(steps = steps),
            ),
        )
        val old = night(now - 86_400)
        val nap = night(now - 4 * 3600, hours = 1)

        assertNull(HealthExport.export(context, summary(300.0, listOf(old, nap))))
        val sleeps = read(SleepSessionRecord::class)
        assertEquals(2, sleeps.size)
        val first = sleeps.minBy { it.startTime }
        assertEquals(old.startUnix!!.toLong(), first.startTime.epochSecond)
        assertEquals(old.endUnix!!.toLong(), first.endTime.epochSecond)
        assertTrue(first.stages.size > 10)
        assertEquals(
            setOf(SleepSessionRecord.STAGE_TYPE_AWAKE, SleepSessionRecord.STAGE_TYPE_LIGHT, SleepSessionRecord.STAGE_TYPE_DEEP, SleepSessionRecord.STAGE_TYPE_REM),
            first.stages.map { it.stage }.toSet(),
        )
        assertEquals(listOf(41.5, 41.5), read(HeartRateVariabilityRmssdRecord::class).map { it.heartRateVariabilityMillis })
        assertEquals(listOf(52L, 52L), read(RestingHeartRateRecord::class).map { it.beatsPerMinute })
        assertEquals(2, read(OxygenSaturationRecord::class).size)
        assertEquals(2, read(RespiratoryRateRecord::class).size)
        assertEquals(1, read(DistanceRecord::class).size)
        assertEquals(1, read(ActiveCaloriesBurnedRecord::class).size)
        assertEquals(setOf(300L, 8000L), read(StepsRecord::class).map { it.count }.toSet())

        // Later the same day: more steps, in the same record; and the nap was none.
        assertNull(HealthExport.export(context, summary(900.0, listOf(old))))
        assertEquals(setOf(900L, 8000L), read(StepsRecord::class).map { it.count }.toSet())
        assertEquals(1, read(SleepSessionRecord::class).size)
        assertEquals(1, read(HeartRateVariabilityRmssdRecord::class).size)

        // A night that may go on waits, and what is there of it is changed and not replaced.
        val id = read(SleepSessionRecord::class).single().metadata.id
        val longer = old.copy(startUnix = old.startUnix!! + 4000, endUnix = old.endUnix!! + 7200)
        assertNull(HealthExport.export(context, summary(900.0, listOf(longer, night(now - 60, hours = 2)))))
        val changed = read(SleepSessionRecord::class).single()
        assertEquals(id, changed.metadata.id)
        assertEquals(longer.startUnix!!.toLong() to longer.endUnix!!.toLong(), changed.startTime.epochSecond to changed.endTime.epochSecond)
        assertTrue(HealthExport.state(context).holding)

        assertNull(HealthExport.removeAll(context))
        assertEquals(0, read(SleepSessionRecord::class).size + read(StepsRecord::class).size)
        assertTrue(!HealthExport.isEnabled(context))
    }

    @Test
    fun readingsGoThereAsCurves() = runBlocking {
        val end = now - 4 * 3600
        val nights = (6 downTo 0).map { night(end - it * 86_400L).copy(skinTemp = if (it == 0) 35.4 else 35.0) }
        val from = nights.last().startUnix!!.toLong()
        fun every(step: Int, value: (Long) -> Double) = (from until end step step.toLong()).map { listOf(it.toDouble(), value(it)) }
        val readings = Signals(
            hr = every(10) { 55.0 + it / 60 % 5 }, hrv = every(300) { 40.0 + it / 300 % 7 }, temp = every(30) { 34.0 + it / 300 % 2 * 0.2 },
            spo2 = every(60) { 96.0 },
        )
        val summary = Summary(nights = nights)
        assertNull(HealthExport.export(context, summary) { _, _ -> readings })
        assertTrue(read(HeartRateRecord::class).sumOf { it.samples.size } >= 8 * 60 - 1)
        // One for each night at waking, and one every five minutes of the last.
        assertTrue(read(HeartRateVariabilityRmssdRecord::class).size in 7 + 96..7 + 97)
        assertTrue(read(OxygenSaturationRecord::class).size in 7 + 96..7 + 97)
        val warmth = read(SkinTemperatureRecord::class).single()
        assertTrue(warmth.deltas.size in 96..97)
        // The middle and not the mean: with an odd number of steps between two values the mean lies elsewhere.
        val steps = warmth.deltas.map { it.delta.inCelsius }.sorted()
        assertEquals(0.4, (steps[steps.size / 2] + steps[(steps.size - 1) / 2]) / 2, 0.011)
        assertEquals(34.1, warmth.baseline!!.inCelsius + warmth.deltas.map { it.delta.inCelsius }.average(), 0.03)

        // The same once more changes nothing, and everything can be taken back.
        val before = read(HeartRateVariabilityRmssdRecord::class).map { it.metadata.id to it.metadata.lastModifiedTime }.toSet()
        assertNull(HealthExport.export(context, summary) { _, _ -> readings })
        assertEquals(before, read(HeartRateVariabilityRmssdRecord::class).map { it.metadata.id to it.metadata.lastModifiedTime }.toSet())
        assertNull(HealthExport.removeAll(context))
        assertEquals(0, read(SkinTemperatureRecord::class).size + read(HeartRateRecord::class).size + read(OxygenSaturationRecord::class).size)
    }

    /**
     * Two hundred records go at once; two years of nights are many times that. An app reads back no more than
     * 30 days, so this runs last and leaves them there for check-emulator.sh to count in Android's own database.
     */
    @Test
    fun yearsOfNightsGoAtOnce() = runBlocking {
        val nights = (1..730).map { night(now - it * 86_400L) }
        assertNull(HealthExport.export(context, Summary(nights = nights)))
    }
}
