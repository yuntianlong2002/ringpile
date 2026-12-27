package md.thomas.openoura.health

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.permission.HealthPermission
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
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.time.TimeRangeFilter
import androidx.health.connect.client.units.Energy
import androidx.health.connect.client.units.Length
import androidx.health.connect.client.units.Percentage
import androidx.health.connect.client.units.Temperature
import androidx.health.connect.client.units.TemperatureDelta
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import md.thomas.openoura.ble.SyncScheduler
import md.thomas.openoura.core.Core
import md.thomas.openoura.data.HealthEntry
import md.thomas.openoura.data.HealthKind
import md.thomas.openoura.data.HealthPlan
import md.thomas.openoura.data.HealthSent
import md.thomas.openoura.data.Signals
import md.thomas.openoura.data.Summary
import md.thomas.openoura.diag.Diagnostics.log
import md.thomas.openoura.store.Prefs
import md.thomas.openoura.store.ProfileStore
import md.thomas.openoura.store.ZoneLog
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.ZoneOffset
import kotlin.math.roundToLong
import kotlin.reflect.KClass

/**
 * Hands the ring's data to Health Connect. It only ever writes: it asks for no permission to read.
 * Off until the user turns it on (ui/HealthScreen.kt).
 *
 * What to write is worked out in [HealthPlan]. A list of what was written is kept here, so an export
 * sends what is new or changed and not years of nights every time.
 */
object HealthExport {
    /** How far back single readings go. All of it is looked at every time and only what is new is sent. Nights go back all the way. */
    private const val READINGS_S = 30L * 86_400

    /** Health Connect takes 1000 records at once; an hour of pulse is a big one. */
    private const val AT_ONCE = 200

    private const val SENT = "health_sent.txt"
    private const val LAST_AT = "health.export.at"
    private const val PROBLEM = "health.export.problem"
    private const val HOLDING = "health.export.holding"
    private const val PROVIDER = "com.google.android.apps.healthdata"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val one = Mutex()

    /** Whether Health Connect can be used, or has to be installed or updated first. */
    enum class Status { READY, NEEDS_INSTALL, NOT_HERE }

    /** [holding]: there is a night that may not be over, and it waits. */
    data class State(val on: Boolean, val lastAtMs: Long?, val problem: String?, val holding: Boolean)

    private fun type(kind: HealthKind): KClass<out Record> = when (kind) {
        HealthKind.SLEEP -> SleepSessionRecord::class
        HealthKind.HRV, HealthKind.HRV_CURVE -> HeartRateVariabilityRmssdRecord::class
        HealthKind.RESTING_PULSE -> RestingHeartRateRecord::class
        HealthKind.PULSE -> HeartRateRecord::class
        HealthKind.OXYGEN, HealthKind.OXYGEN_CURVE -> OxygenSaturationRecord::class
        HealthKind.BREATHING -> RespiratoryRateRecord::class
        HealthKind.SKIN_TEMPERATURE -> SkinTemperatureRecord::class
        HealthKind.STEPS -> StepsRecord::class
        HealthKind.DISTANCE -> DistanceRecord::class
        HealthKind.CALORIES -> ActiveCaloriesBurnedRecord::class
    }

    private fun permission(kind: HealthKind): String = HealthPermission.getWritePermission(type(kind))

    /** What this phone's Health Connect has a place for. An older one knows no skin temperature. */
    fun kinds(context: Context): Set<HealthKind> {
        if (status(context) != Status.READY) return emptySet()
        val warmth = HealthConnectClient.getOrCreate(context).features.getFeatureStatus(HealthConnectFeatures.FEATURE_SKIN_TEMPERATURE) ==
            HealthConnectFeatures.FEATURE_STATUS_AVAILABLE
        return HealthKind.entries.filter { warmth || it != HealthKind.SKIN_TEMPERATURE }.toSet()
    }

    /** The same ones as in the manifest. A permission that is not there too is refused without a word. */
    fun permissions(context: Context): Set<String> = kinds(context).map(::permission).toSet()

    fun status(context: Context): Status = when (HealthConnectClient.getSdkStatus(context)) {
        HealthConnectClient.SDK_AVAILABLE -> Status.READY
        HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> Status.NEEDS_INSTALL
        else -> Status.NOT_HERE
    }

    fun state(context: Context): State = Prefs.of(context).let { prefs ->
        State(
            on = prefs.getBoolean(Prefs.HEALTH_EXPORT_ENABLED, false),
            lastAtMs = prefs.getLong(LAST_AT, 0L).takeIf { it > 0 },
            problem = prefs.getString(PROBLEM, null),
            holding = prefs.getBoolean(HOLDING, false),
        )
    }

    fun isEnabled(context: Context): Boolean = state(context).on

