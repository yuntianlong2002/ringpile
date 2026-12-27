package md.thomas.openoura.store

import android.content.Context
import android.content.SharedPreferences
import md.thomas.openoura.data.BreathBook
import md.thomas.openoura.data.FeatureState
import md.thomas.openoura.data.MoveBook
import md.thomas.openoura.data.SleepBook
import md.thomas.openoura.data.RingFeature
import md.thomas.openoura.data.Profile
import md.thomas.openoura.data.SleepNeed
import md.thomas.openoura.data.Summary
import md.thomas.openoura.data.SummaryJson
import uniffi.oura_core.backupDatabase
import java.io.File
import java.security.SecureRandom

/**
 * Where the app reads/writes its SQLite DB. The synced DB lives in `filesDir`
 * (writable); until a sync has happened we fall back to the seed copied out of assets.
 * Port of `enum DB` in apps/ios/OuraApp/RingSync.swift.
 *
 * `filesDir` — not `getDatabasePath` — because Rust owns the schema and opens the file
 * by absolute path, and `oura-summary` derives `profile.json` / `feature_modes.json`
 * from that same directory (`profile_path` / `feature_modes_path`). The sidecars have
 * to sit NEXT TO the DB or the Rust side writes them somewhere we never read.
 */
object DB {
    const val FILE = "oura.db"
    private const val SEED_ASSET = "oura.db"

    fun file(context: Context): File = File(context.filesDir, FILE)

    /** Absolute path of the DB to READ from (synced if present, else the seed). */
    fun readPath(context: Context): String {
        val f = file(context)
        if (f.exists()) return f.absolutePath
        return seedFile(context)?.absolutePath ?: f.absolutePath
    }

    /** Absolute path of the DB to WRITE to. Always the writable copy. */
    fun writePath(context: Context): String = file(context).absolutePath

    /**
     * iOS gets its seed DB for free as a bundle resource; on Android an asset is inside
     * the APK and has no filesystem path, so it is copied out once into a cache file.
     * Absent in CI and in the `lite` flavor's plain builds — the app then shows the
     * "run a sync first" empty state, exactly as iOS does without a bundled DB.
     */
    private fun seedFile(context: Context): File? {
        val dst = File(context.cacheDir, "seed-oura.db")
        if (dst.exists() && dst.length() > 0) return dst
        return try {
            context.assets.open(SEED_ASSET).use { input ->
                dst.outputStream().use { input.copyTo(it) }
            }
            dst
        } catch (_: Exception) {
            null // no seed shipped; that is a normal configuration
        }
    }

    /**
     * Drop the writable synced DB. The seed remains intact; the next sync starts from an
     * empty local store and drains the ring from cursor 0. WAL sidecars go too, or
     * SQLite would reopen against a journal describing a file that no longer exists.
     */
    fun resetWritableStore(context: Context) {
        for (suffix in listOf("", "-wal", "-shm", "-journal")) {
            File(context.filesDir, FILE + suffix).takeIf { it.exists() }?.delete()
        }
    }

    /**
     * Move the synced DB out of the way before another takes its place, as one whole file: a
     * rename alone would leave the newest events behind in the write-ahead log.
     */
    fun setAside(context: Context) {
        if (!file(context).exists()) return
        val aside = File(context.filesDir, "$FILE.before-restore")
        backupDatabase(file(context).absolutePath, aside.absolutePath)
        resetWritableStore(context)
    }
}

/**
 * The ring auth key (exported from the desktop client). iOS keeps it in the Keychain;
 * here it is encrypted with an AES/GCM key held in the Android Keystore and stored as
 * ciphertext in SharedPreferences. Never logged — Diagnostics prints only a short
 * SHA-256 fingerprint, matching iOS.
 *
 * `androidx.security:security-crypto` would do the same thing but is deprecated, so we
 * use the Keystore directly rather than take a dependency that is on its way out.
 */
object RingKeyStore {
    private const val PREFS = "ring-secure"
    private const val VALUE = "ring-auth-key"
    private const val PAIRING = "ring-auth-key-pairing"

    fun save(context: Context, hex: String) = put(context, VALUE, hex)

    fun load(context: Context): String? = get(context, VALUE)

