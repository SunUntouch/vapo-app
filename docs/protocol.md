# Storz & Bickel BLE protocol (working notes)

Sources (unofficial, reverse-engineered):
- storz-rs 0.2.1 – https://docs.rs/crate/storz-rs/latest/source/src/protocol/
- reactive-volcano-app – https://github.com/firsttris/reactive-volcano-app/blob/main/docs/protocol.md

Status: reading **verified on both own devices** (see below); writing verified only for the Volcano
target temperature. Open points at the end.

All UUIDs end with `-5354-4f52-5a26-4249434b454c` ("STORZ&BICKEL" in ASCII).
All temperatures on the wire are in **1/10 °C**, little endian.

---

## Summary

The short version (moved here from the README); the details with captures of the own devices follow
below.

### Volcano Hybrid: one characteristic per function

| Function            | UUID prefix | Format |
|---------------------|-------------|--------|
| Current temperature | `10110001`  | u32 LE, 1/10 °C, notify |
| Target temperature  | `10110003`  | u32 LE, 1/10 °C, read/write/notify |
| Heater on / off     | `1011000f` / `10110010` | write any 1 byte |
| Pump on / off       | `10110013` / `10110014` | write any 1 byte |
| Status register 1   | `1010000c`  | bits: `0x0020` heater, `0x2000` pump, `0x0200` auto shutdown |
| Auto-off remaining  | `1011000c`  | u16 LE seconds, notify |

The Volcano reports changes by notification by itself; no polling needed.

### Venty: command frames over one characteristic

Characteristic `00000001-…`, frame = `[command, mask, data…]`, requests are 20 bytes.

| Command | Meaning |
|---------|---------|
| `0x01`  | STATUS: temperatures, heat mode, boost, battery, settings |
| `0x02`  | firmware / bootloader |
| `0x04`  | run times (heating, charging) |
| `0x05`  | device data (serial number) |
| `0x06`  | brightness / vibration |

Example *target temperature 185 °C*: `01 02 00 00 3a 07 00 …` (mask `0x02` = target, `0x073a` = 1850).
The Venty sends STATUS **only on request**, so the app polls every 500 ms.

---

## Volcano Hybrid

Services: `10100000-…` (state), `10110000-…` (control)

| Char       | Meaning                    | Access        | Format                          |
|------------|----------------------------|---------------|---------------------------------|
| `10100003` | firmware version           | read          | ASCII (8 characters)            |
| `10100004` | BLE firmware version       | read          | ASCII                           |
| `10100008` | serial number              | read          | ASCII (8 characters)            |
| `1010000c` | register 1 (activity)      | read, notify  | u16 LE, bits see below (device sends 4 bytes) |
| `1010000d` | register 2 (display/unit)  | read, notify, write | u32 LE (write rule see below) |
| `1010000e` | register 3 (vibration)     | read, write   | u32 LE                          |
| `10110001` | current temperature        | read, notify  | u32 LE, 1/10 °C (≥ 6536 = invalid during start-up) |
| `10110003` | target temperature         | read, notify, write | u32 LE, 1/10 °C, 40–230 °C |
| `10110005` | display brightness         | read, write   | u16 LE, 0–100                   |
| `1011000c` | auto-off remaining         | read, notify  | u16 LE, seconds                 |
| `1011000d` | auto-off time              | read, write   | u16 LE, seconds                 |
| `1011000f` | heater ON                  | write         | 1 byte `0x00`                   |
| `10110010` | heater OFF                 | write         | 1 byte `0x00`                   |
| `10110013` | pump ON                    | write         | 1 byte `0x00`                   |
| `10110014` | pump OFF                   | write         | 1 byte `0x00`                   |
| `10110015` | operating hours            | read          | u16                             |
| `10110016` | operating minutes          | read          | u16                             |

**Register 1:** `0x0020` heater on · `0x0200` auto shutdown · `0x1000` pump switched on · `0x2000` pump motor running (also alone for the 1-s "vibration" burst) · `0x0400` target reached (observed) · `0x0003` set together with the heater (unknown)
**Register 2:** `0x0200` Fahrenheit · `0x1000` display while cooling (polarity unclear)
**Register 3:** `0x0400` vibration (inverted: set = off?)
**Register write:** u32 LE, lower 16 bits = bit, `+0x10000` = set, otherwise clear.
E.g. Fahrenheit on → `0x00010200` to register 2.

