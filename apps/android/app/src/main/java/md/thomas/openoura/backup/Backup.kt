package md.thomas.openoura.backup

import md.thomas.openoura.R
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import md.thomas.openoura.ble.SyncEngine
import md.thomas.openoura.data.SummaryJson
import md.thomas.openoura.diag.Diagnostics.log
import md.thomas.openoura.ble.OwnRing
import md.thomas.openoura.store.Crypto
import md.thomas.openoura.store.BreathStore
import md.thomas.openoura.store.MoveStore
import md.thomas.openoura.store.SleepNeedStore
import md.thomas.openoura.store.SleepStore
import md.thomas.openoura.store.DB
import md.thomas.openoura.store.Prefs
import md.thomas.openoura.store.RingKeyStore
import md.thomas.openoura.store.SummaryCache
import md.thomas.openoura.store.ZoneLog
import md.thomas.openoura.store.isValidRingKey
import uniffi.oura_core.backupDatabase
import uniffi.oura_core.databaseIntegrity
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * The whole app in one file, wherever the user keeps files: the ring's history, its key,
 * the profile and the time zones.
 *
 * The file is picked once in Android's own file picker, where Google Drive, OneDrive and the
 * phone itself are all places. The app then writes it anew after a sync, at most once a day.
 * It is Drive's app that uploads it, so this one still has no internet permission. The file is a
 * plain zip, or sealed with a password if the user wants one ([Sealed]).
 */
object Backup {
    private const val TARGET = "backup.target"
    private const val SEALED_KEY = "backup.key"
    private const val DONE_AT = "backup.done-at"
    private const val PROBLEM = "backup.problem"
    private const val EVERY_MS = 20L * 3_600_000

    private const val ABOUT = "about.json"
    private val SIDECARS = listOf(BreathStore.FILE, MoveStore.FILE, SleepStore.FILE, SleepNeedStore.FILE, "profile.json", "feature_modes.json", "bedtime_overrides.json")

    const val MIME = "application/zip"
    fun fileName(context: Context) = context.getString(R.string.backup_name) + ".zip"
    const val LOCKED_MIME = "application/octet-stream"
    fun lockedName(context: Context) = context.getString(R.string.backup_name) + ".oura"

    /** Where a backup lies, as far as it matters for whether it survives the phone. */
    enum class Place { DRIVE, THIS_PHONE, ELSEWHERE }

    fun placeOf(authority: String?): Place = when {
        authority == null -> Place.ELSEWHERE
        authority.startsWith("com.google.android.apps.docs") -> Place.DRIVE
        authority.startsWith("com.android.") -> Place.THIS_PHONE
        else -> Place.ELSEWHERE
    }

    @Serializable
    data class About(
        val version: Int = 1,
        val createdAtUnix: Long,
        val ringKey: String? = null,
        val lastSyncAtMs: Long? = null,
        val zones: String = "",
    )

    data class State(
        val fileName: String?,
        val doneAtMs: Long?,
        val problem: String?,
        val place: Place = Place.ELSEWHERE,
        val locked: Boolean = false,
    ) {
        val on: Boolean get() = fileName != null
    }

    fun state(context: Context): State {
        val prefs = Prefs.of(context)
        val target = target(context)
        return State(
            fileName = target?.let { nameOf(context, it) ?: "your backup file" },
            doneAtMs = prefs.getLong(DONE_AT, 0L).takeIf { it > 0 },
            problem = prefs.getString(PROBLEM, null),
            place = placeOf(target?.authority),
            locked = prefs.contains(SEALED_KEY),
        )
    }

    /**
     * Keep backing up to [target], sealed if there is a [password]. Making a key of one is slow on
     * purpose: call off the main thread.
     */
    fun turnOn(context: Context, target: Uri, password: String?) {
        // Without this the grant ends with the app's process. A place that does not offer a
        // lasting one says so here, now, and not by going quiet next week.
        context.contentResolver.takePersistableUriPermission(
            target,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
        )
        val sealed = password?.let { Crypto.encrypt(Sealed.key(it).pack()) }
        Prefs.of(context).edit()
            .putString(TARGET, target.toString())
            .putString(SEALED_KEY, sealed)
            .remove(DONE_AT).remove(PROBLEM)
            .commit()
    }