    /**
     * The key to install on a factory-reset ring, on disk BEFORE the ring gets it: once the ring
     * holds a key it never gives it back, so one that existed only in memory when the link
     * dropped would cost another factory reset. A key this phone already has is used again
     * (the ring's history stays one history), and so is one an earlier attempt may have left on
     * the ring.
     */
    fun forPairing(context: Context): String {
        (load(context) ?: get(context, PAIRING))?.takeIf(::isValidRingKey)?.let { return it }
        val minted = ByteArray(16).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) }
        put(context, PAIRING, minted)
        return minted
    }

    /** The ring took [hex]: from now on it is the key. */
    fun paired(context: Context, hex: String) {
        save(context, hex)
        prefs(context).edit().remove(PAIRING).commit()
    }

    /** Written to disk before it returns. A key must never wait for a quiet moment. */
    private fun put(context: Context, name: String, hex: String) {
        val sealed = Crypto.encrypt(hex.trim().toByteArray(Charsets.UTF_8))
        check(prefs(context).edit().putString(name, sealed).commit()) { "the ring key could not be saved" }
    }

    private fun get(context: Context, name: String): String? {
        val sealed = prefs(context).getString(name, null) ?: return null
        return try {
            String(Crypto.decrypt(sealed), Charsets.UTF_8)
        } catch (_: Exception) {
            // The Keystore key is gone (app data cleared, device restored from backup
            // onto new hardware). Treat it as "no key" and let the user re-enter it
            // rather than crashing every launch.
            null
        }
    }

    fun clear(context: Context) {
        prefs(context).edit().remove(VALUE).apply()
    }

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

