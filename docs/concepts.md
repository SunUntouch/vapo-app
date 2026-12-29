# Concepts & planning

Working document for further development. As of 2026-11-03, v0.3.0.
Legend: ✅ done · 🟡 partly · ⬜ planned

---

## 1. Workflows (command chains)

> *"Heat to xx °C, then pump for x seconds, then keep heating …"*

### 1.1 Data model ✅

A **workflow** (`Workflow`) is a list of **steps** (`WorkflowStep`) plus metadata (name, target device,
"heater off at the end"). Stored as JSON (`workflows.json`) with a version number for later
migrations. Unknown fields are ignored, old files stay readable.

| Step         | JSON type  | Parameters                  | Devices        |
|--------------|------------|-----------------------------|----------------|
| Temperature  | `target`   | °C, "wait until reached"    | all            |
| Pump         | `pump`     | seconds                     | Volcano        |
| Wait         | `wait`     | seconds                     | all            |
| Heater       | `heater`   | on/off                      | all            |
| Heat mode    | `heatMode` | normal/boost/superboost     | Venty (boost)  |
| Notice       | `notify`   | text                        | all            |

**Safety rules of the runner** (all covered by tests):
- After a pump step the pump **always** switches off, also on cancel.
- If "heater off at the end" is set, the heater is also switched off on cancel and on failure.
- A dropped connection ends the workflow with a failure.
- Waiting for the heat-up takes at most 20 min (tolerance ±1.5 °C).
- The target temperature is clamped to the device range (Venty max. 210 °C).
- A new workflow only replaces the old one after the old one has fully cleaned up.
- A workflow cannot start while recording, and recording cannot start while a workflow runs.

**Ideas for more step types** ⬜
- `repeat`: repeat a block n times, e.g. "3× (pump 20 s, wait 10 s)"
- `ramp`: raise the temperature slowly (e.g. +1 °C every 10 s) for a gentle start
- `waitForUser`: "Balloon changed?", continue on tap or via the volume key
- `vibrate` / `sound`: phone feedback instead of (or in addition to) the snackbar
- `pumpUntil`: pump until the temperature drops by x °C (Volcano specific, experimental)
- set `brightness` / `vibration` on the device

### 1.2 Operating concepts

| # | Concept | Description | Pros | Cons | Status |
|---|---------|-------------|------|------|--------|
| A | **List editor** | steps as cards below each other, each with −/+ controls, ↑/↓/✕ | simple, robust, quick to build | gets confusing for long workflows | ✅ v0.2 |
| B | **Timeline / curve** | chart temperature over time; drag points, pump phases as bars | very visual, matches a live curve | complex, touch precision | ⬜ |
| C | **Recording mode** | tap "record", use the device normally → the app stores the actions with their time gaps as a workflow | no editor needed, intuitive | result may need touching up | ✅ v0.3 |
| D | **Template wizard** | "How many balloons? Start temp? Step size?" → workflow is generated | ideal for beginners | only for typical patterns | ⬜ |
| E | **Block editor** | drag & drop of blocks, nestable (repeat blocks) | powerful, makes `repeat` usable | complex UI | ⬜ |
| F | **Text/JSON** | edit, import, export and share workflows as text | for power users, easy exchange | not for everyday use | ✅ import/export (v0.22); editing as text ⬜ |

**Recommended order:** A ✅ → C ✅ → F (import/export, little effort) → D → B.
The block editor E only pays off once `repeat` exists.

### 1.3 Recording mode (C) ✅

- Observes the **device state**, not the app buttons: operations on the device itself are recorded
  too, and only what the device really accepted ends up in the workflow.
- Conversion rules (`RecordingConverter`):
  - pauses ≥ 3 s → wait step (rounded to seconds), shorter pauses are dropped
  - heater on → "set target" with the temperature of that moment
  - "reached" right after a temperature step → that step gets "wait until reached";
    the heat-up time is **not** stored (it depends on the start temperature)
  - temperature changes ≤ 2.5 s apart (stepper taps) are merged
  - pump on … off → pump step with the measured duration; other actions while pumping split it
  - target changes while the heater is off are remembered and used when it is switched on
  - the time after the last action is not stored
