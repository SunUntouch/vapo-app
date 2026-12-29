plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kmp.library)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.compose.multiplatform)
    // API docs from the KDoc comments: ./gradlew :shared:dokkaGenerate -> shared/build/dokka/html
    alias(libs.plugins.dokka)
    // Test coverage of the desktop JVM tests: ./gradlew :shared:koverHtmlReport -> shared/build/reports/kover/html
    alias(libs.plugins.kover)
    // Static analysis: ./gradlew :shared:detekt, rules in config/detekt/detekt.yml (inbox/vapo-app#76)
    alias(libs.plugins.detekt)
}

kotlin {
    android {
        namespace = "sunny.app.sb.vapo.shared"
        compileSdk = 37
        minSdk = 31
        compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
    }

    // Desktop (Windows). Currently for fast unit tests of the protocol logic;
    // later the Windows BLE binding + desktop app will be added here.
    jvm("desktop") {
        compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
        // Renders the screens of the user manual as PNG (source set desktopManual, inbox/vapo-app#70).
        // Its own compilation, so desktopTest stays fast and the native Skia runtime stays out of
        // desktopMain. Run it with :shared:renderManualScreenshots.
        compilations.create("manual") {
            associateWith(this@jvm.compilations.getByName("main"))
        }
    }

    sourceSets {
        commonMain.dependencies {
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.compose.runtime)
            implementation(libs.compose.foundation)
            implementation(libs.compose.ui)
            implementation(libs.compose.material3)
            implementation(libs.compose.material3.navigation.suite)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
        }
        androidMain.dependencies {
            implementation(libs.kotlinx.coroutines.android)
            // QR code generation (platform side of util/Qr.kt)
            implementation(libs.zxing.core)
        }
        named("desktopMain") {
            dependencies {
                implementation(libs.zxing.core)
            }
        }
        named("desktopTest") {
            dependencies {
                // Touch gestures and buttons in a headless Compose scene (TargetGestureTest, RingStartTest,
                // SequencerGestureTest); needs the native Skia runtime of this computer's OS
                implementation(compose.desktop.currentOs)
                implementation(libs.compose.ui.test)
            }
        }
        named("desktopManual") {
            dependencies {
                // Native Skia runtime of this computer's OS (desktopMain has none, it needs no rendering)
                implementation(compose.desktop.currentOs)
                implementation(libs.compose.ui.test)
            }
        }
    }
}

// SystemLogCallsTest and PackageBordersTest read the sources of the modules: a change there has to run them again
tasks.named("desktopTest") {
    inputs.files(fileTree("src") { include("*Main/**/*.kt") }, fileTree("../androidApp/src/main"), fileTree("../desktopApp/src/jvmMain"))
        .withPropertyName("sourcesOfAllModules").withPathSensitivity(PathSensitivity.RELATIVE)
    // PackageBordersTest compares its table with the one in the docs
    inputs.file("../docs/architecture.md").withPropertyName("architectureDocs").withPathSensitivity(PathSensitivity.RELATIVE)
}

// Static analysis (detekt, inbox/vapo-app#76). Kotlin Multiplatform has no src/main/kotlin, so the whole
// src folder is analysed: all source sets, tests and the manual-screenshot renderer included.
detekt {
    buildUponDefaultConfig = true
    config.setFrom(rootProject.file("config/detekt/detekt.yml"))
    basePath.set(rootProject.projectDir)
    source.setFrom("src")
}

dependencies {
    detektPlugins(libs.detekt.compose.rules)
}

// API documentation (Dokka): one HTML site for common, Android and desktop code
dokka {
    moduleName.set("vapo-shared")
    dokkaSourceSets.configureEach {
        // Link each declaration to its source file in the repository
        sourceLink {
            localDirectory.set(file("src"))
            remoteUrl("https://github.com/SunUntouch/vapo-app/blob/main/shared/src")
            remoteLineSuffix.set("#L")
        }
        // Link kotlinx.coroutines types (StateFlow, Flow, ...) to their API docs;
        // stdlib, JDK and Android links are built into Dokka.
        externalDocumentationLinks.register("kotlinx.coroutines") {
            url("https://kotlinlang.org/api/kotlinx.coroutines/")
        }
    }
    // Android (AGP 9 KMP library) + desktop are both JVM targets, so Dokka infers "jvm" for
    // commonMain, but hands it the Kotlin metadata klibs as classpath. The JVM analysis cannot
    // read klibs, so every library type (even stdlib) became unresolved. Analyse it as common code.
    dokkaSourceSets.named("commonMain") {
        analysisPlatform.set(org.jetbrains.dokka.gradle.engine.parameters.KotlinPlatform.Common)
    }
}

// The walks through the guided tour (Tour...Test) take most of the time, one class per process: two processes
// need 170 s instead of 280 s, and 0.5 GB more memory at the peak (measured 24.12.2026).
tasks.named<Test>("desktopTest") {
    maxParallelForks = 2
}

