# vapo BLE helper: protocol

The Windows desktop app (Kotlin/JVM) has no usable Bluetooth LE API of its own. It starts this small
.NET helper (`VapoBleHelper.exe`, WinRT `Windows.Devices.Bluetooth`) as a child process and talks to it
over **stdin/stdout, one JSON object per line** (UTF-8, `\n`). stderr is free text for logging and is
never parsed. inbox/vapo-app#114.

The Kotlin side (`WindowsBlePlatform`) maps this one to one onto the `BlePlatform` / `BleScanner` /
`BleConnection` interfaces in `shared/src/commonMain/kotlin/sunny/app/sb/vapo/ble/Ble.kt`.

## Conventions

| Item | Format |
|---|---|
| Address | `"AA:BB:CC:DD:EE:FF"`, upper case hex, as on Android |
| UUID | 128 bit, lower case, with dashes: `"10110001-5354-4f52-5a26-4249434b454c"` |
| Bytes | standard Base64 (with padding), `""` = empty |
| Request id | integer chosen by the app, unique per request; the reply carries the same `id` |

One helper serves the whole app: several devices can be connected at once, every device command
names its `address`.

## Requests (app -> helper)

Every request gets exactly one reply: `{"id":N,"ok":true, ...}` or `{"id":N,"ok":false,"error":"text"}`.
A request the helper cannot parse is answered with `ok:false` if it has an `id`, else logged to
stderr and ignored. Requests may overlap (the app does not wait for a reply before sending the next).

| `op` | Fields | Reply on success | Meaning |
|---|---|---|---|
| `hello` | | `"version":"1.0.0","protocol":1` | Handshake right after start |
| `adapter` | | `"on":true` | Is a Bluetooth adapter present and on (`Radio.State == On`) |
| `scanStart` | | | Start an active scan; `adv` events follow until `scanStop`. A second `scanStart` while scanning is ok (no-op) |
| `scanStop` | | | Stop the scan (ok also when not scanning) |
| `connect` | `address` | `"characteristics":["uuid",...]` | Connect, discover all services **uncached**, return every characteristic UUID. Fails with `ok:false` after 15 s |
| `disconnect` | `address` | | Close the connection and release all WinRT objects (ok also when not connected). Afterwards a `connection` event with `Disconnected`. A `connect` of the same address that is still running is given up first and answered with `"cancelled"` |
| `read` | `address`, `uuid` | `"value":"base64"` | Read uncached |
| `write` | `address`, `uuid`, `value`, `withResponse` (bool) | | Write with or without response |
| `notify` | `address`, `uuid` | | Subscribe: notifications if the characteristic supports notify, else indications |
| `quit` | | | Disconnect everything, reply, exit with code 0 |

Errors are short English texts (`"not connected"`, `"unknown characteristic"`, `"GATT status: Unreachable"`,
`"timeout"`, `"no adapter"`, `"cancelled"`).

## Events (helper -> app, no `id`)

| `event` | Fields | When |
|---|---|---|
| `adv` | `address`, `name` (string or null), `rssi` (int) | Every advertisement during a scan (no de-duplication: the app filters) |
| `notification` | `address`, `uuid`, `value` | A notification or indication arrived |
| `connection` | `address`, `state` (`"Connected"` / `"Disconnected"`) | The link state changed, also when the device went away by itself |
| `adapter` | `on` (bool) | The radio was switched on or off |

## Lifetime

- The helper exits when stdin closes (the app died or closed the pipe), after disconnecting all devices.
- The S&B devices use **random static addresses**: the helper remembers the address type from the scan
  and connects with it; for an address it has not seen it tries `Random` first, then `Public`.
- The connection is kept with `GattSession.MaintainConnection = true`; the helper never reconnects by
  itself (the app's controller owns the reconnect logic).

- `disconnect` succeeds even if Windows does not close an object properly (logged on stderr): the helper always forgets the
  connection. If the app gets no reply in 10 s, it ends the helper process; Windows closes all its links then.
- When the process ends by itself, the app fails all open requests and starts a new helper (at most 3 within 10 min; one the app ended itself
  does not count).

## Example

```
-> {"id":1,"op":"hello"}
<- {"id":1,"ok":true,"version":"1.0.0","protocol":1}
-> {"id":2,"op":"scanStart"}
<- {"id":2,"ok":true}
<- {"event":"adv","address":"C1:23:45:67:89:AB","name":"S&B VY 12345","rssi":-61}
-> {"id":3,"op":"connect","address":"C1:23:45:67:89:AB"}
<- {"id":3,"ok":true,"characteristics":["00000001-5354-4f52-5a26-4249434b454c", "..."]}
-> {"id":4,"op":"notify","address":"C1:23:45:67:89:AB","uuid":"00000001-5354-4f52-5a26-4249434b454c"}
<- {"id":4,"ok":true}
<- {"event":"notification","address":"C1:23:45:67:89:AB","uuid":"00000001-5354-4f52-5a26-4249434b454c","value":"AQIDBA=="}
```