/** The 32-hex ring key the FFI expects; `parse_key` in Rust rejects anything else. */
fun isValidRingKey(hex: String): Boolean {
    val h = hex.trim()
    return h.length == 32 && h.all { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' }
}

/**
 * Last successfully rendered summary. Display-only: the SQLite store remains the source
 * of truth and a fresh summary always replaces this after launch. Kept out of
 * SharedPreferences because the signal payload can be large. Port of `SummaryCache`.
 */
object SummaryCache {
    private const val FILE = "summary-cache.json"

    fun load(context: Context): Summary? = try {
        val f = File(context.filesDir, FILE)
        if (!f.exists()) null else {
            SummaryJson.decodeFromString(Summary.serializer(), f.readText())
                .takeIf { it.error == null }
        }
    } catch (_: Exception) {
        null
    }

    fun save(context: Context, summary: Summary) {
        if (summary.error != null) return
        try {
            val f = File(context.filesDir, FILE)
            val tmp = File(context.filesDir, "$FILE.tmp")
            tmp.writeText(SummaryJson.encodeToString(Summary.serializer(), summary))
            tmp.renameTo(f)
        } catch (_: Exception) {
            // a cache write failure must never take down a render
        }
    }

    fun clear(context: Context) {
        File(context.filesDir, FILE).delete()
    }
}

/**
 * `profile.json` beside the DB — the same file `oura-summary::read_profile` parses, so
 * the Rust summary picks up demographics the user edits here.
 */
object ProfileStore {
    private const val FILE = "profile.json"

    fun path(context: Context): File = File(context.filesDir, FILE)

    fun load(context: Context): Profile? = try {
        val f = path(context)
        if (f.exists()) SummaryJson.decodeFromString(Profile.serializer(), f.readText()) else null
    } catch (_: Exception) {
        null
    }

    fun save(context: Context, profile: Profile) {
        val f = path(context)
        val tmp = File(context.filesDir, "$FILE.tmp")
        tmp.writeText(SummaryJson.encodeToString(Profile.serializer(), profile))
        tmp.renameTo(f)
    }
}

/** The breathing exercise's choices and sessions. In the backup, like the profile. */
object BreathStore {
    const val FILE = "breathing.json"

    fun load(context: Context): BreathBook = try {
        val f = File(context.filesDir, FILE)
        if (f.exists()) SummaryJson.decodeFromString(BreathBook.serializer(), f.readText()) else BreathBook()
    } catch (_: Exception) {
        BreathBook()
    }

    fun save(context: Context, book: BreathBook) {
        val tmp = File(context.filesDir, "$FILE.tmp")
        tmp.writeText(SummaryJson.encodeToString(BreathBook.serializer(), book))
        tmp.renameTo(File(context.filesDir, FILE))
    }
}

/** The hours of sleep the wearer says they need; none: the core works it out. In the backup, and read by the core. */
object SleepNeedStore {
    const val FILE = "sleep_need.json"

    fun load(context: Context): Double? = try {
        SummaryJson.decodeFromString(SleepNeed.serializer(), File(context.filesDir, FILE).readText()).hours
    } catch (_: Exception) {
        null
    }

    fun save(context: Context, hours: Double?) {
        val f = File(context.filesDir, FILE)
        if (hours == null) {
            f.delete()
            return
        }
        val tmp = File(context.filesDir, "$FILE.tmp")
        tmp.writeText(SummaryJson.encodeToString(SleepNeed.serializer(), SleepNeed(hours)))
        tmp.renameTo(f)
    }
}

/** What the stretches on the move were. In the backup. */
object MoveStore {
    const val FILE = "movement.json"

    fun load(context: Context): MoveBook = try {
        val f = File(context.filesDir, FILE)
        if (f.exists()) SummaryJson.decodeFromString(MoveBook.serializer(), f.readText()) else MoveBook()
    } catch (_: Exception) {
        MoveBook()
    }

    fun save(context: Context, book: MoveBook) {
        val tmp = File(context.filesDir, "$FILE.tmp")
        tmp.writeText(SummaryJson.encodeToString(MoveBook.serializer(), book))
        tmp.renameTo(File(context.filesDir, FILE))
    }
}

/** When the wearer was awake though it looked like sleep. The core reads this file, beside the database. In the backup. */
object SleepStore {
    const val FILE = "sleep_labels.json"

    fun load(context: Context): SleepBook = try {
        val f = File(context.filesDir, FILE)
        if (f.exists()) SummaryJson.decodeFromString(SleepBook.serializer(), f.readText()) else SleepBook()
    } catch (_: Exception) {
        SleepBook()
    }

    fun save(context: Context, book: SleepBook) {
        val tmp = File(context.filesDir, "$FILE.tmp")
        tmp.writeText(SummaryJson.encodeToString(SleepBook.serializer(), book))
        tmp.renameTo(File(context.filesDir, FILE))
    }
}

/** What the ring is asked to measure, and what it says it does. */
object FeatureStore {
    private const val ASKING = "ring.features-asking"
    private const val READ_AT = "ring.features-read-at"
    private fun wanted(f: RingFeature) = "ring.feature-wanted.${f.id}"
    private fun mode(f: RingFeature) = "ring.feature-mode.${f.id}"

    fun states(context: Context): Map<RingFeature, FeatureState> = Prefs.of(context).let { p ->
        RingFeature.entries.associateWith { f ->
            val wish = if (p.contains(wanted(f))) p.getBoolean(wanted(f), false) else null
            FeatureState(wish, p.getInt(mode(f), -1).takeIf { it >= 0 }, wish != null && p.getBoolean(ASKING, false))
        }
    }

    fun want(context: Context, changes: Map<RingFeature, Boolean>) = Prefs.of(context).edit().apply {
        for ((f, on) in changes) putBoolean(wanted(f), on)
        putBoolean(ASKING, true)
    }.apply()

    /** Asked at once after a change and otherwise once a day: a factory reset switches them back, and asking takes seconds. */
    fun due(context: Context, nowMs: Long): Boolean = Prefs.of(context).let {
        it.getBoolean(ASKING, false) || nowMs - it.getLong(READ_AT, 0) > 24 * 3_600_000L
    }

    /** [asked]: the wishes the ring was given, so that one made meanwhile is still to be told. */
    fun heard(context: Context, asked: Map<RingFeature, Boolean>, modes: Map<Int, Int?>, nowMs: Long) = Prefs.of(context).edit().apply {
        for (f in RingFeature.entries) modes[f.id]?.let { putInt(mode(f), it) } ?: remove(mode(f))
        if (wishes(context) == asked) putBoolean(ASKING, false)
        putLong(READ_AT, nowMs)
    }.apply()

    fun wishes(context: Context): Map<RingFeature, Boolean> =
        states(context).mapNotNull { (f, s) -> s.wanted?.let { f to it } }.toMap()
}

/** The UserDefaults equivalents from RingSync.swift / HealthExport.swift. */
object Prefs {
    private const val PREFS = "openoura"

    const val LAST_SUCCESSFUL_SYNC_AT = "ring.last-successful-sync-at"
    const val SYNC_INCOMPLETE = "ring.sync-incomplete"
    // The 60 s failed-attempt debounce lives in prefs, not memory, because each background
    // worker run is a fresh SyncEngine instance with no in-process history to consult.
    const val LAST_AUTOMATIC_ATTEMPT_AT = "ring.last-automatic-attempt-at"
    /** The ring this app paired in Android itself, so it is told apart from the official app's. */
    const val BONDED_RING = "ring.bonded-address"
    const val HEALTH_EXPORT_ENABLED = "health.export.enabled"

    fun of(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
