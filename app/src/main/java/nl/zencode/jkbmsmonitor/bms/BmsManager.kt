package nl.zencode.jkbmsmonitor.bms

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelUuid
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Whether the app can use Bluetooth right now. */
enum class BtStatus { UNSUPPORTED, NO_PERMISSION, BLUETOOTH_OFF, READY }

/** The runtime permissions BLE scanning and connecting need on this Android version. */
object BtPermissions {
    val required: Array<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }

    fun granted(context: Context): Boolean = required.all {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }
}

/**
 * JK BMS Bluetooth client: the Android counterpart of JKBmsBle in the batmon5 firmware.
 *
 * Monitors the BMS units the user selected and saved, at most [MAX_BATTERIES], matched by BLE
 * address. It never connects to any other device: without a selection nothing is monitored.
 * Every JK BMS a scan sees is listed in [found], for the selection screen.
 * Each battery has its own coroutine that connects, requests the device info and then the cell info
 * frames, and reconnects when the link drops.
 *
 * It scans and connects only while the app is visible (see [setVisible]).
 *
 * Everything runs on the main thread; BLE callbacks only complete deferreds or post to it.
 */
@SuppressLint("MissingPermission")  // every BLE call is made only while status == READY
class BmsManager(private val context: Context) {

    companion object {
        const val MAX_BATTERIES = 4
        private const val TAG = "JkBms"

        private const val CONNECT_TIMEOUT_MS = 10_000L
        private const val CONNECT_ATTEMPTS = 3
        private const val RECONNECT_INTERVAL_MS = 30_000L
        private const val HEALTH_TIMEOUT_MS = 30_000L    // disconnect after this long without data...
        private const val COMMAND_GRACE_MS = 20_000L     // ...unless a command was sent within this time
        private const val NO_DATA_MS = 10_000L           // show "no data" after this long without cell info
        // Android keeps the link up for 4 s after the last client closed it; reconnecting sooner gets the
        // same link back, so a BMS that stopped answering would never see a new connection
        private const val LINK_RELEASE_MS = 6_000L
        private const val DATA_REQUEST_INTERVAL_MS = 15_000L
        private const val SCAN_DURATION_MS = 10_000L     // short scans...
        private const val RESCAN_INTERVAL_MS = 30_000L   // ...repeated only while a battery is missing
        const val DATA_EXPIRY_MS = 300_000L              // a battery's values disappear 5 min after its last data
        private const val MAX_FOUND = 32
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val settings = BmsSettings(context)
    private val adapter: BluetoothAdapter? =
        context.getSystemService(BluetoothManager::class.java)?.adapter

    private val _status = MutableStateFlow(BtStatus.NO_PERMISSION)
    val status: StateFlow<BtStatus> = _status.asStateFlow()

    /** The saved selection; empty = nothing to monitor. */
    private val _selection = MutableStateFlow(settings.loadSelection())
    val selection: StateFlow<List<BmsDeviceId>> = _selection.asStateFlow()

    private val _monitoring = MutableStateFlow(settings.loadMonitoring())
    val monitoring: StateFlow<Boolean> = _monitoring.asStateFlow()

    /** The monitored batteries, in slot order. */
    private val _slots = MutableStateFlow(_selection.value.map { BatterySlot(it) })
    val slots: StateFlow<List<BatterySlot>> = _slots.asStateFlow()

    /** Every JK BMS seen by a scan since the app started, oldest first. */
    private val _found = MutableStateFlow<List<FoundBms>>(emptyList())
    val found: StateFlow<List<FoundBms>> = _found.asStateFlow()

    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning.asStateFlow()

    private val workers = ArrayList<SlotWorker>()  // one per slot while monitoring is active
    private var active = false                      // workers running
    private var started = false
    private var visible = false                     // the activity is on screen
    private var scanCallback: ScanCallback? = null
    private var scanTimeout: Job? = null
    private var lastScanMs = -RESCAN_INTERVAL_MS

    private val stateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = refresh()
    }

    // ==========================================================================================
    // Public API (main thread)
    // ==========================================================================================