- UI: banner with fixed height on all pages (time, step count, last steps, discard/done);
  "Done" opens the draft in the editor ("Save recording").
- Tested including **record → replay yields the same commands**.

**Ideas** ⬜
- Recording markers ("insert notice here") while recording
- Option "keep the real heat-up time as a wait" for people who want exact timing
- Pause the recording

### 1.4 Execution & feedback
- ✅ Status banner on all pages: step x/y, remaining time, cancel
- ✅ Start right from the control page (only matching workflows) or from the list
- ⬜ Foreground service with notification ("Step 3/6 · 185 °C reached"), so workflows keep running with
  the display off. **Important before relying on workflows in everyday use.**
- ✅ Pause/resume (v0.21); ⬜ skip a step
- ⬜ Workflow history: when, how long, temperature curve
- ⬜ Home screen shortcut / widget "start workflow X"

---

## 2. App structure

### 2.1 Navigation (v0.3) ✅

```
┌────────────────────────────────────────┐
│ [RunBanner: running workflow]          │  always visible when active
│ [RecordBanner: recording]              │
├────────────────────────────────────────┤
│                                        │
│  Device   │Workflows│ Design │  Log    │  ← bottom navigation bar
│  scan →   │ list →  │ lang., │ BLE     │
│  control  │ editor  │ theme  │ debug   │
│  page     │         │        │         │
└────────────────────────────────────────┘
```

### 2.2 Target structure ⬜

| Tab | Content |
|-----|---------|
| **Devices** | all known devices as cards (Volcano + Venty at the same time), auto-connect, control page per device |
| **Workflows** | list, editor, recording, templates, import/export, history |
| **History** | sessions with temperature curve, statistics (heating time per day, favorite temperatures) |
| **Settings** | language, design, controls, device settings (°C/°F, brightness, vibration, auto-off), debug log (hidden/developer mode), about |

### 2.3 Code structure ✅

```
shared/commonMain
 ├─ ble/        platform interfaces, debug log (decorator)
 ├─ protocol/   pure byte logic per device (stateless, testable)
 ├─ device/     Vaporizer interface + implementations
 ├─ sim/        demo devices (simulated Volcano/Venty on BLE level)
 ├─ workflow/   workflows: model, runner, recorder, repository
 ├─ i18n/       Strings (En, De), language selection
 ├─ settings/   settings + theme model
 ├─ storage/    TextStore + JSON configuration
 ├─ app/        VapoController (orchestration), AppMessage
 ├─ util/       formatting
 └─ ui/         Compose UI + theme/
```

**Next architecture steps:**
- ⬜ `VapoController` → list of active devices (several at the same time)
- ⬜ `desktopMain`: `WindowsBlePlatform` and module `desktopApp` (demo devices already work there)
- ⬜ Navigation with a back stack (system back button in the editor), e.g. `navigation-compose` (multiplatform)
- ⬜ Once there are more dependencies: Koin as lightweight DI

---

## 3. Everyday improvements (quality of life)

### Already in
- ✅ Quick temperatures (configurable under Design → Controls)
- ✅ Screen stays on while a device is connected (can be switched off)
- ✅ BLE debug log with filters and copy function
- ✅ Example workflows on first start
- ✅ Recording mode
- ✅ Demo devices (try everything without hardware)
- ✅ Bilingual UI (English/German), in-app language switch
- ✅ Stable layout: banners and the temperature card no longer change height while tapping

### High value, little effort ⬜
1. **Auto-connect** to the last used device on app start
2. **"Temperature reached" notification** with vibration (also without a workflow)
3. **Back button** in the editor and sub-pages
4. Remember a **favorite temperature per device**; optionally set it on connect
5. **Haptic feedback** on −/+ and start/stop
6. **Rename a device** ("Living room Volcano")
7. **Hold to pump** = pump runs only while the finger is on the button (Volcano)

