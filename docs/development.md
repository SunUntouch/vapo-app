# Development

Building, running without hardware, developer tools, tests and versions.

## Quick start

### Requirements

- **JDK 17+** (tested with JDK 23; alternatively Gradle/Android Studio bring their own JBR)
- **Android SDK** with platform 37, path in `local.properties` (`sdk.dir=…`, not checked in)
- Android device with **Android 12 (API 31)** or newer and Bluetooth LE, or an emulator (see below)
- Optional: [OSV-Scanner](https://google.github.io/osv-scanner/) for the [vulnerability scan](#dependencies-with-known-vulnerabilities),
  [gitleaks](https://github.com/gitleaks/gitleaks) for the [secret scan](#secret-scan-before-a-commit)
- Optional: Python 3.10+ with `bleak` for the [developer tools](#developer-tools)

### Build & install

```powershell
# Build the debug APK
.\gradlew.bat :androidApp:assembleDebug

# Install on a connected phone (USB debugging on)
.\gradlew.bat :androidApp:installDebug
# or directly:
adb install -r androidApp\build\outputs\apk\debug\androidApp-debug.apk

# Unit tests (run on the JVM, no phone needed)
.\gradlew.bat :shared:desktopTest
```

The APK ends up in `androidApp/build/outputs/apk/debug/androidApp-debug.apk`.

> **Xiaomi / HyperOS / MIUI:** `adb install` fails with `INSTALL_FAILED_USER_RESTRICTED` while
> **"Install via USB"** is off in the developer options (requires a Xiaomi account login), or when the
> confirmation prompt on the phone is not accepted in time. Alternatively copy the APK to the phone
> and open it there:
> `adb push androidApp\build\outputs\apk\debug\androidApp-debug.apk /sdcard/Download/vapo-debug.apk`

### Release build (R8)

The release build is shrunk and optimized with R8 (`isMinifyEnabled`, `isShrinkResources`); the
libraries bring their own keep rules; `androidApp/proguard-rules.pro` keeps file names and line numbers for
readable stack traces and holds one rule for reproducible builds. Without a key the APK is unsigned, which is
what F-Droid and CI build:

```bash
./gradlew :androidApp:assembleRelease
# -> androidApp/build/outputs/apk/release/androidApp-release-unsigned.apk (about 4.9 MB; debug: about 38 MB)
# The R8 mapping for stack traces: androidApp/build/outputs/mapping/release/mapping.txt
```

**Signing.** The key and its passwords never enter the repository. Gradle reads them from a properties file
outside of it; the path comes from the Gradle property `vapoSigningProperties` or the environment variable
`VAPO_SIGNING_PROPERTIES`:

```properties
# release-signing.properties: write paths with /, a relative storeFile counts from this file
storeFile=vapo-release.p12
storePassword=...
keyAlias=...
keyPassword=...
```

```bash
./gradlew --no-configuration-cache :androidApp:assembleRelease -PvapoSigningProperties=/path/to/release-signing.properties
# -> androidApp/build/outputs/apk/release/androidApp-release.apk
```

A path that leads nowhere, a missing value or a file inside the repository stops the build instead of giving an
unsigned APK. `--no-configuration-cache` keeps the passwords out of the cache in `.gradle/`. Sign with Gradle and
not with `apksigner` from build-tools 35 or newer: F-Droid cannot copy those signatures onto its own build.

### Debug and release side by side

A debug build is an app of its own: ID `io.github.sununtouch.vapocontrol.debug`, name "Vapo Debug". It stands
beside the release with its own data, permissions, widgets and tile. Three things to know:

- Both can remember the same vaporizer, but the device accepts one connection at a time: disconnect in one app first.
- Give the debug app its own folder for automatic backups. Both write the same file names.
- Both offer to open and receive workflow files; the name in the list tells them apart.

`-PvapoDebugInPlace` builds the debug app with the ID and name of the release. It updates a debug build that was
installed before the suffix existed (up to 0.62) and keeps its data. The release cannot update such a
build, because it is signed with another key: first update in place with this build and create the backup in it (one made by
0.62 lacks the usage statistics), then uninstall, install the release and restore with "Replace".

```bash
./gradlew :androidApp:assembleDebug                       # Vapo Debug, beside the release
./gradlew :androidApp:assembleDebug -PvapoDebugInPlace    # updates an old debug build in place
```

### Reproducible build

F-Droid can only publish the APK with our signature if its own build of the same source gives the same bytes
(inbox/vapo-app#66, #120).
`sh tools/check-reproducible.sh` builds `:androidApp:assembleRelease` twice (clean, `--rerun-tasks`,
no build cache), keeps both APKs in `build/repro/` and compares them; on a difference it lists the
entries that differ (and runs `diffoscope` if installed). Exit 0 = identical. Another number of builds:
`RUNS=5 sh tools/check-reproducible.sh`. Extra arguments go to Gradle, e.g. `--no-parallel --max-workers=1`.
It takes several minutes per build, so it is not part of CI or the night run.

Result for 1.0.0 on 24.12.2026 (AGP 9.5.0, R8 9.5): every build of the same commit had the same bytes, 4,891,763
of them (4.9 MB, unsigned). Compared were builds on Windows (JDK 23), on Linux in F-Droid's build server image (JDK 21), one
of them with a single worker, and a real `fdroid build` with F-Droid's scanner, which found no problem. The signature
of a Windows APK signed by Gradle with a test key fits the Linux build, copied the way F-Droid does it. Not covered:
F-Droid's own server, the real key, and thread timing in R8 that did not show up in these runs.

What keeps it that way:

- **Build the release from a fresh clone at the tag**, not from a git worktree. AGP writes the commit into
  `META-INF/version-control-info.textproto`, and in a worktree it writes an error there instead.
- **LF everywhere** (`.gitattributes`). Today no text file goes into the APK unchanged, so even a checkout with CRLF gives the
  same bytes; a file in `res/raw` or `assets` would change that.
- **The R8 rule for `emitAbort`** in `proguard-rules.pro` fixes a choice that R8 otherwise makes by thread timing.
- **Version and signing in `androidApp/build.gradle.kts` stay in their simple form.** F-Droid reads the version from the
  text and deletes the signing block before it builds.

F-Droid builds only `:androidApp`. The desktop module is configured along with it but not built, and its .NET helper has no
binaries in the repository.

**Store texts** (F-Droid reads them from the repository): `fastlane/metadata/android/en-US/` and
`de-DE/` with `title.txt` (≤ 50 characters), `short_description.txt` (≤ 80), `full_description.txt`
(≤ 4000, simple HTML such as `<b>` allowed) and `changelogs/<versionCode>.txt` (≤ 500) for every
release. The 512 px store icon `images/icon.png` (same file in both languages) is rendered from the
adaptive launcher icon (`ic_launcher_background.xml` + `ic_launcher_foreground.xml`, middle 72 dp of the
108 dp canvas, no mask) with `python3 tools/render_store_icon.py`; it uses only the Python standard
library, and a second run gives an identical file. Run it again after changing the launcher icon.
Screenshots (`images/phoneScreenshots/`) and the feature graphic: [Store pictures](#store-pictures).

### Release tags

F-Droid finds updates through Git tags (`UpdateCheckMode: Tags`), so every release gets an
**annotated** tag `v<versionName>` (e.g. `v1.0.0`) on the commit where that version is complete:

1. `versionName` and `versionCode` in `androidApp/build.gradle.kts`, the only place that holds the version. The code is
   `major * 10000 + minor * 100 + patch` (1.2.3 = 10203). The desktop app, its installer and F-Droid read the version from
   there. The task `checkVersion`, part of every build of the app, fails when code and name do not fit.
2. The section `## [<versionName>]` in `CHANGELOG.md` and
   `fastlane/metadata/android/*/changelogs/<versionCode>.txt` in both languages.
3. `sh tools/check-release.sh` says what is still missing and prints the tag command.

```bash
sh tools/check-release.sh
git tag -a v1.0.0 -m "Vapo Control v1.0.0"
git push origin v1.0.0
```

The versions before 1.0.0 were developed in a private repository; their commits and tags are not public.

### First start

1. Open the app and grant the Bluetooth permission ("Nearby devices").
2. If Bluetooth is off, the app offers to switch it on.
3. Switch the device on. It appears in the list; a tap connects.

The app does not need a location permission (`BLUETOOTH_SCAN` with `neverForLocation`).

## Trying it without hardware

**Demo devices:** at the bottom of the device search, switch on *Demo devices*. A simulated Volcano and
Venty appear (`DEMO:VOLCANO`, `DEMO:VENTY`). They speak the **real byte protocol** (same
characteristics, frames, notify/poll behavior), so the real `VolcanoDevice`/`VentyDevice` code runs
unchanged against them. Their temperature follows a simple model (heating 5 °C/s, cooling 1 °C/s, faster
than real). Perfect for trying workflows and the recording mode without anything getting hot.

**Emulator:** an AVD with API 31+ works (the emulator has virtual Bluetooth, so the Bluetooth gate
passes; real devices are of course not reachable). Headless start and control via adb:

```powershell
# start without window (AVDs in %ANDROID_AVD_HOME%)
Start-Process emulator -ArgumentList '-avd','Test_Android12','-no-window','-no-audio','-no-boot-anim' -WindowStyle Hidden
adb -s emulator-5554 install -r androidApp\build\outputs\apk\debug\androidApp-debug.apk
adb -s emulator-5554 shell pm grant io.github.sununtouch.vapocontrol.debug android.permission.BLUETOOTH_SCAN
adb -s emulator-5554 shell pm grant io.github.sununtouch.vapocontrol.debug android.permission.BLUETOOTH_CONNECT
adb -s emulator-5554 shell cmd uimode night yes          # dark mode
adb -s emulator-5554 shell screencap -p /sdcard/s.png; adb -s emulator-5554 pull /sdcard/s.png
```

**Windows desktop app** (module `desktopApp`, inbox/vapo-app#31): the same app in a Compose Desktop
window. Bluetooth goes through a small .NET helper (`desktopApp/ble-helper`, protocol in its
`PROTOCOL.md`, #114); build it first with the commands in its README. Without the helper the app runs
with the demo devices only (always on).

```powershell
.\gradlew.bat :desktopApp:run                       # start the app
.\gradlew.bat :desktopApp:run -PvapoDevTools        # with the developer tools (component gallery) and a detailed console
                                                     # (stack traces, lines of the Bluetooth helper; without it neither, #143)
.\gradlew.bat :desktopApp:packageMsi "-PvapoPackagingJdk=C:\path\to\jdk-25"   # installer -> desktopApp\build\compose\binaries\main\msi
.\gradlew.bat :desktopApp:jvmTest                   # BLE protocol + file import/export tests
```

Data lives in `%APPDATA%\Vapo\data` on Windows (same JSON files as on Android; `-Dvapo.dataDir=<folder>`
points it elsewhere; Linux: see below); window size and position are kept in `%APPDATA%\Vapo\window.json`.
`%APPDATA%\Vapo\data.lock` lets only one app run per data folder; the lock belongs to the process, so a file left over after
a crash does no harm. With another `vapo.dataDir` a development build runs beside the installed app. Escape works like
the Android back gesture. The version comes from `androidApp/build.gradle.kts`.

The installer contains a cut-down Java runtime of the JDK given with `-PvapoPackagingJdk` (otherwise the one Gradle runs with).
Use the current [Eclipse Temurin](https://adoptium.net) 25: the build refuses a JDK that is not an OpenJDK build, because
Oracle's own may not be passed on cut down, and it refuses to go on without the Bluetooth helper. Build both anew for every
release, they bring the security updates of Java and .NET (inbox/vapo-app#153).

The installer ("Vapo Control", same name as on Android) installs for all users into
`C:\Program Files\Vapo Control` (UAC prompt); the data folder keeps its short name `Vapo`. With the same
version number Windows does not replace an older installation reliably: uninstall it first, or raise
the version.

### Linux build

The same desktop app also builds for Linux (inbox/vapo-app#119), as `.deb` (Debian, Ubuntu) and `.rpm`
(Fedora, openSUSE). Compose packages only for the OS it runs on, so build these on a Linux machine. There
is no Bluetooth on Linux yet (BlueZ follows in #118): the app runs with the demo devices only. Open and
save dialogs go through the XDG desktop portal (D-Bus), which every common desktop provides.

```bash
sudo apt install binutils fakeroot rpm     # jlink needs objcopy (binutils); fakeroot for .deb, rpm for .rpm
./gradlew :desktopApp:run                  # start the app
./gradlew :desktopApp:packageDeb           # -> desktopApp/build/compose/binaries/main/deb/vapo-control_*.deb
./gradlew :desktopApp:packageRpm           # -> desktopApp/build/compose/binaries/main/rpm/vapo-control-*.rpm
./gradlew :desktopApp:jvmTest              # tests
sudo apt install ./desktopApp/build/compose/binaries/main/deb/vapo-control_*.deb
```

The package is called `vapo-control` (Linux package names are lower case without spaces); the menu entry
(category Utility) still says "Vapo Control". Data lives in `$XDG_DATA_HOME/vapo/data`, without that
variable in `~/.local/share/vapo/data`; an already existing `~/.vapo/data` (the earlier fallback) keeps
being used, so no data is left behind. `window.json` lies beside `data`, as on Windows.

**Do not build while a device test runs with `:desktopApp:run`.** That task loads classes lazily from
the build folder; any build in between (tests, detekt, compile) overwrites them and the running app
fails with `NoClassDefFoundError`, for example before switching the pump off (a balloon overfilled,
inbox/vapo-app#115). Test with real devices on the installed app.

## Developer tools

### API documentation (Dokka)

```powershell
.\gradlew.bat :shared:dokkaGenerate
```

Builds an HTML site from the KDoc comments (`/** … */`, `[name]` links) of all `shared` code
(common, Android, desktop) into `shared/build/dokka/html/index.html`, with a link from every
declaration to its source on GitHub. The output stays in `build/` and is not committed.

### Layout previews in window sizes

```powershell
.\gradlew.bat :shared:renderLayoutPreviews
# only some sizes or pages
.\gradlew.bat :shared:renderLayoutPreviews -PlayoutSizes=400x640,2000x1100 -PmanualShots=settings-main
```

Renders the control page, the history and the settings with the same harness as the manual
screenshots, but in desktop window sizes (default 400 × 640, 480 × 900, 1280 × 800 and 2000 × 1100 dp
at density 1), dark and light, German and English, into `shared/build/layout-previews/`. For checking
layout changes for big and small windows (inbox/vapo-app#117); not committed, not part of any check.

### Manual screenshots

```powershell
.\gradlew.bat :shared:renderManualScreenshots
# only some pictures, plus small 40 % previews for a quick look
.\gradlew.bat :shared:renderManualScreenshots -PmanualShots=settings-main,history-log -PmanualPreview=C:\Temp\preview
```

Renders the app screens of the [user manual](manual/README.md) headless (Compose Desktop, offscreen
Skia) into `docs/manual/images/de/` and `docs/manual/images/en/`: dark theme, phone portrait 412 × 915 dp
at density 2.625 (1082 × 2402 px). The harness lives in its own source set `shared/src/desktopManual`
(compilation `manual` of the desktop target), so the app never sees it or its dependencies (Compose UI
test, Skiko runtime; `desktopTest` has both too, for its gesture tests). Each picture is a scripted
scenario in `ManualShots.kt`:
the demo devices run on a virtual-time coroutine scheduler, the history comes from fixed example
sessions (`DemoHistory.kt`), the Compose clock is advanced by hand, and the task pins the wall clock
with `-Dvapo.fixedNow` (read only by `Clock.desktop.kt`) and `-Duser.timezone=Europe/Berlin`. Text is
drawn with a bundled Roboto (`desktopManual/resources/fonts/roboto/`, `ManualFonts.kt`) instead of the
OS's sans-serif font (Segoe UI on Windows, Noto Sans on Linux), so the pictures look like the phone and
are the same on every computer; only glyphs Roboto lacks (arrows, check marks, emoji) still come from
the system fallback fonts. Two runs give byte-identical files, also after `tools/shrink_png.py` (see below). The task is not part of `check` or the night-run check; run it after UI
changes and commit the new PNGs. Pictures of Android system surfaces (widgets, notification, quick
settings tile) need an emulator, see the next section; the table in `docs/manual/README.md` marks them.

### Store pictures

`tools/store_screenshots.py` takes the store screenshots (`fastlane/.../images/phoneScreenshots/`) and the three manual
pictures that show Android itself, German and English, dark, on an emulator (inbox/vapo-app#25, #65):

```bash
./gradlew :shared:exportDemoData                      # demo sessions, workflows and devices -> shared/build/demo-data/
./gradlew :androidApp:assembleRelease -PvapoSigningProperties=...   # a debug build is called "Vapo Debug"
emulator -avd <name> -read-only -no-snapshot-save -port 5582 -gpu host
python tools/store_screenshots.py emulator-5582 --apk androidApp/build/outputs/apk/release/androidApp-release.apk
```

- The emulator image must allow `adb root` (one without Google Play); made and tested with Android 17. Start it `-read-only`: the script
  replaces the data of the app, empties the home screen and changes language, clock, wallpaper and quick settings.
  It refuses a real phone.
- The demo data come from `ExportDemoData.kt`: the same sessions as in the manual pictures plus a few workflows and a
  balloon, stored by the app's own repositories. The clock stands at 14 March 2026, 18:30, like in the manual.
- Without a window the emulator draws in software by default; that crashed in about half of the restarts of Android which the change
  of language needs, hence `-gpu host`. After a crash go on with `--locale` and `--only`.
- `--only control,widgets` takes some of the pictures, `--raw <folder>` also keeps all of them uncropped.
- The script does not run twice into the same bytes (temperatures move on): commit only what really changed.

`tools/store_frames.py` puts the plain screenshots into a frame with a headline, for a store that wants that (Google
Play refuses pictures more than twice as high as wide).

`tools/store-art/graphic.html` is the editable source of the feature graphic (`featureGraphic.png`, 1024 x 500) and of
the social preview for GitHub (`docs/images/social-preview.png`, 1280 x 640; it is uploaded by hand under Settings >
General > Social preview). `python tools/store-art/render_store_art.py` renders them with Chrome, `--all <folder>` renders every
variant. Only own drawings, the app's own look and the Roboto font of the manual pictures: no logo, product photo or
name styling of Storz & Bickel.

Before a commit, make new pictures of the manual and the stores small (about a third of the size, no visible loss); files that
are small already stay as they are:

```bash
uv run --no-project --with pillow --with imagequant --with pyoxipng python tools/shrink_png.py
```

On a Linux machine without a desktop, Skiko needs `libGL.so.1` (package `libgl1`) even for offscreen
rendering, also for `:shared:desktopTest`.

### `tools/ble_dump.py`: BLE explorer for the PC

Reads devices directly from the Windows PC. Ideal for investigating the protocol without building the
app. Sends **read requests only** and changes nothing on the device.

```powershell
pip install bleak

python tools/ble_dump.py scan                       # devices nearby (S&B devices marked)
python tools/ble_dump.py dump  <ADDRESS>            # all services/characteristics + values
python tools/ble_dump.py watch <ADDRESS> [seconds]  # record notifications live
```

`scan` prints the address of each device, for example `C1:23:45:67:89:AB`.

> A device can only hold **one** BLE connection at a time. Disconnect the app before testing on the PC
> (and vice versa).

## Static analysis

```powershell
.\gradlew.bat detektAll                    # detekt with type resolution, all modules
.\gradlew.bat :androidApp:lintDebug        # Android lint, includes the code of :shared
```

Both must stay at **zero findings**; CI and the night-run check run them, and there are no baseline files.
A new finding is fixed, or the rule is tuned in [`config/detekt/detekt.yml`](../config/detekt/detekt.yml)
with a reason, or (one place) suppressed next to the code with `@Suppress` and a comment. Lint runs with
`warningsAsErrors` (`androidApp/build.gradle.kts`); only the "newer version available" checks are off, and the checks that read the Google Play SDK
Index over the network or compare with the newest API level (`OutdatedLibrary`, `PlaySdkIndex*`, `RiskyLibrary`,
`OldTargetApi`) are informational, so a build cannot turn red on a day without a commit.

- Use `detektAll`, not the plain `detekt` task: that one runs without type resolution and misses rules such as
  `SuspendFunSwallowedCancellation`. Reports: `<module>/build/reports/detekt/`.
- detekt **2.0.0-alpha.7** with [compose-rules](https://mrmans0n.github.io/compose-rules/) 0.6.10 is pinned
  on purpose: the stable 1.23 cannot read Kotlin 2.4 / AGP 9, later alphas need a newer Kotlin. Raise both
  together only.

### Permissions

```powershell
.\gradlew.bat :androidApp:checkReleasePermissions   # also part of :androidApp:check, CI and the night run
```

Compares the permissions of the **merged release manifest** (what the manifest merger builds from our
manifest and those of all libraries) with [`androidApp/permissions-allowlist.txt`](../androidApp/permissions-allowlist.txt):
`<uses-permission>` and `<uses-permission-sdk-23>` with their `usesPermissionFlags` and `maxSdkVersion`. A
permission that is new or whose attributes changed (for example `BLUETOOTH_SCAN` without `neverForLocation`)
fails the build; an allowlist entry the manifest no longer has is only a warning. When it fails, find the
source in `androidApp/build/intermediates/manifest_merge_blame_file/release/`, then either add the permission
to the allowlist with a comment on why (and to [privacy.md](privacy.md)), or drop it with
`tools:node="remove"` in the app manifest. The task is a self-contained section at the end of
`androidApp/build.gradle.kts`, reads the manifest via the AGP artifacts API and needs neither R8 nor signing.

### Dependencies with known vulnerabilities

```bash
./gradlew dependencyLists && sh tools/scan-dependencies.sh
```

Looks up the resolved Gradle dependencies, transitive ones included, in the [OSV database](https://osv.dev/). `dependencyLists`
writes them to `build/dependency-lists/` in the format of Gradle's lock files, because
[OSV-Scanner](https://google.github.io/osv-scanner/) reads neither build scripts nor the version catalog
([`gradle/dependency-lists.gradle.kts`](../gradle/dependency-lists.gradle.kts)). The lists are not committed. There are two:

- **shipped:** what goes into the APK and the desktop installer. A finding fails the scan and the CI run.
- **build:** plugins, compilers, lint and tests. Findings are only shown, malicious packages (`MAL-…`) fail.

For a finding in `shipped`, raise the library that brings the package along (`./gradlew :androidApp:dependencyInsight
--configuration releaseRuntimeClasspath --dependency <name>`, for the desktop app `:desktopApp` and `jvmRuntimeClasspath`).
If there is no fixed version and the app does not use the affected code, ignore that one ID with a reason and an
end date in an [`osv-scanner.toml`](https://google.github.io/osv-scanner/configuration/) and pass it with `--config` in the script.

Not covered: the runtimes inside the Windows installer. Java comes from the JDK that packages it, .NET from the SDK that
publishes the Bluetooth helper, so use the newest patch of both for a release. CI runs on Linux and therefore looks up the
Linux package of the native Skia library, in the same version as the one for Windows.

### Secret scan before a commit

CI scans every push for secrets, but a push is public at once. A hook looks at the staged changes before that. It needs
[gitleaks](https://github.com/gitleaks/gitleaks#installing) on the PATH and is installed once per clone, in Git Bash or on
Linux, in the root folder:

```bash
hook="$(git rev-parse --git-path hooks)/pre-commit"
cp -i tools/git-hooks/pre-commit "$hook" && chmod +x "$hook"
```

`cp -i` asks before it replaces a `pre-commit` hook of your own; answer no then and call `tools/git-hooks/pre-commit` from
yours. Other hooks such as `pre-push` keep working. Do not point `core.hooksPath` at the folder instead, that would switch them
off. Worktrees of the clone share the hook. It is a copy: repeat the commands when the file changes.

The hook stops the commit when it finds something, and also when gitleaks is missing. `git commit --no-verify` skips it
once. A false alarm gets the comment `gitleaks:allow` on its line.

## Tests

```powershell
.\gradlew.bat :shared:desktopTest
```

The tests of `:shared` (`commonTest` plus, in `desktopTest`, the ones that need the JVM or a headless Compose scene) and of the desktop app
(`:desktopApp:jvmTest`) run on the JVM without phone or device. The Bluetooth helper has its own
[C# tests](../desktopApp/ble-helper/README.md#commands).

| Test class | Checks |
|------------|--------|
| `ProtocolTest` | parsers and frame building against **real captures** of the own devices |
| `GattOperationQueueTest` | order of Bluetooth operations on Android, against a fake stack that refuses while busy: a cancelled write does not block the switch-off, cancelled waiting ones are never sent, foreign and late answers do not count, no answer or a refusal ends the connection |
| `DeviceTest` | Volcano/Venty against a fake BLE connection: init, notifications, polling, commands, target refresh, polling stop on disconnect |
| `DemoDevicesTest` | the real device classes against the **simulators**: Volcano runs the balloon workflow, Venty heats with boost and reports ready, Venty reaches every heat mode despite the real device's quirk |
| `DeviceSettingsTest` | settings write formats (register `+0x10000` rule, u16, Venty `0x06`/settings mask, auto-off countdown) and round trips against the simulators |
| `WorkflowRunnerTest` | workflows with virtual time: order, **fixed end times** (slow BLE writes or a sleeping phone do not lengthen a pump step; due target changes are not lost), pump off on cancel, time limit, connection loss, replacement, temperature clamping, waiting for the ready flag without a current temperature (Venty) |
| `BalloonDuringTest` | target changes while a balloon fills: last started second and changes behind the end still sent (after the pump stops), proportional move on a new balloon time, repair of stored workflows, a change switches the heater on, cancel sends nothing late, screen mode "active" counts the pump |
| `WorkflowRecorderTest` | recording conversion (waits, wait-until-reached, merged taps, target change while pumping, heater off splits a pump, boost, dropped final heater-off) and **record → replay** yields the same commands |
| `WorkflowFlowControlTest` | repeat steps unrolled into the execution plan, "wait for tap", pause and continue (pump off while paused) |
| `WorkflowExchangeTest` | share format round trip, personal state removed, new ids, plain lists and single workflows accepted, junk rejected |
| `QrTest` | a workflow survives QR code generation and scanning (ZXing decoder) |
| `SessionRecorderTest` | sessions start/end with idle time and grace period, samples, markers and run log events |
| `RunLogTest` | run log with times, an ignored target is written again, gives up after three writes, the check does not lengthen the pump, a manual change is not overwritten, a short confirm time retries soon, the recheck finds the target or writes a dropped one again, pause/resume, switched off collects nothing, bounded buffer |
| `UsageTrackerTest` | screen visits with time and quick exits, background stops the screen time and saves, a drag counts once, switched off counts nothing, settings diffed by path without device data, export and reload, reset |
| `SessionNoteTest` | rating and note survive a save |
| `BackupTest` | full backup round trip, a workflow export is no backup, restore keeps this phone's widgets |
| `AutoBackupTest` | automatic backup: only the newest files of this app stay, calendar days, one write per day unless the content changed, "back up now", an interrupted, half-written or empty file repaired the same day, empty and leftover temporary files neither counted nor kept, failures reported, the folder stays on this phone, a newer backup version is refused |
| `NewerVersionTest` | files of a newer app version: a "1.1" backup, workflows with unknown steps, safety limits that are not understood are always reported, local files after a downgrade |
| `FileReadingTest` | opened files over 32 MB, cut-off files, too little memory, a connection that breaks |
| `HistorySyncTest` | sync through the shared folder: both sides end up equal and then rest, deletions from before switching on never travel, copies with the first sync, balloon times stay per device, the same file is read once, errors only on the page |
| `SyncConflictTest` | what the sync keeps when both devices changed something: clocks minutes or years apart in both directions, star, lock, rating and content changed on different devices, edited here and deleted there, files from an older app, demo sessions, random runs with both devices ending up equal |
| `SyncUndoTest` | undoing the deletion of a session before and after the sync ran, with changes on the other device, in both directions and with wrong clocks |
| `SyncFilesTest` | the files of the sync: half curves are completed, backups dated in the future, a clock that is days behind is noticed |
| `WorkflowSaveEditTest` | saving in the editor after a new version arrived: the edits become a copy, a deleted workflow comes back |
| `MaintenanceTest` | task due after the interval, counts only this device's heating time after "done", sessions and calendar days (also "whole history" from the first session), old tasks load as heating hours, suggestions add only what is missing (filter water) |
| `TimelineTest` | sequencer lanes: steps in order, balloon and wait-for-tap, balloon target changes above the balloon |
| `SnapTest` | dragged times snap to the grid and to block ends, stay within their limits |
| `ColumnReorderTest` | when a dragged editor row takes a neighbour's place, no swapping back, chosen step follows a move |
| `TempChartDataTest` | chart data: smoothing, time window, target steps |
| `BalloonTest` | balloon mean and stop point, linked steps follow a new measurement, imports link by name, the balloon step pumps to the millisecond, manual pump auto-stop, measuring incl. the 3-minute limit |
| `StatsDataTest` | week/month/year/all periods incl. the turn of the year, heating time per day and hour (also over midnight and for old sessions), list groups and sorting, key figures kept while old curves are deleted, comparison alignment, fading and color modes |
| `HoseTest` | stairs with limit, hit countdown + event, pump burst, idle switch-off pushed back by a hit |
| `FormatTest` | readable durations, long recorded pauses turned into "wait for tap" |
| `ReadyDebouncerTest` | one "temperature reached" for the last target after the quiet time |
| `HsvTest` | color wheel conversions (HSV ↔ ARGB, hex) |
| `WorkflowRepositoryTest` | JSON storage of all step types, defaults, broken/old files, settings, locks, favorites, undo, run statistics |
| `WorkflowSortingTest` | sort keys incl. language rules (Collator) and direction |
| `VoiceCommandTest` | spoken commands in German and English (temperatures, steps, switches, workflow names) |
| `VapoControllerTest` | recording auto-stop when the heater goes off (on/off), background reconnect with preset target and reconnect after a drop (quiet automatic attempts, a message only for "connect now"), against the demo Volcano |
| `ControllerOrderTest` | the whole way of the controller with times, line by line (connects, writes, disconnects, every value of its flows): connecting again, Bluetooth off, leaving a device with a workflow or timers, end of the app, tour, waiting wish, recording, search, run log |
| `WorkflowEditorStateTest` | unsaved changes counted per field and by step edit distance, a recording is always unsaved, saving keeps favorite and lock set meanwhile, the saved instance state restores the edits |
| `ControlStatusTest` | texts and buttons of the control notification: heating, Venty without current temperature in °F, heater off, running workflow, not connected |
| `HeatProgressTest` | heating bar of the notification: from the start temperature to the target, a new target starts a new way up, none while off or cooling, a moving bar without a current temperature |
| `SafetyTest` | safety limits: limit per device with model defaults, boost counts towards the limit, targets clamped, a too-high target on the device written back, Venty boost lowers the target, warning after the time without operation (an operation starts it anew), switch-off after the grace time, "keep heating", quiet when off |
| `VentyModeSwitchTest` | Venty mode switches of two writes against wishes that come up in between, at every moment: "off" in the app and at the device, another mode, a target, a lost write, a reconnect; asserts on what the simulator does |
| `SafetyBoostRefusedTest` | boost modes and offsets that cannot keep the target limit: refused in the app and in workflows, left when chosen on the device or after lowering the limit, boost to normal without passing superboost; "heat to" waits for what the limit allows |
| `WidgetChoicesTest` | demo devices in the widget pickers only while switched on, a widget bound to a demo device keeps it, why a favorites widget is empty |
| `DevicesListTest` | signal in words, calendar days (also across the end of daylight saving time), the "disconnected · battery · last seen" line |
| `I18nTest` | language selection, number formats, °F conversion and texts, both languages produce complete text |
| `ThemeTest` | color math, **WCAG contrasts** of all generated schemes |
| `DesignSystemTest` | status color harmonization and contrast, muted selection color, palette migration, group corners, capped font size, dial look per device state, wanted vs. reported value, sort direction |
| `GlossaryTest` | (`desktopTest`) no text breaks the glossary |
| `BleLogTest` | debug log: repetitions, polls, capacity, decorator |
| `BytesTest` | little-endian byte helpers (`u8` … `u32le`, `u32leBytes`), ASCII extraction, Storz & Bickel UUIDs |
| `ProtocolEncodingTest` | every Volcano/Venty write frame clamps its value (target, boost offsets, auto-off, brightness), short or foreign answers are rejected |
| `SafetyLimitsTest` | boost offset per heat mode, effective and limited target (whole degrees, never below the minimum), device maximum and default limits |
| `WorkflowFailureTest` | a failed BLE write ends the run as failed and still switches the heater off, `dismiss`, run counting (not during the tour), swapping workflows |
| `VapoControllerVoiceTest` | spoken commands on the demo Volcano: heater, target, pump, "stop" cancels the workflow and the pump, unknown speech changes nothing |
| `ControlStatusNoTempTest` | control notification before the first temperature arrives |
| `HeatIndexCompareTest` | heat index with broken keys and half-open ranges, comparison hues (golden angle) and day/week/month groups |
| `NumberFormatTest` | number + unit with a narrow no-break space, one-decimal and short number formats incl. negatives |
| `TargetGestureTest` | (`desktopTest`, headless Compose) touches on the temperature ring and bar: tap and drag set the target, a scroll swipe, a cancelled gesture, a lock or a changed range mid-drag and the button in the gap do not |
| `TourNextTest`, `TourDoingTest`, `TourSettingsTest`, `TourInterruptionTest`, `TourStartTest` | (`desktopTest`, headless Compose; common part `TourApp`, `TourWalk`) walk the whole guided tour through the real interface in several looks (°C/°F, phone, landscape, PC, 200 % font, big switches): with "Next" alone, by doing what each step says, and with a turned phone, the end of the app a real device or "Back" in between, and starting it with an open editor or a waiting recording; at every step nothing behind the dimming can be used by a screen reader, the keyboard or a finger. A new control on a page of the tour without `Modifier.behindTour()` fails here |
| `TutorialLeavesDeviceTest` | the guided tour goes on with its demo device while a real one is active: it ends like the user's "disconnect" (same bytes, also with refused, lost and dropped switch-offs), and it is not left when its heater or pump would stay on |
| `RingStartTest` | (`desktopTest`, headless Compose) double taps on the workflow button in the dial's gap and in the remote control, "cancel" works at once, a drag does not cross over to another device |
| `SequencerGestureTest` | (`desktopTest`, headless Compose) the lane editor follows a changed target device and window width |
| `PackageBordersTest` | (`desktopTest`) which package of `shared` may use which other one, against the table "Package borders" in [architecture.md](architecture.md); a new package or direction needs an entry in both |
| `WallClockUseTest` | (`desktopTest`) everything that measures a length (pump, heater, warnings) uses `realtimeMillis()`; the few places in the shared code that may use the wall clock are listed there, a new one is added with its reason |
| `FileTextStoreTest` | (`desktopTest`) file store: write via a temporary file, overwrite, delete, folders are not files, a locked file is an error and not a missing file |
| `LoadGuardTest` | changes made before a repository has loaded are applied to the loaded data, an unreadable file is never written, unknown settings delete no curves |
| `SaveQueueTest` | a failed save is repeated, told once and never replaces a newer one; order of the writes, cancelling is no failure |
| `DesktopAppStartTest` | (`desktopApp`) start of the whole app in a scratch folder: first start, `settings.json` locked by another program, no BLE helper, closing during a workflow |
| `AppCloserTest` | (`desktopApp`) closing the window: order of the parts, the question about the heater, not confirmed switch-offs, parts that hang or fail, end by the system |
| `InstanceLockTest`, `KeepAwakeTest`, `WindowInputTest` | (`desktopApp`) one app per data folder (also after a killed process), when the PC stays awake, smallest window size per scaling, held Escape key |
| `WindowsBlePlatformTest`, `BleHelperSupervisorTest` | (`desktopApp`) the helper protocol against a fake helper: requests, lost links, failed disconnect, end and restart of the helper, reconnecting through the real controller |

Test helpers `FakeBleConnection` and `FakeVaporizer` live in `commonTest/…/testing/Fakes.kt`; `ControllerTrace` (same
folder) runs the controller with simulated devices and lists everything it does in order.
New findings from `ble_dump.py` or the raw Bluetooth data (History → Log → ⋮) are best turned
into a test case right away.

### Files of released versions

`shared/src/desktopTest/resources/formats/<version>` holds files exactly as that release wrote them: the data folder, backups,
shared workflows and an interrupted restore, with invented data. (`window.json` of the PC app is in the same folder of
`desktopApp/src/jvmTest/resources`.) `FrozenFormatTest` reads them with the current code and compares every value.

- These files are never changed. If the test is red, the code no longer reads what users have stored: fix the code, or migrate
  the value on purpose and change what the test expects.
- A new field with a default needs nothing here. A release that stores something new or in another way gets a folder of its own,
  written by the code of that release; the [README](../shared/src/desktopTest/resources/formats/README.md) there says how.
  The older folders stay.
- `BrokenImportTest` and `RandomAnswersTest` feed damaged files and random Bluetooth answers with fixed seeds. A failure names
  the round or the bytes to repeat it.

### Test coverage

```powershell
.\gradlew.bat :shared:koverHtmlReportDesktop :shared:koverXmlReportDesktop
```

[Kover](https://github.com/Kotlin/kotlinx-kover) measures the desktop JVM tests (`desktopTest`, run
automatically by the report tasks). The HTML report lands in `shared/build/reports/kover/htmlDesktop/index.html`,
the XML report (JaCoCo format) in `shared/build/reports/kover/reportDesktop.xml`. Use the `Desktop` tasks:
the plain `koverHtmlReport` also lists the Android-only sources, which no JVM test runs. The `ui` packages,
serializers and Composable singletons are left out. There is no coverage threshold; the report is for
information only and never fails the build.

### UI smoke test

```powershell
.\gradlew.bat :shared:uiSmokeTest
# only some cases (page or page/state) and variants
.\gradlew.bat :shared:uiSmokeTest -PsmokeCases=history,settings/pages-and-back -PsmokeVariants=base,w320
```

Builds the pages of the whole app offscreen in edge states, with the same scaffolding as the manual
screenshots (`desktopManual`: `ManualApp`, `ShotScope`, `render`), and fails on an exception, a page that
does not show or a broken back. No picture comparison, no reference images. The cases live in
`shared/src/desktopManual/.../manual/UiSmokeTest.kt` (`smokeCases()`): nothing there (no devices,
sessions, workflows, balloons), connection lost while a page, sheet or dialog is open, sessions without
curve / with one sample / of length 0, one session in statistics and comparison, an entry deleted while
it is open, workflows with no or 100 steps, a very long name or a deleted balloon, 2 000 sessions. Every
case runs in six variants (`smokeVariants`): German dark 412 dp (`base`), English light, 320 dp and
1 200 dp wide, font size 200 %, °F.

The report `shared/build/ui-smoke/report.md` lists failures, skipped cases and, from the `base` variant,
tappable elements without text or description or smaller than 48 dp (information only, never red).
A found bug is not fixed in the test: the case gets a `skip` reason and stays in the list until the bug
is fixed. Not part of `desktopTest` (about five minutes); CI runs it in its own
step. On Linux Skia needs `libGL.so.1` (package `libgl1`) even for offscreen rendering;
`.nachtlauf-pruefung` unpacks it into a cache folder where it is missing.

## CI

GitHub Actions checks every push to `main`. All actions are pinned to a commit, the downloaded scanners (gitleaks, OSV-Scanner) to a version and checksum:

| Workflow | Runs | What it does |
|----------|------|--------------|
| [`ci.yml`](../.github/workflows/ci.yml) | push to `main`, pull requests, not for changes only in `docs/**` (except `architecture.md`, a test reads it), `*.md` or `fastlane/**`; every Monday also without a change | Job `build`: the same tasks as the night-run check: `detektAll :shared:desktopTest :androidApp:assembleDebug :androidApp:lintDebug :androidApp:checkReleasePermissions :desktopApp:jvmTest` on JDK 17 (Temurin), with the Gradle cache of `setup-java` and a check of `gradle-wrapper.jar` against the official checksum. Not `gradle/actions/setup-gradle`: since v6 its caching is proprietary. Installs Android platform 37 via `sdkmanager` if the runner lacks it. Job `release-build`: `:androidApp:assembleRelease` with R8, unsigned. |
| [`dependencies.yml`](../.github/workflows/dependencies.yml) | push to `main` and pull requests that change a build script, `gradle/**` or the scan; every Monday | [Vulnerability scan](#dependencies-with-known-vulnerabilities) of the Gradle dependencies. The findings in `build` are in the summary of the run. A new advisory shows on Monday and does not turn unrelated pull requests red. |
| [`ble-helper.yml`](../.github/workflows/ble-helper.yml) | push to `main` and pull requests that change `desktopApp/ble-helper/**`; every Monday | On Windows: `dotnet restore` (a NuGet package with a known vulnerability fails), `dotnet test`, `dotnet format --verify-no-changes`. |
| [`secrets.yml`](../.github/workflows/secrets.yml) | every push and pull request, no path filter | gitleaks (fixed version, sha256-checked) over the whole git history; a finding turns the run red. Rotate a leaked credential, deleting it is not enough. |

A failed Monday run opens the issue "Weekly run failed: <workflow>" or comments on the open one
([`report-weekly-failure.yml`](../.github/workflows/report-weekly-failure.yml)). A new workflow with a schedule has to call it too.

A newer push to the same branch cancels the running build. When `ci.yml` fails, the test reports (`shared/build/reports/tests/`, JUnit XML)
and the lint report (`lint-results-debug.*`) are attached to the run as the artifact **reports**
(run page, "Artifacts", kept 14 days).

There is no Dependabot configuration: the repository on GitHub is a mirror, and every sync removes branches that exist only
there, together with their pull requests. Dependabot alerts only cover NuGet and the actions: GitHub's dependency graph
reads no Gradle files, "0 alerts" says nothing about Kotlin or Compose. For those there is `dependencies.yml`. Updates come with the maintenance round, once a quarter.

## Baseline profile

A baseline profile lists the classes and methods the app needs right after the start, so Android
compiles them ahead of time instead of interpreting them on the first launches (faster first start,
inbox/vapo-app#66, #72). The parts:

- `:baselineprofile` (a `com.android.test` module) holds the generator `BaselineProfileGenerator` with
  the startup journey (`StartupJourney.kt`: start → demo devices on → demo Volcano → control page →
  history tab) and the macrobenchmark `StartupBenchmark` (cold/warm start, with and without profile).
  It only uses the demo devices, so no real Bluetooth device is needed.
- `:androidApp` applies the plugin `androidx.baselineprofile` (consumer) and ships
  `androidx.profileinstaller`, which installs the profile on phones that do not get it from the Play
  Store (F-Droid, GitHub APK).
- Nothing of this runs in `assembleDebug`, the unit tests or `.nachtlauf-pruefung`: generating the
  profile needs an emulator or device and is started by hand.

**Emulator only, no phone connected:** the generator installs its own release build of the app and removes it afterwards, which
would delete the data of an installed Vapo Control. Leave the signing properties unset for it.

**Generate** (emulator running, API 33+ recommended, any language; one device connected):

```bash
./gradlew :androidApp:generateBaselineProfile
```

The plugin builds the `nonMinifiedRelease` variant of the app and the generator, runs the journey,
pulls the result and writes it to `androidApp/src/release/generated/baselineProfiles/baseline-prof.txt`
(and `startup-prof.txt`). These files are committed; the release build compiles them into
`assets/dexopt/baseline.prof` in the APK, so F-Droid's build server needs no emulator.

**Measure** the effect (same emulator; numbers from an emulator only compare the modes, they are not
real phone timings):

```bash
./gradlew :baselineprofile:connectedBenchmarkReleaseAndroidTest
# -> baselineprofile/build/outputs/connected_android_test_additional_output/
```

**When to generate again:** after larger changes to what runs at start (start screen, device search,
control page, history, navigation), after Compose/Kotlin/AGP upgrades, and before a release when
the last profile is old. A stale profile does no harm, it just helps less.

**State for 1.0:** the app has no profile of its own yet. The APK still holds `baseline.prof` and `baseline.profm` (11 KB
together), made from the profiles that Compose and other libraries bring along; they speed up the first start and came out
the same in all builds. The plugin changes nothing in the APK as long as no profile is committed.

**Reproducibility:** F-Droid's documentation says that `baseline.prof` is sometimes not reproducible and suggests, among other
things, to switch it off ([Reproducible Builds](https://f-droid.org/en/docs/Reproducible_Builds/), read on 24.12.2026).
Committing an own profile changes the file, so run the comparison above again, on Windows and Linux.

## Night runs

Small, well-specified tasks can run unattended at night in a throwaway copy of a sandbox VM (the
infrastructure is private and not part of this repository). After each run the sandbox executes
[`.nachtlauf-pruefung`](../.nachtlauf-pruefung) from `main`: detekt, tests, debug build, Android lint, the permission allowlist check and the desktop app tests. The result
comes back as a `nacht/…` branch for review; nothing is merged automatically. Gradle runs as `sh ./gradlew`
there, because the wrapper is not marked executable in the repository.

## Tech & versions

| Component             | Version |
|-----------------------|---------|
| Kotlin                | 2.4.21 |
| Android Gradle Plugin | 9.5.0 (KMP plugin `com.android.kotlin.multiplatform.library`) |
| Gradle                | 9.8.2 |
| Compose Multiplatform | 1.12.2 (Material 3 and adaptive navigation suite: 1.12.0-alpha03) |
| kotlinx.coroutines    | 1.11.0 |
| kotlinx.serialization | 1.12.0 (JSON) |
| Dokka                 | 2.3.0 (API docs) |
| Kover                 | 0.9.11 (test coverage, build tool only) |
| Android               | minSdk 31, target/compileSdk 37 |
| JVM target            | 17 |
| ZXing core            | 3.4.1 (QR code generation, Android + desktop) |
| ZXing Android Embedded| 4.3.0 (QR code scanner, Android) |
| profileinstaller      | 1.4.1 (installs the baseline profile, Android) |
| Baseline profile / Macrobenchmark | 1.5.0 (`androidx.baselineprofile`, build tool and `:baselineprofile` only) |

All versions are managed centrally in [gradle/libs.versions.toml](../gradle/libs.versions.toml).