// Test coverage (Kover). Measures the desktop JVM tests (desktopTest). UI code and generated code
// (Compose resources, serialization serializers) are left out of the report. No coverage threshold:
// the report is informational only, it does not fail the build.
kover {
    reports {
        filters {
            excludes {
                packages("sunny.app.sb.vapo.ui", "sunny.app.sb.vapo.ui.*")
                classes("*.generated.*", "*\$\$serializer", "*ComposableSingletons*")
                annotatedBy("androidx.compose.runtime.Composable")
            }
        }
    }
}

// Screenshots for the user manual (inbox/vapo-app#70): renders the app screens with the demo devices
// offscreen and writes docs/manual/images/<de|en>/<name>.png. Not part of desktopTest (slow).
// Fixed clock and time zone, so "Today", log times and dates are the same on every run.
val manualCompilation = kotlin.targets.getByName("desktop").compilations.getByName("manual")
tasks.register<JavaExec>("renderManualScreenshots") {
    group = "documentation"
    description = "Renders the user manual screenshots into docs/manual/images/<de|en>/"
    classpath(manualCompilation.output.allOutputs, manualCompilation.runtimeDependencyFiles)
    mainClass.set("sunny.app.sb.vapo.manual.RenderManualScreenshotsKt")
    // 2026-03-14 18:30 in Berlin (a Saturday, the demo sessions lie before it)
    systemProperty("vapo.fixedNow", "1773509400000")
    systemProperty("user.timezone", "Europe/Berlin")
    systemProperty("java.awt.headless", "true")
    // Only some pictures: -PmanualShots=settings-main,history-log
    providers.gradleProperty("manualShots").orNull?.let { systemProperty("vapo.manualShots", it) }
    // Small previews of all pictures into a folder: -PmanualPreview=/tmp/manual-preview
    providers.gradleProperty("manualPreview").orNull?.let { systemProperty("vapo.manualPreview", it) }
    args(rootProject.layout.projectDirectory.dir("docs/manual/images").asFile.absolutePath)
}

// The app's data files with the demo devices and sessions, for the pictures taken on an emulator
// (tools/store_screenshots.py, inbox/vapo-app#65): build/demo-data/<de|en>/. Same fixed clock as above.
tasks.register<JavaExec>("exportDemoData") {
    group = "documentation"
    description = "Writes the app's data files with demo data into build/demo-data/<de|en>/"
    classpath(manualCompilation.output.allOutputs, manualCompilation.runtimeDependencyFiles)
    mainClass.set("sunny.app.sb.vapo.manual.ExportDemoDataKt")
    systemProperty("vapo.fixedNow", "1773509400000")
    systemProperty("user.timezone", "Europe/Berlin")
    systemProperty("java.awt.headless", "true")
    args(layout.buildDirectory.dir("demo-data").get().asFile.absolutePath)
}

// UI smoke test (inbox/vapo-app#129): builds the pages in edge states and variants offscreen and fails
// on an exception, a missing page or a broken back. Not part of desktopTest (needs Skia, takes minutes).
// Report: build/ui-smoke/report.md. Only some: -PsmokeCases=history,settings/pages-and-back -PsmokeVariants=base
tasks.register<JavaExec>("uiSmokeTest") {
    group = "verification"
    description = "Builds the app pages in edge states offscreen (UI smoke test, report in build/ui-smoke/)"
    classpath(manualCompilation.output.allOutputs, manualCompilation.runtimeDependencyFiles)
    mainClass.set("sunny.app.sb.vapo.manual.UiSmokeTestKt")
    systemProperty("vapo.fixedNow", "1773509400000")
    systemProperty("user.timezone", "Europe/Berlin")
    systemProperty("java.awt.headless", "true")
    providers.gradleProperty("smokeCases").orNull?.let { systemProperty("vapo.smokeCases", it) }
    providers.gradleProperty("smokeVariants").orNull?.let { systemProperty("vapo.smokeVariants", it) }
    args(layout.buildDirectory.dir("ui-smoke").get().asFile.absolutePath)
}

// Layout previews in desktop window sizes (inbox/vapo-app#117), into build/layout-previews; not part
// of any check. Only some sizes or pictures: -PlayoutSizes=400x640,2000x1100 -PmanualShots=settings-main
tasks.register<JavaExec>("renderLayoutPreviews") {
    group = "documentation"
    description = "Renders a few pages in desktop window sizes into build/layout-previews/"
    classpath(manualCompilation.output.allOutputs, manualCompilation.runtimeDependencyFiles)
    mainClass.set("sunny.app.sb.vapo.manual.RenderLayoutPreviewsKt")
    systemProperty("vapo.fixedNow", "1773509400000")
    systemProperty("user.timezone", "Europe/Berlin")
    systemProperty("java.awt.headless", "true")
    providers.gradleProperty("layoutSizes").orNull?.let { systemProperty("vapo.layoutSizes", it) }
    providers.gradleProperty("manualShots").orNull?.let { systemProperty("vapo.manualShots", it) }
    args(layout.buildDirectory.dir("layout-previews").get().asFile.absolutePath)
}
