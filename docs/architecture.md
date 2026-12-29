# Architecture

How the code is organized: project structure, layers and localization.

## Project structure

```
vapo-app/
├── shared/                         Kotlin Multiplatform module: almost all of the code
│   └── src/
│       ├── commonMain/kotlin/sunny/app/sb/vapo/
│       │   ├── ble/Ble.kt                  Platform-neutral BLE interfaces
│       │   ├── ble/GattOperationQueue.kt   One GATT operation at a time, used by AndroidBle.kt
│       │   ├── ble/BleLog.kt               Debug log + LoggingBleConnection (decorator)
│       │   ├── protocol/
│       │   │   ├── Bytes.kt                Byte helpers (little endian, ASCII, UUID base)
│       │   │   ├── VolcanoProtocol.kt      UUIDs, bits, encoding Volcano Hybrid
│       │   │   ├── VentyProtocol.kt        Frame layout and parsers Venty
│       │   │   └── CharacteristicNames.kt  Readable names for the log
│       │   ├── device/
│       │   │   ├── Vaporizer.kt            Common device model + interface
│       │   │   ├── BleVaporizer.kt         Base class: connection session
│       │   │   ├── VolcanoDevice.kt        Volcano implementation (notifications)
│       │   │   ├── VentyDevice.kt          Venty implementation (polling)
│       │   │   ├── EffectiveTarget.kt      Target plus boost offsets, highest target below a limit
│       │   │   └── OwedOff.kt              Switch-offs kept until the device reports them
│       │   ├── sim/DemoDevices.kt          Simulated Volcano/Venty + DemoBlePlatform
│       │   ├── history/                Session model,
│       │   │                               SessionRepository (index kept for good + limited curves),
│       │   │                               StatsData (periods, heat index, list groups, sorting),
│       │   │                               Compare (alignment, fading, color modes),
│       │   │                               RunLog (run log events, bounded buffer), DeviceLog.kt +
│       │   │                               ConnectionLog.kt (what the device reports, writes, connection)
│       │   ├── workflow/
│       │   │   ├── Workflow.kt             Workflow + step types (serializable), execution plan, examples
│       │   │   ├── Timeline.kt             Lane layout of the steps for the sequencer view (pure, tested)
│       │   │   ├── Snap.kt                 Snapping of dragged times to the grid (pure, tested)
│       │   │   ├── WorkflowExchange.kt     Share/import format (file, clipboard, QR code)
│       │   │   ├── WorkflowRunner.kt       Execution incl. safety rules, RunFailure
│       │   │   ├── WorkflowRecorder.kt     Recording mode + RecordingConverter
│       │   │   ├── WorkflowRepository.kt   Save/load (workflows.json), favorites, locks, undo, run counter
│       │   │   └── WorkflowSorting.kt      Sort keys for the workflow list
│       │   ├── i18n/Strings.kt             Localization: Strings interface, En, De, language choice
│       │   ├── i18n/TempUnit.kt            °C/°F choice and conversion (internal unit stays °C)
│       │   ├── settings/                   AppSettings, ThemeSettings, palettes, repository,
│       │   │                               Balloons.kt (balloon profiles, linking workflow steps)
│       │   ├── storage/TextStore.kt        Platform-neutral file store + JSON configuration
│       │   ├── storage/StoredDocument.kt   One JSON file in memory, guarded against writing defaults
│       │   │                               over it; SaveQueue.kt (all writes, repeats failed ones),
│       │   │                               StorageProblems.kt + DamagedFiles.kt (what the user is told)
│       │   ├── storage/TextSource.kt       Reading large files piece by piece; OwnFile.kt + Tolerant.kt
│       │   │                               (files of a newer app version)
│       │   ├── app/                        VapoController (active device, connect, disconnect, commands)
│       │   │                               and its parts, see "Parts of the controller"; typed AppMessage,
│       │   │                               VoiceCommand.kt (understands and runs a spoken command),
│       │   │                               Safety.kt (safety limits: settings, SafetyWatch),
│       │   │                               SessionRecorder.kt (records the session: samples, idle/grace),
│       │   │                               Backup.kt + AutoBackup.kt (full and automatic backup),
│       │   │                               BackupWork.kt (create and restore, survives the UI),
│       │   │                               HistorySync.kt (sync phone/PC through the backup folder),
│       │   │                               OutsideStart.kt (device of a workflow started by widget or shortcut),
│       │   │                               DeviceMemory.kt (remembered devices, last connected, battery),
│       │   │                               AppNotices.kt (optional notifications, shared by phone and PC),
│       │   │                               Tutorial.kt (tour steps, targets, when an action is done)
│       │   ├── util/Format.kt              Number/time formatting
│       │   ├── util/Qr.kt                  QR code matrix (expect/actual, ZXing)
│       │   ├── util/SystemLog.kt           The only way to logcat / the console; no addresses in a release build (#143)
│       │   └── ui/                         Compose Multiplatform UI
│       │       ├── VapoApp.kt              Entry, navigation bar, snackbar, language/theme
│       │       ├── Localization.kt         LocalStrings / `strings`
│       │       ├── Tutorial.kt             Guided tour: start/end (Tutorial), TutorialHost (offer, resume, overlay)
│       │       ├── tour/TourOverlay.kt     Spotlight engine: Modifier.tourTarget, scrim + hole, blockers, card
│       │       ├── tour/TourGuard.kt       What the dimming covers is out of reach for screen readers and keyboard: TourContent,
│       │       │                           Modifier.behindTour (every control on a page the tour shows needs it)
│       │       ├── HomeScreen.kt           "Devices" page in the Device tab while no device is open
│       │       ├── DevicesList.kt          Devices list rows, device chip, devices sheet, signal bars
│       │       ├── WorkflowList.kt         Workflows tab: three views, search, sort, swipe/undo, detail
│       │       ├── WorkflowParts.kt        Temperature profile, stage chips, star, lock, ⋮ menu, ▶/■
│       │       ├── WorkflowTransfer.kt     Share/import menu entries, import dialog, QR dialog
│       │       ├── TempChart.kt            Temperature chart (Canvas, smoothing)
│       │       ├── UndoDeletion.kt         "Undo" message for each deleted session or workflow, last one first
│       │       ├── HistoryTab.kt           History tab: sections, pages on top, back and usage keys
│       │       ├── SessionList.kt          Sessions page: running session, filters, compare choice
│       │       ├── HistoryScreens.kt       History card, session detail, ⚙ sheet
│       │       ├── ProtocolScreen.kt       Protocol page: readable events of all sessions
│       │       ├── ChartLegend.kt          Names the series of a chart
│       │       ├── StatsScreen.kt          Statistics: periods, key figures, heat maps
│       │       ├── CompareScreen.kt        Session comparison (one time axis, colors, zoom)
│       │       ├── DeviceIcon.kt           Device badges (symbols drawn on Canvas, colors)
│       │       ├── ColorPicker.kt          Color wheel dialog (HSV + hex)
│       │       ├── BalloonScreens.kt       🎈 row on the control page, balloon sheet (measure, stop point)
│       │       ├── HoseScreens.kt          🌬 hose tab content and its settings sheet
│       │       ├── TempDial.kt             Round temperature dial (ring = target, middle = heater)
│       │       ├── RemoteSheet.kt          "Remote control" of a running workflow
│       │       ├── Reorder.kt              Long press + drag to reorder a LazyColumn or a Column (auto-scroll)
│       │       ├── WidgetSettingsScreen.kt Widget look with live preview
│       │       ├── ScanScreen.kt           Device search ("+ add device") + demo switch
│       │       ├── DeviceScreen.kt         Control, workflow quick start, record button, device sheet
│       │       ├── SettingsScreens.kt      ⚙ settings page with search, sub pages, quick temperature chips
│       │       ├── SafetyScreens.kt        ⚙ → Safety: target limit per device, heat watch
│       │       │                           (device settings, keep-alive, info)
│       │       ├── WorkflowScreens.kt      Run/record banners, editor
│       │       ├── StepList.kt             Step rows of the editor: choose, move, settings below
│       │       ├── SequencerView.kt        Editor "lanes" mode: blocks on lanes, drag/zoom, temperature bar
│       │       ├── DesignScreen.kt         Theme settings
│       │       ├── LogScreen.kt            Raw Bluetooth data (from the protocol)
│       │       ├── Accessibility.kt        What screen readers say: sliderText, foldable, PictureChoice (#146)
│       │       ├── Components.kt           Shared helpers (SwitchRow, icon helpers, edge scrolling,
│       │       │                           collapsible hints, LiveState = wanted vs. reported value)
│       │       ├── ButtonGroups.kt         Design system: StepperGroup, ChoiceGroup, group shapes
│       │       ├── StateToggle.kt, DialToggles.kt, StatusSentence.kt, StartSplitButton.kt, TempBar.kt
│       │       ├── Containers.kt, ChipRows.kt, EmptyState.kt, TopBar.kt, EditorToolbar.kt
│       │       ├── Glow.kt                 Soft light of a running heater (dial and bar)
│       │       ├── AppScaffold.kt          Main navigation (bar, rail or none)
│       │       ├── ComponentGallery.kt     Preview of all building blocks (debug builds only)
│       │       ├── Steam.kt                Optional steam animation (Modifier.steam; white with a shadow in light mode)
│       │       ├── VapoIcons.kt            The app's vector icons (Material Symbols path data + balloon)
│       │       ├── RepeatButton.kt         −/+ button that repeats while held, accelerating
│       │       ├── Theme.kt                VapoTheme (colors, motion, tokens)
│       │       └── theme/                  ColorMath (HSL, tones), SchemeBuilder, StatusColors,
│       │                                   VapoTypography, VapoShapes, Spacing, ReducedMotion
│       ├── androidMain/…                   AndroidBle.kt (BluetoothGatt), FileTextStore, system language
│       ├── desktopMain/…                   FileTextStore, system language (used by desktopApp)
│       ├── commonTest/…                    tests (see below)
│       └── desktopTest/…                   QR code round trip (ZXing on the JVM)
├── androidApp/                     Thin Android shell
│   └── src/main/
│       ├── AndroidManifest.xml             Permissions, activity
│       └── kotlin/sunny/app/sb/vapo/
│           ├── VapoApplication.kt          Controller, BLE (+ demo), repositories (app lifetime)
│           ├── AppLog.kt                   SystemLog on logcat, detailed only in debug builds
│           ├── MainActivity.kt             Permissions (BT, notifications), Bluetooth on, Material You,
│           │                               keep screen on, starts the service, speech input, shortcuts
│           ├── Receivers.kt                whenReady (broadcasts wait for the stored data), logFailure
│           ├── LauncherShortcuts.kt        App icon shortcuts (connect, start workflow, voice)
│           ├── AndroidWorkflowTransfer.kt  Share sheet (FileProvider), save/open (SAF), QR scanner,
│           │                               incoming files and texts
│           ├── backup/AutoBackupRunner.kt  Automatic backup: triggers, folder access (DocumentsContract)
│           ├── tile/HeaterTileService.kt   Quick settings tile (heater on/off, badge icon)
│           ├── widget/
│           │   ├── VapoWidgets.kt          Control + favorites widget (RemoteViews per size, shared-room
│           │   │                           favorite rows), colors by function, spacing, binding
│           │   ├── WidgetViews.kt          Building blocks of the widget layouts (buttons, fitted texts)
│           │   ├── WidgetCheck.kt          Alarm that draws the widgets again after the process ended
│           │   ├── WidgetDeviceActivity.kt "Choose device" dialog of the control widget
│           │   └── WidgetConfigActivity.kt Device choice when placing a widget, pin callback
│           └── service/
│               ├── VapoService.kt          Foreground service while connected, follows the state
│               ├── ControlNotification.kt  Control, "ready" and event notifications, button receiver
│               │                           (also used by the widgets)
│               ├── BadgeBitmaps.kt         Device badge symbol as a bitmap (tile, status icon, island)
│               └── HyperOsFocus.kt         HyperOS focus extras (island), from smart-sunrise-v2
├── desktopApp/                     Thin Windows shell (Compose Desktop, inbox/vapo-app#31)
│   ├── icon.ico                            Installer and start menu icon
│   └── src/jvmMain/kotlin/sunny/app/sb/vapo/desktop/
│       ├── AppDispatcher.kt                Thread of the app's own work: Swing's, without it at logoff, #137
│       ├── AppCloser.kt                    Closing the window step by step with time limits; CloseDialogs.kt its dialogs, #137
│       ├── DesktopAlerts.kt                Notifications as toasts (tray icon, #116, #148) + reminder tone (javax.sound)
│       ├── DesktopApp.kt                   Controller, demo + real devices (BLE helper, #114), repositories
│       ├── DesktopAutoBackup.kt            Automatic backup into a folder on the PC (FileKit folder dialog), #116
│       ├── DesktopWorkflowTransfer.kt      Import/export of workflows and backups, native file dialogs (FileKit, #115)
│       ├── DesktopLog.kt                   SystemLog on the console, HelperLog (lines of the helper into the app's log)
│       ├── InstanceLock.kt                 One app per data folder: file lock %APPDATA%\Vapo\data.lock, #137
│       ├── KeepAwake.kt                    No sleep of the PC while something runs on time, #137
│       ├── Main.kt                         Window, Escape = back, data folder %APPDATA%\Vapo\data
│       ├── WindowMemory.kt                 Window size and position across starts
│       ├── windows/                        Calls into Windows (JNA): smallest window size, sleep, window to the front;
│       │                                   only touched after a check of isWindows
│       └── ble/                            Speaks to VapoBleHelper.exe (.NET, WinRT Bluetooth, ble-helper/) and
│                                           restarts it when it ends (BleHelperSupervisor)
├── baselineprofile/                Baseline profile generator + startup macrobenchmark (emulator only,
│                                   see development.md)
├── docs/protocol.md                Protocol documentation incl. captures and open points
├── docs/concepts.md                Operating concepts, app structure, QoL ideas, theming plan
├── docs/design-system.md           Tokens, status colors, building blocks, glossary
├── tools/ble_dump.py               BLE explorer for the PC (Python/bleak)
└── gradle/libs.versions.toml       Central version management
```

