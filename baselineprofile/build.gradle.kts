// Generates the baseline profile of :androidApp (inbox/vapo-app#72) and measures the startup time.
// Runs only on an emulator or device; nothing here takes part in assembleDebug or the unit tests.
// AGP 9 has Kotlin built in, so no separate kotlin-android plugin.
plugins {
    alias(libs.plugins.android.test)
    alias(libs.plugins.baselineprofile)
}

android {
    namespace = "sunny.app.sb.vapo.baselineprofile"
    compileSdk = 37

    defaultConfig {
        // Baseline profiles need API 28+, the app itself starts at 31
        minSdk = 31
        targetSdk = 37
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    targetProjectPath = ":androidApp"
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

baselineProfile {
    // The device that runs the journeys is the one connected (emulator or phone): no Gradle-managed
    // device, so no system image download in the build
    useConnectedDevices = true
}

dependencies {
    implementation(libs.androidx.test.ext.junit)
    implementation(libs.androidx.test.uiautomator)
    implementation(libs.androidx.benchmark.macro.junit4)
}
