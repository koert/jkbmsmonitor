package nl.zencode.jkbmsmonitor.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import nl.zencode.jkbmsmonitor.bms.LinkState
import kotlin.math.abs

/** The batmon5 palette (docs/ui/battery-detail.html). */
object Palette {
    val Bg = Color(0xFF101418)
    val Card = Color(0xFF1B2128)
    val Track = Color(0xFF2A323C)
    val Disabled = Color(0xFF3A434E)
    val Label = Color(0xFF9AA5B1)
    val Value = Color(0xFFFFFFFF)
    val Ok = Color(0xFF3DDC84)        // also: charging
    val Warn = Color(0xFFFFB020)      // also: discharging
    val Alarm = Color(0xFFFF5A5A)
    val Offline = Color(0xFF5C6670)
}

const val CELL_DIFF_WARN = 0.050f   // V
const val CELL_DIFF_ALARM = 0.100f  // V
const val CELL_EMPTY_V = 2.80f      // LiFePO4 cell bar: empty...
const val CELL_FULL_V = 3.65f       // ...full

fun cellDiffColor(diff: Float): Color = when {
    diff >= CELL_DIFF_ALARM -> Palette.Alarm
    diff >= CELL_DIFF_WARN -> Palette.Warn
    else -> Palette.Ok
}

/** Full scale values of the power meter, in W. */
private val POWER_SCALES = listOf(100, 200, 500, 1_000, 2_000, 5_000, 10_000, 20_000, 50_000)
val MIN_POWER_SCALE = POWER_SCALES.first()

/**
 * The full scale of the power meter for [power], given the [current] one: grows as soon as the
 * power doesn't fit, but shrinks only when it is below 80% of the smaller scale, so that a power
 * around a limit doesn't make the meter jump between two scales.
 */
fun powerScale(current: Int, power: Float): Int {
    val p = abs(power)
    val needed = POWER_SCALES.firstOrNull { p <= it } ?: POWER_SCALES.last()
    if (needed >= current) return needed
    return minOf(current, POWER_SCALES.firstOrNull { p < 0.8f * it } ?: POWER_SCALES.last())
}

/** Green while charging, amber while discharging. */
fun flowColor(value: Float): Color = when {
    value > 0.05f -> Palette.Ok
    value < -0.05f -> Palette.Warn
    else -> Palette.Value
}

fun linkColor(link: LinkState): Color = when (link) {
    LinkState.CONNECTED -> Palette.Ok
    LinkState.NO_DATA -> Palette.Warn
    LinkState.CONNECTING -> Palette.Warn
    LinkState.DISCONNECTED -> Palette.Offline
}

fun linkText(link: LinkState): String = when (link) {
    LinkState.CONNECTED -> "Connected"
    LinkState.NO_DATA -> "Connected, no data"
    LinkState.CONNECTING -> "Connecting…"
    LinkState.DISCONNECTED -> "Not connected"
}

private fun signed(value: Float, decimals: Int): String {
    val text = "%.${decimals}f".format(abs(value))
    return when {
        value > 0.05f -> "+$text"
        value < -0.05f -> "−$text"
        else -> text
    }
}

/** In W, or in kW from 10 kW (what would round to more than 9999 W). */
fun formatPower(w: Float): String =
    if (abs(w) >= 9_999.5f) signed(w / 1_000, 2) + " kW" else signed(w, 0) + " W"

fun formatCurrent(a: Float): String = signed(a, 1) + " A"
fun formatVoltage(v: Float): String = "%.2f V".format(v)
fun formatTemp(t: Float?): String = if (t == null) "--" else "%.1f °C".format(t)
fun formatCellDiff(v: Float): String = "%.3f V".format(v)

@Composable
fun JkTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Palette.Ok,
            onPrimary = Palette.Bg,
            background = Palette.Bg,
            onBackground = Palette.Value,
            surface = Palette.Card,
            onSurface = Palette.Value,
            surfaceVariant = Palette.Track,
            onSurfaceVariant = Palette.Label,
            outline = Palette.Label,
        ),
    ) {
        // Without a Surface, Text would default to black
        CompositionLocalProvider(LocalContentColor provides Palette.Value, content = content)
    }
}

@Composable
fun Card(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Palette.Card)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        content = content,
    )
}

@Composable
fun Header(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    Row(
        modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

@Composable
fun Dot(color: Color, modifier: Modifier = Modifier) {
    Box(modifier.size(10.dp).clip(CircleShape).background(color))
}

@Composable
fun Title(text: String, modifier: Modifier = Modifier) {
    Text(text.uppercase(), modifier, color = Palette.Label, fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp)
}

/** A bar filled to [fraction] (0..1). */
@Composable
fun Bar(fraction: Float, color: Color, modifier: Modifier = Modifier, height: Int = 8) {
    Box(modifier.fillMaxWidth().height(height.dp).clip(RoundedCornerShape(50)).background(Palette.Track)) {
        val f = fraction.coerceIn(0f, 1f)
        if (f > 0f) {
            Box(Modifier.fillMaxWidth(f).height(height.dp).clip(RoundedCornerShape(50)).background(color))
        }
    }
}

/** "Label ........ value" */
@Composable
fun ValueRow(label: String, value: String, color: Color = Palette.Value) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = Palette.Label, fontSize = 15.sp)
        Text(value, color = color, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
}