### Medium effort ⬜
8. **Foreground service**: connection and workflows keep running in the background
9. **Live temperature curve** on the control page (last 10 min)
10. **Quick settings tile**: heater on/off, status in the tile text
11. **Home widget**: temperature, battery, workflow start
12. **Several devices at once** (Volcano preheats while the Venty is in use)
13. **Session timer / statistics**: heating time today/week, battery cycles (Venty)
14. **Battery warning** (Venty below x %)

### Bigger / later ⬜
15. **Windows desktop app** (same UI)
16. **Wear OS tile** (temperature on the wrist)
17. **Voice commands / assistant shortcuts** ("Volcano to 185 degrees")
18. **Backup / sync** of workflows and settings (file export, later cloud)
19. ~~Multilingual UI~~ ✅ v0.3

---

## 4. UI customization (theming)

Tokens, status colors and building blocks: see [design-system.md](design-system.md).

### 4.1 Done (v0.2/v0.3) ✅

| Setting | Description |
|---------|-------------|
| Language | System / Deutsch / English |
| Mode | system / light / dark |
| Pure black | AMOLED background in dark mode |
| High contrast | spreads the tones for better readability |
| Material You | colors from the wallpaper (Android 12+), replaces the own colors |
| Color palettes | 12 presets, among them Ember, Volcano, Ocean, Forest, Lavender, Graphite |
| Own colors | 3 roles (accent, selection, second accent), each with hue and saturation sliders plus hex input |
| Corners | 0–32 dp, applies to all Material components |
| Font size | 80–140 %, on top of the system setting |

**Technique:** `buildColorScheme()` builds a complete Material 3 scheme from 3 seed colors. Lightness
is computed as *perceived* tones (CIE L-star), not as HSL lightness, so every color has the same
contrast at the same tone. A test checks the WCAG contrasts for all presets and 12 hues in all modes
(text on surfaces ≥ 7:1, on colors ≥ 3:1, on containers ≥ 4.5:1).

### 4.2 Expansion stages ⬜

**Stage 2: fine control**
- Own color for **background/surfaces** (neutral tone and tint saturation)
- **Temperature color gradient**: the display goes from cold (blue) via warm (orange) to hot (red),
  colors selectable
- Choose a **font** (system, rounded, mono, condensed) via bundled fonts
- **Density**: compact / normal / spacious (spacing, button heights)
- **Temperature display**: size, decimal on/off, progress as bar/ring/off

**Stage 3: layout**
- **Configurable control page**: show/hide cards and sort them via drag & drop
  (temperature, target, heating, workflows, info)
- **Big control mode**: huge buttons and temperature, e.g. for the table
- Own theme per device (Volcano red, Venty blue)

**Stage 4: sharing**
- Export/import themes as JSON (`theme.json`), share as code
- Several saved themes, e.g. switched by schedule (day/night)

**Data model extension:** `ThemeSettings` always gets new fields with a default value, so old
`settings.json` files stay valid (covered by the test `oldSettingsFileWithoutNewFieldsStillLoads`).

---

## 5. Backlog from the user (2026-11-04)

✅ Done in v0.6 (verified on the phone): **background service + notification control**:
- Foreground service while a device is connected (connection, workflows and keep-alive keep running
  with the display off).
- Notification with **start/stop and temperature −/+** (and heater on/off, stop workflow); buttons work
  on the lock screen. "Temperature reached" with vibration.
- **HyperOS focus notification** (island + big buttons): reuse the format analyzed in smart-sunrise-v2,
  `app/src/main/java/de/sununtouch/smartsunrise/alarm/HyperOsFocus.kt` (extras `miui.focus.param`,
  `miui.focus.actions`, `miui.focus.pics`; availability via `canShowFocus`; excludes Android 16 live
  updates). Stopwatch scene = session time, state text = temperature/status.

- ✅ Hold-to-repeat ± buttons (accelerating) with conflated sending; not possible for notification
  buttons (Android only reports single taps there).

Further wishes, in no particular order:
1. ✅ (v0.10) Sort (own order with arrows, name, device, duration; both directions) and "only matching" filter.
   Original wish: **Workflows:** sortable (change the order in the list), and only show workflows matching the
   connected device.
