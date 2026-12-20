package nl.zencode.jkbmsmonitor.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import nl.zencode.jkbmsmonitor.bms.BatterySlot
import nl.zencode.jkbmsmonitor.bms.BmsManager
import nl.zencode.jkbmsmonitor.bms.BtStatus
import nl.zencode.jkbmsmonitor.bms.LinkState
import kotlin.math.roundToInt

/** Overview (all batteries together) and one card per battery: the batmon5 overview and battery list. */
@Composable
fun HomeScreen(
    slots: List<BatterySlot>,
    monitoring: Boolean,
    canMonitor: Boolean,
    autoMode: Boolean,
    status: BtStatus,
    onMonitoringChange: (Boolean) -> Unit,
    onOpenSelection: () -> Unit,
    onOpenBattery: (Int) -> Unit,
    onGrantPermission: () -> Unit,
    onEnableBluetooth: () -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        Header {
            Text("Batteries", Modifier.padding(start = 12.dp).weight(1f), fontSize = 22.sp,
                fontWeight = FontWeight.Bold)
            if (!monitoring || !canMonitor) {
                Text("Off", color = Palette.Label, fontSize = 15.sp)
            }
            Switch(
                checked = monitoring && canMonitor,
                onCheckedChange = onMonitoringChange,
                enabled = canMonitor,
                modifier = Modifier.padding(horizontal = 8.dp),
                colors = SwitchDefaults.colors(checkedTrackColor = Palette.Ok),
            )
            IconButton(onClick = onOpenSelection) {
                Icon(Icons.Filled.Settings, contentDescription = "BMS selection", tint = Palette.Label)
            }
        }
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            when (status) {
                BtStatus.UNSUPPORTED -> MessageCard("This device has no Bluetooth Low Energy.")
                BtStatus.NO_PERMISSION -> MessageCard(
                    "The app needs the Bluetooth permission to find and connect to the JK BMS.",
                    button = "Grant permission", onClick = onGrantPermission,
                )
                BtStatus.BLUETOOTH_OFF -> MessageCard(
                    "Bluetooth is off.", button = "Turn on Bluetooth", onClick = onEnableBluetooth,
                )
                BtStatus.READY -> {}
            }

            OverviewCard(slots, monitoring && canMonitor)

            when {
                !canMonitor -> MessageCard(
                    "No BMS selected. Tap the gear to choose the batteries to monitor.",
                    button = "Select BMS", onClick = onOpenSelection,
                )
                !monitoring -> MessageCard(
                    "Monitoring is off: all BMS units are disconnected, so the JK BMS app can " +
                        "connect. Turn the switch on to connect again.",
                )
                else -> {
                    if (slots.isEmpty() && autoMode) {
                        MessageCard(
                            "Looking for JK BMS units: the first ${BmsManager.MAX_BATTERIES} found are monitored. " +
                                "Tap the gear to choose the BMS units to monitor.",
                        )
                    }
                    slots.forEachIndexed { i, slot ->
                        BatteryCard(slot, Modifier.clickable { onOpenBattery(i) })
                    }
                    if (slots.any { it.link != LinkState.CONNECTED }) {
                        Text(
                            "A JK BMS accepts only one Bluetooth connection: close the JK BMS app " +
                                "(and other monitors) to let this app connect.",
                            color = Palette.Label, fontSize = 13.sp,
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )
                    }
                }
            }
            Spacer(Modifier.size(12.dp))
        }
    }
}

@Composable
fun MessageCard(text: String, button: String? = null, onClick: () -> Unit = {}) {
    Card(Modifier.fillMaxWidth()) {
        Text(text, color = Palette.Label, fontSize = 15.sp)
        if (button != null) {
            Button(onClick = onClick, modifier = Modifier.padding(top = 10.dp)) { Text(button) }
        }
    }
}

/** Average SOC and voltage, total power of the batteries with data. */
@Composable
private fun OverviewCard(slots: List<BatterySlot>, monitoring: Boolean) {
    val data = slots.mapNotNull { it.data }
    val soc = if (data.isEmpty()) null else data.map { it.soc }.average().roundToInt()
    val power = if (data.isEmpty()) null else data.sumOf { it.power.toDouble() }.toFloat()
    val voltage = if (data.isEmpty()) null else data.map { it.voltage }.average().toFloat()

    Card(Modifier.fillMaxWidth()) {
        Title("Battery")
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(132.dp), contentAlignment = Alignment.Center) {
                SocArc(soc ?: 0, Modifier.fillMaxSize())
                Text(
                    when {
                        !monitoring -> "Off"
                        soc == null -> "--"
                        else -> "$soc%"
                    },
                    fontSize = 32.sp, fontWeight = FontWeight.Bold,
                    color = if (monitoring) Palette.Value else Palette.Label,
                )
            }
            Spacer(Modifier.width(20.dp))
            Column(Modifier.weight(1f)) {
                Text("Power", color = Palette.Label, fontSize = 14.sp)
                Text(
                    if (power == null || !monitoring) "--" else formatPower(power),
                    color = if (power == null || !monitoring) Palette.Value else flowColor(power),
                    fontSize = 28.sp, fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.size(8.dp))
                Text("Voltage", color = Palette.Label, fontSize = 14.sp)
                Text(
                    if (voltage == null || !monitoring) "--" else formatVoltage(voltage),
                    fontSize = 22.sp, fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
private fun SocArc(soc: Int, modifier: Modifier) {
    Canvas(modifier.padding(6.dp)) {
        val stroke = 12.dp.toPx()
        val inset = stroke / 2
        val arcSize = Size(size.width - stroke, size.height - stroke)
        val topLeft = Offset(inset, inset)
        drawArc(Palette.Track, 135f, 270f, false, topLeft, arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
        if (soc > 0) {
            drawArc(Palette.Ok, 135f, 270f * soc.coerceIn(0, 100) / 100f, false, topLeft, arcSize,
                style = Stroke(stroke, cap = StrokeCap.Round))
        }
    }
}

/** One battery of the list: name, connection, SOC and the main values. */
@Composable
private fun BatteryCard(slot: BatterySlot, modifier: Modifier) {
    val data = slot.data
    Card(Modifier.fillMaxWidth().then(modifier)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(slot.device.name.ifEmpty { slot.device.address }, Modifier.weight(1f),
                fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Dot(linkColor(slot.link))
            Text(linkText(slot.link), Modifier.padding(start = 6.dp), color = Palette.Label, fontSize = 13.sp)
        }
        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (data == null) "--" else "${data.soc}%", Modifier.width(96.dp),
                fontSize = 30.sp, fontWeight = FontWeight.Bold)
            Bar((data?.soc ?: 0) / 100f, Palette.Ok, Modifier.weight(1f), height = 10)
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(Modifier.weight(1f)) {
                ValueRow("Voltage", data?.let { formatVoltage(it.voltage) } ?: "--")
                ValueRow("Current", data?.let { formatCurrent(it.current) } ?: "--",
                    data?.let { flowColor(it.current) } ?: Palette.Value)
                ValueRow("Power", data?.let { formatPower(it.power) } ?: "--",
                    data?.let { flowColor(it.power) } ?: Palette.Value)
            }
            Column(Modifier.weight(1f)) {
                ValueRow("Temp 1", formatTemp(data?.temp1))
                ValueRow("Temp 2", formatTemp(data?.temp2))
                ValueRow("Cell diff", data?.let { formatCellDiff(it.cellDiff) } ?: "--",
                    data?.let { cellDiffColor(it.cellDiff) } ?: Palette.Value)
            }
        }
    }
}