    fun start() {
        if (started) return
        started = true
        ContextCompat.registerReceiver(
            context, stateReceiver, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        scope.launch {
            while (isActive) {
                maintenance()
                delay(1_000)
            }
        }
        refresh()
    }

    /** Re-checks permissions and the Bluetooth state; call after the user changed them. */
    fun refresh() {
        _status.value = when {
            adapter == null -> BtStatus.UNSUPPORTED
            !BtPermissions.granted(context) -> BtStatus.NO_PERMISSION
            !adapter.isEnabled -> BtStatus.BLUETOOTH_OFF
            else -> BtStatus.READY
        }
        applyState()
    }

    /**
     * Call when the app appears on or disappears from the screen. While it isn't visible, all BMS
     * units are disconnected, nothing is scanned and the values are dropped, as with monitoring off.
     */
    fun setVisible(visible: Boolean) {
        this.visible = visible
        refresh()
    }

    /**
     * Off: all BMS units are disconnected (so the JK BMS phone app can connect), scanning stops
     * and values are dropped. The selection is kept. Saved, survives a restart.
     */
    fun setMonitoring(enabled: Boolean) {
        settings.saveMonitoring(enabled)
        _monitoring.value = enabled
        applyState()
    }

    /** Monitors exactly these devices from now on (at most MAX_BATTERIES). Saved. */
    fun setSelection(devices: List<BmsDeviceId>) {
        val selection = devices.take(MAX_BATTERIES)
        settings.saveSelection(selection)
        _selection.value = selection
        stopWorkers()
        _slots.value = selection.map { BatterySlot(it) }
        applyState()
    }

    /** Full scan for the BMS selection screen: every JK BMS in range ends up in [found]. */
    fun startDiscovery() {
        startScan(discovery = true)
    }

    /** The selection screen was closed; while monitoring, a running scan may end by itself. */
    fun stopDiscovery() {
        if (!active) stopScan()
    }

    // ==========================================================================================
    // Monitoring on/off
    // ==========================================================================================

    private fun applyState() {
        val shouldRun = visible && _status.value == BtStatus.READY && _monitoring.value &&
            _selection.value.isNotEmpty()
        if (shouldRun && !active) {
            Log.i(TAG, "Monitoring on")
            active = true
            _slots.value.forEachIndexed { i, slot -> startWorker(i, slot.device) }
        } else if (!shouldRun && active) {
            Log.i(TAG, "Monitoring off")
            stopWorkers()
            stopScan()  // from now on only the selection screen scans
            _slots.value = _slots.value.map { BatterySlot(it.device) }  // drop old values
        }
        if (!visible || _status.value != BtStatus.READY) stopScan()
    }

    /** Starts the worker of a slot; call in slot order. */
    private fun startWorker(index: Int, device: BmsDeviceId) {
        val worker = SlotWorker(index, device)
        workers.add(worker)
        worker.job.start()  // only now: updateSlot() ignores workers that aren't in the list
    }

    private fun stopWorkers() {
        workers.forEach { it.job.cancel() }
        workers.clear()
        active = false
    }

    private fun maintenance() {
        val now = SystemClock.elapsedRealtime()
        // A battery's values disappear some time after its last data
        if (_slots.value.any { it.data != null && now - it.data.timestampMs > DATA_EXPIRY_MS }) {
            _slots.value = _slots.value.map {
                if (it.data != null && now - it.data.timestampMs > DATA_EXPIRY_MS) it.copy(data = null) else it
            }
        }
        // Rescan while a battery is disconnected, to wake up reconnects; no scanning once
        // all batteries are connected
        if (active && !_scanning.value && now - lastScanMs > RESCAN_INTERVAL_MS) {
            if (_slots.value.any { !it.link.isConnected }) startScan(discovery = false)
        }
    }

    // ==========================================================================================
    // Scanning
    // ==========================================================================================

    /**
     * discovery: unfiltered, to list every JK BMS (for the selection screen).
     * Otherwise filtered on the JK BMS service and the monitored addresses.
     */
    private fun startScan(discovery: Boolean) {
        if (!visible || _status.value != BtStatus.READY) return
        stopScan()
        val scanner = adapter?.bluetoothLeScanner ?: return
        val filters: List<ScanFilter>? = if (discovery) null else buildList<ScanFilter> {
            add(ScanFilter.Builder().setServiceUuid(ParcelUuid(JkProtocol.SERVICE_UUID)).build())
            for (slot in _slots.value) {
                if (BluetoothAdapter.checkBluetoothAddress(slot.device.address)) {
                    add(ScanFilter.Builder().setDeviceAddress(slot.device.address).build())
                }
            }
        }
        val scanSettings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                scope.launch { onScanResult(result) }
            }

            override fun onBatchScanResults(results: MutableList<ScanResult>) {
                scope.launch { results.forEach { onScanResult(it) } }
            }

            override fun onScanFailed(errorCode: Int) {
                Log.w(TAG, "Scan failed: $errorCode")
                val failed = this
                scope.launch { if (scanCallback === failed) stopScan() }
            }
        }
        try {
            scanner.startScan(filters, scanSettings, callback)
        } catch (e: Exception) {  // SecurityException, IllegalStateException (Bluetooth turning off)
            Log.w(TAG, "Scan not started: $e")
            return
        }
        scanCallback = callback
        _scanning.value = true
        lastScanMs = SystemClock.elapsedRealtime()
        scanTimeout = scope.launch {
            delay(SCAN_DURATION_MS)
            scanTimeout = null
            stopScan()
        }
    }

    private fun stopScan() {
        scanCallback?.let {
            try {
                adapter?.bluetoothLeScanner?.stopScan(it)
            } catch (e: Exception) {
                Log.w(TAG, "stopScan: $e")
            }
        }
        scanCallback = null
        scanTimeout?.cancel()
        scanTimeout = null
        _scanning.value = false
    }

    private fun onScanResult(result: ScanResult) {
        if (scanCallback == null) return  // arrived after the scan stopped
        val address = result.device.address
        val record = result.scanRecord
        val slots = _slots.value
        val isJkBms = record?.serviceUuids?.contains(ParcelUuid(JkProtocol.SERVICE_UUID)) == true ||
            slots.any { it.device.address == address }
        if (!isJkBms) return
        val name = record?.deviceName ?: runCatching { result.device.name }.getOrNull() ?: ""
        recordFound(address, name, result.rssi)

        if (!active) return

        // Monitored device: reconnect now if disconnected
        val index = slots.indexOfFirst { it.device.address == address }
        if (index >= 0) {
            val slot = slots[index]
            if (slot.device.name.isEmpty() && name.isNotEmpty()) {
                // Taken from an advertisement without scan response: now we know its name
                _slots.value = slots.toMutableList().also { it[index] = slot.copy(device = slot.device.copy(name = name)) }
            }
            if (slot.link == LinkState.DISCONNECTED) workers.getOrNull(index)?.kick()
        }
    }

    private fun recordFound(address: String, name: String, rssi: Int) {
        val now = SystemClock.elapsedRealtime()
        val list = _found.value.toMutableList()
        val index = list.indexOfFirst { it.id.address == address }
        if (index >= 0) {
            val old = list[index]
            // Advertisements without scan response have no name: keep the one we know
            list[index] = FoundBms(BmsDeviceId(address, name.ifEmpty { old.id.name }), rssi, now)
        } else {
            if (list.size >= MAX_FOUND) list.remove(list.minBy { it.lastSeenMs })
            list.add(FoundBms(BmsDeviceId(address, name), rssi, now))
        }
        _found.value = list
    }

    // ==========================================================================================
    // Connections: one worker per battery slot
    // ==========================================================================================

    private fun updateSlot(worker: SlotWorker, change: (BatterySlot) -> BatterySlot) {
        if (workers.getOrNull(worker.index) !== worker) return  // stopped meanwhile
        val slots = _slots.value
        if (worker.index >= slots.size) return
        _slots.value = slots.toMutableList().also { it[worker.index] = change(it[worker.index]) }
    }

    private enum class SessionResult { FAILED, ENDED, SILENT }

    private inner class SlotWorker(val index: Int, val device: BmsDeviceId) {
        private val tag = "$TAG[$index]"
        private val wakeUp = Channel<Unit>(Channel.CONFLATED)
        private var noData = false  // kept over a reconnect, until cell info arrives
        val job: Job = scope.launch(start = CoroutineStart.LAZY) { run() }

        /** The scan saw this BMS: connect now instead of at the next periodic retry. */
        fun kick() {
            wakeUp.trySend(Unit)
        }

        private suspend fun run() {
            var failures = 0
            while (true) {
                when (session()) {
                    SessionResult.ENDED -> {  // the link dropped: reconnect right away
                        failures = 0
                        delay(1_000)
                    }
                    SessionResult.SILENT -> {  // connected, but no data: let the link really drop first
                        failures = 0
                        delay(LINK_RELEASE_MS)
                    }
                    SessionResult.FAILED -> {
                        if (++failures < CONNECT_ATTEMPTS) {
                            delay(1_000)
                        } else {
                            Log.w(tag, "Connection failed after $failures attempts")
                            failures = 0
                            wakeUp.tryReceive()  // drop wake-ups from during the attempts
                            withTimeoutOrNull(RECONNECT_INTERVAL_MS) { wakeUp.receive() }
                        }
                    }
                }
            }
        }

        private suspend fun session(): SessionResult {
            val btDevice = try {
                adapter?.getRemoteDevice(device.address)
            } catch (e: IllegalArgumentException) {
                null
            } ?: return SessionResult.FAILED

            updateSlot(this) { it.copy(link = LinkState.CONNECTING) }
            val gatt = BmsGatt(context, btDevice, tag)
            try {
                if (!gatt.connect(CONNECT_TIMEOUT_MS)) return SessionResult.FAILED.also { disconnected() }
                Log.i(tag, "Connected to '${device.name}' ${device.address}")
                gatt.requestMtu(247)
                if (!gatt.discover() || !gatt.enableNotifications()) {
                    Log.w(tag, "JK BMS service not found or notifications refused")
                    return SessionResult.FAILED.also { disconnected() }
                }
                updateSlot(this) { it.copy(link = connectedState()) }
                return stream(gatt)
            } finally {
                gatt.close()
                disconnected()
            }
        }

        private fun disconnected() = updateSlot(this) { it.copy(link = LinkState.DISCONNECTED) }

        private fun connectedState() = if (noData) LinkState.NO_DATA else LinkState.CONNECTED

        private fun setNoData(value: Boolean) {
            if (noData == value) return
            noData = value
            updateSlot(this) { it.copy(link = connectedState()) }
        }

        /**
         * Requests DEVICE_INFO, then CELL_INFO as soon as its reply arrived; after that the BMS
         * streams cell info frames. Re-requests periodically in case it stops, and gives up when
         * nothing arrives for HEALTH_TIMEOUT_MS.
         */
        private suspend fun stream(gatt: BmsGatt): SessionResult {
            val assembler = FrameAssembler()
            var deviceInfoReceived = false
            var cellInfoRequested = false
            var now = SystemClock.elapsedRealtime()
            var lastData = now
            var lastCellInfo = now
            var lastRequest = now
            var lastCommand = 0L

            suspend fun request(): Boolean {
                val cmd = if (deviceInfoReceived) JkProtocol.CMD_CELL_INFO else JkProtocol.CMD_DEVICE_INFO
                val ok = gatt.write(JkProtocol.request(cmd))
                if (ok) lastCommand = SystemClock.elapsedRealtime()
                return ok
            }

            request()  // DEVICE_INFO
            while (true) {
                val received = withTimeoutOrNull(500) { gatt.notifications.receiveCatching() }
                now = SystemClock.elapsedRealtime()
                if (received != null) {
                    if (received.isClosed) return SessionResult.ENDED
                    val bytes = received.getOrNull() ?: continue
                    lastData = now
                    for (frame in assembler.add(bytes)) {
                        // Any reply means the BMS answered DEVICE_INFO: switch to CELL_INFO
                        deviceInfoReceived = true
                        if (handleFrame(frame)) {
                            lastCellInfo = now
                            setNoData(false)
                        }
                    }
                }

                if (now - lastCellInfo > NO_DATA_MS) setNoData(true)

                val waitingForResponse = lastCommand > 0 && lastData <= lastCommand
                val needCellInfo = deviceInfoReceived && !cellInfoRequested
                if (needCellInfo || (!waitingForResponse && now - lastRequest > DATA_REQUEST_INTERVAL_MS)) {
                    if (request() && deviceInfoReceived) cellInfoRequested = true
                    lastRequest = now
                }

                val dataRecent = now - lastData <= HEALTH_TIMEOUT_MS
                val commandRecent = lastCommand > 0 && now - lastCommand <= COMMAND_GRACE_MS
                if (!dataRecent && !commandRecent) {
                    Log.w(tag, "No data for ${HEALTH_TIMEOUT_MS / 1000} s, disconnecting")
                    return SessionResult.SILENT
                }
            }
        }

        /** Returns whether it was a cell info frame. */
        private fun handleFrame(frame: ByteArray): Boolean {
            if (!JkProtocol.checksumOk(frame)) Log.w(tag, "Checksum mismatch")
            val info = JkProtocol.parseCellInfo(frame)
            if (info == null) {
                val type = JkProtocol.frameType(frame)
                Log.i(tag, "Frame type 0x%02X ignored".format(type))
                return false
            }
            updateSlot(this) { slot -> slot.copy(data = merge(slot.data, info)) }
            _slots.value.getOrNull(index)?.data?.let {
                Log.d(tag, "V=%.2f I=%.2f SOC=%d%% T=%s/%s cells=%dS diff=%.3f".format(
                    it.voltage, it.current, it.soc, it.temp1, it.temp2, it.cells.size, it.cellDiff))
            }
            return true
        }
    }

    /** Merges a parsed cell info frame into the previous values (missing values are kept). */
    private fun merge(prev: BatteryData?, info: JkProtocol.CellInfo): BatteryData = BatteryData(
        voltage = if (info.voltage > 0) info.voltage else prev?.voltage ?: 0f,
        current = info.current ?: prev?.current ?: 0f,
        soc = info.soc ?: prev?.soc ?: 0,
        temp1 = info.temp1.takeIf { JkProtocol.validTemp(it) } ?: prev?.temp1,
        temp2 = info.temp2.takeIf { JkProtocol.validTemp(it) } ?: prev?.temp2,
        cells = info.cells.ifEmpty { prev?.cells.orEmpty() },
        timestampMs = SystemClock.elapsedRealtime(),
    )
}