2. ✅ (v0.10, verified on the Poco Watch) Short event notifications, one switch each in the app menu: temperature reached, workflow finished/cancelled, workflow notices, connection lost while heating.
   Original wish: **Smartwatch notification for the Poco Watch:** like smart-sunrise-v2 ("fitness watch": a short
   plain, non-ongoing notification, because watch apps such as Mi Fitness skip ongoing ones).
3. ✅ (v0.8) **Remembered devices / tidy start screen:** show devices that were connected before; the scan only
   starts automatically when none is stored, otherwise a "+ add device" button opens the search
   (the demo devices move there too).
4. ✅ (v0.10) App menu sheet (language, unit, design page, log tab switch, notifications, about).
   Original wish: **⚙ menu on the start screen:** switch the log tab on/off (off by default in a release build); the
   Design page moves in there, plus further app settings (to be decided together).
5. **Voice control?** (e.g. assistant shortcuts "Volcano to 185 degrees") – to be evaluated.
7. ✅ (v0.10) App icon (flame, adaptive + monochrome) and app name "Vapo Control".
   **Revisit the icons together when the UI design is reworked** (roadmap item "final UI check"):
   the app icon and in-app vector icons instead of the emoji/text glyphs.
   Original wish: **Icons:** an own app icon (adaptive + monochrome for themed icons) and proper vector icons in the
   app instead of the current emoji/text glyphs (tabs, ⚙, ⏺, step chips).
8. ✅ (v0.13) **Home screen widgets**: control widget (small/large by size) and favorites widget,
   bound to the active device or to one remembered device, settings page with live preview.
   **Polish in the UI check** (user, 2026-11-05): use the space better (gap above "+N more",
   spacing, font sizes that follow the widget size), look and icons (colors, corners, contrast),
   texts ("Nicht verbunden." with period, temperature format, titles).
   ✅ (v0.29, 2026-11-09) **Rework the device binding (user, 2026-11-06):** the per-device "+ widget" buttons in
   the app feel unintuitive. Instead: only the two widget kinds again; a fresh vaporizer widget (not
   the favorites one) shows **one button** that lists the available devices and connects; after
   connecting a **lock** (or similar) in the widget binds that vaporizer to the widget for good.
   While locked, the widget can always reconnect and take over control, ideally **silently** with a
   small status indicator: not connected → connecting → connected / failed → (disconnect) → not
   connected.
11. ✅ (v0.15–v0.20, 2026-11-06) Temperature history with sessions and statistics (incl. time of
    day), start modes (heater stays on / off later), device cards with customizable badges
    (20 symbols, colors, color wheel), quick settings tile (one tap connects and heats, badge symbol).
12. ✅ (v0.21–v0.22, 2026-11-06, built while the user was away; all verified on the phone 2026-11-09) Workflow steps
    **repeat** (the N steps before, up to 50× more, unrolled into an execution plan) and **wait for
    tap**, **pause/continue** of a running workflow, and **share/import** (file, share sheet,
    clipboard, QR code with ZXing; import dialog with checkboxes). File ending stays `.vapo.json`
    (user decision 2026-11-09): Android matches "open with" by MIME type, and only `.json` gets a
    known one (`application/json`); an own ending would arrive as `application/octet-stream`.
13. ✅ (v0.22.1–v0.23, 2026-11-09, verified on the phone) Fixed pump/wait steps running too long
    with the screen off (fixed end times + wake lock) and the scroll jump on connect. **Balloon
    profiles**: measure with "Full", add measurements (averaged), stop point per balloon, manual
    pump auto-stop (🎈 row), linked workflow step "fill balloon".
14. ✅ (v0.24, 2026-11-09, verified on the phone) ☀ button for "keep screen on", readable
    durations, optional reminder sound while waiting for "continue" (interval, try it, optionally
    also on the watch), recording option "long pauses as wait for tap".
15. ✅ (v0.25, 2026-11-09, verified on the phone) Statistics and history overhaul: key figures kept
    for good (curves limited, default 200), statistics per week / month / year / all with key
    figure tiles and four heat maps, grouped session list with device filter, workflow search and
    sorting; ☀-style reminder switch also in the "wait for tap" step editor.
