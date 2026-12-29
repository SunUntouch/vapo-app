# Vapo Control: notes for coding agents

App for Android and Windows that controls real vaporizers (Volcano Hybrid, Venty) over Bluetooth. They heat to more than
200 °C: a heater or pump that stays on, or a limit that is passed, is the worst bug there is. Kotlin Multiplatform,
Compose. Read `docs/architecture.md` before changing behaviour.

## Commands

JDK 17 or newer and the Android SDK (`ANDROID_HOME` or `local.properties`) are needed.

- Full check: `./gradlew detektAll :shared:desktopTest :androidApp:assembleDebug :androidApp:lintDebug :androidApp:checkReleasePermissions :desktopApp:jvmTest`,
  then `./gradlew :shared:uiSmokeTest` (all pages in edge states, takes minutes)
- One test class: `./gradlew :shared:desktopTest --tests "*SafetyLimitsTest"`
- After a change of dependencies: `./gradlew dependencyLists`, then `sh tools/scan-dependencies.sh` (needs `osv-scanner`)
- Bluetooth helper for Windows (C#, .NET 10 SDK): `dotnet test VapoBleHelper.slnx -m:1` in `desktopApp/ble-helper`

detekt and lint stay at zero findings, there are no baseline files. Use `detektAll`, plain `detekt` misses rules.

## Modules

- `shared`: almost all of the code, UI included. Which package may use which is in "Package borders" in
  `docs/architecture.md`, and `PackageBordersTest` checks it: `protocol`, `ble`, `device`, `workflow`, `storage` and
  `history` know neither `app` nor `ui`.
- `androidApp`, `desktopApp`: thin shells. `desktopApp/ble-helper` is a C# program, its contract is `PROTOCOL.md` there.

## Pitfalls

- Never send "heater off" or "pump off" to a device directly: `OwedOff.switchOff()` repeats it until the device reports
  off. Code that switches something on calls `OwedOff.takeOver()` first.
- The safety limit is kept twice: the devices clamp every target, and `SafetyWatch` corrects what was set on the device
  itself. Both are needed. The boost offsets of the Venty count towards the limit (`EffectiveTarget.kt`).
- The state comes back from the device. Do not show a command as done because it was sent.
- Measure durations with `realtimeMillis()`; the wall clock jumps, other clocks stop while the phone sleeps.
- Around suspend calls use `runCatchingCancellable`, plain `runCatching` swallows the cancellation.
- Stored files and backups are read by older and newer versions: see "Files of a newer app version" in
  `docs/architecture.md` before changing a stored class. `FrozenFormatTest` holds the files of 1.0.0, never change them. New safety limits belong into `SafetySettings`.
- Log only through `SystemLog`, without addresses. The app has no INTERNET permission, and a new permission fails the build.
- Every UI text exists in English and German (`i18n/Strings.kt`), in the words of the glossary in `docs/design-system.md`.
- Do not weaken a test to make it pass.

## Working here

- Test with the simulated devices (`sim/`, `commonTest/.../testing`) and virtual time, never with a real device on your own.
- Code, comments, docs and commit messages are in English. User-facing changes get a line in `CHANGELOG.md`.
- GitHub is only a mirror: never merge or push there. Rules for changes: `CONTRIBUTING.md`; builds, tests and tools:
  `docs/development.md`; Bluetooth format: `docs/protocol.md`.
- This repository is public: no private paths, host names, device addresses or personal data.