- **Namespace / Kotlin package:** `sunny.app.sb.vapo` (stays as is)
- **Application ID:** `io.github.sununtouch.vapocontrol` (since 0.62.0, see CHANGELOG; differs from the namespace on
  purpose, see inbox/vapo-app#22); debug builds end in `.debug` and stand beside the release (docs/development.md)
- **minSdk 31** (Android 12), **targetSdk / compileSdk 37**

## Architecture

```
┌──────────────────────────── shared / commonMain ────────────────────────────┐
│                                                                             │
│   ui/  (Compose Multiplatform, texts via i18n/Strings)                      │
│     VapoApp ─► Device · Workflows · History                                 │
│          │  observes StateFlows, calls controller methods                   │
│          ▼                                                                  │
│   app/VapoController   scan · connect · command { … } · AppMessage          │
│          │      ├─► workflow/WorkflowRunner   ──► (Vaporizer)               │
│          │      └─► workflow/WorkflowRecorder ◄── (Vaporizer.state)         │
│          │                                                                  │
│   settings/ · workflow/Repository ──► storage/TextStore (JSON files)        │
│          │                                                                  │
│          ▼                                                                  │
│   device/Vaporizer (interface)                                              │
│     ├── VolcanoDevice ──► protocol/VolcanoProtocol                          │
│     └── VentyDevice   ──► protocol/VentyProtocol                            │
│          │                                                                  │
│          ▼                                                                  │
│   ble/BlePlatform · BleScanner · BleConnection  (interfaces)                │
│       ├─ LoggingBleConnection (decorator → BleLog)                          │
│       └─ sim/DemoBlePlatform (real platform + simulated devices)            │
└──────────┬──────────────────────────────────────────────┬───────────────────┘
           │                                              │
   androidMain: AndroidBlePlatform              desktopApp: WindowsBlePlatform
   (android.bluetooth.BluetoothGatt)            WinRT through VapoBleHelper.exe
```

**Principles**

1. **Protocol ≠ transport.** `protocol/` knows no Bluetooth, only bytes. That makes it fully
   unit-testable and platform independent.
2. **One interface for all devices.** The UI only talks to `Vaporizer`. Differences such as pump or
   boost are expressed via `capabilities`, not via type checks.
3. **State flows in one direction only.** Commands go to the device; the new state comes *back from the
   device* (notification or poll) and lands in the `StateFlow`. The UI therefore always shows the real
   device state, even if something is changed on the device itself. The recording mode builds on this.
4. **The core produces no sentences.** Controller, runner and devices report typed values
   (`AppMessage`, `RunFailure`, `InfoKey`/`InfoValue`); only the UI turns them into text.
5. **Platform code stays thin.** Per platform there is only the BLE binding and an entry point.
   For Windows, `desktopApp` has the second `BlePlatform`.

**Package borders** (inbox/vapo-app#175). What the packages of `shared` may name of each other. `PackageBordersTest` checks
the sources of all platforms and this table, so a new package or direction needs an entry in both.

| Package | May use | Why |
|---|---|---|
| `util` | - | Helpers without knowledge of the app |
| `protocol` | - | Only bytes, see principle 1 |
| `storage` | - | Files and tolerant reading; the types to store are handed in |
| `ble` | `protocol` | The debug log names the characteristics; the connections themselves carry only bytes |
| `device` | `ble`, `protocol`, `storage`, `util` | `storage` only for reading enums of a newer version |
| `sim` | `ble`, `device`, `protocol`, `settings` | Simulated devices, and which of them the pickers show |
| `workflow` | `ble`, `device`, `history`, `i18n`, `settings`, `storage`, `util` | The runner writes the run log; the examples have names in two languages; balloon profiles are settings |
| `history` | `ble`, `device`, `i18n`, `protocol`, `storage`, `util`, `workflow` | Sessions hold the workflow steps that ran; `i18n` for calendar and °C/°F |
| `settings` | `device`, `history`, `i18n`, `storage`, `workflow`, `app.AutoBackupSettings`, `app.HoseSettings`, `app.SafetySerializer`, `app.SafetySettings`, `app.TutorialSettings` | One file holds the settings of all parts, so it names these classes of `app`, and nothing else of it |
| `usage` | `history`, `settings`, `storage`, `util` | Statistics of the own use |
| `i18n` | `app`, `ble`, `device`, `history`, `settings`, `storage`, `util`, `workflow` | Turns the typed values of all parts into text, see principle 4 |
| `app` | `ble`, `device`, `history`, `i18n`, `protocol`, `settings`, `sim`, `storage`, `usage`, `util`, `workflow` | Brings the parts together; never `ui` |
| `ui` | `app`, `ble`, `device`, `history`, `i18n`, `protocol`, `settings`, `sim`, `storage`, `usage`, `util`, `workflow` | Nothing in `shared` uses it |

The border that matters most: `protocol`, `ble`, `device`, `workflow`, `storage` and `history` know neither `app` nor `ui`.
What needs the controller, such as `SessionRecorder`, belongs into `app`. `workflow`, `history`, `settings` and `i18n` use
each other in circles; that is how the code is, not a goal.

**Parts of the controller** (`app/`, inbox/vapo-app#83). `VapoController` is what the UI, the widgets and the notification
talk to. It holds the active device, connecting and leaving it, the commands to it (heater, pump, target) and the
message; `disconnect()` and `shutdown()` stay there because their order goes across all parts. What has a state and
rules of its own is a class:

| Part | Responsibility |
|---|---|
| `DeviceSearch` | One scan at a time and the list of found devices |
| `ConnectionLoop` | Keeps the active device connected: attempts, pauses, waiting for Bluetooth, short scan before an attempt |
| `AfterConnecting` | The one action that waits for its connection ("connect and heat", "connect and start") |
| `KeepAlive` | Pushes the automatic shutdown of the device back |
| `TimedPump`, `HeaterOffLater` | The timers: balloon limit, pump burst, measurement; "heater off in N minutes" |
| `RecordingMode` | When a recording may start, and its end with the heater |
| `TourDevice` | The demo device of the guided tour takes the place of the user's device and gives it back |
| `ImportInbox` | What was opened or shared, until the user has answered |
| `HoseMode`, `SafetyWatch` | Rules on top of the commands; the only two that get the whole controller |

The parts get only what they need: the active device as a flow, `report` for messages, single functions. The UI calls most of
them through extension functions of the controller, which stand in the file of the part (`startRecording()`,
`offerImport()`, `connectTutorialDevice()`). Actions without a state are extension functions as well: `ButtonActions.kt`
(toggles, −/+) and `runVoice()`. The run log of the device is written by `RunLog.followDevice()` and `addBleEntry()`.
`ControllerOrderTest` compares what the parts do together, step by step; it shows when a change swaps two of them.

**Connection life cycle** (`BleVaporizer`)

```
connect()
  ├─ BleConnection.connect()          connect + service discovery (up to 3 attempts)
  ├─ start session job
  │    ├─ notification collector      → onNotification() → StateFlow
  │    └─ disconnect watcher          ends the session when the connection drops
  └─ onConnected()                    device-specific: read values, enable notify, polling
disconnect() / connection lost
  └─ session job is cancelled         stops polling and collector automatically
```

**Switch-offs** (`device/OwedOff.kt`, inbox/vapo-app#134): no code writes "pump off" or "heater off" directly.
`OwedOff.switchOff()` notes it per device address and sends it; `follow()` (started by the controller) repeats it until
the device reports off, also after a reconnect. Code that switches something **on** calls `takeOver()` right away (null
without a connection: the switch-off stays owed) and writes through the result's `send()`, which waits for an "off"
that is still on its way; the Venty would otherwise skip an "on" its old state seems to show already. The latest wish per part wins (numbered),
and an "on" that could not be written gives the switch-off back. `WorkflowRunner.onTakenOver` ends the timers from before a
run once a step switches that part on. "Reports
off" means a change from on to off after the write, or an answer to `Vaporizer.refreshSwitches()`; the plain `state` may
still be the old one. `TimedPump` and `HeaterOffLater` hold the timers of the controller. Before the app ends,
`VapoController.shutdown()` stops the workflow, settles the open switch-offs and disconnects (at most 6 s); call it
before the scope is cancelled or Bluetooth is closed. It also switches off what `disconnect()` leaves on: a pump without a
time limit and the heater under a running workflow.

**Safety switch-off and workflow** (inbox/vapo-app#136): `SafetyWatch` first notes "heater off" in `OwedOff`, then ends the
run with `WorkflowRunner.end(reason)`, so an "on" of a step that is just being sent is the older wish and is not
written. "Connect and heat / start" waits bound to its `Vaporizer` object; every `connect()` after a `disconnect()` makes a new one.

**Closing the desktop app** (`AppCloser`, inbox/vapo-app#137): `shutdown()` while the BLE helper still works → running
session, repositories → automatic backup → end the helper → end the process. Every part has a time limit and is left
behind when it hangs; a watchdog ends the process after 20 s. A shutdown hook does the first two parts (4.5 s, saving after 3 s at the latest) when Windows logs
off or the process gets a TERM signal. AWT's Windows thread waits for the end of the program
then, so the event thread soon blocks in Compose; `AppDispatcher` therefore moves the app's own work to another thread first.

**Recording mode** (`WorkflowRecorder`): observes `Vaporizer.state`, turns every change into a
time-stamped event (target, heat mode, pump, reached) and `RecordingConverter.toSteps()` converts them
into steps. Rules: pauses ≥ 3 s become waits; heater on becomes "set target" with the temperature of
that moment; a "reached" right after a temperature step becomes "wait until reached" (the heat-up time
itself is not stored, because it depends on the start temperature); temperature taps within 2.5 s are
merged; pump on…off becomes a pump step with the measured duration.

**Storage:** workflows (`workflows.json`) and settings (`settings.json`) are human-readable JSON in the
app directory (`files/data`). Unknown fields are ignored, missing ones get default values, broken files
lead to defaults instead of a crash (the broken file is kept, `DamagedFiles`).

**Files of a newer app version** (inbox/vapo-app#140). A file is read strictly first (`VapoJson`). Only when that fails
it is read again with `TolerantJson`, which leaves out what this version does not know, and the user is told: the
restore dialog for a backup, a message at the next start for the app's own files (after a downgrade, a copy of the
original stays as `*.damaged`). `readOwn` does it for backups and shared workflows and tells "newer version",
"newer or damaged" and "something else" apart.

| Unknown to this version | What happens |
|---|---|
| Field | Ignored without a message, except in the safety limits and in workflow steps |
| Setting (enum value, wrong type) | Takes its default |
| Safety limit (unknown, missing or unreadable field) | The known limits stay, and the user is asked to check the limits. A backup or sync never changes them. |
| Step of a workflow (type, value, or a new field in use) | Stays in the workflow unchanged (`WorkflowStep.Unknown`) and is shown as unknown; the workflow does not start (`WorkflowRunner`), because the step could be the one that switches the heater or the pump off |
| Device type | Counts as an unknown device; for a workflow that means it fits none |
| Lock of a workflow | Counts as fully locked |
| Event in a run log, key figure of the history page | Left out |
| Anything else in a session, workflow, device or balloon | That one entry is left out |

So a later version may add fields, enum values and step types without raising `Backup.VERSION` or
`WorkflowExchange.VERSION`. A new field of a step should be null, false, 0 or empty while it is not used, otherwise
older apps refuse every workflow. A changed meaning or type of a field needs a higher version, which older apps refuse
as a whole. New safety limits belong into `SafetySettings`, next to the existing ones, so older apps notice them.

**Large backups.** Backups are read from the stream piece by piece (`TextSource`, `StreamSource`), never as one text,
and off the UI thread. There is no fixed size limit; a file is refused with its own message when twice its size is more
than the memory left. Measured on the PC with 256 MB of memory, about what a phone gives an app: a backup of 51 MB (340
sessions of an hour with run log) takes 0.8 s and leaves 61 MB in memory. The former way (whole text, then a JSON tree)
ran out of memory with it even at 512 MB. **Writing** is the same the other way round (`JsonText`, `writeTo`, inbox/vapo-app#151): the
file, `restore.json` and the hash of the content are made in pieces of 64 KB. With the same 256 MB the whole text in memory ran out at
58 MB (300 sessions) and ended the app; now 97 MB (500 sessions) are written, in half the time. What limits a backup now
is the history itself: `Backup.create` still holds all curves at once. When the memory is not enough all the same, that is a failed
backup with a message of its own (`withLargeText`, `outOfMemory`), never a crash.

A text that is made while it is written can fail halfway, so a file is never written in place of a good one: the data folder and the
PC's backup folder get a temporary file and a rename (`writeByRename`). A document of another app (backup folder on the phone,
"save as") cannot be replaced that way. There the text is first written completely into the cache of the app (`withPreparedFile`),
and only then the document is emptied and the bytes are copied. If the app ends during the copying, the next run finds the
file cut off and writes it again.

Every repository holds its file in a `StoredDocument` (inbox/vapo-app#138). A broadcast can start the app and
change something before the files are read, so the guard is there and not in the callers: a change made before
`load()` is visible at once, repeated on the loaded value and only then saved. For that a change must be a pure
function of the value it is given. A file that exists but cannot be read is not written in that run at all, and no
automatic backup or sync runs then (`StorageProblems.complete`). All writes go through `SaveQueue`: failures are
caught and repeated, the user is told once, the newest content of a file wins.

**Power failure** (inbox/vapo-app#142). `FileTextStore` writes a temporary file, forces it to the disk (`fd.sync()`) and
only then renames it. Without the force the rename can reach the disk before the content, and a complete name with
nothing in it is left. It costs about 5 ms per save on a PC with an SSD (curve and index of a running session, once a
minute; not measured on a phone), off the UI thread. If `sessions.json` is missing, empty or damaged all the same,
`SessionRepository.rebuiltIndex` makes it anew from the curve files, and a dialog says so. **What comes back:** every
session with a curve, with all its figures. **What does not:** notes, stars, sessions whose curve was already
deleted, and deletion markers. A curve file that cannot be read at that moment is noted in the index (`unread`) and tried again
at every start. Merging a backup or the sync brings the first three; `mergeIn` therefore also
takes note and stars for a session that has none and was never annotated here. A deletion that the other device had not
yet seen can be undone by the sync. A deleted session does not come back from its own curve file: a normal start removes the curve files of
sessions that the index knows as deleted or as having no curve (`removeLeftoverCurves`); files the index knows nothing about
stay. The next automatic backup would replace the good file by one of the rebuilt history, and after some days the last good one
would be gone. So `BackupContents.holdsMoreThan` compares not only the ids of the sessions but also what a rebuilt history cannot
have (note, stars, a later end), and the good file is kept as `vapo-kept-backup-<date>.json` (PC: `vapo-desktop-kept-backup-`),
which the dialog names. It cannot be told by `changedAt`: that is 0 for all notes from before the sync (inbox/vapo-app#128).

**Creating and restoring a full backup** (`BackupWork`, inbox/vapo-app#139) runs in the app's scope; the UI
(`BackupDialogs.kt`) only shows its state. A restore writes the whole backup into `restore.json` first and only then
touches settings, workflows, history and usage statistics. From that point it is carried to the end, if necessary by
`resume()` at the next start, before anything else reads the data. `restore-progress.json` lists the parts that are
on the disk: these are not restored twice. In the others, sessions, workflows and balloons made since the restore began
stay (told by comparing with the state before, not by the clock). While a file cannot be read, the restore waits for the
next start; after three interrupted starts it is given up, and `restore-gave-up.json` keeps the message until it is seen. Within the
history the order is new curves, index, deletions. While `restoring` is true neither automatic backup nor sync runs.
A new setting is carried over by itself; `BackupRoundTripTest` fails for every new stored field until it is in the test data
`FullData`, and what must stay with the device is listed there.

**When the automatic backup runs:** at the start, when the app goes to the background, and when the stored sessions change.
The running session is no change (`SessionRecorder.finished`): it is saved locally every minute, but a backup holds
the whole history and would be written and uploaded just as often (inbox/vapo-app#142). It counts when it has ended: the
device was disconnected or out of reach for two minutes. A backup made for another reason in between contains it so far, and its hash leaves it out
(`AutoBackup.contentHash`), so the end is noticed. If the app is ended during a session, the next start has no running
session: what was saved counts as a change and is backed up.

**The automatic backup never destroys the only copy.** Before it writes, `AutoBackup.run` compares the newest own
file with the data here (`BackupContents.holdsMoreThan`, deletion markers count as "here"). There is one copy a day and
`MAX_KEPT` in all, because two phones in one folder would find a loss at every run. Pitfall for the copies: the
home server takes the newest `vapo-backup-*.json`, so another file must not start with that.

**History sync between phone and PC** (`HistorySync` + `Backup.syncInto`, inbox/vapo-app#123, inbox/vapo-app#128;
off by default, `AutoBackupSettings.sync`). Both apps write their automatic backup into the
same folder and read the newest readable file of the other side (`AutoBackup.newestOther`: empty, cut-off and
too new files are skipped for the next older one, and the page says so when it was the newest, `SkippedFile`). The phone keeps `vapo-backup-<date>.json` (the home server
looks for that pattern), the PC writes `vapo-desktop-backup-<date>.json` (`BackupSource`); each side writes and
rotates only its own files. Unlike "Merge" (`Backup.mergeInto`, which only adds and deliberately brings back
deleted entries), the sync also overwrites and deletes:

| What | Rule |
|---|---|
| Change times | `SessionSummary.changedAt` (note, stars; set by `annotate`) and `Workflow.changedAt` (`save`, `setFavorite`, `setLock`, `duplicate`). Not changed by starts (`recordRun`), the own order (`swap`) or balloon updates (`syncBalloon`). 0 = older data. |
| Clocks | They differ, so no rule may rest on comparing them (inbox/vapo-app#141). `ChangeTimes` makes each time later than those of everything the change replaces and different on both devices (phone even, PC odd milliseconds), so it names a version. Each version lists the ones it was made from (`replaced`, at most 30). |
| Deletion markers | `Tombstone` (id, time, the versions the user knew, end of the session) per list: sessions (`sessions.json`), workflows (`workflows.json`), balloons (`AppSettings.deletedBalloons`), all in the backup. Only an explicit delete sets one: not `replaceAll`, the `MAX_SUMMARIES` trim, a damaged file, the tour clean-up or a connection without heating that the recorder drops. They never expire, at most 5 000 per list (oldest out). |
| Coming back | Undo, saving the same id again, restoring and merging remove the marker and set the change time to later than that of the marker, so the other side's older marker does not delete it again. |
| Conflict | The larger time wins; a version made from the other one always has it. If the loser is not in `replaced` of the winner, both devices changed it: of a workflow the loser stays as a copy, made by the device that holds it (`broughtTogether` in `WorkflowSync.kt`). A lock that lost is noted in `replaced`, so that a later deletion marker knows it. Each part has its own time, because a change of one only carries the others along: content, ⭐ and lock of a workflow (`contentAt`, `favoriteAt`, `lockAt`), note and rating of a session (`noteAt`, `ratingAt`); null = the same as `changedAt`. For ⭐, lock and rating the larger time counts alone. A note gets the missing lines of the other one, on both devices with the same result (`SessionSync.kt`). On a tie (also both 0) this device's version stays, empty notes and stars are filled. |
| Older app on the other side | It drops `replaced`. Then only the time can decide; where this device changed something itself, a copy is kept rather than guessing, and a losing version of such an app is copied here. The id of a copy follows from the version, so it is made only once. |
| Editor open | `WorkflowRepository.saveEdit`: if the content was replaced or the workflow locked since the editor opened, the edits become a copy. `SessionRepository.saveNote`: a note that arrived since the dialog opened adds its new lines to the typed one. The sync does not delete a session whose note is being typed (`noteBegun`); a note saved then brings it back on the other device. |
| Undo of a deletion | `SessionRepository.restore`: later than the deletion, but note and rating keep their times. If the session is back already, the deleted version is brought together with it like that of another device. `WorkflowRepository.restore` does the same: when neither version was made from the other, one stays as a copy "… (copy)". |
| Deleting | A marker of either side deletes only when it is newer than the last change of every version, for sessions also newer than `endedAt`, and when the user knew each version when deleting (of a workflow content and lock, not ⭐). The running session, one whose note is being typed and workflows locked here are never deleted. Markers are taken over also for entries unknown here. |
| Sessions | The version that ends later wins its figures (completes a half session), the longer curve wins. `SessionSummary.curveUntil` marks a curve that is shorter than its session: it stays also when the longer version came without a curve, and the session page and the comparison say how far it goes (the figures are those of the whole session). Merging a backup does the same; `SessionRepository.export` waits for curves on their way to the disk before a backup reads them. |
| Demo devices, tour | Sessions with demo devices and the practice items of an unfinished tour are left out by the reader (`Backup.syncInto`), the backup itself holds them. |
| Workflows | `runCount` = the larger, `lastRunAt` = the later value; neither counts as a change. The own order stays per device, new ones come at the end; balloon steps are linked again (`relinkBalloons`). |
| Balloons | Settings of each device: missing ones are added (workflows point to them), deletions do not travel, a balloon deleted here does not come back. |
| Settings, safety limits | Stay per device. |
| Balloon steps | Take the fill time measured on this device (`linkedTo`), not the other one's: a longer time would overfill a smaller balloon. |
| Times taken over | Kept as they are, never set to now, so two devices settle instead of outbidding each other. |

**First sync after switching on.** Workflows stored before inbox/vapo-app#128 have the change time 0 and the examples
share their ids (`default-…`) on both devices, so the rules above alone could delete or overwrite an edited one:

- A deletion marker only counts when it was set after **both** devices switched the sync on. The markers in the first
  backup read after that (`Backup.syncSince` there, 0 = off) are the old ones; those of entries that exist here are noted
  (`HistorySyncSettings.oldMarkers`) and never count, because they stay in every later backup of the other device. Their times
  would not tell, the clocks differ.
- A workflow whose content (`Workflow.hasContentOf`) differs: the newer version wins, at equal times the phone's
  (`WorkflowConflicts.otherWinsTies`), and the one replaced always stays as a copy "… (phone)" / "… (PC)", unless it is an
  untouched example.
- Switching off and on, or choosing another folder, starts anew (new `since`, new first sync).

**When it runs** (`AutoBackupRunner`, `DesktopAutoBackup`, inside the mutex of the automatic backup): on start, when
the app comes to the front (`onStart`, window focus), when it is switched on and for "Sync now". Read first, then
write the own backup, so that already holds the result. The same file (name, size, time) is not read twice.
Nothing runs during the guided tour, also not after it was cut off and before the user has continued or ended it. A file dated
later than tomorrow (wrong clock) counts after all others and is never cleaned up (`AutoBackup.newestFirst`). It may as well be the own clock that is behind, and no file can
tell. So as long as one of either device is in the folder, the sync card says that a clock is wrong (`SkipReason.WrongClock`), a message once. **Pitfall:** the Nextcloud app answers a folder listing from its cache and loads
it in the background when it is older than a minute (`DocumentsContract.EXTRA_LOADING`); `SafBackupFolder.refresh`
keeps the cursor open and waits for its notification (at most 10 s), otherwise a new PC file would only be seen on
the next look. Opening a file is safe, the Nextcloud app compares the ETag first.

`Backup.VERSION` stays 1: the new fields have defaults and `VapoJson` ignores unknown ones, so old backups
read on new apps and the other way round.

**Theme:** `buildColorScheme()` builds a complete Material 3 scheme from three seed colors. Tones are
determined via *perceived* lightness (CIE L-star), so any color stays readable. A test checks the WCAG
contrasts for all palettes and modes. On top of it come the tokens of the
[design system](design-system.md): status colors, type, corners and spacing.

**Android BLE** (`AndroidBle.kt`): Android tolerates only one GATT operation at a time and refuses every other one until
the callback of the running one arrives. All read/write/notify operations therefore go through the queue of
their connection (`GattOperationQueue`, common code, so it is tested without a phone). A started operation keeps
the line until it is answered, also when its caller was cancelled (a switch-off after "stop" then goes out right
behind it); one still waiting is dropped with its caller. Answers are matched to their operation, and every
connection attempt has its own callback, GATT client and queue, so nothing late crosses over. Without an answer
within 5 s, or when Android refuses an operation although none is running, the connection is given up and the
controller connects again: Android would stay blocked for up to 30 s, also for switch-offs, and a late answer
could not be told from the next one on the same characteristic.
The callback signatures changed in API 33 are implemented in both variants.

## Localization

- All user-visible texts live in [`i18n/Strings.kt`](../shared/src/commonMain/kotlin/sunny/app/sb/vapo/i18n/Strings.kt):
  an interface `Strings` with the implementations `En` and `De`. A missing translation is a **compile
  error**.
- Composables get the active strings via `strings` (a `CompositionLocal` provided by `VapoApp`).
- Language: *System* (device language, fallback English), *Deutsch* or *English*, switchable on the
  Design page without a restart.
- Numbers use the language's decimal separator (185.0 °C / 185,0 °C); number and unit are joined with
  a narrow no-break space. The wording follows the [glossary](design-system.md#glossary).
- Not translated on purpose: the BLE debug log (technical, English), brand/model names, and texts the
  user typed (workflow names, notices). Example workflows are created in the language active on the
  first start.
- Adding a language: implement `Strings`, add an `AppLanguage` entry, extend `stringsFor()`.

Code, comments and documentation are in English.