**Init:** notify on `1010000c`, `10110001`, `10110003` (optionally `1010000d`, `1011000c`).

---

## Venty (= Veazy protocol)

Service `00000000-…`, one characteristic `00000001-…` (write + notify).
Frames 20 bytes: `[cmd, mask, payload…]`, rest 0. Writes without response.

| Cmd    | Meaning                     |
|--------|-----------------------------|
| `0x01` | STATUS (read/write)         |
| `0x02` | FIRMWARE                    |
| `0x03` | ANALYSIS (error codes)      |
| `0x04` | EXTENDED_DATA (run times)   |
| `0x05` | DEVICE_DATA (serial no.)    |
| `0x06` | BRIGHTNESS/VIBRATION (7 bytes) |
| `0x0D` | FIND_MY_DEVICE              |
| `0x1D` | ADVERTISING_INFO            |

**STATUS frame (0x01):**

| Byte  | Content |
|-------|---------|
| 0     | `0x01` |
| 1     | write mask: `0x02` target · `0x04` boost · `0x08` superboost · `0x10` auto-off · `0x20` heat mode · `0x80` settings |
| 2–3   | current temp u16 LE (`0x8000` = no reading while the heater is off) |
| 4–5   | target temp u16 LE, 1/10 °C, 40–210 °C. Written: the **base** target. Reported: the **effective** target (see below) |
| 6     | boost offset °C |
| 7     | superboost offset °C |
| 8     | battery % |
| 9–10  | auto-off timer u16 LE |
| 11    | heat mode: 0 off · 1 normal · 2 boost · 3 superboost |
| 13    | charging if > 0 (seen: `2` on the own Venty, 2026-12-29; meaning of the value unknown) |
| 14/15 | settings value/mask: `0x01` °F · `0x02` target reached · `0x08` charge current opt. · `0x10` target changed on device · `0x20` charge voltage limit · `0x40` boost visualization |
| 16/17 | settings2 value/mask: `0x01` Bluetooth always on (missing in the real 16-byte answer) |

E.g. target 185 °C: `01 02 00 00 3a 07 00 …`
Heater on: `01 20 …` with byte 11 = 1.

**Init:** subscribe to notifications, then send `0x02`, `0x1D`, `0x01`, `0x04` (, `0x05`, `0x06`).
Then poll STATUS about every 500 ms.

**Brightness/vibration (0x06, 7 bytes):** brightness `[06, 01, val, 0,0,0,0]` (1–9) ·
vibration `[06, 08, 0,0,0, on, 0]` · boost timeout `[06, 10, 0,0,0,0, sec]`

---

## Verified on the own Volcano (2026-11-03, FW V01.03.00.00, Windows/bleak, read-only)

- Current temp `10110001` = 4 bytes (`ae 01 00 00` = 43.0 °C) → read as **u32 LE**
- Target temp `10110003` = 4 bytes (`fc 08 00 00` = 230.0 °C) → **u32 LE** (conflict 1 resolved)
- Registers `1010000c/d/e` = 4 bytes each (reg1 = 0 with heater/pump off; reg2 = `0x2000`; reg3 = `0x67`)
- `10110015` = 113 (operating hours), `10110016` = 51 (minutes)
- `1011000d` auto-off = 1800 s, `10110005` brightness = 100
- `10100008` serial no. `VH1A234V00`, `10100007` `HYBRID`, `10100006` `230VAC`
- Additionally unknown: service `10130000` (statistics/diagnostics?), `1010000f/10`
- `10110017` (u32, notify): constantly fluctuates around 325–332 → probably a **second temperature**
  (electronics/ambient?, 32.5 °C) while `10110001` showed 43.0 or 73.0 °C. Not the display value:
  while cooling, the display corresponds to `10110001`.
- Second measurement (after the app test, heater off, cooling): `10110001` = 73.0 °C, `10110003` = 180.0 °C
  (written by the app → **writing the target temperature works**), register 1 = 0
- `10110001` sends **no** notification within 10 s at a constant temperature (only on change?)
- The Volcano advertises as `S&B VOLCANO H`

### In-app log on the phone (2026-11-03 evening, heater off, cooling from ~186 °C)

