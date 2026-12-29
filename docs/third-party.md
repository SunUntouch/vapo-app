# Third-party software and licenses

Vapo Control is licensed under the **GNU General Public License v3.0 or later**
(`GPL-3.0-or-later`, see [LICENSE](../LICENSE)). Everything the Android app bundles is under the
**Apache License 2.0**, which may be combined with GPLv3 code (the Free Software Foundation lists
Apache 2.0 as compatible with GPLv3, one way: Apache code may go into a GPLv3 work). The Windows app
adds a few libraries under the **MIT License**, which is GPLv3-compatible as well (see below).

Checked on 2026-12-06 with

```bash
./gradlew :androidApp:dependencies --configuration releaseRuntimeClasspath
```

The list below groups what that report shows for the Android release build. Versions are managed in
[gradle/libs.versions.toml](../gradle/libs.versions.toml); transitive versions may move with them.
Run the command again after dependency updates and add new groups here.

## Runtime dependencies of the Android app

| Group | What it is | License |
|---|---|---|
| `androidx.*` (activity, annotation, arch.core, autofill, collection, compose.*, concurrent, core, customview, emoji2, graphics, interpolator, lifecycle, navigationevent, profileinstaller, savedstate, startup, tracing, versionedparcelable, window) | Android Jetpack libraries | Apache-2.0 |
| `org.jetbrains.compose.*` (runtime, ui, foundation, animation, material, material3, material3.adaptive, annotation-internal) | Compose Multiplatform | Apache-2.0 |
| `org.jetbrains.androidx.*` (lifecycle, savedstate, window) | JetBrains builds of Jetpack libraries for Compose Multiplatform | Apache-2.0 |
| `org.jetbrains.kotlin:kotlin-stdlib` | Kotlin standard library | Apache-2.0 |
| `org.jetbrains.kotlinx:kotlinx-coroutines-*` | Coroutines | Apache-2.0 |
| `org.jetbrains.kotlinx:kotlinx-serialization-*` | JSON storage, backups, workflow exchange | Apache-2.0 |
| `org.jetbrains:annotations` | Nullability annotations | Apache-2.0 |
| `org.jspecify:jspecify` | Nullability annotations | Apache-2.0 |
| `com.google.guava:listenablefuture` (1.0, empty marker artifact) | Pulled in by androidx.concurrent | Apache-2.0 |
| `com.google.zxing:core` 3.4.1 | QR code generation | Apache-2.0 |
| `com.journeyapps:zxing-android-embedded` 4.3.0 | QR code scanner (adds the `CAMERA` permission, asked only when scanning) | Apache-2.0 |

No proprietary SDK, no analytics, no ads, no Google Play Services.

## Additional runtime dependencies of the Windows app

Checked on 2026-12-20 with `./gradlew :desktopApp:dependencies --configuration jvmRuntimeClasspath`.
Besides the Compose Multiplatform, Kotlin and kotlinx groups above (desktop builds of them), the
Windows app bundles:

| Group | What it is | License |
|---|---|---|
| `io.github.vinceglb:filekit-*` 0.17.1 | Native "open" and "save as" dialogs (Windows `IFileDialog`) for import/export (inbox/vapo-app#115) | MIT |
| `net.java.dev.jna:jna`, `jna-platform` 5.19.1 | Calls into Windows from the JVM, used by FileKit and by the desktop app itself (window size, sleep, second start) | Apache-2.0 OR LGPL-2.1-or-later (used under Apache-2.0) |
| `com.github.hypfvieh:dbus-java-*` 5.2.2 | Linux desktop portal dialogs of FileKit, unused on Windows | MIT |
| `org.slf4j:slf4j-api` 2.0.17 | Logging facade of dbus-java | MIT |

The installer also contains these parts (checked on 2026-12-24 in an installed app, inbox/vapo-app#153):

| Part | What it is | License |
|---|---|---|
| Java runtime, cut down with `jlink` from [Eclipse Temurin](https://adoptium.net) 25 | Runs the app | GPL-2.0 with the Classpath Exception (texts in `runtime/legal` of the installation) |
| [Skiko](https://github.com/JetBrains/skiko) with [Skia](https://skia.org) and [ICU](https://icu.unicode.org) | Draws the window | Apache-2.0, BSD-3-Clause, Unicode-3.0 |
| `org.jetbrains.runtime:jbr-api` | Interface to JetBrains' Java runtime, pulled in by Compose | Apache-2.0 |
| `VapoBleHelper.exe` | Bluetooth helper, built from this repository (`desktopApp/ble-helper`); includes the two parts below | GPL-3.0-or-later |
| [.NET](https://github.com/dotnet/runtime) 10 runtime and [C#/WinRT](https://github.com/microsoft/CsWinRT) | Runs the helper | MIT |
| `Microsoft.Windows.SDK.NET` | Describes the Bluetooth functions of Windows for .NET, calls into the operating system only | [Windows SDK license](https://aka.ms/WinSDKLicenseURL), not free software |

The build refuses to make an installer with a Java runtime that is not an OpenJDK build: Oracle's own JDK may only be passed on
unmodified. All license texts are in the installation (`app/resources/THIRD-PARTY-NOTICES.txt`), taken from
[desktopApp/THIRD-PARTY-NOTICES.txt](../desktopApp/THIRD-PARTY-NOTICES.txt).

## Copied into the source

| What | Where | License |
|---|---|---|
| [Material Symbols](https://github.com/google/material-design-icons) (Rounded, 24 px) by Google: only the path data of the icons in use | `shared/.../ui/VapoIcons.kt` | Apache-2.0 |
| HyperOS focus notification format (taken over from the author's own project smart-sunrise-v2) | `androidApp/.../service/HyperOsFocus.kt` | same author, GPL-3.0-or-later here |

The balloon icon, the device badges and the app icon are drawn for this app.

## Build tools (not shipped in the app)

Gradle, the Android Gradle Plugin, the Kotlin compiler, Dokka and the Compose compiler plugin are
used to build the app and are not part of the APK. The same holds for the baseline profile plugin and
the test-only module `:baselineprofile` (`androidx.benchmark` macrobenchmark, `androidx.test` UI Automator
and JUnit runner, all Apache-2.0); only `androidx.profileinstaller` (listed above) is in the app. The manual screenshot renderer
(source set `shared/src/desktopManual`) bundles static instances of
[Roboto](https://github.com/googlefonts/roboto-3-classic) v3.016 by The Roboto Project Authors
(SIL Open Font License 1.1, text in `shared/src/desktopManual/resources/fonts/roboto/OFL.txt`), made
with fontTools; they are used only to draw the manual and store pictures and are not in the APK. Apart from
these fonts and the pictures under `docs/` and `fastlane/`, the only binary in the repository is the
Gradle wrapper (`gradle/wrapper/gradle-wrapper.jar`, Apache-2.0).

## Credits in the app

⚙ → About names the bundled QR code libraries, the file dialogs of the Windows app and the icons
with their license, and the license of the app itself.
