# Features

What Vapo Control can do, in detail. The short overview is in the [README](../README.md); the
step-by-step user manual is in [manual/en](manual/en/README.md) (German: [manual/de](manual/de/README.md)).

## Features

**Current state (v0.55.3)**

The bottom navigation bar has **Device · Workflows · History**. App settings open with **⚙** (devices
list, scan and control page) as a page of their own; **device settings** (stored in the device) open
with the **slider icon** on the control page and next to each device in the devices list.

**Look:** vector icons throughout (Material Symbols, the same on every phone; no emoji as buttons). Clock times follow
the phone's 12/24 h setting, in both languages alike (inbox/vapo-app#50).
Buttons that belong together form connected groups over the full width: number steppers
(−big − value + +big), single choices as segmented buttons (language, unit, views, target device,
heat mode, quick temperatures, period …) and action pairs (hit + pump burst, pause + cancel).
Settings are grouped under headings; long explanations fold away behind "ⓘ How it works";
horizontally scrolling rows run to the card's edge. Sub pages have a top bar with a back arrow.
**Device states have their own colors** (heating orange, ready green, pump cyan, warnings amber),
the same in every palette and never used to mark a selection; a number and its unit never break
apart. Tokens, building blocks and wording are described in the
[design system](design-system.md). Optional **steam animation** (⚙ → Appearance, off
by default): steam rises on the start screen and above the remote control sheet. A **steam strength**
slider (50–200 %, with a live preview) sets how clearly it shows.

**Session notes:** every session in the history gets a 1–5 star rating and a note (e.g. strain, effect,
taste); the list shows both, the search finds note words, and the list can be sorted by rating and
narrowed to "3 ★ and up" / "4 ★ and up" / "5 ★" (which also narrows the choice for a comparison).
Kept in the history index, so they are in a backup too.

**Usage statistics** (⚙ → More → Usage statistics → "Count app usage", off by default; installations from the
test phase keep it on): counts which screens are opened and for how long (only while the app is visible), quick
exits (left again within 2 s), which way an action was done (`target.dial` / `target.stepper` /
`target.quick` / `target.notification` / `target.widget`, workflow start/stop/pause per place, editor
save/cancel, backup, import, system back gesture, tile, launcher shortcuts, hits `hose.hit`, pump bursts
per place `pump.burst.balloon` / `pump.burst.hose`, card switches `control.tab.*`, recording starts per place) and which settings were
changed (found automatically by comparing the settings tree, so new settings need no extra code; lists and
per-device maps only count as "changed"). Only counters with stable logical keys and the day the counting began: no times of day, no
device addresses, no workflow names. The page "Usage statistics" sorts each list by count, time or name
(tap again to flip), copies everything as JSON and resets the counts (e.g. right after a redesign, for a
before/after comparison). Stored in `usage.json`; part of the full backup (also after switching it off, until
it is reset), taken over only by "Replace". Code: `usage/UsageTracker.kt`,
`ui/UsageScreen.kt`.

**Run log** (history ⚙ → Storage → "Record a run log", off by default; installations from the test phase keep it on): every session keeps a
timeline of what happened, shown folded in the session detail (and in the live session) with a copy
button; problem lines are shown in the error color. It records workflow start/finish/cancel/failure,
each step (also steps without a chart marker, e.g. "heat to 200 °C"), every target sent with the
planned second and the real delay inside the step, pause/resume/"tap to continue", late countdown
wake-ups (gaps > 2.5 s), manual actions (target, ±, pump, burst, heater, presets, hose stairs), device
changes (target, heater, pump), connects/disconnects, Bluetooth writes (Volcano target decoded, e.g.
"= 205.0 °C"; Venty polls skipped) and errors. At most 3000 entries per session.

**Target check:** after a workflow sends a target temperature, the app checks beside the running step
(the pump is not lengthened) whether the device reports it: the Volcano within 0.3 s (the app reads the
target back right after the write), the Venty within 2.5 s (it is polled about once a second). If not, it
sends it again (up to 3 writes in total) and logs "confirmed", "sent again" or "gave up". Two seconds after
the confirmation it reads the target once more; if the device dropped it again, it is written again
("checked again"). If a third value shows up in the meantime (you changed it by hand), the manual value
wins and nothing is overwritten. Background: the run logs of 21.11.-02.12.2026 showed that the Volcano
ignores about 7 % of the target changes inside a balloon although it acknowledges the write; the second
write always took.

**Landscape** (from 600 dp wide): the tabs become a rail at the left edge; the control page shows the
device chip fixed above the dial (or bar) on the left and all controls on the right, the workflow editor the
view switch and the steps (list or lanes) on the left and name, device, the chosen step and "add step" on
the right, the widget page the
preview beside its settings; the devices list stays one list over the full width; sheets use the full
width. Design has 12 color palettes, wrapped into rows.

**Safety limits** (optional, all off, ⚙ → Safety), e.g. for friends who use the app without an
introduction:
- **Limit the target temperature** per device (slider 100 °C up to the device maximum, suggested
  Volcano 210 °C, Venty 200 °C; demo devices get their own slider while they are on). The devices
  clamp every target themselves (their temperature range ends at the limit), so the slider, the
  +/− buttons, quick temperatures, workflows, the hose stairs, widgets and the notification are all
  covered. On the Venty the boost counts: in boost / superboost the target is lowered so that
  target + offset stays at the limit. A target above the limit set on the device itself is written
  back within a second while it heats, with a message "Target limited to 210 °C"; if the device does not take
  it, the app goes on trying, after four attempts every 15 s. Offsets can be so large that
  a boost mode passes the limit even with the lowest target (40 °C): such a mode or a raised offset is refused with the
  reason, a workflow with such a mode does not start, and one chosen on the device (or active when the limit is
  lowered) goes back to normal with a message. A workflow step "heat to" waits for what the limit allows.
