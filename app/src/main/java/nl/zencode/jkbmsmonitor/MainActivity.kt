package nl.zencode.jkbmsmonitor

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import nl.zencode.jkbmsmonitor.bms.BmsManager
import nl.zencode.jkbmsmonitor.bms.BtPermissions
import nl.zencode.jkbmsmonitor.bms.BtStatus
import nl.zencode.jkbmsmonitor.service.MonitorService
import nl.zencode.jkbmsmonitor.ui.DetailScreen
import nl.zencode.jkbmsmonitor.ui.HomeScreen
import nl.zencode.jkbmsmonitor.ui.JkTheme
import nl.zencode.jkbmsmonitor.ui.Palette
import nl.zencode.jkbmsmonitor.ui.SelectScreen

private const val SCREEN_HOME = -1
private const val SCREEN_SELECT = -2  // other values: battery details of that slot

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Palette.Bg.toArgb()),
            navigationBarStyle = SystemBarStyle.dark(Palette.Bg.toArgb()),
        )
        super.onCreate(savedInstanceState)
        setContent {
            JkTheme {
                Box(Modifier.fillMaxSize().background(Palette.Bg).safeDrawingPadding()) {
                    App(bms)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        bms.refresh()  // permissions may have been changed in the system settings
    }
}

@Composable
private fun App(bms: BmsManager) {
    val status by bms.status.collectAsState()
    val monitoring by bms.monitoring.collectAsState()
    val selection by bms.selection.collectAsState()
    val slots by bms.slots.collectAsState()
    val found by bms.found.collectAsState()
    val scanning by bms.scanning.collectAsState()
    var screen by rememberSaveable { mutableIntStateOf(SCREEN_HOME) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { bms.refresh() }
    val enableBluetoothLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { bms.refresh() }
    val requestPermissions = {
        val notifications = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            arrayOf(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            emptyArray()
        }
        permissionLauncher.launch(BtPermissions.required + notifications)
    }

    // Ask once at start; afterwards the home screen has a button
    LaunchedEffect(Unit) {
        if (status == BtStatus.NO_PERMISSION) requestPermissions()
    }
    // Keep monitoring in the background while it is on (the service stops itself when it's off)
    val context = LocalContext.current
    LaunchedEffect(status, monitoring) {
        if (status == BtStatus.READY && monitoring) MonitorService.start(context)
    }

    when {
        screen == SCREEN_SELECT -> {
            BackHandler { screen = SCREEN_HOME }
            SelectScreen(
                monitored = selection ?: slots.map { it.device },
                found = found,
                scanning = scanning,
                onRefresh = { bms.startDiscovery() },
                onSave = {
                    bms.setSelection(it)
                    screen = SCREEN_HOME
                },
                onBack = { screen = SCREEN_HOME },
            )
            DisposableEffect(Unit) { onDispose { bms.stopDiscovery() } }
        }
        screen >= 0 && monitoring && slots.isNotEmpty() -> {
            BackHandler { screen = SCREEN_HOME }
            DetailScreen(slots, initialIndex = screen, onBack = { screen = SCREEN_HOME })
        }
        else -> HomeScreen(
            slots = slots,
            monitoring = monitoring,
            canMonitor = selection?.isNotEmpty() ?: true,
            autoMode = selection == null,
            status = status,
            onMonitoringChange = { bms.setMonitoring(it) },
            onOpenSelection = { screen = SCREEN_SELECT },
            onOpenBattery = { screen = it },
            onGrantPermission = requestPermissions,
            onEnableBluetooth = {
                enableBluetoothLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
            },
        )
    }
}