    fun setEnabled(context: Context, enabled: Boolean) =
        Prefs.of(context).edit().putBoolean(Prefs.HEALTH_EXPORT_ENABLED, enabled).remove(PROBLEM).apply()

    /** What the user lets this app write now. It can be taken back in Android's settings at any time. */
    suspend fun allowed(context: Context): Set<HealthKind> {
        if (status(context) != Status.READY) return emptySet()
        val granted = HealthConnectClient.getOrCreate(context).permissionController.getGrantedPermissions()
        return kinds(context).filter { permission(it) in granted }.toSet()
    }

    /** Health Connect's own page, where every kind can be turned on and off. */
    fun settings(): Intent = Intent(HealthConnectClient.ACTION_HEALTH_CONNECT_SETTINGS)

    /** Where Android 13 and older get Health Connect from. */
    fun install(): Intent = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$PROVIDER"))

    /** After every load on the screen. */
    fun push(context: Context, summary: Summary) {
        if (isEnabled(context)) scope.launch { export(context, summary) }
    }

    /** After a sync with the app closed, when no screen is there to load anything. */
    suspend fun afterSync(context: Context) = withContext(Dispatchers.IO) {
        if (isEnabled(context)) export(context, Core.base(context))
    }

    /** Write what is new. Never throws: this must not break a sync or a screen. Answers what went wrong. */
    suspend fun export(
        context: Context,
        summary: Summary,
        readings: (Double, Double) -> Signals = { from, to -> Core.signals(context, from, to) },
    ): String? = one.withLock {
        withContext(Dispatchers.IO) {
            if (summary.error != null || !isEnabled(context) || status(context) != Status.READY) return@withContext null
            val problem = try {
                write(context, summary, readings)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e.message ?: e.toString()
            }
            Prefs.of(context).edit().apply {
                if (problem == null) putLong(LAST_AT, System.currentTimeMillis()).remove(PROBLEM) else putString(PROBLEM, problem)
            }.apply()
            if (problem != null) log("health", "export FAILED: $problem")
            problem
        }
    }

    private suspend fun write(context: Context, summary: Summary, readings: (Double, Double) -> Signals): String? {
        val may = allowed(context)
        if (may.isEmpty()) return "Health Connect no longer lets this app write anything."
        val client = HealthConnectClient.getOrCreate(context)
        val sent = LinkedHashMap(read(context))
        val now = System.currentTimeMillis() / 1000

        // From a whole hour on, or the first hour would be replaced by the rest of itself.
        val since = (now - READINGS_S) / 3600 * 3600
        val clock = ZoneLog.clock(context)
        val prefs = Prefs.of(context)
        val upTo = (prefs.getLong(Prefs.LAST_SUCCESSFUL_SYNC_AT, 0L) / 1000).takeIf { it in 1..now } ?: now
        val plan = HealthPlan.keepNames(
            HealthPlan.of(summary, readings(since.toDouble(), now.toDouble()), since, clock, now, ProfileStore.path(context).exists(), upTo),
            sent,
        )
        val held = HealthPlan.apart(summary.nights).filter { HealthPlan.mayGoOn(it, clock, upTo) }
        prefs.edit().putBoolean(HOLDING, held.isNotEmpty()).apply()
        // Only a look at the ring tells whether it is over; the next regular one may be hours away.
        held.mapNotNull { it.endUnix }.maxOrNull()?.let { SyncScheduler.syncAfterSleep(context, endedAt = it.toLong(), now = now) }

        val gone = HealthPlan.gone(plan, sent, held).filterValues { it.kind in may }
        for ((kind, ids) in gone.entries.groupBy({ it.value.kind }, { it.key })) {
            client.deleteRecords(type(kind), recordIdsList = emptyList(), clientRecordIdsList = ids)
            sent -= ids.toSet()
        }

        val device = Device(type = Device.TYPE_RING, manufacturer = "Oura", model = summary.device?.model)
        // Higher every time: Health Connect ignores a change that comes with the same version.
        val version = System.currentTimeMillis()
        val fresh = HealthPlan.fresh(plan, sent).filter { it.kind in may }
        for (some in fresh.chunked(AT_ONCE)) {
            client.insertRecords(some.map { record(it, device, version) })
            for (it in some) sent[it.id] = HealthSent(it.kind, it.to, it.mark)
            // After every batch, so that one that is cut short goes on where it stopped.
            save(context, sent)
        }
        // A reading that old is never looked at again.
        sent.values.removeAll { it.kind.isReadings && it.to < now - 2 * READINGS_S }
        save(context, sent)
        log("health", "wrote ${fresh.size} records, took back ${gone.size}")
        return null
    }

