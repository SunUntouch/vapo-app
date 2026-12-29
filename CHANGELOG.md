# Changelog

All notable changes to Vapo Control. The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
versions follow [Semantic Versioning](https://semver.org/) (0.x: everything may still change).

Entries before 1.0 were reconstructed from the commit history (one line per change, documentation-only
commits left out). From 1.0 on this file is kept by hand with every release.

The versions before 1.0.0 were never public. `inbox/...` points to a private task tracker.

## [1.0.0] - 2026-12-29

The first public version. The app controls the Storz & Bickel Volcano Hybrid and the Venty on Android; what it can do is in the
[README](README.md) and in the [user manual](docs/manual/en/README.md).

New since the last private test version 0.62.0, in short:

- **Safety:** switching off is kept until the device confirms it, also after a lost connection. A safety switch-off ends a running
  workflow, closing the Windows app no longer leaves pump or heater on unnoticed, and a locked phone asks for unlocking before it heats or pumps
- **Data:** history and settings are protected against a power failure, a full disk or a damaged file; backups can be merged, and
  moving to a new installation keeps history, workflows and settings (safety limits, sync and widgets are set up again there)
- **Phone and PC:** a Windows app (preview), and a sync of history and workflows through a shared folder (off by default)
- **Easier to use:** a reworked guided tour, "Undo" after deleting, a workflow for several balloons in one start, better support for
  screen readers, large fonts, turning the phone and °F
- **Release:** the app has a user manual in English and German, and its release build can be reproduced

Known limitation: in two rare cases "heater off" can still get lost: "heater off in … minutes" when the connection drops right
after the heater was switched on, and "Disconnect" while the app is still connecting. Then only the automatic switch-off of the
device helps (inbox/vapo-app#161).

All changes in detail:

### Added

- Windows: closing the window with the heater switched on by hand asks whether to switch it off, leave it on or stay
  in the app; a line shows that it is switching off and saving, and if the device does not confirm it, the app says so
  and offers to connect again. Unsaved work in the editor and a running recording are asked about first
  (inbox/vapo-app#137)
- Windows: the PC does not go to sleep by itself while a workflow, a pump time or "heater off in … minutes" is
  running, or a safety limit or the idle hose timer still has something to switch off, for at most 3 hours after the last
  change (inbox/vapo-app#137, inbox/vapo-app#160)
- Windows 11: connecting to the Volcano takes about 2.5 s instead of 8.5 s, and the first connection to the Venty after the
  app started no longer fails twice with "device not found" before it works (inbox/vapo-app#165)
- Windows: the switches on the page "Notifications" now do something: temperature reached, workflow finished, notices
  of a workflow, connection lost while heating and due maintenance appear as Windows notifications, one per event
  (inbox/vapo-app#148)
- Windows: a notification when a switch-off is still open or came through late (inbox/vapo-app#137)
- Sync between phone and PC (off by default, on the page "Back up and restore"): both apps read each other's
  automatic backup from the same folder and bring sessions, notes, stars and workflows together; the newer change
  counts and deleting works on both devices, from switching on. With the first sync a workflow that differs
  stays as a copy "… (phone)" or "… (PC)". Settings and safety limits stay per device; a missing balloon is
  added (inbox/vapo-app#123)
- The sync loses no change when the clocks of phone and PC differ, when both devices changed the same workflow or
  note, when one changed what the other deleted, or when a new version arrives while the workflow or note is being edited:
  the other version of a workflow stays as a copy, a note gets the text of both. Half curves are completed. Sessions
  with demo devices and practice workflows of a tour that is not finished stay on their device. The sync card says when a
  backup dated in the future shows that a clock is wrong. Update the app on phone and PC together: while one of them still
  runs an older version, superfluous copies of workflows and note lines can appear (inbox/vapo-app#141)
- Merging a backup: the restore dialog offers "Merge" next to "Replace"; it adds the sessions,
  workflows and balloons missing on this device and keeps everything else, so the histories of the
  phone and the PC can be brought together. A session merged while it was still running is completed by
  a later backup (inbox/vapo-app#122)
- Windows desktop app (`desktopApp`) with real Bluetooth through the .NET helper `VapoBleHelper.exe`,
  the same data format as on the phone, and import/export of workflows and full backups through the
  Windows open/save dialogs, so a phone backup can be restored on the PC and back
  (inbox/vapo-app#113, inbox/vapo-app#114, inbox/vapo-app#115)
- "Donate (Liberapay)" link in the About dialog, a Support section in the README and
  `.github/FUNDING.yml` (inbox/vapo-app#81)
- User manual for end users in English and German (`docs/manual/`, eleven chapters each)
  and a "Help / Manual" entry in the settings that opens it in the app
  language (inbox/vapo-app#69)
- Screenshots for the user manual, one set per language, rendered headless from the real app UI
  with the demo devices by `./gradlew :shared:renderManualScreenshots` (inbox/vapo-app#70)
- The user manual shows the home screen widgets, the notification and the quick settings tile as well, and its texts
  name buttons and places as they are in the app now (inbox/vapo-app#25)
- Store screenshots in English and German, a feature graphic and a preview picture for links to the repository, with the
  scripts that make them (inbox/vapo-app#65)
- App icon shortcuts: the app tells the launcher which device was connected, which workflow was started
  and when the voice shortcut was used (in the app or by a shortcut), so launchers can offer the most
  used ones first. Only while the shortcuts are switched on; the automatic reconnect and the guided
  tour report nothing (inbox/vapo-app#89)
- "Start with 2/3/4/5 balloons" in the start menu of a workflow card and of the detail page, for
  workflows with exactly one balloon step: the balloon step runs n times, and between two balloons the
  workflow waits for "Continue" to change the balloon. The banner, the remote control and the
  notification show "Balloon 2 of 4" instead of the step number. The stored workflow stays as it is,
  and the start counts as one run in the history (inbox/vapo-app#44)
- The About dialog says where updates come from. After installing the APK by hand it links to the
  latest release and names Obtainium; after an installation from F-Droid, Google Play or Obtainium it
  names that source. The app still has no internet access (inbox/vapo-app#108)

### Changed

- Switching the heater off while a workflow runs ends the workflow, in the app as well as on the device (its own
  switch-off counts too). Before, the next "heat to" step switched the heater on again (inbox/vapo-app#162)
- The maintenance suggestion for the water of a water filter has a neutral name
- Windows: the settings no longer show what only does something on a phone (widgets, quick settings tile, voice control,
  app icon shortcuts, "Keep screen on", "Also on the watch", Material You), and their texts no longer speak of
  vibration (inbox/vapo-app#148)
- Deleting a session offers "Undo" for ten seconds and brings back the curve, note and stars. Only when the
  curve cannot be read, so that nothing could be undone, the app asks first (inbox/vapo-app#147)
- A comparison shows at most 30 sessions. One finger scrolls the page also on its chart; once zoomed in, a sideways
  drag moves the chart (inbox/vapo-app#147)
- Moving to a new installation: a backup now also holds the usage statistics, the restore dialog says what comes
  along and what does not, and on a device that is still empty "Replace" is the suggested button; afterwards the
  app lists what is never taken from a backup (safety limits, automatic backup, sync). "Create backup" reports what it saved. Merging also brings
  edited example workflows to a new installation (inbox/vapo-app#139)
- Temperature bar and ring no longer change the target when a scroll swipe starts on them: an up or down
  swipe scrolls the page, a tap or a drag (sideways, or from the knob of the ring in any direction) sets the target
  (inbox/vapo-app#144)
- New installations start with the run log and the usage statistics switched off (both were on
  during the test phase); a saved setting stays as it is, so updated installations keep them on
  (inbox/vapo-app#127)
- The Windows app names its automatic backup `vapo-desktop-backup-<date>.json` (before:
  `vapo-backup-<date>.json` like the phone), so phone and PC can share one folder without
  overwriting or cleaning up each other's files; each side only rotates its own. The phone's file name and
  the manual export stay as they were. Backups now also carry their source, change times of notes, stars and
  workflows, and deletion markers (id and time only), groundwork for the sync between phone and PC
  (inbox/vapo-app#128)
- The temperature bar (small windows, large font, low landscape) can be dragged like the dial's
  ring: a tap or drag on the bar sets the target, a round handle sits at the target, the line below
  shows the dragged value, and a running workflow locks it. When less than 200 dp is left between
  the heater and pump buttons, the workflow start button takes its own full-width line below them,
  so its name stays visible. Windows narrower than 344 dp keep the bar however tall they are, and the heater button of a device without a pump (Venty) fills its line
  (inbox/vapo-app#121)
- Big and small windows (desktop, tablets): the pages are at most 1200 dp wide and centered, the right
  pane of the two-column layout at most 560 dp, and the dial in the left pane grows with the height
  (up to 480 dp). The Windows window cannot be made smaller than 400 × 640 dp; a smaller remembered
  size is raised to it. Phones in portrait are unchanged (inbox/vapo-app#117)
- The one-line control widget shows the device name dimmed behind the temperatures
  ("182 → 185 °C · Volcano") when the line is wide enough. When it is narrower, the name goes first,
  the temperatures are never shortened for it (inbox/vapo-app#104)
- Venty with a safety limit: when the limit lowered the target only because boost or superboost was
  chosen on the device's own button, switching on to normal (also on the button) brings the target
  from before back, as far as the limit allows in the new mode (175 °C in boost → button superboost
  lowers to 160 °C → button normal restores 175 °C). A target changed in between, a disconnect or a
  command from the app in between keep the lowered target (inbox/vapo-app#110)
- The pages for the usage statistics and the run log, both off by default, say that they are switched off and where to
  switch them on, instead of only being empty (inbox/vapo-app#132)
- Statistics: while a week, month or year still runs, its heating time is compared with the same days of the one
  before, not with all of it, which read about "−90 %" at the beginning of a month (inbox/vapo-app#150)
- "Done" on a maintenance task can be undone for ten seconds (inbox/vapo-app#150)
- A debug build is now an app of its own, "Vapo Debug", beside the released app. The version code follows the version name
  (1.0.0 = 10000), and the release build gives the same bytes on Windows and Linux, so that F-Droid can publish it
  with our signature (inbox/vapo-app#66)
- Windows: the installer contains a current, free Java runtime (OpenJDK 25) and all license texts (inbox/vapo-app#153)

### Fixed

- Volcano: switching the pump (or the heater) off and on again quickly could leave the app showing "off" while it ran, and the
  button then sent "on" again instead of "off". An answer of the device that is older than its last report no longer counts
  (inbox/vapo-app#163)
- The quick settings tile heats the device whose symbol it shows, not always the last one connected; a tap on a widget or
  the notification does what the button showed, also when the heater or pump was switched in the meantime. A second tap on
  "pump on" does not start the fill time anew (inbox/vapo-app#160)
- A target chosen before connecting no longer replaces the target of a workflow started right after it, and "heat after
  connecting" is dropped when the phone slept for longer than 90 seconds in between (inbox/vapo-app#160)
- "Replace" with a backup keeps in mind what was deleted before: after moving to a new phone the sync no longer brings
  deleted sessions, workflows and balloons back. "Create backup" on the PC uses the file name of the PC, so in a shared folder it
  does not pass for a backup of the phone (inbox/vapo-app#160)
- A target chosen before the device was connected and refused by it came back after the next connection loss, over a newer and
  lower choice (inbox/vapo-app#156)
- Clock, battery and navigation buttons were hardly readable when the design chosen in the app differed from the one of the
  phone (inbox/vapo-app#154)
- A restore interrupted on a new device went on at the next start, but the app said that notes and stars were missing
  (inbox/vapo-app#155)
- On a phone in landscape the sheets open fully; before, the running balloon measurement hid its "Full" button, and
  with a large font the remote hid "Pause" and "Cancel" (inbox/vapo-app#158)
- Older sessions in a comparison are easier to see on dark, due maintenance has the warning color, the log calls the end
  of a connection "Disconnected" also when it was on purpose (inbox/vapo-app#25)
- Guided tour: while a step is shown, a screen reader, the keyboard (also Tab and Enter on the PC) and a second finger
  no longer reach anything behind the dimming, above all no real device in the search and no heater. The marked control
  stays usable for all of them, and a real device that connects during the tour is not marked. Going on leaves that device
  like "Disconnect"; if its heater or pump would stay on, the tour ends instead and says so (inbox/vapo-app#149)
- Guided tour: with an open editor, "Discard" is only asked when the tour really starts, not before the choice of a
  section, and a finished recording that waits for the editor no longer becomes the practice workflow of the tour
  (inbox/vapo-app#149)
- Guided tour: "Next" on "New workflow" opens the editor, and every step after it finds the steps before it, also after
  the app was closed in between; with °F the example uses 355 and 390 °F, which the named buttons reach; with a large
  font or in a low window the step asks to drag the temperature bar; "Back" to a finished step lets it be done again;
  "Next" instead of "Save" keeps a workflow you have built; turning the phone keeps the open page; the card no longer covers the marked control where there is room beside it
  (inbox/vapo-app#149)
- Workflow list, view with one line per workflow: the small arrow at the start button opens the start options, and a tap
  just beside it no longer starts the workflow. The arrow is a button of its own now; holding the start button for the
  options is gone (inbox/vapo-app#146)
- Screen readers (TalkBack): the symbols and colors of a device badge, the colors of the widgets and the color wheel have
  names; sliders say what they change and their value; stars, folded groups, sessions and workflows to tick, the chosen
  palette and a step button at its limit say how they stand; heat maps and the bars of a month are read as one sentence
  (inbox/vapo-app#146)
- PC: the − and + buttons can be reached with the Tab key and pressed with Enter or space, and an arrow key moves a slider
  by one step; some sliders, such as the safety limit, did not move at all (inbox/vapo-app#146)
- The usage statistics keep only the day the counting began, no longer the time (inbox/vapo-app#143)
- The installed app no longer writes the Bluetooth traffic into the system log of the phone, and no addresses of devices or
  folders into the system log or the console of the PC. What helps to find an error is still in the app under History → Log
  (inbox/vapo-app#143)
- The privacy policy also covers the PC app and names everything the app stores and what a backup, a shared workflow, widgets,
  notifications and the speech recognition of the phone pass on (inbox/vapo-app#143)
- During a session the automatic backup wrote and uploaded the whole history every minute. It now runs when the session
  has ended; if the app is ended during a session, at the next start (inbox/vapo-app#142)
- A power failure could empty the list of all sessions although their curves were still there. Files are now on the disk
  before they replace the old ones, and a missing or damaged list is rebuilt from the curves; notes, stars and sessions
  without a curve come back by merging a backup, and the last automatic backup that still holds them is kept as
  `vapo-kept-backup-<date>.json` (inbox/vapo-app#142)
- A long history (from about 300 long sessions with their curves) could end the app when it wrote a backup, because it ran out
  of memory. Backups are now written piece by piece, twice as large ones in half the time. If the memory is not enough
  all the same, the app says so, and a good backup file is never replaced by half of one (inbox/vapo-app#151)
- Sync: a workflow whose lock had been changed on both devices came back after it was deleted. "Undo" did nothing when the
  sync had already brought the workflow back from the other device; the deleted version now stays as a copy when it differs. A
  session deleted on the other device while its note is being typed no longer takes the text with it (inbox/vapo-app#152)
- When only the first part of a session's curve is known, it stays and is marked, also when a merged backup
  completes the session without a curve. The comparison now shows this note, too (inbox/vapo-app#152)
- Setting the clock back during a session stopped the saving every minute and left the session open. The recording now
  measures with a clock that nobody sets (inbox/vapo-app#142)
- Safety: when the limit "long heating without operation" switched the heater off, a running workflow went on and could
  heat again with nobody there. It now ends, with the reason in the message, on the control page and in the log; the
  same for "Heater off" in the warning (inbox/vapo-app#136)
- Safety: after a long connection loss, or when the warning was switched on after long heating, warning and switch-off
  came in the same second. The switch-off now always leaves time after the warning (inbox/vapo-app#136)
- "Connect and heat" or a workflow that waited for the connection went on waiting after "Disconnect" and heated when the
  device was connected again by hand within 90 seconds. The spoken "stop" ends it now, too (inbox/vapo-app#136)
- Android: a tap on the heater tile that has to start the app first only opened it; it now connects and heats
  (inbox/vapo-app#136)
- Venty: when the second step from boost back to normal failed, the device could stay in superboost. The step is
  repeated, and if that does not work, the heater goes off (inbox/vapo-app#136)
- A "heat to" step whose "heater on" got lost waited 20 minutes with a cold heater. It is now repeated within seconds, and
  if the heater stays off, the workflow ends with that reason; the same for the steps "heater on" and "heat mode"
  (inbox/vapo-app#136)
- Hose mode: "heater off when idle" also switched the heater off in the middle of a workflow or before the time chosen
  for "heater off later". While a workflow is paused or waits for "Continue" it still counts, and then ends the workflow
  (inbox/vapo-app#136)
- Safety limit: the app gave up lowering a target that was too high after four attempts, on the Volcano within about a
  second; it now goes on every 15 seconds. A limit below 40 °C from a file no longer brings a write and a message with
  every change (inbox/vapo-app#136)
- Repeats of repeats in a workflow from a file or QR code could fill the memory. A workflow with more than 5000 steps in
  all is left out of an import and does not start, both with a message, and the editor says so (inbox/vapo-app#136)
- Measuring a balloon: turning the phone closed the balloon page while the pump went on, lost the time, or stored it as a
  second balloon. The page now stays, also after opening the app anew, and a time waits for its name; a tap beside
  that question no longer drops it. Only the time the pump really ran counts, also when the notification or the device
  switched it off, and an import or a finished recording no longer hides "Full" (inbox/vapo-app#145)
- "Last connected" and the order of the devices are now right without the app being open (quick settings tile, widgets,
  notification), and a device that could not be reached is no longer remembered as just connected (inbox/vapo-app#145)
- After deleting two workflows, "Undo" could bring back the wrong one. Each deletion now has its own message, the last one
  first, for ten seconds and also after turning the phone, and every workflow returns to its place; the same order for
  sessions (inbox/vapo-app#145). Setting the time of the device no longer takes the offer away (inbox/vapo-app#142)
- What to do at a "wait for tap" step ("put on the other balloon") was only a short message and gone when the screen was
  off. It now stays under the dial and in the banner until "Continue" (inbox/vapo-app#145)
- A failed workflow is now shown on the control page as well; with the start in the dial it could not be seen there
  (inbox/vapo-app#145)
- Turning the phone no longer closes or reopens the remote control, the device overview and the device search, and
  a voice command spoken meanwhile is no longer lost. The hose settings, unlocked controls, the ticks of an import and the
  question to forget a device stay as well, and a voice command without a device says so (inbox/vapo-app#145)
- "Back" did nothing when the sync had deleted the open workflow or an editor was left open behind the control page, and
  closed the app from the search with a demo device active (inbox/vapo-app#145)
- Notices of a workflow from the time in the background no longer appear one after the other on coming back, and an
  imported workflow is shown instead of staying hidden behind the settings (inbox/vapo-app#145)
- Connecting a remembered device of a model this app version does not know now says so instead of doing
  nothing, and the active device stays connected (inbox/vapo-app#145)
- Safety: a favorite in a widget or an app icon shortcut could connect the device used last and heat it, even when the
  workflow was made for the other one. It now starts only on the device the widget shows, or on the only one that
  fits; otherwise the app opens and asks on which device. The app also refuses a workflow made for another
  device model wherever it is started, and a widget that still shows another device no longer switches the active one
  (inbox/vapo-app#148)
- Widgets went on showing "connected" and the last temperature after Android had ended the app. They now change to "not
  connected" after some minutes. A tap that has to start the app first is no longer lost (inbox/vapo-app#148)
- Small widgets cut off "No device chosen", the connection state and temperatures, above all with a large font: they
  now take a shorter or smaller text that fits (inbox/vapo-app#148)
- White text and icons on yellow, amber and other light colors of your own were hardly readable in widgets and on
  device badges. Black or white is now chosen by contrast (inbox/vapo-app#148)
- Changing to another device while the first one was heating could be reported as "connection lost" of the new one
  (inbox/vapo-app#148)
- A maintenance task counted in days that became due during a long connection was only reported with the next change;
  the app now looks every hour (inbox/vapo-app#148)
- The page that asks for the device of a new favorites widget did not scroll, so with many devices the last ones were
  out of reach (inbox/vapo-app#148)
- The slider "Keep the curves of the last … sessions" deleted curves for good while it was still being dragged. It now
  takes effect when let go, and asks first when curves would be deleted, with their number (inbox/vapo-app#147)
- With a damaged settings file the default limit of 200 deleted the older curves of anyone who had chosen to keep
  more. All curves now stay until the limit is set again or a complete backup replaces the data. The same goes for a
  backup that can be read only in part (inbox/vapo-app#147)
- Turning the phone threw away a half-written note, an unsaved maintenance task, the color picker, the log filters and
  the sessions highlighted in a comparison (inbox/vapo-app#147)
- A session that could not be read crashed the session page, the comparison and the log. They now say so and offer
  "Try again". A session just finished no longer opens without its newest curve (inbox/vapo-app#147)
- Long histories: the history pages did all their work again every two seconds while a device was connected, and many
  sessions in a comparison froze the app. The whole app was also drawn anew with every report of the device
  (inbox/vapo-app#147)
- The log named the reason of a failed workflow in technical English. It now uses the app's language and unit, also for
  older entries (inbox/vapo-app#147)
- Light mode: the lines of a comparison were hardly visible (inbox/vapo-app#147)
- Windows: closing the window during a workflow or a pump time left the pump and the heater running. They are now
  switched off first, also when Windows shuts down or logs off (inbox/vapo-app#137)
- Windows: a second start opened a second app that overwrote the first one's data; it now brings the open window to
  the front (inbox/vapo-app#137)
- Windows: when the Bluetooth helper program ended, the app went on showing "Connected" and did nothing any more. The
  device now shows as disconnected, the helper is started again (at most 3 times in 10 minutes) and the
  app connects again (inbox/vapo-app#137)
- Windows: "Disconnect" could leave the Bluetooth connection open although the app showed it as disconnected, and did
  not stop a connection attempt that was under way. The Bluetooth log now also shows what Windows says
  about the connection afterwards (inbox/vapo-app#114)
- Windows: the smallest window size was too small with a display scaling above 100 % (267 instead of 400 dp at 150 %),
  also after moving the window to another monitor (inbox/vapo-app#124)
- Windows: closing the app while it wrote the automatic backup to a slow folder could leave a cut-off file of the day
  (inbox/vapo-app#137)
- Windows: Escape in an open menu or dialog also left the page behind it (inbox/vapo-app#137)
- Windows: closing the app lost up to a minute of the running session (inbox/vapo-app#137)
- Windows: without the Bluetooth helper program, choosing a remembered real device failed without a word; the app now says why
  (inbox/vapo-app#137)
- A new installation with the old backup folder no longer overwrites today's good automatic backup or deletes older
  ones, and neither does a history that was damaged and started afresh: a backup with data that is missing here
  stays as `vapo-kept-backup-<date>.json`, one a day and at most 10; then the app writes nothing and says so. One phone and
  one PC per folder (inbox/vapo-app#139)
- Restoring or merging a backup was cut off when the phone was turned, Bluetooth went off or the app was closed, and
  could leave the settings replaced and the history gone. It now goes on, or is finished at the next start, and
  success is only reported when everything is saved (inbox/vapo-app#139)
- Turning the phone while the "save as" dialog was open lost the backup (inbox/vapo-app#139)
- A failed save left a half written temporary file behind, so a full storage stayed full (inbox/vapo-app#139)
- A session file that cannot be read no longer ends the app during a backup, and the PC window can be closed then; a manual
  backup, a restore or a merge is refused while the app's own data cannot be read (inbox/vapo-app#139)
- Safety: a "pump off" or "heater off" that fails or that the device ignores is no longer lost. The app keeps it
  until the device itself reports off, repeats it every few seconds while connected and catches up after a
  reconnect; switching on again in the app takes it back, but only while connected (without a
  connection "on" is refused with a message). That covers workflows (also a pump step cancelled
  right while switching on), the balloon limit, pump burst, balloon measurement, the safety and hose idle
  switch-off, "heater off later" and every off button. "Stopped" and "switched off" are only said once the
  device reports it; if it does not within 8 seconds, a message (on Android also a notification) asks to check
  the device (inbox/vapo-app#134)
- "Disconnect", or choosing another device, during a balloon limit, pump burst or balloon measurement switches the
  pump off before the connection closes, and a planned "heater off later" is carried out at once. Before, the pump
  ran on, and the switch-off of a measurement could go to the new device (inbox/vapo-app#134)
- "Heater off later" belongs to exactly the run it was chosen for: another workflow started meanwhile is no longer
  hit by it once it heats itself; until then, and with one that only pumps, it goes on. A refused start leaves none
  behind (inbox/vapo-app#134)
- Venty: "heater on" or a heat mode within half a second after "heater off", also from a workflow that replaces
  another one, was not sent, and the heater stayed off (inbox/vapo-app#134)
- Starting a workflow ended the balloon limit of a pump switched on by hand, which then ran on, even if the
  workflow did not pump, or not yet, or could not start. The limit now ends with the first pump step
  (inbox/vapo-app#134)
- A workflow or "heater on" that waits for the connection ("connect and heat", shortcuts) is no longer sent to
  another device chosen right after connecting (inbox/vapo-app#134)
- The balloon limit also holds when the pump starts late because Bluetooth is busy, and the voice command "pump
  on" uses it too (inbox/vapo-app#134)
- A second quick tap in the middle of the dial takes the first one back instead of sending "heater on" twice
  (inbox/vapo-app#134)
- An unexpected program error during a workflow or in the log no longer keeps the pump or heater on
  (inbox/vapo-app#134)
- Android: a command right after a cancelled one (typically "pump off" or "heater off" after tapping "Stop")
  could be refused by Bluetooth and got lost; it now waits for its turn. If the device does not answer
  a command within 5 seconds, the app connects again instead of staying blocked (inbox/vapo-app#133)
- Temperature ring and bar: a drag the system cancelled (back swipe, notification shade), or one during
  which a workflow started or the device or unit changed, no longer sends a target to the device
  (inbox/vapo-app#144)
- On a small dial (landscape) a tap on the end of the start button or its arrow also set the target to
  the lowest or highest temperatures (inbox/vapo-app#144)
- A double tap on start, continue or resume paused the workflow again at once (inbox/vapo-app#144)
- Lane editor: after a change of the target device it still allowed the old device's maximum, and in a
  window made narrower the end of the timeline could not be reached (inbox/vapo-app#144)
- Removing or unlocking a widget while the app was not running could reset all settings to their
  defaults (devices, balloons, maintenance, safety limits, design). Changes made before the data is
  loaded now wait for it, in the settings, the workflows, the history and the usage statistics. A file
  that cannot be read at start (e.g. in use by another program on the PC) is never overwritten: the app
  says so and runs without that data until the next start (inbox/vapo-app#138)
- A full disk or a locked file no longer crashes the app while the heater or pump runs. A failed save is
  repeated until it works, and the app says so once (inbox/vapo-app#138)
- Backups larger than 32 MB could be written but not opened again, and the app only said "nothing found". Files of any
  size are now read in the background as long as they fit into the memory, otherwise a message says so
  (inbox/vapo-app#140)
- One value from a newer app version made a whole backup, workflow file or local file unreadable. Now only that value is
  left out and the app says so; a workflow with a step this version does not know is kept and shown, but does not
  start. Damaged or too new files and QR codes get their own message (inbox/vapo-app#140)
- When the newest backup of the other device could not be read, the sync used an older one without a word; the page now
  says which file and why (inbox/vapo-app#140)
- The automatic backup no longer reads today's whole file again each time it checks for changes (inbox/vapo-app#140)
- Merging a backup: balloon steps of the added workflows take the fill time measured on this device
  instead of the backup's, which could overfill a smaller balloon (inbox/vapo-app#123)
- Windows: Escape did nothing on the history list and on a session opened from it
  (inbox/vapo-app#130)
- Opening a file the app cannot read (no read permission, read error) said "No workflows found in it";
  it now says "The file could not be read", on the phone and on Windows. A Windows open dialog that
  fails to appear no longer reports a failed save (inbox/vapo-app#125)
- "Create backup" tapped twice opened two save dialogs, and the second one left an empty file without a
  word. Only one dialog opens now, and a file that could not be written is removed and reported
  (inbox/vapo-app#126)
- "Disconnect" during a workflow lost "workflow stopped" (and the switch-off at the end) from the
  session: the session now stays open until the workflow has finished cancelling (at most 5 s), also
  when another device is connected instead (inbox/vapo-app#106)
- Safety limit: a write-back of the target that got lost on the way is checked after the device's
  confirm time and repeated up to three times while the device keeps the too-high target; before,
  the same state was corrected only once (inbox/vapo-app#96)
- Venty safety limit: a mode switch lowers the target for every intermediate mode (boost → normal
  passes superboost) and restores it afterwards, limited for the final mode; it waits until the
  device confirms the new mode, and raising the offset of the active boost mode lowers the target
  first, so the device is never told to heat above the limit (inbox/vapo-app#97)
- Venty target in boost and superboost: the real device reports the temperature it heats to (target
  plus the boost offset, in superboost plus both offsets) and not the target the app writes. The app
  now works out the set target from it, so the dial no longer jumps to the boosted value, the
  "heats to" text and the safety limit count superboost as boost + superboost offset, the limit is no
  longer passed in superboost for several seconds, and boost → normal ends at the target from before
  the boost instead of 10 °C higher. Tapping the boost mode that is already active no longer moves the
  Venty on to superboost (inbox/vapo-app#97)
- A workflow with "heater off at the end" that loses the connection switches the heater off on the
  next connection, unless a new workflow or a heater command of the user came first; keep-alive no
  longer extends such a heater (inbox/vapo-app#98)
- Backups: a JSON file without the backup marker (e.g. `{}` or a single workflow) is no longer
  offered as an empty backup whose restore would delete everything (inbox/vapo-app#99)
- Recording: pump phases merged into one step keep the target set while pumping, so a later
  "reached" still adds the "heat to … (wait until reached)" step (inbox/vapo-app#102)
- History: a repeat that jumps back to step 1 no longer counts as a new workflow run; sessions
  saved before keep the old count (inbox/vapo-app#103)
- Session log: a connection loss is logged as "disconnected" also when the next attempt hides it
  at once or the app is connected again before the log looks (inbox/vapo-app#105)
- Workflows: a short connection loss ends the running workflow at once with "disconnected", also
  while it is paused or waits for "continue", and also when the app connects again right away.
  Before, the workflow noticed the loss only when the reconnect failed (up to 10 s later), and a
  quick reconnect went unnoticed, so "continue" ran the rest on a device that may have restarted.
  The pump is no longer switched off on a device without a connection (inbox/vapo-app#92)
- Control widget cut off at one and two rows height (Microsoft Launcher): the widget now offers fixed
  size stages computed from its parts (spacing, font size, favorites) next to the sizes the launcher
  reports, so Android picks the largest layout that really fits. New one-line layout for 40 dp high
  widgets (temperatures and heater, or device name and connect), and narrow widgets shorten the
  temperatures to "182 → 185 °C" or only the current one instead of "0° → …" (inbox/vapo-app#90)
- Automatic backup: a cut-off file that is not empty no longer counts as intact (it is read and
  checked) and is written again the same day. The day's file is still written directly, not as a
  temporary file that is renamed: with Nextcloud as the folder the rename moved the still empty
  upload into place (tested on the emulator). The app's own data files are never written in place
  when renaming over them fails (inbox/vapo-app#101)
- A damaged local file (settings, workflows, history index, usage statistics) was silently
  replaced by the defaults on the next save, which also switched the safety limits off without a word.
  It is now kept as `<name>.damaged` and the app tells once which data was reset, with an extra
  warning for the safety limits (inbox/vapo-app#100)
- Statistics heat maps: the day labels of "Day × hour" ("Mo 14.") and the year labels of
  "Year × month" take the width of their longest entry, and the hour numbers of "Day × hour" and
  "Weekday × hour" (and the month names of the calendar) may run past their cell instead of being
  cut off (inbox/vapo-app#85)
- Control widget: after "connecting …" or binding, the temperatures came back at the small hint size
  and the connect button kept its fixed height until the launcher rebuilt the widget (Android 12+
  reuses the old views); the status dot now tells screen readers "connection failed, trying again"
  apart from "not connected" (inbox/vapo-app#88)
- The background service no longer ends in the pause between two reconnect attempts. It stays,
  with its notification and wake lock, for up to 10 minutes without a connection, so a reconnect
  with the screen off works without opening the app; the notification shows "disconnected · next
  try in n s" instead of old temperatures (inbox/vapo-app#86)
- Quick settings tile: if Android refuses to start the background service, the app opens as
  intended instead of failing silently; widget taps log the refusal (inbox/vapo-app#86)
- Usage statistics: connecting through the device dialog of a widget counts as "widget", not as
  "notification" (inbox/vapo-app#91)
- Screen readers now name the buttons of the home screen widgets (colder, warmer, unlock, connect,
  start/stop) and the connection state (inbox/vapo-app#76)
- The protocol entry of the safety switch-off is shown in the app language (inbox/vapo-app#76)
- Automatic backup: a write cut off after the day's file was emptied no longer leaves a 0-byte backup
  behind for good. The next run writes today's file again when it is missing or empty, and empty
  backup files are deleted instead of counting as one of the kept days (inbox/vapo-app#75)
- Automatic backup: "Choose folder" opens the folder picker in the folder chosen before instead of
  the picker's default place; a stored folder address the picker cannot use opens it without a start
  instead of failing (inbox/vapo-app#94)
- Venty: "heater off" while the app was changing the heat mode (boost to normal, superboost to boost) could be
  followed by the last step of the change, which switched the heater on again in boost. Now the latest wish wins:
  "off" or another mode ends a change under way, and so does "off" at the device as soon as it reports it. A step
  that got lost is repeated, and none goes on after a reconnect. A workflow stopped in the middle of a change to
  normal no longer leaves the Venty in superboost (inbox/vapo-app#135)
- Venty: the target limit also holds with large boost offsets. A boost mode that would pass the limit even with
  the lowest target, or an offset that leads there, is refused with the reason; a workflow with such a mode does not
  start; a mode chosen on the device, or active when the limit is lowered, goes back to normal
  (inbox/vapo-app#135)
- A workflow step "heat to" under a target limit no longer waits 20 minutes for a temperature the limit does not
  allow (Venty in boost, or a limit lowered meanwhile): it waits for the one the device really gets. If a
  mode the limit refuses was just chosen on the device, it waits until the app has corrected that (inbox/vapo-app#135)
- The button "Balloons…" on the control page is always in sight: with one balloon measured it was hidden at the end of
  a row that scrolls sideways. On a narrow screen or with a large font it has a line of its own (inbox/vapo-app#131)
- "Keep on while the app is connected" no longer keeps the device hot for hours while a workflow is paused or waits
  for "Continue": from then on the device's own switch-off counts, once with its full time, and the page shows how
  long is left (inbox/vapo-app#136)
- The voice command "pump on" with a Venty said "Understood"; it now says that this device has no pump
  (inbox/vapo-app#136)
- Dialogs with a large font, in landscape or on small phones: buttons and settings at the end could not be reached.
  Everything above the buttons of a dialog scrolls now, and so does the whole page "Usage statistics"
  (inbox/vapo-app#150)
- With °F the app showed values nobody had set: a target of 360 °F came back as 359.6 °F, a quick temperature of 359
  °F as 360 °F. Every whole degree set in °F is now shown again as that degree, on the control page, in quick
  temperatures, workflows, widgets, messages and statistics. A safety limit is never rounded up, neither on the page
  nor on its way to the device (inbox/vapo-app#150)
- Texts: "1 entry" instead of "1 entries", the time of day in the statistics follows the 12-hour clock, a new
  maintenance task is no longer titled "Edit task", the notes on where run log and data stay mention backups and sync,
  and the German texts say "Backup" throughout (inbox/vapo-app#150)
- An own color keeps its hue when its saturation goes to zero and back; "High contrast" says that it has no effect
  with Material You; "Add suggestions" for maintenance no longer adds every task a second time after changing the
  language; "Today" and "Yesterday" move on at midnight; widgets placed while the settings are open appear there
  (inbox/vapo-app#150)
- Large font on a narrow phone: the −10/+10 buttons read "−1/+1", temperatures lost their unit, the buttons of the
  remote control were cut off, and names and letters of the devices broke inside a word (inbox/vapo-app#150)

### Security

- Restoring a backup keeps the safety limits of this phone (target limit per device, heat warning and
  switch-off): a foreign or old backup can no longer switch the protection off. On a new phone the
  limits are set up once again; the restore dialog says so (inbox/vapo-app#94)
- On a locked phone, controls that heat or pump ask to unlock first: quick settings tile "heater on" and
  "connect and heat", notification "+" and "Continue", safety warning "Keep heating". Switching off,
  stop, "−" and disconnect stay usable without unlocking. The notification's "Heater off" button now
  always switches off instead of toggling. The app also checks the lock itself when such a button
  arrives, because the HyperOS lock screen sends it without asking to unlock; the notification then
  says "Unlock the phone first" for a few seconds (inbox/vapo-app#87)
- Other apps can no longer connect a device, start a workflow (heater and pump) or ask for a voice
  command through the app's exported main screen. App icon shortcuts and the quick settings tile now
  go through a screen of their own that other apps cannot open; shortcuts pinned with an older version
  are switched over when the app is opened (a pinned shortcut whose device or workflow is gone only
  opens the app). A workflow file import is no longer offered again when the app is reopened from the
  recent apps, and the widget setup only accepts this app's own widgets (inbox/vapo-app#84)

## 0.62.0 - 2026-12-14

### Changed

- New application ID `io.github.sununtouch.vapocontrol` instead of `sunny.app.sb.vapo` (inbox/vapo-app#61,
  part of the F-Droid preparation #22). Android treats this as a new app: it is installed next to the old
  one. Move the data with Back up and restore, then set up widgets and the quick settings tile again.
  Namespace and Kotlin packages stay `sunny.app.sb.vapo`

## 0.61.0 - 2026-12-09

### Added

- Tour section **Settings** (inbox/vapo-app#59): where what is, in 13 steps on the demo Volcano. ⚙,
  the search, the control page group, then the pages Safety, Reminders and maintenance,
  Notifications and widgets, Back up and restore (each opened by the user and explained on its first
  card), and at the end the slider icon with the device sheet (the card stands inside the sheet).
  Only on its own in ⚙ → Start the tour, not part of the whole tour (it is reference knowledge, the
  whole tour has 26 steps already)

### Fixed

- Tour: a step that waits for a settings page or the device sheet to open counts the opening again
  after "back" (the page was still shown when the step began, so reopening it never counted)

## 0.60.1 - 2026-12-08

### Changed

- Workflow list: the record button is now as big as "New workflow" and labelled "Record" (tonal
  colour, red dot; only the dot in landscape), the small grey dot was easy to overlook

### Fixed

- Workflow list: with a device connected, the record button covered the start arrow (▾) of the last
  workflow (inbox/vapo-app#60). The room below the list now follows the measured height of the
  floating buttons (record + "New workflow", also at a big font) instead of a fixed 88 dp; the
  snackbar floats above both buttons
- Tour step "Start" (build a workflow): the list scrolls again once the buttons are measured, and a
  tour mark re-scrolls when the covered room below it changes, so the record button no longer sits
  inside the spotlight

## 0.60.0 - 2026-12-08

### Added

- Guided tour in sections (inbox/vapo-app#20, from the first-user test): **Basics**, **Measure a
  balloon** and **Build a workflow**. ⚙ → "Start the tour" offers the whole tour or one section; the
  card counts per section ("Build a workflow · 3 of 12") and a section's first step can skip to the next
- Section "Measure a balloon" (4 steps): open "Balloons…", measure a balloon on the demo device and name
  it, the safety margin (stop point, averaging), choose it for the pump
- Section "Build a workflow" (12 steps): workflows tab, new workflow, then the example heat to 180 °C
  and wait until reached · wait 5 s · fill the balloon and go to 200 °C halfway · wait for a tap;
  save, start it from the list and tap "Continue" in the dial's gap when the run waits
- When the tour created a practice balloon or workflow, its end (also "end tour" or ending an
  interrupted tour) asks whether to keep or remove them

### Changed

- "Skip" on the tour card is now "End tour" (next to "Skip section"); the offer and the welcome text
  name the three sections

### Fixed

- Tour targets in the workflow editor no longer end under the floating toolbar, also when the step
  settings grow (a new target change while pumping)

### Internal

- Tour engine: `TourSlot` puts the card into a bottom sheet (its own window, the overlay cannot draw
  there) and closes the sheet when the tour moves on; `LocalTourCoveredBottom` keeps marked elements
  above floating bars; a lazy list scrolls to a marked entry itself (workflow list)
- `app/Tutorial.kt`: `TutorialSection`, `TutorialView` (bar layout, balloon measured, own workflow),
  per-action detection with the step's entry state, `TutorialSettings` remembers section, practice
  balloons and workflow; new tests for sections, detection and what the tour created

## 0.59.0 - 2026-12-08

### Added

- Guided tour for first-time users (inbox/vapo-app#18, #19, #20): a spotlight tour over the real
  interface on the simulated demo Volcano (nothing gets hot, no device needed). Eleven steps: connect,
  dial, target row, heater, pump, workflow start, history, notification and widgets. Steps with an
  action wait for it and move on by themselves; "next", "back" and "skip" always work. Offered once
  on a fresh installation, startable any time in ⚙ → More → "Start the tour"; continues after the
  system ended the app; in German and English
- A real device that is connected when the tour starts is disconnected after a question and
  connected again at the end; the tour switches the demo device's heater and pump off when it ends
- While the tour runs, nothing is counted: no session in the history, no workflow run counter, no
  usage statistics

### Internal

- `ui/tour/TourOverlay.kt`: a small, app-independent spotlight engine (`Modifier.tourTarget(id)`,
  scrim with a hole, touch blockers around it, card placed below / above / beside the element,
  bring-into-view, live region for screen readers); the tour itself in `app/Tutorial.kt` (pure,
  tested) and `ui/Tutorial.kt`

## 0.58.0 - 2026-12-06

### Changed

- Control page condensed (#58, variant B "the dial as the centre"): the state is a short colored
  line inside the dial ("about 1 min to ready", "Pump · 18 s left") instead of a sentence above it
  (bar layout: the sentence below the bar); the connection line only shows while not connected; the
  target is one row − · quick temperatures · + (the ±5 buttons are gone); the workflows part of the
  Volcano card and the Venty's workflow card are gone, the start lives in the dial
- "Record your session" moved into the menu of the dial's start button, and is also a small button
  above "New workflow" in the workflows tab
- The run banner no longer shows on the control page while the dial start is on: the dial carries
  pause / continue, steps, cancel and the remote there (#55); other tabs keep it
- The button in the dial (start, and pause / continue / resume while a workflow runs) wears the
  ring's colors (#57): orange while heating, orange to cyan with heater and pump, cyan with the pump
  alone, with the ring's glow; flat in the accent while heater and pump are off

### Removed

- The setting "Workflows on the control page" (tiles / again / stages), together with that card

### Internal

- Usage counters for hits (`hose.hit`), pump bursts by place (`pump.burst.balloon` / `.hose`), card
  switches (`control.tab.*`) and recordings by place (`workflow.record.start.ring` / `.list`)
- A saved "workflows" card choice becomes "balloon" (design migration step 2)

## 0.57.0 - 2026-12-06

### Added

- Heater and pump as round symbol buttons left and right of the dial's gap (#56): outline when off,
  filled with a glow when on, the pump's auto-stop as a draining ring with seconds below; in one row
  with the start button in the bar layout (large font). They replace the big switches; ⚙ → Control
  page → "Switches at the dial" (on by default) brings the big switches back when off

## 0.56.0 - 2026-12-06

### Added

- Workflow start in the dial (#52): the gap at the bottom of the dial holds a split button with the
  last used workflow (arrow: the other start mode and the other favorites) and a line with favorite,
  starts and last run; while a workflow runs it becomes continue / pause / resume, the steps show as a
  segment ring inside the dial, with cancel and the remote control below. Switch in ⚙ → Control
  page, on by default
- The controls of the control page are locked while a workflow runs (dial, middle tap, stepper,
  quick temperatures, heat mode, heater, pump); "Unlock" allows changes for this run (#54)

### Fixed

- App icon shortcuts offer favorites first, then the most recently used workflows; before they took
  the first two of the list, so the most used favorite could be missing (#53)

## 0.55.4 - 2026-12-06

### Changed

- Sorting in Workflows and History is one chip with a menu (sort icon, chosen key, arrow) instead of
  one chip per key; filters and sorting now fit in one line
- Workflow tiles on the control page and the "again" card use the same filled start split button as
  the workflow list (the tiles show ▶ without the word)
- Keep screen on: the third option is called "While active", explained in a line below
- Landscape shows the round dial on the left when it has room for it (at least 180 dp); before, every
  phone in landscape got the bar

### Fixed

- The fold arrows of the history groups are named "Expand" / "Collapse" for screen readers
- A narrow control widget of a device that is not connected shows "Nicht verbunden" in body size
  instead of a large, cut "Nicht"
- The Volcano no longer shows a battery level in the device list: switching from the Venty to the
  Volcano could store the Venty's level on the Volcano for one frame
- While choosing sessions to compare, groups without stored curves say why they have no checkbox

## 0.55.3 - 2026-12-06

### Removed

- EmojiCompat start-up: the app no longer looks for a downloadable emoji font at Google's font
  provider on every start; the system emojis are used (Android 12+)

## 0.55.2 - 2026-12-06

### Fixed

- The automatic backup waits until the history and workflows are loaded; leaving the app right after
  a cold start could write the day's file with an empty history for a moment

## 0.55.1 - 2026-12-06

### Fixed

- Button pairs on the backup page and the usage statistics page are equally high; "Ordner wählen"
  no longer wraps into a taller button and "Wiederherstellen" no longer breaks inside the word

## 0.55.0 - 2026-12-06

### Added

- Steam strength slider (50–200 %) with a live preview under ⚙ → Appearance → Design

### Changed

- Steam in light mode shows clearly: a stronger shadow under the white wisps (it was almost invisible)

## 0.54.3 - 2026-12-06

### Fixed

- A device not seen in a scan since the app started (e.g. the Venty, connected from the list) is looked
  for briefly before the first connection attempt; before, two attempts by its bare address ran into the
  10 s timeout

## 0.54.2 - 2026-12-06

### Changed

- Shrink and optimize the release build with R8 (about 4.4 MB instead of 38 MB)

### Fixed

- Lint error in the quick settings tile (deprecated call on Android 12 and 13, now suppressed correctly)

## 0.54.1 - 2026-12-06

### Added

- Add GPL-3.0-or-later license, privacy policy and legal notes

## 0.54.0 - 2026-12-06

### Added

- Add automatic daily backup into a chosen folder

## 0.53.0 - 2026-12-06

### Added

- Add optional safety limits: target limit per device and heat watch

## 0.52.0 - 2026-12-06

### Changed

- Rework widgets, notification and tile: demo devices, honest empty states, heating bar

## 0.51.0 - 2026-12-06

### Changed

- Rebuild the device overview: devices list, device chip and sheet, signal in words

## 0.50.1 - 2026-12-06

### Fixed

- Reconnect right away when Bluetooth comes back on

## 0.50.0 - 2026-12-06

### Changed

- Rebuild the settings: own page with search, device sheet only for the device

## 0.49.0 - 2026-12-06

### Changed

- Rebuild the history tab: sessions, statistics, protocol and compare

## 0.48.1 - 2026-12-05

### Fixed

- Fix early "ready" while cooling, clipped lane labels and the QR hint

## 0.48.0 - 2026-12-05

### Changed

- Rebuild the workflow editor with a step list, floating toolbar and snapping

## 0.47.0 - 2026-12-05

### Changed

- Rebuild the workflows tab with step bars, split start and reasons

## 0.46.0 - 2026-12-05

### Changed

- Redesign the control page as a state sentence with grouped controls

## 0.45.0 - 2026-12-03

### Added

- Add the design system as the foundation of the UI redesign

## 0.44.1 - 2026-12-03

### Fixed

- Never drop unsaved work in the workflow editor

## 0.44.0 - 2026-12-03

### Changed

- Count app usage locally for the UI redesign

## 0.43.1 - 2026-12-02

### Fixed

- Retry ignored Volcano targets sooner and recheck them later

## 0.43.0 - 2026-11-21

### Changed

- Count maintenance by heat time, days or sessions and add a bong water reminder

## 0.42.0 - 2026-11-21

### Added

- Add a run log per session and verify target temperatures

## 0.41.1 - 2026-11-20

### Fixed

- Fix lost target changes in balloon workflows and screen-off while pumping

## 0.41.0 - 2026-11-10

### Added

- Add session notes and ratings

## 0.40.0 - 2026-11-10

### Changed

- Optimize the landscape orientation and add color palettes

## 0.39.0 - 2026-11-10

### Added

- Add maintenance reminders after heating hours

## 0.38.0 - 2026-11-10

### Added

- Add a full backup with restore

## 0.37.0 - 2026-11-10

### Changed

- Improve accessibility and add an optional steam animation

## 0.36.0 - 2026-11-10

### Changed

- Refine the sequencer: reorder, undo, ruler ticks and auto zoom

## 0.35.0 - 2026-11-10

### Changed

- Polish the widgets and add tabs, screen-on modes and a time ruler

## 0.34.0 - 2026-11-10

### Changed

- Rework the UI with vector icons and connected button groups

## 0.33.0 - 2026-11-10

### Added

- Add a sequencer view to the workflow editor

## 0.32.0 - 2026-11-10

### Added

- Add a remote control sheet for running workflows

## 0.31.1 - 2026-11-10

### Changed

- Rework the control page with a round dial and balloon/hose tabs

## 0.30.2 - 2026-11-09

### Changed

- Rework the widget binding, add a hose mode and a pump burst
- Clean up comments after removing the hit detection

## 0.28.0 - 2026-11-09

### Changed

- Offer "disconnect" in the notification and bring the island back

## 0.27.2 - 2026-11-09

### Added

- Add a comparison of sessions on one time axis

## 0.25.0 - 2026-11-09

### Changed

- Rework the statistics and the session list

## 0.24.0 - 2026-11-09

### Added

- Add a screen-on toggle, readable durations, a wait reminder and a pause option

## 0.23.0 - 2026-11-09

### Added

- Add balloon profiles with a pump auto-stop and a "fill balloon" step

## 0.22.1 - 2026-11-09

### Fixed

- Fix pump and wait steps running too long with the screen off

## 0.22.0 - 2026-11-06

### Added

- Add sharing and importing of workflows (file, clipboard, QR code)

## 0.21.0 - 2026-11-06

### Added

- Add repeat and "wait for tap" steps and pausing a running workflow

## 0.20.0 - 2026-11-06

### Added

- Add a quick settings tile for the heater

## 0.19.0 - 2026-11-06

### Changed

- Redesign the device cards with customizable badges

## 0.17.0 - 2026-11-06

### Added

- Add start modes for workflows: heater stays on, or off after a delay

## 0.16.0 - 2026-11-06

### Added

- Add a temperature history with sessions and statistics

## 0.14.0 - 2026-11-06

### Changed

- Rename devices and debounce the "temperature reached" notification

## 0.13.0 - 2026-11-05

### Added

- Add home screen widgets for control and favorites

## 0.12.0 - 2026-11-05

### Changed

- Rework the workflow views with favorites, locks, search and drag to reorder

### Fixed

- Stop showing a message for every automatic connection attempt

## 0.11.0 - 2026-11-05

### Added

- Add voice commands and app icon shortcuts

### Fixed

- Fix issues found in a review of today's changes

## 0.10.0 - 2026-11-05

### Added

- Add an app menu with about dialog and sorting for workflows
- Add a flame app icon and name the app "Vapo Control"
- Add short event notifications that fitness watches pass on

## 0.9.1 - 2026-11-05

### Added

- Add back navigation to the overview and faster reconnect attempts

## 0.9.0 - 2026-11-05

### Changed

- Show the control page before the connection stands and reconnect in the background

## 0.8.0 - 2026-11-04

### Added

- Add a start screen with remembered devices and a gear sheet without connection

## 0.7.3 - 2026-11-04

### Changed

- Keep target changes inside recorded pump steps and refine recording

## 0.6.1 - 2026-11-04

### Added

- Add a foreground service with control notification and hold-to-repeat buttons

## 0.5.2 - 2026-11-03

### Added

- Add backlog item: recording should not fragment pump phases

### Changed

- Switch Venty heat modes via verified transitions, hide countdown on keep-alive
- Move the keep-alive switch into the device settings card (no duplicate title)

### Fixed

- Fix controller init order

## 0.5.1 - 2026-11-03

### Changed

- Handle the Venty's missing current temperature and add a keep-alive

## 0.5.0 - 2026-11-03

### Added

- Add an app temperature unit and move device settings behind a gear

## 0.4.1 - 2026-11-03

### Changed

- Apply brightness live while dragging and show the unit switch as °C

## 0.4.0 - 2026-11-03

### Added

- Add device settings: auto-off, brightness, vibration, units, display

## 0.3.2 - 2026-11-03

### Fixed

- Stop reading the Volcano register back and merge split pump steps

## 0.3.0 - 2026-11-03

### Changed

- Read Volcano values back after writes and mirror the BLE log to logcat

## 0.2.0 - 2026-11-03

### Added

- Add a Kotlin Multiplatform app to control Storz & Bickel vaporizers
- Add recording mode and simulated demo devices

### Changed

- Make the app bilingual (English/German) and switch code comments to English

[1.0.0]: https://github.com/SunUntouch/vapo-app/releases/tag/v1.0.0
