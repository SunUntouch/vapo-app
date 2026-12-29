# Troubleshooting

Known quirks of the devices and the app, and what helps.

## Known quirks & troubleshooting

| Problem | Cause / solution |
|---------|------------------|
| **Venty shows "PAr", pairing in Windows/Android fails** | The Venty must **not be paired**. Connect directly in the app (or with `ble_dump.py`); that works without pairing. Remove a failed pairing entry from the Bluetooth settings if necessary. |
| Device does not show up in the scan | Is the device on? Is it still connected to another device (PC, official app, second phone)? Disconnect that connection. |
| Connection fails sporadically (status 133) | Typical for Android. The app retries 3× right away; otherwise tap "Connect now". |
| Device switched on only after tapping "connect" | One attempt waits at most 10 s, then the background loop retries after 3 → 5 → 10 → 15 s, so the device connects within about 25 s after switching it on. |
| Bluetooth was off and switched on in the app, then no connection for a while (≤ v0.50.0) | A refused attempt left the state at "connecting" (no "connect now"), and the retry pauses had grown. Since v0.50.1 the app follows the Bluetooth switch: while it is off the loop waits ("Bluetooth is off"), when it is back it looks for the device in a short scan and connects at once. The S&B devices use random addresses and are never paired; after a Bluetooth restart Android only finds them again once a scan has seen them, so the app also scans once after two failed attempts in a row. |
| Switches in a bottom sheet froze on HyperOS | Seen on the user's Xiaomi: switches inside a card inside a sheet froze the whole sheet. The old app menu therefore put its switches directly into the sheet; since v0.50 the app settings are a page, only the device sheet remains. |
| Venty shows no current temperature | The Venty never reports one over BLE (`0x8000`, also while heating). The app shows the target and uses the device's "ready" flag. |
| Venty does not go back from boost to normal | The device ignores lower boost levels written directly; since v0.5.2 the app switches via verified steps (e.g. boost → superboost → normal). |
| Venty switches off after ~2 min at temperature | Its own auto-off countdown (119 s). Enable "keep on while the app is connected" in the ⚙ menu. |
| Values look wrong | Check the **raw Bluetooth data** (History → Log → ⋮ → "Raw Bluetooth data", "Changes only" on) and compare with the device display. "Copy" lets you pass the log on. |
| Taps on the Volcano seemed to do nothing (≤ v0.3.0) | The Volcano does not notify the client about its own writes; since v0.3.1 the app reads the target temperature back after writing it. |
| Following the BLE traffic from the PC | With a debug build: `adb logcat -s VapoBle` (the in-app log is mirrored to logcat). The release build never writes Bluetooth data to logcat (inbox/vapo-app#143); there use History → Log → ⋮ → "Raw Bluetooth data" → "Copy" (the "Copy" on the Log page itself copies the readable lines, not the traffic). |
| `INSTALL_FAILED_USER_RESTRICTED` | Xiaomi: see [build & install](development.md#build--install). |
