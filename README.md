# Vapo Control

A custom, fully adjustable Bluetooth LE controller for **Storz & Bickel** vaporizers (Volcano Hybrid
and Venty), as an alternative to the rather inflexible official web app. An app for **Android**, with a **preview for
Windows** that shares logic and UI, written in **Kotlin Multiplatform**, in **English and German**.

> ⚠️ **Unofficial project.** Not affiliated with Storz & Bickel GmbH. The BLE protocol is
> reverse-engineered (community sources and own captures). Use at your own risk. The devices heat up
> to more than 200 °C; only use the app while the device is in sight.

<p align="center">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/01_control.png" width="24%" alt="Control page: the dial at 190 °C, ready">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/02_balloon.png" width="24%" alt="Filling a balloon: the pump stops by itself after the measured time">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/05_editor.png" width="24%" alt="Workflow editor with lanes for temperature and pump">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/06_session.png" width="24%" alt="A saved session with its temperature curve">
</p>

## Contents

- [Supported devices](#supported-devices)
- [What it does](#what-it-does)
- [Install](#install)
- [Documentation](#documentation)
- [How it was made](#how-it-was-made)
- [Sources & thanks](#sources--thanks)
- [Support](#support)
- [License, privacy & safety](#license-privacy--safety)

---

## Supported devices

| Device             | Advertising name                | Status                              | Tested with           |
|--------------------|---------------------------------|-------------------------------------|-----------------------|
| **Volcano Hybrid** | `S&B VOLCANO H`                 | reading ✔, control ✔, settings ✔, workflows ✔ | firmware V01.03.00.00 |
| **Venty**          | `S&B VY…` (e.g. `S&B VY1AB2CD`) | reading ✔, control ✔, settings ✔ (no current temperature over BLE) | firmware V01.11 |
| Veazy              | –                               | same protocol as the Venty (according to the community), not wired up yet | – |

✔ = checked with the real devices (2026-11-03/04). A complete workflow (180 → 230 °C with pumping)
ran on the Volcano; on the Venty, target, heater, all heat modes, offsets, settings and the keep-alive
were confirmed.

### Wished-for devices

These vaporizers have Bluetooth too, and I would like to support them. I just do not own any of them, so nothing here is promised:

| Device | What is known (December 2026) |
|--------|-------------------------------|
| Storz & Bickel Crafty / Crafty+ | works with the official web app, other protocol than the Volcano and Venty |
| PAX 3 | the maker no longer offers an app; encrypted, but there are open source web clients |
| DaVinci IQ series (IQ, IQC, IQ Core, IQ2, IQ3) | works with the maker's web app |
| Firefly 2+ | works with the maker's web app |
| Puffco Peak Pro / Proxy (for concentrates) | works with the maker's app; there is an open source Python library |

The Mighty and Mighty+ are missing because they have no Bluetooth. Do you own one of these devices, or have an old one that
only gathers dust? [Here is how you can help](CONTRIBUTING.md).

## What it does

- **Control:** a round dial as the centre: target temperature on the ring, the state as a colored
  line inside, the last used workflow starts from its gap, heater and pump as round buttons beside
  it; one row − · quick temperatures · +; the Venty's boost modes.
- **Workflows:** command chains (heat to, pump, wait, fill balloon, repeat, wait for tap, notice),
  built in an editor with a step list or **recorded** while you use the device; favorites, locks,
  search, sharing as a file or QR code.
- **Volcano extras:** balloon profiles with an automatic pump stop, a hose mode with hit timer,
  counter and temperature stairs.
- **History:** every session with its temperature curve, statistics, a comparison of sessions,
  notes and ratings, maintenance reminders (e.g. water filter, screens).
- **Outside the app:** control notification (with the HyperOS island), home screen widgets, a quick
  settings tile, app icon shortcuts, voice commands, short notifications that smartwatches pass on.
- **Safety limits** (optional): highest target temperature per device, warning and switch-off after
  long heating without operation.
- **Backup:** everything in one file, optionally a daily automatic backup into a folder of your
  choice (e.g. straight into Nextcloud through the system folder picker).
- **Look:** Material 3, light and dark, color palettes or Material You, landscape layout, screen
  reader support.
- **Demo devices and a guided tour:** try everything without hardware; a short spotlight tour on the
  demo Volcano shows the basics, measuring a balloon and building a workflow (offered on the first
  start, any time in the settings, also section by section); a separate section walks through the
  settings.
- **Phone and PC** (optional): both apps can sync history and workflows through a shared folder.
- **Private:** no internet permission on the phone, no account, no tracking.

All details: **[docs/features.md](docs/features.md)**.

## Install

### Android

Android 12 or newer with Bluetooth LE.

1. Download `vapo-control-<version>.apk` from the [latest release](https://github.com/SunUntouch/vapo-app/releases/latest) and
   open it on the phone. Android asks once whether the browser may install apps.
2. For updates, [Obtainium](https://github.com/ImranR98/Obtainium) with this repository's URL reports and installs new
   releases. Without it, **About** → **Look for a new version** opens the latest release in the browser. The app itself has no
   internet access and cannot look for updates.

To check that an APK really comes from this project, compare its certificate with this SHA-256 fingerprint
(`apksigner verify --print-certs <file>.apk` prints it in lower case without colons):

```text
DA:18:96:C9:45:03:D5:93:07:C0:52:69:28:71:F4:29:FF:C7:99:1B:FD:4C:39:40:FA:DD:EC:D8:5C:EE:77:84
```

F-Droid is planned. Its rules ask for some months of public development first.

### Windows (preview)

Windows 11 or Windows 10 from version 2004 (64-bit) with Bluetooth LE. Download `vapo-control-<version>.msi` from the
[latest release](https://github.com/SunUntouch/vapo-app/releases/latest). The installer is not signed, so Windows warns about
an unknown publisher: **More info** → **Run anyway**.

It is a preview because it has seen far less real use than the Android app:

- Tested: one PC with Windows 11, the Volcano Hybrid and the Venty, in short sessions.
- Not tested with a real device: sessions over several hours, other Bluetooth adapters, Windows 10.
- Not available on the PC: widgets, quick settings tile, voice commands and control in the background. The app works while its
  window is open, and closing it switches the pump off and takes care of the heater.

### Build it yourself

JDK 17 or newer and the Android SDK:

```bash
./gradlew :androidApp:assembleDebug
```

This gives "Vapo Debug", an app of its own beside the released one. Everything else, also the Windows and Linux builds and the
Xiaomi install quirk: [docs/development.md](docs/development.md).

## Documentation

| Topic | Where |
|---|---|
| User manual, step by step (English / German) | [docs/manual/en](docs/manual/en/README.md) / [docs/manual/de](docs/manual/de/README.md) |
| Every feature in detail | [docs/features.md](docs/features.md) |
| Build, demo devices, developer tools, tests, versions | [docs/development.md](docs/development.md) |
| Project structure, architecture, localization | [docs/architecture.md](docs/architecture.md) |
| Bluetooth protocol of the devices | [docs/protocol.md](docs/protocol.md) |
| Design system (tokens, building blocks, wording) | [docs/design-system.md](docs/design-system.md) |
| Known quirks and troubleshooting | [docs/troubleshooting.md](docs/troubleshooting.md) |
| What is planned | [docs/roadmap.md](docs/roadmap.md), ideas in [docs/concepts.md](docs/concepts.md) |
| What changed | [CHANGELOG.md](CHANGELOG.md) |
| Privacy policy | [docs/privacy.md](docs/privacy.md) |
| Third-party licenses | [docs/third-party.md](docs/third-party.md) |
| Reporting bugs, wishes, contributing | [CONTRIBUTING.md](CONTRIBUTING.md) |
| Reporting a security problem | [SECURITY.md](SECURITY.md) |

---

## How it was made

Vapo Control is a private hobby project. I conceived and designed it, and the code was written together with Claude, an AI
assistant. I test it on my own phone and my own Windows PC, with a real Volcano Hybrid and a real Venty. Very actively, and
strictly for quality assurance, of course. 😁🍁

---

## Sources & thanks

The protocol is based on the work of the community and was checked against own captures:

- [reactive-volcano-app](https://github.com/firsttris/reactive-volcano-app), especially the [protocol docs](https://github.com/firsttris/reactive-volcano-app/blob/main/docs/protocol.md)
- [storz-rs](https://docs.rs/crate/storz-rs/latest) (Rust library)
- [storzandbickel-ble](https://pypi.org/project/storzandbickel-ble) (Python library)
- [sb-py](https://git.xythobuz.de/thomas/sb-py) (Pi Pico remote control for the Volcano)
- [bleak](https://github.com/hbldh/bleak) (cross-platform Python BLE library, used by `ble_dump.py`)

The app is built with Kotlin, the kotlinx libraries and
[Compose Multiplatform](https://github.com/JetBrains/compose-multiplatform) with Material 3 and its
adaptive navigation suite, all under the
[Apache License 2.0](https://www.apache.org/licenses/LICENSE-2.0).

Bundled third-party code (credited in the app under ⚙ → About):

- [ZXing](https://github.com/zxing/zxing) core 3.4.1, QR code generation,
  [Apache License 2.0](https://www.apache.org/licenses/LICENSE-2.0)
- [ZXing Android Embedded](https://github.com/journeyapps/zxing-android-embedded) 4.3.0, QR code scanner,
  [Apache License 2.0](https://www.apache.org/licenses/LICENSE-2.0); it adds the `CAMERA` permission,
  which is only requested when "Scan QR code" is used
- [FileKit](https://github.com/vinceglb/FileKit) 0.17.1, the file dialogs of the Windows app,
  [MIT License](https://opensource.org/license/mit), with
  [JNA](https://github.com/java-native-access/jna) ([Apache License 2.0](https://www.apache.org/licenses/LICENSE-2.0)
  option) and, unused on Windows, [dbus-java](https://github.com/hypfvieh/dbus-java) and
  [SLF4J](https://github.com/qos-ch/slf4j) (MIT); details in [docs/third-party.md](docs/third-party.md)
- [Material Symbols](https://github.com/google/material-design-icons) (Rounded, 24 px) by Google, the
  app's icons, [Apache License 2.0](https://www.apache.org/licenses/LICENSE-2.0); only the path data of
  the icons in use is copied into `VapoIcons.kt` (the balloon icon is drawn for this app)

"Storz & Bickel", "Volcano", "Venty" and "Veazy" are trademarks of Storz & Bickel GmbH. They are used
here only to name the compatible devices.

---

## Support

Vapo Control is and stays free, with no ads and no tracking. If you like it and want to chip in, you can
donate via [Liberapay](https://liberapay.com/SunUntouch). Entirely voluntary; the app works the same either way.

---

## License, privacy & safety

**License:** Vapo Control is free software under the **GNU General Public License v3.0 or later**
(`GPL-3.0-or-later`), see [LICENSE](LICENSE). You may use, study, share and change it; changed
versions you pass on stay under the same license. Everything the Android app bundles is under the
Apache License 2.0, which is compatible with GPLv3. The Windows app also brings a Java runtime (OpenJDK) and parts
under the MIT and BSD licenses; the full list with the check command is in [docs/third-party.md](docs/third-party.md).

**Privacy:** the Android app has no internet permission. There is no account, no analytics and no ads. Data leaves
the phone or PC only when you export, back up, sync or share it, and the published app itself writes no Bluetooth
data or addresses into the system log. Android's cloud backup is switched off for the
app (`res/xml/data_extraction_rules.xml`), a device-to-device transfer to a new phone still works.
Details and all permissions: [docs/privacy.md](docs/privacy.md) (English and German, linked in
⚙ → About). The build checks the permissions of the finished app, including those that
libraries add, against an allowlist ([`androidApp/permissions-allowlist.txt`](androidApp/permissions-allowlist.txt)).

**Safety:** a vaporizer is a heater. Never leave it heating unattended; use the app at your own
risk. Optional limits (highest target temperature, warning and switch-off after long heating without
operation) are under ⚙ → Safety.

**Trademarks:** see the end of [Sources & thanks](#sources--thanks). This is an unofficial hobby
project and must not look like an official app (name, icon, screenshots, texts).
