package sunny.app.sb.vapo.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import kotlin.math.roundToInt
import sunny.app.sb.vapo.app.SafetySettings
import sunny.app.sb.vapo.app.TutorialTargets
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.settings.AppSettings
import sunny.app.sb.vapo.sim.DemoBlePlatform
import sunny.app.sb.vapo.sim.widgetDeviceChoices
import sunny.app.sb.vapo.ui.tour.tourTarget

/** Step of the temperature limit slider in °C. */
private const val LIMIT_STEP_C = 5

/** Step of the warning time slider in minutes. */
private const val WARN_STEP_MIN = 5

/*
 * The sliders snap in onValueChange instead of using Slider steps: with 20+ steps Material draws a
 * row of tick dots that makes the page restless (same as the reminder interval).
 */

/**
 * The optional safety limits (inbox/vapo-app#11), everything off by default: a limit for the target
 * temperature per device, and a warning (optionally followed by switching off) when the heater runs
 * long without operation. "Try it" shows the warning notification right away.
 */
@Composable
fun SafetySettingsScreen(
    settings: AppSettings,
    onUpdate: ((AppSettings) -> AppSettings) -> Unit,
    onTryWarning: (() -> Unit)?,
    onBack: () -> Unit,
) {
    val s = strings
    val safety = settings.safety
    fun change(block: (SafetySettings) -> SafetySettings) = onUpdate { it.copy(safety = block(it.safety)) }

    SettingsColumn(s.pageSafety, onBack) {
        Text(s.safetyIntro, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

        VapoCard(Modifier.tourTarget(TutorialTargets.SAFETY_LIMIT)) {
            SwitchRow(s.safetyMaxTarget, safety.maxTargetOn, { on -> change { it.copy(maxTargetOn = on) } }, s.safetyMaxTargetHint)
            if (safety.maxTargetOn)
                MaxTargetSliders(settings, ::change)
        }

        VapoCard {
            SwitchRow(s.safetyHeatWarn, safety.heatWarnOn, { on -> change { it.copy(heatWarnOn = on) } }, s.safetyHeatWarnHint)
            if (safety.heatWarnOn) {
                val warnRange = SafetySettings.WARN_MINUTES
                Text(s.safetyWarnAfter(safety.heatWarnMin), style = MaterialTheme.typography.bodyMedium)
                StepSlider(
                    value = safety.heatWarnMin.toFloat(),
                    onValueChange = { v -> change { it.copy(heatWarnMin = snap(v, WARN_STEP_MIN).coerceIn(warnRange)) } },
                    valueRange = warnRange.first.toFloat()..warnRange.last.toFloat(),
                    step = WARN_STEP_MIN.toFloat(),
                    modifier = Modifier.sliderText(s.safetyWarnAfter(safety.heatWarnMin)),
                )
                SwitchRow(s.safetyHeatOff, safety.heatOffAfterWarn, { on -> change { it.copy(heatOffAfterWarn = on) } }, s.safetyHeatOffHint)
                if (safety.heatOffAfterWarn) {
                    val graceRange = SafetySettings.GRACE_MINUTES
                    Text(s.safetyOffAfter(safety.heatOffGraceMin), style = MaterialTheme.typography.bodyMedium)
                    StepSlider(
                        value = safety.heatOffGraceMin.toFloat(),
                        onValueChange = { v -> change { it.copy(heatOffGraceMin = v.roundToInt().coerceIn(graceRange)) } },
                        valueRange = graceRange.first.toFloat()..graceRange.last.toFloat(),
                        step = 1f,
                        modifier = Modifier.sliderText(s.safetyOffAfter(safety.heatOffGraceMin)),
                    )
                }
                if (onTryWarning != null)
                    TextButton(onClick = onTryWarning) { IconLabel(VapoIcons.PlayArrow, s.tryIt) }
            }
        }
    }
}

/**
 * One limit slider per known device (and per demo device while they are on), from
 * [SafetySettings.LIMIT_LOWEST] to the device maximum in steps of [LIMIT_STEP_C]. A device without
 * its own value shows the model default; moving the slider stores a value for that device.
 */
@Composable
private fun MaxTargetSliders(settings: AppSettings, change: ((SafetySettings) -> SafetySettings) -> Unit) {
    val s = strings
    val unit = LocalTempUnit.current
    val devices = settings.widgetDeviceChoices().filter { SafetySettings.deviceMax(it.model) != null }
    if (devices.isEmpty()) {
        val volcano = SafetySettings.defaultMaxTarget(DeviceModel.VolcanoHybrid) ?: return
        val venty = SafetySettings.defaultMaxTarget(DeviceModel.Venty) ?: return
        Text(
            s.safetyDefaults(s.limitDegrees(volcano, unit), s.limitDegrees(venty, unit)),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    devices.forEach { known ->
        val max = SafetySettings.deviceMax(known.model) ?: return@forEach
        val limit = settings.safety.maxTargetFor(known.address, known.model) ?: max
        val lowest = SafetySettings.LIMIT_LOWEST
        // Demo devices carry the same names as real ones: the suffix tells them apart
        val name = known.displayName(s) + if (DemoBlePlatform.isDemo(known.address)) s.demoSuffix else ""
        Text(s.safetyLimitFor(name, s.limitDegrees(limit, unit)), style = MaterialTheme.typography.bodyMedium)
        StepSlider(
            value = limit.toFloat(),
            onValueChange = { v ->
                val c = snap(v, LIMIT_STEP_C).toDouble().coerceIn(lowest, max)
                change { it.copy(maxTargetC = it.maxTargetC + (known.address to c)) }
            },
            valueRange = lowest.toFloat()..max.toFloat(),
            step = LIMIT_STEP_C.toFloat(),
            modifier = Modifier.sliderText(s.safetyLimitFor(name, s.limitDegrees(limit, unit))),
        )
    }
}

/** [value] rounded to the nearest multiple of [step]. */
private fun snap(value: Float, step: Int): Int = (value / step).roundToInt() * step
