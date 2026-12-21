package nl.zencode.jkbmsmonitor.bms

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.withTimeoutOrNull

/**
 * One BLE connection to a JK BMS. Android's GATT API is callback based and allows only one
 * operation at a time; every suspend function here starts one operation and waits for its
 * callback, so call them one after another from a single coroutine.
 *
 * Notifications arrive in [notifications], which is closed when the link drops.
 */
@SuppressLint("MissingPermission")  // callers check the Bluetooth permissions first
class BmsGatt(private val context: Context, private val device: BluetoothDevice, private val tag: String) {

    private enum class Op { MTU, DISCOVER, WRITE_DESCRIPTOR, WRITE_CHARACTERISTIC }

    private class Pending(val op: Op, val done: CompletableDeferred<Boolean>)

    private var gatt: BluetoothGatt? = null
    private var characteristic: BluetoothGattCharacteristic? = null
    private val _notifications = Channel<ByteArray>(Channel.UNLIMITED)
    val notifications: ReceiveChannel<ByteArray> get() = _notifications

    @Volatile private var connected: CompletableDeferred<Boolean>? = null
    @Volatile private var pending: Pending? = null
    @Volatile var isConnected = false
        private set

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                isConnected = true
                connected?.complete(true)
            } else {
                if (isConnected) Log.i(tag, "Disconnected (status $status)")
                isConnected = false
                connected?.complete(false)
                pending?.done?.complete(false)
                _notifications.close()
            }
        }

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
            finish(Op.MTU, status)
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            finish(Op.DISCOVER, status)
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            finish(Op.WRITE_DESCRIPTOR, status)
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            finish(Op.WRITE_CHARACTERISTIC, status)
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            _notifications.trySend(value)
        }

        @Deprecated("Called instead of the 3-argument version before Android 13")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                @Suppress("DEPRECATION")
                c.value?.let { _notifications.trySend(it.copyOf()) }
            }
        }
    }

    /** Connects; false when the BMS doesn't answer within [timeoutMs]. */
    @Suppress("DEPRECATION")  // connectGatt is deprecated in SDK 37, but still works on every supported version
    suspend fun connect(timeoutMs: Long): Boolean {
        val done = CompletableDeferred<Boolean>()
        connected = done
        gatt = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
            ?: return false
        return withTimeoutOrNull(timeoutMs) { done.await() } ?: false
    }

    /** A larger MTU lets a 300-byte frame arrive in fewer notifications; optional. */
    suspend fun requestMtu(mtu: Int): Boolean = operation(Op.MTU) { it.requestMtu(mtu) }

    /** Finds the JK BMS service and characteristic. */
    suspend fun discover(): Boolean {
        if (!operation(Op.DISCOVER, timeoutMs = 10_000) { it.discoverServices() }) return false
        characteristic = gatt?.getService(JkProtocol.SERVICE_UUID)?.getCharacteristic(JkProtocol.CHAR_UUID)
        return characteristic != null
    }

    suspend fun enableNotifications(): Boolean {
        val c = characteristic ?: return false
        val g = gatt ?: return false
        if (!g.setCharacteristicNotification(c, true)) return false
        val cccd = c.getDescriptor(JkProtocol.CCCD_UUID) ?: return true  // some clones lack it
        val value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        return operation(Op.WRITE_DESCRIPTOR) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                it.writeDescriptor(cccd, value) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                cccd.value = value
                @Suppress("DEPRECATION")
                it.writeDescriptor(cccd)
            }
        }
    }

    /** Writes a request frame; without response when the characteristic supports it. */
    suspend fun write(frame: ByteArray): Boolean {
        val c = characteristic ?: return false
        val noResponse = c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0
        val type = if (noResponse) BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                   else BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        return operation(Op.WRITE_CHARACTERISTIC) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                it.writeCharacteristic(c, frame, type) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                c.writeType = type
                @Suppress("DEPRECATION")
                c.value = frame
                @Suppress("DEPRECATION")
                it.writeCharacteristic(c)
            }
        }
    }

    fun close() {
        isConnected = false
        pending?.done?.complete(false)
        connected?.complete(false)
        _notifications.close()
        gatt?.let {
            it.disconnect()
            it.close()
        }
        gatt = null
        characteristic = null
    }

    /**
     * Ends the pending operation if it is an [op]. The BMS also starts an MTU exchange of its own, so
     * onMtuChanged can arrive while another operation is pending; that must not end the other one.
     */
    private fun finish(op: Op, status: Int) {
        pending?.takeIf { it.op == op }?.done?.complete(status == BluetoothGatt.GATT_SUCCESS)
    }

    private suspend fun operation(op: Op, timeoutMs: Long = 5_000, start: (BluetoothGatt) -> Boolean): Boolean {
        val g = gatt ?: return false
        if (!isConnected) return false
        val done = CompletableDeferred<Boolean>()
        pending = Pending(op, done)
        if (!start(g)) {
            pending = null
            return false
        }
        val result = withTimeoutOrNull(timeoutMs) { done.await() } ?: false
        pending = null
        return result
    }
}