- **Warn after long heating without operation** (10–120 min, default 30): a notification
  "Heating for 30 min without operation" with **Heater off** and **Keep heating**. Operation = any
  command of the app, a change on the device (target, heat mode, pump, boost offsets), choosing a
  device, and the start, steps, pause and "continue" of a workflow. The values arriving after a
  reconnect do not count, so a shaky connection cannot keep the warning away.
- **Then switch the heater off** (1–15 min after the warning, optional): nobody reacts, the heater
  goes off with a notification and a message, and a running workflow ends with that reason: its next step would heat
  again. **Heater off** in the warning ends it too. The time always counts from the warning, also when that
  could only be shown after a reconnect or when the watch is switched on after long heating; a warning that comes back
  after a lost connection is shown for at least a minute (once). "Try it" shows the warning right away. While the watch
  counts, the service holds the partial wake lock, so it is on time with the screen off.

**Switching off for certain** (always on): every "pump off" and "heater off" of the app stays on a list
until the device itself reports off. If it fails or the device ignores it, the app sends it again every
few seconds, and after a lost connection as soon as the device is back. Not confirmed within 8 seconds: message
and notification "Pump may still be running" / "Heater may still be on", later "Pump is off now". Switching on
again in the app or by a workflow step takes the open switch-off (and the message) back, but only while
connected: without a connection "on" is refused with a message and the switch-off stays on the list. A pump or heater switched on at the
device after it has reported off is left alone. "Disconnect" switches a pump with a time limit (balloon
limit, burst, measurement) and a heater with a planned "heater off later" off first; pump and heater switched on
by hand without an end stay on. The list is kept in memory only: it is gone when the app is ended.

