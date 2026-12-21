# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Project

Android app (Kotlin, Jetpack Compose, minSdk 29, compileSdk/targetSdk 37) that monitors JK BMS battery management systems over Bluetooth Low Energy. It ports the battery part of the batmon5 ESP32 firmware (`\\wsl.localhost\Ubuntu\home\koert\project\camper\batmon5`, mainly `components/jk_bms/src/jk_bms_ble.cpp` and the designs in `docs/ui/`). When behaviour is in doubt, that firmware is the reference: timings, the parser and the UI rules (colours, cell-difference limits) were copied from it. The firmware's solar (Epever) card was deliberately not ported.

## Commands

Run from the project root (Windows: `.\gradlew.bat` in PowerShell, `./gradlew.bat` in Git Bash):

```bash
./gradlew :app:assembleDebug                 # build the debug APK
./gradlew :app:testDebugUnitTest             # JVM unit tests (protocol parser)
./gradlew :app:testDebugUnitTest --tests "nl.zencode.jkbmsmonitor.bms.JkProtocolTest.parses32CellFrame"
./gradlew :app:lintDebug                     # lint; errors fail the build
./gradlew :app:installDebug                  # install on a connected device
```

The bar: no Kotlin compiler warnings, and lint warnings only for the deliberately pinned versions below. There is no Python on the Windows side, so don't script edits with it.

## Build setup

- AGP 9.5.3 has Kotlin built in (no `kotlin-android` plugin). The Compose compiler plugin (`org.jetbrains.kotlin.plugin.compose`) must match the Kotlin version built into AGP, which is 2.2.10 (`./gradlew buildEnvironment` shows it). Don't bump it on its own.
- The Compose BOM is pinned at 2025.08.00, because newer BOMs need compileSdk 37.1, which isn't installed.
- Versions live in `gradle/libs.versions.toml`. There is no AppCompat or Material Components dependency: the XML theme is `android:Theme.Material.NoActionBar` and only colours the window before Compose draws.

## Architecture

- **`JkBmsApp`** creates the single `BmsManager` and starts it. Code reaches it through the `Context.bms` extension. Because it lives in the Application rather than an activity, the connections survive a rotation.
- **`bms/BmsManager`** is the Android counterpart of `JKBmsBle`. All of its state is in `StateFlow`s (`status`, `monitoring`, `selection`, `slots`, `found`, `scanning`), and it does everything on `Dispatchers.Main.immediate`, so there is no locking. BLE callbacks only post to that thread or complete deferreds.
  - **Slots:** there is one `BatterySlot` per monitored BMS, at most `MAX_BATTERIES` (4).
  - **Selection:** the app only connects to devices the user checked and saved on the selection screen, matched by address. An empty `selection` (also the initial state) means there is nothing to monitor. This deliberately differs from the firmware, which picks up units by name on its own. Scans list any device advertising the `ffe0` service in `found`, whatever its name.
  - **Workers:** each slot has a `SlotWorker` coroutine that connects, streams and reconnects. Workers are created `LAZY` and started by `startWorker()` only after they are in the `workers` list. `updateSlot()` ignores workers that aren't in that list, so a cancelled worker can't overwrite state.
  - **Starting and stopping:** `applyState()` starts the workers when the app is visible, `status == READY && monitoring` and the selection isn't empty, and stops them otherwise. `MainActivity` reports visibility with `setVisible()` from `onStart`/`onStop`, skipping `onStop` on a configuration change. There is deliberately no foreground service or notification: in the background the app disconnects and doesn't scan. Call `refresh()` after a permission or Bluetooth change; the activity's `onResume` does.
  - **Scans:** a scan lasts 10 s. Discovery scans (from the selection screen) are unfiltered. Rescans while monitoring filter on the `ffe0` service UUID and the slots' addresses. Nothing is scanned while the app isn't visible.
- **`bms/BmsGatt`** wraps one `BluetoothGatt` as suspend functions. Only one GATT operation may be pending, so call them one after another from the worker. Notifications arrive in a `Channel` that is closed on disconnect; the worker sees that as the end of the session. The code covers both the API 33+ and the older write/notify APIs: the API 33+ calls return `BluetoothStatusCodes`, not GATT status codes.
- **`bms/JkProtocol`** is pure Kotlin and unit tested.
  - Request frames: `AA 55 90 EB cmd …` with a sum checksum. DEVICE_INFO is 0x97, CELL_INFO is 0x96.
  - `FrameAssembler` cuts the 300-byte `55 AA EB 90` frames out of the notification stream.
  - `parseCellInfo` handles the JK02 24S and 32S layouts. It picks the layout whose pack voltage matches the sum of the cells; in the 32S layout every field after the cells sits 32 bytes later. Offsets in the code are payload offsets, which are the esphome frame offsets minus 4.
  - Temperatures come from their esphome offsets, falling back to the firmware's backwards search when those offsets hold no plausible value.
- **Session flow** (`SlotWorker.stream`): send DEVICE_INFO; after any reply, send CELL_INFO once, then the BMS streams cell info frames. When no reply is outstanding, the request is repeated every 15 s. The session ends after 30 s without data, unless a command was sent in the last 20 s. It then waits 6 s before reconnecting, because Android keeps the link up for 4 s after `close()` and would hand the same one back. A failed connect is retried 3 times, then again after 30 s or as soon as a scan sees the device. After 10 s without cell info the slot shows `NO_DATA` ("Connected, no data"), also across reconnects, until cell info arrives. Values expire 5 minutes after the last frame.
- **UI** (`ui/`): `MainActivity` navigates with a saveable int (`SCREEN_HOME`, `SCREEN_SELECT`, or ≥ 0 for a battery's detail page) plus `BackHandler`; there is no navigation library. The screens are `HomeScreen` (overview and battery cards), `DetailScreen` (a pager, one page per battery) and `SelectScreen`, which calls `startDiscovery` when it opens and `stopDiscovery` when it closes. `ui/Common.kt` holds the batmon5 palette, the cell-difference limits (0.050/0.100 V), the cell bar range (2.80–3.65 V) and the formatters.
- **Demo mode** (`demo/Demo.kt`): debug builds only, switched on from the selection screen, for checking the UI without a BMS. `src/debug` has the made-up batteries as a pure function of time, and `src/release` an empty counterpart with the same signatures, so change both together. It only replaces what the home and detail screens show; `BmsManager` doesn't know about it and keeps running.

## Device behaviour to keep in mind

- A JK BMS accepts only one BLE connection. The monitoring switch exists so the JK BMS phone app can connect; turning it off disconnects everything and drops the values.
- The runtime permissions are `BLUETOOTH_SCAN`/`BLUETOOTH_CONNECT` on API 31+ and `ACCESS_FINE_LOCATION` on API 29–30 (`BtPermissions`). Every BLE call is marked `@SuppressLint("MissingPermission")` and made only while `status == READY`.