- **Writes are not notified back:** after writing `10110003` (target) the Volcano sends **no**
  notification of the new value; reading it back right after the write returns the new value.
  → The app reads target/register 1 back after every write (this was the "tapping 180 does
  nothing" bug and very likely the reported "temperature is off" issue).
- `10110001` while cooling: one notification about every **5 s**, in whole **1.0 °C steps**
  (`44 07` 186.0 → `3a 07` 185.0 → … `cc 06` 174.0).
- `1010000d` (register 2) toggles between `0x2000` and `0x0000` about every 5 s, in sync with the
  temperature notifications → probably the display blinking while cooling. Only bit `0x0200`
  (Fahrenheit) is evaluated.
- `10110017` = `0x154` → 34.0 °C, slowly **rising** while the heating block cools → housing/
  electronics temperature, not the displayed value.

### Workflow run on the real device (2026-11-03, 180 → 230 °C in 10 °C steps with pumping)

- Ran completely and correctly: every target reached, pump on/off each time, heater off at the end.
- **Register 1 *is* notified** after heater/pump trigger writes (about 0.2–1 s later). A read right
  after the write often still returns the **old** value and can arrive after the notification →
  the app no longer reads register 1 back (v0.3.2), only the target temperature. Where it has to ask (is a switch-off
  confirmed?), a report that comes in during the read wins over the answer (seen 2026-12-25: 1 ms apart).
- Register 1 values seen: `0x0000` off · `0x0023` heater on · `0x0623` heater on + **`0x0400`** ·
  `0x3623` heater + pump (pump sets **`0x3000`**, the app checks `0x2000`).
- **Pump bits (corrected 2026-11-04):** `0x1000` = pump **switched on**, `0x2000` = pump motor
  running. A real pump phase always shows both (`0x3000`). The Volcano's **"vibration" is a 1-s pump
  burst** and shows `0x2000` alone (seen right after switching the heater on: `23 26` → `23 06`).
  The app treats only `0x1000` as "pump on", so the burst no longer appears as a 1-s pump step.
- **`0x0400` = "target reached"** (candidate): cleared right after every new target, set again a few
  seconds later when the temperature arrived (the workflow then started pumping). Could replace the
  derived "ready" state. Until it is verified (also when the target is lowered) the app derives
  "ready": reached from 1 °C below to 2 °C above a new target, then kept while not colder.
- Heating rate observed: roughly 174 → 230 °C in about 100 s.

## Verified on the own Venty (2026-11-03, FW V01.11, Windows/bleak, read requests only)

- Name `S&B VY1AB2CD` (short advertising name: `S&B VY___2CD`), **no pairing/bonding needed** –
  pairing via the Windows settings fails ("PAr" on the device), a direct GATT connect works.
- Services: GAP, GATT, device info (`2a29` = "Storz&Bickel"), `00000000-…` with char `00000001-…`
  (notify, write, write-without-response)
- Answers have a **variable length** (not always 20 bytes):
  - `02` FIRMWARE [20]: `02 01 "V01.11" 00 00 00 "B01.11" 00 00 00` → ASCII FW bytes 2–7, bootloader bytes 11–16 ✔
  - `1D` ADVERTISING_INFO [3]: `1d 00 00`
  - `01` STATUS [16]: `01 00 00 80 6c 07 0f 0f 4d 00 00 00 00 00 fa 00`
    → current `0x8000` (invalid, heater off) · target `0x076c` = 190.0 °C · boost +15 · superboost +15 ·
    battery 77 % · auto-off 0 · mode 0 (off) · not charging · settings `0xfa`
    → bytes 16/17 (settings2) are missing in the answer!
  - `04` EXTENDED [20]: heating time `6f 0f 00` = 3951 min · charging time `65 1d 00` = 7525 min
  - `05` DEVICE_DATA [19]: bytes 9–14 `1AB2CD` + 15–16 `VY` → serial no. `VY1AB2CD`, byte 17 `0f`, byte 18 `ff`
  - `06` BRIGHTNESS/VIBRATION [7]: brightness 8, vibration 1, boost timeout 0
- STATUS only arrives as an answer to a poll (polled every 500 ms → stable)
- The "setpoint reached" bit (`0x02` in byte 14) is also set while the heater is off → the app
  ignores it in mode 0.

### In-app log on the phone (2026-11-03/04, writes tested with the user present)

- **No current temperature at all:** bytes 2–3 are `00 80` (0x8000) in every STATUS answer, **also
  while heating** and in boost. The app shows the target instead and uses the "setpoint reached" bit
  (`0x02` in byte 14) for "ready" and for workflow steps "wait until reached".
- **Auto-off countdown:** bytes 9 + 10 are **added** (not a u16), start value **119 s** (`77 00`),
  counting down once per second while heating. Target, offset and settings writes do **not** reset
  it; switching the heater on or into superboost does. Writing mask `0x10` with bytes 9/10
  (e.g. `01 10 … 77 00` at bytes 9/10) **resets it** → used for the app's keep-alive (confirmed).
- **Target writes** (`01 02 … lo hi`) are applied and echoed in the next STATUS (unlike the Volcano).
- **Heat mode writes are asymmetric** (byte 11, mask `0x20`):

  | current → written | result |
  |---|---|
  | normal → boost / superboost | ✔ as written |
  | boost → superboost | ✔ |
  | boost → normal | ✗ ignored (tried 6×) |
  | superboost → boost | → **normal** |
  | any → off (0) / off → normal (1) | ✔ |

  The app reaches every mode via verified steps: boost → normal = superboost, boost;
  superboost → normal = boost; superboost → boost = boost, boost (confirmed working).
- **Writing the mode the device is already in moves it on**, like the mode button on the device
  (2026-12-19, inbox/vapo-app#97): boost → boost gives **superboost**, superboost → superboost gives
  normal (2 of 2 cases). Normal → normal was not tried. The app never writes the current mode again
  (except off).

### Target model in boost (2026-12-19, inbox/vapo-app#97, measured in the app log)

- A target write (mask `0x02`) sets the **base** target. STATUS bytes 4–5 report the **effective**
  target, which the display also shows: base in off/normal, base + boost offset in boost,
  **base + boost + superboost offset** in superboost. Measured with base 180 °C: offsets +15/+15 →
  195 / 210; offsets +12/+5 → 192 / **197** (display 197). Writing 175 in boost (+15) was reported as 190.
- The answer right after a **mode write** from the app already has the new mode but still the
  effective target of the mode before (e.g. superboost with 180, then 197 on the next answer
  0.1–0.3 s later). Mode changes on the device's own button arrived consistent.
- The app therefore computes base = reported − offsets of the reported mode, and keeps the known base
  on an answer whose mode or offsets differ from the previous answer (the base does not change with
  the mode). Offsets changed while heating in boost: not measured yet, handled the same way.
- **Settings verified:** brightness `06 01 vv` (1–9) and vibration `06 08 … vv@5` are applied and
  echoed by the next `06` answer; °F via `01 80 … b14=01 b15=01` (bit `0x01` in byte 14 of the
  STATUS answer follows). Auto-off time and boost timeout settings are still unknown.

### Volcano settings (2026-11-03, confirmed by the user on the device)

- Auto-off time `1011000d` written as u16 LE seconds, brightness `10110005` as u16 0–100,
  °F / display-on-cooling via register 2 and vibration via register 3 with the `+0x10000` set rule –
  all applied. Brightness can be written continuously while dragging.

## Demo devices

`sim/DemoDevices.kt` simulates both devices on this byte level (same characteristics, answer formats
and lengths, notify-only-when-subscribed, Venty answers only on request). Integration tests run the
real device classes against them, so a change in the protocol code that breaks the format shows up in
`DemoDevicesTest`.

## Open points (check on the device)

0. ~~Volcano temperature wrong in the app~~ → writes are not notified back; fixed by reading back
   (v0.3.1). Still to check: register 1 heater/pump bits **while heating** with the real device.
1. ~~Volcano target temp read: u16 or u32?~~ → u32
2. Volcano register bits: polarity of "display while cooling" / vibration, bit `0x0400` in reg. 1.
3. ~~Venty current temperature really always `0x8000`?~~ → yes, also while heating (no current
   temperature over BLE)
4. ~~Venty firmware answer: ASCII or version bytes?~~ → ASCII
5. ~~Venty: required init sequence, polling vs. notify~~ → polling, init sequence as above works