16. ✅ (v0.26–v0.27, 2026-11-09, verified on the phone) Session comparison: choose sessions or whole
    groups, or everything shown; alignment (heater on / start / first workflow), current / target /
    pump on-off, colors colorful / one color / by day-week-month with fading by age, highlight,
    pinch zoom and pan.
17. ✅ (v0.28, 2026-11-09, verified on the phone) "Swipe the island away → disconnect" is not
    possible: HyperOS does not report it (no delete intent; logcat shows
    `HideDeletedFocusController: filter out extraReopen=close`). Instead the main button becomes
    "disconnect" while the heater is off, and a new notification id per connection brings the island
    back after reconnecting. (`param_v2.reopen = "reopen"` would re-show it on every update.)
18. ❌ (2026-11-09) Optional system timer (clock app): dropped by the user; the app's own reminders
    (sound, watch, heater off after X min) suffice. Android only allows it from the open app anyway.
19. ✅ (v0.29–v0.30.2, 2026-11-09, verified on the phone) Widget binding rework ("choose device"
    dialog, lock, status dot; control widget needs no setup when placed) and hose mode (hit
    timer/counter into the history, stairs, idle-off). Pump burst (default 3 s) under heater/pump and
    in the hose card. Automatic hit detection removed: a real hose session showed no temperature dip
    at all (whole degrees, the heater holds the temperature).
21. ✅ (v0.31, 2026-11-10, verified on the phone) Control page reworked: round temperature dial
    (ring = target, inner arc = current, tap in the middle = heater, ± in the gap, pulsing ring and
    a colored state pill while heating) and the pump controls as tabs 🎈 Balloon | 🌬 Hose (each
    mode only acts in its tab; the hose toggle in the settings is gone).
22. ✅ (v0.32, 2026-11-10, verified on the phone) Workflow "remote control": big bottom sheet while a
    workflow runs (step, countdown, progress, temperature, next steps, pause/continue/cancel); ⤢ in
    the banner opens it, optionally on every start.
20. ✅ (v0.33, 2026-11-10, verified on the phone) **Workflow editor as a step sequencer**: switch
    "☰ List | ▤ Lanes" (remembered). Lanes 💬 notices/waiting, 🌡 temperature, 💨 pump/balloon on
    the existing step model; unknown lengths (heat up, wait for tap) as dashed blocks, repeats as
    brackets. Tap selects a step (its card shows below), dragging a block's end changes its length,
    tapping the 🌡 lane above a pump or balloon block adds a target change there (balloon steps now
    have "during" targets too), the diamond can be dragged; pinch zoom, sideways pan. New targets
    take over the target in force before them.
    ✅ (v0.35–v0.36, 2026-11-10, verified on the phone) Usability round: time ruler (second ticks,
    5-s labels), long press + drag to reorder, undo/redo, bigger grips, automatic zoom on adding or
    removing steps (min. 2 dp/s, then it follows the end), lanes as the default view.
    ⬜ Further ideas: notices and heat mode during a pump, snapping.
10. ✅ (v0.14, 2026-11-06) **Rename devices** on the start screen (own name shown everywhere) and
    **debounced "temperature reached"** (one notification for the last target after a quiet time,
    default 3 s, adjustable 0–30 s).
9. ✅ (v0.7, variant "pump step with during actions") **Recording: actions while pumping must not fragment the workflow.** Today the converter splits a
   pump step at every other action: "heat to 180 → pump on → set 200 while pumping → pump off"
   becomes "heat 180 → pump 10 s → set 200 → pump 15 s". Ideas for a more elegant result:
   - Keep the pump phase as **one** step and attach the actions that happened during it, e.g.
     `Pump(seconds = 25, during = [SetTarget(200 @ 10 s)])`, executed by the runner in parallel
     (needs a new optional field, old JSON stays valid).
   - Or treat target changes during pumping as "prepare the next stage": move them right after the
     pump step (`pump 25 s → heat to 200`), which matches the balloon-stairs pattern; only real
     interruptions (pump off/on) split.
   - Show the recorded result compactly in the editor (pump step with a small "→ 200 °C" badge).
   Decide together which variant fits the workflow model best.
