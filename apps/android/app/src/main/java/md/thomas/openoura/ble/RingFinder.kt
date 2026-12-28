package md.thomas.openoura.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import md.thomas.openoura.data.Heard
import md.thomas.openoura.data.Nearness
import md.thomas.openoura.diag.Diagnostics.log

/**
 * Listens for the ring while somebody looks for it. It only listens: a ring that is connected to
 * a phone stops calling out, so no sync of ours may begin meanwhile. All of it on the main thread.
 */
@SuppressLint("MissingPermission")
class RingFinder(private val context: Context) {
    enum class Problem { NO_PERMISSION, BLUETOOTH_OFF, FAILED }

    var rings by mutableStateOf<Map<String, Nearness>>(emptyMap())
        private set
    var problem by mutableStateOf<Problem?>(null)
        private set
    /** Anything at all was heard: Bluetooth works, and it is the ring that is not there. */
    var others by mutableStateOf(0)
        private set
    val mine: String? = OwnRing.mine(context)

    private val main = Handler(Looper.getMainLooper())
    private val adapter get() = context.getSystemService(BluetoothManager::class.java)?.adapter
    private val strangers = HashSet<String>()
    private var paired: List<String> = emptyList()
    private var notMine: Set<String> = emptySet()
    private var listening = false
    private var holding = false

    fun start() {
        if (listening) return
        problem = null
        if (!BlePermissions.granted(context)) { problem = Problem.NO_PERMISSION; return }
        val scanner = adapter?.takeIf { it.isEnabled }?.bluetoothLeScanner ?: run { problem = Problem.BLUETOOTH_OFF; return }
        paired = runCatching { BleTransport(context).pairedAddresses() }.getOrDefault(emptyList())
        notMine = OwnRing.others(context)
        hold()
        val fast = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        // Unfiltered, as in BleTransport: then silence is known to be the ring's.
        runCatching { scanner.startScan(null, fast, callback) }
            .onSuccess { listening = true; log("find", "listening for the ring") }
            .onFailure { problem = Problem.FAILED; letGo(); log("find", "FAILED: $it") }
    }

    fun stop() {
        if (listening) runCatching { adapter?.bluetoothLeScanner?.stopScan(callback) }
        listening = false
        letGo()
    }

    /** No sync while this goes on. One that is under way already ends first; asked again until then. */
    fun hold() {
        if (!holding) holding = SyncEngine.tryHold()
    }

    private fun letGo() {
        if (!holding) return
        holding = false
        SyncEngine.letGo()
        // Syncs that were turned away meanwhile come back by themselves.
        RingWatch.after(context, synced = false)
    }

    /** Whether a phone app holds the ring now: ours in a sync, or another. */
    fun connected(): Boolean = runCatching {
        context.getSystemService(BluetoothManager::class.java)
            .getConnectedDevices(BluetoothProfile.GATT).any { it.address == mine || it.address in paired }
    }.getOrDefault(false)

    fun again() { rings = rings.mapValues { it.value.again() } }

    private val callback = object : ScanCallback() {
        override fun onScanFailed(errorCode: Int) {
            log("find", "scan FAILED errorCode=$errorCode")
            main.post { listening = false; problem = Problem.FAILED; letGo() }
        }

        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val at = SystemClock.elapsedRealtime()
            main.post { if (listening) heard(result, at) }
        }
    }

    private fun heard(result: ScanResult, at: Long) {
        val ring = result.device
        val name = (result.scanRecord?.deviceName ?: runCatching { ring.name }.getOrNull()).orEmpty().lowercase()
        val services = result.scanRecord?.serviceUuids?.map { it.uuid }.orEmpty()
        val case = "charging case" in name || RingUuid.chargingCaseService in services
        val known = ring.address == mine
        if (!known && (case || !(RingUuid.service in services || "oura" in name))) {
            if (strangers.add(ring.address)) others = strangers.size
            return
        }
        val bonded = ring.bondState == BluetoothDevice.BOND_BONDED
        if (OwnRing.passBy(ring.address, bonded, paired, mine, notMine, fresh = false)) return
        if (ring.address !in rings) log("find", "hears '$name' id=${ring.address} rssi=${result.rssi} mine=$known")
        rings = rings + (ring.address to (rings[ring.address] ?: Nearness()).plus(Heard(at, result.rssi)))
    }
}