    private fun record(it: HealthEntry, device: Device, version: Long): Record {
        val from = Instant.ofEpochSecond(it.from)
        val to = Instant.ofEpochSecond(it.to)
        val offFrom = ZoneOffset.ofTotalSeconds(it.offsetFrom)
        val offTo = ZoneOffset.ofTotalSeconds(it.offsetTo)
        val about =
            if (it.told) Metadata.manualEntry(clientRecordId = it.id, clientRecordVersion = version)
            else Metadata.autoRecorded(device = device, clientRecordId = it.id, clientRecordVersion = version)
        return when (it.kind) {
            HealthKind.SLEEP -> SleepSessionRecord(
                startTime = from, startZoneOffset = offFrom, endTime = to, endZoneOffset = offTo, metadata = about,
                stages = it.stages.map { s -> SleepSessionRecord.Stage(Instant.ofEpochSecond(s.from), Instant.ofEpochSecond(s.to), stage(s.code)) },
            )
            HealthKind.HRV, HealthKind.HRV_CURVE -> HeartRateVariabilityRmssdRecord(time = to, zoneOffset = offTo, heartRateVariabilityMillis = it.value, metadata = about)
            HealthKind.RESTING_PULSE -> RestingHeartRateRecord(time = to, zoneOffset = offTo, beatsPerMinute = it.value.roundToLong(), metadata = about)
            HealthKind.PULSE -> HeartRateRecord(
                startTime = from, startZoneOffset = offFrom, endTime = to, endZoneOffset = offTo, metadata = about,
                samples = it.pulses.map { (at, bpm) -> HeartRateRecord.Sample(time = Instant.ofEpochSecond(at), beatsPerMinute = bpm.toLong()) },
            )
            HealthKind.OXYGEN, HealthKind.OXYGEN_CURVE -> OxygenSaturationRecord(time = to, zoneOffset = offTo, percentage = Percentage(it.value), metadata = about)
            HealthKind.BREATHING -> RespiratoryRateRecord(time = to, zoneOffset = offTo, rate = it.value, metadata = about)
            HealthKind.SKIN_TEMPERATURE -> SkinTemperatureRecord(
                startTime = from, startZoneOffset = offFrom, endTime = to, endZoneOffset = offTo, metadata = about,
                deltas = it.warmth.map { (at, off) -> SkinTemperatureRecord.Delta(Instant.ofEpochSecond(at), TemperatureDelta.celsius(off)) },
                baseline = Temperature.celsius(it.value),
                measurementLocation = SkinTemperatureRecord.MEASUREMENT_LOCATION_FINGER,
            )
            HealthKind.STEPS -> StepsRecord(
                startTime = from, startZoneOffset = offFrom, endTime = to, endZoneOffset = offTo, count = it.value.roundToLong(), metadata = about,
            )
            HealthKind.DISTANCE -> DistanceRecord(
                startTime = from, startZoneOffset = offFrom, endTime = to, endZoneOffset = offTo, distance = Length.meters(it.value), metadata = about,
            )
            HealthKind.CALORIES -> ActiveCaloriesBurnedRecord(
                startTime = from, startZoneOffset = offFrom, endTime = to, endZoneOffset = offTo, energy = Energy.kilocalories(it.value), metadata = about,
            )
        }
    }

    private fun stage(code: Int): Int = when (code) {
        1 -> SleepSessionRecord.STAGE_TYPE_DEEP
        2 -> SleepSessionRecord.STAGE_TYPE_LIGHT
        3 -> SleepSessionRecord.STAGE_TYPE_REM
        else -> SleepSessionRecord.STAGE_TYPE_AWAKE
    }

    /**
     * Take back everything this app wrote, and stop: the next sync would write it all again. Health
     * Connect lets an app delete only its own records. Answers what went wrong.
     */
    suspend fun removeAll(context: Context): String? = one.withLock {
        withContext(Dispatchers.IO) {
            setEnabled(context, false)
            try {
                val may = allowed(context)
                val client = HealthConnectClient.getOrCreate(context)
                val sent = LinkedHashMap(read(context))
                // By time and not by name, so that what an earlier install of this app wrote goes too.
                val everything = TimeRangeFilter.before(Instant.now().plusSeconds(86_400))
                for (kind in may) {
                    client.deleteRecords(type(kind), everything)
                    sent.values.removeAll { it.kind == kind }
                    save(context, sent)
                }
                if (may.isNotEmpty() && sent.isEmpty()) null
                else "Some of it is still there: allow this app in Health Connect again, and then remove it once more."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e.message ?: e.toString()
            }
        }
    }

    private fun file(context: Context) = File(context.filesDir, SENT)

    private fun read(context: Context): Map<String, HealthSent> =
        file(context).takeIf { it.exists() }?.readText()?.let(HealthPlan::parse).orEmpty()

    private fun save(context: Context, sent: Map<String, HealthSent>) {
        val next = File(context.filesDir, "$SENT.new")
        next.writeText(HealthPlan.format(sent))
        if (!next.renameTo(file(context))) throw IOException("the list of what was written could not be saved")
    }
}
