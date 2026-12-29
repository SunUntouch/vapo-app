import org.jetbrains.compose.desktop.application.dsl.TargetFormat

// Desktop app for Windows (inbox/vapo-app#31, #113) and Linux (#119): the shared app in a Compose Desktop
// window. Bluetooth on Windows goes through the .NET BLE helper (#114); Linux has no helper yet and runs
// with the demo devices only (BlueZ follows in #118).
//
// Run:        ./gradlew :desktopApp:run   (-PvapoDevTools for the developer tools)
// Installer:  ./gradlew :desktopApp:packageMsi -PvapoPackagingJdk=<folder of an OpenJDK>   (or packageExe; output in
//             desktopApp/build/compose/binaries)
// Linux:      ./gradlew :desktopApp:packageDeb   (or packageRpm; needs binutils, fakeroot, rpm, see docs/development.md)
// Own module instead of desktopMain in :shared, so the native Skia runtime stays out of :shared
// (its desktop target also serves the fast unit tests).
plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.multiplatform)
}

/** Version of the Android app (single source of truth: androidApp/build.gradle.kts). */
val appVersion: String = Regex("""versionName\s*=\s*"([^"]+)"""")
    .find(rootProject.file("androidApp/build.gradle.kts").readText())
    ?.groupValues?.get(1)
    ?: error("versionName not found in androidApp/build.gradle.kts")

/**
 * JDK whose runtime goes into the installer: `-PvapoPackagingJdk=<folder>`, else the one Gradle runs with. It must be under a
 * free license, [checkInstallerParts] looks (inbox/vapo-app#153).
 */
val packagingJdk: String = providers.gradleProperty("vapoPackagingJdk").orNull ?: System.getProperty("java.home")

kotlin {
    jvm {
        compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
    }

    sourceSets {
        jvmMain.dependencies {
            implementation(project(":shared"))
            // Native Skia runtime of this computer's OS (the package is built on the OS it is for)
            implementation(compose.desktop.currentOs)
            // Dispatchers.Main on the desktop (Swing event thread), used by MainScope()
            implementation(libs.kotlinx.coroutines.swing)
            implementation(libs.kotlinx.coroutines.core)
            // JSON lines of the BLE helper protocol (ble-helper/PROTOCOL.md)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.filekit.dialogs)
            // Calls into Windows (package `windows`): smallest window size, keep awake, bring the window to the front
            implementation(libs.jna.platform)
            implementation(libs.compose.runtime)
            implementation(libs.compose.foundation)
            implementation(libs.compose.ui)
            // Escape = back, in one row with the menus and sheets of Compose that close on Escape
            implementation(libs.compose.ui.backhandler)
            implementation(libs.compose.material3)
        }
        // ./gradlew :desktopApp:jvmTest  (BLE helper protocol against a fake helper over in-memory pipes, file import/export,
        // automatic backup, safety and reminder alerts)
        jvmTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
        }
    }
}

