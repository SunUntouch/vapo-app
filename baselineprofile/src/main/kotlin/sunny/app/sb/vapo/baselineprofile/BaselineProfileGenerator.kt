package sunny.app.sb.vapo.baselineprofile

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Generates the baseline profile of the app from [startupJourney] (inbox/vapo-app#72).
 *
 * Run it on an emulator (API 33+ recommended, rooted "Google APIs" image not required) with
 * `./gradlew :androidApp:generateBaselineProfile`; the plugin writes the result to
 * `androidApp/src/release/generated/baselineProfiles/`. See docs/development.md.
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {
    @get:Rule
    val rule = BaselineProfileRule()

    @Test
    fun startup() = rule.collect(
        packageName = TARGET_PACKAGE,
        // Also the startup profile (dex layout), should the build switch that on later
        includeInStartupProfile = true,
    ) {
        prepareDevice()
        pressHome()
        startActivityAndWait()
        startupJourney()
    }
}
