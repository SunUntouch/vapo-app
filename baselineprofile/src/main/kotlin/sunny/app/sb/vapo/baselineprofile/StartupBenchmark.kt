package sunny.app.sb.vapo.baselineprofile

import androidx.benchmark.macro.BaselineProfileMode
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Startup time of the app with and without the baseline profile, cold and warm (inbox/vapo-app#72).
 *
 * `None` = no ahead-of-time compilation at all (the worst case right after an install without
 * profile), `Partial(Require)` = compiled with the baseline profile as an install from F-Droid or
 * GitHub gets it through profileinstaller. Run on an emulator or device with
 * `./gradlew :baselineprofile:connectedBenchmarkReleaseAndroidTest`; results land in
 * `baselineprofile/build/outputs/connected_android_test_additional_output/`.
 * Numbers from an emulator only compare the two modes, they are not real phone timings.
 */
@RunWith(AndroidJUnit4::class)
class StartupBenchmark {
    @get:Rule
    val rule = MacrobenchmarkRule()

    @Test
    fun coldStartWithoutProfile() = startup(CompilationMode.None(), StartupMode.COLD)

    @Test
    fun coldStartWithProfile() = startup(CompilationMode.Partial(BaselineProfileMode.Require), StartupMode.COLD)

    @Test
    fun warmStartWithoutProfile() = startup(CompilationMode.None(), StartupMode.WARM)

    @Test
    fun warmStartWithProfile() = startup(CompilationMode.Partial(BaselineProfileMode.Require), StartupMode.WARM)

    private fun startup(compilation: CompilationMode, mode: StartupMode) = rule.measureRepeated(
        packageName = TARGET_PACKAGE,
        metrics = listOf(StartupTimingMetric()),
        compilationMode = compilation,
        startupMode = mode,
        iterations = 10,
        setupBlock = {
            prepareDevice()
            pressHome()
        },
    ) {
        startActivityAndWait()
    }
}
