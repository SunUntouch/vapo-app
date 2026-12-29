plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.kmp.library) apply false
    alias(libs.plugins.android.test) apply false
    alias(libs.plugins.baselineprofile) apply false
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.compose.multiplatform) apply false
    alias(libs.plugins.dokka) apply false
    alias(libs.plugins.detekt) apply false
}

// Static analysis in one call (inbox/vapo-app#76): ./gradlew detektAll
// The tasks WITH type resolution, one per compilation (the plain `detekt` tasks run without it and miss
// rules such as SuspendFunSwallowedCancellation, UnusedImport or UnsafeCallOnNullableType). commonMain is
// part of the Android and the desktop compilation, so its findings can show up twice in the reports.
// Rules: config/detekt/detekt.yml. Reports: <module>/build/reports/detekt/<task>.html
tasks.register("detektAll") {
    group = "verification"
    description = "Runs detekt with type resolution over all source sets of :shared and :androidApp"
    dependsOn(
        ":shared:detektMainAndroid",
        ":shared:detektMainDesktop",
        ":shared:detektTestDesktop",
        ":shared:detektManualDesktop",
        ":androidApp:detektDebug",
    )
}

// Resolved dependencies of every module for the vulnerability scan (inbox/vapo-app#174): ./gradlew dependencyLists
allprojects {
    apply(from = rootProject.file("gradle/dependency-lists.gradle.kts"))
}
