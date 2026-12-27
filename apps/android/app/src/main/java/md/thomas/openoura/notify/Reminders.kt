package md.thomas.openoura.notify

import md.thomas.openoura.ui.Route
import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import md.thomas.openoura.MainActivity
import md.thomas.openoura.R
import md.thomas.openoura.backup.Backup
import md.thomas.openoura.core.Core
import md.thomas.openoura.data.NightRow
import md.thomas.openoura.data.Summary
import md.thomas.openoura.store.Prefs
import md.thomas.openoura.store.RingKeyStore

import java.time.LocalDateTime
import kotlin.math.roundToInt

/** The three things worth a notification. Each can be turned off in Settings, and on by itself. */
enum class Reminder(val pref: String, val channel: String, val title: String, val about: String) {
    MORNING("remind.morning", "morning", "Your night", "How you slept, once the ring's night is on the phone."),
    BATTERY("remind.battery", "ring", "Ring battery", "When the ring is down to 20%."),
    NO_SYNC("remind.no-sync", "ring", "No sync", "When nothing has come from the ring for a day, or the backup keeps failing."),
}

/** [opens] is the page that it is about. */
data class Nudge(val about: Reminder, val title: String, val text: String, val mark: String, val opens: Route = Route.Sync)

object Reminders {
    private const val DAY_MS = 24L * 3_600_000
    private const val LOW = 20
    private const val CHARGED = 40

    fun isOn(context: Context, reminder: Reminder): Boolean =
        Prefs.of(context).getBoolean(reminder.pref, true)

    fun set(context: Context, reminder: Reminder, on: Boolean) =
        Prefs.of(context).edit().putBoolean(reminder.pref, on).apply()

    /** Called by every sync when it ends, wherever it was started from. */
    fun afterSync(context: Context, synced: Boolean) {
        val prefs = Prefs.of(context)
        val now = System.currentTimeMillis()
        val told = { r: Reminder -> prefs.getString("${r.pref}.told", null) }
        val nudges = buildList {
            if (synced) {
                val summary = Core.base(context)
                if (summary.error == null) {
                    morning(summary, LocalDateTime.now(), told(Reminder.MORNING))?.let(::add)
                    val battery = summary.device?.batteryPct
                    if (battery != null && battery >= CHARGED) prefs.edit().remove("${Reminder.BATTERY.pref}.told").apply()
                    battery(battery, told(Reminder.BATTERY))?.let(::add)
                }
            } else if (RingKeyStore.load(context) != null) {
                noSync(prefs.getLong(Prefs.LAST_SUCCESSFUL_SYNC_AT, 0L), now, told(Reminder.NO_SYNC))?.let(::add)
            }
            val backup = Backup.state(context)
            backupStuck(backup.on, backup.doneAtMs, backup.problem, now, prefs.getString("backup.told", null))?.let(::add)
        }
        for (nudge in nudges) {
            if (!isOn(context, nudge.about) || !show(context, nudge)) continue
            prefs.edit().putString(if (nudge.mark.startsWith("backup")) "backup.told" else "${nudge.about.pref}.told", nudge.mark).apply()
        }
    }

    /** Last night, told once, in the morning it ended. Never yesterday's, and never at noon. */
    fun morning(s: Summary, now: LocalDateTime, told: String?): Nudge? {
        val today = now.toLocalDate().toString()
        if (told == today || now.hour !in 4..12) return null
        val night = s.nightForDay(today)?.takeIf { (it.inBedH ?: 0.0) >= 3 } ?: return null
        // The ring may still be on a sleeper who turned over: wait until the night has ended.
        val end = night.end ?: return null
        val minutesAgo = now.hour * 60 + now.minute - end.split(":").let { it[0].toInt() * 60 + it[1].toInt() }
        if (minutesAgo < 20) return null
        return Nudge(Reminder.MORNING, title(night), text(night, s), today, Route.DayReport(today, sleep = true))
    }

    private fun title(night: NightRow): String {
        val asleep = night.asleepMin
        val time = asleep ?: ((night.inBedH ?: 0.0) * 60)
        val total = time.roundToInt()
        return "${total / 60} h ${total % 60} min ${if (asleep != null) "asleep" else "in bed"}"
    }

    private fun text(night: NightRow, s: Summary): String = listOfNotNull(
        night.hrvMs?.let { "HRV ${it.roundToInt()} ms" },
        night.rhr?.let { "resting heart rate ${it.roundToInt()}" },
        s.symptoms?.takeIf { it.available && it.decision > 0 }?.let { "some signs are outside your normal" },
    ).joinToString(" · ")

    /** Once per charge: the mark is taken away when the ring has been charged ([afterSync]). */
    fun battery(percent: Int?, told: String?): Nudge? {
        if (percent == null || percent > LOW || told != null) return null
        return Nudge(Reminder.BATTERY, "Ring battery at $percent%", "Put it on the charger before tonight.", "low")
    }

    /** Once for each time the ring goes quiet, after a day. */
    fun noSync(lastMs: Long, nowMs: Long, told: String?): Nudge? {
        if (lastMs <= 0 || nowMs - lastMs < DAY_MS || told == "$lastMs") return null
        val hours = (nowMs - lastMs) / 3_600_000
        val ago = if (hours < 48) "since yesterday" else "for ${hours / 24} days"
        return Nudge(
            Reminder.NO_SYNC,
            "Nothing from the ring $ago",
            "Put it on its charger next to the phone and open the app. It keeps its nights until then, but not for ever.",
            "$lastMs",
        )
    }

    fun backupStuck(on: Boolean, doneMs: Long?, problem: String?, nowMs: Long, told: String?): Nudge? {
        val mark = "backup ${doneMs ?: 0}"
        if (!on || problem == null || told == mark) return null
        if (doneMs != null && nowMs - doneMs < 3 * DAY_MS) return null
        return Nudge(Reminder.NO_SYNC, "The backup is not being saved", "Open Settings in Ringpile to see why.", mark, Route.Settings)
    }

    private fun show(context: Context, nudge: Nudge): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) return false
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        manager.createNotificationChannel(
            if (nudge.about.channel == "morning") {
                NotificationChannel("morning", "Your night", NotificationManager.IMPORTANCE_DEFAULT)
            } else {
                NotificationChannel("ring", "The ring needs you", NotificationManager.IMPORTANCE_DEFAULT)
            }
        )
        val open = PendingIntent.getActivity(
            // One for each kind: Android does not see a difference in what an intent carries.
            context, nudge.about.ordinal,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra(MainActivity.OPEN, nudge.opens.format()),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        manager.notify(
            100 + nudge.about.ordinal,
            Notification.Builder(context, nudge.about.channel)
                .setSmallIcon(R.drawable.ic_sync)
                .setContentTitle(nudge.title)
                .setContentText(nudge.text)
                .setStyle(Notification.BigTextStyle().bigText(nudge.text))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build(),
        )
        return true
    }
}
