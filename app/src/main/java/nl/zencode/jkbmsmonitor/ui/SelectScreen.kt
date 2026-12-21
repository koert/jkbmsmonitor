package nl.zencode.jkbmsmonitor.ui

import android.os.SystemClock
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import nl.zencode.jkbmsmonitor.bms.BmsDeviceId
import nl.zencode.jkbmsmonitor.bms.BmsManager
import nl.zencode.jkbmsmonitor.bms.FoundBms

/**
 * Every JK BMS in range, with signal strength; check the ones to monitor (at most MAX_BATTERIES).
 * Saved devices stay listed at the top even when they are not in range.
 * [demo]: whether the demo mode is on, null when this build has none.
 */
@Composable
fun SelectScreen(
    monitored: List<BmsDeviceId>,
    found: List<FoundBms>,
    scanning: Boolean,
    onRefresh: () -> Unit,
    onSave: (List<BmsDeviceId>) -> Unit,
    onBack: () -> Unit,
    demo: Boolean?,
    onDemoChange: (Boolean) -> Unit,
) {
    // Checked addresses, in the order they were checked (= battery order)
    val checked = rememberSaveable(saver = listSaver(), init = {
        mutableStateListOf<String>().apply { addAll(monitored.map { it.address }) }
    })
    val now by produceState(SystemClock.elapsedRealtime()) {
        while (true) {
            delay(1_000)
            value = SystemClock.elapsedRealtime()
        }
    }
    LaunchedEffect(Unit) { onRefresh() }

    val foundByAddress = found.associateBy { it.id.address }
    val rows: List<Pair<BmsDeviceId, FoundBms?>> =
        monitored.map { (foundByAddress[it.address]?.id?.takeIf { f -> f.name.isNotEmpty() } ?: it) to foundByAddress[it.address] } +
            found.filter { f -> monitored.none { it.address == f.id.address } }.map { it.id to it }

    Column(Modifier.fillMaxSize()) {
        Header {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Palette.Label)
            }
            Text("BMS selection", Modifier.weight(1f), fontSize = 20.sp, fontWeight = FontWeight.Bold)
            if (scanning) {
                Text("Scanning…", color = Palette.Label, fontSize = 14.sp)
                Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = Palette.Label)
                }
            } else {
                IconButton(onClick = onRefresh) {
                    Icon(Icons.Filled.Refresh, contentDescription = "Scan again", tint = Palette.Label)
                }
            }
        }
        Text(
            "Check the BMS units to monitor (at most ${BmsManager.MAX_BATTERIES}). " +
                "Close the JK BMS app first: a BMS accepts only one connection.",
            Modifier.padding(horizontal = 16.dp, vertical = 4.dp), color = Palette.Label, fontSize = 13.sp,
        )
        if (demo != null) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Demo mode (made-up batteries)", Modifier.weight(1f), fontSize = 15.sp)
                Switch(
                    checked = demo, onCheckedChange = onDemoChange,
                    colors = SwitchDefaults.colors(checkedTrackColor = Palette.Ok),
                )
            }
        }
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (rows.isEmpty()) {
                item {
                    Text(if (scanning) "Searching…" else "No JK BMS found. Tap refresh to scan again.",
                        Modifier.padding(8.dp), color = Palette.Label)
                }
            }
            items(rows, key = { it.first.address }) { (id, seen) ->
                val isChecked = id.address in checked
                val enabled = isChecked || checked.size < BmsManager.MAX_BATTERIES
                Card(
                    Modifier.fillMaxWidth().clickable(enabled = enabled) {
                        if (isChecked) checked.remove(id.address) else checked.add(id.address)
                    },
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = isChecked, onCheckedChange = null, enabled = enabled,
                            colors = CheckboxDefaults.colors(checkedColor = Palette.Ok, checkmarkColor = Palette.Bg),
                        )
                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                            Text(id.name.ifEmpty { "(no name)" }, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                                color = if (enabled) Palette.Value else Palette.Disabled)
                            Text(id.address, color = Palette.Label, fontSize = 12.sp)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            if (seen == null) {
                                Text("Not found", color = Palette.Offline, fontSize = 13.sp)
                            } else {
                                Text("${seen.rssi} dBm", color = rssiColor(seen.rssi), fontSize = 13.sp)
                                Text(age(now - seen.lastSeenMs), color = Palette.Label, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.End) {
            Button(onClick = {
                val byAddress = rows.associate { it.first.address to it.first }
                onSave(checked.mapNotNull { byAddress[it] })
            }) { Text("Save") }
        }
    }
}

private fun listSaver() = androidx.compose.runtime.saveable.listSaver<MutableList<String>, String>(
    save = { it.toList() },
    restore = { mutableStateListOf<String>().apply { addAll(it) } },
)

private fun rssiColor(rssi: Int) = when {
    rssi >= -75 -> Palette.Ok
    rssi >= -90 -> Palette.Warn
    else -> Palette.Alarm
}

private fun age(ms: Long): String {
    val s = ms / 1000
    return when {
        s < 5 -> "now"
        s < 60 -> "$s s ago"
        else -> "${s / 60} min ago"
    }
}
