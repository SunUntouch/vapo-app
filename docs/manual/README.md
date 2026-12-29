# User manual / Benutzerhandbuch

Step-by-step guide for end users, one file per chapter, in two languages with the same content:

- English: [en/README.md](en/README.md)
- Deutsch: [de/README.md](de/README.md)

The app links here from ⚙ → **Help / Manual** (EN) / **Hilfe / Handbuch** (DE), choosing the folder
by the app language (`Strings.manualFolder`). The link only works for others once the repository is
public.

## Writing rules

- UI texts are quoted **in bold**, exactly as `shared/.../i18n/Strings.kt` has them (DE texts in the
  German manual, EN texts in the English one). When a text changes in the app, change it here too.
- Technical details stay in [features.md](../features.md) and [troubleshooting.md](../troubleshooting.md);
  the manual links there instead of repeating them.
- Both languages keep the same chapters, sections and screenshot placeholders.

## Screenshot placeholders

Each place where a screenshot helps has a placeholder, followed by the image link:

```markdown
<!-- screenshot: device-control-heating -->
![Alt text](../images/en/device-control-heating.png)
```

The images go into `docs/manual/images/<de|en>/` (decided 15.12.2026: one picture set per language, so
the German manual shows the German app and links `../images/de/`, the English manual links
`../images/en/`). Names are language-neutral and kebab-case and the same in both folders. All
screenshots use the **dark** theme and the default palette. Device states come from the demo devices
(⚙ device search → **Demo devices**) unless the table says otherwise.

The pictures marked **Desktop** are rendered by `./gradlew :shared:renderManualScreenshots` (see
[development.md](../development.md#manual-screenshots)); run it again after a UI change and commit the
new PNGs. Pictures marked **Emulator** show parts of Android itself (home screen, notification shade, quick
settings), which cannot be rendered on the desktop. `tools/store_screenshots.py` takes them on an emulator, together
with the screenshots for the stores (see [development.md](../development.md#store-pictures)).

| Name | Screen | State / demo data | Source |
|---|---|---|---|
| `tutorial-step-dial` | Guided tour over the control page (Basics section) | Tour card on the step that explains the dial; demo Volcano | Desktop |
| `settings-main` | ⚙ settings page | Top of the page: search field, Appearance, Control page, start of More | Desktop |
| `device-scan-results` | Device search (Add device) | Demo devices on, demo Volcano and demo Venty listed with signal bars | Desktop |
| `devices-list-connected` | Device tab, devices list | Two remembered devices: demo Volcano connected and heating to 190 °C, demo Venty disconnected with battery and "last seen" | Desktop |
| `device-control-disconnected` | Control page | Demo Volcano not connected: connection line with countdown and "Connect now", controls disabled | Desktop |
| `device-control-heating` | Control page | Demo Volcano connected, heater on, current ~150 °C, target 190 °C, state line "heating up" | Desktop |
| `device-control-ready` | Control page | Demo Volcano at 190 °C, ready, glowing ring, quick temperatures visible | Desktop |
| `balloon-measure` | Balloon sheet (Balloons…) | Measurement running ("Measuring – the pump is running") with the Full button | Desktop |
| `control-hose-tab` | Control page, Volcano activity card | Hose part chosen, draw counter at 3, temperature stairs on | Desktop |
| `device-sheet-settings` | Device settings sheet (slider icon) | Demo Volcano: auto-off, brightness, vibration, display unit, keep alive, device info | Desktop |
| `settings-safety` | ⚙ → More → Safety | Target limit on (210 °C), warning after 30 min on | Desktop |
| `workflows-list-cards` | Workflows tab | Card view with the Volcano example as a favorite; the Venty example is folded under "For other devices" | Desktop |
| `workflow-editor-lanes` | Workflow editor | Lanes view of the example "Balloon stairs" | Desktop |
| `workflow-running-dial` | Control page | Demo Volcano running "Balloon stairs": segment ring, step line, Pause, Remote, Cancel | Desktop |
| `workflow-remote-control` | Remote control sheet | Same run, pump step with countdown | Desktop |
| `history-sessions-list` | History → Sessions | Several demo sessions grouped under Today and Yesterday, with stars and one note | Desktop |
| `history-session-detail` | Session detail | One finished session: chart with current/target/pump/heater, key figures, 4 stars, note | Desktop |
| `history-compare` | Compare sessions | Three sessions aligned "From heater on", colors "Colorful" | Desktop |
| `history-statistics` | History → Statistics | Month view with key figure tiles and the calendar heat map | Desktop |
| `history-log` | History → Log | One day of entries (target sent/confirmed, heater, pump) | Desktop |
| `settings-reminders-maintenance` | ⚙ → More → Reminders and maintenance | Maintenance reminders on, suggested Volcano tasks with progress | Desktop |
| `maintenance-due-card` | Control page | Due maintenance card ("Change the water filter water") with Done | Desktop |
| `settings-notifications-widgets` | ⚙ → More → Notifications and widgets | Top of the page: notification switches, widgets entry, start of the shortcuts | Desktop |
| `widgets-home-screen` | Android home screen | Control widget (heating) and favorites widget, both bound to the demo Volcano, plain dark wallpaper | Emulator |
| `notification-control` | Notification shade | Control notification while heating: current → target, Lower / Higher / Heater off | Emulator |
| `quick-settings-tile` | Quick settings | Wide tile "Heater" in the on state, first in the quick settings ("on · … °C → 185 °C") | Emulator |
| `voice-control-message` | Control page | Voice control on, microphone visible, message 🎤 "185 degrees" | Desktop |
| `settings-backup` | ⚙ → More → Back up and restore | Automatic backup on, a folder chosen, last backup shown | Desktop |
