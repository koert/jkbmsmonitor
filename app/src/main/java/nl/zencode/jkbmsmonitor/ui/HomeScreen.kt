package nl.zencode.jkbmsmonitor.ui

import android.content.res.Configuration
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import nl.zencode.jkbmsmonitor.bms.BatterySlot
import nl.zencode.jkbmsmonitor.bms.BtStatus
import nl.zencode.jkbmsmonitor.bms.LinkState
import kotlin.math.roundToInt

/** Overview (all batteries together) and one card per battery: the batmon5 overview and battery list. */
@Composable
fun HomeScreen(
    slots: List<BatterySlot>,
    monitoring: Boolean,
    canMonitor: Boolean,
    status: BtStatus,
    onMonitoringChange: (Boolean) -> Unit,
    onOpenSelection: () -> Unit,
    onOpenBattery: (Int) -> Unit,
    onGrantPermission: () -> Unit,
    onEnableBluetooth: () -> Unit,
    title: String = "Batteries",
) {
    Column(Modifier.fillMaxSize()) {
        Header {
            Text(title, Modifier.padding(start = 12.dp).weight(1f), fontSize = 22.sp,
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
        if (LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE) {
            // Overview on the left, batteries on the right; each side scrolls by itself
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ScrollColumn(Modifier.weight(1f).padding(start = 12.dp)) {
                    OverviewCard(slots, monitoring && canMonitor, maxMeterScale = 1.2f)
                }
                ScrollColumn(Modifier.weight(1f).padding(end = 12.dp)) {
                    StatusMessage(status, onGrantPermission, onEnableBluetooth)
                    BatteryList(slots, monitoring, canMonitor, onOpenSelection, onOpenBattery)
                }
            }
        } else {
            // The overview stays in place, the batteries scroll below it
            Column(Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OverviewCard(slots, monitoring && canMonitor)
                ScrollColumn(Modifier.fillMaxWidth().weight(1f)) {
                    StatusMessage(status, onGrantPermission, onEnableBluetooth)
                    BatteryList(slots, monitoring, canMonitor, onOpenSelection, onOpenBattery)
                }
            }
        }
    }
}

/** Cards below each other, scrolling when they don't fit. */
@Composable
private fun ScrollColumn(modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.verticalScroll(rememberScrollState()).padding(bottom = 22.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        content = content,
    )
}

/** Why Bluetooth can't be used, with a button to solve it; nothing when it can. */
@Composable
private fun StatusMessage(status: BtStatus, onGrantPermission: () -> Unit, onEnableBluetooth: () -> Unit) {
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
}

/** One card per battery, or why there are none. Call in a [ScrollColumn]. */
@Composable
private fun BatteryList(
    slots: List<BatterySlot>,
    monitoring: Boolean,
    canMonitor: Boolean,
    onOpenSelection: () -> Unit,
    onOpenBattery: (Int) -> Unit,
) {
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

private val METER_SIZE = 150.dp

/**
 * Average SOC and total power of the batteries with data. The meters, text included, are drawn at
 * [maxMeterScale] times their normal size, or smaller when they don't fit next to each other.
 */
@Composable
private fun OverviewCard(slots: List<BatterySlot>, monitoring: Boolean, maxMeterScale: Float = 1f) {
    val data = slots.mapNotNull { it.data }
    val soc = if (data.isEmpty()) null else data.map { it.soc }.average().roundToInt()
    val power = if (data.isEmpty()) null else data.sumOf { it.power.toDouble() }.toFloat()

    Card(Modifier.fillMaxWidth()) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val scale = (maxWidth / (METER_SIZE * 2 + 8.dp)).coerceAtMost(maxMeterScale)
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density * scale, density.fontScale)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    val meter = Modifier.trimMeterGap().size(METER_SIZE)
                    Box(meter, contentAlignment = Alignment.Center) {
                        SocArc(soc ?: 0, Modifier.fillMaxSize())
                        MeterLabel("SOC")
                        Text(
                            when {
                                !monitoring -> "Off"
                                soc == null -> "--"
                                else -> "$soc%"
                            },
                            fontSize = 36.sp, fontWeight = FontWeight.Bold,
                            color = if (monitoring) Palette.Value else Palette.Label,
                        )
                    }
                    PowerMeter(power.takeIf { monitoring }, meter)
                }
            }
        }
    }
}

private const val ARC_START = 135f  // degrees, clockwise from 3 o'clock: the gap is at the bottom
private const val ARC_SWEEP = 270f
private val METER_STROKE = 14.dp

@Composable
private fun SocArc(soc: Int, modifier: Modifier) {
    Canvas(modifier.padding(6.dp)) {
        meterArc(Palette.Track, ARC_START, ARC_SWEEP)
        if (soc > 0) meterArc(Palette.Ok, ARC_START, ARC_SWEEP * soc.coerceIn(0, 100) / 100f)
    }
}

/**
 * Power with zero at the top: charging fills the arc to the right, discharging to the left.
 * The scale follows the power, see [powerScale].
 */
@Composable
private fun PowerMeter(power: Float?, modifier: Modifier) {
    var lastScale by remember { mutableIntStateOf(MIN_POWER_SCALE) }
    val scale = if (power == null) lastScale else powerScale(lastScale, power)
    SideEffect { lastScale = scale }

    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize().padding(6.dp)) {
            val zero = ARC_START + ARC_SWEEP / 2
            meterArc(Palette.Track, ARC_START, ARC_SWEEP)
            if (power != null && power != 0f) {
                val fraction = (power / scale).coerceIn(-1f, 1f)
                // Clipped to its own half, so the arc starts flat at zero instead of with a round cap
                val middle = size.width / 2
                clipRect(left = if (power > 0) middle else 0f, right = if (power > 0) size.width else middle) {
                    meterArc(flowColor(power), zero, ARC_SWEEP / 2 * fraction)
                }
            }
            // Zero mark
            drawLine(Palette.Label, Offset(size.width / 2, 0f), Offset(size.width / 2, METER_STROKE.toPx()), 2.dp.toPx())
        }
        MeterLabel("Power")
        val text = if (power == null) "--" else formatPower(power)
        Text(
            text,
            color = if (power == null) Palette.Value else flowColor(power),
            fontSize = if (text.length > 7) 21.sp else 25.sp,  // "−12.35 kW" must fit inside the arc
            fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false,
        )
    }
}

/** Leaves out the empty bottom of a square round meter: the arc ends well above it. */
private fun Modifier.trimMeterGap() = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    layout(placeable.width, (placeable.height * 0.88f).roundToInt()) { placeable.place(0, 0) }
}

/** What a round meter shows, above its value. */
@Composable
private fun BoxScope.MeterLabel(text: String) {
    Text(text, Modifier.align(Alignment.TopCenter).padding(top = 32.dp), color = Palette.Label, fontSize = 14.sp)
}

/** One arc of a round meter that fills the canvas. */
private fun DrawScope.meterArc(color: Color, start: Float, sweep: Float) {
    val stroke = METER_STROKE.toPx()
    drawArc(
        color, start, sweep, false, Offset(stroke / 2, stroke / 2),
        Size(size.width - stroke, size.height - stroke), style = Stroke(stroke, cap = StrokeCap.Round),
    )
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