    /** From the next backup on, no password. */
    fun unlock(context: Context) {
        Prefs.of(context).edit().remove(SEALED_KEY).commit()
    }

    /** Stop. The file already written stays where it is. */
    fun turnOff(context: Context) {
        target(context)?.let {
            runCatching {
                context.contentResolver.releasePersistableUriPermission(
                    it, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
        }
        Prefs.of(context).edit()
            .remove(TARGET).remove(SEALED_KEY).remove(DONE_AT).remove(PROBLEM).commit()
    }

    fun due(context: Context, nowMs: Long = System.currentTimeMillis()): Boolean =
        target(context) != null && nowMs - Prefs.of(context).getLong(DONE_AT, 0L) >= EVERY_MS

    /** Write the backup now. Returns null when it is safely there, else what went wrong. */
    fun writeNow(context: Context): String? {
        val target = target(context) ?: return "no backup file chosen"
        val made = File(context.cacheDir, "backup.oura")
        val problem = try {
            val key = Prefs.of(context).getString(SEALED_KEY, null)?.let { Sealed.Key.unpack(Crypto.decrypt(it)) }
            made.outputStream().buffered().use { pack(context, it, key) }
            // Only a file that is whole goes over the last good one.
            val stream = context.contentResolver.openOutputStream(target, "wt")
                ?: throw IOException("the backup file cannot be opened")
            stream.use { out -> made.inputStream().use { it.copyTo(out) } }
            // Read back what the place says it now holds: a write that went nowhere, or left the
            // end of an older and longer file behind, is not a backup.
            val there = context.contentResolver.openInputStream(target)?.use(::digest)
            if (there == null || !there.contentEquals(made.inputStream().use(::digest))) {
                throw IOException("the file did not arrive whole; it is tried again after the next sync")
            }
            null
        } catch (e: Exception) {
            log("backup", "FAILED: $e")
            e.message ?: e.toString()
        } finally {
            made.delete()
        }
        Prefs.of(context).edit().apply {
            if (problem == null) putLong(DONE_AT, System.currentTimeMillis()).remove(PROBLEM)
            else putString(PROBLEM, problem)
        }.commit()
        if (problem == null) log("backup", "written")
        return problem
    }

    private fun digest(of: InputStream): ByteArray {
        val sum = MessageDigest.getInstance("SHA-256")
        val piece = ByteArray(1 shl 16)
        while (true) {
            val n = of.read(piece)
            if (n < 0) return sum.digest()
            sum.update(piece, 0, n)
        }
    }

    /** Everything worth keeping, zipped onto [out], and sealed when there is a [key]. */
    private fun pack(context: Context, out: OutputStream, key: Sealed.Key?) {
        val copy = File(context.cacheDir, "backup.db")
        val zipped = File(context.cacheDir, "backup.zip")
        try {
            val hasData = DB.file(context).exists()
            if (hasData) backupDatabase(DB.writePath(context), copy.absolutePath)
            ZipOutputStream(zipped.outputStream().buffered()).use { zip ->
                val about = About(
                    createdAtUnix = System.currentTimeMillis() / 1000,
                    ringKey = RingKeyStore.load(context)?.takeIf(::isValidRingKey),
                    lastSyncAtMs = Prefs.of(context).getLong(Prefs.LAST_SUCCESSFUL_SYNC_AT, 0L).takeIf { it > 0 },
                    zones = ZoneLog.format(ZoneLog.load(context)),
                )
                zip.putNextEntry(ZipEntry(ABOUT))
                zip.write(SummaryJson.encodeToString(About.serializer(), about).toByteArray())
                zip.closeEntry()
                if (hasData) zip.add(DB.FILE, copy)
                for (name in SIDECARS) File(context.filesDir, name).takeIf { it.exists() }?.let { zip.add(name, it) }
            }
            zipped.inputStream().buffered().use { if (key == null) it.copyTo(out) else Sealed.seal(it, out, key) }
        } finally {
            copy.delete()
            zipped.delete()
        }
    }

    private fun ZipOutputStream.add(name: String, file: File) {
        putNextEntry(ZipEntry(name))
        file.inputStream().use { it.copyTo(this) }
        closeEntry()
    }

    /** True when [from] has to have its password, false for a plain one. Throws for any other file. */
    fun isLocked(context: Context, from: Uri): Boolean {
        val stream = context.contentResolver.openInputStream(from) ?: throw IOException("the file cannot be opened")
        return stream.use(Sealed::isSealed)
    }

    /**
     * Put a backup in place of what the app holds now. Nothing is touched until the file has
     * been opened to its end and its database checked, and what was here is kept beside it
     * (`oura.db.before-restore`) until the next restore.
     */
    suspend fun restore(context: Context, from: Uri, password: String?): About {
        val room = File(context.cacheDir, "restore")
        try {
            room.deleteRecursively()
            room.mkdirs()
            val zipped = File(room, "backup.zip")
            val stream = context.contentResolver.openInputStream(from)
                ?: throw IOException("the file cannot be opened")
            BufferedInputStream(stream).use { sealed ->
                BufferedOutputStream(zipped.outputStream()).use {
                    if (password == null) sealed.copyTo(it) else Sealed.open(sealed, it, password)
                }
            }
            unzip(zipped.inputStream(), room)
            val about = SummaryJson.decodeFromString(About.serializer(), File(room, ABOUT).readText())
            if (about.version > 1) throw IOException("this backup is from a newer version of the app")
            val db = File(room, DB.FILE)
            if (db.exists()) {
                val verdict = databaseIntegrity(db.absolutePath)
                if (verdict != "ok") throw IOException("the backup's database is damaged ($verdict)")
            }
            val done = SyncEngine.exclusively { putInPlace(context, room, about) }
            if (!done) throw IOException("a sync is running: wait for it to finish and try again")
            log("backup", "restored, made ${about.createdAtUnix}, with data=${db.exists()}")
            return about
        } finally {
            room.deleteRecursively()
        }
    }

    /** Only the files a backup has: a name in the zip is never used as a path. */
    private fun unzip(zipped: InputStream, room: File) {
        val known = SIDECARS + DB.FILE + ABOUT
        ZipInputStream(zipped.buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.name in known) File(room, entry.name).outputStream().use { zip.copyTo(it) }
            }
        }
        if (!File(room, ABOUT).exists()) throw Sealed.NotABackup()
    }

