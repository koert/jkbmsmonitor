# JK BMS monitor (Android)

Android app that monitors JK BMS battery management systems over Bluetooth Low Energy:
the phone counterpart of the battery part of the batmon5 ESP32 firmware
(`~/project/camper/batmon5`, components/jk_bms). Kotlin, Jetpack Compose, minSdk 29.

## Screens

| Screen | Shows | Navigation |
|--------|-------|------------|
| **Batteries** (home) | Overview: average SOC and total power (meters). One card per BMS: name, connection, SOC, voltage, current, power, temperatures, cell voltage difference | Switch: monitoring on/off. Gear: BMS selection. Tap a card: details |
| **Battery details** | One battery per page: SOC, voltage, current, power, both temperatures, every cell voltage with the cell difference | ‹ › or swipe: other batteries. Back: home |
| **BMS selection** | Every JK BMS in range with signal strength; check the ones to monitor (at most 4) | Refresh: scan again. Save: store the selection. Back: cancel |

The power meter has zero at the top: charging fills it to the right, discharging to the left. Its
scale starts at ±100 W and adjusts itself to the power. Powers above 9999 W are shown in kW.

The overview stays in place while the battery cards scroll below it. In landscape, the overview is on
the left and the battery cards are on the right.

The colours follow batmon5: green while charging, amber while discharging. The cell difference
turns amber from 0.050 V and red from 0.100 V, and the lowest cell then takes the same colour.

## Behaviour (as in batmon5)

- **Which BMS units:** the ones checked on the selection screen, matched by Bluetooth address
  and saved. Until a selection is saved, the app connects to nothing (unlike batmon5).
- A JK BMS accepts only one Bluetooth connection: close the JK BMS app to let this app connect.
- **Monitoring off** disconnects every BMS (so the JK BMS app can connect) and drops the values;
  the selection is kept. The state is saved.
- A battery's values disappear five minutes after its last data.
- The app only monitors while it is visible. When it goes to the background or the screen turns
  off, it disconnects every BMS and drops the values; it reconnects when it is opened again.

## Demo mode

Debug builds have a demo mode, to check the screens without a battery in range: gear, then "Demo mode".
It shows four made-up batteries that go through charging, discharging, high power, a large cell
difference and every connection state in 50 seconds. The title then reads "Demo". It turns off when
you switch it off, save a selection or close the app.

## Code

```
bms/JkProtocol.kt    request frames, cell info parser (JK02 24S/32S), frame assembler
bms/BmsGatt.kt       one GATT connection as suspend functions
bms/BmsManager.kt    scanning, selection, one reconnecting worker per battery, data expiry
bms/BmsSettings.kt   selection and monitoring on/off (SharedPreferences)
ui/                  Compose screens and the batmon5 palette
demo/Demo.kt         made-up batteries (src/debug; empty in src/release)
```

Protocol (from syssi/esphome-jk-bms, as in batmon5): service `ffe0`, characteristic `ffe1`
(notify + write). The app sends DEVICE_INFO (0x97), then CELL_INFO (0x96) after the first reply;
the BMS then streams 300-byte cell info frames. Temperatures are read at their esphome offsets
and, when those hold no plausible value, searched for like batmon5 does.

Unit tests for the parser: `./gradlew :app:testDebugUnitTest`.

Not ported: the solar (Epever) card, which needs the phone to join the solar controller's
WiFi access point.