**Maintenance reminders** (optional, ⚙ → Reminders and maintenance, one card per device): tasks per device, each
counted by **heat time, days or sessions** (suggestions: Volcano filling chamber 10 h / screens 20 h /
**change the water filter water every 3 sessions**, Venty screens 10 h / cooling unit 20 h; own tasks,
optionally counting the whole history). Heating time and sessions come from the history; days are
calendar days since "done" (or since the device's first session). A due task shows a card on the
control page with "done" (with undo) and one notification when the device connects. "Add suggestions" stays
offered while a suggestion is missing, so older task lists can pick up the filter water.

**Full backup** (⚙ → Back up and restore): "Create backup" saves workflows, balloons, all
settings, remembered devices, the history (key figures and kept temperature curves) and the usage statistics as one
compact JSON file; "Restore" opens such a file (also via share or "open with"), shows its date and
contents and offers two ways (inbox/vapo-app#122), each with what comes along and what does not. The main button is
**Replace** on a device that holds nothing of the user's own yet (`holdsNothingOwn`), otherwise **Merge**
(inbox/vapo-app#139). **Merge** adds the sessions (key
figures and curve), workflows and balloons whose id is missing here and leaves everything else as it is,
also where the backup holds a different version under the same id. An example workflow nobody touched here counts as
missing, because every installation has the examples under the same ids. One exception: a session that ends later in
the backup (it was still running when an earlier backup was merged) is completed, its local note and rating
stay. Added workflows link their balloon
steps like an imported workflow, the curve limit and the history index are applied afterwards, and a
message tells how much was new. This brings the histories of phone and PC together without losing the
sessions that only exist on this device. **Replace** (red) replaces everything, as before. Usage
counters `backup.merge` / `backup.restore` / `backup.restore-cancel`. Code: `Backup.mergeInto`,
`SessionRepository.mergeIn`, `WorkflowRepository.mergeIn`, tests `BackupMergeTest`. With "Replace",
widget bindings, the automatic backup and the
safety limits stay those of the phone, so a foreign or old backup never switches the protection off
(on a new phone the limits are set up once again; after "Replace" on an empty device a dialog lists the limits, the
automatic backup and the sync as far as they are off). Creating and restoring go on when the phone is turned, the
Bluetooth gate comes up or the page is left, and an interrupted restore is finished at the next start: always the old
or the new state (`BackupWork`, see [architecture](architecture.md)). Success is only reported when everything is on
the disk; while a file of the app is unreadable all three are refused.
A backup in a newer format is refused with its own message instead of
being restored halfway. One that only holds single values this version does not know can be restored, and the dialog says
that they are left out; a workflow with an unknown step is shown but does not start (inbox/vapo-app#140, rules in
[architecture](architecture.md)). Backups of any size can be opened and written as long as the data fits into the memory; if it
does not, the app says so and changes nothing (inbox/vapo-app#151).

**Automatic backup** (optional, off, same page): one file per day (`vapo-backup-2026-12-06.json`,
the name of the manual backup) into a folder chosen in the system's folder picker, e.g. one the
Nextcloud app uploads, or the Nextcloud storage itself. No WorkManager and no new permission: it
runs when the app starts, when it goes to the background and after a session has ended (not every minute while it
runs, inbox/vapo-app#142), and writes
only when the content differs from today's file (a hash without the creation time) or that file is
missing, empty or not a complete backup (a write that was cut off, e.g. by the system ending the
app). During the day the day's file is rewritten (directly, not via a renamed temporary file: with
Nextcloud as the folder a rename moves the still empty upload into place); the newest 1–30 files stay (default 7; an empty backup file is deleted and does not count), other files in the folder are
never touched. A backup with data that is neither here nor deleted here (new installation, damaged history or settings)
is first copied to `vapo-kept-backup-<date>.json`, which is never cleaned up, and that run deletes nothing. There is one
copy a day and 10 in all, then nothing is written and the user is told (two phones in one folder); while the device
holds nothing at all, the folder is left as it is (inbox/vapo-app#139). "Back up now" writes right away. A failure (folder gone, access revoked) shows on the
page and once as a message. The folder address never goes into a backup file (it may contain an
account name) and is not counted in the usage statistics. Code: `app/AutoBackup.kt` (logic, tested),
`androidApp/…/backup/AutoBackupRunner.kt` (triggers, folder via `DocumentsContract`).

**History sync between phone and PC** (optional, off, same page, inbox/vapo-app#123): both apps back up into the
same folder (e.g. through Nextcloud) and read each other's newest file, on start, when the app comes to the front
and with "Sync now". Sessions with note and stars and workflows are brought together, the newer change counts, and
deleting works on both devices. Deletions from before switching on never travel, and with the first sync a
workflow that differs stays as a copy "… (phone)" or "… (PC)" next to the newer one. Later, too, nothing is lost when both
devices changed the same thing, whatever their clocks say (inbox/vapo-app#141): of a workflow the other version stays as
such a copy, a note gets the text of both, and what was changed on one device and deleted on the other stays. When a new version
arrives while the workflow is open in the editor, saving makes a copy of the edits. Settings and safety limits stay per device
(a balloon that is missing is added, its fill time and deleting it do not travel), and so do sessions with demo devices. A message appears only when something changed; the page always shows when the other
device was read last, how old its backup was and what the last change was. When a backup dated in the future shows that a clock is
wrong, the page and a message say so. An error (no network) only shows on the page. The
rules in detail: [architecture](architecture.md). Restoring an old backup with "Replace" does not turn the clock back
for good while the sync is on: the next sync brings newer versions back from the other device.

**Accessibility:** icon buttons have descriptions, checkboxes are whole rows with their label, own
buttons have 48 dp touch targets, the temperature ring is an adjustable value for TalkBack, the
sequencer drawing reads its steps (the list view is the accessible editor), default widget function
colors have at least 4.5:1 contrast. Sliders say what they change and the value as it stands on the screen;
symbols and colors to choose have names; everything that is folded, ticked, chosen or at its limit says so; the heat
maps are read as one sentence with the strongest cells (#146).

**Device**
- **"Devices" list** of the remembered devices (most recently used first), shown in the Device tab
  while no device is open: one list group, the current device framed with a check mark, the others
  with a **"Connect"** button (connects directly by address, without scanning). Each row says what the
  device does: "connected · heating to 190 °C" with a thin bar of the temperature, or "disconnected ·
  battery 64 % · last seen today 20:41" (battery and time are remembered from the last connection).
  The slider icon opens the device settings even without a connection (they then wait for the
  connection); "forget" with confirmation
- **Device chip** at the top of the control page: badge glyph, a green dot while connected, the name
  (and the Venty's battery). A tap opens the **"Devices" sheet** with the same list, "Add device"
  and **"Disconnect"** (inbox/vapo-app#39)
- **Device badges**: an icon that tells a desktop from a portable device at a glance.
  The slider icon or a **long press** in the list edits the device: **own name** (shown everywhere: control page, notification,
  widgets, tile), badge symbol (20 symbols, e.g. desktop, portable, letters, hemp leaf, peace, flame,
  balloon) and color (palette or a color wheel with hex input); new devices get sensible defaults
- Tapping a device opens the **full control page right away**: a connection indicator (dot + text,
  countdown to the next attempt, "connect now") shows the state, controls that need the device are
  disabled until it is connected, and the **target temperature can be chosen in advance** (sent on
  connect). The app **keeps reconnecting in the background** (3 → 5 → 10 → 15 s), also after a dropped
  connection, until "disconnect" is tapped (in the devices sheet)
- **"Add device"** opens the device search with automatic detection of Volcano and Venty, plus
  optional [demo devices](development.md#trying-it-without-hardware); it starts by itself only while no device is remembered.
- **Guided tour** (#18, #20): a fresh installation offers a tour once ("A short tour?"); it can be
  started any time in ⚙ → More → **Start the tour**, as a whole or one section: **Basics** (connect the
  device, the dial (with a large font or in a low window: the bar), the target row, heater, pump, the workflow start, the
  history, notification and widgets), **Measure a balloon** (open "Balloons…", measure and name one,
  the stop point, choose it for the pump) and **Build a workflow** (heat to 180 °C and wait · wait 5 s ·
  fill the balloon with 200 °C halfway · wait for a tap, in °F with 355 and 390 °F; save, start it, "Continue" in the dial's gap).
  A fourth section, **Settings** (#59), only runs on its own: ⚙, the search, the control page group,
  the pages Safety, Reminders and maintenance, Notifications and widgets, Back up and restore (each
  one opened by the user), and the slider icon with the device sheet (stored in the device).
  It runs on the simulated demo Volcano (nothing gets hot, no device needed; the demo devices setting
  stays as it is) and marks one element of the real interface per step with a spotlight; inside the
  balloon sheet the card stands at the top of the sheet. The card counts per section; steps with an
  action wait for it and move on by themselves; "next", "back", "end tour" and, on a section's first
  step, "skip section" always work, the system back gesture is the tour's "back". "Next" without doing what the step
  asks goes on with the example as it would be by then: the editor opens with the steps the tour has asked for so far,
  also after the app was closed in between. Only the marked element can be used, by touch, with a screen reader and with
  the keyboard; everything behind the dimming is out of reach, and a real device that a widget or shortcut connects
  meanwhile is not marked. The next step leaves it like "Disconnect", unless its heater or pump would stay on: then the
  tour ends on its page. "Next" instead of "Save" saves what was built by hand. When the tour created
  a practice balloon or workflow, its end asks whether to keep or remove them. An editor with unsaved
  work and a recording that waits for it are asked about last, right before the start. A real device that is
  connected is disconnected after a question and connected again at the end; heater and pump of the
  demo device are switched off. The tour session is not recorded, its workflow run is not counted and
  the usage statistics pause. If the system ends the app mid-tour, the next start asks "Continue the tour?".
  Found devices show their badge and the **signal in words with bars** ("Signal good / medium / weak",
  from −65 / −80 dBm) instead of raw dBm
- Connecting **without pairing**, see [troubleshooting](troubleshooting.md#known-quirks--troubleshooting)
- **State line inside the dial** (#58), below the target, in the color of the state: "about 1 min
  to ready" (the remaining time is estimated from the rise of the last 30 s and left out when it would
  be a guess: "heating up"), "ready · off in 4:30", "Pump · 12 s left", "Pump · Heater off",
  "cooling …", "Heater off". The screen reader hears the full sentence ("Heating to 190 °C · about
  45 s left"); with the temperature bar (large font) that full **status sentence** stands below the
  bar. After the target is lowered the Volcano counts as ready only once it has cooled down to it (at
  most 2 °C above); an overshoot after heating up stays ready
- The **connection line** (dot + "Connected" / "Connecting …" / "Disconnected · next try in …" with
  "connect now", or "waiting for Bluetooth") only shows while there is no connection; a live
  connection is the green dot in the device chip
- **Round temperature dial:** drag the knob along the ring or tap a place on the ring to set
  the target (sent when the finger lifts, haptic ticks; nothing is sent when the system takes the touch
  away or a workflow starts meanwhile). An up or down swipe that starts away from the knob scrolls the page. The inner
  arc shows the current temperature on the same scale (it
  reaches the knob at the target), the middle shows the current temperature (whole degrees) and the
  target. While the heater is on the ring is orange with a soft glow: **wavy while heating, smooth
  with a pulsing glow once ready**; with the pump ring and glow run from orange to cyan, the pump
  alone is cyan (no movement with "remove animations"). **Tap the middle to switch the heater.**
  With a font of 150 % or more, or when the dial has too little room, a **temperature bar** replaces
  the dial (a phone in landscape keeps the dial on the left). On the bar a tap or a sideways
  drag sets the target, an up or down swipe scrolls the page.
  All in **°C or °F**. (The Venty reports no current temperature; its target is shown big instead.)
- **Target temperature** as one connected row **− · quick temperatures · +** (#58): − / + change the
  target by one degree (hold to repeat), the quick temperatures are configurable and the current
  target is checked; more than 6 (3 with a large font) wrap into further rows, − and + stay at the
  ends of the first. Without quick temperatures the row is − · value · +
- **Heater and pump at the dial** (#56): round symbol buttons left and right of the gap (flame / air as
  in the widgets). Off = outline in the heat / air color with the name below, on = filled with a soft
  glow and "on" / "on · ready" below; with a pump limit (balloon, pump burst) a ring around the pump
  button drains and the seconds stand below. With the bar (large font) they sit in one row with the
  workflow start; locked like the other controls while a workflow runs. Switch ⚙ → Control page →
  "Switches at the dial", on by default; switched off, the **heater and pump toggles** below the
  target row return (fixed name, state below: "on · ready", "on · 12 s left", "sending …" until the device
  confirms). Both keep the balloon limit of the pump
- **Volcano activity card: 🎈 Balloon | 🌬 Hose** as a connected choice. Each mode only acts while it
  is chosen, so they do not interfere: *Balloon* = **pump burst** (pump for a set time, default 3 s,
  ⚙ → Controls) and the balloon choice; *Hose* = hits, pump burst and the hose options. The former
  third part *Workflows* and the Venty's workflow card are gone (#58): workflows start from the dial,
  all of them in the workflows tab
- Optional **steam behind the control page** (Design page, off by default): rises while the heater is
  on, denser and faster while pumping; in light mode white wisps over a soft gray shadow (plain gray
  ones looked like smudges on the display); strength adjustable like the steam animation
- **🎈 Balloons (Volcano):** measure how long the pump needs to fill a balloon ("+ measure a new
  balloon", tap **"Full"** when it is full); several balloons, more measurements per balloon can be
  added at any time and are averaged (max. 10). Each balloon has its own **stop point** (safety
  margin, 50–100 %, default 95 %). Choosing a balloon in the 🎈 row makes the
  **manual pump stop by itself** (the pump toggle counts down; also for the notification/widget pump
  button). A forgotten "Full" ends the measurement after 3 minutes; while one runs, its page with "Full" and
  "Cancel" always shows, also over another tab, after turning the phone or opening the app anew. Only the time the pump
  runs counts, whoever switches it off (notification, widget, device). Time-based: the app has no flow
  sensor, but the Volcano's pump delivers a steady stream.
- **🌬 Hose tab (Volcano):** **hit** (countdown, default 8 s,
  short vibration at the end) and **pump burst** side by side, the **hit counter** of the connection
  (hits also go into the session history), optional **temperature stairs** (+X °C after every N-th
  hit, up to a limit) and optional **idle switch-off** (heater off after X min without a hit;
  not during a workflow or before "heater off later", after a workflow the time starts anew. A workflow that is paused
  or waits for "Continue" has no end of its own: there the time counts, and the switch-off ends the workflow).
  An automatic hit detection was tried and removed: the Volcano reports whole degrees and its
  temperature did not dip at all during real draws (verified with a recorded hose session)
- **Venty:** the heat mode as a choice normal / boost / superboost with its offsets on the page (switching
  back works despite the device's quirk), the offsets themselves in the device sheet (slider icon), battery and charging state
- **⚙ menu** (bottom sheet) with **device settings** and device info:
  - Volcano: auto-off time, display brightness (applied live while dragging), vibration,
    device display °C/°F, display on while cooling
  - Venty: display brightness 1–9, vibration, device display °C/°F
  - **Keep on while the app is connected:** pushes the automatic shutdown back while heating;
    not while a workflow is paused or waits for "Continue": then the device's own time runs once more
  - **Controls** (app behavior): quick temperatures, keep screen on, "temperature reached"
    notification, end recording when the heater goes off
  - Info: serial number, firmware, bootloader, operating/heating/charging times
- **Screen on** in three modes: off, while a device is connected, or only while the heater or the pump
  is on or a workflow runs (so filling a balloon with the heater off keeps the display on too); the sun in the header switches through them (faded = off, sun with "A" = only while
  active), the same choice is under ⚙ → Controls
- Durations of sessions, statistics and workflows read like "45 s", "12 min 30 s", "2 h 05 min";
  live countdowns keep "m:ss"
- **Back** goes editor (asks if something would be lost) → other tab → scan → devices list; the device **stays connected** and its row
  shows "connected · …" with a check mark. Choosing another device disconnects the previous one.
- **🎤 Voice control** (optional, off by default): the system speech recognition in the app language;
  understood in German and English: "185 Grad", "set to 190 degrees", "356 Fahrenheit",
  "5 Grad wärmer", "Pumpe an/aus", "Heizung aus", "Stopp", or a workflow name. What was heard is
  shown as a message.

**⚙ Settings** (a page with search; inbox/vapo-app#38)
- **Search** over all settings; device settings are found too, with a note where they are
- **Appearance:** **Design** page (summary "palette · mode · corners"; the hue sliders show the
  rainbow as their track), language and temperature unit as button groups
- **Control page:** quick temperatures as **chips** (× removes, "+ Add" with a stepper, 40–230 °C, at
  most 10), pump burst length, keep screen on, the workflow start in the dial (on by default), the
  switches at the dial (on by default)
- **More:** Workflows and recording (list look, remote control on start, recording rules) ·
  Reminders and maintenance · Safety (target limit, long heating) · Notifications and widgets (notifications, widgets page and per-device
  widget favorites, quick tile, voice, app icon shortcuts) · Back up and restore · Usage statistics ·
  About. No "Advanced" group: the AOSP rule asks for at least three entries.
- **Device sheet** (slider icon): only what the device stores (auto-off, brightness, vibration,
  display unit °C/°F as a button group, display while cooling, Venty boost offsets) plus the app's
  "keep alive" (marked "stored in the app") and the device info
- **Notifications** (one switch each, all off by default): temperature reached, workflow finished /
  cancelled, workflow notices, connection lost while heating. They are short, non-ongoing
  notifications, so **fitness watches pass them on** (verified with Mi Fitness on a Poco Watch). Disconnecting or
  changing the device by hand is no lost connection. On the PC they
  are Windows notifications (see "Windows desktop app")
- **Reminder sound while a workflow waits for "Continue"** (optional, off): a double beep with a
  short vibration right away and then every 10 s – 5 min until "Continue" is tapped, with "Try it";
  follows the phone's sound mode. Optionally **also on the watch** (each reminder as a fresh short
  notification). HyperOS mutes vibrating notifications that come more often than about every 15 s,
  so 30 s or more suits the watch
- Voice control, **app icon shortcuts** (long press on the icon: connect each remembered device,
  start two workflows of the last device – favorites first, then the most recently used –, voice
  command; they also work when the app is closed). A workflow starts on the active device or the only known one it
  **fits**; when several fit, the app asks "Start … on which device?" and connects nothing before the answer.
  The question closes after 2 minutes, or when a device is connected or disconnected in another way
- **Help / Manual** opens the [user manual](manual/en/README.md) on GitHub in the app language
  (`docs/manual/de` or `docs/manual/en`)
- **About** (version, privacy, where updates come from, disclaimer). The app has no internet
  access and does not look for updates itself: after an installation from F-Droid, Google Play or
  Obtainium it names that source, after an installation by hand it offers "Look for a new version"
  (the latest release in the browser) and a tip about Obtainium (inbox/vapo-app#108)

**Home screen widgets**
- **Control widget**, resizable: one line from 40 dp height (status dot, "182 → 185 °C", heater; not
  connected: device name and connect), small (device, current → target, heater) or large (target −/+,
  heater, pump, favorites). The layout follows the real size of the widget, also when a launcher reports
  more room than it gives; narrow widgets shorten the temperatures to "182 → 185 °C" or the current
  one ("182°" at the smallest size), and a text that still does not fit gets a smaller size instead of being cut, also
  with a font of 200 %. Buttons work **without opening the app**.
- A new control widget shows a compact **"choose device"** hint and button: a small dialog over the
  home screen lists the remembered devices (and the demo devices while they are switched on); a tap
  connects that device and **binds** the widget to it (lock icon). The lock
  unbinds it again. A **status dot** shows the connection (grey not connected, amber connecting,
  green connected, red failed while the app keeps retrying); "connect" / "reconnect" right in the
  widget also takes over from another active device.
- **Favorites widget**: the ⭐ workflows to start or stop; follows the active device or one
  remembered device (chosen when placing it; demo devices too while they are switched on).
  Without a connection, a favorite connects its device and starts once connected. A favorite starts only on the
  device the widget shows, or on the only known one it fits; otherwise the app opens and asks. When nothing is
  shown it says why: no stars yet, all favorites hidden in this widget, or none for its device.
- When Android ends the app, the widgets change from the last temperatures to "not connected" after about five minutes (an
  alarm that does not wake the phone, so with the display off it happens when the phone is used next).
- Text, icons, the status dot and the star keep enough **contrast** on every color you choose: black or white
  text by contrast (at least 4.5:1), symbols in their own color made darker or lighter (at least 3:1).
- Heater and pump buttons tell screen readers their name and state ("Heater: on").
- **Favorites share the room** below the controls: rows grow or shrink a little instead of being cut
  off (also on launchers that report wrong sizes, e.g. the Microsoft Launcher); the rest as "+N more".
  One view per launcher size. List, grid (2 columns) or compact.
- **Favorites per widget:** ⚙ → Notifications and widgets, "Widgets of this device" lists its widgets
  (and favorites widgets that follow the active device) with a tick per favorite.
- **Widgets page** (⚙ → Notifications and widgets) with a live preview over a sample
  wallpaper: app colors, Material You or an own color, background opacity 0–100 %, favorites in the
  control widget on/off (off: the controls fill the widget), spacing compact / normal / airy, and
  optionally **colors by function** (temperature, heater, pump, connect, favorites; defaults that
  can each be changed with the color wheel). Widget picker previews show sample content. The
  launcher shows the picker texts in the system language, not the app language: checked on the
  emulator with a per-app language set by the system (what `LocaleManager` would do), the Launcher3
  picker stayed English, so the app does not set one.

**Background & notification**
- A **foreground service** runs while a device is connected, so the connection, running workflows
  and the keep-alive continue with the screen off. While a workflow, a recording or anything
  that switches off by itself runs, a **partial wake lock** keeps the CPU awake, and step lengths are measured on a
  clock that keeps running in deep sleep (verified v0.22.1: a 60 s pump step lasted 60.08 s with the
  screen off and the phone unplugged; before, steps could run far too long)
- When the connection drops, the service, its notification and the wake lock **stay while the app
  reconnects**, at most **10 minutes** without a connection; the notification then shows
  "disconnected · next try in n s" instead of old temperatures, without −/+, with *disconnect* (or
  *stop* while a workflow runs) as the main button. A reconnect within that time needs no app opening
- **Control notification**, also on the lock screen: current → target and status (whole degrees,
  as in the app), the device's badge symbol as the status bar icon, buttons
  *lower* / *higher* (1 degree in the app unit) and a main button: *heater off* while heating,
  *stop* / *continue* while a workflow runs, and **disconnect** while the heater is off
  On a locked phone *higher* and *continue* (and *keep heating* in the safety warning) ask to unlock
  first; the buttons in the safe direction work right away. HyperOS does not ask on its lock screen
  and island; there the app ignores these buttons until the phone is unlocked and shows
  "Unlock the phone first" for a few seconds
- **HyperOS:** shown as a focus notification on the island (heating time counting, current → target).
  Swiping the island away is **not reported to apps** (verified: no delete intent, the foreground
  notification is NO_CLEAR), so it cannot disconnect; use the *disconnect* button instead. HyperOS
  hides a swiped island for that notification for good, so every connection uses a new notification
  id and the island comes back with the next connection. Its picture is the device's badge symbol
  in the accent color.
- Optional **heating bar** (⚙ → Notifications and widgets, Android 16+, off by default): the
  notification shows the way from switching on to the target as a progress bar with the device's
  symbol riding on it; it turns to the ready color once the target is reached. No "promoted"
  notification is requested (HyperOS shows its island anyway).
- Android 16+ (seen on the Android 17 emulator) puts the **app icon** into the notification header
  instead of the small icon; that is the system's choice and cannot be changed by the app.
- Optional **"temperature reached"** notification with vibration (⚙ → Controls, off by default).
  It is **debounced**: while the target is still being changed, only one notification follows for the
  last target after a quiet time (default 3 s, adjustable 0–30 s)

**Quick settings tile**
- **Heater on/off** from the quick settings; one tap connects the device it shows (the one chosen in the app, else the last one) and heats. Like every
  switch the tile has a fixed name, **"Heater"**, and the state below ("on · 168 °C → 185 °C",
  "off · 185 °C", "tap: connect & heat"); its icon is the device's badge symbol. ⚙ → Notifications and widgets offers "add tile" (system dialog,
  Android 13+); a long press on the tile opens the app.
  On a locked phone switching on (or connect & heat) asks to unlock first; switching off does not.

**History** (own tab: **Sessions · Statistics · Protocol**; the history card on the control page leads
to the sessions)

- Every use is recorded as a **session** (samples every 2 s; a session ends when the device is
  disconnected or out of reach for 2 minutes, so a short drop stays in one session; saved every minute). The **key figures
  of every session stay for good** (statistics over years); only the temperature curves are limited
  to the newest N sessions (⚙ → Storage, 20–1000, default 200). The slider takes effect when let go and asks
  first when curves would be deleted. When the settings file or a restored backup could be read only
  in part and the limit is lost, all curves stay until it is set again or a complete backup replaces the data
- **Chart** of current and target temperature with pump and heater phases and workflow markers;
  selectable time window (e.g. 15 min or the whole session); optional **smoothing** (moving average for the current, soft curves for the
  target, on by default). ⚙ chooses what is shown and which figures appear.
- **Session list** grouped by today / yesterday / this week / this month / month (older months
  folded, with session count and heating time per group); the running session stands on top and
  opens its live curve. Device chips filter, the sort chip opens a menu: date, duration, heating time,
  temperature or rating (choose the chosen key again to flip), the search icon opens the search by workflow or note
  and the star filter; details per session with a chart legend (sessions without a stored curve
  show their key figures). **Deleting** a session offers "Undo" for ten seconds
- **Compare sessions** on one time axis: the compare icon in the top bar (or holding a session)
  turns the list into a choice (tick sessions, tap a group header such as "Yesterday" to take the
  whole group, or "select all" shown), up to 30 at once.
  The chart comes first, then the sessions as its legend (tap to highlight) and a **Display** card:
  alignment (heater on, session start, first workflow), curves (current, target, pump) and colors:
  **colorful** (own color each), **one color** (color wheel) or **by group** (day / week / month,
  one color per group with headers); older sessions fade. **Pinch to zoom, then drag sideways to move,
  double tap for everything** (an up or down swipe scrolls the page); the temperature axis follows the visible part.
- **Statistics** for a **week, month, year or everything** (browse with ‹ ›), opening on the newest
  period that has data; device chips filter. From the overview to the details: key figure tiles
  (sessions, heating time with the change against the period before (while a period still runs: against its same days so far), mean session, pump time,
  favorite and mean temperature), heating time over the period (rows with their value; the days of
  a month as columns, the strongest named below), favorite temperatures, use per device, workflows
  and four **heat maps**: calendar (month as a calendar, year as a contribution graph, today
  framed), year × month (with hours), day × hour, weekday × hour
- **Protocol**: what happened in all sessions as readable lines (target sent and confirmed, heater,
  pump, problems), newest first, grouped by day; filter by device, "problems only" or "technical".
  Older days are loaded on request; the ⋮ menu copies the lines and opens the **raw Bluetooth
  data** (entire BLE traffic with readable names, "hide polls", "changes only", copy)

**Workflows** (command chains, e.g. *"heat to 175 °C → pump 30 s → heat to 185 °C → pump 30 s"*)
- Steps: temperature (optionally wait until reached), pump, wait, heater on/off, heat mode, notice,
  **↻ repeat** (the N steps before it, up to 50 more times; durations and profiles count the repeats; a workflow
  with more than 5000 steps in all does not start and is left out of an import, with a message; the
  editor says so while it is edited)
  and **⏸ wait for tap** (holds until "Continue", e.g. to change the balloon, with an optional hint that
  stays under the dial, in the banner and in the remote control until then),
  **🎈 fill balloon** (pumps for the stop time of a measured balloon; linked to it, so a new
  measurement or stop point updates every workflow, and its target changes move along
  proportionally, like keyframes of a time-stretched clip; shared workflows link to the own balloon of
  the same name, otherwise they keep the time they were shared with). Target changes behind the end of
  a step (stored by older versions) are moved into it on load. A target change while pumping also
  switches the heater on, and changes a late tick missed are sent right after the pump stops
- **Pause / continue** a running workflow (dial, banner and notification): time stands still and a running
  pump switches off, continuing switches it on again. A lost connection ends the workflow at once as
  failed, also while paused or waiting for "continue" and also when the device is back right away: it
  never goes on by itself after a reconnect
- **Share & import** (⋮ menu of the workflows tab, ⋮ per workflow): share sheet (file), save/open a
  `.vapo.json` file, copy as text / paste from the clipboard, show / scan a **QR code**. Files and
  texts shared to the app or opened with it land in an import dialog with a checkbox per workflow.
  Only the workflow travels: star, lock and statistics stay on the device, imports get new ids.
- Editor: a close cross in the title bar (⋮ → *Discard changes*), name, target device as a button
  group, a switch "turn the heater off at the end", and **undo, redo and Save in a floating toolbar**.
  The steps are compact rows in one group; a tap frames a step and opens its settings (number
  steppers as five-part groups), **long press or drag the handle** moves it (scrolls along at the
  edges; screen readers get "move up / down"). *Add step* offers a chip per step type. New
  temperatures take over the target in force before them instead of starting from scratch.
- **Nothing gets lost:** the editor is a full-screen task without the tabs. Closing it with unsaved
  changes (✕, back, ⋮ → *Discard changes*, finishing a recording) asks *keep editing / discard / save*; an unsaved
  recording always asks. The edits survive rotating the phone, a restarted app process and the
  workflow being started from a widget meanwhile.
- **Sequencer view** of the editor (*List | Lanes*, remembered): the steps as blocks on three
  lanes, 💬 notices/waiting, 🌡 temperature and 💨 pump/balloon. Unknown lengths (heat up, wait for
  tap) are dashed blocks, repeats are brackets on top. Tap a block to edit it in the card below,
  drag a block's end to change its length, tap the 🌡 lane above a pump or balloon block to change
  the temperature there **while pumping** (◆, draggable), tap a temperature to set it right at its
  label (a stepper group −5 / −1 / +1 / +5, the bin removes a ◆); pinch to zoom, swipe sideways to
  pan. Dragged lengths **snap to 5 s**, ◆ to 5 s and to both ends of their block; every second stays
  reachable with the steppers.
  **Long press and drag** a block to move its step (a line shows where it lands). A **time ruler**
  below: a faint tick per second inside steps of known length, the time every 5 s and at the end
  of each step ("≥" after a step of unknown length). Adding or removing a step zooms out so the
  whole workflow is visible; very long workflows keep a readable zoom and jump to the end.
  Lanes are the default view of the editor.
- **Undo / redo** of the steps in the editor (list and lanes, in the floating toolbar); changes in
  quick succession, such as a drag or a held ± button, count as one
- **Temperature changes while filling a balloon** too, like in a pump step (runner, editor, lanes)
- **Three looks** of the workflows tab: *cards*, *compact* (with a detail page) or *by device* (in
  its ⋮ menu)
- **⭐ Favorites** (in the menu of the dial's start button and in the widgets), **lock** like in Smart Sunrise
  (🔓 none, 🛡 delete protection, 🔒 locked completely: only run, copy and star), usage counter and
  last run
- **Search**, a sort chip with a menu: own order, recent, most used, name (language rules), device or
  duration, both directions; **long press + drag** reorders (scrolls along at the edges; in landscape, where
  the list has two columns, use ⋮ → move up / down)
- **Workflows for other devices** are folded below the list and say why ("needs the pump – the
  Venty has none"); the chip "Fits …" turns the folding off
- **Workflow cards** show a step bar (heating, pumping; both at once as an orange-to-cyan
  gradient; waiting, boost), temperature tags and a
  split button: *Start* at once, the arrow offers heater off / stays on / off later and, for a
  workflow with exactly one balloon step, *Start with 2…5 balloons* (the balloon step runs n times
  with a wait for *Continue* to change the balloon in between; banner, remote control and
  notification show "Balloon 2 of 4" instead of the step; a one-off copy, the stored workflow stays)
- **Swipe to delete with undo** (protected ones snap back; "Undo" stays for ten seconds, several
  deletions are offered one after the other, the last one first); *Start* turns into *Stop* while the
  workflow runs; **New workflow** floats at the bottom right, with an equally big **● Record**
  button above it while a device is connected (only the dot in landscape); the list keeps room
  below its last entry for both, measured, so neither covers a *Start*
- **Recording mode:** tap *Record your session* (menu of the dial's start button, or the record
  button in the workflows tab), use the device as usual (in the app **or on the device
  itself**), tap *Done*, and the app turns it into a workflow draft that opens in the editor.
  Heat-ups become "wait until reached", pauses become wait steps, pump phases are measured.
  A target change **while pumping** stays inside the pump step ("pump 25 s · after 10 s → 200 °C",
  replayed while the pump runs); the Volcano's 1-s "vibration" pump burst is ignored.
  Optionally the recording ends by itself when the heater goes off (while the editor holds unsaved
  work, its draft waits until you leave it), and optionally **long pauses**
  (from 10 s – 10 min, no pump, same temperature) become a **"wait for tap"** step instead of the
  exact time.
- Start from the list or right in the dial; a status banner with step, remaining time and cancel
  shows on the other tabs (on the control page the dial carries the run, #55; with the dial start
  switched off, or when a workflow failed, the banner shows there too)
- **Start in the dial** (inbox/vapo-app#52, ⚙ → Control page, on by default): the gap at the bottom of
  the dial holds a split button with the **last used** workflow that fits the device (without any
  history the first favorite); its arrow starts it with the opposite "heater off at the end" or one
  of the other favorites, and *Record your session*. A line below says "★ Favorite · 102 starts · last run today 18:09". While a
  workflow runs, the same place shows **Continue** (a tap step waits) or **Pause / Resume**. Both
  buttons wear the **colors of the ring** (#57, #58): orange while heating, orange to cyan with heater
  and pump, cyan with the pump alone, flat in the accent while both are off; a glow only where the
  ring glows, breathing once ready. A
  **segment ring** just inside the dial's ring shows the steps (done orange, current light, open grey; more
  than 30 steps become one progress arc), and the line below reads "Step 4 of 5 · name · then …" with
  *Cancel* and *Remote*. With a large font (bar instead of dial) the button sits below the bar over
  the full width. A leading word that only repeats the device ("Volcano …") is left out of the name
- **Controls locked while a workflow runs** (#54): the dial, a tap in its middle, the target stepper,
  quick temperatures, heat mode, heater and pump switches and the pump controls of the balloon and
  hose tabs do nothing, so a stray touch cannot change the run; "Unlock" above the target controls
  allows changes for this run, "Lock" takes it back. Pause, continue, cancel and the remote control
  always work; only right after that button changed its role a tap is ignored for 0.4 s, so a
  double tap on start does not pause (start → pause …); *Cancel* never waits
- **Remote control** (⤢ in the banner, or automatically on start: ⚙ → Controls, off by default): a big
  sheet with the current step, a large countdown, step and overall progress, the device temperature
  and state, the next steps and big pause / continue / cancel buttons; closes when the run ends
- **Start modes** (▾ part of the start button): normal (the workflow decides),
  **heater stays on** at the end, or **heater off after** a chosen delay (up to 30 min, countdown on the
  control page; another workflow drops it only once it heats, or if it switches the heater off at
  its end)
- Safety rules: the pump always switches off again, heater optionally also on cancel/failure,
  abort on connection loss, time limit while heating up, a "heater on" the device did not take is repeated and
  after three attempts ends the workflow; see "Switching off for certain" for what happens when
  a switch-off does not arrive
- Stored as JSON; two example workflows on first start (in the language active at that moment)

**Design** (page from ⚙ settings)
- Mode system/light/dark, pure black (AMOLED), high contrast (not with Material You, there the system decides), Material You (Android 12+)
- 12 color palettes or your own colors for 3 roles (accent, selection, second accent;
  hue/saturation/hex); every color is automatically tuned to stay readable. The colors of the device
  states only turn slightly towards the accent
- Corner radius and font size

**Windows desktop app** (`desktopApp`, inbox/vapo-app#31): the same app in a window, with real
Bluetooth through the .NET helper and the demo devices. Platform parts on the PC (#116):
- **Safety limits**: the warning and the automatic switch-off appear as a Windows notification
  (toast from an icon in the notification area, added with the first message); clicking it brings
  the window to the front. "Try it" in the settings shows the same notification. A switch-off the
  device has not confirmed, and one that came through late, are shown the same way
- **Notifications** (one switch each, all off by default, as on Android): temperature reached, workflow finished /
  cancelled, workflow notices, connection lost while heating, due maintenance. One message per event: a lost
  connection also names the workflow it ended, and what the window shows anyway gets no notification while it
  is in front (inbox/vapo-app#148)
- **Reminder while a workflow waits for "continue"**: a short double beep from the PC speakers,
  repeated every interval as on Android (no vibration, no watch)
- **Automatic backup** into any folder on the PC, e.g. one the Nextcloud desktop client syncs: one
  file per day as on the phone, written on start, after a stored session, on "back up now" and when
  the window closes (waits at most 5 s)
- **History sync with the phone** through that folder (see "Full backup" above), also when the window gets the focus
- **Closing the window** (inbox/vapo-app#137): the app asks about unsaved work, stops a running workflow, switches the
  pump off and disconnects before it ends. A heater switched on by hand is a question: switch off and quit, leave on
  and quit, or cancel; with a running workflow or a planned "heater off in … minutes" it goes off without one. If the device
  does not confirm the switch-off, a dialog says so ("Reconnect" or "Quit anyway"). When Windows shuts down or logs off, pump
  and heater go off without a question. Closing takes at most about 20 s, whatever hangs
- **One app at a time**: a second start brings the open window to the front
- **Sleep**: while a workflow, a pump time, a balloon measurement or "heater off in … minutes" runs, or a safety limit or the
  idle hose would switch the heater off, the PC does not go to sleep by itself (at most 3 hours after the last change; the
  screen may go dark). Sleep chosen by hand or closing the lid is not prevented
- **Bluetooth helper**: if it ends unexpectedly, the device shows as disconnected and the helper is started again, at
  most 3 times in 10 minutes; its messages are in the Bluetooth log (History → Protocol)
- Escape goes back like the Android back gesture and closes an open menu or dialog first
- About dialog: updates come from the GitHub releases (no store on the PC)
- Not on the PC: voice commands, home screen widgets, quick settings tile, heat-up progress
  notification and the background service (the app works only while its window is open). Their settings, "Keep
  screen on", "Also on the watch" and Material You are left out there

**Concepts and planning:** see [concepts.md](concepts.md) and the [roadmap](roadmap.md).
