package md.thomas.openoura.ble

import android.content.Context
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import kotlinx.coroutines.flow.Flow
import java.time.LocalTime
import java.util.concurrent.TimeUnit

/**
 * Enqueues [RingSyncWorker] and exposes its state for the UI. Every sync path funnels
 * through here so there is a single WorkManager work item per kind.
 *
 * "Only if a background sync isn't already running" is enforced twice over: [ExistingWorkPolicy.KEEP]
 * stops a second one-shot stacking while one is enqueued/running, and the process-wide lock
 * in [SyncEngine.run] stops a one-shot overlapping the periodic run (it returns immediately
 * instead of contending for the ring's single BLE link).
 */
object SyncScheduler {
    private const val PERIODIC_NAME = "ring-sync-periodic"
    private const val ONESHOT_NAME = "ring-sync-now"
    private const val TAG = "ring-sync"

    /** Android may hold a run back for an hour or more, so three gives several real ones a day. */
    private const val PERIOD_HOURS = 3L

    /** Register the recurring background sync. Idempotent — safe to call every launch. */
    fun schedulePeriodic(context: Context) {
        val request = PeriodicWorkRequestBuilder<RingSyncWorker>(PERIOD_HOURS, TimeUnit.HOURS)
            .setInputData(workDataOf(RingSyncWorker.KEY_SOURCE to RingSyncWorker.SOURCE_SCHEDULED))
            .addTag(TAG)
            .build()
        // UPDATE takes a new period from a new version, and like KEEP lets the clock run on.
        WorkManager.getInstance(context)
            .enqueueUniquePeriodicWork(PERIODIC_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    /**
     * Run a sync now. `source` is [RingSyncWorker.SOURCE_AUTOMATIC] (app start — honours the
     * cooldown/resume decision) or [RingSyncWorker.SOURCE_MANUAL] (the Sync button).
     * Expedited so it starts promptly, falling back to a normal job if the app is out of
     * expedited quota. [instead] of one that waits in the queue: after Android has killed a sync it
     * holds the next back for a while, and a press on a button must not wait for that.
     */
    fun syncNow(context: Context, source: String, instead: Boolean = false) {
        val request = OneTimeWorkRequestBuilder<RingSyncWorker>()
            .setInputData(workDataOf(RingSyncWorker.KEY_SOURCE to source))
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .addTag(TAG)
            .build()
        WorkManager.getInstance(context)
            .enqueueUniqueWork(ONESHOT_NAME, if (instead) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP, request)
    }

    /**
     * A sync once a sleep that ended at [endedAt] (unix) has been over for long enough to count as
     * over: see HealthPlan.mayGoOn. Not at night, when the regular ones will do. Named by when it is
     * due, so that asking twice makes one, and one that is running can ask for the next.
     */
    fun syncAfterSleep(context: Context, endedAt: Long, now: Long) {
        val due = endedAt + 35 * 60
        val hour = LocalTime.now().hour
        if (due <= now || hour >= 20 || hour < 5) return
        val request = OneTimeWorkRequestBuilder<RingSyncWorker>()
            .setInputData(workDataOf(RingSyncWorker.KEY_SOURCE to RingSyncWorker.SOURCE_NEARBY))
            .setInitialDelay(due - now, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context)
            .enqueueUniqueWork("ring-sync-after-sleep-${due / 900}", ExistingWorkPolicy.KEEP, request)
    }

    /** All sync work items (periodic + one-shot), for the UI to derive busy/status from. */
    fun observe(context: Context): Flow<List<WorkInfo>> =
        WorkManager.getInstance(context).getWorkInfosByTagFlow(TAG)
}