compose.desktop {
    application {
        mainClass = "sunny.app.sb.vapo.desktop.MainKt"
        javaHome = packagingJdk
        // Skiko and JNA load native libraries; without this, Java 24 and newer warn about it on the console
        jvmArgs += "--enable-native-access=ALL-UNNAMED"
        // Shown in the About dialog
        jvmArgs += "-Dvapo.version=$appVersion"
        // Developer tools (component gallery etc.): ./gradlew :desktopApp:run -PvapoDevTools
        if (providers.gradleProperty("vapoDevTools").isPresent)
            jvmArgs += "-Dvapo.devTools=true"

        nativeDistributions {
            // The .NET BLE helper (inbox/vapo-app#114), built by `dotnet publish` into ble-helper/publish.
            // Installed app: bundled as an app resource (windows folder), found via compose.application.resources.dir.
            appResourcesRootDir.set(layout.buildDirectory.dir("helperResources"))
            // Compose builds on each OS only that OS's formats (Msi/Exe on Windows, Deb/Rpm on Linux)
            targetFormats(TargetFormat.Msi, TargetFormat.Exe, TargetFormat.Deb, TargetFormat.Rpm)
            // Same name as on Android (manifest label, APP_NAME); the data folder stays %APPDATA%\Vapo
            packageName = "Vapo Control"
            packageVersion = appVersion
            description = "Control app for Storz & Bickel Volcano Hybrid and Venty"
            vendor = "SunUntouch"
            // From `./gradlew :desktopApp:suggestRuntimeModules` (22.12.2026). jdk.security.auth is needed by the
            // D-Bus connection of FileKit's dialogs on Linux (XDG desktop portal); harmless on Windows.
            modules("java.instrument", "jdk.security.auth", "jdk.unsupported")
            linux {
                iconFile.set(project.file("src/jvmMain/resources/icon.png"))
                // Package names on Linux: lower case, no spaces; the menu entry still says "Vapo Control"
                packageName = "vapo-control"
                // Same as vendor; no invented mail address
                debMaintainer = "SunUntouch"
                menuGroup = "Utility"
                appCategory = "Utility"
                shortcut = true
                rpmLicenseType = "GPL-3.0-or-later"
            }
            windows {
                iconFile.set(project.file("icon.ico"))
                // Start menu entry + desktop shortcut, user may choose the folder
                menu = true
                shortcut = true
                dirChooser = true
                // For all users into Program Files, with a UAC prompt (user decision 20.12.2026). The app
                // writes only to %APPDATA%\Vapo, so the read-only program folder is fine. A per-user install
                // combined with the folder choice failed with error 1303 when Program Files was picked.
                perUserInstall = false
                // Fixed, so a newer installer replaces the older installation instead of adding a second one
                upgradeUuid = "6f2b3c8e-4d1a-4e7b-9c35-2a8f0d6e1b74"
            }
        }
    }
}

/** The published helper (ble-helper/README.md: dotnet publish ... -o publish). */
val bleHelperExe = layout.projectDirectory.file("ble-helper/publish/VapoBleHelper.exe")

// Copies the helper into the app resources (windows = only in the Windows package). A missing helper is
// no error here: the app then runs with the demo devices only. Installers refuse it, see checkInstallerParts.
val copyBleHelper = tasks.register<Copy>("copyBleHelper") {
    from(bleHelperExe)
    into(layout.buildDirectory.dir("helperResources/windows"))
}

// License texts go into the package (common = on every OS), in the installation under app/resources
val copyLicenses = tasks.register<Copy>("copyLicenses") {
    from(rootProject.file("LICENSE")) { rename { "LICENSE.txt" } }
    from("THIRD-PARTY-NOTICES.txt")
    into(layout.buildDirectory.dir("helperResources/common"))
}
tasks.matching { it.name == "prepareAppResources" }.configureEach { dependsOn(copyBleHelper, copyLicenses) }

// An installer is passed on to others: no Java runtime whose license forbids that (Oracle's JDK only allows passing it on
// unmodified, the installer holds a cut-down one), and on Windows not without the Bluetooth helper (inbox/vapo-app#153)
val checkInstallerParts = tasks.register("checkInstallerParts") {
    val jdk = file(packagingJdk)
    val helper = bleHelperExe.asFile
    val needsHelper = System.getProperty("os.name").startsWith("Windows")
    doLast {
        val license = jdk.resolve("legal/java.base/LICENSE")
        if (!license.isFile || "GNU General Public License" !in license.readText())
            throw GradleException(
                "The installer needs an OpenJDK build (GPL with Classpath Exception), for example Eclipse Temurin; " +
                    "$jdk is not one. Pass its folder with -PvapoPackagingJdk=<folder>."
            )
        if (needsHelper && !helper.isFile)
            throw GradleException("$helper is missing, the app would have no Bluetooth. Build it first, see ble-helper/README.md.")
    }
}
val packageTasks = setOf("packageMsi", "packageExe", "packageDeb", "packageRpm")
tasks.matching { it.name in packageTasks }.configureEach { dependsOn(checkInstallerParts) }

// `run` from Gradle: point the app straight at the published helper
afterEvaluate {
    tasks.withType<JavaExec>().matching { it.name == "run" }.configureEach {
        systemProperty("vapo.bleHelper", bleHelperExe.asFile.absolutePath)
    }
}