    private fun putInPlace(context: Context, room: File, about: About) {
        val db = File(room, DB.FILE)
        if (db.exists()) {
            DB.setAside(context)
            db.copyTo(DB.file(context), overwrite = true)
        }
        for (name in SIDECARS) {
            val restored = File(room, name)
            if (restored.exists()) restored.copyTo(File(context.filesDir, name), overwrite = true)
        }
        about.ringKey?.takeIf(::isValidRingKey)?.let {
            if (it != RingKeyStore.load(context)) OwnRing.forget(context)
            RingKeyStore.save(context, it)
        }
        val zones = ZoneLog.parse(about.zones)
        if (zones.isNotEmpty()) ZoneLog.save(context, zones)
        ZoneLog.note(context)
        Prefs.of(context).edit().apply {
            about.lastSyncAtMs?.let { putLong(Prefs.LAST_SUCCESSFUL_SYNC_AT, it) }
            remove(Prefs.SYNC_INCOMPLETE)
        }.commit()
        SummaryCache.clear(context)
    }

    private fun target(context: Context): Uri? =
        Prefs.of(context).getString(TARGET, null)?.let(Uri::parse)

    private fun nameOf(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }.getOrNull()

    /** After a sync: write the backup in the background, if a day has gone since the last. */
    fun enqueueIfDue(context: Context) {
        if (!due(context)) return
        WorkManager.getInstance(context).enqueueUniqueWork(
            "backup", ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<BackupWorker>().build()
        )
    }
}

class BackupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        // A failure is kept with the backup's state, shown in Settings and told about when it
        // lasts (Reminders); the next sync tries again.
        Backup.writeNow(applicationContext)
        Result.success()
    }
}
