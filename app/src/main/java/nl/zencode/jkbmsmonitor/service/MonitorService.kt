package nl.zencode.jkbmsmonitor.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch
import nl.zencode.jkbmsmonitor.MainActivity
import nl.zencode.jkbmsmonitor.R
import nl.zencode.jkbmsmonitor.bms
import nl.zencode.jkbmsmonitor.bms.BatterySlot
import nl.zencode.jkbmsmonitor.bms.LinkState
import nl.zencode.jkbmsmonitor.ui.formatPower
import kotlin.math.roundToInt

/**
 * Foreground service that keeps the app process, and with it the BLE connections, alive while
 * monitoring is on. Its notification shows the battery values; "Stop" turns monitoring off.
 */
class MonitorService : Service() {

    companion object {
        private const val TAG = "MonitorService"
        private const val CHANNEL_ID = "monitoring"
        private const val NOTIFICATION_ID = 1
        private const val NOTIFICATION_INTERVAL_MS = 2_000L
        private const val ACTION_STOP = "nl.zencode.jkbmsmonitor.STOP"

        /** Starts the service; call only while the Bluetooth permissions are granted. */
        fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, MonitorService::class.java))
            } catch (e: Exception) {  // e.g. not allowed from the background
                Log.w(TAG, "Not started: $e")
            }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val channel = NotificationChannel(
            CHANNEL_ID, getString(R.string.notification_channel), NotificationManager.IMPORTANCE_LOW,
        )
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        try {
            ServiceCompat.startForeground(
                this, NOTIFICATION_ID, buildNotification(bms.slots.value),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
            )
        } catch (e: Exception) {
            Log.w(TAG, "startForeground failed: $e")
            stopSelf()
            return
        }
        scope.launch {
            combine(bms.slots, bms.monitoring) { slots, monitoring -> slots to monitoring }
                .conflate()
                .collect { (slots, monitoring) ->
                    if (!monitoring) {
                        stopSelf()
                    } else {
                        getSystemService(NotificationManager::class.java)
                            .notify(NOTIFICATION_ID, buildNotification(slots))
                        delay(NOTIFICATION_INTERVAL_MS)  // values change with every frame
                    }
                }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            bms.setMonitoring(false)  // the collector above stops the service
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun buildNotification(slots: List<BatterySlot>): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, MonitorService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val lines = slots.map { slot ->
            val data = slot.data
            val values = when {
                data != null -> "${data.soc}%  ${formatPower(data.power)}  ${"%.2f V".format(data.voltage)}"
                slot.link == LinkState.CONNECTED -> "waiting for data"
                slot.link == LinkState.CONNECTING -> "connecting…"
                else -> "not connected"
            }
            "${slot.device.name.ifEmpty { slot.device.address }}: $values"
        }
        val withData = slots.mapNotNull { it.data }
        val title = if (withData.isEmpty()) {
            if (slots.isEmpty()) "Looking for batteries" else "Battery monitoring"
        } else {
            "${withData.map { it.soc }.average().roundToInt()}%  ·  ${formatPower(withData.sumOf { it.power.toDouble() }.toFloat())}"
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_battery)
            .setContentTitle(title)
            .setContentText(lines.firstOrNull() ?: "Searching…")
            .setStyle(NotificationCompat.BigTextStyle().bigText(lines.joinToString("\n").ifEmpty { "Searching…" }))
            .setContentIntent(open)
            .addAction(0, "Stop", stop)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }
}
