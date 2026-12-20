package nl.zencode.jkbmsmonitor.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import nl.zencode.jkbmsmonitor.bms.BatterySlot

/** One battery per page: SOC, values and every cell voltage. ‹ › or swipe pages through them. */
@Composable
fun DetailScreen(slots: List<BatterySlot>, initialIndex: Int, onBack: () -> Unit) {
    val pager = rememberPagerState(initialPage = initialIndex.coerceIn(0, (slots.size - 1).coerceAtLeast(0))) {
        slots.size
    }
    val scope = rememberCoroutineScope()
    val current = slots.getOrNull(pager.currentPage)

    Column(Modifier.fillMaxSize()) {
        Header {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Palette.Label)
            }
            if (current != null) {
                Dot(linkColor(current.link), Modifier.padding(start = 4.dp, end = 8.dp))
                Text(current.device.name.ifEmpty { current.device.address }, Modifier.weight(1f),
                    fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            } else {
                Spacer(Modifier.weight(1f))
            }
            if (slots.size > 1) {
                IconButton(
                    onClick = { scope.launch { pager.animateScrollToPage(pager.currentPage - 1) } },
                    enabled = pager.currentPage > 0,
                ) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "Previous battery")
                }
                Text("${pager.currentPage + 1}/${slots.size}", color = Palette.Label, fontSize = 14.sp)
                IconButton(
                    onClick = { scope.launch { pager.animateScrollToPage(pager.currentPage + 1) } },
                    enabled = pager.currentPage < slots.size - 1,
                ) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Next battery")
                }
            }
        }
        HorizontalPager(pager, Modifier.fillMaxSize(), beyondViewportPageCount = 1) { page ->
            slots.getOrNull(page)?.let { BatteryDetail(it) }
        }
    }
}

@Composable
private fun BatteryDetail(slot: BatterySlot) {
    val data = slot.data
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Card(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(if (data == null) "--" else "${data.soc}", fontSize = 44.sp, fontWeight = FontWeight.Bold)
                Text("%", Modifier.padding(start = 2.dp, bottom = 6.dp), color = Palette.Label,
                    fontSize = 26.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                Text(linkText(slot.link), Modifier.padding(bottom = 10.dp), color = Palette.Label, fontSize = 13.sp)
            }
            Bar((data?.soc ?: 0) / 100f, Palette.Ok, Modifier.padding(vertical = 8.dp), height = 10)
            ValueRow("Voltage", data?.let { formatVoltage(it.voltage) } ?: "--")
            ValueRow("Current", data?.let { formatCurrent(it.current) } ?: "--",
                data?.let { flowColor(it.current) } ?: Palette.Value)
            ValueRow("Power", data?.let { formatPower(it.power) } ?: "--",
                data?.let { flowColor(it.power) } ?: Palette.Value)
            ValueRow("Temperature 1", formatTemp(data?.temp1))
            ValueRow("Temperature 2", formatTemp(data?.temp2))
        }

        Card(Modifier.fillMaxWidth()) {
            val cells = data?.cells.orEmpty()
            val diff = data?.cellDiff ?: 0f
            Row(verticalAlignment = Alignment.CenterVertically) {
                Title(if (cells.isEmpty()) "Cells" else "Cells (${cells.size}S)", Modifier.weight(1f))
                Text("Diff ", color = Palette.Label, fontSize = 14.sp)
                Text(if (data == null) "--" else formatCellDiff(diff),
                    color = if (data == null) Palette.Value else cellDiffColor(diff),
                    fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }
            if (cells.isEmpty()) {
                Text("--", Modifier.padding(top = 8.dp), color = Palette.Label)
            } else {
                // The lowest cell takes the colour of the difference once it is amber or red
                val lowest = cells.indexOf(cells.min())
                val lowColor = if (diff >= CELL_DIFF_WARN) cellDiffColor(diff) else null
                Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    cells.withIndex().chunked(2).forEach { pair ->
                        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            pair.forEach { (i, v) ->
                                CellRow(i + 1, v, if (i == lowest) lowColor else null, Modifier.weight(1f))
                            }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
        Spacer(Modifier.size(12.dp))
    }
}

@Composable
private fun CellRow(number: Int, voltage: Float, highlight: Color?, modifier: Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Text("$number", Modifier.width(22.dp), color = Palette.Label, fontSize = 13.sp)
        Bar(
            (voltage - CELL_EMPTY_V) / (CELL_FULL_V - CELL_EMPTY_V),
            highlight ?: Palette.Ok,
            Modifier.weight(1f).padding(end = 8.dp),
            height = 6,
        )
        Text("%.3f".format(voltage), color = highlight ?: Palette.Value, fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold)
    }
}