8. **App name:** find a fitting name (currently the working title "Vapo"); then update launcher
   label, README and repository description.
6. **UI check + accessibility at the very end of the implementation phase:** best practices, add
   dividers, buttons sized to width and centered, content descriptions, touch targets, contrast.
   ✅ (v0.34, 2026-11-10, verified on the phone) First pass: vector icons instead of emoji/glyphs
   (Material Symbols, Apache 2.0, with content descriptions on icon buttons), one-line device header,
   rows scroll to the card edge, settings grouped under headings, collapsible long hints, connected
   button groups (steppers, segmented single choices, action pairs).
   ✅ (v0.35, 2026-11-10, verified on the phone) Widget polish: Material Symbols in widgets and
   notification actions, picker previews with sample content, favorites as rows sharing the room
   (no half entries on the Microsoft Launcher), one view per launcher size, favorites on/off, spacing
   levels, colors by function, favorites per widget in the device sheet. Also: real tabs
   Balloon | Hose | Workflows, screen-on modes (off / connected / only while active), sequencer time
   ruler (second ticks, 5-s labels), equal-width segmented groups.
   ✅ (v0.37, 2026-11-10, verified on the phone) Accessibility pass: audit script over the
   accessibility tree (no unlabeled controls, no targets under 48 dp left), CheckboxRow,
   minimumInteractiveComponentSize on own buttons, TempDial as adjustable value (setProgress),
   sequencer summary for screen readers, contrast of the widget function colors ≥ 4.5:1.
   Plus a gag: optional steam animation (start screen, above the remote control).

29. ✅ (v0.43, 2026-11-21, verified on the phone) **Bong water interval**: maintenance tasks count
    heat time, days or sessions (`MaintenanceUnit`, old JSON field `everyHours` kept); Volcano
    suggestion "change the bong water" every 3 sessions; notification when the device connects (no
    background alarm, user decision).
28. ✅ (2026-12-23, inbox/vapo-app#127) **Before the final release:** switch the run log default (`HistorySettings.runLog`) and the usage
    statistics default (`AppSettings.usageLog`, v0.44) to OFF; both are on during the test phase so problems
    like lost target changes can be traced and the UI redesign can be measured. Saved values stay as
    they are (no migration).
27. ✅ (v0.42, 2026-11-21, verified on the phone) **Run log and target check**: every session keeps a
    timeline (workflow steps, targets sent with the real delay, device confirmations, manual actions,
    pauses, Bluetooth writes, errors; copy button, switch in history ⚙ → Storage). After sending a
    target, the runner checks beside the step that the device reports it (2.5 s, up to 3 writes,
    a manual change wins). Trigger: on 2026-11-19 a 205 °C change inside a balloon step never reached
    the device without any error.
26. ✅ (v0.41, 2026-11-10, verified on the phone) **Session notes**: rating and note per session, sort
    and filter by rating (also for comparisons), searchable notes.
25. ✅ (v0.39, 2026-11-10, verified on the phone) **Maintenance reminders** per device after heating
    hours from the history (card + one notification, "done" restarts the count).
24. ✅ (v0.38, 2026-11-10, verified on the phone) **Full backup** and restore in one file (settings,
    workflows, history with curves); widget bindings stay those of the phone.
23. ✅ (v0.40, 2026-11-10, verified on the phone) **Landscape orientation**: navigation rail, two panes
    (TwoPane) on the control page and in the editor, widget page side by side, device grid on the
    start screen, full-width sheets, smaller dial with scaled texts, fixed device header.

## 6. Open points / next session

1. ✅ **Volcano "buttons do nothing" / temperature issue**: the Volcano does not notify the client
   about its own writes; the app now reads the value back after every write (v0.3.1). Next: verify
   register 1 (heater/pump bits) while actually heating, via `adb logcat -s VapoBle` (debug build only).
2. Test write commands systematically on the device (Venty boost/superboost, Volcano pump)
3. Foreground service before relying on workflows
4. Evaluate a Windows BLE library (Blue Falcon vs. SimpleKtBLE)
